package it.brm4t.desktopmode.presentation

import android.app.ActivityOptions
import android.os.Build
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowColumn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import it.brm4t.desktopmode.desktop.openNotificationAccessOnPhone
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.CursorController
import it.brm4t.desktopmode.desktop.DesktopNotification
import it.brm4t.desktopmode.desktop.NotificationControl
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.desktop.ScreenChoice
import it.brm4t.desktopmode.desktop.ScreenLayout
import it.brm4t.desktopmode.desktop.WidgetController
import it.brm4t.desktopmode.ui.CursorOverlay
import it.brm4t.desktopmode.ui.ContextMenuLayer
import it.brm4t.desktopmode.ui.MenuAction
import it.brm4t.desktopmode.ui.FdcIcons
import it.brm4t.desktopmode.ui.StartAction
import it.brm4t.desktopmode.ui.StartRecent
import it.brm4t.desktopmode.ui.hoverSurface
import it.brm4t.desktopmode.ui.theme.Fdc
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import it.brm4t.desktopmode.ui.DarkGlassWallpaper
import it.brm4t.desktopmode.ui.DesktopShell
import it.brm4t.desktopmode.ui.LocalGlass
import it.brm4t.desktopmode.ui.GlassSource
import it.brm4t.desktopmode.ui.LocalMica
import it.brm4t.desktopmode.ui.MicaBackdrop
import it.brm4t.desktopmode.ui.micaOf
import it.brm4t.desktopmode.ui.drawWallpaperImage
import it.brm4t.desktopmode.ui.drawWallpaperPreset
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.runtime.CompositionLocalProvider
import it.brm4t.desktopmode.ui.NotificationPanel
import it.brm4t.desktopmode.ui.NotificationPopupCard
import it.brm4t.desktopmode.ui.NotificationReply
import it.brm4t.desktopmode.ui.NowPlayingMini
import it.brm4t.desktopmode.ui.TASKBAR_HEIGHT_DP
import it.brm4t.desktopmode.ui.WidgetColumn
import it.brm4t.desktopmode.ui.WidgetPicker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private const val EDGE_PX = 6

/** Durata del popup di una notifica nuova (senza cursore sopra). */
private const val NOTIFICATION_POPUP_MS = 3_000L

/**
 * Plancia della modalità Presentazione: funziona su qualsiasi schermo esterno
 * (Miracast, HDMI in duplicazione, Chromecast…) perché è tutta grafica nostra.
 * Contiene widget, finestre delle app interne, taskbar, menu app, notifiche e cursore.
 */
@Composable
fun PresentationDesktop(
    controller: PresentationController,
    cursor: CursorController,
    widgets: WidgetController,
    /** Plancia usata direttamente sul telefono con le dita: niente cursore, barra sempre visibile. */
    touchMode: Boolean = false,
    /** Pulsanti in più nella barra (sul telefono: tocco/touchpad, torna al launcher). */
    trayExtras: (@Composable () -> Unit)? = null,
    /** Monitor di questa plancia (uniqueId); null = plancia unica (telefono). */
    screenKey: String? = null,
    /** Display di questa plancia: il cursore si disegna solo dove si trova. */
    displayId: Int? = null,
) {
    val context = LocalContext.current
    // Due monitor: ogni plancia mostra le sue finestre; icone, widget e taskbar dove scelto in "Schermi".
    val multi = screenKey != null && controller.screens.size > 1
    val number = controller.screenNumber(screenKey)
    fun shows(choice: ScreenChoice) =
        !multi || choice == ScreenChoice.BOTH || (choice == ScreenChoice.FIRST) == (number == 1)
    val taskbarHere = !multi || number == 1 || ScreenLayout.taskbarOnBoth

    // Sfondo personalizzato (scelto in Foto con "Usa come sfondo"), se va su questo monitor.
    LaunchedEffect(Unit) { DesktopWallpaper.ensureLoaded(context) }
    val wallpaper = DesktopWallpaper.image?.takeIf { shows(ScreenLayout.wallpaperOn) }

    // Effetto vetro: sfondo, icone, widget e finestre sono la "sorgente" che taskbar e pannelli
    // mostrano sfocata (acrilico); barre del titolo e menu nelle finestre usano lo sfondo
    // pre-sfocato (Mica). Ogni plancia (monitor) ha la sua sorgente. Vetro spento = niente.
    val glassOn = DisplaySettings.glassOnDesktop
    val hazeState = rememberHazeState()
    val glass = hazeState.takeIf { glassOn }
    val micaImage by produceState<ImageBitmap?>(null, wallpaper, glassOn) {
        value = if (wallpaper != null && glassOn) withContext(Dispatchers.Default) { micaOf(wallpaper) } else null
    }
    val mica = if (glassOn && DisplaySettings.micaOn) MicaBackdrop(micaImage) else null
    CompositionLocalProvider(LocalGlass provides glass, LocalMica provides mica) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                // Ogni pressione sulla plancia (prima che la gestiscano i figli): se si stava
                // scrivendo nella barra indirizzi e si clicca altrove, la barra esce dalla modifica.
                .pointerInput(controller) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press) {
                                event.changes.firstOrNull()?.let { controller.onPointerDown(it.position) }
                            }
                        }
                    }
                },
        ) {
            val density = LocalDensity.current
            val barPx = with(density) { TASKBAR_HEIGHT_DP.dp.roundToPx() }
            val screenH = constraints.maxHeight
            // Le finestre usano tutto lo schermo: la barra si nasconde e, quando c'è, sta sopra.
            // Con la barra sempre visibile le finestre ingrandite si fermano sopra di lei.
            val barLocked = ScreenLayout.taskbarLocked && taskbarHere
            val area = IntSize(constraints.maxWidth, if (barLocked) (screenH - barPx).coerceAtLeast(1) else screenH)
            val widthDp = maxWidth.value
            SideEffect {
                screenKey?.let { k -> controller.screens.firstOrNull { it.key == k }?.areaSize = area }
                if (screenKey == null || number == 1) {
                    controller.areaSize = area
                    controller.areaWidthDp = widthDp
                }
            }

            // Menu tasto destro (pressione lunga) su un'icona del desktop.
            var iconMenu by remember { mutableStateOf<Pair<it.brm4t.desktopmode.data.AppInfo, androidx.compose.ui.geometry.Offset>?>(null) }
            val desktopIcons = ScreenLayout.sortedIcons(controller.apps) { it.packageName }
            // Icona selezionata col clic singolo (solo con "un clic seleziona, doppio clic apre").
            var selectedIcon by remember { mutableStateOf<String?>(null) }
            val doubleClick = ScreenLayout.iconDoubleClick
            if (!doubleClick && selectedIcon != null) selectedIcon = null
            // Finestra in primo piano su questa plancia.
            val top = controller.topWindowOn(screenKey)
            // Schermo stretto (telefono in verticale): i widget partono nascosti.
            val narrow = maxWidth < 600.dp

            // Sorgente del vetro: tutto quello che sta sotto taskbar, menu e pannelli.
            GlassSource(glass, Modifier.fillMaxSize()) {
                // Sfondo sotto a tutto. Senza immagine, col vetro acceso: sfumato quasi nero
                // (sul nero pieno il vetro non si vede).
                if (wallpaper != null) {
                    Image(
                        wallpaper,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    // Sfondo predefinito scelto nelle ⚙ (di serie lo sfumato scuro; "Nero" = nero pieno).
                    DarkGlassWallpaper()
                }

                // Sfondo che le icone di vetro mostrano sfocato dietro di sé: lo stesso disegnato qui sopra.
                val preset = DisplaySettings.wallpaperPreset
                val iconBackdrop = remember(wallpaper, preset) {
                    it.brm4t.desktopmode.ui.IconBackdrop { screen ->
                        if (wallpaper != null) drawWallpaperImage(wallpaper, screen) else drawWallpaperPreset(preset, screen)
                    }
                }

                // Clic sul desktop vuoto = toglie la selezione. Solo quando c'è un'icona selezionata:
                // altrimenti lo sfondo resta come prima, senza niente che prenda i tocchi.
                if (selectedIcon != null) {
                    Box(Modifier.fillMaxSize().pointerInput(Unit) {
                        detectTapGestures { selectedIcon = null }
                    })
                }

                // Icone delle app interne sul desktop, in alto a sinistra come su un PC.
                // Finito lo spazio in basso (sopra la taskbar) si continua in una nuova colonna.
                if (shows(ScreenLayout.iconsOn)) CompositionLocalProvider(
                    it.brm4t.desktopmode.ui.LocalIconBackdrop provides iconBackdrop,
                ) { FlowColumn(
                    Modifier
                        .align(Alignment.TopStart)
                        .fillMaxHeight()
                        .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = (TASKBAR_HEIGHT_DP + 8).dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    desktopIcons.forEach { app ->
                        var center by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                        val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                        Column(
                            Modifier
                                // Cella fissa (icona + due righe di nome): la griglia resta allineata
                                // anche quando un nome va su due righe e l'altro su una.
                                .size(width = 88.dp, height = 104.dp)
                                .onGloballyPositioned {
                                    center = it.positionInRoot() + androidx.compose.ui.geometry.Offset(it.size.width / 2f, it.size.height / 2f)
                                }
                                // Velo al passaggio del mouse (più marcato se premuta o col menu aperto).
                                .hoverSurface(
                                    source,
                                    shape = RoundedCornerShape(8.dp),
                                    rest = when {
                                        selectedIcon == app.packageName -> Fdc.accent.copy(alpha = 0.22f)
                                        iconMenu?.first == app -> Fdc.Pressed
                                        else -> Color.Transparent
                                    },
                                )
                                .combinedClickable(
                                    interactionSource = source,
                                    indication = null,
                                    onClick = {
                                        if (doubleClick) selectedIcon = app.packageName else controller.launch(app)
                                    },
                                    // Con onDoubleClick il clic singolo arriva solo dopo l'attesa del
                                    // doppio: per questo lo si passa solo nella modalità a doppio clic.
                                    onDoubleClick = if (doubleClick) {
                                        {
                                            selectedIcon = null
                                            controller.launch(app)
                                        }
                                    } else null,
                                    onLongClick = {
                                        if (doubleClick) selectedIcon = app.packageName
                                        iconMenu = app to center
                                    },
                                )
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            it.brm4t.desktopmode.ui.AppIcon(app, 52.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                app.label,
                                color = Color.White,
                                fontSize = 12.sp,
                                lineHeight = 15.sp,
                                textAlign = TextAlign.Center,
                                // Al massimo due righe: un nome lungo non spinge in basso le altre icone.
                                maxLines = 2,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                // Ombra un filo spostata in basso: il nome si legge anche su uno sfondo chiaro.
                                style = androidx.compose.ui.text.TextStyle(
                                    shadow = androidx.compose.ui.graphics.Shadow(
                                        Color.Black.copy(alpha = 0.9f),
                                        offset = androidx.compose.ui.geometry.Offset(0f, 1.5f),
                                        blurRadius = 5f,
                                    ),
                                ),
                            )
                        }
                    }
                } }

                // Widget a destra: su uno schermo stretto (telefono in verticale) coprono le icone,
                // quindi partono nascosti; un tasto li mostra e li nasconde.
                var widgetsShown by remember(narrow) { mutableStateOf(!narrow) }
                if (shows(ScreenLayout.widgetsOn)) {
                    if (widgetsShown) {
                        WidgetColumn(
                            widgetIds = DesktopSession.widgetIds,
                            host = widgets.host,
                            manager = widgets.manager,
                            onAddClick = widgets::openPicker,
                            onRemove = widgets::remove,
                            onMove = DesktopSession::moveWidget,
                            onHide = { widgetsShown = false },
                            modifier = Modifier.align(Alignment.TopEnd),
                        )
                    } else {
                        val count = DesktopSession.widgetIds.size
                        Text(
                            if (count > 0) "◂ Widget ($count)" else "◂ Widget",
                            color = Color(0xFFB0B4BC),
                            fontSize = 12.sp,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 16.dp, end = 16.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.07f))
                                .clickable { widgetsShown = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                // Finestre: l'ordine della lista è l'ordine di sovrapposizione (ultima = in alto).
                // key FUORI dall'if: solo così Compose riconosce la stessa finestra quando l'ordine
                // cambia (porta in primo piano, Alt+Tab) e la sposta invece di ricrearla. Con la key
                // dentro l'if la finestra veniva ricreata: per un attimo si vedeva il desktop.
                controller.windows.forEach { w ->
                    key(w.id) { if (controller.isOn(w, screenKey)) {
                        // Trascinando sul bordo: dove andrà la finestra, sotto la finestra stessa.
                        if (w === controller.draggingWindow) controller.snapPreview?.let { SnapPreview(it, area) }
                        WindowFrame(
                            window = w,
                            isActive = w === top,
                            area = area,
                            controller = controller,
                            // FireBrowser: le schede stanno nella barra del titolo, come in Chrome.
                            titleContent = when (val s = w.state) {
                                is FireState -> if (s.webApp == null) { { FireTabs(s) } } else null
                                else -> null
                            },
                        ) {
                            when (w.appId) {
                                APP_FIRE -> FireBrowserApp(w, controller)
                                APP_FILES -> FilesApp(w, controller)
                                APP_NOTES -> NotesApp(w, controller)
                                APP_IMAGE -> ImageViewerApp(w)
                                APP_MEDIA -> MediaPlayerApp(w)
                                APP_TONDINO -> TondinoApp(w, controller)
                                APP_KART -> KartApp(w, controller)
                                APP_SCREENS -> ScreensApp(w, controller)
                                APP_INSTALLER -> InstallerApp(w)
                                APP_TASKS -> TasksApp(w, controller)
                                APP_TERMINAL -> TerminalApp(w, controller)
                                APP_WEBAPP_EDIT -> WebAppEditorApp(w, controller)
                                APP_MINIAPP -> MiniAppInstallerApp(w, controller)
                APP_MINIAPPS -> MiniAppsHubApp(w, controller)
        APP_ASSISTANT -> AssistantApp(w, controller)
                                APP_PDF -> PdfViewerApp(w)
                                APP_ARCHIVE -> ArchiveApp(w, controller)
                                // Web app: FireBrowser senza schede né barra degli indirizzi.
                                else -> if (w.state is FireState) FireBrowserApp(w, controller)
                            }
                        }
                    } }
                }
            }

            // Selettore Alt+Tab sullo schermo del cursore.
            if (controller.switcherWindows != null &&
                (screenKey == null || controller.switcherScreen == null || controller.switcherScreen == screenKey)
            ) {
                WindowSwitcher(controller)
            }

            // Menu dell'icona sopra le finestre (non resta coperto): web app e posizione dell'icona.
            iconMenu?.let { (app, anchor) ->
                val webApp = WebApps.byAppId(app.packageName.removePrefix(INTERNAL_PREFIX))
                val ids = desktopIcons.map { it.packageName }
                val index = ids.indexOf(app.packageName)
                fun move(to: Int) {
                    val list = ids.toMutableList()
                    list.removeAt(index)
                    list.add(to.coerceIn(0, list.size), app.packageName)
                    ScreenLayout.updateIconOrder(list)
                }
                ContextMenuLayer(
                    anchor = anchor,
                    actions = buildList {
                        add(MenuAction("Apri", FdcIcons.Forward) { controller.launch(app) })
                        if (index > 0) {
                            add(MenuAction("Sposta prima", FdcIcons.ChevronUp, separatorBefore = true) { move(index - 1) })
                            add(MenuAction("Sposta all'inizio", FdcIcons.Up) { move(0) })
                        }
                        if (index in 0 until ids.lastIndex) {
                            add(MenuAction("Sposta dopo", FdcIcons.ChevronDown, separatorBefore = index == 0) { move(index + 1) })
                            add(MenuAction("Sposta in fondo", FdcIcons.Down) { move(ids.size) })
                        }
                        if (webApp != null) {
                            add(MenuAction("Modifica nome e icona", FdcIcons.Edit, separatorBefore = true) {
                                controller.open(APP_WEBAPP_EDIT, WebAppDraft.forEdit(webApp))
                            })
                            add(MenuAction("Elimina", FdcIcons.Trash, danger = true) { controller.removeWebApp(webApp) })
                        }
                    },
                    onDismiss = { iconMenu = null },
                )
            }

            // --- Taskbar che si nasconde: 1 s dopo che il cursore la lascia, torna sul bordo basso ---
            // Con un video a schermo intero resta nascosta:
            // - sulla TV ricompare tenendo il cursore sul bordo basso per 600 ms
            // - sul telefono ricompare subito all'uscita dallo schermo intero o toccando/trascinando la tacca in basso.
            val immersive = top?.immersive == true
            var taskbarVisible by remember { mutableStateOf(true) }
            var cursorOverBar by remember { mutableStateOf(false) }
            val panelsOpen = controller.panelsOpenOn(screenKey)
            val drawerHere = controller.drawerOpen && controller.panelHere(screenKey)
            val notificationsHere = controller.notificationsOpen && controller.panelHere(screenKey)
            LaunchedEffect(immersive, touchMode) {
                if (immersive) {
                    taskbarVisible = false
                    cursorOverBar = false
                } else if (touchMode) {
                    taskbarVisible = true
                }
            }
            // Il fondo dello schermo per il cursore: se la sua altezza e quella della plancia non coincidono
            // (es. risoluzione cambiata mentre il monitor era collegato) vale la più bassa, così il bordo
            // si raggiunge sempre.
            fun bottomFor(): Int {
                val h = cursor.displaySize.height
                return if (h > 0) minOf(screenH, h) else screenH
            }
            LaunchedEffect(screenH, barPx, touchMode) {
                if (touchMode) return@LaunchedEffect
                snapshotFlow { cursorOn(cursor, displayId) && cursor.position.y >= bottomFor() - barPx }.collect { over ->
                    cursorOverBar = over
                }
            }
            LaunchedEffect(barLocked, immersive) {
                if (barLocked && !immersive) taskbarVisible = true
            }
            LaunchedEffect(screenH, touchMode, immersive) {
                if (touchMode) return@LaunchedEffect
                snapshotFlow { cursorOn(cursor, displayId) && cursor.position.y >= bottomFor() - EDGE_PX }
                    .collectLatest { atEdge ->
                        if (!atEdge) return@collectLatest
                        if (immersive && !taskbarVisible) delay(600)
                        taskbarVisible = true
                    }
            }
            LaunchedEffect(cursorOverBar, panelsOpen, taskbarVisible, touchMode, immersive, barLocked) {
                val hideDelay = if (immersive) 3_000L else 1_000L
                if (barLocked && !immersive) return@LaunchedEffect
                if (taskbarVisible && !cursorOverBar && !panelsOpen && (!touchMode || immersive)) {
                    delay(hideDelay)
                    taskbarVisible = false
                }
            }

            DesktopShell(
                apps = controller.apps,
                // Anche i visualizzatori (Foto, Lettore, Installa app...): senza, i loro pulsanti restavano senza icona.
                windowApps = controller.taskbarApps,
                openWindows = controller.taskbarEntries(screenKey),
                // Nessuna finestra in primo piano (tutte ridotte): un pulsante che non corrisponde a niente.
                activeWindow = controller.taskbarActive(screenKey) ?: it.brm4t.desktopmode.desktop.OpenWindow("", ""),
                drawerOpen = drawerHere,
                taskbarVisible = taskbarVisible && taskbarHere,
                query = controller.searchQuery,
                searchSelection = controller.searchSelection,
                onHome = { controller.toggleWindows(screenKey) },
                onDismissDrawer = controller::closePanels,
                onSearchClick = { controller.requestKeyboard(controller.searchTarget) },
                onLaunch = { app ->
                    controller.launch(app)
                },
                onSwitch = controller::switchTo,
                isPinned = { false },
                onTogglePin = {},
                onAppInfo = {},
                notificationsOpen = notificationsHere,
                notificationCount = DesktopSession.notifications.size + FireWebNotifications.items.size,
                onBell = { controller.toggleNotifications(screenKey) },
                nowPlayingMini = DesktopSession.nowPlaying?.let { np ->
                    { NowPlayingMini(np, DesktopSession.notificationControl) }
                },
                notificationPanel = { modifier ->
                    // Notifiche dei siti di FireBrowser in cima, insieme a quelle del telefono.
                    val web = FireWebNotifications.items
                    val phoneControl = DesktopSession.notificationControl
                    NotificationPanel(
                        hasAccess = phoneControl != null || web.isNotEmpty(),
                        notifications = web + DesktopSession.notifications,
                        nowPlaying = DesktopSession.nowPlaying,
                        control = webAwareControl(phoneControl),
                        apps = DesktopSession.apps + controller.apps,
                        onOpen = { n ->
                            if (FireWebNotifications.isWebKey(n.key)) FireWebNotifications.click(n.key) else openOnPhone(n, controller)
                        },
                        onGrantAccess = {
                            controller.closePanels()
                            openNotificationAccessOnPhone(context)
                        },
                        modifier = modifier,
                        // Pulsanti delle notifiche e risposta rapida scritta dal telefono.
                        reply = NotificationReply(
                            replyingKey = controller.replyingTo?.first?.key,
                            text = controller.replyText,
                            onAction = controller::notificationAction,
                            onEdit = controller::editReply,
                            onSend = { controller.sendReply() },
                            onCancel = controller::cancelReply,
                        ),
                    )
                },
                showAppMenu = false,
                // Menu Start: app fissate (tasto destro → Fissa/Togli), file aperti di recente, riga in basso.
                startPins = DesktopSession.startPins,
                onToggleStartPin = { app, shown -> DesktopSession.toggleStartPin(app.key, shown) },
                startRecents = startRecents(controller),
                startFooter = listOf(
                    StartAction("Impostazioni", FdcIcons.Settings, "Impostazioni") {
                        controller.closePanels()
                        controller.open(APP_SCREENS)
                    },
                    StartAction("File", FdcIcons.Folder, "File") {
                        controller.closePanels()
                        controller.open(APP_FILES)
                    },
                ),
                trayExtras = trayExtras,
                // Anteprime solo col cursore (sul telefono touch non c'è "passaggio del mouse").
                windowPreview = if (touchMode) null else { entry, closePreview ->
                    WindowPreviewCard(controller, entry, onClosed = closePreview)
                },
            )

            // In "Lancia su telefono" durante un video a schermo intero: tacca discreta in basso per far riapparire la barra.
            if (touchMode && immersive && !taskbarVisible && !panelsOpen) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .width(96.dp)
                        .height(22.dp)
                        .clickable { taskbarVisible = true }
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { _, dragAmount ->
                                if (dragAmount < -4f) taskbarVisible = true
                            }
                        },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(
                        Modifier
                            .padding(bottom = 5.dp)
                            .width(42.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.45f)),
                    )
                }
            }

            // Popup della notifica appena arrivata (come in Windows): in basso a destra sul monitor dove
            // sta il cursore, in alto sul telefono. Sparisce dopo 3 s, ma non col cursore sopra o mentre
            // si risponde. La ✕ chiude solo il popup: la notifica resta nel pannello.
            val popup = DesktopSession.notificationPopup
            if (popup != null && !notificationsHere && (!multi || cursorOn(cursor, displayId))) {
                val replying = controller.replyingTo?.first?.key == popup.key
                var hovered by remember(popup) { mutableStateOf(false) }
                LaunchedEffect(popup, hovered, replying) {
                    if (hovered || replying) return@LaunchedEffect
                    delay(NOTIFICATION_POPUP_MS)
                    if (DesktopSession.notificationPopup === popup) DesktopSession.notificationPopup = null
                }
                NotificationPopupCard(
                    n = popup,
                    app = (DesktopSession.apps + controller.apps).firstOrNull { it.packageName == popup.packageName },
                    onOpen = {
                        DesktopSession.notificationPopup = null
                        if (FireWebNotifications.isWebKey(popup.key)) FireWebNotifications.click(popup.key) else openOnPhone(popup, controller)
                    },
                    onClose = {
                        if (replying) controller.cancelReply()
                        DesktopSession.notificationPopup = null
                    },
                    reply = NotificationReply(
                        replyingKey = controller.replyingTo?.first?.key,
                        text = controller.replyText,
                        onAction = controller::notificationAction,
                        onEdit = controller::editReply,
                        onSend = { if (controller.sendReply()) DesktopSession.notificationPopup = null },
                        onCancel = controller::cancelReply,
                    ),
                    modifier = Modifier
                        .align(if (touchMode) Alignment.TopCenter else Alignment.BottomEnd)
                        .padding(
                            top = 12.dp,
                            end = 12.dp,
                            start = 12.dp,
                            bottom = (TASKBAR_HEIGHT_DP + 12).dp,
                        )
                        .pointerInput(popup) {
                            awaitPointerEventScope {
                                while (true) {
                                    when (awaitPointerEvent().type) {
                                        PointerEventType.Enter -> hovered = true
                                        PointerEventType.Exit -> hovered = false
                                    }
                                }
                            }
                        },
                )
            }

            if (widgets.pickerOpen && shows(ScreenLayout.widgetsOn)) {
                WidgetPicker(
                    providers = widgets.providers,
                    onPick = { widgets.add(it.info) },
                    onDismiss = widgets::closePicker,
                )
            }


            // "Identifica" dall'app Schermi: numero grande al centro di ogni monitor per 3 secondi.
            if (screenKey != null) {
                var identifying by remember { mutableStateOf(false) }
                val request = controller.identifyRequest
                LaunchedEffect(request) {
                    if (request == 0) return@LaunchedEffect
                    identifying = true
                    delay(3_000)
                    identifying = false
                }
                if (identifying) {
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(220.dp)
                            .clip(RoundedCornerShape(32.dp))
                            .background(Fdc.accentFill.copy(alpha = 0.8f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(number.toString(), color = Color.White, fontSize = 140.sp)
                    }
                }
            }

            // Il cursore sta sopra a tutto (sul telefono si usano le dita); con due monitor solo dove si trova.
            if (!touchMode && (displayId == null || cursor.displayId == displayId)) CursorOverlay(cursor)
        }
    }
}

/** Comandi del pannello notifiche: le notifiche dei siti si chiudono in FireBrowser, le altre sul telefono. */
private fun webAwareControl(phone: NotificationControl?): NotificationControl = object : NotificationControl {
    override fun dismiss(key: String) {
        if (FireWebNotifications.isWebKey(key)) FireWebNotifications.dismiss(key) else phone?.dismiss(key)
    }

    override fun dismissAll() {
        FireWebNotifications.dismissAll()
        phone?.dismissAll()
    }

    override fun playPause() { phone?.playPause() }
    override fun next() { phone?.next() }
    override fun previous() { phone?.previous() }
}

/** true se il cursore è su questo display (sempre, con una plancia sola). */
private fun cursorOn(cursor: CursorController, displayId: Int?) =
    displayId == null || cursor.displayId == displayId

/** In Presentazione le app del telefono restano sul telefono: la notifica si apre lì. */
/** File aperti di recente (ancora esistenti) per il menu Start, con l'icona del tipo e quando. */
private fun startRecents(controller: PresentationController): List<StartRecent> {
    val today = java.time.LocalDate.now()
    val time = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
    val day = java.time.format.DateTimeFormatter.ofPattern("d MMM")
    return DesktopSession.recentFiles.mapNotNull { r ->
        val f = java.io.File(r.path)
        if (!f.exists()) return@mapNotNull null
        val at = java.time.Instant.ofEpochMilli(r.time).atZone(java.time.ZoneId.systemDefault())
        val date = at.toLocalDate()
        val detail = when (date) {
            today -> "Oggi, " + at.format(time)
            today.minusDays(1) -> "Ieri, " + at.format(time)
            else -> at.format(day)
        }
        val icon = when (FileKind.of(f)) {
            FileKind.IMAGE -> FdcIcons.Image
            FileKind.MEDIA -> FdcIcons.Film
            FileKind.PDF -> FdcIcons.Doc
            FileKind.ZIP -> FdcIcons.Zip
            FileKind.TRACK -> FdcIcons.Gamepad
            FileKind.TEXT -> FdcIcons.Note
            FileKind.HTML -> FdcIcons.Globe
            FileKind.APK -> FdcIcons.Download
            FileKind.OTHER -> FdcIcons.File
        }
        StartRecent(f.name, detail, icon) {
            controller.closePanels()
            controller.openFile(f)
        }
    }
}

private fun openOnPhone(n: DesktopNotification, controller: PresentationController) {
    controller.closePanels()
    val pi = n.contentIntent ?: return
    try {
        val options = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
        pi.send(null, 0, null, null, null, null, options.toBundle())
    } catch (e: Exception) {
        Log.w("PresentationDesktop", "Apertura notifica fallita", e)
    }
    if (n.autoCancel) DesktopSession.notificationControl?.dismiss(n.key)
}

