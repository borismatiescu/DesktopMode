package it.brm4t.desktopmode

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.presentation.APP_MINIAPP
import it.brm4t.desktopmode.presentation.MiniAppInstallState
import it.brm4t.desktopmode.presentation.MiniApps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Condividi" / "Apri con" di una pagina HTML (per esempio un artefatto dalla chat di Claude).
 * Senza interfaccia: copia il file e apre la finestra Mini-app sui monitor; se nessun monitor
 * mostra la plancia, apre la plancia sul telefono con la stessa finestra.
 */
class ShareReceiverActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intent = intent
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { runCatching { receive(intent) }.onFailure { Log.w(TAG, "File non ricevuto", it) }.getOrNull() }
            if (file == null) {
                Toast.makeText(this@ShareReceiverActivity, "Nessuna pagina HTML ricevuta", Toast.LENGTH_SHORT).show()
            } else {
                show(file)
            }
            finish()
        }
    }

    /** Copia quello che arriva (file o testo HTML) in una cartella dell'app. */
    private fun receive(intent: Intent): File? {
        val dir = File(cacheDir, "incoming").apply { mkdirs() }
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }
        if (uri != null) {
            val name = safeName(displayName(uri) ?: "pagina.html")
            val target = File(dir, name)
            contentResolver.openInputStream(uri)?.use { input ->
                // Limite di sicurezza: una mini-app non pesa così tanto.
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MiniApps.MAX_BYTES) error("file troppo grande")
                        out.write(buf, 0, n)
                    }
                }
            } ?: return null
            return target
        }
        // Alcune app condividono il codice come testo invece che come file.
        val text = intent.getStringExtra(Intent.EXTRA_HTML_TEXT) ?: intent.getStringExtra(Intent.EXTRA_TEXT)
        if (text != null && looksLikeHtml(text)) {
            val title = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }
            return File(dir, safeName((title ?: "pagina") + ".html")).apply { writeText(text) }
        }
        return null
    }

    private fun looksLikeHtml(text: String): Boolean {
        val head = text.trimStart().take(500).lowercase()
        return head.startsWith("<!doctype html") || head.startsWith("<html") || head.contains("<head")
    }

    private fun displayName(uri: Uri): String? =
        if (uri.scheme == "file") {
            uri.lastPathSegment
        } else {
            runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
        }

    /** Nome di file sicuro (niente cartelle), sempre con estensione .html. */
    private fun safeName(raw: String): String {
        val base = raw.substringAfterLast('/').replace(Regex("[\\\\:*?\"<>|]"), "_").trim().ifBlank { "pagina.html" }
        val ext = base.substringAfterLast('.', "").lowercase()
        return if (ext == "html" || ext == "htm") base else "$base.html"
    }

    private fun show(file: File) {
        val controller = DesktopSession.obtainPresentation(this)
        controller.open(APP_MINIAPP, MiniAppInstallState(file))
        if (DesktopSession.presentationHost != null) {
            // Plancia sui monitor: la finestra è già lì.
            Toast.makeText(this, "Aperto sul monitor", Toast.LENGTH_SHORT).show()
        } else {
            // Nessun monitor: plancia sul telefono (quella già aperta, se c'è).
            startActivity(
                Intent(this, PhoneDesktopActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        }
    }

    private companion object {
        const val TAG = "ShareReceiver"
    }
}
