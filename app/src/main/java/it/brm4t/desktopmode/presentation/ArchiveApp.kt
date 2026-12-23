package it.brm4t.desktopmode.presentation

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import it.brm4t.desktopmode.ui.hoverClickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Una voce dell'archivio: [path] completo ("cartella/file.txt"), cartelle senza "/" finale. */
class ArchiveEntry(val path: String, val isDirectory: Boolean, val size: Long) {
    val name: String get() = path.substringAfterLast('/')
}

/** Archivi .zip: elenco, estrazione e compressione (senza librerie esterne). */
object Zips {
    /**
     * Apre lo zip: prima con nomi UTF-8, poi con la codifica dei vecchi zip di Windows (CP437),
     * altrimenti i nomi accentati fanno fallire l'apertura.
     */
    fun open(file: File): ZipFile {
        val zip = ZipFile(file)
        return try {
            zip.entries().toList()
            zip
        } catch (e: Exception) {
            zip.close()
            if (e !is ZipException && e !is IllegalArgumentException) throw e
            ZipFile(file, Charset.forName("IBM437"))
        }
    }

    /** Tutte le voci, con le cartelle intermedie anche se lo zip non le elenca. */
    fun list(file: File): List<ArchiveEntry> = open(file).use { zip ->
        val out = LinkedHashMap<String, ArchiveEntry>()
        zip.entries().asSequence().forEach { e ->
            val path = e.name.replace('\\', '/').trim('/')
            if (path.isEmpty()) return@forEach
            val parts = path.split('/')
            for (i in 1 until parts.size) {
                val dir = parts.take(i).joinToString("/")
                out.getOrPut(dir) { ArchiveEntry(dir, true, 0) }
            }
            out[path] = ArchiveEntry(path, e.isDirectory, if (e.isDirectory) 0 else e.size.coerceAtLeast(0))
        }
        out.values.toList()
    }

    /** File di destinazione dentro [dest], rifiutando i percorsi che escono dalla cartella ("../"). */
    private fun safeTarget(dest: File, name: String): File {
        val target = File(dest, name.replace('\\', '/'))
        val root = dest.canonicalPath + File.separator
        if (!target.canonicalPath.startsWith(root)) throw IOException("Percorso non valido nell'archivio: $name")
        return target
    }

    /** Estrae tutto in [dest] (creata se manca). [onProgress] riceve voci fatte e totali. */
    fun extractAll(zipFile: File, dest: File, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        open(zipFile).use { zip ->
            val entries = zip.entries().toList()
            dest.mkdirs()
            entries.forEachIndexed { i, e ->
                val target = safeTarget(dest, e.name)
                if (e.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    zip.getInputStream(e).use { input -> target.outputStream().use { input.copyTo(it) } }
                    if (e.time > 0) target.setLastModified(e.time)
                }
                onProgress(i + 1, entries.size)
            }
        }
    }

    /** Estrae una sola voce in [dest] (per aprirla con l'app giusta). */
    fun extractOne(zipFile: File, path: String, dest: File): File = open(zipFile).use { zip ->
        val e = zip.entries().asSequence().firstOrNull { it.name.replace('\\', '/').trim('/') == path }
            ?: throw IOException("Voce non trovata: $path")
        val target = safeTarget(dest, path.substringAfterLast('/'))
        dest.mkdirs()
        zip.getInputStream(e).use { input -> target.outputStream().use { input.copyTo(it) } }
        target
    }

    /** Comprime [source] (file o cartella) in [out]. */
    fun compress(source: File, out: File, onProgress: (Int) -> Unit = {}) {
        var count = 0
        ZipOutputStream(out.outputStream().buffered()).use { zos ->
            fun add(f: File, path: String) {
                if (f.isDirectory) {
                    val children = f.listFiles().orEmpty()
                    if (children.isEmpty()) {
                        zos.putNextEntry(ZipEntry("$path/"))
                        zos.closeEntry()
                    }
                    children.sortedBy { it.name }.forEach { add(it, "$path/${it.name}") }
                } else {
                    // Il file zip che stiamo scrivendo non va dentro se stesso.
                    if (f.canonicalPath == out.canonicalPath) return
                    zos.putNextEntry(ZipEntry(path).apply { time = f.lastModified() })
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                    onProgress(++count)
                }
            }
            add(source, source.name)
        }
    }

    /** "foto.zip" → "foto (1).zip" (o cartella "foto (1)") se esiste già. */
    fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (f.exists()) {
            f = File(dir, "$base ($i)$ext")
            i++
        }
        return f
    }

    /** Cartella di estrazione accanto all'archivio: "foto.zip" → "foto". */
    fun extractDirFor(zip: File): File = uniqueFile(zip.parentFile ?: zip.absoluteFile.parentFile!!, zip.nameWithoutExtension)

    /** Comprime in background e restituisce il messaggio per l'utente. */
    suspend fun compressWithMessage(source: File): String = withContext(Dispatchers.IO) {
        val out = uniqueFile(source.parentFile ?: return@withContext "Impossibile comprimere", source.name + ".zip")
        runCatching { compress(source, out) }
            .fold(
                onSuccess = { "Creato ${out.name}" },
                onFailure = {
                    out.delete()
                    "Compressione non riuscita: ${it.message ?: "errore"}"
                },
            )
    }

    /** Estrae accanto all'archivio in background. Restituisce cartella (o null) e messaggio. */
    suspend fun extractWithMessage(zip: File, onProgress: (Int, Int) -> Unit = { _, _ -> }): Pair<File?, String> =
        withContext(Dispatchers.IO) {
            val dest = extractDirFor(zip)
            runCatching { extractAll(zip, dest, onProgress) }
                .fold(
                    onSuccess = { dest to "Estratto in ${dest.name}" },
                    onFailure = { null to "Estrazione non riuscita: ${it.message ?: "errore"}" },
                )
        }
}

/** Finestra "Archivio" aperta su un .zip: cartella interna mostrata e messaggi. */
class ArchiveState(val file: File) {
    var entries by mutableStateOf<List<ArchiveEntry>?>(null)
    var error by mutableStateOf<String?>(null)
    /** Cartella dentro l'archivio ("" = radice). */
    var folder by mutableStateOf("")
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)

    fun goUp() {
        folder = folder.substringBeforeLast('/', "")
    }
}

private val ArchiveMuted: Color get() = it.brm4t.desktopmode.ui.theme.Fdc.Text3

@Composable
fun ArchiveApp(window: InternalWindow, controller: PresentationController) {
    val state = window.state as ArchiveState
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    SideEffect { window.title = state.file.name + " — Archivio" }

    LaunchedEffect(state.file) {
        if (state.entries != null) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching { Zips.list(state.file) }
                .onSuccess { state.entries = it }
                .onFailure { state.error = "Impossibile leggere l'archivio (${it.message ?: "formato non valido"})" }
        }
    }

    Column(Modifier.fillMaxSize().background(it.brm4t.desktopmode.ui.theme.Fdc.Bg)) {
        AppToolbar {
            ToolButton(it.brm4t.desktopmode.ui.FdcIcons.Up, enabled = state.folder.isNotEmpty(), description = "Su di un livello") { state.goUp() }
            Spacer(Modifier.width(6.dp))
            Text(
                state.file.name + if (state.folder.isEmpty()) "" else " › " + state.folder.replace("/", " › "),
                color = it.brm4t.desktopmode.ui.theme.Fdc.Text2,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            ToolButton(it.brm4t.desktopmode.ui.FdcIcons.Download, "Estrai tutto", enabled = !state.busy && state.entries != null, primary = true) {
                state.busy = true
                state.message = "Estrazione…"
                scope.launch {
                    val (dir, msg) = Zips.extractWithMessage(state.file) { done, total ->
                        state.message = "Estrazione… $done di $total"
                    }
                    state.busy = false
                    state.message = msg
                    if (dir != null) controller.open(APP_FILES, FilesState().apply { this.dir = dir })
                }
            }
        }
        state.message?.let {
            Text(it, color = Color(0xFFE6E8EC), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
        }
        val all = state.entries
        when {
            state.error != null -> Text(state.error!!, color = ArchiveMuted, modifier = Modifier.padding(16.dp))
            all == null -> Text("Lettura dell'archivio…", color = ArchiveMuted, modifier = Modifier.padding(16.dp))
            else -> {
                val prefix = if (state.folder.isEmpty()) "" else state.folder + "/"
                val here = all.filter { e ->
                    e.path.startsWith(prefix) && e.path.length > prefix.length && '/' !in e.path.substring(prefix.length)
                }.sortedWith(compareBy<ArchiveEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
                if (here.isEmpty()) {
                    EmptyState(it.brm4t.desktopmode.ui.FdcIcons.Zip, "Cartella vuota", "In questa cartella dell'archivio non ci sono file.")
                } else {
                    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 2.dp)) {
                        items(here, key = { it.path }) { e ->
                            ArchiveRow(e) {
                                if (e.isDirectory) {
                                    state.folder = e.path
                                } else if (!state.busy) {
                                    openEntry(context, controller, state, e)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Apre una voce: la estrae in una cartella temporanea e la passa all'app giusta. */
private fun openEntry(context: Context, controller: PresentationController, state: ArchiveState, e: ArchiveEntry) {
    state.busy = true
    state.message = "Apertura di ${e.name}…"
    kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, "archive/" + System.currentTimeMillis())
                Zips.extractOne(state.file, e.path, dir)
            }
        }
        state.busy = false
        result.onSuccess {
            state.message = null
            controller.openFile(it)
        }.onFailure { state.message = "Impossibile aprire ${e.name}" }
    }
}

@Composable
private fun ArchiveRow(e: ArchiveEntry, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .hoverClickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(
            if (e.isDirectory) it.brm4t.desktopmode.ui.FdcIcons.Folder else it.brm4t.desktopmode.ui.FdcIcons.File,
            contentDescription = null,
            tint = if (e.isDirectory) Color(0xFFF2B84B) else it.brm4t.desktopmode.ui.theme.Fdc.Text2,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            e.name,
            color = it.brm4t.desktopmode.ui.theme.Fdc.Text,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!e.isDirectory) {
            Text(formatFileSize(e.size), color = ArchiveMuted, fontSize = 11.sp, modifier = Modifier.width(80.dp), textAlign = TextAlign.End)
        }
    }
}

