package it.brm4t.desktopmode.presentation

import android.Manifest
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.core.content.ContextCompat
import it.brm4t.desktopmode.desktop.DesktopSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Tipo di file → app interna che lo apre. */
enum class FileKind {
    IMAGE, MEDIA, TEXT, APK, HTML, PDF, ZIP, OTHER;

    companion object {
        private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")
        private val MEDIA_EXT = setOf(
            "mp4", "mkv", "webm", "3gp", "mov", "m4v", "ts",
            "mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac",
        )
        private val TEXT_EXT = setOf(
            "txt", "md", "log", "json", "xml", "csv", "tsv", "ini", "conf", "cfg", "yaml", "yml",
            "css", "js", "ts", "kt", "java", "py", "sh", "srt", "vtt", "properties",
        )

        fun of(file: File): FileKind = when (file.extension.lowercase()) {
            in IMAGE_EXT -> IMAGE
            in MEDIA_EXT -> MEDIA
            in TEXT_EXT -> TEXT
            "apk" -> APK
            // Pagine HTML (es. artefatti di Claude): installabili come mini-app.
            "html", "htm" -> HTML
            "pdf" -> PDF
            "zip" -> ZIP
            else -> OTHER
        }
    }
}

/** Stato del gestore file: cartella aperta. */
class FilesState {
    val root: File = Environment.getExternalStorageDirectory()
    var dir by mutableStateOf(root)
    /** Radice dell'unità in cui si sta navigando: memoria del telefono o chiavetta USB. */
    var volumeRoot by mutableStateOf(root)
    /** Cambia quando i file della cartella cambiano (compressione, estrazione): si rilegge. */
    var version by mutableStateOf(0)

    init {
        // Ordinamento scelto l'ultima volta.
        DesktopSession.loadFilesSort()
    }

    fun canGoUp() = dir != volumeRoot && dir.parentFile != null

    fun goUp() {
        dir.parentFile?.let { dir = it }
    }
}

private val Muted = Color(0xFF8A8F99)

@Composable
fun FilesApp(window: InternalWindow, controller: PresentationController) {
    val state = window.state as FilesState
    val context = LocalContext.current
    val drives = rememberUsbDrives()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var usbMessage by remember { mutableStateOf<String?>(null) }
    val currentDrive = UsbDrives.driveOf(drives, state.dir)
    // Finestra riaperta su una chiavetta (o chiavetta rimossa): ripartiamo dalla memoria.
    LaunchedEffect(drives, state.dir) {
        val onUsb = !state.dir.absolutePath.startsWith(state.root.absolutePath)
        if (onUsb && currentDrive == null) {
            state.dir = state.root
            state.volumeRoot = state.root
        } else if (currentDrive != null) {
            state.volumeRoot = currentDrive.dir
        }
    }
    SideEffect {
        window.title = "File — " + when {
            state.dir == state.volumeRoot -> currentDrive?.label ?: "Memoria"
            else -> state.dir.name
        }
    }

    // Il permesso si concede dalle impostazioni del telefono: ricontrolliamo finché manca.
    var hasAccess by remember { mutableStateOf(hasFilesAccess(context)) }
    LaunchedEffect(hasAccess) {
        while (!hasAccess) {
            delay(1_500)
            hasAccess = hasFilesAccess(context)
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF1B1D22))) {
        if (!hasAccess) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "Per vedere i file serve il permesso \"Accesso a tutti i file\".",
                    color = Color.White,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "Concedi accesso (si apre sul telefono)",
                    color = Color(0xFF6EA8FE),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { requestFilesAccess(context) }
                        .padding(8.dp),
                )
            }
            return@Column
        }

        // Barra: su di un livello + percorso.
        Row(
            Modifier.fillMaxWidth().height(40.dp).background(Color(0xFF2A2D35)).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolButton("↑", enabled = state.canGoUp()) { state.goUp() }
            Spacer(Modifier.width(6.dp))
            Text(
                state.dir.absolutePath.removePrefix(state.volumeRoot.absolutePath).ifBlank { "/" }
                    .let { (currentDrive?.label ?: "Memoria") + it },
                color = Color(0xFFE6E8EC),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // Ordinamento (si ricorda): ricliccando quello attivo si inverte.
            listOf("name" to "Nome", "date" to "Data", "size" to "Dimensione").forEach { (key, label) ->
                val active = DesktopSession.filesSort == key
                Text(
                    label + if (active) (if (DesktopSession.filesSortDesc) " ↓" else " ↑") else "",
                    color = if (active) Color.White else Color(0xFFB0B4BC),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) Color(0xFF3D7BE0) else Color(0xFF353943))
                        .clickable {
                            // Data e dimensione partono dai più recenti/grandi, il nome dalla A.
                            val desc = if (active) !DesktopSession.filesSortDesc else key != "name"
                            DesktopSession.chooseFilesSort(key, desc)
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            currentDrive?.let { drive ->
                ToolButton("⏏ Espelli", enabled = true) {
                    scope.launch {
                        usbMessage = UsbDrives.eject(context, drive)
                    }
                }
            }
        }
        // Scorciatoie alle cartelle comuni.
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val places = listOf(
                "Memoria" to state.root,
                "Download" to File(state.root, Environment.DIRECTORY_DOWNLOADS),
                "DCIM" to File(state.root, Environment.DIRECTORY_DCIM),
                "Immagini" to File(state.root, Environment.DIRECTORY_PICTURES),
                "Video" to File(state.root, Environment.DIRECTORY_MOVIES),
                "Documenti" to File(state.root, Environment.DIRECTORY_DOCUMENTS),
                "Musica" to File(state.root, Environment.DIRECTORY_MUSIC),
            )
            places.forEach { (label, dir) ->
                val selected = state.dir == dir
                Text(
                    label,
                    color = if (selected) Color.White else Color(0xFFB0B4BC),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) Color(0xFF3D7BE0) else Color(0xFF2A2D35))
                        .clickable {
                            if (dir.isDirectory) {
                                state.volumeRoot = state.root
                                state.dir = dir
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            // Chiavette e dischi USB collegati.
            drives.forEach { drive ->
                val selected = currentDrive == drive
                Text(
                    "🔌 " + drive.label,
                    color = Color.White,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) Color(0xFFE08A3D) else Color(0xFF5A4630))
                        .clickable {
                            usbMessage = null
                            state.volumeRoot = drive.dir
                            state.dir = drive.dir
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        usbMessage?.let {
            Text(it, color = Color(0xFFE6E8EC), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp))
        }

        val sortKey = DesktopSession.filesSort
        val sortDesc = DesktopSession.filesSortDesc
        var entries by remember(state.dir) { mutableStateOf<List<File>?>(null) }
        LaunchedEffect(state.dir, sortKey, sortDesc, state.version) {
            entries = withContext(Dispatchers.IO) {
                val files = state.dir.listFiles()?.filterNot { it.isHidden }.orEmpty()
                val byName = compareBy<File> { it.name.lowercase() }
                val order: Comparator<File> = when (sortKey) {
                    "date" -> compareBy<File> { it.lastModified() }.then(byName)
                    // Le cartelle non hanno una dimensione: fra loro restano per nome.
                    "size" -> compareBy<File> { if (it.isDirectory) 0L else it.length() }.then(byName)
                    else -> byName
                }
                // Cartelle sempre in cima.
                val (dirs, plain) = files.partition { it.isDirectory }
                val dirOrder = if (sortKey == "size") byName else order
                (if (sortDesc && sortKey != "size") dirs.sortedWith(dirOrder.reversed()) else dirs.sortedWith(dirOrder)) +
                    (if (sortDesc) plain.sortedWith(order.reversed()) else plain.sortedWith(order))
            }
        }
        val list = entries
        // Menu del tasto destro (pressione lunga) su un file: comprimere, estrarre.
        var menu by remember { mutableStateOf<Pair<File, androidx.compose.ui.geometry.Offset>?>(null) }
        var listOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
        fun runZip(label: String, work: suspend () -> String) {
            usbMessage = label
            scope.launch {
                usbMessage = work()
                state.version++
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { listOrigin = it.positionInRoot() },
        ) {
            when {
                list == null -> Text("Caricamento…", color = Muted, modifier = Modifier.padding(16.dp))
                list.isEmpty() -> Text("Cartella vuota", color = Muted, modifier = Modifier.padding(16.dp))
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { it.absolutePath }) { f ->
                        FileRow(
                            f,
                            onLongClick = { anchor -> menu = f to (anchor - listOrigin) },
                        ) {
                            if (f.isDirectory) state.dir = f else controller.openFile(f)
                        }
                    }
                }
            }
            it.brm4t.desktopmode.ui.ContextMenuLayer(
                anchor = menu?.second,
                actions = menu?.first?.let { f ->
                    buildList {
                        add(it.brm4t.desktopmode.ui.MenuAction("Apri") {
                            if (f.isDirectory) state.dir = f else controller.openFile(f)
                        })
                        if (FileKind.of(f) == FileKind.ZIP && !f.isDirectory) {
                            add(it.brm4t.desktopmode.ui.MenuAction("Estrai qui") {
                                runZip("Estrazione di ${f.name}…") { Zips.extractWithMessage(f).second }
                            })
                        }
                        add(it.brm4t.desktopmode.ui.MenuAction("Comprimi in .zip") {
                            runZip("Compressione di ${f.name}…") { Zips.compressWithMessage(f) }
                        })
                    }
                }.orEmpty(),
                onDismiss = { menu = null },
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FileRow(file: File, onLongClick: (androidx.compose.ui.geometry.Offset) -> Unit, onClick: () -> Unit) {
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Row(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { origin = it.positionInRoot() }
            .combinedClickable(
                onClick = onClick,
                onLongClick = { onLongClick(origin + androidx.compose.ui.geometry.Offset(160f, 36f)) },
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = when {
            file.isDirectory -> "📁"
            else -> when (FileKind.of(file)) {
                FileKind.IMAGE -> "🖼"
                FileKind.MEDIA -> "🎬"
                FileKind.TEXT -> "📝"
                FileKind.APK -> "📦"
                FileKind.HTML -> "🌐"
                FileKind.PDF -> "📕"
                FileKind.ZIP -> "🗜"
                FileKind.OTHER -> "📄"
            }
        }
        Text(icon, fontSize = 18.sp, modifier = Modifier.width(30.dp))
        Text(
            file.name,
            color = Color(0xFFE6E8EC),
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!file.isDirectory) {
            Text(formatFileSize(file.length()), color = Muted, fontSize = 11.sp, modifier = Modifier.width(80.dp), textAlign = TextAlign.End)
        }
        Text(
            DateFormat.getDateInstance(DateFormat.SHORT).format(Date(file.lastModified())),
            color = Muted,
            fontSize = 11.sp,
            modifier = Modifier.width(90.dp),
            textAlign = TextAlign.End,
        )
    }
}

@Composable
fun ToolButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) Color(0xFFD5D8DE) else Color(0xFF55595F), fontSize = 15.sp)
    }
}

internal fun formatFileSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    bytes < 1024L * 1024 * 1024 -> String.format("%.1f MB", bytes / 1024f / 1024f)
    else -> String.format("%.1f GB", bytes / 1024f / 1024f / 1024f)
}

fun hasFilesAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }

/** Apre sul TELEFONO l'impostazione "Accesso a tutti i file" per la nostra app. */
fun requestFilesAccess(context: Context) {
    val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + context.packageName))
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent, options)
    } catch (_: Exception) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                options,
            )
        }
    }
}
