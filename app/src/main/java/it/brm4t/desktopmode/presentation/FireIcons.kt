package it.brm4t.desktopmode.presentation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import java.io.File

/**
 * Icone dei siti (favicon) per schede, preferiti e cronologia.
 * La pagina ci dice quale icona usa (estensione interna); la scarichiamo una volta e la teniamo
 * in cache sul telefono (non per la navigazione privata).
 */
object FireIcons {
    /** Icona per host ("www.youtube.com"). */
    val icons = mutableStateMapOf<String, ImageBitmap>()

    private val diskChecked = mutableSetOf<String>()
    private val fetching = mutableSetOf<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val SIZE = 64

    private fun dir(context: Context) = File(context.cacheDir, "favicons")
    private fun host(url: String): String? = runCatching { Uri.parse(url).host }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Carica dalla cache l'icona del sito di [pageUrl] (se c'è). */
    fun request(context: Context, pageUrl: String, @Suppress("UNUSED_PARAMETER") private: Boolean = false) {
        val host = host(pageUrl) ?: return
        ensure(context, host)
    }

    /** Come [request] ma per un host già noto (preferiti, cronologia). */
    fun ensure(context: Context, host: String) {
        if (host in icons || !diskChecked.add(host)) return
        val file = File(dir(context), "$host.png")
        scope.launch {
            val bmp = if (file.isFile) BitmapFactory.decodeFile(file.path) else null
            if (bmp != null) withContext(Dispatchers.Main) { icons[host] = bmp.asImageBitmap() }
        }
    }

    /** La pagina indica la sua icona ([iconUrl]): la scarichiamo se non l'abbiamo già. */
    fun fromPage(context: Context, pageHost: String?, iconUrl: String, private: Boolean) {
        val host = pageHost ?: return
        if (host in icons || !fetching.add(host)) return
        val app = context.applicationContext
        val flags = if (private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE
        runCatching {
            FireEngine.executor(app).fetch(WebRequest(iconUrl), flags).accept({ response ->
                val body = response?.body
                if (response == null || body == null || response.statusCode !in 200..299) {
                    fetching.remove(host)
                    return@accept
                }
                scope.launch {
                    val bmp = runCatching { body.use { BitmapFactory.decodeStream(it) } }.getOrNull()
                    if (bmp == null) {
                        fetching.remove(host)
                        return@launch
                    }
                    val scaled = if (bmp.width > SIZE || bmp.height > SIZE) Bitmap.createScaledBitmap(bmp, SIZE, SIZE, true) else bmp
                    if (!private) {
                        runCatching {
                            dir(app).mkdirs()
                            File(dir(app), "$host.png").outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        }
                    }
                    withContext(Dispatchers.Main) {
                        icons[host] = scaled.asImageBitmap()
                        fetching.remove(host)
                    }
                }
            }, { fetching.remove(host) })
        }.onFailure {
            fetching.remove(host)
            Log.w("FDC-Icons", "Icona non scaricata", it)
        }
    }

    /** "Cancella dati di navigazione" (cache). */
    fun clear(context: Context) {
        icons.clear()
        diskChecked.clear()
        fetching.clear()
        scope.launch { dir(context).deleteRecursively() }
    }
}
