package it.brm4t.desktopmode.presentation

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.URLUtil
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Download di FireBrowser: i file finiscono in Download (memoria del telefono) e si aprono
 * con le app interne (Foto, Lettore, Blocco note) o dal gestore File.
 */
object FireDownloads {
    class Item(val name: String) {
        /** Numero del download (anche per la sua notifica sul telefono). */
        val id = nextId++
        /** 0..1, oppure -1 se la dimensione non è nota. */
        var progress by mutableFloatStateOf(-1f)
        var done by mutableStateOf(false)
        var failed by mutableStateOf(false)
        /** Annullato dall'utente (dalla notifica o dal pannello Download). */
        var cancelled by mutableStateOf(false)
        /** File scaricato (null finché non è finito o se non si può aprire per percorso). */
        var file by mutableStateOf<File?>(null)
        val running: Boolean get() = !done && !failed && !cancelled

        /** Letto dal thread del download: chiusura del flusso = la lettura bloccata si interrompe. */
        @Volatile internal var cancelRequested = false
        @Volatile internal var stream: InputStream? = null
    }

    private var nextId = 1

    /** Download annullato: il ciclo di copia si ferma e il file parziale viene cancellato. */
    private class CancelledDownload : Exception()

    /** Download di questa sessione, dal più recente. */
    val items = mutableStateListOf<Item>()

    /** Annulla un download in corso (pannello Download o pulsante della notifica). */
    fun cancel(id: Int) {
        val item = items.firstOrNull { it.id == id && it.running } ?: return
        item.cancelRequested = true
        // Sblocca una lettura ferma in attesa della rete.
        runCatching { item.stream?.close() }
    }

    /** Download finito, sul monitor: le foto/video/testi con le app interne, il resto nel gestore file. */
    fun openOnDesktop(controller: PresentationController, f: File) {
        when (FileKind.of(f)) {
            FileKind.OTHER -> controller.open(APP_FILES, FilesState().apply { f.parentFile?.let { dir = it } })
            else -> controller.openFile(f)
        }
    }

    /** Fine di un download: stato, avviso e notifica. */
    private fun finish(app: Context, item: Item, ok: Boolean, okText: String, failText: String) {
        item.done = ok
        item.cancelled = !ok && item.cancelRequested
        item.failed = !ok && !item.cancelled
        item.stream = null
        val msg = when {
            ok -> okText
            item.cancelled -> "Download annullato: ${item.name}"
            else -> failText
        }
        Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
        DownloadNotifier.finished(app, item)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val TAG = "FDC-Download"

    /** Risposta di Gecko per un file che la pagina non può mostrare (PDF, zip…). */
    fun save(context: Context, response: WebResponse) {
        val headers = response.headers.mapKeys { it.key.lowercase() }
        val mime = headers["content-type"]?.substringBefore(';')?.trim()
        val name = URLUtil.guessFileName(response.uri, headers["content-disposition"], mime)
        val length = headers["content-length"]?.toLongOrNull() ?: -1L
        val body = response.body
        val item = Item(name)
        items.add(0, item)
        if (body == null) {
            item.failed = true
            return
        }
        val app = context.applicationContext
        item.stream = body
        Toast.makeText(app, "Download di $name…", Toast.LENGTH_SHORT).show()
        DownloadNotifier.progress(app, item)
        scope.launch {
            val ok = runCatching { write(app, body, name, mime, length, item) }
                .onFailure { if (!item.cancelRequested) Log.w(TAG, "Download fallito: $name", it) }
                .getOrDefault(false)
            runCatching { body.close() }
            withContext(Dispatchers.Main) {
                finish(app, item, ok, "Scaricato: $name (in Download)", "Download non riuscito: $name")
            }
        }
    }

    /** "Salva immagine/link" dal menu del tasto destro: scarica [url] con i cookie del sito. */
    fun fetch(context: Context, url: String, referrer: String?, private: Boolean) {
        val app = context.applicationContext
        if (url.startsWith("data:")) {
            saveDataUri(app, url)
            return
        }
        val request = WebRequest.Builder(url).apply { referrer?.takeIf { it.startsWith("http") }?.let { referrer(it) } }.build()
        val flags = if (private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE
        FireEngine.executor(app).fetch(request, flags).accept(
            { response -> if (response != null) save(app, response) },
            { e ->
                Log.w(TAG, "Impossibile scaricare $url", e)
                Toast.makeText(app, "Impossibile scaricare il file", Toast.LENGTH_SHORT).show()
            },
        )
    }

    /** Immagini incorporate nella pagina (data:image/png;base64,…). */
    private fun saveDataUri(context: Context, uri: String) {
        val header = uri.substringBefore(',')
        val mime = header.removePrefix("data:").substringBefore(';').ifBlank { "application/octet-stream" }
        val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
        val name = "immagine_${System.currentTimeMillis()}.$ext"
        val item = Item(name)
        items.add(0, item)
        scope.launch {
            val ok = runCatching {
                val data = uri.substringAfter(',')
                val bytes = if (header.contains(";base64")) {
                    android.util.Base64.decode(data, android.util.Base64.DEFAULT)
                } else {
                    Uri_decode(data).toByteArray()
                }
                write(context, bytes.inputStream(), name, mime, bytes.size.toLong(), item)
            }.getOrDefault(false)
            withContext(Dispatchers.Main) {
                finish(context, item, ok, "Salvato: $name (in Download)", "Salvataggio non riuscito")
            }
        }
    }

    @Suppress("FunctionName")
    private fun Uri_decode(s: String): String = android.net.Uri.decode(s)

    private suspend fun write(
        context: Context,
        input: InputStream,
        name: String,
        mime: String?,
        length: Long,
        item: Item,
    ): Boolean {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return if (hasFilesAccess(context)) {
            downloads.mkdirs()
            val file = uniqueFile(downloads, name)
            try {
                file.outputStream().use { copy(context, input, it, length, item) }
            } catch (e: Exception) {
                // Annullato o interrotto: niente file a metà in Download.
                file.delete()
                throw e
            }
            withContext(Dispatchers.Main) { item.file = file }
            true
        } else {
            // Senza "Accesso a tutti i file": tramite MediaStore (sempre consentito per i propri file).
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                mime?.let { put(MediaStore.Downloads.MIME_TYPE, it) }
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            try {
                val out = resolver.openOutputStream(uri) ?: throw java.io.IOException("Download non scrivibile")
                out.use { copy(context, input, it, length, item) }
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            // Nome finale (MediaStore aggiunge " (1)" se esiste già).
            val finalName = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: name
            withContext(Dispatchers.Main) { item.file = File(downloads, finalName) }
            true
        }
    }

    private suspend fun copy(context: Context, input: InputStream, out: OutputStream, length: Long, item: Item) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        var lastShown = 0f
        while (true) {
            if (item.cancelRequested) throw CancelledDownload()
            val n = try {
                input.read(buf)
            } catch (e: java.io.IOException) {
                if (item.cancelRequested) throw CancelledDownload() else throw e
            }
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
            if (length > 0) {
                val p = (total.toFloat() / length).coerceIn(0f, 1f)
                if (p - lastShown >= 0.02f) {
                    lastShown = p
                    withContext(Dispatchers.Main) {
                        item.progress = p
                        DownloadNotifier.progress(context, item)
                    }
                }
            }
        }
        withContext(Dispatchers.Main) { item.progress = 1f }
    }

    /** "file.pdf" → "file (1).pdf" se esiste già. */
    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var i = 1
        while (f.exists()) {
            f = File(dir, "$base ($i)$ext")
            i++
        }
        return f
    }
}
