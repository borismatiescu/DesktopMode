package it.brm4t.desktopmode.presentation

import android.content.Context
import android.util.Log
import it.brm4t.desktopmode.ai.AiDownloader
import it.brm4t.desktopmode.ai.AiEngine
import it.brm4t.desktopmode.ai.AiModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * `fdc.ai` per le mini-app col permesso «ai»: domande al modello dell'Assistente, sul telefono.
 *
 * Il ponte è fatto di chiamate POST brevi, quindi una risposta non arriva in una volta sola:
 * `ai.start` la fa partire e dà un id, `ai.poll` restituisce il testo nuovo (aspettando al massimo
 * [POLL_WAIT_MS] che ne arrivi), `ai.stop` la ferma. `fdc.ai.ask/stream/json` nella pagina
 * nascondono questo giro. Una richiesta che nessuno legge più da [ABANDON_MS] (pagina chiusa) si ferma.
 */
object MiniAppAi {
    private const val TAG = "MiniAppAi"
    const val POLL_WAIT_MS = 1_500L
    private const val ABANDON_MS = 60_000L
    /** Ogni quanto si guarda se qualcuno legge ancora la risposta. */
    private const val WATCH_MS = 10_000L
    /** Richieste insieme per mini-app (il modello ne fa comunque una alla volta: le altre aspettano). */
    private const val MAX_PER_APP = 3
    private const val MAX_PROMPT = 16_000

    private class Request(val appId: String) {
        val buffer = AiJobBuffer()
        @Volatile var lastSeen = System.currentTimeMillis()
        var job: Job? = null
    }

    private val requests = ConcurrentHashMap<String, Request>()
    private val ids = AtomicLong()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var context: Context? = null

    fun init(context: Context) {
        this.context = context.applicationContext
    }

    fun handle(app: WebApp, action: String, args: JSONObject): Any {
        return when (action) {
            "ai.status" -> status()
            "ai.start" -> start(app, args)
            "ai.poll" -> poll(app, args)
            "ai.stop" -> stop(app, args)
            else -> throw MiniAppBridge.BridgeError("Funzione sconosciuta: $action")
        }
    }

    private fun status(): JSONObject {
        val ctx = context
        val ready = ctx != null && AiDownloader.isReady(ctx)
        ctx?.let { AiEngine.init(it) }
        val state = when {
            !ready -> "da scaricare"
            AiEngine.busy -> "occupato"
            AiEngine.loaded -> "pronto"
            AiEngine.status == AiEngine.Status.LOADING -> "caricamento"
            AiEngine.status == AiEngine.Status.ERROR -> "errore"
            else -> "pronto da caricare"
        }
        return JSONObject()
            .put("ready", ready)
            .put("state", state)
            .put("model", AiModel.NAME)
            .put("backend", AiEngine.backendName ?: JSONObject.NULL)
    }

    private fun start(app: WebApp, args: JSONObject): JSONObject {
        val ctx = context ?: throw MiniAppBridge.BridgeError("App non pronta")
        AiEngine.init(ctx)
        if (!AiDownloader.isReady(ctx)) {
            throw MiniAppBridge.BridgeError("Il modello dell'Assistente non è scaricato: apri «Assistente» dal menu Start e premi Scarica")
        }
        val prompt = args.optString("prompt").trim()
        if (prompt.isEmpty()) throw MiniAppBridge.BridgeError("Domanda vuota")
        if (prompt.length > MAX_PROMPT) throw MiniAppBridge.BridgeError("Domanda troppo lunga (massimo $MAX_PROMPT caratteri)")
        if (requests.values.count { it.appId == app.id && !it.buffer.done } >= MAX_PER_APP) {
            throw MiniAppBridge.BridgeError("Troppe domande insieme: aspetta le risposte")
        }
        val system = args.optString("system").takeIf { args.has("system") && !args.isNull("system") && it.isNotBlank() }
        val temperature = if (args.has("temperature") && !args.isNull("temperature")) args.optDouble("temperature") else null
        val maxTokens = if (args.has("maxTokens") && !args.isNull("maxTokens")) args.optInt("maxTokens") else null
        val id = "a" + ids.incrementAndGet()
        val req = Request(app.id)
        requests[id] = req
        req.job = scope.launch {
            try {
                AiEngine.ask(prompt, system, temperature?.takeIf { !it.isNaN() }, maxTokens).collect { req.buffer.append(it) }
                req.buffer.finish(null)
            } catch (e: kotlinx.coroutines.CancellationException) {
                req.buffer.finish(null)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Domanda di «${app.name}» non riuscita", e)
                req.buffer.finish(e.message ?: "Errore del modello")
            }
        }
        // Pagina chiusa o ricaricata: nessuno chiede più il testo e la richiesta va fermata. Prima
        // lo si controllava solo alla chiamata successiva di una mini-app, che poteva non arrivare
        // mai: la risposta continuava fino in fondo e teneva occupato il modello anche per la chat.
        scope.launch {
            while (requests[id] === req) {
                delay(WATCH_MS)
                if (abandoned(System.currentTimeMillis(), req.lastSeen) && requests.remove(id, req)) {
                    req.job?.cancel()
                    req.buffer.finish("Nessuno legge più la risposta")
                }
            }
        }
        return JSONObject().put("id", id)
    }

    private fun poll(app: WebApp, args: JSONObject): JSONObject {
        val id = args.optString("id")
        val req = requests[id]?.takeIf { it.appId == app.id } ?: throw MiniAppBridge.BridgeError("Richiesta sconosciuta")
        req.lastSeen = System.currentTimeMillis()
        val r = req.buffer.await(args.optInt("from", 0), POLL_WAIT_MS)
        // Letta tutta e finita: non serve più.
        if (r.done) requests.remove(id)
        return JSONObject()
            .put("text", r.text)
            .put("done", r.done)
            .put("error", r.error ?: JSONObject.NULL)
    }

    /** Ferma la richiesta `id`, o tutte quelle della mini-app se manca. */
    private fun stop(app: WebApp, args: JSONObject): Boolean {
        val id = args.optString("id").takeIf { it.isNotEmpty() }
        requests.filter { (k, v) -> v.appId == app.id && (id == null || k == id) }.forEach { (_, v) ->
            v.job?.cancel()
            v.buffer.finish(null)
        }
        return true
    }

    /** Permesso tolto dalle impostazioni: le sue domande in corso si fermano. */
    fun revoke(appId: String) {
        requests.values.filter { it.appId == appId }.forEach {
            it.job?.cancel()
            it.buffer.finish("Permesso «ai» tolto")
        }
    }

    /** true se la pagina non legge più la risposta da oltre [ABANDON_MS]. */
    internal fun abandoned(now: Long, lastSeen: Long): Boolean = now - lastSeen > ABANDON_MS
}

/**
 * Testo di una risposta che cresce, letto a pezzi da un altro thread ([await]).
 * Kotlin/JVM puro (monitor di Java), provato con i test sul PC.
 */
internal class AiJobBuffer {
    class Read(val text: String, val done: Boolean, val error: String?)

    private val lock = Object()
    private val sb = StringBuilder()
    var done = false
        private set
    private var error: String? = null

    fun append(piece: String) = synchronized(lock) {
        if (done) return@synchronized
        sb.append(piece)
        lock.notifyAll()
    }

    fun finish(error: String?) = synchronized(lock) {
        if (done) return@synchronized
        done = true
        this.error = error
        lock.notifyAll()
    }

    /**
     * Testo da [from] in poi; se non c'è niente di nuovo e non è finita aspetta al massimo [waitMs].
     * `done` è vero solo quando il testo restituito arriva fino in fondo.
     */
    fun await(from: Int, waitMs: Long): Read = synchronized(lock) {
        val start = from.coerceIn(0, sb.length)
        val deadline = System.currentTimeMillis() + waitMs
        while (sb.length <= start && !done) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) break
            lock.wait(left)
        }
        val s = from.coerceIn(0, sb.length)
        Read(sb.substring(s), done, if (done) error else null)
    }
}
