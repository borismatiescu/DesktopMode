package it.brm4t.desktopmode

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.MediaRouter
import android.widget.Toast
import android.content.pm.ActivityInfo
import androidx.lifecycle.Lifecycle
import android.graphics.PixelFormat
import android.graphics.Point
import android.util.Log
import android.view.Gravity
import android.view.View
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import android.os.Build
import android.view.KeyEvent
import android.view.MotionEvent
import android.window.OnBackInvokedDispatcher
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.lifecycleScope
import it.brm4t.desktopmode.data.AppLauncher
import it.brm4t.desktopmode.desktop.DesktopKeepAliveService
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.ui.PhoneLauncherScreen
import it.brm4t.desktopmode.ui.TrackpadScreen
import it.brm4t.desktopmode.ui.theme.DesktopModeTheme
import kotlinx.coroutines.launch
import it.brm4t.desktopmode.desktop.CastMode
import it.brm4t.desktopmode.desktop.ScreenLayout
import it.brm4t.desktopmode.desktop.WidgetController
import it.brm4t.desktopmode.presentation.DesktopPresentation
import it.brm4t.desktopmode.presentation.PresentationController
import it.brm4t.desktopmode.presentation.PresentationDesktop
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import it.brm4t.desktopmode.web.WebShare

/** Dopo quanto tempo senza tocchi il trackpad si abbassa, e a che luminosità (0..1). */
private const val DIM_DELAY_MS = 30_000L
private const val DIM_BRIGHTNESS = 0.02f

/** Extra dell'intent della notifica: apre la finestra della condivisione nel browser. */
const val EXTRA_WEB_SHARE = "it.brm4t.desktopmode.WEB_SHARE"

/** Schermo del telefono: launcher normale, oppure trackpad quando c'è un monitor. */
class MainActivity : ComponentActivity() {

    private val cursor = DesktopSession.cursor
    private var externalDisplay by mutableStateOf<Display?>(null)

    /** Tasto Trasmetti: finestra "Schermo wireless / Browser web". */
    private var castChoiceOpen by mutableStateOf(false)

    private lateinit var displayManager: DisplayManager
    private val handler = Handler(Looper.getMainLooper())
    private var desktopLaunchAttemptedFor: Int? = null
    private var keyboardOpen = false
    private var focusSink: View? = null
    private val ensureDesktop = Runnable { ensureDesktopRunning() }

    // --- Modalità Presentazione ---
    private lateinit var widgets: WidgetController
    /** Plance della Presentazione aperte, per displayId (una per monitor). */
    private val presentations = HashMap<Int, DesktopPresentation>()

    /** Dimensione dell'interfaccia cambiata nell'app Schermi: la plancia di quel monitor si ricrea. */
    private val displaySettingsListener = object : it.brm4t.desktopmode.desktop.DisplaySettings.Listener {
        override fun onUiScaleChanged(key: String) {
            handler.post { recreatePresentation(key) }
        }
    }
    // Orientamento del telefono: DesktopSession.orientation (impostazioni ⚙). Con Chromecast/Nest
    // lo schermo trasmesso copia l'orientamento del telefono: va scelto PRIMA di avviare la trasmissione.
    private var appliedMode: CastMode? = null
    private var appliedDisplayId: Int? = null
    private var appliedDisplayIds: Set<Int> = emptySet()

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshExternalDisplay()
        override fun onDisplayRemoved(displayId: Int) = refreshExternalDisplay()
        override fun onDisplayChanged(displayId: Int) = refreshExternalDisplay()
    }

    /** Lo schermo del browser sta cambiando misura: la sua plancia si riapre dopo, non prima. */
    private var webResizing = false

    /**
     * Browser a schermo intero (o finestra ridimensionata): come recreatePresentation, la plancia
     * esce dall'elenco PRIMA di chiuderla, così non è un "monitor scollegato" e le finestre
     * restano dove sono; si riapre alla misura nuova appena Android l'ha applicata.
     */
    private val webResizeHooks = object : WebShare.ResizeHooks {
        override fun beforeResize(displayId: Int) {
            webResizing = true
            presentations.remove(displayId)?.let { runCatching { it.dismiss() } }
        }

        override fun afterResize(displayId: Int) {
            handler.postDelayed({
                webResizing = false
                refreshExternalDisplay()
            }, 300)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Fuori dall'app, con lo schermo esterno: joystick sul telefono per muovere il cursore.
        it.brm4t.desktopmode.desktop.PhoneTouchpad.install(application)
        displayManager = getSystemService(DisplayManager::class.java)
        displayManager.registerDisplayListener(displayListener, handler)
        WebShare.resizeHooks = webResizeHooks
        // Android Auto: con l'app aperta lo schermo dell'auto diventa un monitor (vedi CarDisplay).
        it.brm4t.desktopmode.car.CarDisplay.attachHost(this)
        it.brm4t.desktopmode.desktop.DisplaySettings.addListener(displaySettingsListener)
        // Ogni nuovo avvio parte in modalità desktop.
        DesktopSession.exitMirroring()
        DesktopSession.init(this)
        // Statistiche dei consumi (app Attività → Consumi): registra solo se l'utente l'ha accesa.
        it.brm4t.desktopmode.desktop.EnergyRecorder.start(this)
        // KDE Connect: il trackpad può comandare un PC sulla stessa rete Wi‑Fi.
        it.brm4t.desktopmode.kde.KdeConnect.init(this)
        // Notifica stile media player per PC (KDE), browser e Lettore interno.
        it.brm4t.desktopmode.desktop.MediaNotifier.init(this)
        // Preferenze della tastiera PC (posizione in orizzontale) già pronte alla prima apertura.
        it.brm4t.desktopmode.ui.PcKeyboardPrefs.init(this)
        DesktopSession.mouse.register(this)
        // Modalità App col mouse esterno: il focus torna al telefono (solo se siamo in primo piano).
        DesktopSession.mouse.reclaimFocus = {
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && isTrackpadMode()) focusPhoneDisplay()
        }
        widgets = WidgetController(this)
        // Orientamento scelto nelle impostazioni (⚙): resta anche riaprendo l'app.
        applyLandscapeChoice()

        setContent {
            DesktopModeTheme {
                // È un launcher: Indietro non chiude nulla. In modalità trackpad va all'app sulla TV.
                BackHandler {
                    if (isTrackpadMode()) DesktopSession.backFromPhone()
                }
                val display = externalDisplay
                val tvOn = display != null && !DesktopSession.mirroring
                androidx.compose.runtime.SideEffect { it.brm4t.desktopmode.kde.KdeConnect.tvConnected = tvOn }
                // PC scelto/collegato con KDE (anche senza monitor): il mouse esterno va catturato o rilasciato.
                val kdeInput = it.brm4t.desktopmode.kde.KdeConnect.inputActive
                androidx.compose.runtime.LaunchedEffect(kdeInput, tvOn) { updateExternalMouse() }
                // Finestra di KDE Connect (ricerca dei PC, associazione), sopra qualsiasi pagina.
                it.brm4t.desktopmode.ui.KdeConnectDialog()
                // Trasmetti: schermo wireless o browser web; poi codice e indirizzo per il browser.
                it.brm4t.desktopmode.ui.CastChoiceDialog(
                    open = castChoiceOpen,
                    onDismiss = { castChoiceOpen = false },
                    onWireless = ::openCastPanel,
                )
                it.brm4t.desktopmode.ui.WebShareDialog()
                // Audio nel browser: permesso del microfono e consenso di Android quando servono.
                it.brm4t.desktopmode.ui.WebShareAudioConsent()
                // Lucchetto (schermo nero): stessa gestione con la TV e in modalità KDE.
                val onScreenLockChanged: (Boolean) -> Unit = { locked ->
                    screenLocked = locked
                    it.brm4t.desktopmode.desktop.PhoneScreenLock.locked = locked
                    handler.removeCallbacks(dimRunnable)
                    // Blocco finto: schermo nero senza barre; luminosità normale finché si vedono i
                    // controlli, minima quando spariscono (vedi applyScreenLook).
                    dimmed = false
                    applyScreenLook()
                    updateProximity()
                    if (!locked) scheduleDim()
                }
                // Nel lucchetto i controlli spariscono e ricompaiono: luminosità e Hz li seguono.
                val lockControls = it.brm4t.desktopmode.desktop.PhoneScreenLock.controlsVisible
                androidx.compose.runtime.LaunchedEffect(lockControls) { if (screenLocked) applyScreenLook() }
                // Ruotando il telefono la schermata si assesta con un piccolo rimbalzo.
                it.brm4t.desktopmode.ui.RotationSettle {
                    if (display != null && !DesktopSession.mirroring) {
                        TrackpadScreen(
                            cursor = cursor,
                            displayName = display.name,
                            control = DesktopSession.systemControl,
                            onEnableAccessibility = {
                                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            },
                            onOpenWindow = {
                                AppLauncher.bringToFront(this, it.packageName, display.displayId)
                            },
                            onKeyboardVisibilityChanged = { open ->
                                keyboardOpen = open
                                updateFocusability()
                                // Finito di scrivere: il focus torna all'app sul monitor.
                                // Con il mouse esterno invece resta al telefono, che lo tiene catturato.
                                if (!open && DesktopSession.effectiveMode == CastMode.APPS && !DesktopSession.mouse.active) {
                                    DesktopSession.systemControl?.focusExternalDisplay()
                                }
                            },
                            onMirroring = ::enterMirroring,
                            onDisconnect = ::disconnectTv,
                            mode = DesktopSession.effectiveMode,
                            appsUnavailable = DesktopSession.appsRejected,
                            onModeChange = DesktopSession::setMode,
                            presentation = DesktopSession.presentationHost,
                            onOrientationChanged = ::applyLandscapeChoice,
                            onScreenLockChanged = onScreenLockChanged,
                        )
                    } else {
                        PhoneLauncherScreen(
                            apps = DesktopSession.apps,
                            mirroringDisplayName = display?.name,
                            mirrorOnly = false,
                            onDesktopMode = ::exitMirroring,
                            // Condivisione nel browser già avviata (nessun browser ancora collegato):
                            // Trasmetti riapre codice e scelte invece di chiedere di nuovo dove trasmettere.
                            onCast = { if (WebShare.active) WebShare.openSetup(this) else castChoiceOpen = true },
                            onDisconnect = ::disconnectTv,
                            onLaunchOnPhone = {
                                startActivity(Intent(this, PhoneDesktopActivity::class.java))
                            },
                            onLaunch = { AppLauncher.launch(this, it, null) },
                            mode = DesktopSession.effectiveMode,
                            onModeChange = DesktopSession::setMode,
                            onOrientationChanged = ::applyLandscapeChoice,
                            onScreenLockChanged = onScreenLockChanged,
                        )
                    }
                }
            }
        }
        refreshExternalDisplay()
        // Se il desktop passa in mirroring da fuori (es. schermo che accetta solo la duplicazione)
        // aggiorniamo flag della finestra e stato del cursore.
        lifecycleScope.launch {
            snapshotFlow { DesktopSession.mirroring }.drop(1).collect { refreshExternalDisplay() }
        }
        // Cambio modalità (interruttore o schermo che rifiuta le app): riconfiguriamo lo schermo.
        lifecycleScope.launch {
            snapshotFlow { DesktopSession.effectiveMode }.drop(1).collect { refreshExternalDisplay() }
        }
    }

    override fun onStart() {
        super.onStart()
        widgets.start()
    }

    override fun onStop() {
        widgets.stop()
        DesktopSession.savePresentation()
        super.onStop()
    }

    @Deprecated("Necessario per la configurazione dei widget")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        widgets.handleActivityResult(requestCode, resultCode)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { DesktopSession.refreshApps(this@MainActivity) }
        // Tornando su DesktopMode dal telefono il focus può essere finito sul telefono.
        DesktopSession.externalFocusLost = true
        refreshExternalDisplay()
        reopenPhoneDesktop()
        // Tornando nell'app col lucchetto ancora chiuso si riaccende la prossimità.
        updateProximity()
        // Aperta toccando la notifica "Scaricato" di FireBrowser: apre il file (sul monitor se c'è).
        it.brm4t.desktopmode.presentation.DownloadNotifier.handleIntent(this, intent)
        // Aperta toccando la notifica di un sito: clic al sito e scheda davanti sul monitor.
        it.brm4t.desktopmode.presentation.FireWebNotifications.handleIntent(intent)
        // Aperta dalla notifica della condivisione nel browser: codice e indirizzo.
        if (intent?.getBooleanExtra(EXTRA_WEB_SHARE, false) == true) {
            intent.removeExtra(EXTRA_WEB_SHARE)
            if (WebShare.active) WebShare.dialogOpen = true
        }
    }

    /**
     * Si era usciti da "Lancia su telefono" col tasto Home (non col pulsante ⌂ Launcher):
     * riaprendo l'app si torna lì, con finestre e schede com'erano.
     */
    private fun reopenPhoneDesktop() {
        // Aperta dall'auto, o con l'app sullo schermo dell'auto: il telefono fa da trackpad, non
        // la plancia. La scelta salvata si cancella, così non torna nemmeno rientrando nell'app
        // (lo schermo virtuale dell'auto può arrivare un attimo dopo: externalDisplay è ancora null).
        val fromCar = intent?.getBooleanExtra(it.brm4t.desktopmode.car.CarDisplay.EXTRA_FROM_CAR, false) == true
        if (fromCar || it.brm4t.desktopmode.car.CarDisplay.active) {
            DesktopSession.phoneDesktopWanted = false
            return
        }
        if (externalDisplay != null || !DesktopSession.phoneDesktopWanted) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        // Riaprendo l'app (singleTask) Android chiude la plancia del telefono che stava sopra:
        // aspettiamo che abbia rilasciato le schede del browser e la riapriamo.
        if (DesktopSession.closePhoneDesktop { reopenPhoneDesktop() }) return
        startActivity(Intent(this, PhoneDesktopActivity::class.java))
    }

    override fun onPause() {
        // Fuori dal trackpad lo schermo torna alla luminosità normale.
        handler.removeCallbacks(dimRunnable)
        setDimmed(false)
        super.onPause()
        // Fuori dall'app il sensore di prossimità non deve spegnere lo schermo.
        updateProximity()
    }

    /** Prossimità attiva solo col lucchetto chiuso e l'app davanti (telefono girato = pannello spento). */
    private fun updateProximity() {
        val on = screenLocked && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !isFinishing
        it.brm4t.desktopmode.desktop.PhoneScreenLock.setProximity(this, on)
    }

    // --- Risparmio batteria: col trackpad inutilizzato lo schermo del telefono si abbassa al minimo ---
    private var dimmed = false
    /** Schermo nero col lucchetto (barre nascoste, luminosità normale). */
    private var screenLocked = false
    private val dimRunnable = Runnable {
        // Mentre si scrive con la tastiera (finestra a parte) non abbassiamo.
        if (keyboardOpen) scheduleDim() else setDimmed(true)
    }

    private fun setDimmed(dim: Boolean) {
        if (dimmed == dim) return
        dimmed = dim
        applyScreenLook()
    }

    /**
     * Luminosità e barre di sistema, applicate sia alla finestra principale sia alla focus sink:
     * in modalità trackpad il focus ce l'ha la sink, e Android segue la finestra con il focus.
     */
    private fun applyScreenLook() {
        val lockControls = it.brm4t.desktopmode.desktop.PhoneScreenLock.controlsVisible
        val brightness = when {
            // Bloccato coi controlli visibili: luminosità normale (abbassarla rendeva illeggibili
            // barra di avanzamento e tasti ♪). Spariti i controlli è tutto nero: al minimo, così
            // anche la stima "Schermo" di Android (tempo × luminosità) scende.
            screenLocked -> if (lockControls) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else DIM_BRIGHTNESS
            dimmed -> DIM_BRIGHTNESS
            else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        // Frequenza del pannello: col lucchetto la più bassa (≥ 60 Hz a controlli visibili),
        // altrimenti decide il sistema (0).
        val phoneDisplay = window.decorView.display
        val modeId = if (screenLocked && phoneDisplay != null) {
            it.brm4t.desktopmode.desktop.PhoneScreenLock.lowRefreshModeId(phoneDisplay, lockControls)
        } else 0
        window.attributes = window.attributes.apply {
            screenBrightness = brightness
            preferredDisplayModeId = modeId
        }
        val sink = focusSink
        (sink?.layoutParams as? WindowManager.LayoutParams)?.let { lp ->
            // La sink ha il focus in modalità trackpad: Android segue anche le sue richieste.
            if (lp.screenBrightness != brightness || lp.preferredDisplayModeId != modeId) {
                lp.screenBrightness = brightness
                lp.preferredDisplayModeId = modeId
                runCatching { windowManager.updateViewLayout(sink, lp) }
            }
        }
        // Schermo bloccato: niente barra di stato né barra di navigazione (tutto nero).
        val bars = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        val main = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        main.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (screenLocked) main.hide(bars) else main.show(bars)
        if (sink != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            sink.windowInsetsController?.let { c ->
                c.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                val t = android.view.WindowInsets.Type.systemBars()
                if (screenLocked) c.hide(t) else c.show(t)
            }
        }
    }

    /** Riparte il conto alla rovescia (solo in modalità trackpad, non in mirroring). */
    private fun scheduleDim() {
        handler.removeCallbacks(dimRunnable)
        if (isTrackpadMode() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            handler.postDelayed(dimRunnable, DIM_DELAY_MS)
        } else {
            setDimmed(false)
        }
    }

    // Controller mentre la finestra principale ha il focus (es. pannello tastiera aperto).
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        (isTrackpadMode() && DesktopSession.gamepad.onKey(event)) ||
            // PC scelto con KDE Connect: la tastiera fisica va al PC, come il mouse.
            it.brm4t.desktopmode.kde.KdeConnect.physicalKey(event) ||
            // Tastiera fisica: Ctrl + / Ctrl − / Ctrl 0 = zoom della finestra sul monitor.
            (isTrackpadMode() && it.brm4t.desktopmode.desktop.ZoomShortcuts.onKey(event)) ||
            // Alt+Tab (selettore finestre) e Win + frecce (finestre affiancate).
            (isTrackpadMode() && DesktopSession.presentationHost?.windowKey(event) == true) ||
            super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean =
        (isTrackpadMode() && DesktopSession.gamepad.onMotion(ev)) || super.dispatchGenericMotionEvent(ev)

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // Primo tocco: torna la luminosità; il conto riparte quando si alza il dito.
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (!screenLocked) {
                handler.removeCallbacks(dimRunnable)
                setDimmed(false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!screenLocked) scheduleDim()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        handler.removeCallbacks(dimRunnable)
        it.brm4t.desktopmode.desktop.PhoneScreenLock.setProximity(this, false)
        it.brm4t.desktopmode.desktop.PhoneScreenLock.locked = false
        // Chiudendo DesktopMode lo schermo esterno torna a duplicare il telefono
        // (il browser invece non avrebbe più niente da mostrare: la condivisione si ferma).
        if (WebShare.resizeHooks === webResizeHooks) WebShare.resizeHooks = null
        // (l'auto nemmeno: lo schermo virtuale sparisce e torna il messaggio "Apri l'app").
        if (WebShare.active) WebShare.stop()
        else if (externalDisplay != null && !DesktopSession.mirroring && !isCarDisplay(externalDisplay)) {
            DesktopSession.enterMirroring()
        }
        it.brm4t.desktopmode.car.CarDisplay.detachHost(this)
        displayManager.unregisterDisplayListener(displayListener)
        it.brm4t.desktopmode.desktop.DisplaySettings.removeListener(displaySettingsListener)
        handler.removeCallbacks(ensureDesktop)
        removeFocusSink()
        DesktopSession.mouse.enabled = false
        DesktopSession.mouse.reclaimFocus = null
        DesktopSession.mouse.unregister()
        dismissPresentation()
        super.onDestroy()
    }

    private fun refreshExternalDisplay() {
        var externals = displayManager
            .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .filter { it.displayId != Display.DEFAULT_DISPLAY }
        // Condivisione nel browser solo senza monitor: se se ne collega uno, si ferma e vince il monitor.
        if (WebShare.active && externals.any { !WebShare.isWebDisplay(it) }) {
            WebShare.stop("Monitor collegato: condivisione nel browser fermata")
            externals = externals.filter { !WebShare.isWebDisplay(it) }
        }
        // Con due monitor: lo schermo 1 scelto nell'app Schermi (altrimenti il primo trovato).
        val primary = externals.firstOrNull { ScreenLayout.keyOf(it) == ScreenLayout.primaryKey }
            ?: externals.firstOrNull()
        refreshExternalDisplay(primary, externals)
    }

    private fun refreshExternalDisplay(display: Display?, externals: List<Display>) {
        externalDisplay = display
        scheduleDim()

        // Collegato dalla schermata "Trasmetti": torniamo noi in primo piano (trackpad).
        if (display != null && castRequested && !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            castRequested = false
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            )
        }

        if (display == null) {
            dismissPresentation()
            // Il tasto ↻ resta valido anche senza TV (pagina iniziale).
            applyLandscapeChoice()
            appliedMode = null
            appliedDisplayId = null
            appliedDisplayIds = emptySet()
            cursor.setDisplay(null, IntSize.Zero)
            desktopLaunchAttemptedFor = null
            keyboardOpen = false
            updateFocusability()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            return
        }
        updateFocusability()
        // Lo schermo resta acceso anche in mirroring (si sta proiettando).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (DesktopSession.mirroring) {
            dismissPresentation()
            releaseLandscape()
            appliedMode = null
            cursor.setDisplay(null, IntSize.Zero)
            handler.removeCallbacks(ensureDesktop)
            return
        }

        // Monitor appena collegato (prima non c'era niente): si parte sempre dalla Presentazione,
        // e se il trackpad comandava il PC con KDE torna al monitor (il PC resta collegato).
        if (appliedDisplayId == null) {
            DesktopSession.setMode(CastMode.PRESENTATION)
            it.brm4t.desktopmode.kde.KdeConnect.useForInput = false
        }
        // Schermo nuovo: riproviamo la modalità scelta dall'utente.
        if (display.displayId != appliedDisplayId) DesktopSession.resetRejection()
        // Negli schermi del browser e dell'auto le app del telefono non si aprono: sempre la Presentazione.
        if (WebShare.isWebDisplay(display) || isCarDisplay(display)) DesktopSession.onExternalDisplayRejected()
        val mode = DesktopSession.effectiveMode
        val displayIds = externals.map { it.displayId }.toSet()
        // Dov'era il cursore prima del reset qui sotto (per lasciarlo sul monitor rimasto collegato).
        val previousCursorDisplay = cursor.displayId
        val previousCursorPos = cursor.position
        if (mode != appliedMode || display.displayId != appliedDisplayId || displayIds != appliedDisplayIds) {
            // Così il servizio di accessibilità rivaluta lo schermo (overlay sì/no).
            cursor.setDisplay(null, IntSize.Zero)
        }
        // Da App a Presentazione: il focus è ancora sulla TV (app aperte lì). Lo riportiamo
        // subito sul telefono, così il trackpad riprende il mouse esterno all'istante.
        if (mode == CastMode.PRESENTATION && appliedMode == CastMode.APPS) focusPhoneDisplay()
        appliedMode = mode
        appliedDisplayId = display.displayId
        appliedDisplayIds = displayIds

        val size = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)

        when (mode) {
            CastMode.APPS -> {
                dismissPresentation()
                applyLandscapeChoice()
                cursor.setDisplay(display.displayId, IntSize(size.x, size.y))
                // Breve attesa e poi apriamo il desktop (lo avviava il sistema quando l'app era
                // anche Home, con SECONDARY_HOME).
                handler.removeCallbacks(ensureDesktop)
                handler.postDelayed(ensureDesktop, 1_200)
            }
            CastMode.PRESENTATION -> {
                // "Lancia su telefono" aperto: la stessa plancia va sul monitor, ma prima il telefono
                // deve rilasciare le schede del browser (una sessione Gecko sta in una vista sola).
                if (DesktopSession.closePhoneDesktop { refreshExternalDisplay() }) {
                    DesktopSession.phoneDesktopWanted = false
                    return
                }
                applyLandscapeChoice()
                handler.removeCallbacks(ensureDesktop)
                desktopLaunchAttemptedFor = null
                DesktopSession.closeDesktopActivity()
                // Una plancia per ogni monitor (desktop esteso); con un monitor solo, come sempre.
                showPresentations(externals)
                // Il cursore resta sul monitor dov'è (se c'è ancora), altrimenti va sull'1.
                val target = externals.firstOrNull { it.displayId == previousCursorDisplay } ?: display
                val targetSize = realSize(target)
                if (target.displayId == previousCursorDisplay && cursor.displayId == null) {
                    // Stesso monitor di prima: il cursore resta dov'era invece di tornare al centro.
                    cursor.setDisplay(target.displayId, targetSize)
                    cursor.jumpTo(target.displayId, targetSize, previousCursorPos)
                } else {
                    cursor.setDisplay(target.displayId, targetSize)
                }
            }
        }
    }

    /** Dimensione della plancia: il display intero, tranne col Cast di Google (vedi CastViewport). */
    private fun realSize(display: Display): IntSize =
        it.brm4t.desktopmode.desktop.CastViewport.visibleSize(display)

    // ------------------------------------------------------------ Presentazione

    /** Apre una plancia su ogni monitor e chiude quelle dei monitor scollegati. */
    private fun showPresentations(displays: List<Display>) {
        // Riusa lo stesso controller della Presentazione (sopravvive a scollegamento TV / cambio displayId).
        val controller = DesktopSession.obtainPresentation(this)
        val ids = displays.map { it.displayId }.toSet()
        presentations.keys.filter { it !in ids }.forEach { id ->
            val p = presentations.remove(id)
            controller.detachDisplay(id)
            p?.let { runCatching { it.dismiss() } }
        }
        displays.forEach { showPresentation(it, controller) }
        if (presentations.isNotEmpty()) {
            DesktopSession.presentationHost = controller
            cursor.links = controller
        }
        DesktopKeepAliveService.update(this, presentations.isNotEmpty())
        // Su Android 13+ senza il permesso delle notifiche quella del servizio non si vede:
        // lo chiediamo (una volta) e appena concesso la ripubblichiamo.
        if (presentations.isNotEmpty()) {
            it.brm4t.desktopmode.presentation.DownloadNotifier.canNotify(this) {
                DesktopKeepAliveService.repost(this)
            }
        }
    }

    private fun showPresentation(display: Display, controller: PresentationController) {
        // Schermo del browser a metà del cambio di misura: la plancia si riapre in afterResize.
        if (webResizing && WebShare.isWebDisplay(display)) return
        val id = display.displayId
        val key = ScreenLayout.keyOf(display)
        val current = presentations[id]
        if (current != null && current.isShowing) {
            controller.attachScreen(key, id, realSize(display))
            return
        }
        val p = DesktopPresentation(this, display, cursor) {
            DesktopModeTheme {
                PresentationDesktop(
                    controller = controller,
                    cursor = cursor,
                    widgets = widgets,
                    screenKey = key,
                    displayId = id,
                )
            }
        }
        // Android chiude da solo la Presentation se lo schermo cambia dimensione o si scollega:
        // le finestre di quel monitor passano sull'altro, poi riapriamo quello che serve.
        p.setOnDismissListener {
            if (presentations[id] === p) {
                presentations.remove(id)
                controller.detachDisplay(id)
                if (presentations.isEmpty()) {
                    DesktopSession.presentationHost = null
                    cursor.links = null
                    DesktopSession.pausePresentation()
                    DesktopKeepAliveService.update(this, false)
                }
                handler.post { refreshExternalDisplay() }
            }
        }
        try {
            p.show()
            presentations[id] = p
            controller.attachScreen(key, id, realSize(display))
            measureCastViewport(display, key)
        } catch (e: WindowManager.InvalidDisplayException) {
            Log.w("MainActivity", "Presentazione non mostrabile", e)
        }
    }

    /**
     * Cast di Google: con Shizuku leggiamo la dimensione vera del video al posto della stima;
     * se è diversa, la plancia si riapre alla misura giusta e il cursore si adegua.
     * Non cicla: la seconda volta la misura è già quella in uso.
     */
    private fun measureCastViewport(display: Display, key: String) {
        if (!it.brm4t.desktopmode.desktop.CastViewport.isGoogleCast(display)) return
        lifecycleScope.launch {
            if (it.brm4t.desktopmode.desktop.CastViewport.measure(display)) {
                recreatePresentation(key)
                refreshExternalDisplay()
            }
        }
    }

    /**
     * Riapre la plancia del monitor [key] (nuova densità). La togliamo dall'elenco PRIMA di chiuderla,
     * così le sue finestre non passano sull'altro schermo: riappaiono subito sullo stesso.
     */
    private fun recreatePresentation(key: String) {
        val entry = presentations.entries.firstOrNull { ScreenLayout.keyOf(it.value.display) == key } ?: return
        val display = entry.value.display
        presentations.remove(entry.key)
        runCatching { entry.value.dismiss() }
        showPresentation(display, DesktopSession.obtainPresentation(this))
    }

    private fun dismissPresentation() {
        val all = presentations.values.toList()
        presentations.clear()
        DesktopSession.presentationHost = null
        cursor.links = null
        DesktopSession.pausePresentation()
        all.forEach { runCatching { it.dismiss() } }
        DesktopSession.detachPresentationScreens()
        DesktopKeepAliveService.update(this, false)
    }

    /** Mirroring: il telefono torna libero di ruotare. */
    private fun releaseLandscape() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    /** Rimette l'orientamento scelto nelle impostazioni (⚙), anche dopo il mirroring che lo libera. */
    private fun applyLandscapeChoice() {
        // Con un pad a tutto schermo aperto vale il suo orizzontale (prima un cambio del monitor
        // rimetteva l'orientamento delle impostazioni e il pad tornava in verticale).
        var want = DesktopSession.wantedOrientation
        // Cast di Google (Nest): il display trasmesso segue la rotazione del telefono, e un desktop
        // in verticale sul televisore non serve a niente. Se l'utente non ha scelto un orientamento,
        // il telefono va in orizzontale (sul televisore restano le bande del formato del telefono).
        if (want == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED &&
            displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                .any { d -> it.brm4t.desktopmode.desktop.CastViewport.isGoogleCast(d) }
        ) {
            want = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        if (requestedOrientation != want) requestedOrientation = want
    }

    /**
     * In modalità trackpad la finestra del telefono NON deve prendere il focus:
     * altrimenti Indietro/Home e la tastiera andrebbero al telefono invece che al monitor.
     * Torna focalizzabile solo mentre si scrive con il pannello tastiera.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        DesktopSession.mouse.update()
    }

    /**
     * Tastiera fisica prima della tastiera di Android: SwiftKey & co. si prendono i tasti (lettere,
     * Esc, Canc...) anche senza campo di testo, e non arrivavano mai a noi. Qui: tasti al PC con
     * KDE, Esc che toglie lo schermo intero, Alt+Tab e Win+frecce. true = tasto usato.
     */
    private fun preImeKey(event: KeyEvent): Boolean =
        it.brm4t.desktopmode.kde.KdeConnect.physicalKey(event) ||
            (isTrackpadMode() && DesktopSession.presentationHost?.windowKey(event) == true) ||
            // Il resto alla pagina del browser (giochi: W tenuta = si cammina) o ai giochi interni.
            // Solo tastiere vere: la croce di un controller la gestisce GamepadInput.
            (isTrackpadMode() && isAlphabeticKeyboard(event) &&
                DesktopSession.presentationHost?.keyboardKey(event) == true)

    private fun isAlphabeticKeyboard(event: KeyEvent): Boolean {
        val d = event.device ?: return false
        return !d.isVirtual && d.keyboardType == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC
    }

    /** Vista invisibile che riceve i tasti (e il mouse catturato) prima della tastiera di Android. */
    private inner class KeyCatcherView : View(this) {
        init {
            isFocusable = true
            isFocusableInTouchMode = true
        }

        override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean =
            preImeKey(event) || super.onKeyPreIme(keyCode, event)
    }

    /** Senza monitor, col PC scelto in KDE: questa vista cattura il mouse esterno e lo manda al PC. */
    private var kdeMouseView: View? = null

    /**
     * Mouse esterno: catturato col trackpad (monitor collegato) e anche senza monitor se il PC è
     * scelto con KDE Connect (il cursore lo gira già al PC).
     */
    private fun updateExternalMouse() {
        val kdeOnly = !isTrackpadMode() && it.brm4t.desktopmode.kde.KdeConnect.inputActive
        DesktopSession.mouse.enabled = isTrackpadMode() || kdeOnly
        if (kdeOnly) {
            val v = kdeMouseView ?: KeyCatcherView().also {
                addContentView(it, android.view.ViewGroup.LayoutParams(1, 1))
                kdeMouseView = it
            }
            v.requestFocus()
            DesktopSession.mouse.attach(v)
        } else {
            kdeMouseView?.let { DesktopSession.mouse.detach(it) }
        }
    }

    private fun updateFocusability() {
        updateExternalMouse()
        val flag = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (isTrackpadMode() && !keyboardOpen) {
            window.addFlags(flag)
            // La finestra va aggiunta quando l'activity è già attaccata alla window.
            window.decorView.post { addFocusSink() }
        } else {
            window.clearFlags(flag)
            removeFocusSink()
        }
    }

    /**
     * Finestra invisibile di 1px, focalizzabile ma non toccabile.
     * Senza di lei, con la finestra principale NOT_FOCUSABLE, Android non trova una
     * finestra a cui consegnare i tasti del telefono (es. gesto Indietro) e dopo 5s
     * mostra "DesktopMode non risponde" (ANR). Toccando il trackpad il focus non si sposta,
     * perché la finestra toccata (quella principale) non è focalizzabile.
     */
    private fun addFocusSink() {
        if (focusSink != null || keyboardOpen || !isTrackpadMode() || isDestroyed) return
        val token = window.decorView.windowToken ?: return
        val view = KeyCatcherView().apply {
            // Appena la finestrella ha il focus può catturare il mouse esterno.
            viewTreeObserver.addOnWindowFocusChangeListener { DesktopSession.mouse.update() }
            // Fallback per i tasti Indietro "classici" (KeyEvent).
            // Controller in Internal Apps: levetta, frecce e grilletti.
            setOnGenericMotionListener { _, event -> DesktopSession.gamepad.onMotion(event) }
            setOnKeyListener { _, keyCode, event ->
                if (DesktopSession.gamepad.onKey(event)) {
                    true
                } else if (it.brm4t.desktopmode.kde.KdeConnect.physicalKey(event)) {
                    // PC scelto con KDE Connect: la tastiera fisica va al PC anche a pannello chiuso.
                    true
                } else if (DesktopSession.presentationHost?.windowKey(event) == true) {
                    // Tastiera fisica a pannello chiuso: Esc esce dallo schermo intero, Alt+Tab, Win+frecce.
                    true
                } else if (keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) DesktopSession.backFromPhone()
                    true
                } else {
                    false
                }
            }
        }
        val lp = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                // Niente tastiera di Android per questa finestrella: SwiftKey si mangiava i tasti fisici.
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            PixelFormat.TRANSPARENT,
        ).apply {
            this.token = token
            gravity = Gravity.TOP or Gravity.START
            title = "DesktopModeFocusSink"
        }
        try {
            windowManager.addView(view, lp)
            focusSink = view
            DesktopSession.mouse.attach(view)
            // Schermo bloccato o abbassato mentre la sink non c'era: le stesse impostazioni anche a lei.
            if (dimmed || screenLocked) view.post { applyScreenLook() }
            // Gesto Indietro del telefono (predictive back): lo riceve questa finestra,
            // che ha il focus mentre si usa il trackpad → lo giriamo all'app sulla TV.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                view.post {
                    view.findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    ) { DesktopSession.backFromPhone() }
                }
            }
        } catch (e: Exception) {
            Log.w("MainActivity", "Impossibile aggiungere la focus sink", e)
        }
    }

    private fun removeFocusSink() {
        val view = focusSink ?: return
        focusSink = null
        // Si apre il pannello tastiera: i rilasci non arriverebbero più qui (W rimasta premuta nel gioco).
        DesktopSession.presentationHost?.releaseHeldKeys()
        DesktopSession.mouse.detach(view)
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: Exception) {
        }
    }

    /** true dopo aver aperto il pannello Trasmetti: quando la TV si collega torniamo in primo piano. */
    private var castRequested = false

    /**
     * Apre il pannello di trasmissione del telefono (Wi-Fi Display / Miracast).
     * Le app normali non possono avviare la trasmissione da sole: la sceglie l'utente lì.
     */
    private fun openCastPanel() {
        castRequested = true
        val candidates = listOf(
            Intent(Settings.ACTION_CAST_SETTINGS),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
        castRequested = false
    }

    /**
     * Chiude la trasmissione alla TV. Per il Wi-Fi Display (Miracast) Android permette a
     * qualsiasi app di disconnettere: selezioniamo il percorso video "telefono".
     * Se lo schermo resta collegato (HDMI, Chromecast gestito da Google), apriamo il
     * pannello Trasmetti dove l'utente può scollegarlo.
     */
    @Suppress("DEPRECATION")
    private fun disconnectTv() {
        castRequested = false
        // Desktop nel browser: "Scollega" ferma la condivisione.
        if (WebShare.isWebDisplay(externalDisplay)) {
            WebShare.stop()
            return
        }
        // Android Auto non si scollega da qui: si esce dall'app sullo schermo dell'auto.
        if (isCarDisplay(externalDisplay)) {
            Toast.makeText(this, "Per staccare l'auto apri un'altra app su Android Auto", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val router = getSystemService(MediaRouter::class.java)
            router.selectRoute(MediaRouter.ROUTE_TYPE_LIVE_VIDEO, router.defaultRoute)
        }.onFailure { Log.w("FDC", "Disconnessione TV non riuscita", it) }
        handler.postDelayed({
            if (externalDisplay != null) {
                Toast.makeText(this, "Scollega la TV da qui", Toast.LENGTH_SHORT).show()
                for (intent in listOf(Intent(Settings.ACTION_CAST_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS))) {
                    try {
                        startActivity(intent)
                        break
                    } catch (_: ActivityNotFoundException) {
                    }
                }
            }
        }, 1_500)
    }

    private fun isTrackpadMode() = externalDisplay != null && !DesktopSession.mirroring

    private fun isCarDisplay(d: Display?) = it.brm4t.desktopmode.car.CarDisplay.isCarDisplay(d)

    /** Riporta in cima lo schermo del telefono (e quindi il focus alla nostra finestra). */
    private fun focusPhoneDisplay() {
        handler.post {
            runCatching {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION),
                )
            }
            DesktopSession.mouse.update()
        }
    }

    private fun enterMirroring() {
        // Il browser non può duplicare lo schermo del telefono (non è un vero monitor).
        if (WebShare.isWebDisplay(externalDisplay)) {
            Toast.makeText(this, "Nel browser si vede solo il desktop", Toast.LENGTH_SHORT).show()
            return
        }
        if (isCarDisplay(externalDisplay)) {
            Toast.makeText(this, "Sull'auto si vede solo il desktop", Toast.LENGTH_SHORT).show()
            return
        }
        keyboardOpen = false
        handler.removeCallbacks(ensureDesktop)
        DesktopSession.enterMirroring()
        refreshExternalDisplay()
    }

    private fun exitMirroring() {
        DesktopSession.exitMirroring()
        desktopLaunchAttemptedFor = null
        refreshExternalDisplay()
    }

    private fun ensureDesktopRunning() {
        if (DesktopSession.mirroring) return
        val display = externalDisplay ?: return
        val id = display.displayId
        if (DesktopSession.desktopDisplayId == id || desktopLaunchAttemptedFor == id) return
        desktopLaunchAttemptedFor = id
        DesktopActivity.start(this, id)
    }
}
