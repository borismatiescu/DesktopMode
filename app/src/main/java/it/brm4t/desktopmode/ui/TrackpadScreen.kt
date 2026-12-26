package it.brm4t.desktopmode.ui

import it.brm4t.desktopmode.kde.KdeConnect
import android.os.SystemClock
import android.widget.Toast
import android.content.pm.ActivityInfo
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.unit.IntOffset
import it.brm4t.desktopmode.desktop.MediaAction
import it.brm4t.desktopmode.desktop.MediaKeys
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.R
import it.brm4t.desktopmode.desktop.CastMode
import kotlinx.coroutines.launch
import androidx.compose.foundation.combinedClickable
import it.brm4t.desktopmode.desktop.CursorController
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.desktop.OpenWindow
import it.brm4t.desktopmode.desktop.PresentationHost
import it.brm4t.desktopmode.desktop.SystemControl
import it.brm4t.desktopmode.desktop.TextTarget
import it.brm4t.desktopmode.desktop.ZoomShortcuts
import it.brm4t.desktopmode.presentation.PresentationController
import kotlin.math.abs
import kotlin.math.max

private const val TAP_TIMEOUT_MS = 250L
private const val DOUBLE_TAP_MS = 300L
/** Schermo bloccato: dopo quanto tasti e slider spariscono (resta tutto nero). */
private const val LOCKED_CONTROLS_MS = 4_000L

private val PanelColor = Color(0xFF1C1E24)
private val PanelBorder = Color(0xFF2E3138)

/**
 * Schermo del telefono quando è collegato un monitor:
 * - 1 dito: muove il cursore, tap = click
 * - tap + tieni premuto e trascina: drag (es. spostare una finestra)
 * - 2 dita: scroll, tap con 2 dita = tasto destro (pressione lunga)
 * - barra in basso: Tastiera, Finestre aperte, Home, Indietro
 */
@Composable
fun TrackpadScreen(
    cursor: CursorController,
    displayName: String,
    control: SystemControl?,
    onEnableAccessibility: () -> Unit,
    onOpenWindow: (OpenWindow) -> Unit,
    onKeyboardVisibilityChanged: (Boolean) -> Unit,
    onMirroring: () -> Unit,
    /** Chiude la connessione con la TV. */
    onDisconnect: () -> Unit,
    mode: CastMode,
    /** true se lo schermo non accetta app: la modalità App non è disponibile. */
    appsUnavailable: Boolean,
    onModeChange: (CastMode) -> Unit,
    /** Non null in modalità Presentazione: i pulsanti agiscono sulla plancia. */
    presentation: PresentationHost?,
    onOrientationChanged: () -> Unit,
    /** Schermo nero bloccato (lucchetto): la MainActivity abbassa la luminosità al minimo. */
    onScreenLockChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    var screenLocked by remember { mutableStateOf(false) }
    // TV scollegata o mirroring col blocco attivo: la luminosità torna normale.
    val lockCallback = androidx.compose.runtime.rememberUpdatedState(onScreenLockChanged)
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { if (screenLocked) lockCallback.value(false) }
    }
    var keyboardTarget by remember { mutableStateOf<TextTarget?>(null) }
    /** Riga dei tasti multimediali sopra il touchpad (tasto ♪). */
    // Aperta o chiusa resta salvata (anche riavviando l'app). Aprendola si richiedono i player del PC.
    val mediaKeysOpen = it.brm4t.desktopmode.desktop.DesktopSession.mediaKeysOpen
    LaunchedEffect(mediaKeysOpen, KdeConnect.connected?.id) { if (mediaKeysOpen) KdeConnect.refreshPcPlayers() }
    val sendMedia: (MediaAction) -> Unit = { MediaKeys.send(context, it) }
    var openWindows by remember { mutableStateOf<List<OpenWindow>?>(null) }
    /** Incrementato per rimostrare la tastiera di Android (pannello già aperto ma tastiera abbassata). */
    var showImeRequest by remember { mutableIntStateOf(0) }
    var openedAt by remember { mutableLongStateOf(0L) }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    val hostView = androidx.compose.ui.platform.LocalView.current

    // Telefono come puntatore col giroscopio (opzione nelle Impostazioni, icona in alto a destra del touchpad).
    PhonePointerEffect(connected = true)

    /** Opzione KDE scelta nel selettore: trackpad, tastiera e tasti in basso vanno al PC. */
    val kdeActive = KdeConnect.inputActive

    // Gioco in primo piano sulla TV: al posto del touchpad i comandi di gioco (finché non si sceglie il touchpad).
    val activeGame = (presentation as? PresentationController)?.activeGame
    // I comandi di gioco non si aprono MAI da soli: con un gioco in primo piano l'icona 🎮 diventa
    // rossa e li apre l'utente. Si ricorda per quale gioco sono aperti (un gioco nuovo parte chiuso).
    var gameControlsFor by remember { mutableStateOf<Any?>(null) }
    val gameTouchpad = activeGame == null || gameControlsFor !== activeGame
    /** Pad di navigazione sul telefono (fuori dai giochi), aperto col pulsante 🎮 del touchpad. */
    var navPad by remember { mutableStateOf(false) }
    /** Tastiera PC integrata aperta (anche senza un campo: i tasti vanno alla finestra). */
    var pcKeyboardOpen by remember { mutableStateOf(false) }
    /** Scelta della tastiera (pressione lunga sul tasto Tastiera). */
    var keyboardChooser by remember { mutableStateOf(false) }

    /** Tastiera PC: il campo ha finito (Invio, Esc, perso il focus) ma la tastiera resta. */
    fun detachTarget() {
        keyboardTarget?.onKeyboardClosed()
        keyboardTarget = null
    }

    fun closeKeyboard() {
        pcKeyboardOpen = false
        keyboardTarget?.onKeyboardClosed()
        keyboardTarget = null
        // Prima abbassiamo la tastiera, POI rendiamo la finestra non focalizzabile: al contrario
        // Android ignora la richiesta e la tastiera resta su finché non si clicca un altro campo.
        hostView.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(hostView.windowToken, 0)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            hostView.windowInsetsController?.hide(android.view.WindowInsets.Type.ime())
        }
        hostView.postDelayed({
            // Nel frattempo si è riaperta (clic su un altro campo): la finestra resta focalizzabile.
            if (keyboardTarget == null && !pcKeyboardOpen) onKeyboardVisibilityChanged(false)
        }, 250)
    }

    /** Apre la tastiera PC sul campo [target] (null = tasti alla finestra in primo piano). */
    fun openPcKeyboard(target: TextTarget?) {
        openWindows = null
        onKeyboardVisibilityChanged(true)
        pcKeyboardOpen = true
        if (keyboardTarget !== target) {
            keyboardTarget?.onKeyboardClosed()
            keyboardTarget = target
        }
        openedAt = SystemClock.uptimeMillis()
    }

    fun openKeyboard() {
        val target = presentation?.focusedTextField() ?: control?.focusedTextField()
        if (DesktopSession.pcKeyboard) {
            openPcKeyboard(target ?: keyboardTarget)
            return
        }
        if (target == null) {
            Toast.makeText(context, "Clicca prima su un campo di testo sul monitor", Toast.LENGTH_SHORT).show()
        } else {
            openWindows = null
            onKeyboardVisibilityChanged(true)
            if (keyboardTarget !== target) keyboardTarget?.onKeyboardClosed()
            keyboardTarget = target
            openedAt = SystemClock.uptimeMillis()
            showImeRequest++
        }
    }

    // Click sulla ricerca del menu app sul monitor: apre la tastiera del telefono.
    val keyboardRequest = DesktopSession.keyboardRequest
    var handledRequest by remember { mutableStateOf(keyboardRequest) }
    LaunchedEffect(keyboardRequest) {
        if (keyboardRequest != handledRequest) {
            handledRequest = keyboardRequest
            // Anche a tastiera aperta: un clic su un altro campo la ricollega a quello.
            openKeyboard()
        }
    }
    // Clic sulla TV fuori dalla barra indirizzi in modifica: chiudiamo la tastiera.
    val keyboardCloseRequest = DesktopSession.keyboardCloseRequest
    var handledClose by remember { mutableStateOf(keyboardCloseRequest) }
    LaunchedEffect(keyboardCloseRequest) {
        if (keyboardCloseRequest != handledClose) {
            handledClose = keyboardCloseRequest
            if (keyboardTarget != null) {
                if (pcKeyboardOpen) detachTarget() else closeKeyboard()
            }
        }
    }
    // Tastiera abbassata dall'utente (tasto Indietro / freccia giù della tastiera): chiudiamo
    // anche il pannello, così la barra indirizzi esce dalla modifica. Aspettiamo un attimo:
    // cambiando campo la tastiera può sparire e ricomparire subito.
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            imeWasVisible = true
        } else if (imeWasVisible) {
            kotlinx.coroutines.delay(400)
            imeWasVisible = false
            if (keyboardTarget != null) closeKeyboard()
        }
    }
    // Il campo sul monitor ha perso il focus (es. ricerca inviata): chiudiamo la tastiera.
    val keyboardDismiss = DesktopSession.keyboardDismiss
    var handledDismiss by remember { mutableStateOf(keyboardDismiss) }
    LaunchedEffect(keyboardDismiss) {
        if (keyboardDismiss != handledDismiss) {
            handledDismiss = keyboardDismiss
            // Passando da un campo all'altro arriva "chiudi" e subito dopo "apri": aspettiamo un attimo.
            val requestAtDismiss = DesktopSession.keyboardRequest
            kotlinx.coroutines.delay(250)
            // Solo i campi delle pagine web chiudono da soli, e non appena aperti.
            val target = keyboardTarget
            if (target != null && target.closedByField &&
                SystemClock.uptimeMillis() - openedAt > 800 &&
                DesktopSession.keyboardRequest == requestAtDismiss
            ) {
                // Tastiera PC: resta aperta, i tasti tornano alla finestra.
                if (pcKeyboardOpen) detachTarget() else closeKeyboard()
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            // Nero pieno: sugli schermi OLED i pixel neri sono spenti (meno consumo).
            // Col vetro: sfumato quasi nero (quasi tutti i pixel restano spenti lo stesso).
            .phoneBackdrop()
            .safeDrawingPadding()
            .padding(SCREEN_MARGIN),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val landscape = maxWidth > maxHeight

            val header: @Composable () -> Unit = {
                // Altezza fissa, uguale alla pagina senza monitor: collegando o scollegando non si sposta niente.
                Row(Modifier.fillMaxWidth().height(HEADER_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Collegato a: $displayName",
                        color = Color(0xFFB0B4BC),
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    // Due monitor: su quale si trova il cursore; toccando passa all'altro.
                    if (presentation != null && presentation.screenCount > 1) {
                        TextButton(onClick = { presentation.switchScreen() }) {
                            Icon(FdcIcons.Monitor, contentDescription = null, tint = Color(0xFFD5D8DE), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Schermo ${presentation.activeScreenNumber}", color = Color(0xFFD5D8DE), maxLines = 1)
                            Spacer(Modifier.width(6.dp))
                            Icon(FdcIcons.Swap, contentDescription = "Passa all'altro schermo", tint = Color(0xFFD5D8DE), modifier = Modifier.size(15.dp))
                        }
                    }
                    // Desktop nel browser: l'icona Trasmetti resta e apre codice e scelte del video.
                    if (it.brm4t.desktopmode.web.WebShare.active) {
                        Box(
                            Modifier
                                .size(HEADER_HEIGHT)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { it.brm4t.desktopmode.web.WebShare.dialogOpen = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_cast),
                                contentDescription = "Impostazioni della condivisione nel browser",
                                tint = Color(0xFFD5D8DE),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    // Esci = disconnetti dal monitor/TV.
                    ExitButton("Disconnetti") {
                        if (keyboardTarget != null) closeKeyboard()
                        onDisconnect()
                    }
                }
            }
            val modeRow: @Composable () -> Unit = {
                ModeRow(
                    mode = mode,
                    appsUnavailable = appsUnavailable,
                    onOrientationChanged = onOrientationChanged,
                    onModeChange = {
                        if (keyboardTarget != null) closeKeyboard()
                        openWindows = null
                        onModeChange(it)
                    },
                    thirdIsPhone = false,
                    onThird = {
                        if (keyboardTarget != null) closeKeyboard()
                        onMirroring()
                    },
                    showKde = true,
                )
            }
            val extras: @Composable () -> Unit = {
                // Festa di una mini-app: chi ha il telefono può giocare con lo stesso pad degli amici.
                if (PhonePartyPad.available) {
                    // Posto ancora tuo (pad chiuso col ✕): si torna al pad, o si esce e tornano tastiera e controller.
                    val held = it.brm4t.desktopmode.web.Party.phoneSeat != null
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (held) "🎮 Torna al pad (sei ancora in gioco)" else "🎮 Gioca anche tu col pad della festa",
                            color = Color.White,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .background(it.brm4t.desktopmode.ui.theme.Fdc.accentFill)
                                .clickable { PhonePartyPad.open = true }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                        if (held) {
                            Text(
                                "Esci dal pad",
                                color = Color.White,
                                fontSize = 14.sp,
                                modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF2E3138))
                                    .clickable { it.brm4t.desktopmode.web.Party.releasePhone() }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
                if (!pcKeyboardOpen) {
                    keyboardTarget?.let { target -> KeyboardPanel(target, onClose = ::closeKeyboard, showRequest = showImeRequest) }
                }
                if (control == null && presentation == null) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF3A2E12))
                            .padding(12.dp),
                    ) {
                        Text(
                            "Per controllare le finestre delle app attiva il servizio di accessibilità \"Forced Desktop Caster – cursore\".",
                            color = Color(0xFFFFE0A3),
                            fontSize = 13.sp,
                        )
                        TextButton(onClick = onEnableAccessibility) { Text("Apri impostazioni accessibilità") }
                    }
                }
            }
            val center: @Composable (Modifier) -> Unit = { modifier ->
                val windows = openWindows
                if (windows != null) {
                    OpenWindowsPanel(
                        windows = windows,
                        modifier = modifier,
                        onSelect = {
                            openWindows = null
                            onOpenWindow(it)
                        },
                        onSystemRecents = {
                            openWindows = null
                            control?.systemRecents()
                        },
                        onClose = { openWindows = null },
                    )
                } else if (activeGame != null && !gameTouchpad) {
                    // Comandi a tutto schermo (formato Xbox): li disegna lo strato sopra, qui niente.
                    if (activeGame.fullScreenControls) Box(modifier) else activeGame.PhoneControls(modifier, onTouchpad = { gameControlsFor = null })
                } else {
                    // Tasti multimediali (♪) sopra il touchpad.
                    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnimatedMediaKeysBar(mediaKeysOpen, onAction = sendMedia)
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(20.dp))
                                .background(phoneColor(Color.Black, Color(0x66000000)))
                                .border(1.dp, phoneColor(PanelBorder, PhoneGlassEdge), RoundedCornerShape(20.dp))
                                .phonePointerTouchWatch()
                                .trackpadGestures(
                                    cursor,
                                    // Tre dita: ↑ finestre/menu app, ↓ Home, ← Indietro, → altro monitor.
                                    onThreeFingerSwipe = { dir ->
                                        // PC collegato con KDE e scelto: i gesti vanno al PC.
                                        val toPc = KdeConnect.inputActive
                                        if (toPc) kdeSwipe(dir)
                                        if (!toPc) when (dir) {
                                            ThreeFingerSwipe.UP -> if (presentation != null) {
                                                presentation.toggleWindows()
                                            } else {
                                                openWindows = control?.openWindows().orEmpty()
                                            }
                                            ThreeFingerSwipe.DOWN -> presentation?.home() ?: control?.home()
                                            ThreeFingerSwipe.LEFT -> presentation?.back() ?: control?.back()
                                            ThreeFingerSwipe.RIGHT -> if ((presentation?.screenCount ?: 0) > 1) presentation?.switchScreen()
                                        }
                                    },
                                    onClickFeedback = { hostView.lightTick() },
                                    // Pinch: zoom continuo della pagina del browser o della foto in primo piano.
                                    pinch = presentation,
                                ),
                        )
                        // Tasti multimediali: icona vera (prima il carattere ♪), stessa misura del tasto del puntatore.
                        Box(
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (mediaKeysOpen) phoneAccent() else phoneColor(Color(0xFF1C1E24)))
                                .clickable { it.brm4t.desktopmode.desktop.DesktopSession.chooseMediaKeysOpen(!mediaKeysOpen) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Icon(
                                FdcIcons.Music,
                                contentDescription = "Tasti multimediali",
                                tint = if (mediaKeysOpen) Color.White else Color(0xFFB0B4BC),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        PhonePointerButton(Modifier.align(Alignment.TopEnd))
                        // Pad e comandi del gioco: icona 🎮 nella barra dei tasti (Blocca, Tastiera…).
                    }
                    }
                }
            }
            val nav: @Composable (Boolean) -> Unit = { vertical ->
                NavigationBar(
                    vertical = vertical,
                    enabled = control != null || presentation != null || kdeActive,
                    onLock = {
                        if (keyboardTarget != null) closeKeyboard()
                        openWindows = null
                        screenLocked = true
                        onScreenLockChanged(true)
                    },
                    onKeyboardLongPress = { keyboardChooser = true },
                    onKeyboard = {
                        when {
                            pcKeyboardOpen -> closeKeyboard()
                            // PC collegato con KDE: sempre la tastiera PC, i tasti vanno al PC.
                            kdeActive -> openPcKeyboard(null)
                            // Tastiera PC: si apre anche senza un campo (i tasti vanno alla finestra).
                            DesktopSession.pcKeyboard ->
                                openPcKeyboard(presentation?.pcKeyboardTarget() ?: control?.focusedTextField())
                            // Pannello aperto: se la tastiera è abbassata la rimostra, altrimenti chiude.
                            keyboardTarget != null && imeVisible -> closeKeyboard()
                            keyboardTarget != null -> showImeRequest++
                            // Presentazione: la plancia trova il campo (anche nelle pagine web).
                            presentation != null -> presentation.openKeyboard()
                            else -> openKeyboard()
                        }
                    },
                    onBack = { if (kdeActive) KdeConnect.back() else presentation?.back() ?: control?.back() },
                    onHome = { if (kdeActive) KdeConnect.home() else presentation?.home() ?: control?.home() },
                    onWindows = {
                        if (kdeActive) {
                            KdeConnect.windows()
                        } else {
                            closeKeyboard()
                            if (presentation != null) {
                                presentation.toggleWindows()
                            } else {
                                openWindows = if (openWindows == null) control?.openWindows().orEmpty() else null
                            }
                        }
                    },
                    // 🎮: gioco già attivo = torna ai suoi comandi; sito nel browser = modalità gioco col
                    // pad Xbox; altrimenti il pad di navigazione.
                    onGamepad = (presentation as? PresentationController)?.let { pc ->
                        {
                            if (keyboardTarget != null) closeKeyboard()
                            openWindows = null
                            if (activeGame != null) {
                                // Gioco in primo piano (icona rossa): apre i suoi comandi; se sono già aperti li chiude.
                                gameControlsFor = if (gameTouchpad) activeGame else null
                            } else {
                                val tab = (pc.topWindow?.state as? it.brm4t.desktopmode.presentation.FireState)?.active
                                if (tab != null) {
                                    it.brm4t.desktopmode.presentation.PadSettings.update(tab.host) { s ->
                                        s.copy(layout = it.brm4t.desktopmode.presentation.PadLayout.XBOX)
                                    }
                                    tab.setGameMode(true)
                                    gameControlsFor = tab.gamePad
                                } else {
                                    navPad = true
                                }
                            }
                        }
                    },
                    gamepadActive = activeGame != null && !gameTouchpad,
                    gameAvailable = activeGame != null && gameTouchpad,
                )
            }

            val pcKeyboard: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { keyHeight ->
                // Fino ai bordi: la tastiera esce dal margine di 16 dp della schermata (non dalle zone sicure).
                Box(Modifier.fillMaxWidth().bleed(SCREEN_MARGIN)) {
                    PcKeyboard(
                        target = keyboardTarget,
                        presentation = presentation,
                        keyHeight = keyHeight,
                        onTargetDone = ::detachTarget,
                        onSwitchToSystem = { keyboardChooser = true },
                        onClose = ::closeKeyboard,
                    )
                }
            }

            if (landscape) {
                // Orizzontale: tutti i comandi su una riga in alto, sotto il trackpad a tutta larghezza.
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Con la tastiera PC sotto il touchpad la riga dei comandi lascia spazio al touchpad
                    // (la tastiera ha ✕); con la tastiera a sinistra lo spazio c'è e la riga resta.
                    if (!pcKeyboardOpen || PcKeyboardPrefs.sideLeft) Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.weight(1f)) { header() }
                        Box(Modifier.weight(1.1f)) { modeRow() }
                        Box(Modifier.weight(1.1f)) { nav(false) }
                    }
                    // Tastiera del telefono e avvisi (di solito nulla): al massimo una fascia, scorrevole.
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 170.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) { extras() }
                    if (pcKeyboardOpen && PcKeyboardPrefs.sideLeft) {
                        // Tastiera alta a sinistra (impostazioni della tastiera), touchpad a destra.
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SideKeyboardBox(Modifier.fillMaxWidth(0.55f).fillMaxHeight()) { keyHeight ->
                                PcKeyboard(
                                    target = keyboardTarget,
                                    presentation = presentation,
                                    keyHeight = keyHeight,
                                    onTargetDone = ::detachTarget,
                                    onSwitchToSystem = { keyboardChooser = true },
                                    onClose = ::closeKeyboard,
                                )
                            }
                            center(Modifier.weight(1f).fillMaxHeight().bleed(0.dp, TOUCHPAD_BLEED))
                        }
                    } else {
                        center(Modifier.weight(1f).fillMaxWidth().bleed(TOUCHPAD_BLEED))
                        // Sotto il touchpad, come su un portatile.
                        if (pcKeyboardOpen) pcKeyboard(32.dp)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    header()
                    modeRow()
                    extras()
                    center(Modifier.weight(1f).fillMaxWidth().bleed(TOUCHPAD_BLEED))
                    nav(false)
                    if (pcKeyboardOpen) pcKeyboard(44.dp)
                }
            }
        }
    }
    // Comandi di gioco a tutto schermo (formato Controller Xbox), sopra a tutto tranne il lucchetto.
    if (activeGame != null && !gameTouchpad && activeGame.fullScreenControls && !screenLocked) {
        activeGame.PhoneControls(Modifier.fillMaxSize(), onTouchpad = { gameControlsFor = null })
    }
    // Pad di navigazione (fuori dai giochi): se parte un gioco lascia il posto ai suoi comandi.
    if (navPad && activeGame == null && presentation != null && !screenLocked) {
        it.brm4t.desktopmode.presentation.NavPad(onClose = { navPad = false })
    }
    // «Gioca col pad»: il pad della festa al posto del touchpad, sopra a tutto tranne il lucchetto.
    if (PhonePartyPad.open && !screenLocked) {
        PhonePartyPadScreen(onClose = { PhonePartyPad.open = false })
    }
    if (keyboardChooser) {
        KeyboardChooserDialog(
            pcSelected = DesktopSession.pcKeyboard,
            onDismiss = { keyboardChooser = false },
            onPc = {
                keyboardChooser = false
                if (!pcKeyboardOpen) closeKeyboard()
                DesktopSession.choosePcKeyboard(true)
                openPcKeyboard(presentation?.pcKeyboardTarget() ?: control?.focusedTextField() ?: keyboardTarget)
            },
            onSystem = {
                keyboardChooser = false
                val wasOpen = pcKeyboardOpen
                closeKeyboard()
                DesktopSession.choosePcKeyboard(false)
                // Era aperta la tastiera PC: si riapre subito quella di Android sullo stesso campo.
                if (wasOpen) presentation?.openKeyboard() ?: openKeyboard()
            },
            onPickSystem = {
                keyboardChooser = false
                closeKeyboard()
                DesktopSession.choosePcKeyboard(false)
                context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showInputMethodPicker()
            },
        )
    }
    if (screenLocked) {
        LockedScreen(
            onUnlock = {
                screenLocked = false
                onScreenLockChanged(false)
            },
            onMedia = sendMedia,
        )
    }
    }
}

/**
 * Schermo tutto nero (pixel OLED spenti) che ignora i tocchi: il telefono si può tenere in mano
 * o in tasca mentre si usa mouse o controller. Si sblocca trascinando lo slider fino in fondo
 * (un tocco o una pressione lunga per sbaglio non bastano). Sopra lo slider restano i tasti multimediali.
 */
@Composable
internal fun LockedScreen(onUnlock: () -> Unit, onMedia: (MediaAction) -> Unit) {
    // Nero vero: dopo qualche secondo senza tocchi anche tasti e slider spariscono (sull'OLED i
    // pixel neri sono spenti). Il primo tocco li fa solo ricomparire, senza premere niente.
    var controlsVisible by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    LaunchedEffect(lastTouch) {
        controlsVisible = true
        kotlinx.coroutines.delay(LOCKED_CONTROLS_MS)
        controlsVisible = false
    }
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // Prima dei figli: a controlli nascosti il tocco li mostra e basta (non arriva allo slider).
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (!controlsVisible && event.type == androidx.compose.ui.input.pointer.PointerEventType.Press) {
                            event.changes.forEach { it.consume() }
                        }
                        lastTouch = SystemClock.uptimeMillis()
                    }
                }
            }
            // Tutti i tocchi fuori da slider e tasti finiscono qui e non fanno niente.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        // In orizzontale i controlli restano larghi come in verticale (l'altezza dello schermo è il
        // lato corto), tutti a destra; comunque meno di metà schermo.
        val landscape = maxWidth > maxHeight
        Column(
            Modifier
                .align(if (landscape) Alignment.BottomEnd else Alignment.BottomCenter)
                .then(if (landscape) Modifier.width(minOf(maxHeight, maxWidth * 0.48f)) else Modifier.fillMaxWidth())
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 32.dp)
                .then(if (controlsVisible) Modifier else Modifier.alpha(0f)),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            MediaKeysBar(onAction = onMedia, dim = true)
            UnlockSlider(onUnlock)
        }
    }
}

/**
 * Altezza della riga in cima ("Collegato a…" / "Nessun dispositivo collegato" e tasto Esci), uguale
 * in tutte le pagine: prima il tasto Esci (IconButton da 48 dp) la allungava e l'interfaccia sotto
 * scendeva di qualche pixel quando compariva.
 */
internal val HEADER_HEIGHT = 40.dp

/** Tasto Esci (scollega monitor o PC): compatto, alto come la riga in cima e come ⚙. */
@Composable
internal fun ExitButton(description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(HEADER_HEIGHT)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_exit),
            contentDescription = description,
            tint = Color(0xFFFF8A80),
            modifier = Modifier.size(22.dp),
        )
    }
}

/** Slider "Scorri per sbloccare": sblocca solo arrivando quasi in fondo, altrimenti torna indietro. */
@Composable
private fun UnlockSlider(onUnlock: () -> Unit) {
    val density = LocalDensity.current
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(28.dp))
            // Col vetro: velo quasi invisibile e bordo chiaro sottile (il fondo resta nero pieno).
            .background(phoneColor(Color(0xFF0E0F12), PhoneLockGlass))
            .border(1.dp, phoneColor(Color(0xFF1C1E24), PhoneGlassEdge), RoundedCornerShape(28.dp)),
    ) {
        val thumb = 48.dp
        val maxPx = with(density) { (maxWidth - thumb - 8.dp).toPx() }.coerceAtLeast(1f)
        var offset by remember { mutableFloatStateOf(0f) }
        Text(
            "Scorri per sbloccare  ››",
            // Grigio leggibile sul nero (prima #3A3D44, quasi invisibile); sparisce trascinando.
            color = Color(0xFF6F7480).copy(alpha = (1f - offset / maxPx).coerceIn(0f, 1f)),
            fontSize = 13.sp,
            modifier = Modifier.align(Alignment.Center),
        )
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset((4.dp.toPx() + offset).roundToInt(), 0) }
                .size(thumb)
                .clip(CircleShape)
                .background(phoneColor(Color(0xFF24262D), Color(0x1FFFFFFF)))
                .then(phoneGlassBorder()?.let { Modifier.border(it, CircleShape) } ?: Modifier)
                .pointerInput(maxPx) {
                    detectHorizontalDragGestures(
                        onDragEnd = { if (offset >= maxPx * 0.92f) onUnlock() else offset = 0f },
                        onDragCancel = { offset = 0f },
                    ) { change, amount ->
                        change.consume()
                        offset = (offset + amount).coerceIn(0f, maxPx)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_nav_lock),
                contentDescription = "Scorri per sbloccare",
                tint = Color(0xFF6A6E78),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Tasti multimediali: −10 s, play/pausa, +10 s (browser o Lettore interno, altrimenti
 * brano precedente/successivo dell'app musicale), volume e muto del telefono, scelta dell'uscita audio.
 * [dim] = colori spenti per lo schermo bloccato.
 */
@Composable
internal fun MediaKeysBar(onAction: (MediaAction) -> Unit, dim: Boolean, motion: AnimatedVisibilityScope? = null) {
    // Sopra i tasti: titolo e barra di avanzamento del brano/video in corso (se c'è).
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MediaProgress(dim)
        MediaKeysRow(onAction, dim, motion)
    }
}

/**
 * Barra multimediale che si apre e si chiude (tasto ♪): si allunga con un rimbalzo e i tasti
 * entrano da sinistra uno dopo l'altro; chiudendo escono a sinistra e la barra si ritira.
 */
@Composable
internal fun AnimatedMediaKeysBar(visible: Boolean, onAction: (MediaAction) -> Unit) {
    val state = remember { MutableTransitionState(visible) }
    state.targetState = visible
    // Chiusa del tutto: niente nodo, così la colonna non lascia lo spazio tra gli elementi.
    if (!state.currentState && !state.targetState) return
    AnimatedVisibility(state, enter = FdcMotion.barEnter, exit = FdcMotion.barExit) {
        MediaKeysBar(onAction, dim = false, motion = this)
    }
}

@Composable
private fun MediaKeysRow(onAction: (MediaAction) -> Unit, dim: Boolean, motion: AnimatedVisibilityScope? = null) {
    // Tasto [i] della cascata (niente animazione sulla schermata bloccata).
    fun Modifier.inCascade(i: Int): Modifier = if (motion != null) cascade(motion, i, delayMs = 60) else this
    val context = androidx.compose.ui.platform.LocalContext.current
    // Col vetro: superfici velate con bordo chiaro (più spente sulla schermata di blocco).
    val bg = if (dim) Color(0xFF0E0F12) else Color(0xFF1C1E24)
    val glassBg = if (dim) PhoneLockGlass else PhoneGlassFill
    val fg = if (dim) Color(0xFF6A6E78) else Color(0xFFD5D8DE)
    // Il volume comanda il player in corso: al posto di "Muto" si vede il suo volume.
    val media = it.brm4t.desktopmode.desktop.MediaHub.current()?.now
    // Con il PC (KDE) che manda le sue uscite audio il volume è quello di sistema del PC.
    val pcSink = MediaKeys.pcSink()
    val playerVolume = if (pcSink != null) pcSink.level.takeIf { !pcSink.muted } ?: 0f else media?.volume
    val tracks = media?.tracks == true
    var pcAudio by remember { mutableStateOf(false) }
    if (pcAudio) PcAudioDialog(onDismiss = { pcAudio = false })
    Row(
        Modifier.fillMaxWidth().height(44.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Icone vere al posto di "« 10", "▶❚❚", "Vol −", "Muto" e dell'emoji 🔇; "10" piccolo accanto
        // alle frecce quando i tasti saltano di 10 secondi (video), niente per i brani.
        val volumeLabel = playerVolume?.takeIf { it > 0f }?.let { "${kotlin.math.round(it * 100).toInt()}%" }
        listOf(
            Triple(if (tracks) FdcIcons.Previous else FdcIcons.Rewind, if (tracks) null else "10", MediaAction.PREVIOUS),
            Triple(FdcIcons.PlayPause, null, MediaAction.PLAY_PAUSE),
            Triple(if (tracks) FdcIcons.Next else FdcIcons.FastForward, if (tracks) null else "10", MediaAction.NEXT),
            Triple(FdcIcons.VolumeDown, null, MediaAction.VOLUME_DOWN),
            // Volume del player in corso al posto del muto (icona del muto se è a zero o non c'è player).
            Triple(if (volumeLabel == null) FdcIcons.Mute else null, volumeLabel, MediaAction.MUTE),
            Triple(FdcIcons.VolumeUp, null, MediaAction.VOLUME_UP),
        ).forEachIndexed { i, (icon, label, action) ->
            Row(
                Modifier
                    .weight(1f)
                    .inCascade(i)
                    .fillMaxHeight()
                    .phoneSurface(RoundedCornerShape(12.dp), bg, glassBg)
                    .clickable { onAction(action) },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) Icon(icon, contentDescription = action.name, tint = fg, modifier = Modifier.size(19.dp))
                if (label != null) Text(label, color = fg, fontSize = if (icon != null) 10.sp else 13.sp, maxLines = 1)
            }
        }
        // Uscita audio: col PC collegato (KDE) la finestra con le uscite e il volume del PC,
        // altrimenti il selettore di Android (altoparlante, cuffie, monitor...).
        val pcHasAudio = KdeConnect.connected != null && KdeConnect.pcSinks.isNotEmpty()
        Box(
            Modifier
                .weight(1f)
                .inCascade(6)
                .fillMaxHeight()
                .phoneSurface(RoundedCornerShape(12.dp), bg, glassBg)
                .clickable {
                    if (pcHasAudio) pcAudio = true else it.brm4t.desktopmode.desktop.AudioOutput.showPicker(context)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(FdcIcons.Headphones, contentDescription = "Uscita audio", tint = fg, modifier = Modifier.size(19.dp))
        }
    }
}

/**
 * Selettore a tre icone + pulsante ⚙ delle impostazioni (orientamento, schermo simulato, joystick):
 * App esterne (app Android sul monitor) / App interne (la nostra plancia) / terzo pulsante:
 * mirroring con un monitor collegato, "Lancia su telefono" senza niente collegato ([thirdIsPhone]).
 */
@Composable
internal fun ModeRow(
    mode: CastMode,
    appsUnavailable: Boolean,
    onOrientationChanged: () -> Unit,
    onModeChange: (CastMode) -> Unit,
    thirdIsPhone: Boolean,
    onThird: () -> Unit,
    /** false dove la pallina "Simula" c'è già (accanto a Trasmetti). */
    showSimulate: Boolean = true,
    /** Quarta opzione KDE (trackpad e tastiera al PC collegato con KDE Connect). */
    showKde: Boolean = false,
    /** Tasti messi nella stessa riga, prima del selettore (es. Trasmetti e Simula nella pagina iniziale). */
    leading: @Composable (item: (Int) -> Modifier) -> Unit = {},
    /** Quanti tasti mette [leading] (il Modifier che riceve dà a ognuno il suo posto nella cascata). */
    leadingCount: Int = 0,
    /**
     * false = senza monitor: App esterne / App interne non servono, restano solo KDE e il terzo
     * pulsante, come tasti separati invece del selettore.
     */
    showAppModes: Boolean = true,
) {
    val context = LocalContext.current
    val kdeSelected = showKde && KdeConnect.inputActive
    val openKde = rememberKdeOpener()
    // Schermo simulato acceso: qui la pallina per spegnerlo (la pagina con Trasmetti non si vede più).
    val simOn = it.brm4t.desktopmode.desktop.SimulatedDisplay.rememberIsOn()
    val simulating = showSimulate && simOn
    // I tasti iniziali di questa pagina servono alla prossima, per farli uscire con gli altri.
    androidx.compose.runtime.SideEffect { leadingByPage[showAppModes] = leading to leadingCount }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // Monitor collegato o scollegato (la pagina cambia): qui si parte dai tasti della pagina
            // di prima, che escono verso sinistra, e i nuovi entrano da sinistra. Tutti i tasti
            // tranne rotazione e ⚙ (che ci sono in entrambe le pagine).
            val modesState = remember { MutableTransitionState(lastShowAppModes ?: showAppModes) }
            LaunchedEffect(showAppModes) {
                modesState.targetState = showAppModes
                lastShowAppModes = showAppModes
            }
            rememberTransition(modesState, label = "modes").AnimatedContent(
                modifier = Modifier.weight(1f).height(40.dp).clipToBounds(),
                // Il movimento lo fa ogni tasto per conto suo (cascata con rimbalzo, vedi FdcMotion).
                transitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
                contentAlignment = Alignment.CenterStart,
            ) { apps ->
                val motion = this
                // I nuovi partono quando i vecchi sono quasi usciti.
                val enterDelay = FdcMotion.EXIT_MS - 80
                // Tasti della pagina di prima (durante l'animazione): terzo pulsante e tasti iniziali
                // (Trasmetti, Festa...) sono quelli di lì.
                val here = apps == showAppModes
                val third = if (here) thirdIsPhone else !thirdIsPhone
                val (lead, leadCount) = if (here) leading to leadingCount else leadingByPage[apps] ?: (NO_LEADING to 0)
                // Simula (schermo simulato acceso) nella pagina col monitor; in quella iniziale è in [leading].
                val ball = if (here) simulating else apps && simOn
                val first = (if (ball) 1 else 0) + leadCount
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (ball) SimulateBall(size = 40.dp, modifier = Modifier.cascade(motion, 0, enterDelay))
                    lead { i -> Modifier.cascade(motion, (if (ball) 1 else 0) + i, enterDelay) }
                    if (!apps) {
                        // KDE: azzurro col PC collegato (tocco = finestra con il suo stato, o ricerca dei PC).
                        if (showKde) ModeButton(
                            R.drawable.ic_mode_kde, "KDE Connect", selected = KdeConnect.connected != null,
                            Modifier.cascade(motion, first, enterDelay), onClick = openKde,
                        )
                        val m = Modifier.cascade(motion, first + if (showKde) 1 else 0, enterDelay)
                        if (third) {
                            ModeButton(R.drawable.ic_mode_phone, "Desktop sul telefono", selected = false, m, onClick = onThird)
                        } else {
                            ModeButton(R.drawable.ic_mode_mirror, "Torna al mirroring", selected = false, m, onClick = onThird)
                        }
                    } else Row(
                        Modifier
                            .weight(1f)
                            .cascade(motion, first, enterDelay)
                            .fillMaxHeight()
                            .phoneSurface(RoundedCornerShape(12.dp), Color(0xFF1C1E24))
                            .padding(3.dp),
                    ) {
                        // Il riquadro entra da sinistra e le voci "schioccano" una dopo l'altra.
                        ModeOption(R.drawable.ic_mode_external, "App esterne", selected = mode == CastMode.APPS && !kdeSelected, Modifier.weight(1f).pop(motion, first + 1, enterDelay)) {
                            // Schermo che non accetta app (browser, auto, cavo su HyperOS): il tasto non fa
                            // niente, come "Torna al mirroring" dove non si può (prima una scritta fissa sotto).
                            if (appsUnavailable) {
                                Toast.makeText(context, "Questo schermo non accetta app esterne", Toast.LENGTH_SHORT).show()
                                return@ModeOption
                            }
                            KdeConnect.useForInput = false
                            onModeChange(CastMode.APPS)
                        }
                        ModeOption(R.drawable.ic_mode_internal, "App interne", selected = mode == CastMode.PRESENTATION && !kdeSelected, Modifier.weight(1f).pop(motion, first + 2, enterDelay)) {
                            KdeConnect.useForInput = false
                            onModeChange(CastMode.PRESENTATION)
                        }
                        if (showKde) {
                            // PC collegato: trackpad e tastiera vanno a lui; altrimenti si cercano i PC.
                            ModeOption(R.drawable.ic_mode_kde, "KDE Connect", selected = kdeSelected, Modifier.weight(1f).pop(motion, first + 3, enterDelay)) {
                                if (KdeConnect.connected != null) {
                                    if (kdeSelected) {
                                        openKde()
                                    } else {
                                        KdeConnect.useForInput = true
                                    }
                                } else {
                                    openKde()
                                }
                            }
                        }
                        if (third) {
                            ModeOption(R.drawable.ic_mode_phone, "Lancia su telefono", selected = false, Modifier.weight(1f).pop(motion, first + 4, enterDelay), onClick = onThird)
                        } else {
                            ModeOption(R.drawable.ic_mode_mirror, "Torna al mirroring", selected = false, Modifier.weight(1f).pop(motion, first + 4, enterDelay), onClick = onThird)
                        }
                    }
                }
            }
            // Rotazione del telefono: tocco = Automatico/Orizzontale, pressione lunga = tutte le scelte.
            RotationButton(onOrientationChanged)
            // Impostazioni: schermo simulato, joystick sopra le app, aspetto del desktop...
            var settingsOpen by remember { mutableStateOf(false) }
            Box(
                Modifier
                    .size(40.dp)
                    .phoneSurface(RoundedCornerShape(12.dp), Color(0xFF1C1E24))
                    .clickable { settingsOpen = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(FdcIcons.Settings, contentDescription = "Impostazioni", tint = Color(0xFFD5D8DE), modifier = Modifier.size(20.dp))
            }
            if (settingsOpen) PhoneSettingsDialog(onDismiss = { settingsOpen = false })
        }
    }
}

/**
 * Tasto "Simula": schermo simulato di Android (Opzioni sviluppatore → Simula display secondari),
 * per provare il desktop senza TV. Tocco = acceso/spento (con l'ultima scelta, di serie 1080p);
 * pressione lunga = menu con risoluzioni, schermo protetto e due schermi. Azzurra = accesa.
 */
@Composable
internal fun SimulateBall(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val sim = it.brm4t.desktopmode.desktop.SimulatedDisplay
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val current = sim.rememberCurrent()
    val on = current != null
    var menuOpen by remember { mutableStateOf(false) }
    Box(modifier) {
        Box(
            Modifier
                .size(size)
                .phoneSurface(RoundedCornerShape(12.dp), if (on) it.brm4t.desktopmode.ui.theme.Fdc.accentFill else Color(0xFF1C1E24), if (on) PhoneGlassAccent else PhoneGlassFill)
                .combinedClickable(
                    onClick = { scope.launch { sim.toggle(context) } },
                    onLongClick = { menuOpen = true },
                ),
            contentAlignment = Alignment.Center,
        ) {
            // Icona "schermo da sviluppatore" (Simula display secondari è nelle Opzioni sviluppatore).
            Icon(
                painterResource(R.drawable.ic_simulate),
                contentDescription = "Simula schermo",
                tint = if (on) Color.White else Color(0xFFD5D8DE),
                modifier = Modifier.size(20.dp),
            )
        }
        androidx.compose.material3.DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            sim.presets.forEach { preset ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(preset.label) },
                    leadingIcon = {
                        if (preset.value == current) Icon(FdcIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        else Spacer(Modifier.size(18.dp))
                    },
                    onClick = {
                        menuOpen = false
                        scope.launch { sim.apply(context, preset.value) }
                    },
                )
            }
            if (on) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text("Spegni") },
                    leadingIcon = { Icon(FdcIcons.Power, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        menuOpen = false
                        scope.launch { sim.apply(context, null) }
                    },
                )
            }
        }
    }
}

/**
 * Tasti di [ModeRow] mostrati per ultimi (con o senza App esterne / App interne): la pagina nuova
 * parte da questi per animare il cambio. null = appena aperta l'app, niente animazione.
 */
private var lastShowAppModes: Boolean? = null

/** Tasti iniziali di [ModeRow] per pagina (con/senza App esterne / App interne), per l'animazione. */
private val leadingByPage = HashMap<Boolean, Pair<@Composable ((Int) -> Modifier) -> Unit, Int>>()
private val NO_LEADING: @Composable ((Int) -> Modifier) -> Unit = {}

/**
 * Rotazione del telefono: tocco = da Automatico a Orizzontale e ritorno (da un orientamento
 * bloccato si torna ad Automatico); pressione lunga = finestra con tutte le scelte.
 * Azzurro quando la rotazione non è automatica.
 */
@Composable
private fun RotationButton(onOrientationChanged: () -> Unit) {
    var orientation by remember { mutableIntStateOf(DesktopSession.orientation) }
    var dialogOpen by remember { mutableStateOf(false) }
    val view = androidx.compose.ui.platform.LocalView.current
    val choose: (Int) -> Unit = { o ->
        orientation = o
        DesktopSession.orientation = o
        onOrientationChanged()
    }
    val auto = orientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    val landscape = orientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE ||
        orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE ||
        orientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
    val label = orientations.firstOrNull { it.second == orientation }?.first ?: "Rotazione"
    Box(
        Modifier
            .size(40.dp)
            .then(
                if (!auto) Modifier.clip(RoundedCornerShape(12.dp)).background(phoneAccent())
                else Modifier.phoneSurface(RoundedCornerShape(12.dp), Color(0xFF1C1E24)),
            )
            .combinedClickable(
                onClick = {
                    view.lightTick()
                    choose(if (auto) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
                },
                onLongClick = { dialogOpen = true },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(
                when {
                    auto -> R.drawable.ic_rotate_auto
                    landscape -> R.drawable.ic_rotate_landscape
                    else -> R.drawable.ic_rotate_portrait
                },
            ),
            contentDescription = "Rotazione: $label",
            tint = if (!auto) Color.White else Color(0xFFD5D8DE),
            modifier = Modifier.size(20.dp),
        )
    }
    if (dialogOpen) OrientationDialog(current = orientation, onChoose = choose, onDismiss = { dialogOpen = false })
}

/** Tasto quadrato a sé (fuori dal selettore), stesso aspetto delle sue voci. */
@Composable
private fun ModeButton(icon: Int, label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val view = androidx.compose.ui.platform.LocalView.current
    Box(
        modifier
            .size(40.dp)
            .then(
                if (selected) Modifier.clip(RoundedCornerShape(12.dp)).background(phoneAccent())
                else Modifier.phoneSurface(RoundedCornerShape(12.dp), Color(0xFF1C1E24)),
            )
            .clickable {
                view.lightTick()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = label,
            tint = if (selected) Color.White else Color(0xFFD5D8DE),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Una voce del selettore: solo icona (la descrizione resta per TalkBack). */
@Composable
private fun ModeOption(icon: Int, label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val view = androidx.compose.ui.platform.LocalView.current
    Box(
        modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) phoneAccent() else Color.Transparent)
            .clickable {
                // Vibrazione minima solo se la modalità cambia davvero.
                if (!selected) view.lightTick()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = label,
            tint = if (selected) Color.White else Color(0xFFB0B4BC),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
internal fun NavigationBar(
    vertical: Boolean,
    enabled: Boolean,
    /** Schermo nero: attivo anche senza servizio di accessibilità (spento solo senza TV). */
    lockEnabled: Boolean = true,
    onLock: () -> Unit,
    onKeyboard: () -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onWindows: () -> Unit,
    /** Pad / modalità gioco (null = tasto nascosto). */
    onGamepad: (() -> Unit)? = null,
    /** Comandi di gioco già sullo schermo: icona evidenziata. */
    gamepadActive: Boolean = false,
    /** Gioco in primo piano con i comandi chiusi: icona rossa (si aprono solo toccandola). */
    gameAvailable: Boolean = false,
    /** Pressione lunga sul tasto Tastiera: scelta della tastiera (null = niente). */
    onKeyboardLongPress: (() -> Unit)? = null,
    /** Tasto Tastiera attivo anche con gli altri spenti (pagina iniziale senza niente collegato). */
    keyboardEnabled: Boolean = enabled,
) {
    // Tasti scuri e compatti, solo icone (la scritta resta per TalkBack).
    val colors = ButtonDefaults.filledTonalButtonColors(
        containerColor = phoneColor(Color(0xFF15161A), PhoneGlassButton),
        contentColor = Color(0xFFD5D8DE),
        disabledContainerColor = phoneColor(Color(0xFF0D0E10), Color(0x05FFFFFF)),
        disabledContentColor = Color(0xFF3A3D44),
    )
    val shape = RoundedCornerShape(12.dp)
    val pad = PaddingValues(0.dp)
    // Col vetro: bordo chiaro sottile intorno ai tasti.
    val btnBorder = phoneGlassBorder()
    val buttons: @Composable (Modifier) -> Unit = { mod ->
        // Attivo anche senza servizio di accessibilità: lo schermo nero serve comunque.
        FilledTonalButton(onLock, mod, lockEnabled, shape, colors, border = btnBorder, contentPadding = pad) {
            Icon(painterResource(R.drawable.ic_nav_lock), contentDescription = "Blocca schermo", modifier = Modifier.size(20.dp))
        }
        if (onKeyboardLongPress == null) {
            FilledTonalButton(onKeyboard, mod, keyboardEnabled, shape, colors, border = btnBorder, contentPadding = pad) {
                Icon(painterResource(R.drawable.ic_nav_keyboard), contentDescription = "Tastiera", modifier = Modifier.size(22.dp))
            }
        } else {
            // Come gli altri tasti, ma con la pressione lunga (scelta della tastiera).
            val view = androidx.compose.ui.platform.LocalView.current
            Box(
                mod
                    .clip(shape)
                    .background(if (keyboardEnabled) colors.containerColor else colors.disabledContainerColor)
                    .then(phoneGlassBorder()?.let { Modifier.border(it, shape) } ?: Modifier)
                    .combinedClickable(
                        enabled = keyboardEnabled,
                        onClick = onKeyboard,
                        onLongClick = {
                            view.lightTick()
                            onKeyboardLongPress()
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_nav_keyboard),
                    contentDescription = "Tastiera (tieni premuto per sceglierla)",
                    tint = if (keyboardEnabled) Color(0xFFD5D8DE) else Color(0xFF3A3D44),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        onGamepad?.let { gp ->
            FilledTonalButton(gp, mod, enabled, shape, colors, border = btnBorder, contentPadding = pad) {
                Icon(
                    painterResource(R.drawable.ic_nav_gamepad),
                    contentDescription = "Pad e modalità gioco",
                    tint = when {
                        gamepadActive -> it.brm4t.desktopmode.ui.theme.Fdc.accent
                        gameAvailable -> Color(0xFFFF5252)
                        else -> Color(0xFFD5D8DE)
                    },
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        FilledTonalButton(onWindows, mod, enabled, shape, colors, border = btnBorder, contentPadding = pad) {
            Icon(painterResource(R.drawable.ic_nav_windows), contentDescription = "Finestre", modifier = Modifier.size(20.dp))
        }
        FilledTonalButton(onHome, mod, enabled, shape, colors, border = btnBorder, contentPadding = pad) {
            Icon(painterResource(R.drawable.ic_nav_home), contentDescription = "Home", modifier = Modifier.size(22.dp))
        }
        FilledTonalButton(onBack, mod, enabled, shape, colors, border = btnBorder, contentPadding = pad) {
            Icon(painterResource(R.drawable.ic_nav_back), contentDescription = "Indietro", modifier = Modifier.size(22.dp))
        }
    }
    if (vertical) {
        // Orizzontale: pulsanti uno sopra l'altro nella colonna di destra.
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            buttons(Modifier.fillMaxWidth().height(40.dp))
        }
    } else {
        Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            buttons(Modifier.weight(1f).fillMaxSize())
        }
    }
}

/** Multitasking: app aperte sullo schermo esterno. */
@Composable
private fun OpenWindowsPanel(
    windows: List<OpenWindow>,
    modifier: Modifier,
    onSelect: (OpenWindow) -> Unit,
    onSystemRecents: () -> Unit,
    onClose: () -> Unit,
) {
    val apps = DesktopSession.apps
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(phoneColor(PanelColor))
            .border(1.dp, phoneColor(PanelBorder, PhoneGlassEdge), RoundedCornerShape(20.dp))
            .padding(12.dp),
    ) {
        Text("App aperte sul monitor", color = Color.White, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        if (windows.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Nessuna finestra aperta", color = Color(0xFF8A8F99))
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(windows, key = { it.packageName }) { w ->
                    val app = apps.firstOrNull { it.packageName == w.packageName }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelect(w) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (app != null) {
                            Image(app.icon, contentDescription = null, modifier = Modifier.size(36.dp))
                            Spacer(Modifier.width(12.dp))
                        }
                        Column {
                            Text(app?.label ?: w.packageName, color = Color.White, maxLines = 1)
                            if (w.title.isNotBlank() && w.title != app?.label) {
                                Text(w.title, color = Color(0xFF8A8F99), maxLines = 1, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onSystemRecents) { Text("Recenti di sistema") }
            TextButton(onClick = onClose) { Text("Chiudi") }
        }
    }
}

/** Scorrimento con tre dita sul trackpad. */
enum class ThreeFingerSwipe { UP, DOWN, LEFT, RIGHT }

/**
 * Gesture del trackpad. [onThreeFingerSwipe] = scorrimento con tre dita (null = disattivato);
 * [onClickFeedback] = vibrazione leggera a ogni clic e all'inizio di un trascinamento;
 * [pinch] = due dita che si allargano o si stringono: zoom continuo della finestra in primo piano
 * (null = disattivato).
 */
fun Modifier.trackpadGestures(
    cursor: CursorController,
    onThreeFingerSwipe: ((ThreeFingerSwipe) -> Unit)? = null,
    onClickFeedback: () -> Unit = {},
    pinch: PresentationHost? = null,
): Modifier = composed {
    // Callback aggiornate senza riavviare il riconoscimento (che interromperebbe un gesto in corso).
    val swipeCallback = androidx.compose.runtime.rememberUpdatedState(onThreeFingerSwipe)
    val feedbackCallback = androidx.compose.runtime.rememberUpdatedState(onClickFeedback)
    val pinchCallback = androidx.compose.runtime.rememberUpdatedState(pinch)
    pointerInput(cursor) {
        trackpadLoop(cursor, { swipeCallback.value }, { feedbackCallback.value() }, { pinchCallback.value })
    }
}

/** Margine della schermata del touchpad (e di quella KDE) dentro le zone sicure. */
internal val SCREEN_MARGIN = 16.dp

/**
 * Quanto il touchpad esce dal margine ai lati: arriva quasi al bordo dello schermo, così la
 * fascia dello scorrimento dal bordo si prende senza finire nello spazio vuoto.
 */
internal val TOUCHPAD_BLEED = 12.dp

/**
 * Allarga l'elemento oltre il margine della schermata, [start] a sinistra e [end] a destra
 * (mai oltre le zone sicure, che sono fuori dal margine).
 */
internal fun Modifier.bleed(start: androidx.compose.ui.unit.Dp, end: androidx.compose.ui.unit.Dp = start): Modifier =
    layout { measurable, constraints ->
        val s = start.roundToPx()
        val e = end.roundToPx()
        val w = constraints.maxWidth + s + e
        val p = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
        layout(constraints.maxWidth, p.height) { p.place(-s, 0) }
    }

/** Pinch: variazione della distanza fra le dita per riconoscerlo (prima che parta lo scroll). */
private const val PINCH_START_RATIO = 0.15f

/**
 * Guadagno del puntatore in base alla velocità del dito (dp/ms): ~0.6 lento (precisione),
 * 1 a velocità normale, fino a 2.2 con movimenti rapidi.
 */
private fun pointerGain(speedDpPerMs: Float): Float = (0.6f + 0.9f * speedDpPerMs).coerceIn(0.6f, 2.2f)

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.trackpadLoop(
    cursor: CursorController,
    swipeHandler: () -> ((ThreeFingerSwipe) -> Unit)?,
    onClickFeedback: () -> Unit,
    pinchHandler: () -> PresentationHost?,
) {
    var lastTapUp = 0L
    val swipeThreshold = 48.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val startTime = down.uptimeMillis
        val dragArmed = startTime - lastTapUp < DOUBLE_TAP_MS
        var lastTime = startTime
        var maxPointers = 1
        var travelled = 0f
        var scrolling = false
        var dragging = false
        /** Tre dita: niente cursore né scroll, si somma lo spostamento per capire la direzione. */
        var threeFinger = false
        var threeFingerSum = Offset.Zero
        /** Velocità del dito (dp/ms, smussata) per l'accelerazione del puntatore. */
        var speed = 0f
        /** Pinch: coppia di dita seguita, distanza iniziale e distanza quando lo zoom è partito. */
        var pinching = false
        var pinchPair: Pair<androidx.compose.ui.input.pointer.PointerId, androidx.compose.ui.input.pointer.PointerId>? = null
        var pinchStart = 0f
        var pinchBase = 0f
        /** La finestra in primo piano ha accettato il pinch (altrimenti il gesto non fa niente). */
        var pinchActive = false
        var pinchHost: PresentationHost? = null
        /** Quanto è cambiata la distanza fra le dita: se supera lo spostamento, non è uno scroll. */
        var pinchSpread = 0f
        /** Scorrimento a due dita con Ctrl premuto sulla tastiera fisica = zoom a scatti (Ctrl + rotella). */
        var ctrlZoom = false
        var ctrlZoomSum = 0f
        val ctrlZoomStep = 40.dp.toPx()
        // Scorrimento dal bordo: conta solo dove il dito si APPOGGIA (se il puntatore arriva al
        // bordo muovendosi resta puntatore). Dopo un tocco vale il doppio tocco + trascinamento.
        val edge = DisplaySettings.edgeScroll
        val edgeRight = edge > 0f && down.position.x >= size.width * (1f - edge)
        val edgeBottom = edge > 0f && down.position.y >= size.height * (1f - edge)
        /** Il dito è partito da un bordo: si decide al primo movimento se è uno scorrimento. */
        var edgeCandidate = (edgeRight || edgeBottom) && !dragArmed
        /** Scorrimento dal bordo in corso: true = su e giù (bordo destro), false = destra e sinistra. */
        var edgeVertical: Boolean? = null

        while (true) {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            event.changes.firstOrNull()?.let { lastTime = it.uptimeMillis }
            if (pressed.isEmpty()) break
            maxPointers = max(maxPointers, pressed.size)
            if (swipeHandler() != null && pressed.size >= 3 && !scrolling && !dragging && !pinching) threeFinger = true

            // Pinch: due dita esatte; la distanza si misura sempre sulla stessa coppia.
            val onPinch = pinchHandler()
            if (onPinch != null && pressed.size == 2 && !threeFinger && !dragging && !scrolling) {
                val pair = pressed[0].id to pressed[1].id
                val dist = (pressed[0].position - pressed[1].position).getDistance()
                if (pair != pinchPair) {
                    pinchPair = pair
                    pinchStart = dist
                    pinchSpread = 0f
                } else if (!pinching && pinchStart > 0f &&
                    abs(dist - pinchStart) > max(pinchStart * PINCH_START_RATIO, viewConfiguration.touchSlop * 2)
                ) {
                    pinching = true
                    // Si parte da qui: niente salto per la soglia appena superata.
                    pinchBase = dist
                    pinchActive = onPinch.pinchBegin()
                    pinchHost = onPinch.takeIf { pinchActive }
                    if (pinchActive) onClickFeedback()
                }
                if (pair == pinchPair) pinchSpread = abs(dist - pinchStart)
                if (pinchActive && pinchBase > 0f && pair == pinchPair) pinchHost?.pinchUpdate(dist / pinchBase)
            }

            val moving = pressed.filter { it.previousPressed }
            if (moving.isNotEmpty()) {
                var sum = Offset.Zero
                moving.forEach { sum += it.positionChange() }
                val delta = sum / moving.size.toFloat()
                travelled += abs(delta.x) + abs(delta.y)

                // Un secondo dito prima della decisione: valgono i gesti normali.
                if (pressed.size >= 2 && edgeVertical == null) edgeCandidate = false
                if (edgeCandidate && edgeVertical == null && travelled > viewConfiguration.touchSlop) {
                    // Direzione prevalente dall'appoggio: in verticale sul bordo destro, in
                    // orizzontale su quello in basso (nell'angolo valgono tutte e due).
                    val total = pressed.first().position - down.position
                    val vertical = abs(total.y) >= abs(total.x)
                    if (vertical && edgeRight || !vertical && edgeBottom) {
                        edgeVertical = vertical
                        scrolling = true
                        cursor.beginScroll()
                    }
                    edgeCandidate = false
                }

                if (edgeVertical != null) {
                    val axis = if (edgeVertical == true) Offset(0f, delta.y) else Offset(delta.x, 0f)
                    cursor.scrollBy(axis * DisplaySettings.edgeScrollGain)
                } else if (edgeCandidate) {
                    // Ancora sotto la soglia: il puntatore aspetta di sapere se è uno scorrimento.
                } else if (threeFinger) {
                    threeFingerSum += delta
                } else if (pinching) {
                    // Durante il pinch niente scroll né cursore.
                } else if (pressed.size >= 2 && !dragging) {
                    // Con un dito fermo e l'altro che si allontana la media si sposta: se la distanza
                    // fra le dita cambia più di quanto si spostano, è l'inizio di un pinch, non uno scroll.
                    val maybePinch = onPinch != null && pressed.size == 2 && pinchSpread >= travelled
                    if (!scrolling && travelled > viewConfiguration.touchSlop && !maybePinch) {
                        scrolling = true
                        ctrlZoom = onPinch != null && ZoomShortcuts.ctrlHeld
                        if (!ctrlZoom) cursor.beginScroll()
                    }
                    if (scrolling && ctrlZoom) {
                        // Dita verso l'alto = rotella in su = ingrandisce.
                        ctrlZoomSum -= delta.y
                        while (abs(ctrlZoomSum) >= ctrlZoomStep) {
                            val dir = if (ctrlZoomSum > 0f) 1 else -1
                            ctrlZoomSum -= dir * ctrlZoomStep
                            onClickFeedback()
                            ZoomShortcuts.wheel(dir, ctrl = true)
                        }
                    } else if (scrolling) {
                        cursor.scrollBy(delta)
                    }
                } else if (!scrolling && maxPointers == 1) {
                    if (dragArmed && !dragging && travelled > viewConfiguration.touchSlop) {
                        dragging = true
                        onClickFeedback()
                        cursor.beginDrag()
                    }
                    // Accelerazione: lento = preciso, veloce = attraversa lo schermo con poco movimento.
                    val c = moving.first()
                    val dt = (c.uptimeMillis - c.previousUptimeMillis).coerceAtLeast(1L)
                    val instant = delta.getDistance() / density / dt
                    speed = speed * 0.6f + instant * 0.4f
                    val accelerated = delta * pointerGain(speed)
                    if (dragging) cursor.dragBy(accelerated) else cursor.moveBy(accelerated)
                }
            }
            event.changes.forEach { it.consume() }
        }

        when {
            dragging -> {
                cursor.endDrag()
                lastTapUp = 0L
            }
            scrolling -> if (!ctrlZoom) cursor.endScroll()
            pinching -> if (pinchActive) pinchHost?.pinchEnd()
            threeFinger -> {
                val s = threeFingerSum
                if (max(abs(s.x), abs(s.y)) >= swipeThreshold) {
                    val dir = if (abs(s.x) > abs(s.y)) {
                        if (s.x < 0) ThreeFingerSwipe.LEFT else ThreeFingerSwipe.RIGHT
                    } else {
                        if (s.y < 0) ThreeFingerSwipe.UP else ThreeFingerSwipe.DOWN
                    }
                    onClickFeedback()
                    swipeHandler()?.invoke(dir)
                }
            }
            travelled < viewConfiguration.touchSlop && lastTime - startTime < TAP_TIMEOUT_MS * 2 -> {
                if (maxPointers >= 2) {
                    onClickFeedback()
                    cursor.secondaryClick()
                } else if (lastTime - startTime < TAP_TIMEOUT_MS) {
                    onClickFeedback()
                    cursor.click()
                    // Dopo un doppio tap non armiamo un terzo trascinamento.
                    lastTapUp = if (dragArmed) 0L else lastTime
                }
            }
        }
    }
}
