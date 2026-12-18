package it.brm4t.desktopmode.presentation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Sfondo personalizzato del desktop: una foto scelta in Foto ("Usa come sfondo"), copiata
 * ridotta (al massimo 2560 px) nella memoria privata dell'app. Senza sfondo resta il nero.
 */
object DesktopWallpaper {
    private const val FILE_NAME = "wallpaper.jpg"
    private const val MAX_SIDE = 2560
    private const val TAG = "FDC-Wallpaper"

    var image by mutableStateOf<ImageBitmap?>(null)
        private set

    private var loaded = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE_NAME)

    /** Carica lo sfondo salvato (una volta sola, al primo disegno della plancia). */
    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val f = file(context)
        if (!f.exists()) return
        scope.launch {
            val bmp = runCatching { BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() }.getOrNull()
            withContext(Dispatchers.Main) { if (bmp != null) image = bmp }
        }
    }

    /** Usa [source] (una foto) come sfondo. */
    fun set(context: Context, source: File) {
        val app = context.applicationContext
        scope.launch {
            val result = runCatching {
                val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val max = maxOf(info.size.width, info.size.height)
                    if (max > MAX_SIDE) {
                        val scale = MAX_SIDE.toFloat() / max
                        decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
                    }
                }
                val out = file(app)
                val tmp = File(out.parentFile, "$FILE_NAME.tmp")
                tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                if (!tmp.renameTo(out)) {
                    tmp.copyTo(out, overwrite = true)
                    tmp.delete()
                }
                bmp.asImageBitmap()
            }.onFailure { Log.w(TAG, "Sfondo non impostato", it) }
            withContext(Dispatchers.Main) {
                result.getOrNull()?.let { image = it }
                Toast.makeText(
                    app,
                    if (result.isSuccess) "Sfondo del desktop impostato" else "Impossibile usare questa foto come sfondo",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    /** Torna allo sfondo nero. */
    fun clear(context: Context) {
        image = null
        file(context).delete()
    }
}
