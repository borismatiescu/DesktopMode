package it.brm4t.desktopmode.desktop

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import it.brm4t.desktopmode.DesktopActivity
import it.brm4t.desktopmode.data.AppLauncher
import it.brm4t.desktopmode.ui.WordSuggestions
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset

/**
 * Servizio di accessibilità che:
 * - disegna il cursore SOPRA tutte le finestre dello schermo esterno
 * - invia click/trascinamenti a qualsiasi app (GestureInputBackend)
 */
class CursorAccessibilityService : AccessibilityService(), CursorController.Listener {

    private val cursor = DesktopSession.cursor
    private var backend: InputBackend? = null
    private var overlay: CursorView? = null
    private var overlayWm: WindowManager? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private val handler = Handler(Looper.getMainLooper())
    private var shell: DesktopShellOverlay? = null
    /**
     * Elenco delle finestre (getWindows) su un thread a parte: è una chiamata al sistema che su
     * Samsung, mentre nasce uno schermo, resta ferma fino a 5 secondi ("wait for adding window
     * timeout"); sul thread principale bloccava l'app intera (accendendo Simula sul Galaxy A36).
     */
    private val windowsExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val refreshWindows = Runnable {
        // Le app aperte servono solo alla taskbar delle app esterne: in Presentazione niente.
        if (shell == null) return@Runnable
        // runCatching: a servizio spento l'esecutore rifiuta i lavori nuovi.
        runCatching {
            windowsExecutor.execute {
                val list = runCatching { control.openWindows() }.getOrDefault(emptyList())
                // Nel frattempo si è passati alla Presentazione o lo schermo è sparito: si scarta.
                handler.post { if (shell != null) DesktopSession.openWindows = list }
            }
        }
    }
    private var lastBackAt = 0L
    private var backRetried = false
    private var overlayDisplay: Display? = null
    /** Lato del riquadro del cursore con dimensione normale (px). */
    private var baseCursorPx = 0

    /** Puntatore o risoluzione cambiati nell'app Schermi: aggiorniamo il cursore sopra le app. */
    private val settingsListener = object : DisplaySettings.Listener {
        override fun onPointerChanged() {
            val view = overlay ?: return
            val lp = overlayParams ?: return
            val size = (baseCursorPx * DisplaySettings.pointerSize).toInt().coerceAtLeast(1)
            if (lp.width != size) {
                lp.width = size
                lp.height = size
                runCatching { overlayWm?.updateViewLayout(view, lp) }
            }
            view.invalidate()
            // Il pallino ha la punta al centro: riposizioniamo la finestra.
            onCursorMoved(cursor.position)
        }

    }

    private fun injectBack() {
        lastBackAt = SystemClock.uptimeMillis()
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private val control = object : SystemControl {
        override fun back() {
            // GLOBAL_ACTION_BACK va al display che ha il focus: se non è lo schermo esterno
            // lo riportiamo lì e premiamo "Indietro" subito dopo.
            val mouse = DesktopSession.mouse
            if (mouse.active) {
                // Col mouse esterno il focus sta sul telefono (per tenerlo catturato):
                // lo prestiamo alla TV giusto il tempo di "Indietro", poi torna al telefono.
                mouse.lendFocusToTv(FOCUS_DELAY_MS + LEND_AFTER_BACK_MS)
                ensureExternalFocus(force = true)
                handler.postDelayed({ injectBack() }, FOCUS_DELAY_MS)
            } else if (ensureExternalFocus(force = DesktopSession.externalFocusLost)) {
                handler.postDelayed({ injectBack() }, FOCUS_DELAY_MS)
            } else {
                injectBack()
            }
        }

        override fun backFromPhone() {
            val now = SystemClock.uptimeMillis()
            if (now - lastBackAt < BACK_ECHO_MS) {
                // Il nostro "Indietro" è finito sul telefono invece che sulla TV:
                // forziamo il focus sulla TV e riproviamo UNA sola volta (niente rimbalzi).
                if (!backRetried) {
                    backRetried = true
                    if (DesktopSession.mouse.active) {
                        DesktopSession.mouse.lendFocusToTv(FOCUS_DELAY_MS + LEND_AFTER_BACK_MS)
                    }
                    ensureExternalFocus(force = true)
                    handler.postDelayed({ injectBack() }, FOCUS_DELAY_MS)
                }
                return
            }
            backRetried = false
            back()
        }

        override fun home() {
            // Il tasto Home di sistema porterebbe alla Home del TELEFONO:
            // mostriamo invece il nostro desktop sullo schermo esterno.
            val id = cursor.displayId ?: return
            DesktopActivity.start(this@CursorAccessibilityService, id)
            DesktopSession.externalFocusLost = false
        }

        override fun focusExternalDisplay() {
            ensureExternalFocus(force = true)
        }

        override fun moveAppsToPhone() {
            // Dal basso verso l'alto, così la finestra che era in cima resta in cima.
            openWindows().asReversed().forEach {
                AppLauncher.bringToFront(this@CursorAccessibilityService, it.packageName, Display.DEFAULT_DISPLAY)
            }
        }

        override fun systemRecents() {
            performGlobalAction(GLOBAL_ACTION_RECENTS)
        }

        override fun openWindows(): List<OpenWindow> =
            externalWindows()
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { w ->
                    val pkg = w.root?.packageName?.toString() ?: return@mapNotNull null
                    if (pkg == packageName) null else OpenWindow(w.title?.toString().orEmpty(), pkg)
                }
                .distinctBy { it.packageName }

        override fun focusedTextField(): TextTarget? {
            // Menu app aperto: si scrive nella sua ricerca.
            if (DesktopSession.drawerOpen) shell?.let { return it.searchTarget }
            return externalWindows().firstNotNullOfOrNull { w ->
                w.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            }?.let(::NodeTextTarget)
        }
    }

    /**
     * Porta il focus di input sullo schermo esterno riportando in primo piano
     * la finestra più in alto (o il desktop). Ritorna true se ha dovuto farlo.
     */
    private fun ensureExternalFocus(force: Boolean): Boolean {
        val id = cursor.displayId ?: return false
        val windows = externalWindows()
        if (!force && windows.any { it.isFocused }) return false
        val topPackage = windows
            .firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            ?.root?.packageName?.toString()
        if (topPackage != null && topPackage != packageName) {
            AppLauncher.bringToFront(this, topPackage, id)
        } else {
            DesktopActivity.start(this, id)
        }
        DesktopSession.externalFocusLost = false
        return true
    }

    /** Finestre del display esterno, dalla più in alto. */
    private fun externalWindows(): List<AccessibilityWindowInfo> {
        val id = cursor.displayId ?: return emptyList()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        // In Presentazione (niente taskbar di sistema nostra) le finestre delle app non servono, e
        // chiederle mentre nasce lo schermo può bloccare fino a 5 s (vedi windowsExecutor).
        if (shell == null) return emptyList()
        return windowsOnAllDisplays.get(id) ?: emptyList()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        DesktopSession.systemControl = control
        cursor.addListener(this)
        DisplaySettings.addListener(settingsListener)
        onDisplayChanged(cursor.displayId)
        // Touchpad sul telefono fuori dall'app: lo disegna questo servizio. install() anche da qui:
        // se il processo riparte solo per il servizio (MainActivity mai aperta) servono comunque
        // le preferenze e il conteggio delle schermate dell'app.
        PhoneTouchpad.install(application)
        PhoneTouchpad.attachService(this)
        // Preferenze caricate anche se il servizio parte prima dell'app: la dimensione
        // dell'interfaccia scelta per ogni monitor (DisplayScale) vale da subito.
        DesktopSession.init(this)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                // Aggiorna (con un piccolo ritardo) le app aperte mostrate nella taskbar
                // (c'è solo con le app esterne).
                if (shell == null) return
                handler.removeCallbacks(refreshWindows)
                handler.postDelayed(refreshWindows, 250)
            }
        }
    }
    override fun onInterrupt() = Unit

    override fun onDisplayChanged(displayId: Int?) {
        PhoneTouchpad.update()
        teardown()
        if (displayId == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        // In Presentazione cursore, barra e click sono gestiti dalla Presentazione stessa.
        if (DesktopSession.effectiveMode == CastMode.PRESENTATION) return
        val gb = GestureInputBackend(this, displayId)
        backend = gb
        cursor.gestureBackend = gb
        attachOverlay(displayId)
        onCursorMoved(cursor.position)
        handler.post(refreshWindows)
    }

    override fun onCursorMoved(position: Offset) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) shell?.onCursorMoved(position)
        val view = overlay ?: return
        val lp = overlayParams ?: return
        // La finestra parte dall'angolo della forma, non dalla punta (per il pallino è il centro).
        val o = PointerShapes.origin(DisplaySettings.pointerStyle)
        val unit = view.unit
        lp.x = (position.x + o.x * unit).toInt()
        lp.y = (position.y + o.y * unit).toInt()
        try {
            overlayWm?.updateViewLayout(view, lp)
        } catch (e: Exception) {
            Log.w(TAG, "updateViewLayout fallito", e)
        }
    }

    override fun onPressedChanged(pressed: Boolean) {
        overlay?.clicking = pressed
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun attachOverlay(displayId: Int) {
        val display = getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return
        try {
            val ctx = createDisplayContext(display)
                .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
            val wm = ctx.getSystemService(WindowManager::class.java)
            // Interfaccia scalata in base alla risoluzione (in 4K non diventa minuscola).
            val scaled = DisplayScale.wrap(ctx, display)
            // Prima la taskbar, poi il cursore: così il cursore resta sopra la taskbar.
            shell = DesktopShellOverlay(scaled, wm, displayId).also { it.attach() }
            baseCursorPx = (PointerShapes.BOX_UNITS * 1.4f * scaled.resources.displayMetrics.density).toInt() + 4
            val size = (baseCursorPx * DisplaySettings.pointerSize).toInt().coerceAtLeast(1)
            val lp = WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            overlayDisplay = display
            val view = CursorView(scaled)
            wm.addView(view, lp)
            overlay = view
            overlayWm = wm
            overlayParams = lp
            cursor.systemCursorVisible = true
        } catch (e: Exception) {
            Log.w(TAG, "Impossibile mostrare il cursore sul display $displayId", e)
        }
    }

    private fun teardown() {
        handler.removeCallbacks(refreshWindows)
        shell?.detach()
        shell = null
        DesktopSession.openWindows = emptyList()
        overlay?.let { v ->
            try {
                overlayWm?.removeView(v)
            } catch (_: Exception) {
            }
        }
        overlay = null
        overlayWm = null
        overlayParams = null
        overlayDisplay = null
        cursor.systemCursorVisible = false
        if (cursor.gestureBackend === backend) cursor.gestureBackend = null
        backend = null
    }

    private fun shutdown() {
        PhoneTouchpad.attachService(null)
        if (DesktopSession.systemControl === control) DesktopSession.systemControl = null
        cursor.removeListener(this)
        DisplaySettings.removeListener(settingsListener)
        teardown()
        windowsExecutor.shutdownNow()
    }

    private companion object {
        const val TAG = "CursorA11yService"
        const val FOCUS_DELAY_MS = 300L
        /** Dopo "Indietro" la TV tiene il focus ancora un po' (se l'Indietro rimbalza si riprova). */
        const val LEND_AFTER_BACK_MS = 400L
        /** Un "Indietro" che arriva al telefono entro questo tempo è il nostro, rimbalzato. */
        const val BACK_ECHO_MS = 1_000L
    }
}

/** Scrive nel campo di testo di un'altra app tramite ACTION_SET_TEXT / ACTION_SET_SELECTION. */
private class NodeTextTarget(private val node: AccessibilityNodeInfo) : TextTarget {
    // Campi password, email e indirizzi delle altre app: niente suggerimenti di parole.
    override val wordSuggestions: Boolean
        get() = !node.isPassword && WordSuggestions.inputTypeAllows(node.inputType, unknownAllowed = true)

    override val text: String
        get() {
            node.refresh()
            return if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        }

    override fun setText(text: String): Boolean = node.performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        },
    )

    private fun setNodeSelection(start: Int, end: Int): Boolean = node.performAction(
        AccessibilityNodeInfo.ACTION_SET_SELECTION,
        Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
        },
    )

    private fun selectionBounds(t: String): Pair<Int, Int>? {
        val rawStart = node.textSelectionStart
        val rawEnd = node.textSelectionEnd
        if (rawStart < 0 || rawEnd < 0) return null
        val start = minOf(rawStart, rawEnd).coerceIn(0, t.length)
        val end = maxOf(rawStart, rawEnd).coerceIn(start, t.length)
        return start to end
    }

    override fun typeText(s: String) {
        val t = text
        val sel = selectionBounds(t)
        if (sel != null) {
            if (setText(t.substring(0, sel.first) + s + t.substring(sel.second))) {
                val pos = sel.first + s.length
                setNodeSelection(pos, pos)
            }
        } else {
            super.typeText(s)
        }
    }

    override fun backspace() {
        val t = text
        val sel = selectionBounds(t) ?: return super.backspace()
        val from = when {
            sel.first != sel.second -> sel.first
            sel.first > 0 -> Character.offsetByCodePoints(t, sel.first, -1)
            else -> return
        }
        if (setText(t.removeRange(from, sel.second))) {
            setNodeSelection(from, from)
        }
    }

    override fun submit(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)

    override val hasCursor: Boolean get() = true

    override fun selectAll() {
        setNodeSelection(0, text.length)
    }

    override fun moveCursor(forward: Boolean) {
        val t = text
        val sel = selectionBounds(t) ?: return
        val next = when {
            sel.first != sel.second -> if (forward) sel.second else sel.first
            forward -> if (sel.second < t.length) Character.offsetByCodePoints(t, sel.second, 1) else sel.second
            else -> if (sel.first > 0) Character.offsetByCodePoints(t, sel.first, -1) else sel.first
        }
        setNodeSelection(next, next)
    }

    // Se nell'app c'è del testo selezionato copiamo solo quello, altrimenti tutto il campo.
    override fun copy(cut: Boolean): String? {
        val t = text
        val sel = selectionBounds(t) ?: return super.copy(cut)
        if (sel.first == sel.second) return super.copy(cut)
        if (cut && setText(t.removeRange(sel.first, sel.second))) {
            setNodeSelection(sel.first, sel.first)
        }
        return t.substring(sel.first, sel.second)
    }

    override fun paste(s: String) = typeText(s)
}

/** Freccia del mouse disegnata con View classiche (nessun lifecycle Compose necessario). */
private class CursorView(context: Context) : View(context) {
    var clicking = false
        set(value) {
            field = value
            invalidate()
        }

    private var shapeStyle: DisplaySettings.PointerStyle? = null
    private var shape = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(72, 0, 0, 0) }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 1.2f
        strokeJoin = Paint.Join.ROUND
    }

    /** Pixel per unità della forma (senza l'effetto del clic). */
    val unit: Float get() = 1.4f * resources.displayMetrics.density * DisplaySettings.pointerSize

    override fun onDraw(canvas: Canvas) {
        // Stile, colore e dimensione scelti nell'app Schermi.
        val style = DisplaySettings.pointerStyle
        if (style != shapeStyle) {
            shapeStyle = style
            shape = PointerShapes.path(style)
        }
        fill.color = DisplaySettings.pointerColor
        fill.alpha = (255 * PointerShapes.fillAlpha(style)).toInt()
        outline.color = DisplaySettings.pointerOutline
        val u = unit
        val o = PointerShapes.origin(style)
        val s = u * (if (clicking) 0.85f else 1f)
        canvas.save()
        // La punta della forma sta in -origin (dentro la finestra).
        canvas.translate(-o.x * u, -o.y * u)
        canvas.scale(s, s)
        if (style != DisplaySettings.PointerStyle.DOT) {
            canvas.save()
            canvas.translate(0.7f, 0.9f)
            canvas.drawPath(shape, shadow)
            canvas.restore()
        }
        canvas.drawPath(shape, fill)
        canvas.drawPath(shape, outline)
        canvas.restore()
    }
}
