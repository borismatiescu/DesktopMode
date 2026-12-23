package it.brm4t.desktopmode.desktop

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Esporta / importa la plancia per passarla a un altro dispositivo (es. dal telefono al tablet).
 *
 * Il file è uno zip in Download con: le impostazioni (plancia e finestre, schede, segnalibri,
 * cronologia, ordine delle icone, web app, touchpad, tastiera PC, parole imparate) e i file
 * delle web app (icone), delle mini-app installate e lo sfondo.
 *
 * NON contiene i dati del browser (accessi, cookie, password, dati salvati dalle mini-app):
 * stanno nel profilo di Gecko, e un file con dentro gli accessi a tutti i siti in Download sarebbe
 * pericoloso. Restano fuori anche le cose del singolo dispositivo: KDE Connect (certificati e PC
 * associati), Desktop nel browser (browser autorizzati), schermo simulato.
 */
object DesktopBackup {
    private const val TAG = "DesktopBackup"
    private const val VERSION = 1
    private const val MANIFEST = "backup.json"
    private const val FILES_PREFIX = "files/"
    const val FILE_PREFIX = "PlanciaDesktop-"

    /** File di impostazioni che si portano sull'altro dispositivo. */
    private val PREFS = listOf("desktop", "phone_joystick", "pc_keyboard", "word_suggestions")

    /** Cartelle e file (dentro filesDir) che si portano: web app, mini-app, sfondo, parole imparate. */
    private val FILE_ROOTS = listOf("webapps", "miniapps", "wallpaper.jpg", "suggest_user.tsv")

    /** Oltre questa dimensione (non compressa) un file del backup è sospetto: si ferma l'importazione. */
    private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024

    // ------------------------------------------------------------------ Esporta

    /**
     * Scrive il backup in Download (MediaStore: non serve nessun permesso). Ritorna il nome del file.
     * Va chiamata dopo [DesktopSession.savePresentation] con sync = true, così c'è lo stato di adesso.
     */
    suspend fun export(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val app = context.applicationContext
            val name = FILE_PREFIX + SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date()) + ".zip"
            val resolver = app.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("File non creato in Download")
            try {
                resolver.openOutputStream(uri)?.use { writeZip(app, it) } ?: error("File non scrivibile")
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (e: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            name
        }.onFailure { Log.w(TAG, "Esportazione non riuscita", it) }
    }

    private fun writeZip(context: Context, out: OutputStream) {
        ZipOutputStream(out.buffered()).use { zip ->
            val prefs = JSONObject()
            PREFS.forEach { name ->
                prefs.put(name, prefsToJson(context.getSharedPreferences(name, Context.MODE_PRIVATE).all))
            }
            val manifest = JSONObject()
                .put("version", VERSION)
                .put("created", System.currentTimeMillis())
                .put("device", Build.MODEL)
                .put("prefs", prefs)
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest.toString().toByteArray())
            zip.closeEntry()

            val base = context.filesDir
            FILE_ROOTS.map { File(base, it) }.filter { it.exists() }.forEach { root ->
                root.walkTopDown().filter { it.isFile }.forEach { f ->
                    zip.putNextEntry(ZipEntry(FILES_PREFIX + f.relativeTo(base).invariantSeparatorsPath))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    /** Ogni valore con il suo tipo, per rimetterlo uguale (Int resta Int, non diventa Long). */
    internal fun prefsToJson(all: Map<String, *>): JSONObject {
        val o = JSONObject()
        all.forEach { (key, value) ->
            val entry = when (value) {
                is Boolean -> JSONObject().put("t", "b").put("v", value)
                is Int -> JSONObject().put("t", "i").put("v", value)
                is Long -> JSONObject().put("t", "l").put("v", value)
                is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
                is String -> JSONObject().put("t", "s").put("v", value)
                is Set<*> -> JSONObject().put("t", "set").put("v", JSONArray(value.map { it.toString() }))
                else -> null
            }
            if (entry != null) o.put(key, entry)
        }
        return o
    }

    // ------------------------------------------------------------------ Importa

    /** Backup trovati in Download, dal più recente. Serve l'accesso ai file (quello dell'app File). */
    fun findBackups(): List<File> {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return dir.listFiles { f -> f.isFile && f.name.startsWith(FILE_PREFIX) && f.name.endsWith(".zip") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    /**
     * Sostituisce impostazioni e file con quelli del backup. Dopo bisogna riavviare l'app SENZA
     * salvare (RestartActivity.restart con save = false): plancia e web app in memoria sono quelle vecchie.
     * Il controllo del contenuto si fa tutto prima di toccare qualcosa: un file rovinato non lascia
     * l'app a metà.
     */
    suspend fun import(context: Context, file: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val app = context.applicationContext
            val base = app.filesDir.canonicalFile
            // 1) Lettura e controllo: in una cartella temporanea, non ancora al loro posto.
            val staging = File(app.cacheDir, "backup-import").apply { deleteRecursively(); mkdirs() }
            var manifest: JSONObject? = null
            try {
                ZipInputStream(file.inputStream().buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.isDirectory) continue
                        when {
                            entry.name == MANIFEST -> manifest = JSONObject(String(readLimited(zip)))
                            entry.name.startsWith(FILES_PREFIX) -> {
                                val rel = entry.name.removePrefix(FILES_PREFIX)
                                if (!isAllowedFile(rel)) {
                                    Log.w(TAG, "Voce ignorata: ${entry.name}")
                                    continue
                                }
                                val target = File(staging, rel).canonicalFile
                                if (!target.path.startsWith(staging.canonicalPath + File.separator)) continue
                                target.parentFile?.mkdirs()
                                target.writeBytes(readLimited(zip))
                            }
                        }
                    }
                }
                val m = manifest ?: error("Non è un backup della plancia")
                if (m.optInt("version") > VERSION) error("Backup di una versione più nuova dell'app: aggiornala")
                val prefs = m.optJSONObject("prefs") ?: error("Backup senza impostazioni")

                // 2) Da qui si sostituisce: niente più salvataggi dello stato vecchio.
                DesktopSession.saveFrozen = true
                PREFS.forEach { name ->
                    val values = prefs.optJSONObject(name) ?: return@forEach
                    val editor = app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
                    values.keys().forEach { key -> putTyped(editor, key, values.getJSONObject(key)) }
                    editor.commit()
                }
                FILE_ROOTS.forEach { root ->
                    File(base, root).deleteRecursively()
                    val from = File(staging, root)
                    if (from.exists()) from.copyRecursively(File(base, root), overwrite = true)
                }
            } finally {
                staging.deleteRecursively()
            }
        }.onFailure { Log.w(TAG, "Importazione non riuscita", it) }
    }

    /** Solo le cartelle previste ([FILE_ROOTS]), e niente "../" per uscire da filesDir. */
    internal fun isAllowedFile(rel: String): Boolean =
        rel.substringBefore('/') in FILE_ROOTS && rel.split('/').none { it == ".." || it.isEmpty() }

    private fun readLimited(zip: ZipInputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_ENTRY_BYTES) error("File troppo grande nel backup")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    internal fun putTyped(editor: SharedPreferences.Editor, key: String, o: JSONObject) {
        when (o.optString("t")) {
            "b" -> editor.putBoolean(key, o.getBoolean("v"))
            "i" -> editor.putInt(key, o.getInt("v"))
            "l" -> editor.putLong(key, o.getLong("v"))
            "f" -> editor.putFloat(key, o.getDouble("v").toFloat())
            "s" -> editor.putString(key, o.getString("v"))
            "set" -> {
                val arr = o.getJSONArray("v")
                editor.putStringSet(key, (0 until arr.length()).map { arr.getString(it) }.toSet())
            }
        }
    }
}
