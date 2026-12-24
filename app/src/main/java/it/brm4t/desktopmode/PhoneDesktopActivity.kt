package it.brm4t.desktopmode

import android.content.Intent
import android.graphics.Point
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import it.brm4t.desktopmode.desktop.CursorController
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.desktop.GamepadInput
import it.brm4t.desktopmode.desktop.TextTarget
import it.brm4t.desktopmode.desktop.ViewInputBackend
import it.brm4t.desktopmode.desktop.WidgetController
import it.brm4t.desktopmode.presentation.PresentationController
import it.brm4t.desktopmode.presentation.PresentationDesktop
import it.brm4t.desktopmode.ui.CursorOverlay
import it.brm4t.desktopmode.ui.KeyboardPanel
import it.brm4t.desktopmode.ui.theme.DesktopModeTheme
import it.brm4t.desktopmode.ui.trackpadGestures
import kotlinx.coroutines.launch

/**
 * "Lancia su telefono": la plancia della Presentazione direttamente sul telefono.
 * Due modalità (pulsante nella barra):
 * - Tocco: si usa con le dita;
 * - Touchpad: tutto lo schermo è un touchpad che muove un cursore, come sulla TV.
 */
class PhoneDesktopActivity : ComponentActivity() {

    private lateinit var widgets: WidgetController

    /** Cursore SOLO per questa schermata (non quello della TV/servizio di accessibilità). */
    private val cursor = CursorController()
    private var touchpadMode by mutableStateOf(false)
    private var keyboardTarget by mutableStateOf<TextTarget?>(null)

    private var immersiveVideo = false
    private var controller: PresentationController? = null

    /**
     * Controller su questa plancia: nei giochi (Curva, Tondino, browser in modalità gioco) come sui
     * monitor; fuori dai giochi muove il cursore di questa schermata (levetta destra, A = clic, RB =
     * clic destro, levetta sinistra = scorre). B = Indietro. Senza eventi non costa niente.
     */
    private val gamepad by lazy { GamepadInput(cursor, hostOf = { controller }, back = ::padBack) }

    /** Cursore mostrato perché lo sta usando il controller (sparisce al primo tocco dello schermo). */
    private var padCursor by mutableStateOf(false)

    /** Orientamento scelto nelle impostazioni (⚙): vale anche qui. */
    private fun applyLandscapeChoice() {
        requestedOrientation = DesktopSession.wantedOrientation
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        applySystemBars()
        DesktopSession.init(this)
        applyLandscapeChoice()
        widgets = WidgetController(this)
        // Stessa plancia (finestre, schede del browser) della Presentazione sui monitor: resta in memoria
        // uscendo da qui, si salva da sola (anche se Android chiude l'app) e trasmettendo la si ritrova.
        val controller = DesktopSession.obtainPresentation(this).apply { touchMode = true }
        this.controller = controller
        DesktopSession.registerPhoneDesktop(this)
        DesktopSession.phoneDesktopWanted = true
        if (DesktopSession.apps.isEmpty()) {
            lifecycleScope.launch { DesktopSession.refreshApps(this@PhoneDesktopActivity) }
        }

        // Livello 1: la plancia. Riceve anche i click simulati del cursore.
        val desktopView = ComposeView(this).apply {
            setContent {
                DesktopModeTheme {
                    val immersive = controller.topWindow?.immersive == true
                    LaunchedEffect(immersive) {
                        immersiveVideo = immersive
                        applySystemBars()
                    }
                    Box(Modifier.fillMaxSize().background(Color.Black).navigationBarsPadding()) {
                        PresentationDesktop(
                            controller = controller,
                            cursor = cursor,
                            widgets = widgets,
                            touchMode = true,
                            trayExtras = { TrayButtons() },
                        )
                    }
                }
            }
        }
        cursor.viewBackend = ViewInputBackend(desktopView)

        // Livello 2 (sopra): touchpad a tutto schermo, cursore e pannello di scrittura.
        // Se non c'è niente sotto il dito i tocchi passano alla plancia.
        val overlayView = ComposeView(this).apply {
            setContent {
                DesktopModeTheme {
                    fun closeKeyboard() {
                        keyboardTarget?.onKeyboardClosed()
                        keyboardTarget = null
                    }
                    // Indietro: chiude/torna indietro; se non c'è niente aperto torna al launcher.
                    BackHandler {
                        when {
                            keyboardTarget != null -> closeKeyboard()
                            controller.isIdle -> leave()
                            else -> controller.back()
                        }
                    }
                    val request = DesktopSession.keyboardRequest
                    var handled by remember { mutableStateOf(request) }
                    LaunchedEffect(request) {
                        if (request != handled) {
                            handled = request
                            val next = controller.focusedTextField()
                            if (keyboardTarget !== next) keyboardTarget?.onKeyboardClosed()
                            keyboardTarget = next
                        }
                    }

                    Box(Modifier.fillMaxSize()) {
                        if (touchpadMode) Box(Modifier.fillMaxSize().trackpadGestures(cursor))
                        if (touchpadMode || padCursor) CursorOverlay(cursor)
                        keyboardTarget?.let { target ->
                            Box(
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .imePadding()
                                    .navigationBarsPadding()
                                    .padding(8.dp),
                            ) {
                                KeyboardPanel(target, onClose = ::closeKeyboard)
                            }
                        }
                    }
                }
            }
        }

        setContentView(
            FrameLayout(this).apply {
                addView(desktopView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(overlayView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            },
        )
        updateCursorBounds()
    }

    // Controller (tasti e levette): prima a GamepadInput, il resto come sempre.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (gamepad.onKey(event)) {
            notePad()
            return true
        }
        // Tastiera fisica con un gioco interno in primo piano: come sui monitor (frecce/WASD, Invio, Esc, P…).
        // Solo nei giochi: nel browser i tasti restano alla pagina come sempre.
        val c = controller
        val dev = event.device
        if (c != null && c.topWindow?.state is it.brm4t.desktopmode.presentation.InternalGame &&
            dev != null && !dev.isVirtual && dev.keyboardType == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC &&
            c.keyboardKey(event)
        ) return true
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (gamepad.onMotion(ev)) {
            notePad()
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // Si torna alle dita: il cursore del controller si nasconde.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && padCursor) padCursor = false
        return super.dispatchTouchEvent(ev)
    }

    /** Controller usato fuori da un gioco: si mostra il cursore che sta muovendo. */
    private fun notePad() {
        if (controller?.activeGame == null && !padCursor) padCursor = true
    }

    /** B del controller: come Indietro, ma senza uscire dalla plancia (per quello c'è ⌂ Launcher). */
    private fun padBack() {
        val c = controller ?: return
        when {
            keyboardTarget != null -> {
                keyboardTarget?.onKeyboardClosed()
                keyboardTarget = null
            }
            !c.isIdle -> c.back()
        }
    }

    /** Il cursore si muove su tutto lo schermo del telefono. */
    private fun updateCursorBounds() {
        val size = Point()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealSize(size)
        // Id fittizio (-1): questo cursore non è legato a nessuno schermo esterno.
        cursor.setDisplay(-1, IntSize(size.x, size.y))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemBars()
    }

    /** Nasconde sempre la barra di stato sopra; nei video a schermo intero nasconde anche quella sotto. */
    private fun applySystemBars() {
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.statusBars())
        if (immersiveVideo) {
            insets.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            insets.show(WindowInsetsCompat.Type.navigationBars())
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        updateCursorBounds()
    }

    /** Pulsanti nella barra: modalità tocco/touchpad e ritorno al launcher. */
    @Composable
    private fun TrayButtons() {
        Row {
            TrayPill(if (touchpadMode) "🖱 Touchpad" else "✋ Tocco", highlighted = touchpadMode) {
                touchpadMode = !touchpadMode
            }
            Box(Modifier.padding(start = 6.dp)) {
                TrayPill("⌂ Launcher", highlighted = false) { leave() }
            }
        }
    }

    @Composable
    private fun TrayPill(label: String, highlighted: Boolean, onClick: () -> Unit) {
        Box(
            Modifier
                .height(28.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (highlighted) it.brm4t.desktopmode.ui.theme.Fdc.accentFill else Color.White.copy(alpha = 0.1f))
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = Color.White, fontSize = 11.sp)
        }
    }

    override fun onStart() {
        super.onStart()
        DesktopSession.phoneDesktopVisible = true
        widgets.start()
    }

    override fun onStop() {
        widgets.stop()
        DesktopSession.savePresentation()
        // Plancia non più a schermo (Home, altra app, schermo spento, uscita): se non ce n'è
        // un'altra visibile i player si fermano.
        DesktopSession.phoneDesktopVisible = false
        super.onStop()
    }

    /** Uscita scelta dall'utente: riaprendo l'app si torna alla pagina iniziale (la plancia resta in memoria). */
    private fun leave() {
        DesktopSession.phoneDesktopWanted = false
        finish()
    }

    override fun onDestroy() {
        DesktopSession.savePresentation()
        // Se la plancia passa sul monitor, lì si usa col cursore e la tastiera del telefono.
        controller?.touchMode = false
        controller = null
        super.onDestroy()
        DesktopSession.unregisterPhoneDesktop(this)
    }

    @Deprecated("Necessario per la configurazione dei widget")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        widgets.handleActivityResult(requestCode, resultCode)
    }
}
