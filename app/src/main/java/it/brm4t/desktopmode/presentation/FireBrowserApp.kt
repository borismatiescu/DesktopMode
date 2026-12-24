package it.brm4t.desktopmode.presentation

import android.content.res.Configuration
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.ui.formatEditableText
import it.brm4t.desktopmode.ui.hoverClickable
import androidx.compose.foundation.lazy.LazyColumn
import kotlinx.coroutines.delay
import org.mozilla.geckoview.GeckoView
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** GeckoView disegna con TextureView: si compone bene con finestre sovrapposte e ritagli. */
private const val GECKO_BACKEND_TEXTURE_VIEW = 2

/**
 * Difetto di GeckoView (162) con TextureView: a OGNI fotogramma (onSurfaceTextureUpdated) crea una
 * Surface nuova e la passa al compositor, che si scollega e ricollega dal processo :gpu 30-60 volte
 * al secondo (CPU sprecata, Surface mai rilasciate, "TextureView doesn't support background color"
 * a raffica). Mettiamo davanti un listener che gira tutto tranne quell'evento: la Surface si ricrea
 * solo quando serve davvero (TextureView riattaccata o ridimensionata).
 */
private fun android.view.ViewGroup.skipPerFrameSurfaces() {
    val tv = (0 until childCount).map(::getChildAt).firstOrNull { it is android.view.TextureView }
        as? android.view.TextureView ?: return
    val gecko = tv.surfaceTextureListener ?: return
    tv.surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) =
            gecko.onSurfaceTextureAvailable(st, w, h)

        override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) =
            gecko.onSurfaceTextureSizeChanged(st, w, h)

        override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean =
            gecko.onSurfaceTextureDestroyed(st)

        override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) = Unit
    }
}

/**
 * Schermo intero: portando il cursore sul bordo alto compare un cerchio con ✕ che esce dallo
 * schermo intero (come in Chrome). Resta finché il cursore è nella fascia in alto.
 */
@Composable
private fun FullscreenExitCircle(displayId: Int?, pageTop: Float, modifier: Modifier, onExit: () -> Unit) {
    val cursor = DesktopSession.cursor
    val density = androidx.compose.ui.platform.LocalDensity.current
    val edgePx = with(density) { 6.dp.toPx() }
    val zonePx = with(density) { 110.dp.toPx() }
    var shown by remember { mutableStateOf(false) }
    val top by androidx.compose.runtime.rememberUpdatedState(pageTop)
    LaunchedEffect(displayId, edgePx, zonePx) {
        androidx.compose.runtime.snapshotFlow {
            val here = displayId == null || cursor.displayId == displayId
            if (here) cursor.position.y - top else Float.MAX_VALUE
        }.collect { y ->
            shown = when {
                y <= edgePx -> true
                y > zonePx -> false
                else -> shown
            }
        }
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = shown,
        modifier = modifier.padding(top = 14.dp),
        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { -it },
        exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { -it },
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(Color(0xCC202228))
                .border(1.dp, Color(0x66FFFFFF), androidx.compose.foundation.shape.CircleShape)
                .clickable {
                    shown = false
                    onExit()
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("✕", color = Color.White, fontSize = 22.sp)
        }
    }
}

@Composable
fun FireBrowserApp(window: InternalWindow, controller: PresentationController) {
    val state = window.state as FireState
    val tab = state.active
    LaunchedEffect(Unit) {
        DesktopSession.loadBookmarks()
        DesktopSession.loadBookmarksBar()
    }
    SideEffect {
        val t = tab?.title?.ifBlank { tab.url }.orEmpty()
        window.title = when {
            // Web app: il suo nome, come un'app vera.
            state.webApp != null -> state.webApp.name
            state.private -> "🕶 Privata — $t"
            else -> t
        }
    }
    LaunchedEffect(state.tabs.size) { if (state.tabs.isEmpty()) controller.close(window) }
    // Le finestre aperte restano attive anche senza focus. Una scheda nascosta (un'altra scheda
    // davanti o finestra ridotta a icona) va in pausa solo dopo un po': vedi FireState.updateActivity.
    val visible = !window.minimized
    LaunchedEffect(tab, visible, state.tabs.size, tab?.recoveries, tab?.unloaded) {
        // Scheda scaricata dalla memoria (o non ancora aperta dopo un riavvio): si riapre ora.
        if (visible && tab != null) state.ensureLoaded(tab)
        state.tabs.forEach { t ->
            val on = visible && t === tab
            if (t.visible && !on) t.lastSeenAt = android.os.SystemClock.elapsedRealtime()
            t.visible = on
            // Nascosta: si programma la pausa una volta sola (il conto alla rovescia non riparte
            // da zero a ogni ricomposizione). Vale anche per le schede aperte in sottofondo.
            if (on) {
                state.updateActivity(t, true)
            } else if (t.pendingPause == null && !t.paused) {
                state.updateActivity(t, false)
            }
        }
    }
    LaunchedEffect(state.blockedNotice) {
        if (state.blockedNotice != null) {
            delay(8_000)
            state.blockedNotice = null
        }
    }
    var menuOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var downloadsOpen by remember { mutableStateOf(false) }
    val fullscreen = tab?.immersive == true
    // Navigazione privata: barra viola, come in Firefox.
    val barColor = if (state.private) Color(0xFF3B2A5C) else Color(0xFF2A2D35)
    val darkPages = DesktopSession.siteColorScheme == 2

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(if (darkPages) Color(0xFF1B1D22) else Color.White)) {
            // A schermo intero (video) solo la pagina.
            if (!fullscreen) {
                Row(
                    Modifier.fillMaxWidth().height(36.dp).background(barColor).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FireButton("◀", enabled = tab?.canGoBack == true) { tab?.session?.goBack() }
                    FireButton("▶", enabled = tab?.canGoForward == true) { tab?.session?.goForward() }
                    // Durante il caricamento ⟳ diventa ✕ (ferma).
                    val loading = (tab?.progress ?: 100) < 100
                    FireButton(if (loading) "✕" else "⟳") {
                        if (loading) {
                            tab?.session?.stop()
                            tab?.progress = 100
                        } else {
                            tab?.session?.reload()
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    // Mentre si scrive dal telefono la barra mostra il testo digitato, cursore e selezione.
                    val editing = tab?.editingUrl
                    val urlScroll = rememberScrollState()
                    var urlLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
                    val urlSel = tab?.editingSelection
                    if (editing != null) {
                        val cursorPos = urlSel?.second?.coerceIn(0, editing.length) ?: editing.length
                        LaunchedEffect(editing, cursorPos, urlLayout) {
                            val layout = urlLayout ?: return@LaunchedEffect
                            val len = layout.layoutInput.text.length
                            if (len == 0) return@LaunchedEffect
                            val box = layout.getBoundingBox(cursorPos.coerceIn(0, len - 1))
                            val targetX = box.right.toInt()
                            val max = urlScroll.maxValue
                            if (max > 0) {
                                urlScroll.scrollTo((targetX - 120).coerceIn(0, max))
                            }
                        }
                    }
                    // Web app: al posto della barra degli indirizzi solo il titolo della pagina.
                    if (state.webApp != null) Text(
                        tab?.title?.ifBlank { state.webApp.name } ?: state.webApp.name,
                        color = Color(0xFFB0B4BC),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    ) else Box(
                        Modifier
                            .weight(1f)
                            .height(26.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(Color(0xFF1B1D22))
                            .then(
                                if (editing != null) {
                                    Modifier.border(1.dp, it.brm4t.desktopmode.ui.theme.Fdc.accent, RoundedCornerShape(13.dp))
                                } else {
                                    Modifier
                                },
                            )
                            // Dove sta la barra: un clic fuori la fa uscire dalla modifica.
                            .onGloballyPositioned { coords ->
                                if (editing != null) controller.editingUrlBounds = coords.boundsInRoot()
                            }
                            .clickable { tab?.let { controller.requestKeyboard(FireUrlTarget(it)) } }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (editing != null) {
                            Box(Modifier.fillMaxWidth().horizontalScroll(urlScroll)) {
                                Text(
                                    formatEditableText(editing, urlSel),
                                    color = Color(0xFFE6E8EC),
                                    fontSize = 12.sp,
                                    softWrap = false,
                                    maxLines = 1,
                                    onTextLayout = { urlLayout = it },
                                )
                            }
                        } else {
                            val url = tab?.url.orEmpty()
                            Text(
                                url.ifBlank { "Cerca o scrivi un indirizzo" },
                                color = if (url.isBlank()) Color(0xFF8A8F99) else Color(0xFFE6E8EC),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    // La modalità gioco si accende dal menu ⚙ (e si ricorda per sito).
                    // Download in corso o appena finiti.
                    if (FireDownloads.items.isNotEmpty()) {
                        val running = FireDownloads.items.any { it.running }
                        FireButton("⬇", tint = if (running || downloadsOpen) it.brm4t.desktopmode.ui.theme.Fdc.accent else Color(0xFFD5D8DE)) {
                            downloadsOpen = !downloadsOpen
                            menuOpen = false
                            historyOpen = false
                        }
                    }
                    FireButton("⚙", tint = if (menuOpen || historyOpen) it.brm4t.desktopmode.ui.theme.Fdc.accent else Color(0xFFD5D8DE)) {
                        downloadsOpen = false
                        if (historyOpen) {
                            historyOpen = false
                        } else {
                            menuOpen = !menuOpen
                        }
                    }
                }
                // Barra di caricamento sottile sotto gli indirizzi.
                val progress = tab?.progress ?: 100
                Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0xFF2A2D35))) {
                    if (progress < 100) {
                        Box(
                            Modifier
                                .fillMaxWidth(progress / 100f)
                                .fillMaxHeight()
                                .background(it.brm4t.desktopmode.ui.theme.Fdc.accent),
                        )
                    }
                }
                if (DesktopSession.bookmarksBarVisible && tab != null && state.webApp == null) BookmarksBar(tab)
                state.blockedNotice?.let { FireNotice(it, state) }
                // Schermo così piccolo (per la densità con cui è partito il motore) che i siti andrebbero
                // a layout telefono: si sistema solo riavviando. Un tocco e l'app riparte da sola.
                if (!controller.touchMode) {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    var mismatch by remember { mutableStateOf(FireEngine.densityMismatch(ctx)) }
                    // Si ricalcola solo quando un monitor si collega, si scollega o cambia risoluzione
                    // (prima: controllo ogni 3 secondi per sempre, anche a schermo spento).
                    androidx.compose.runtime.DisposableEffect(ctx) {
                        val dm = ctx.getSystemService(android.hardware.display.DisplayManager::class.java)
                        val listener = object : android.hardware.display.DisplayManager.DisplayListener {
                            override fun onDisplayAdded(displayId: Int) { mismatch = FireEngine.densityMismatch(ctx) }
                            override fun onDisplayRemoved(displayId: Int) { mismatch = FireEngine.densityMismatch(ctx) }
                            override fun onDisplayChanged(displayId: Int) { mismatch = FireEngine.densityMismatch(ctx) }
                        }
                        dm?.registerDisplayListener(listener, android.os.Handler(android.os.Looper.getMainLooper()))
                        onDispose { dm?.unregisterDisplayListener(listener) }
                    }
                    if (mismatch) {
                        DensityNotice(ctx) {
                            FireEngine.densityNoticeDismissed = true
                            mismatch = false
                        }
                    }
                }
                if (state.findOpen && tab != null) FindBar(state, tab, controller)
            }

            // Una GeckoView per finestra: mostra la sessione della scheda attiva.
            // Su schermi grandi / TV (960 dp con DisplayScale) scaliamo la densità del browser
            // così vede almeno ~1320 px CSS: YouTube e i siti PC mostrano il vero layout desktop.
            // La pagina, con sopra le finestre di dialogo e il menu del tasto destro.
            var pageOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            var pageSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
            Box(
                Modifier
                    .fillMaxSize()
                    .onGloballyPositioned {
                        val bounds = it.boundsInRoot()
                        pageOrigin = bounds.topLeft
                        pageSize = it.size
                        state.pageBounds = bounds
                    },
            ) {
            AndroidView(
                factory = { ctx ->
                    val widthDp = ctx.resources.configuration.screenWidthDp.toFloat()
                    val geckoCtx = if (widthDp >= 720f) {
                        val scale = (1320f / widthDp).coerceAtLeast(1f)
                        val cfg = Configuration(ctx.resources.configuration).apply {
                            densityDpi = (densityDpi / scale).roundToInt().coerceAtLeast(120)
                        }
                        ctx.createConfigurationContext(cfg)
                    } else {
                        ctx
                    }
                    GeckoView(geckoCtx).apply {
                        setViewBackend(GECKO_BACKEND_TEXTURE_VIEW)
                        skipPerFrameSurfaces()
                    }
                },
                update = { view ->
                    val active = state.active
                    val session = active?.session
                    // Stessa sessione ma da ricollegare (pagina rimasta grigia): vedi FireTab.viewRevision.
                    val revision = active?.viewRevision
                    val stale = view.session === session && view.tag != revision
                    view.tag = revision
                    if (session != null && (view.session !== session || stale)) {
                        // La sessione deve essere aperta prima di darla alla vista.
                        state.ensureLoaded(active)
                        view.releaseSession()
                        // Niente lampo nero/trasparente finché la pagina non ha disegnato.
                        view.coverUntilFirstPaint(if (darkPages) 0xFF1B1D22.toInt() else android.graphics.Color.WHITE)
                        view.setSession(session)
                    }
                },
                onRelease = { it.releaseSession() },
                modifier = Modifier.fillMaxSize(),
            )
            tab?.contextMenu?.let { element ->
                // Il menu si apre dove sta il cursore (sul telefono, al centro della pagina).
                val at = if (controller.touchMode) {
                    androidx.compose.ui.geometry.Offset(pageSize.width / 3f, pageSize.height / 4f)
                } else {
                    DesktopSession.cursor.position - pageOrigin
                }
                FireContextMenu(element, tab, state, controller, window, at, pageSize) { tab.contextMenu = null }
            }
            tab?.dialog?.let { FireDialogHost(it, controller) }
            // Mini-app con la festa accesa (fdc.party): QR, codice e posti degli amici sopra la pagina.
            if (state.webApp?.local == true) MiniAppPartyOverlay(state.webApp.id, Modifier.align(Alignment.TopEnd))
            if (state.clearDataOpen) ClearDataDialog(state)
            // A schermo intero, cursore sul bordo alto: cerchio ✕ per uscire (come Chrome).
            if (fullscreen && tab != null && !controller.touchMode) {
                val displayId = controller.screens.firstOrNull { it.key == controller.screenOf(window) }?.displayId
                FullscreenExitCircle(
                    displayId = displayId,
                    pageTop = pageOrigin.y,
                    modifier = Modifier.align(Alignment.TopCenter),
                ) { tab.exitFullscreen() }
            }
            }
        }

        // Suggerimenti (preferiti e cronologia) mentre si scrive l'indirizzo.
        val editingUrl = tab?.editingUrl
        if (tab != null && editingUrl != null && editingUrl != tab.url && !fullscreen) {
            UrlSuggestions(
                text = editingUrl,
                controller = controller,
                modifier = Modifier.align(Alignment.TopStart).padding(top = 34.dp, start = 104.dp, end = 76.dp),
            ) { url ->
                tab.editingUrl = null
                tab.editingSelection = 0 to 0
                controller.editingUrlBounds = null
                controller.suggestionsBounds = null
                DesktopSession.keyboardCloseRequest++
                tab.session.loadUri(url)
            }
        } else {
            controller.suggestionsBounds = null
        }

        if (downloadsOpen && !fullscreen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(remember { MutableInteractionSource() }, indication = null) { downloadsOpen = false },
            )
            DownloadsPanel(
                controller = controller,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 36.dp, end = 4.dp),
                onDone = { downloadsOpen = false },
            )
        }

        if (menuOpen && tab != null && !fullscreen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(remember { MutableInteractionSource() }, indication = null) { menuOpen = false },
            )
            FireMenu(
                tab = tab,
                state = state,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 36.dp, end = 4.dp),
                onOpenHistory = {
                    menuOpen = false
                    historyOpen = true
                },
                newWindowLabel = when {
                    state.tabs.size > 1 && controller.screens.size > 1 -> "⧉  Apri scheda sull'altro schermo"
                    state.tabs.size > 1 -> "⧉  Apri scheda in una nuova finestra"
                    controller.screens.size > 1 -> "⇄  Sposta sull'altro schermo"
                    else -> null
                },
                onNewWindow = {
                    menuOpen = false
                    controller.openTabInNewWindow(window, tab)
                },
                onFind = {
                    menuOpen = false
                    state.openFind()
                },
                onPrivateWindow = {
                    menuOpen = false
                    controller.openPrivateBrowser()
                },
                onClearData = {
                    menuOpen = false
                    state.clearDataOpen = true
                },
                onDone = { menuOpen = false },
                onCreateWebApp = if (state.webApp == null && !state.private && tab.url.startsWith("http")) {
                    {
                        menuOpen = false
                        controller.open(APP_WEBAPP_EDIT, WebAppDraft.fromTab(tab))
                    }
                } else null,
                onOpenInBrowser = if (state.webApp != null) {
                    {
                        menuOpen = false
                        controller.openInBrowser(tab.url)
                    }
                } else null,
            )
        }

        // Avviso appena si accende la modalità gioco (anche a schermo intero).
        var gameNotice by remember { mutableStateOf(false) }
        val shown = tab?.gameModeShown ?: 0
        LaunchedEffect(tab, shown) {
            if (shown > 0 && tab?.gameMode == true) {
                gameNotice = true
                delay(6_000)
            }
            gameNotice = false
        }
        if (gameNotice && tab?.gameMode == true) {
            Text(
                "🎮  Modalità gioco · croce/levetta = frecce · A Spazio · B X · X Z · Y C · Start Invio · " +
                    "levetta destra + RT = mouse · Select = Esc (tieni premuto per uscire)",
                color = Color.White,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (fullscreen) 12.dp else 44.dp, start = 24.dp, end = 24.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xE61B1D22))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }

        if (historyOpen && tab != null && !fullscreen) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(remember { MutableInteractionSource() }, indication = null) { historyOpen = false },
            )
            HistoryPanel(
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 36.dp, end = 4.dp),
                onOpen = { url ->
                    tab.session.loadUri(url)
                    historyOpen = false
                },
            )
        }
    }
}

/** Cronologia: clic = apri, tasto destro (pressione lunga) = togli dalla cronologia. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryPanel(modifier: Modifier, onOpen: (String) -> Unit) {
    LaunchedEffect(Unit) { DesktopSession.loadHistory() }
    val history = DesktopSession.history
    val dayFormat = remember { SimpleDateFormat("EEEE d MMMM", Locale.ITALIAN) }
    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.ITALIAN) }
    Column(
        modifier
            .width(440.dp)
            .heightIn(max = 520.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xF52A2D36))
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .padding(vertical = 6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Cronologia  (tasto destro = rimuovi)",
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            if (history.isNotEmpty()) {
                Text(
                    "Cancella tutto",
                    color = Color(0xFFFF8A80),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { DesktopSession.clearHistory() }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
        if (history.isEmpty()) {
            Text(
                "Nessuna pagina visitata",
                color = Color(0xFF8A8F99),
                fontSize = 12.sp,
                modifier = Modifier.padding(16.dp),
            )
        }
        LazyColumn {
            var lastDay = ""
            history.forEach { entry ->
                val day = dayFormat.format(Date(entry.time))
                if (day != lastDay) {
                    lastDay = day
                    item(key = "day-$day-${entry.time}") {
                        Text(
                            day.replaceFirstChar { it.uppercase() },
                            color = Color(0xFF8A8F99),
                            fontSize = 10.sp,
                            modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp),
                        )
                    }
                }
                item(key = entry.url) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { onOpen(entry.url) },
                                onLongClick = { DesktopSession.removeHistory(entry.url) },
                            )
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            timeFormat.format(Date(entry.time)),
                            color = Color(0xFF8A8F99),
                            fontSize = 11.sp,
                            modifier = Modifier.width(44.dp),
                        )
                        SiteIcon(hostOf(entry.url), size = 16)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.title.ifBlank { entry.url },
                                color = Color.White,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                entry.url,
                                color = Color(0xFF8A8F99),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Schede di FireBrowser nella barra del titolo della finestra. */
@Composable
fun FireTabs(state: FireState) {
    Row(
        Modifier.fillMaxHeight().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        state.tabs.forEach { t ->
            val isActive = t === state.active
            Row(
                Modifier
                    .width(170.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                    .background(if (isActive) Color(0xFF2A2D35) else Color.Transparent)
                    .clickable { state.active = t }
                    .padding(start = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SiteIcon(t.host, size = 14)
                Spacer(Modifier.width(6.dp))
                Text(
                    t.title.ifBlank { t.url.ifBlank { "Nuova scheda" } },
                    // Scheda scaricata dalla memoria: un po' più spenta (si ricarica al clic).
                    color = when {
                        isActive -> Color.White
                        t.unloaded -> Color(0xFF6A6F78)
                        else -> Color(0xFF9AA0AA)
                    },
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).clickable { state.close(t) },
                    contentAlignment = Alignment.Center,
                ) { Text("×", color = Color(0xFF9AA0AA), fontSize = 13.sp) }
            }
            Spacer(Modifier.width(2.dp))
        }
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).clickable { state.newTab(HOME_URL) },
            contentAlignment = Alignment.Center,
        ) { Text("+", color = Color(0xFFD5D8DE), fontSize = 16.sp) }
    }
}

/** Menu ⚙: zoom, cronologia, sito desktop, preferiti, popup del sito, stato di uBlock Origin. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FireMenu(
    tab: FireTab,
    state: FireState,
    modifier: Modifier,
    onOpenHistory: () -> Unit,
    /** Voce "scheda in una nuova finestra" (null = non disponibile: una sola scheda e un solo schermo). */
    newWindowLabel: String?,
    onNewWindow: () -> Unit,
    onFind: () -> Unit,
    onPrivateWindow: () -> Unit,
    onClearData: () -> Unit,
    onDone: () -> Unit,
    /** "Crea web app" dal sito aperto (null = non disponibile: finestra privata o web app). */
    onCreateWebApp: (() -> Unit)? = null,
    /** Nelle web app: apre la pagina in FireBrowser. */
    onOpenInBrowser: (() -> Unit)? = null,
) {
    var enginesOpen by remember { mutableStateOf(false) }
    // Nelle web app il menu è ridotto: niente schede, cronologia, preferiti, motore di ricerca.
    val isWebApp = state.webApp != null
    val url = tab.url
    val host = runCatching { Uri.parse(url).host }.getOrNull()
    val starred = url.isNotBlank() && DesktopSession.isBookmarked(url)
    val popupsAllowed = DesktopSession.isPopupAllowed(host)
    Column(
        modifier
            .width(290.dp)
            .heightIn(max = 440.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xF52A2D36))
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .verticalScroll(rememberScrollState())
            .padding(vertical = 6.dp),
    ) {
        Text(
            "🛡  " + FireEngine.uBlockStatus,
            color = Color(0xFF8FD6A4),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        // Zoom della pagina: − / percentuale (clic = 100%) / +
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Zoom", color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
            FireButton("−") { state.zoomStep(tab, -1) }
            Box(
                Modifier
                    .height(28.dp)
                    .widthIn(min = 44.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { state.zoomStep(tab, 0) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "${(tab.zoom * 100).roundToInt()}%",
                    color = if (tab.zoom == 1f) Color(0xFF8A8F99) else it.brm4t.desktopmode.ui.theme.Fdc.accent,
                    fontSize = 12.sp,
                )
            }
            FireButton("+") { state.zoomStep(tab, 1) }
        }
        FireMenuItem("🔍  Cerca nella pagina", onClick = onFind)
        onOpenInBrowser?.let { FireMenuItem("🌐  Apri in FireBrowser", onClick = it) }
        if (isWebApp) {
            FireMenuItem("🔗  Copia link") {
                state.copyToClipboard(url)
                onDone()
            }
        }
        onCreateWebApp?.let { FireMenuItem("📲  Crea web app…", onClick = it) }
        if (!isWebApp) FireMenuItem("🕘  Cronologia", onClick = onOpenHistory)
        newWindowLabel?.let { FireMenuItem(it, onClick = onNewWindow) }
        if (!state.private && !isWebApp) FireMenuItem("🕶  Nuova finestra privata", onClick = onPrivateWindow)
        FireMenuItem(if (tab.gameMode) "🎮  Modalità gioco  ✓" else "🎮  Modalità gioco (controller → tastiera)") {
            tab.setGameMode(!tab.gameMode)
            onDone()
        }
        FireMenuItem(if (tab.desktopMode) "🖥  Sito desktop  ✓" else "🖥  Sito desktop") {
            state.setDesktopMode(tab, !tab.desktopMode)
            onDone()
        }
        if (!isWebApp) {
            FireMenuItem(if (starred) "★  Rimuovi dai preferiti" else "☆  Aggiungi ai preferiti") {
                DesktopSession.toggleBookmark(tab.title, url)
                onDone()
            }
            val barVisible = DesktopSession.bookmarksBarVisible
            FireMenuItem(if (barVisible) "☰  Nascondi barra dei preferiti" else "☰  Mostra barra dei preferiti") {
                DesktopSession.setBookmarksBar(!barVisible)
                onDone()
            }
        }
        if (host != null) {
            FireMenuItem(if (popupsAllowed) "⧉  Popup consentiti su $host  ✓" else "⧉  Consenti popup su $host") {
                DesktopSession.setPopupAllowed(host, !popupsAllowed)
                onDone()
            }
        }
        // Motore di ricerca: la voce si apre e mostra i motori disponibili.
        val engine = SearchEngine.current
        if (!isWebApp) FireMenuItem("🔎  Ricerca con: ${engine.label}  ${if (enginesOpen) "▾" else "▸"}") { enginesOpen = !enginesOpen }
        if (enginesOpen) {
            SearchEngine.entries.forEach { e ->
                FireMenuItem("      ${if (e == engine) "●" else "○"}  ${e.label}") {
                    DesktopSession.chooseSearchEngine(e.name)
                    enginesOpen = false
                }
            }
        }
        // Tema chiesto ai siti (quelli che hanno una versione scura la usano).
        val scheme = DesktopSession.loadSiteColorScheme()
        FireMenuItem("🌙  Tema dei siti: " + listOf("come il sistema", "chiaro", "scuro")[scheme.coerceIn(0, 2)]) {
            DesktopSession.chooseSiteColorScheme((scheme + 1) % 3)
            FireEngine.applyColorScheme()
        }
        FireMenuItem("🧹  Cancella dati di navigazione…", onClick = onClearData)
        val bookmarks = DesktopSession.bookmarks
        if (bookmarks.isNotEmpty() && !isWebApp) {
            Text(
                "PREFERITI  (tasto destro = rimuovi)",
                color = Color(0xFF8A8F99),
                fontSize = 10.sp,
                modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
            )
            bookmarks.forEach { bm ->
                Text(
                    bm.title,
                    color = Color.White,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                tab.session.loadUri(bm.url)
                                onDone()
                            },
                            onLongClick = { DesktopSession.toggleBookmark(bm.title, bm.url) },
                        )
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }
    }
}

/** Barra dei preferiti: un clic apre il sito, tasto destro (pressione lunga) lo rimuove. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarksBar(tab: FireTab) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .background(Color(0xFF2A2D35))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val bookmarks = DesktopSession.bookmarks
        if (bookmarks.isEmpty()) {
            Text(
                "Nessun preferito: aggiungili dal menu ⚙",
                color = Color(0xFF8A8F99),
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
        bookmarks.forEach { bm ->
            Row(
                Modifier
                    .widthIn(max = 180.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .combinedClickable(
                        onClick = { tab.session.loadUri(bm.url) },
                        onLongClick = { DesktopSession.toggleBookmark(bm.title, bm.url) },
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SiteIcon(hostOf(bm.url), size = 13, fallback = "★")
                Spacer(Modifier.width(5.dp))
                Text(
                    bm.title,
                    color = Color(0xFFD5D8DE),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FireMenuItem(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = Color.White,
        fontSize = 13.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun DensityNotice(context: android.content.Context, onIgnore: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(32.dp).background(Color(0xFF12303A)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Schermo stretto: i siti potrebbero usare il layout da telefono",
            color = Color(0xFFBFE6F3),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            "Riavvia per il layout PC",
            color = it.brm4t.desktopmode.ui.theme.Fdc.accent,
            fontSize = 12.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable { it.brm4t.desktopmode.RestartActivity.restart(context) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
        Text(
            "Ignora",
            color = Color(0xFF8A8F99),
            fontSize = 12.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onIgnore)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun FireNotice(notice: BlockedNotice, state: FireState) {
    Row(
        Modifier.fillMaxWidth().height(32.dp).background(Color(0xFF3A2E12)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Popup bloccato", color = Color(0xFFFFE0A3), fontSize = 12.sp, modifier = Modifier.weight(1f))
        if (notice.host != null) {
            Text(
                "Consenti per ${notice.host}",
                color = it.brm4t.desktopmode.ui.theme.Fdc.accent,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable {
                        DesktopSession.setPopupAllowed(notice.host, true)
                        state.blockedNotice = null
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Text(
            "×",
            color = Color(0xFFFFE0A3),
            fontSize = 15.sp,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { state.blockedNotice = null }.padding(horizontal = 8.dp),
        )
    }
}

@Composable
internal fun FireButton(
    label: String,
    enabled: Boolean = true,
    tint: Color = Color(0xFFD5D8DE),
    onClick: () -> Unit,
) {
    // I simboli diventano icone vettoriali (stesso stile del resto del desktop); velo al passaggio del mouse.
    val icon = when (label) {
        "◀" -> it.brm4t.desktopmode.ui.FdcIcons.ArrowLeft
        "▶" -> it.brm4t.desktopmode.ui.FdcIcons.ArrowRight
        "⟳" -> it.brm4t.desktopmode.ui.FdcIcons.Reload
        "✕" -> it.brm4t.desktopmode.ui.FdcIcons.Close
        "⬇" -> it.brm4t.desktopmode.ui.FdcIcons.Download
        "⚙" -> it.brm4t.desktopmode.ui.FdcIcons.More
        "−" -> it.brm4t.desktopmode.ui.FdcIcons.Minimize
        "+" -> it.brm4t.desktopmode.ui.FdcIcons.Plus
        "▲" -> it.brm4t.desktopmode.ui.FdcIcons.ChevronUp
        "▼" -> it.brm4t.desktopmode.ui.FdcIcons.ChevronDown
        else -> null
    }
    val color = if (enabled) tint else Color(0xFF55595F)
    Box(
        Modifier.size(32.dp).hoverClickable(shape = RoundedCornerShape(6.dp), enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            androidx.compose.material3.Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(17.dp))
        } else {
            Text(label, color = color, fontSize = 14.sp)
        }
    }
}
