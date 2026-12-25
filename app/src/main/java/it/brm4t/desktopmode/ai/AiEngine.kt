package it.brm4t.desktopmode.ai

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Il modello di linguaggio sul telefono (LiteRT-LM), condiviso da tutto il desktop.
 *
 * Un solo thread possiede motore e conversazione: caricamento, risposte, interruzioni e chiusura
 * passano tutti di lì (la libreria non è pensata per chiamate da più thread). Si prova la GPU e,
 * se non va (anche se l'errore arriva solo alla prima risposta), si ricarica sulla CPU.
 *
 * Il modello occupa memoria (~1 GB sulla GPU, di più sulla CPU): dopo [IDLE_UNLOAD_MS] senza
 * domande si toglie, e si ricarica (3–4 s) alla domanda successiva.
 */
object AiEngine {
    private const val TAG = "FDC-AI"
    private const val IDLE_UNLOAD_MS = 5 * 60_000L

    enum class Status { NO_MODEL, IDLE, LOADING, READY, ERROR }

    var status by mutableStateOf(Status.NO_MODEL)
        private set
    /** "GPU" o "CPU" (motore caricato), null se non caricato. */
    var backendName by mutableStateOf<String?>(null)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "fdc-ai").apply { isDaemon = true } }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private lateinit var app: Context
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var systemPrompt: String? = null
    /** La GPU ha già fallito una volta in questa sessione: si va diretti sulla CPU. */
    private var gpuBroken = false
    @Volatile private var generating = false
    private var idleJob: Job? = null

    /** Da chiamare all'apertura dell'Assistente: aggiorna lo stato (modello presente o no). */
    fun init(context: Context) {
        if (!::app.isInitialized) app = context.applicationContext
        if (status == Status.NO_MODEL || status == Status.IDLE) {
            status = if (AiDownloader.isReady(app)) Status.IDLE else Status.NO_MODEL
        }
    }

    /** Il file del modello è arrivato (o è stato tolto). */
    fun modelChanged() {
        if (!::app.isInitialized) return
        if (status == Status.NO_MODEL || status == Status.IDLE) {
            status = if (AiDownloader.isReady(app)) Status.IDLE else Status.NO_MODEL
        }
    }

    /** Carica il modello adesso (prima della domanda), così la prima risposta arriva prima. */
    fun preload() {
        scope.launch { runCatching { ensureLoaded() } }
    }

    /** Ricomincia la chat da capo (il modello resta caricato). */
    fun newChat(system: String? = systemPrompt) {
        scope.launch {
            systemPrompt = system
            conversation?.close()
            conversation = null
            engine?.let { conversation = it.createConversation(conversationConfig()) }
        }
    }

    /**
     * Manda [text] nella chat e restituisce la risposta a pezzi. I pezzi arrivano sul thread del
     * modello: chi li raccoglie può aggiornare lo stato Compose direttamente.
     */
    fun chat(text: String): Flow<String> = flow {
        ensureLoaded()
        idleJob?.cancel()
        val t0 = System.nanoTime()
        var first = 0L
        val sb = StringBuilder()
        generating = true
        try {
            try {
                stream(text, sb) { if (first == 0L) first = System.nanoTime(); emit(it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Chi ascoltava se n'è andato (finestra chiusa): il modello smette di scrivere.
                runCatching { conversation?.cancelProcess() }
                throw e
            } catch (e: Exception) {
                // La GPU può "caricarsi" bene e rompersi alla prima risposta (OpenCL mancante):
                // si ricarica sulla CPU e si riprova, ma solo se non era ancora uscito niente.
                if (backendName != "GPU" || sb.isNotEmpty()) throw e
                Log.w(TAG, "GPU fallita alla prima risposta, passo alla CPU", e)
                gpuBroken = true
                unloadNow()
                ensureLoaded()
                stream(text, sb) { if (first == 0L) first = System.nanoTime(); emit(it) }
            }
        } finally {
            generating = false
            val ms = (System.nanoTime() - t0) / 1_000_000
            val firstMs = if (first == 0L) -1 else (first - t0) / 1_000_000
            val writeMs = if (first == 0L) 0 else (System.nanoTime() - first) / 1_000_000
            // Log temporaneo per la prova sul telefono (da togliere col passo 2).
            Log.i(
                TAG,
                "Risposta su $backendName: primo pezzo ${firstMs} ms, totale $ms ms, ${sb.length} caratteri, " +
                    "${AiText.words(sb.toString())} parole, " +
                    String.format(java.util.Locale.ITALY, "%.1f", AiText.wordsPerSecond(sb.toString(), writeMs)) + " parole/s",
            )
            scheduleIdleUnload()
        }
    }.flowOn(dispatcher)

    /** Interrompe la risposta in corso (si può chiamare da qualunque thread). */
    fun stop() {
        // cancelProcess è fatto per essere chiamato mentre il thread del modello è occupato.
        if (generating) runCatching { conversation?.cancelProcess() }
    }

    /** Toglie il modello dalla memoria (es. prima di eliminarlo). */
    fun unload() {
        stop()
        scope.launch { unloadNow() }
    }

    private suspend fun stream(text: String, sb: StringBuilder, emit: suspend (String) -> Unit) {
        val conv = conversation ?: error("Conversazione non pronta")
        conv.sendMessageStream(text).collect { msg ->
            val piece = msg.toString()
            if (piece.isNotEmpty()) {
                sb.append(piece)
                emit(piece)
            }
        }
    }

    private suspend fun ensureLoaded() = withContext(dispatcher) {
        if (engine != null && conversation != null) return@withContext
        check(::app.isInitialized) { "AiEngine.init non chiamato" }
        if (!AiDownloader.isReady(app)) {
            status = Status.NO_MODEL
            error("Modello non scaricato")
        }
        status = Status.LOADING
        lastError = null
        val path = AiDownloader.modelFile(app).path
        val cache = app.cacheDir.resolve("ai").apply { mkdirs() }.path
        val tries = if (gpuBroken) listOf<Backend>(Backend.CPU()) else listOf(Backend.GPU(), Backend.CPU())
        var last: Throwable? = null
        for (backend in tries) {
            val name = if (backend is Backend.GPU) "GPU" else "CPU"
            val t0 = System.nanoTime()
            try {
                val e = Engine(EngineConfig(modelPath = path, backend = backend, cacheDir = cache))
                e.initialize()
                // Salvato solo dopo initialize: chiudere un motore non inizializzato lancia un'eccezione.
                engine = e
                conversation = e.createConversation(conversationConfig())
                backendName = name
                status = Status.READY
                Log.i(TAG, "Modello caricato su $name in ${(System.nanoTime() - t0) / 1_000_000} ms")
                scheduleIdleUnload()
                return@withContext
            } catch (t: Throwable) {
                Log.w(TAG, "Caricamento su $name non riuscito", t)
                last = t
                if (backend is Backend.GPU) gpuBroken = true
                unloadNow()
            }
        }
        status = Status.ERROR
        lastError = last?.message ?: "Il modello non si carica"
        throw IllegalStateException(lastError, last)
    }

    private fun conversationConfig() = ConversationConfig(
        systemInstruction = Contents.of(systemPrompt ?: DEFAULT_SYSTEM),
        // "Equilibrate": temperatura media (le impostazioni arrivano col passo 2).
        samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.7),
    )

    private fun unloadNow() {
        runCatching { conversation?.close() }
        conversation = null
        runCatching { engine?.close() }
        engine = null
        backendName = null
        if (status == Status.READY || status == Status.LOADING) status = Status.IDLE
    }

    private fun scheduleIdleUnload() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(IDLE_UNLOAD_MS)
            if (!generating && engine != null) {
                Log.i(TAG, "Nessuna domanda da ${IDLE_UNLOAD_MS / 60_000} min: tolgo il modello dalla memoria")
                unloadNow()
            }
        }
    }

    private const val DEFAULT_SYSTEM =
        "Sei l'assistente di un desktop che gira su un telefono Android collegato a un monitor. " +
            "Rispondi in italiano, salvo richiesta diversa, in modo chiaro e conciso. " +
            "Se non sai qualcosa dillo, senza inventare."
}
