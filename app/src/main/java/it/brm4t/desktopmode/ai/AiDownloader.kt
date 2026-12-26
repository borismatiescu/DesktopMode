package it.brm4t.desktopmode.ai

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.StatFs
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Scaricamento del modello (~2,5 GB) in `noBackupFilesDir` (fuori dal backup automatico di Google).
 * Scrive in un file ".part" e lo rinomina solo quando è lungo esattamente [AiModel.SIZE]; se si
 * interrompe (rete, app chiusa) riparte da dove era arrivato con una richiesta Range.
 *
 * Gira nell'oggetto e non nella finestra: chiudere l'Assistente non lo ferma. Durante lo
 * scaricamento tiene acceso il Wi‑Fi (WifiLock) e il processore (WakeLock parziale), come la
 * condivisione nel browser, così continua anche a schermo spento.
 */
object AiDownloader {
    private const val TAG = "Assistente"
    private const val BUFFER = 1 shl 20

    enum class Phase { IDLE, RUNNING, FAILED }

    var phase by mutableStateOf(Phase.IDLE)
        private set
    var done by mutableStateOf(0L)
        private set
    /** Byte al secondo (media mobile), 0 = non ancora nota. */
    var speed by mutableStateOf(0.0)
        private set
    /** Messaggio dell'ultimo errore, da mostrare. */
    var error by mutableStateOf<String?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    fun modelFile(context: Context): File = File(dir(context), AiModel.FILE)
    private fun partFile(context: Context): File = File(dir(context), AiModel.FILE + ".part")
    private fun dir(context: Context): File = File(context.applicationContext.noBackupFilesDir, "ai").apply { mkdirs() }

    /** true se il modello è scaricato e completo. */
    fun isReady(context: Context): Boolean = modelFile(context).let { it.isFile && it.length() == AiModel.SIZE }

    /** Byte già scaricati di uno scaricamento interrotto (per mostrare "Riprendi"). */
    fun partial(context: Context): Long = partFile(context).length()

    fun start(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        phase = Phase.RUNNING
        error = null
        speed = 0.0
        job = scope.launch {
            val locks = Locks(app)
            try {
                locks.acquire()
                download(app)
                phase = Phase.IDLE
                AiEngine.modelChanged()
            } catch (e: kotlinx.coroutines.CancellationException) {
                Log.i(TAG, "Scaricamento annullato a ${done / 1_000_000} MB")
                phase = Phase.IDLE
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Scaricamento non riuscito a ${done / 1_000_000} MB", e)
                error = when (e) {
                    is java.net.UnknownHostException -> "Niente internet"
                    is java.net.SocketTimeoutException -> "La rete non risponde"
                    else -> e.message ?: "Errore di rete"
                }
                phase = Phase.FAILED
            } finally {
                locks.release()
            }
        }
    }

    /** Ferma lo scaricamento; con [discard] butta anche il pezzo già scaricato. */
    fun cancel(context: Context, discard: Boolean) {
        job?.cancel()
        job = null
        phase = Phase.IDLE
        if (discard) {
            scope.launch {
                partFile(context).delete()
                done = 0
            }
        }
    }

    /** Elimina il modello scaricato (libera ~2,5 GB). */
    fun delete(context: Context) {
        // Uno scaricamento in corso riscriverebbe il ".part" appena cancellato.
        job?.cancel()
        job = null
        phase = Phase.IDLE
        AiEngine.unload()
        modelFile(context).delete()
        partFile(context).delete()
        done = 0
    }

    private fun download(context: Context) {
        val part = partFile(context)
        val target = modelFile(context)
        var have = part.length()
        if (have > AiModel.SIZE) {
            part.delete()
            have = 0
        }
        val free = StatFs(part.parentFile!!.path).availableBytes
        if (!DownloadMath.enoughSpace(free, have, AiModel.SIZE)) {
            throw IllegalStateException(
                "Spazio insufficiente: servono ${(AiModel.SIZE - have + AiModel.SPACE_MARGIN) / 1_000_000_000} GB liberi",
            )
        }
        done = have
        Log.i(TAG, "Scaricamento da ${have / 1_000_000} MB, liberi ${free / 1_000_000} MB")
        val conn = (URL(AiModel.URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            DownloadMath.rangeHeader(have)?.let { setRequestProperty("Range", it) }
        }
        try {
            val code = conn.responseCode
            val append = when (DownloadMath.resume(code, have, AiModel.SIZE)) {
                DownloadMath.Resume.APPEND -> true
                DownloadMath.Resume.RESTART -> {
                    have = 0
                    done = 0
                    false
                }
                DownloadMath.Resume.COMPLETE -> {
                    finish(part, target)
                    return
                }
                DownloadMath.Resume.FAIL -> throw IllegalStateException("Il server ha risposto $code")
            }
            val started = System.nanoTime()
            var lastUi = 0L
            var windowStart = started
            var windowBytes = 0L
            conn.inputStream.use { input ->
                FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(BUFFER)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        have += n
                        windowBytes += n
                        val now = System.nanoTime()
                        if (now - lastUi > 250_000_000L) {
                            // La coroutine annullata esce qui (la lettura bloccante non lo sente).
                            job?.ensureActive()
                            done = have
                            val secs = (now - windowStart) / 1e9
                            if (secs >= 1.0) {
                                val s = windowBytes / secs
                                speed = if (speed == 0.0) s else speed * 0.7 + s * 0.3
                                windowStart = now
                                windowBytes = 0
                            }
                            lastUi = now
                        }
                    }
                }
            }
            done = have
            val secs = (System.nanoTime() - started) / 1e9
            Log.i(TAG, "Scaricato fino a ${have / 1_000_000} MB in ${secs.toInt()} s")
            if (have != AiModel.SIZE) throw IllegalStateException("File incompleto (${have / 1_000_000} MB): riprova")
            finish(part, target)
        } finally {
            conn.disconnect()
        }
    }

    private fun finish(part: File, target: File) {
        if (part.length() != AiModel.SIZE) throw IllegalStateException("File di dimensione sbagliata: riprova")
        target.delete()
        if (!part.renameTo(target)) throw IllegalStateException("Non riesco a salvare il modello")
        done = AiModel.SIZE
        Log.i(TAG, "Modello pronto: ${target.path}")
    }

    /** Wi‑Fi e processore accesi finché si scarica (rilasciati sempre in finally). */
    private class Locks(context: Context) {
        // HIGH_PERF è deprecato ma è l'unico che vale anche a schermo spento (LOW_LATENCY no).
        @Suppress("DEPRECATION")
        private val wifi = (context.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "fdc:ai-download")
            ?.apply { setReferenceCounted(false) }
        private val cpu = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fdc:ai-download")
            ?.apply { setReferenceCounted(false) }

        @SuppressLint("WakelockTimeout")
        fun acquire() {
            runCatching { wifi?.acquire() }
            // Al massimo un'ora: anche con una rete lenta basta, e non resta acceso per sbaglio.
            runCatching { cpu?.acquire(60 * 60 * 1000L) }
        }

        fun release() {
            runCatching { if (wifi?.isHeld == true) wifi.release() }
            runCatching { if (cpu?.isHeld == true) cpu.release() }
        }
    }
}
