package it.brm4t.desktopmode.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import it.brm4t.desktopmode.data.AppInfo
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.ui.theme.Fdc
import it.brm4t.desktopmode.desktop.OpenWindow
import it.brm4t.desktopmode.shizuku.PhoneStatus
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

const val TASKBAR_HEIGHT_DP = 40

private val BarColor = Color(0xE6101116)
private val DrawerColor = Color(0xF21B1D24)
private val FieldColor = Color(0xFF2B2E38)

fun filterApps(apps: List<AppInfo>, query: String): List<AppInfo> =
    if (query.isBlank()) apps else apps.filter { it.label.contains(query.trim(), ignoreCase = true) }

/**
 * Overlay sullo schermo esterno: taskbar in basso + (se aperto) menu app.
 * Quando il menu è aperto la finestra copre tutto lo schermo: un click fuori lo chiude.
 */
@Composable
fun DesktopShell(
    apps: List<AppInfo>,
    openWindows: List<OpenWindow>,
    drawerOpen: Boolean,
    taskbarVisible: Boolean,
    query: String,
    onHome: () -> Unit,
    onDismissDrawer: () -> Unit,
    onSearchClick: () -> Unit,
    onLaunch: (AppInfo) -> Unit,
    onSwitch: (OpenWindow) -> Unit,
    isPinned: (AppInfo) -> Boolean,
    onTogglePin: (AppInfo) -> Unit,
    onAppInfo: (AppInfo) -> Unit,
    notificationsOpen: Boolean,
    notificationCount: Int,
    onBell: () -> Unit,
    /** Mini lettore musicale nella barra (null = niente in riproduzione). */
    nowPlayingMini: (@Composable () -> Unit)?,
    /** Pannello notifiche, mostrato sopra la campanella quando aperto. */
    notificationPanel: @Composable (Modifier) -> Unit,
    /** Menu tasto destro sulle app del menu (aggiungi al desktop, info app). */
    showAppMenu: Boolean = true,
    /** Pulsanti in più nella parte destra della barra (es. modalità tocco/touchpad). */
    trayExtras: (@Composable () -> Unit)? = null,
    /** Cursore/selezione nella casella di ricerca mentre si scrive dal telefono. */
    searchSelection: Pair<Int, Int>? = null,
    /**
     * Anteprima di una finestra, mostrata tenendo il cursore sul suo pulsante (null = niente anteprime).
     * Il secondo parametro chiude l'anteprima (es. dopo aver chiuso la finestra dal suo pulsante ✕).
     */
    windowPreview: (@Composable (OpenWindow, () -> Unit) -> Unit)? = null,
) {
    // Finestra sotto il cursore nella taskbar (con il centro del pulsante, in px) e anteprima dopo un attimo.
    var hovered by remember { mutableStateOf<Pair<OpenWindow, Float>?>(null) }
    var previewShown by remember { mutableStateOf(false) }
    // L'anteprima resta aperta finché il cursore è sul pulsante O sull'anteprima stessa (per cliccare ✕).
    var overButton by remember { mutableStateOf(false) }
    var overCard by remember { mutableStateOf(false) }
    LaunchedEffect(hovered?.first) {
        previewShown = false
        if (hovered != null) {
            delay(500)
            previewShown = true
        }
    }
    LaunchedEffect(overButton, overCard) {
        if (!overButton && !overCard) {
            // Un attimo per passare dal pulsante all'anteprima senza farla sparire.
            delay(350)
            hovered = null
        }
    }
    val closePreview = {
        hovered = null
        overButton = false
        overCard = false
    }
    // Menu tasto destro su un'app del menu.
    var menuApp by remember { mutableStateOf<AppInfo?>(null) }
    var menuAnchor by remember { mutableStateOf<Offset?>(null) }
    if (!drawerOpen && menuApp != null) {
        menuApp = null
        menuAnchor = null
    }

    Box(Modifier.fillMaxSize()) {
        if (drawerOpen || notificationsOpen) {
            // Sfondo trasparente: click fuori dal pannello = chiudi.
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismissDrawer,
                    )
            )
        }
        AnimatedVisibility(
            visible = notificationsOpen,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 8.dp, bottom = (TASKBAR_HEIGHT_DP + 8).dp),
            enter = panelEnter(),
            exit = panelExit(),
        ) {
            notificationPanel(Modifier)
        }
        // Menu Start: sale di poco e compare in dissolvenza (160 ms). Con le icone della taskbar al
        // centro si apre al centro, sopra il tasto.
        AnimatedVisibility(
            visible = drawerOpen,
            modifier = Modifier
                .align(if (DisplaySettings.taskbarCentered) Alignment.BottomCenter else Alignment.BottomStart)
                .padding(start = 8.dp, end = 8.dp, bottom = (TASKBAR_HEIGHT_DP + 8).dp),
            enter = panelEnter(),
            exit = panelExit(),
        ) {
            AppDrawer(
                apps = filterApps(apps, query),
                query = query,
                searchSelection = searchSelection,
                onSearchClick = onSearchClick,
                onLaunch = onLaunch,
                onSecondaryClick = { app, anchor ->
                    if (showAppMenu) {
                        menuApp = app
                        menuAnchor = anchor
                    }
                },
                modifier = Modifier,
            )
        }
        if (drawerOpen) {
            menuApp?.let { app ->
                ContextMenuLayer(
                    anchor = menuAnchor,
                    actions = listOf(
                        MenuAction("Apri", FdcIcons.Forward) { onLaunch(app) },
                        MenuAction(
                            if (isPinned(app)) "Rimuovi dal desktop" else "Aggiungi al desktop",
                            if (isPinned(app)) FdcIcons.Unpin else FdcIcons.Pin,
                        ) {
                            onTogglePin(app)
                        },
                        MenuAction("Info app", FdcIcons.Info, separatorBefore = true) { onAppInfo(app) },
                    ),
                    onDismiss = {
                        menuApp = null
                        menuAnchor = null
                    },
                )
            }
        }
        AnimatedVisibility(
            visible = taskbarVisible || drawerOpen || notificationsOpen,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            Taskbar(
                apps = apps,
                openWindows = openWindows,
                drawerOpen = drawerOpen,
                onHome = onHome,
                onSwitch = { w ->
                    closePreview()
                    onSwitch(w)
                },
                onHoverWindow = if (windowPreview != null) { h ->
                    if (h != null) hovered = h
                    overButton = h != null
                } else null,
                notificationsOpen = notificationsOpen,
                notificationCount = notificationCount,
                onBell = onBell,
                nowPlayingMini = nowPlayingMini,
                trayExtras = trayExtras,
                modifier = Modifier,
            )
        }
        val preview = hovered
        // Visibile anche se la barra si nasconde mentre il cursore è sopra l'anteprima.
        if (windowPreview != null && preview != null && previewShown && (taskbarVisible || overCard) &&
            !drawerOpen && !notificationsOpen
        ) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = (TASKBAR_HEIGHT_DP + 6).dp)
                    .offset {
                        val half = PREVIEW_CARD_WIDTH_DP.dp.toPx() / 2
                        IntOffset((preview.second - half).roundToInt().coerceAtLeast(4), 0)
                    }
                    .width(PREVIEW_CARD_WIDTH_DP.dp)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                when (awaitPointerEvent().type) {
                                    PointerEventType.Enter -> overCard = true
                                    PointerEventType.Exit -> overCard = false
                                    else -> Unit
                                }
                            }
                        }
                    }
                    .glassPanel(RoundedCornerShape(12.dp), DrawerColor)
                    .padding(8.dp),
            ) {
                windowPreview(preview.first, closePreview)
            }
        }
    }
}

private const val PREVIEW_CARD_WIDTH_DP = 260

/** Comparsa dei pannelli (Start, notifiche): dissolvenza e una salita di pochi dp. */
internal fun panelEnter(): EnterTransition =
    if (!DisplaySettings.animations) EnterTransition.None
    else fadeIn(tween(140)) + slideInVertically(tween(160, easing = FastOutSlowInEasing)) { it / 14 }

internal fun panelExit(): ExitTransition =
    if (!DisplaySettings.animations) ExitTransition.None
    else fadeOut(tween(90)) + slideOutVertically(tween(90)) { it / 24 }

@Composable
private fun Taskbar(
    apps: List<AppInfo>,
    openWindows: List<OpenWindow>,
    drawerOpen: Boolean,
    onHome: () -> Unit,
    onSwitch: (OpenWindow) -> Unit,
    notificationsOpen: Boolean,
    notificationCount: Int,
    onBell: () -> Unit,
    nowPlayingMini: (@Composable () -> Unit)?,
    trayExtras: (@Composable () -> Unit)?,
    modifier: Modifier,
    onHoverWindow: ((Pair<OpenWindow, Float>?) -> Unit)? = null,
) {
    val windows: @Composable () -> Unit = {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            openWindows.forEachIndexed { index, w ->
                val app = apps.firstOrNull { it.packageName == w.packageName }
                RunningAppButton(app, w, isActive = index == 0, onClick = { onSwitch(w) }, onHover = onHoverWindow)
            }
        }
    }
    val tray: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            trayExtras?.let {
                it()
                Spacer(Modifier.width(8.dp))
            }
            BatteryIndicator()
            TemperatureIndicator()
            Spacer(Modifier.width(6.dp))
            Clock()
            Spacer(Modifier.width(2.dp))
            BellButton(count = notificationCount, active = notificationsOpen, onClick = onBell)
        }
    }
    val bar = modifier
        .fillMaxWidth()
        .height(TASKBAR_HEIGHT_DP.dp)
        // Vetro se la plancia l'ha acceso (LocalGlass), altrimenti la tinta di sempre.
        .glassBar(BarColor)
        .padding(horizontal = 8.dp)
    if (DisplaySettings.taskbarCentered) {
        CenteredTaskbar(
            modifier = bar,
            start = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HomeButton(active = drawerOpen, onClick = onHome)
                    Spacer(Modifier.width(4.dp))
                    windows()
                }
            },
            mini = nowPlayingMini,
            tray = tray,
        )
        return
    }
    Row(
        bar,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        HomeButton(active = drawerOpen, onClick = onHome)
        Spacer(Modifier.width(6.dp))
        // Parte centrale: le finestre aperte (scorrono se sono troppe) e, se avanza spazio,
        // il mini lettore musicale. Senza spazio il lettore sparisce invece di coprire la campanella.
        TaskbarMiddle(modifier = Modifier.weight(1f), windows = windows, mini = nowPlayingMini)
        Spacer(Modifier.width(8.dp))
        tray()
    }
}

/**
 * Taskbar con il tasto Start e le finestre al centro (opzione nelle Impostazioni): area di sistema
 * a destra; il mini lettore va a sinistra, dove ora c'è spazio libero, solo se ci sta. Con troppe
 * finestre il gruppo centrale si sposta a sinistra invece di finire sotto l'area di sistema.
 */
@Composable
private fun CenteredTaskbar(
    modifier: Modifier,
    start: @Composable () -> Unit,
    mini: (@Composable () -> Unit)?,
    tray: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier.clipToBounds(),
        content = {
            Box { start() }
            Box { tray() }
            if (mini != null) Box { mini() }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0)
        val w = constraints.maxWidth
        val gap = 10.dp.roundToPx()
        val trayP = measurables[1].measure(loose)
        val startP = measurables[0].measure(loose.copy(maxWidth = (w - trayP.width - gap).coerceAtLeast(0)))
        val startX = minOf((w - startP.width) / 2, w - trayP.width - gap - startP.width).coerceAtLeast(0)
        val miniP = measurables.getOrNull(2)
            ?.measure(loose.copy(maxWidth = Constraints.Infinity))
            ?.takeIf { it.width + gap <= startX }
        val h = constraints.maxHeight
        layout(w, h) {
            miniP?.placeRelative(0, (h - miniP.height) / 2)
            startP.placeRelative(startX, (h - startP.height) / 2)
            trayP.placeRelative(w - trayP.width, (h - trayP.height) / 2)
        }
    }
}

/**
 * Finestre a sinistra, mini lettore a destra solo se ci sta per intero.
 * Le finestre hanno la precedenza (al massimo tutta la larghezza, poi scorrono).
 */
@Composable
private fun TaskbarMiddle(
    modifier: Modifier,
    windows: @Composable () -> Unit,
    mini: (@Composable () -> Unit)?,
) {
    Layout(
        modifier = modifier.clipToBounds(),
        content = {
            Box { windows() }
            if (mini != null) Box { mini() }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0)
        val win = measurables[0].measure(loose)
        val gap = 10.dp.roundToPx()
        val miniPlaceable = measurables.getOrNull(1)
            ?.measure(loose.copy(maxWidth = Constraints.Infinity))
            ?.takeIf { win.width + gap + it.width <= constraints.maxWidth }
        val height = maxOf(win.height, miniPlaceable?.height ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(constraints.maxWidth, height) {
            win.placeRelative(0, (height - win.height) / 2)
            miniPlaceable?.placeRelative(constraints.maxWidth - miniPlaceable.width, (height - miniPlaceable.height) / 2)
        }
    }
}

@Composable
private fun HomeButton(active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(width = 38.dp, height = 34.dp)
            .hoverClickable(
                shape = RoundedCornerShape(7.dp),
                rest = if (active) Fdc.accent.copy(alpha = 0.30f) else Color.Transparent,
                hover = if (active) Fdc.accent.copy(alpha = 0.38f) else Fdc.Hover,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Icona "griglia di app" 3x3.
        Canvas(Modifier.size(15.dp)) {
            val cell = size.width / 3f
            val r = cell * 0.28f
            for (i in 0..2) for (j in 0..2) {
                drawCircle(Color.White, r, Offset(cell * (i + 0.5f), cell * (j + 0.5f)))
            }
        }
    }
}

@Composable
private fun RunningAppButton(
    app: AppInfo?,
    window: OpenWindow,
    isActive: Boolean,
    onClick: () -> Unit,
    onHover: ((Pair<OpenWindow, Float>?) -> Unit)? = null,
) {
    var centerX by remember { mutableStateOf(0f) }
    val source = remember { MutableInteractionSource() }
    Column(
        Modifier
            .then(
                if (onHover == null) Modifier else Modifier
                    .onGloballyPositioned { centerX = it.positionInRoot().x + it.size.width / 2f }
                    .pointerInput(window) {
                        awaitPointerEventScope {
                            while (true) {
                                when (awaitPointerEvent().type) {
                                    PointerEventType.Enter -> onHover(window to centerX)
                                    PointerEventType.Exit -> onHover(null)
                                    else -> Unit
                                }
                            }
                        }
                    },
            )
            .size(width = 40.dp, height = 36.dp)
            .hoverSurface(
                source,
                shape = RoundedCornerShape(7.dp),
                rest = if (isActive) Color.White.copy(alpha = 0.10f) else Color.Transparent,
                hover = if (isActive) Color.White.copy(alpha = 0.14f) else Fdc.Hover,
            )
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (app != null) {
            Image(app.icon, contentDescription = app.label, modifier = Modifier.size(24.dp))
        } else {
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(FieldColor),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    window.packageName.substringAfterLast('.').take(1).uppercase(),
                    color = Color.White,
                    fontSize = 11.sp,
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        // Indicatore: puntino = finestra aperta, trattino d'accento più lungo = in primo piano.
        Box(
            Modifier
                .width(if (isActive) 16.dp else 6.dp)
                .height(3.dp)
                .clip(CircleShape)
                .background(if (isActive) Fdc.accent else Color.White.copy(alpha = 0.45f))
        )
    }
}

@Composable
private fun AppDrawer(
    apps: List<AppInfo>,
    query: String,
    searchSelection: Pair<Int, Int>?,
    onSearchClick: () -> Unit,
    onLaunch: (AppInfo) -> Unit,
    onSecondaryClick: (AppInfo, Offset) -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier
            .width(600.dp)
            .heightIn(max = 640.dp)
            .glassPanel(RoundedCornerShape(20.dp), DrawerColor, elevation = 24.dp)
            // Assorbe i click sul pannello (non devono chiudere il menu).
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .padding(16.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(glassColor(FieldColor))
                .clickable(onClick = onSearchClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SearchIcon()
            Spacer(Modifier.width(10.dp))
            if (query.isEmpty() && searchSelection == null) {
                Text(
                    "Cerca app… (clicca e scrivi dal telefono)",
                    color = Color(0xFF8A8F99),
                    fontSize = 15.sp,
                    maxLines = 1,
                )
            } else {
                Text(
                    formatEditableText(query, searchSelection),
                    color = Color.White,
                    fontSize = 15.sp,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        if (apps.isEmpty()) {
            Text(
                "Nessuna app trovata",
                color = Color(0xFF8A8F99),
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                textAlign = TextAlign.Center,
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(5),
                modifier = Modifier.weight(1f, fill = false),
                contentPadding = PaddingValues(bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(apps, key = { it.key }) { app ->
                    var center by remember { mutableStateOf(Offset.Zero) }
                    Column(
                        Modifier
                            .onGloballyPositioned {
                                center = it.positionInRoot() +
                                    Offset(it.size.width / 2f, it.size.height / 2f)
                            }
                            .clip(RoundedCornerShape(12.dp))
                            .combinedClickable(
                                onClick = { onLaunch(app) },
                                onLongClick = { onSecondaryClick(app, center) },
                            )
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Image(app.icon, contentDescription = null, modifier = Modifier.size(48.dp))
                        Spacer(Modifier.height(6.dp))
                        Text(
                            app.label,
                            color = Color.White,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchIcon() {
    Canvas(Modifier.size(18.dp)) {
        val stroke = 2.dp.toPx()
        val r = size.width * 0.32f
        val c = Offset(r + stroke, r + stroke)
        drawCircle(Color(0xFFB0B4BC), r, c, style = Stroke(stroke))
        drawLine(
            Color(0xFFB0B4BC),
            Offset(c.x + r * 0.7f, c.y + r * 0.7f),
            Offset(size.width - stroke / 2, size.height - stroke / 2),
            strokeWidth = stroke,
        )
    }
}

/**
 * Ora corrente aggiornata allo scatto di ogni minuto (l'orologio mostra solo ore e minuti):
 * 60 volte meno ridisegni che aggiornarla ogni secondo.
 */
@Composable
fun rememberMinuteClock(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalDateTime.now()
            val msToNextMinute = 60_000L - (System.currentTimeMillis() % 60_000L)
            delay(msToNextMinute + 50)
        }
    }
    return now
}

@Composable
private fun Clock() {
    val now = rememberMinuteClock()
    Column(horizontalAlignment = Alignment.End) {
        Text(
            now.format(DateTimeFormatter.ofPattern("HH:mm")),
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 13.sp,
        )
        Text(
            now.format(DateTimeFormatter.ofPattern("EEE d MMM")),
            color = Fdc.Text2,
            fontSize = 10.sp,
            lineHeight = 11.sp,
        )
    }
}

/**
 * Temperatura del telefono accanto alla batteria: la scocca con Shizuku, altrimenti la batteria.
 * Arancione/rossa quando il telefono scalda (o Android segnala surriscaldamento).
 */
@Composable
private fun TemperatureIndicator() {
    PhoneStatus.Poll()
    val s = PhoneStatus.snapshot
    val t = s.shownTemp ?: return
    val hot = s.thermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE || t >= 45f
    val warm = s.thermalStatus >= android.os.PowerManager.THERMAL_STATUS_MODERATE || t >= 40f
    Spacer(Modifier.width(8.dp))
    Text(
        "${t.roundToInt()}°",
        color = when {
            hot -> Color(0xFFFF6B6B)
            warm -> Color(0xFFFFB74D)
            else -> Color(0xFFB0B4BC)
        },
        fontSize = 11.sp,
    )
}

@Composable
private fun BatteryIndicator() {
    val context = LocalContext.current.applicationContext
    var level by remember { mutableStateOf<Int?>(null) }
    var charging by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent) {
                val raw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (raw >= 0 && scale > 0) level = raw * 100 / scale
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    val pct = level ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.width(20.dp).height(10.dp)) {
            val stroke = 1.5.dp.toPx()
            val bodyW = size.width - 3.dp.toPx()
            drawRoundRect(
                Color.White, size = Size(bodyW, size.height),
                cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(stroke),
            )
            drawRect(
                Color.White,
                topLeft = Offset(bodyW, size.height * 0.3f),
                size = Size(3.dp.toPx() - stroke / 2, size.height * 0.4f),
            )
            val fillColor = when {
                charging -> Color(0xFF6BD48A)
                pct <= 15 -> Color(0xFFFF6B6B)
                else -> Color.White
            }
            val inset = stroke * 1.6f
            drawRect(
                fillColor,
                topLeft = Offset(inset, inset),
                size = Size((bodyW - inset * 2) * pct / 100f, size.height - inset * 2),
            )
        }
        Spacer(Modifier.width(5.dp))
        // In carica la batteria è verde (prima c'era anche l'emoji ⚡, diversa da telefono a telefono).
        Text("$pct%", color = Color.White, fontSize = 11.sp)
    }
}
