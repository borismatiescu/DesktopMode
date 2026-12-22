package it.brm4t.desktopmode.desktop

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import it.brm4t.desktopmode.kde.KdeConnect
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Piccolo touchpad sul telefono quando si esce da DesktopMode (con lo schermo esterno collegato),
 * sopra le altre app.
 *
 * - Il cursore segue il dito (con accelerazione); tenere premuto senza muovere non fa nulla.
 * - Tocco = clic, due tocchi = doppio clic, tocco con due dita = tasto destro.
 * - Tre tocchi = modalità spostamento (bordo arancione): trascinandolo lo si sposta, poi torna normale.
 * - Cinque tocchi = si spegne (si riaccende dalle impostazioni ⚙).
 *
 * Si attiva, si ridimensiona e se ne sceglie sensibilità e trasparenza nelle impostazioni (⚙).
 * Lo disegna il servizio di accessibilità (finestra sopra tutte le app, senza permessi in più).
 */
object PhoneTouchpad {
    private const val TAG = "PhoneTouchpad"
    private const val PREFS = "phone_joystick"
    private val handler = Handler(Looper.getMainLooper())

    const val MIN_SIZE_DP = 48
    const val MAX_SIZE_DP = 160
    const val MIN_SENSITIVITY = 0.3f
    const val MAX_SENSITIVITY = 3f
    const val MIN_OPACITY = 0.15f

    /** Mostrarlo quando si esce dall'app. */
    var enabled by mutableStateOf(true)
        private set

    /** Altezza del touchpad (la larghezza è 1,4 volte), in dp. */
    var sizeDp by mutableIntStateOf(80)
        private set

    /** Moltiplicatore della velocità del cursore. */
    var sensitivity by mutableFloatStateOf(1f)
        private set

    /** Opacità (1 = pieno, verso 0 = quasi trasparente). */
    var opacity by mutableFloatStateOf(1f)
        private set

    private var appContext: Context? = null

    /** Servizio di accessibilità attivo (serve la sua finestra sopra le app). */
    private var service: Context? = null
    private var view: PadView? = null
    private var wm: WindowManager? = null
    private var params: WindowManager.LayoutParams? = null

    /** Attività di DesktopMode visibili: con 0 l'utente è uscito dall'app. */
    private var startedActivities = 0
    private var callbacksRegistered = false

    /** Da chiamare all'avvio: segue quando si entra e si esce dall'app. */
    fun install(app: Application) {
        if (callbacksRegistered) return
        callbacksRegistered = true
        appContext = app
        prefs()?.let { p ->
            enabled = p.getBoolean("enabled", true)
            sizeDp = p.getInt("pad_size", 80).coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)
            sensitivity = p.getFloat("sensitivity", 1f).coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
            opacity = p.getFloat("opacity", 1f).coerceIn(MIN_OPACITY, 1f)
        }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                update()
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                // Un attimo di attesa: passando da una schermata dell'app all'altra non deve lampeggiare.
                handler.removeCallbacks(updateRunnable)
                handler.postDelayed(updateRunnable, 400)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun chooseEnabled(value: Boolean) {
        enabled = value
        prefs()?.edit()?.putBoolean("enabled", value)?.apply()
        rebuild()
    }

    fun chooseSize(dp: Int) {
        sizeDp = dp.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)
        prefs()?.edit()?.putInt("pad_size", sizeDp)?.apply()
        rebuild()
    }

    fun chooseSensitivity(value: Float) {
        sensitivity = value.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        prefs()?.edit()?.putFloat("sensitivity", sensitivity)?.apply()
    }

    fun chooseOpacity(value: Float) {
        opacity = value.coerceIn(MIN_OPACITY, 1f)
        prefs()?.edit()?.putFloat("opacity", opacity)?.apply()
        view?.alpha = opacity
    }

    private val updateRunnable = Runnable { update() }

    /** Servizio di accessibilità collegato o scollegato. */
    fun attachService(context: Context?) {
        if (context == null) hide()
        service = context
        update()
    }

    /** Cinque tocchi: il touchpad si spegne (come "No" nelle impostazioni ⚙) finché non lo si riaccende. */
    private fun hideByTaps() {
        handler.post {
            chooseEnabled(false)
            service?.let {
                android.widget.Toast.makeText(
                    it,
                    "Touchpad spento (riaccendilo da ⚙)",
                    android.widget.Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    /** Mostra o nasconde il touchpad: solo fuori dall'app, con lo schermo esterno attivo o un PC collegato (KDE Connect). */
    fun update() {
        val target = DesktopSession.cursor.displayId != null || KdeConnect.inputActive
        val wanted = enabled && startedActivities == 0 && service != null && target
        if (wanted) show() else hide()
    }

    /** Dimensione cambiata o spento: lo ridisegniamo (se è sullo schermo). */
    private fun rebuild() {
        hide()
        update()
    }

    private fun savedPos(): Pair<Int, Int>? {
        val p = prefs() ?: return null
        if (!p.contains("x")) return null
        return p.getInt("x", 0) to p.getInt("y", 0)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun show() {
        if (view != null) return
        val ctx = service ?: return
        try {
            val w = ctx.getSystemService(WindowManager::class.java)
            val metrics = ctx.resources.displayMetrics
            val density = metrics.density
            val height = (sizeDp * density).toInt()
            val width = (height * 1.4f).toInt()
            val saved = savedPos()
            val lp = WindowManager.LayoutParams(
                width, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (saved?.first ?: (metrics.widthPixels - width - (12 * density).toInt()))
                    .coerceIn(0, (metrics.widthPixels - width).coerceAtLeast(0))
                y = (saved?.second ?: (metrics.heightPixels * 0.6f).toInt())
                    .coerceIn(0, (metrics.heightPixels - height).coerceAtLeast(0))
            }
            val v = PadView(ctx).apply { alpha = opacity }
            w.addView(v, lp)
            view = v
            wm = w
            params = lp
        } catch (e: Exception) {
            Log.w(TAG, "Impossibile mostrare il touchpad", e)
        }
    }

    private fun hide() {
        view?.let { v ->
            v.stop()
            runCatching { wm?.removeView(v) }
        }
        view = null
        wm = null
        params = null
    }

    /** Sposta il touchpad sullo schermo del telefono. */
    private fun moveWindow(dx: Int, dy: Int) {
        val lp = params ?: return
        val v = view ?: return
        lp.x += dx
        lp.y += dy
        runCatching { wm?.updateViewLayout(v, lp) }
    }

    /** La posizione scelta resta anche riavviando l'app. */
    private fun savePosition() {
        val lp = params ?: return
        prefs()?.edit()?.putInt("x", lp.x)?.putInt("y", lp.y)?.apply()
    }

    private class PadView(context: Context) : View(context) {
        private val density = context.resources.displayMetrics.density
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        /** Attesa dopo un tocco per sapere se ne arriva un altro (doppio/triplo tocco). */
        private val multiTap = 280L
        private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 20, 22, 28) }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2 * density
        }
        private val rect = RectF()

        private var downX = 0f
        private var downY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var lastMoveAt = 0L
        private var lastRawX = 0f
        private var lastRawY = 0f
        private var dragging = false
        /** Dita giù durante il tocco (due dita = tasto destro). */
        private var maxPointers = 1

        // Scorrimento dal bordo (stessa fascia dei touchpad nell'app, DisplaySettings.edgeScroll):
        // conta solo dove il dito si appoggia.
        private var edgeRight = false
        private var edgeBottom = false
        /** Scorrimento dal bordo in corso: true = su e giù, false = destra e sinistra. */
        private var edgeVertical: Boolean? = null

        private fun endEdgeScroll() {
            if (edgeVertical != null) DesktopSession.cursor.endScroll()
            edgeVertical = null
        }

        /** Dopo tre tocchi il prossimo trascinamento sposta il touchpad. */
        private var moveMode = false
        private var relocated = false

        private var taps = 0
        private var lastTapAt = 0L

        /** Tocchi finiti: 1 = clic, 2 = doppio clic, 3–4 = modalità spostamento (5 lo nasconde subito). */
        private val flushTaps = Runnable {
            val n = taps
            taps = 0
            when {
                n >= 3 -> {
                    moveMode = true
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    invalidate()
                }
                n >= 1 -> {
                    DesktopSession.cursor.click()
                    if (n == 2) postDelayed({ DesktopSession.cursor.click() }, 90)
                }
            }
        }

        fun stop() {
            endEdgeScroll()
            dragging = false
            removeCallbacks(flushTaps)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    lastX = e.x
                    lastY = e.y
                    lastMoveAt = e.eventTime
                    lastRawX = e.rawX
                    lastRawY = e.rawY
                    dragging = false
                    relocated = false
                    maxPointers = 1
                    endEdgeScroll()
                    val edge = DisplaySettings.edgeScroll
                    edgeRight = edge > 0f && e.x >= width * (1f - edge)
                    edgeBottom = edge > 0f && e.y >= height * (1f - edge)
                    // Nuovo tocco: aspettiamo di sapere se sono due o tre.
                    removeCallbacks(flushTaps)
                }
                MotionEvent.ACTION_POINTER_DOWN -> maxPointers = maxOf(maxPointers, e.pointerCount)
                MotionEvent.ACTION_MOVE -> {
                    if (moveMode) {
                        if (relocated || hypot(e.x - downX, e.y - downY) > slop) {
                            relocated = true
                            val dx = (e.rawX - lastRawX).toInt()
                            val dy = (e.rawY - lastRawY).toInt()
                            moveWindow(dx, dy)
                            lastRawX += dx
                            lastRawY += dy
                        }
                        return true
                    }
                    // Finché il dito non si muove non succede nulla (nemmeno tenendo premuto).
                    if (!dragging && hypot(e.x - downX, e.y - downY) > slop) {
                        dragging = true
                        taps = 0
                        lastX = e.x
                        lastY = e.y
                        lastMoveAt = e.eventTime
                        // Partito da un bordo con un dito: direzione prevalente dall'appoggio.
                        val vertical = abs(e.y - downY) >= abs(e.x - downX)
                        if (maxPointers == 1 && (vertical && edgeRight || !vertical && edgeBottom)) {
                            edgeVertical = vertical
                            DesktopSession.cursor.beginScroll()
                        }
                    }
                    if (!dragging) return true
                    edgeVertical?.let { vertical ->
                        val d = if (vertical) Offset(0f, e.y - lastY) else Offset(e.x - lastX, 0f)
                        DesktopSession.cursor.scrollBy(d * DisplaySettings.edgeScrollSpeed)
                        lastX = e.x
                        lastY = e.y
                        return true
                    }
                    val mx = e.x - lastX
                    val my = e.y - lastY
                    val dt = (e.eventTime - lastMoveAt).coerceAtLeast(1L)
                    // Accelerazione: movimenti veloci portano il cursore più lontano.
                    val v = hypot(mx, my) / dt / density
                    val gain = sensitivity * (1f + min(v, 3f) * 0.6f) * 1.4f
                    // Solo la sensibilità di questo touchpad (non moltiplicata per quella del trackpad).
                    DesktopSession.cursor.moveBy(Offset(mx * gain, my * gain), userSpeed = 1f)
                    lastX = e.x
                    lastY = e.y
                    lastMoveAt = e.eventTime
                }
                MotionEvent.ACTION_UP -> {
                    val wasDrag = dragging
                    dragging = false
                    endEdgeScroll()
                    if (moveMode) {
                        // Spostato: torna normale. Anche un tocco senza spostarlo esce dalla modalità.
                        moveMode = false
                        if (relocated) savePosition()
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        invalidate()
                        return true
                    }
                    if (wasDrag) return true
                    if (maxPointers >= 2) {
                        taps = 0
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        DesktopSession.cursor.secondaryClick()
                        return true
                    }
                    val now = SystemClock.uptimeMillis()
                    taps = if (now - lastTapAt <= multiTap + 120) taps + 1 else 1
                    lastTapAt = now
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (taps >= 5) {
                        // Cinque tocchi: il touchpad si spegne, anche nelle impostazioni.
                        taps = 0
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        hideByTaps()
                    } else {
                        postDelayed(flushTaps, multiTap)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    endEdgeScroll()
                    if (relocated) savePosition()
                    moveMode = false
                    invalidate()
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            ring.color = if (moveMode) Color.argb(240, 255, 183, 77) else Color.argb(200, 110, 168, 254)
            val inset = 2 * density
            rect.set(inset, inset, width - inset, height - inset)
            val corner = 14 * density
            canvas.drawRoundRect(rect, corner, corner, base)
            canvas.drawRoundRect(rect, corner, corner, ring)
        }
    }
}
