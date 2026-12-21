package it.brm4t.desktopmode.desktop

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs

/** Mouse: conteggi → pixel del telefono (poi il cursore applica la sua velocità). */
private const val MOUSE_FACTOR = 0.6f
/** Una "tacca" della rotella = tanti pixel di scorrimento. */
private const val WHEEL_STEP = 60f
/** Movimento (in conteggi) oltre il quale tasto sinistro premuto = trascinamento. */
private const val DRAG_SLOP = 4f
private const val SCROLL_IDLE_MS = 180L
/** Dopo un clic sulla TV aspettiamo che il gesto finisca prima di riprendere il focus. */
private const val RECLAIM_DELAY_MS = 150L
private const val RECLAIM_WINDOW_MS = 3_000L
private const val RECLAIM_MAX = 8

/** Tasti del mouse Android → numero del tasto in JavaScript (0 sinistro, 1 centrale, 2 destro). */
private val LOCK_BUTTONS = listOf(
    MotionEvent.BUTTON_PRIMARY to 0,
    MotionEvent.BUTTON_TERTIARY to 1,
    MotionEvent.BUTTON_SECONDARY to 2,
)

/**
 * Mouse collegato al telefono (USB/Bluetooth) mentre c'è la TV: lo "catturiamo"
 * (pointer capture), così sul telefono non compare la freccia e ogni movimento
 * muove il cursore sulla TV. Tasto sinistro = clic/trascina, destro = menu,
 * rotella = scorrimento, tasto "indietro" del mouse = Indietro.
 *
 * La cattura la può chiedere solo la vista con il focus nella finestra con il focus:
 * la finestrella "focus sink" del trackpad o, mentre si scrive, la vista della tastiera.
 */
class ExternalMouse(private val cursor: CursorController) : InputManager.InputDeviceListener {

    /** true in modalità trackpad (TV collegata, non in mirroring). */
    var enabled = false
        set(value) {
            field = value
            update()
        }

    /**
     * Riporta il focus sul telefono (impostato da MainActivity, che controlla di essere in primo piano).
     * Serve in modalità App: clic e app aperte sulla TV spostano lì il focus e il mouse si sgancerebbe.
     */
    var reclaimFocus: (() -> Unit)? = null

    /** Fino a quando la TV può tenersi il focus (es. per il tempo di un "Indietro"). */
    private var lendUntil = 0L
    private var reclaimCount = 0
    private var reclaimWindowStart = 0L

    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var inputManager: InputManager? = null

    private var buttons = 0
    private var leftDown = false
    private var dragging = false
    private var pressTravel = 0f
    private var scrolling = false
    private var scrollTravel = 0f
    private val endScroll = Runnable { stopScroll() }

    fun register(context: Context) {
        if (inputManager != null) return
        inputManager = context.applicationContext.getSystemService(InputManager::class.java)
            ?.also { it.registerInputDeviceListener(this, handler) }
    }

    fun unregister() {
        inputManager?.unregisterInputDeviceListener(this)
        inputManager = null
    }

    /**
     * Viste che hanno chiesto il mouse, l'ultima in cima. Staccandone una si torna alla precedente
     * ancora nella finestra: prima, staccata la tastiera, il mouse restava senza nessuno che lo
     * catturasse finché un cambio di focus non lo riagganciava ("mouse scollegato" per qualche secondo).
     */
    private val stack = ArrayList<java.lang.ref.WeakReference<View>>()

    /** La vista che ora ha il focus (e quindi può catturare il mouse). */
    fun attach(v: View) {
        stack.removeAll { it.get() == null || it.get() === v }
        stack.add(java.lang.ref.WeakReference(v))
        if (view === v) return update()
        view?.let { old ->
            old.setOnCapturedPointerListener(null)
            if (old.viewTreeObserver.isAlive) old.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            if (old.hasPointerCapture()) old.releasePointerCapture()
        }
        view = v
        v.setOnCapturedPointerListener { _, event -> handle(event) }
        // Se la finestra non ha ancora il focus, riprova quando lo riceve.
        v.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        v.post { update() }
    }

    private val focusListener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { update() }

    fun detach(v: View) {
        stack.removeAll { it.get() == null || it.get() === v }
        if (view !== v) return
        v.setOnCapturedPointerListener(null)
        if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
        if (v.hasPointerCapture()) v.releasePointerCapture()
        view = null
        reset()
        // Torna alla vista precedente ancora attaccata (es. la tastiera PC aperta, o la focus sink).
        stack.lastOrNull { it.get()?.isAttachedToWindow == true }?.get()?.let { attach(it) }
    }

    /** Chiede o rilascia la cattura in base a: modalità trackpad, mouse presente, finestra con il focus. */
    fun update() {
        val v = view ?: return
        val want = enabled && hasMouse()
        if (want && v.hasWindowFocus()) {
            handler.removeCallbacks(reclaimRunnable)
            if (!v.hasPointerCapture()) {
                if (!v.isFocused) v.requestFocus()
                v.requestPointerCapture()
            }
        } else {
            val appsReclaim = want && DesktopSession.effectiveMode == CastMode.APPS
            if (v.hasPointerCapture()) {
                v.releasePointerCapture()
                // In modalità App il focus torna fra un attimo: teniamo il trascinamento in corso.
                if (!appsReclaim) reset()
            }
            // Modalità App: il focus è finito sulla TV (clic, app aperta...). Lo riprendiamo.
            if (appsReclaim) scheduleReclaim() else if (!want) reset()
        }
    }

    /** true se c'è un mouse esterno da usare sulla TV. */
    val active: Boolean get() = enabled && hasMouse()

    /**
     * Lascia il focus alla TV per [ms] (es. per un "Indietro", che va al display con il focus),
     * poi lo riprende il telefono e il mouse torna catturato.
     */
    fun lendFocusToTv(ms: Long) {
        lendUntil = android.os.SystemClock.uptimeMillis() + ms
        scheduleReclaim()
    }

    private val reclaimRunnable = Runnable {
        val v = view ?: return@Runnable
        if (!enabled || !hasMouse() || v.hasWindowFocus()) return@Runnable
        if (DesktopSession.effectiveMode != CastMode.APPS) return@Runnable
        val now = android.os.SystemClock.uptimeMillis()
        if (now < lendUntil) return@Runnable scheduleReclaim()
        // Freno: se qualcosa si riprende il focus di continuo non facciamo a gara all'infinito.
        if (now - reclaimWindowStart > RECLAIM_WINDOW_MS) {
            reclaimWindowStart = now
            reclaimCount = 0
        }
        if (++reclaimCount > RECLAIM_MAX) return@Runnable reset()
        reclaimFocus?.invoke()
    }

    private fun scheduleReclaim() {
        handler.removeCallbacks(reclaimRunnable)
        val wait = (lendUntil - android.os.SystemClock.uptimeMillis()).coerceAtLeast(RECLAIM_DELAY_MS)
        handler.postDelayed(reclaimRunnable, wait)
    }

    /**
     * C'è un mouse esterno? Attenzione: mentre è catturato Android lo presenta come
     * "mouse relativo" (SOURCE_MOUSE_RELATIVE). Se contassimo solo SOURCE_MOUSE lo
     * rilasceremmo appena catturato, e poi lo ricattureremmo: un ciclo a 60 volte al secondo.
     */
    private fun hasMouse(): Boolean = InputDevice.getDeviceIds().any { id ->
        val d = InputDevice.getDevice(id) ?: return@any false
        !d.isVirtual && d.isExternal &&
            (d.supportsSource(InputDevice.SOURCE_MOUSE) || d.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE))
    }

    // Collegato/scollegato un dispositivo: rivalutiamo (con un attimo di calma, i cambi arrivano a raffica).
    private val deferredUpdate = Runnable { update() }

    private fun scheduleUpdate() {
        handler.removeCallbacks(deferredUpdate)
        handler.postDelayed(deferredUpdate, 300)
    }

    override fun onInputDeviceAdded(deviceId: Int) = scheduleUpdate()
    override fun onInputDeviceRemoved(deviceId: Int) = scheduleUpdate()

    // Ignorato: catturare/rilasciare il mouse stesso genera un "cambiato" per quel dispositivo.
    override fun onInputDeviceChanged(deviceId: Int) = Unit

    private fun reset() {
        if (dragging) cursor.endDrag()
        stopScroll()
        buttons = 0
        leftDown = false
        dragging = false
    }

    private fun handle(e: MotionEvent): Boolean {
        // Tasti: confrontiamo lo stato attuale con quello precedente (alcuni mouse mandano
        // BUTTON_PRESS/RELEASE, altri solo DOWN/UP con lo stato dei tasti).
        val now = e.buttonState
        val pressed = now and buttons.inv()
        val released = buttons and now.inv()
        buttons = now

        cursor.activeLock?.let { return locked(it, e, pressed, released) }

        if (pressed and MotionEvent.BUTTON_PRIMARY != 0) {
            leftDown = true
            dragging = false
            pressTravel = 0f
        }

        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> move(e)
            MotionEvent.ACTION_SCROLL -> {
                val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                // Ctrl + rotella: zoom (rotella in su = ingrandisce), come sul PC.
                val ctrl = (e.metaState and android.view.KeyEvent.META_CTRL_ON) != 0 || ZoomShortcuts.ctrlHeld
                val steps = if (v > 0f) 1 else if (v < 0f) -1 else 0
                if (!ZoomShortcuts.wheel(steps, ctrl)) wheel(v, e.getAxisValue(MotionEvent.AXIS_HSCROLL))
            }
        }

        if (released and MotionEvent.BUTTON_PRIMARY != 0 && leftDown) {
            leftDown = false
            if (dragging) cursor.endDrag() else cursor.click()
            dragging = false
        }
        if (released and MotionEvent.BUTTON_SECONDARY != 0) cursor.secondaryClick()
        if (released and MotionEvent.BUTTON_BACK != 0) DesktopSession.backFromPhone()
        return true
    }

    /**
     * Pagina col mouse bloccato (giochi): niente clic simulati né trascinamenti, i tasti vanno
     * alla pagina appena premuti e rilasciati (si tiene premuto per sparare, si mira col destro).
     */
    private fun locked(lock: PointerLockTarget, e: MotionEvent, pressed: Int, released: Int): Boolean {
        // Bloccato a metà di un clic o di uno scorrimento: chiudiamo quello che era in corso.
        if (leftDown || dragging || scrolling) {
            if (dragging) cursor.endDrag()
            stopScroll()
            leftDown = false
            dragging = false
        }
        for ((flag, js) in LOCK_BUTTONS) {
            if (pressed and flag != 0) lock.button(js, true)
            if (released and flag != 0) lock.button(js, false)
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> {
                var dx = e.x
                var dy = e.y
                for (i in 0 until e.historySize) {
                    dx += e.getHistoricalX(i)
                    dy += e.getHistoricalY(i)
                }
                if (dx != 0f || dy != 0f) cursor.moveBy(Offset(dx, dy) * MOUSE_FACTOR)
            }
            MotionEvent.ACTION_SCROLL -> {
                val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val h = e.getAxisValue(MotionEvent.AXIS_HSCROLL)
                if (v != 0f || h != 0f) lock.scroll(-h * WHEEL_STEP, v * WHEEL_STEP)
            }
        }
        if (released and MotionEvent.BUTTON_BACK != 0) DesktopSession.backFromPhone()
        return true
    }

    private fun move(e: MotionEvent) {
        // Mouse catturato: x/y sono gli spostamenti relativi (anche quelli "storici" del pacchetto).
        var dx = e.x
        var dy = e.y
        for (i in 0 until e.historySize) {
            dx += e.getHistoricalX(i)
            dy += e.getHistoricalY(i)
        }
        if (dx == 0f && dy == 0f) return
        val delta = Offset(dx, dy) * MOUSE_FACTOR
        if (leftDown) {
            if (!dragging) {
                pressTravel += abs(dx) + abs(dy)
                if (pressTravel < DRAG_SLOP) return
                stopScroll()
                dragging = true
                cursor.beginDrag()
            }
            cursor.dragBy(delta)
        } else {
            cursor.moveBy(delta)
        }
    }

    private fun wheel(v: Float, h: Float) {
        if (v == 0f && h == 0f) return
        if (dragging) return
        if (!scrolling) {
            scrolling = true
            scrollTravel = 0f
            cursor.beginScroll()
        }
        // Rotella giù = pagina giù = come trascinare il dito verso l'alto.
        val delta = Offset(-h * WHEEL_STEP, v * WHEEL_STEP)
        cursor.scrollBy(delta)
        scrollTravel += abs(delta.x) + abs(delta.y)
        // Gesto troppo lungo: lo chiudiamo e ne iniziamo un altro dal cursore (non arriva al bordo).
        if (scrollTravel > 400f) {
            cursor.endScroll()
            cursor.beginScroll()
            scrollTravel = 0f
        }
        handler.removeCallbacks(endScroll)
        handler.postDelayed(endScroll, SCROLL_IDLE_MS)
    }

    private fun stopScroll() {
        handler.removeCallbacks(endScroll)
        if (scrolling) {
            scrolling = false
            cursor.endScroll()
        }
    }
}
