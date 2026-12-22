package it.brm4t.desktopmode.desktop

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Pulizia delle copie temporanee che l'app non cancellava mai:
 * - `cache/archive/<ora>`: file aperti da uno zip (ArchiveApp), anche video o PDF grossi;
 * - `cache/incoming`: file ricevuti con Condividi / Apri con (ShareReceiverActivity).
 * Sono copie (l'originale resta nello zip o nell'app che l'ha condiviso): all'avvio togliamo
 * quelle più vecchie di [MAX_AGE_MS], così un file aperto adesso non sparisce sotto la finestra.
 * La cache del browser no: GeckoView ha già un tetto suo e la svuota "Cancella dati".
 */
object TempFiles {

    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000
    private val DIRS = listOf("archive", "incoming")
    @Volatile private var done = false

    fun cleanOld(context: Context) {
        if (done) return
        done = true
        val cache = context.applicationContext.cacheDir
        Thread {
            val limit = System.currentTimeMillis() - MAX_AGE_MS
            var freed = 0L
            DIRS.forEach { name ->
                File(cache, name).listFiles()?.forEach { f ->
                    // Per le cartelle di archive conta la data della cartella (creata all'apertura).
                    if (f.lastModified() < limit) {
                        val size = f.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                        if (runCatching { f.deleteRecursively() }.getOrDefault(false)) freed += size
                    }
                }
            }
            if (freed > 0) Log.i("TempFiles", "Liberati ${freed / 1024} KB di file temporanei")
        }.apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }
}
