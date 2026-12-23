package it.brm4t.desktopmode.presentation

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.DesktopSession
import org.mozilla.geckoview.GeckoSession.ContentDelegate.ContextElement
import kotlin.math.roundToInt

private val PanelBg = Color(0xF52A2D36)
private val MutedText = Color(0xFF8A8F99)

fun hostOf(url: String): String? = runCatching { Uri.parse(url).host }.getOrNull()?.takeIf { it.isNotBlank() }

/** Icona del sito (se l'abbiamo), altrimenti [fallback] o un globo. */
@Composable
fun SiteIcon(host: String?, size: Int, fallback: String? = null) {
    val context = LocalContext.current
    LaunchedEffect(host) { host?.let { FireIcons.ensure(context, it) } }
    val icon = host?.let { FireIcons.icons[it] }
    if (icon != null) {
        Image(icon, contentDescription = null, modifier = Modifier.size(size.dp))
    } else {
        Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
            Text(fallback ?: "🌐", fontSize = (size * 0.75f).sp, color = Color(0xFF9AA0AA))
        }
    }
}

/** Barra "Cerca nella pagina" sotto gli indirizzi. */
@Composable
fun FindBar(state: FireState, tab: FireTab, controller: PresentationController) {
    Row(
        Modifier.fillMaxWidth().height(34.dp).background(Color(0xFF23252C)).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("🔍", fontSize = 13.sp)
        Box(
            Modifier
                .width(280.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF1B1D22))
                .border(1.dp, Color(0xFF4A4E58), RoundedCornerShape(8.dp))
                .clickable { controller.requestKeyboard(FindTarget(state, tab)) }
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                state.findQuery.ifEmpty { "Cerca nella pagina (scrivi dal telefono)" },
                color = if (state.findQuery.isEmpty()) MutedText else Color.White,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            state.findStatus,
            color = if (state.findStatus == "Nessun risultato") Color(0xFFFF8A80) else MutedText,
            fontSize = 11.sp,
            modifier = Modifier.width(110.dp),
        )
        FireButton("▲", enabled = state.findQuery.isNotEmpty()) { state.find(null, backwards = true) }
        FireButton("▼", enabled = state.findQuery.isNotEmpty()) { state.find(null) }
        Spacer(Modifier.weight(1f))
        FireButton("✕") { state.closeFind() }
    }
}

/** Menu del tasto destro su link, immagini e video. */
@Composable
fun FireContextMenu(
    element: ContextElement,
    tab: FireTab,
    state: FireState,
    controller: PresentationController,
    @Suppress("UNUSED_PARAMETER") window: InternalWindow,
    at: Offset,
    pageSize: IntSize,
    onClose: () -> Unit,
) {
    var menuSize by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose),
    ) {
        Column(
            Modifier
                .offset {
                    // Dentro la pagina anche vicino ai bordi.
                    val x = at.x.roundToInt().coerceIn(0, (pageSize.width - menuSize.width).coerceAtLeast(0))
                    val y = at.y.roundToInt().coerceIn(0, (pageSize.height - menuSize.height).coerceAtLeast(0))
                    IntOffset(x, y)
                }
                .onSizeChanged { menuSize = it }
                .width(290.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(PanelBg)
                .border(1.dp, Color(0xFF3A3D46), RoundedCornerShape(10.dp))
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .padding(vertical = 6.dp),
        ) {
            val label = (element.linkText ?: element.title ?: element.altText)?.takeIf { it.isNotBlank() }
                ?: element.linkUri ?: element.srcUri
            label?.let {
                Text(
                    it,
                    color = MutedText,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }
            fun act(block: () -> Unit) {
                block()
                onClose()
            }
            element.linkUri?.let { link ->
                ContextItem("Apri in una nuova scheda") { act { state.openInNewTab(link, show = false) } }
                ContextItem("Apri in una nuova scheda e mostrala") { act { state.openInNewTab(link, show = true) } }
                if (!state.private) ContextItem("Apri in una finestra privata") { act { controller.openPrivateBrowser(link) } }
                ContextItem("Copia indirizzo del link") { act { state.copyToClipboard(link) } }
                ContextItem("Scarica il file del link") { act { state.saveUrl(link) } }
            }
            val src = element.srcUri
            if (src != null) {
                when (element.type) {
                    ContextElement.TYPE_IMAGE -> {
                        if (element.linkUri != null) Divider()
                        ContextItem("Apri l'immagine in una nuova scheda") { act { state.openInNewTab(src, show = true) } }
                        ContextItem("Salva immagine") { act { state.saveUrl(src) } }
                        ContextItem("Copia indirizzo dell'immagine") { act { state.copyToClipboard(src) } }
                    }
                    ContextElement.TYPE_VIDEO, ContextElement.TYPE_AUDIO -> {
                        val what = if (element.type == ContextElement.TYPE_VIDEO) "video" else "audio"
                        if (element.linkUri != null) Divider()
                        if (!src.startsWith("blob:")) ContextItem("Salva $what") { act { state.saveUrl(src) } }
                        ContextItem("Copia indirizzo del $what") { act { state.copyToClipboard(src) } }
                    }
                }
            }
            Divider()
            ContextItem("Indietro", enabled = tab.canGoBack) { act { tab.session.goBack() } }
            ContextItem("Ricarica") { act { tab.session.reload() } }
        }
    }
}

@Composable
private fun ContextItem(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        color = if (enabled) Color.White else Color(0xFF5A5E66),
        fontSize = 13.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(Color(0xFF3A3D46)))
}

/** "Cancella dati di navigazione": si scelgono le voci. */
@Composable
fun ClearDataDialog(state: FireState) {
    var history by remember { mutableStateOf(true) }
    var cookies by remember { mutableStateOf(true) }
    var cache by remember { mutableStateOf(true) }
    var permissions by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(remember { MutableInteractionSource() }, indication = null) { state.clearDataOpen = false },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(420.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(PanelBg)
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Heading("Cancella dati di navigazione")
            CheckRow("Cronologia", history) { history = it }
            CheckRow("Cookie e dati dei siti (esci dagli account)", cookies) { cookies = it }
            CheckRow("Immagini e file in cache", cache) { cache = it }
            CheckRow("Permessi dei siti (DRM, posizione, fotocamera…)", permissions) { permissions = it }
            Buttons {
                DialogButton("Annulla") { state.clearDataOpen = false }
                DialogButton("Cancella", primary = true) {
                    state.clearData(history, cookies, cache, permissions)
                    state.clearDataOpen = false
                }
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onChange(!checked) }.padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (checked) "☑" else "☐", color = if (checked) it.brm4t.desktopmode.ui.theme.Fdc.accent else MutedText, fontSize = 16.sp, modifier = Modifier.width(28.dp))
        Text(label, color = Color.White, fontSize = 13.sp)
    }
}

/** Suggerimenti sotto la barra indirizzi: ricerca, sito scritto, preferiti e cronologia. */
@Composable
fun UrlSuggestions(text: String, controller: PresentationController, modifier: Modifier, onPick: (String) -> Unit) {
    LaunchedEffect(Unit) {
        DesktopSession.loadBookmarks()
        DesktopSession.loadHistory()
    }
    val query = text.trim()
    if (query.isEmpty()) {
        controller.suggestionsBounds = null
        return
    }
    val engine = SearchEngine.current
    val bookmarks = DesktopSession.bookmarks
    val history = DesktopSession.history
    val matches = remember(query, bookmarks, history) {
        val q = query.lowercase()
        fun hit(title: String, url: String) = title.lowercase().contains(q) || url.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.").contains(q)
        val fromBookmarks = bookmarks.filter { hit(it.title, it.url) }.map { Triple("★", it.title, it.url) }
        val fromHistory = history.asSequence().filter { hit(it.title, it.url) }.take(12).map { Triple("🕘", it.title, it.url) }.toList()
        (fromBookmarks + fromHistory).distinctBy { it.third }.take(6)
    }
    val direct = urlFromInput(query)
    val isSite = !direct.startsWith(engine.searchUrl(""))
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(PanelBg)
            .border(1.dp, Color(0xFF3A3D46), RoundedCornerShape(10.dp))
            // Dove stanno i suggerimenti: un clic qui non chiude la modifica dell'indirizzo.
            .onGloballyPositioned { controller.suggestionsBounds = it.boundsInRoot() }
            .padding(vertical = 4.dp),
    ) {
        if (isSite) SuggestionRow("🌐", query, direct) { onPick(direct) }
        SuggestionRow("🔎", "Cerca «$query» con ${engine.label}", null) { onPick(engine.searchUrl(query)) }
        matches.forEach { (mark, title, url) ->
            SuggestionRow(mark, title.ifBlank { url }, url, host = hostOf(url)) { onPick(url) }
        }
    }
}

@Composable
private fun SuggestionRow(mark: String, title: String, url: String?, host: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (host != null) SiteIcon(host, size = 16, fallback = mark) else Text(mark, fontSize = 13.sp, modifier = Modifier.width(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (url != null && url != title) {
            Text(
                "  —  " + url.removePrefix("https://"),
                color = MutedText,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Elenco dei download: clic su un file finito = aprilo con l'app interna giusta. */
@Composable
fun DownloadsPanel(controller: PresentationController, modifier: Modifier, onDone: () -> Unit) {
    Column(
        modifier
            .width(400.dp)
            .heightIn(max = 460.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(PanelBg)
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .padding(vertical = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Download", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(
                "Apri cartella",
                color = it.brm4t.desktopmode.ui.theme.Fdc.accent,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                        controller.open(APP_FILES, FilesState().apply { if (dir.isDirectory) this.dir = dir })
                        onDone()
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Text(
                "Svuota elenco",
                color = MutedText,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { FireDownloads.items.removeAll { !it.running } }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        LazyColumn {
            items(FireDownloads.items) { item ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = item.done && item.file != null) {
                            val f = item.file ?: return@clickable
                            // PDF, archivi, apk…: si vedono nel gestore file.
                            FireDownloads.openOnDesktop(controller, f)
                            onDone()
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            item.name,
                            color = Color.White,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (item.running) {
                            Text(
                                "Annulla",
                                color = Color(0xFFFF8A80),
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { FireDownloads.cancel(item.id) }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    when {
                        item.cancelled -> Text("Annullato", color = MutedText, fontSize = 11.sp)
                        item.failed -> Text("Non riuscito", color = Color(0xFFFF8A80), fontSize = 11.sp)
                        item.done -> Text("Completato · clic per aprire", color = Color(0xFF8FD6A4), fontSize = 11.sp)
                        else -> {
                            Spacer(Modifier.height(4.dp))
                            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF3A3D46))) {
                                val p = item.progress
                                Box(
                                    Modifier
                                        .fillMaxWidth(if (p < 0f) 0.3f else p)
                                        .fillMaxHeight()
                                        .background(it.brm4t.desktopmode.ui.theme.Fdc.accent),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
