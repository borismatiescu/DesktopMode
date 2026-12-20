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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign

/**
 * Comando sul telefono quando si esce da DesktopMode (con lo schermo esterno collegato):
 * un joystick o un piccolo touchpad sopra le altre app.
 *
 * - Joystick: trascinando la manopola il cursore si muove (più è lontana dal centro, più va veloce).
 * - Touchpad: il cursore segue il dito, come sul touchpad della schermata principale.
 * - Tocco = clic, due tocchi = doppio clic (touchpad: tocco con due dita = tasto destro).
 * - Tre tocchi = modalità spostamento (bordo arancione): trascinandolo lo si sposta, poi torna normale.
 * - Tenere premuto senza muovere il dito non fa nulla.
 *
 * Dimensione, sensibilità e tipo si scelgono nelle impostazioni (⚙). Lo disegna il servizio
 * di accessibilità (finestra sopra tutte le app, senza permessi in più).
 */
object PhoneJoystick {
    private const val TAG = "PhoneJoystick"
    private const val PREFS = "phone_joystick"
    private val handler = Handler(Looper.getMainLooper())

    const val MIN_SIZE_DP = 48
    const val MAX_SIZE_DP = 160
    const val MIN_SENSITIVITY = 0.3f
    const val MAX_SENSITIVITY = 3f

    /** Mostrarlo quando si esce dall'app. */
    var enabled by mutableStateOf(true)
        private set

    /** true = touchpad, false = joystick. */
    var touchpad by mutableStateOf(false)
        private set

    /** Lato del joystick (il touchpad è un po' più largo), in dp. */
    var sizeDp by mutableIntStateOf(72)
        private set

    /** Moltiplicatore della velocità del cursore. */
    var sensitivity by mutableFloatStateOf(1f)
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
            touchpad = p.getBoolean("touchpad", false)
            sizeDp = p.getInt("size", 72).coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)
            sensitivity = p.getFloat("sensitivity", 1f).coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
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

    fun chooseTouchpad(value: Boolean) {
        touchpad = value
        prefs()?.edit()?.putBoolean("touchpad", value)?.apply()
        rebuild()
    }

    fun chooseSize(dp: Int) {
        sizeDp = dp.coerceIn(MIN_SIZE_DP, MAX_SIZE_DP)
        prefs()?.edit()?.putInt("size", sizeDp)?.apply()
        rebuild()
    }

    fun chooseSensitivity(value: Float) {
        sensitivity = value.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        prefs()?.edit()?.putFloat("sensitivity", sensitivity)?.apply()
    }

    private val updateRunnable = Runnable { update() }

    /** Servizio di accessibilità collegato o scollegato. */
    fun attachService(context: Context?) {
        if (context == null) hide()
        service = context
        update()
    }

    /** Mostra o nasconde il comando: solo fuori dall'app, con lo schermo esterno attivo. */
    fun update() {
        val wanted = enabled && startedActivities == 0 && service != null && DesktopSession.cursor.displayId != null
        if (wanted) show() else hide()
    }

    /** Tipo o dimensione cambiati: lo ridisegniamo (se è sullo schermo). */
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
            val side = (sizeDp * density).toInt()
            val width = if (touchpad) (side * 1.6f).toInt() else side
            val height = if (touchpad) (side * 1.15f).toInt() else side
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
            val v = PadView(ctx, touchpad)
            w.addView(v, lp)
            view = v
            wm = w
            params = lp
        } catch (e: Exception) {
            Log.w(TAG, "Impossibile mostrare il joystick", e)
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

    /** Sposta il comando sullo schermo del telefono. */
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

    private class PadView(context: Context, private val isTouchpad: Boolean) : View(context) {
        private val density = context.resources.displayMetrics.density
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        /** Attesa dopo un tocco per sapere se ne arriva un altro (doppio/triplo tocco). */
        private val multiTap = 280L
        private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 20, 22, 28) }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2 * density
        }
        private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 61, 123, 224) }
        private val rect = RectF()

        /** Spostamento della manopola dal centro (px). */
        private var kx = 0f
        private var ky = 0f
        private var downX = 0f
        private var downY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var lastMoveAt = 0L
        private var lastRawX = 0f
        private var lastRawY = 0f
        private var dragging = false
        /** Dita giù durante il tocco (touchpad: due dita = tasto destro). */
        private var maxPointers = 1

        /** Dopo tre tocchi il prossimo trascinamento sposta il comando. */
        private var moveMode = false
        private var relocated = false

        private var taps = 0
        private var lastTapAt = 0L

        private val maxR get() = min(width, height) * 0.32f

        /** Joystick: mentre la manopola è spostata il cursore si muove a ogni fotogramma. */
        private val tick = object : Runnable {
            override fun run() {
                if (!dragging) return
                val r = maxR
                val nx = (kx / r).coerceIn(-1f, 1f)
                val ny = (ky / r).coerceIn(-1f, 1f)
                // Curva: piccoli spostamenti = precisione, in fondo = veloce.
                val step = 22f * density / 2.6f * sensitivity
                val dx = sign(nx) * abs(nx).pow(1.8f) * step
                val dy = sign(ny) * abs(ny).pow(1.8f) * step
                if (dx != 0f || dy != 0f) DesktopSession.cursor.moveBy(Offset(dx, dy))
                postDelayed(this, 16)
            }
        }

        /** Nessun terzo tocco: clic o doppio clic. */
        private val flushTaps = Runnable {
            val n = taps
            taps = 0
            if (n >= 1) DesktopSession.cursor.click()
            if (n == 2) postDelayed({ DesktopSession.cursor.click() }, 90)
        }

        fun stop() {
            dragging = false
            removeCallbacks(tick)
            removeCallbacks(flushTaps)
        }

        private fun reset() {
            dragging = false
            removeCallbacks(tick)
            kx = 0f
            ky = 0f
            invalidate()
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
                    val dx = e.x - downX
                    val dy = e.y - downY
                    // Finché il dito non si muove non succede nulla (nemmeno tenendo premuto).
                    if (!dragging && hypot(dx, dy) > slop) {
                        dragging = true
                        taps = 0
                        if (!isTouchpad) post(tick)
                        lastX = e.x
                        lastY = e.y
                        lastMoveAt = e.eventTime
                    }
                    if (!dragging) return true
                    if (isTouchpad) {
                        val mx = e.x - lastX
                        val my = e.y - lastY
                        val dt = (e.eventTime - lastMoveAt).coerceAtLeast(1L)
                        // Accelerazione: movimenti veloci portano il cursore più lontano.
                        val v = hypot(mx, my) / dt / density
                        val gain = sensitivity * (1f + min(v, 3f) * 0.6f) * 1.4f
                        DesktopSession.cursor.moveBy(Offset(mx * gain, my * gain))
                        lastX = e.x
                        lastY = e.y
                        lastMoveAt = e.eventTime
                    } else {
                        val d = hypot(dx, dy)
                        val k = if (d > maxR) maxR / d else 1f
                        kx = dx * k
                        ky = dy * k
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val wasDrag = dragging
                    reset()
                    if (moveMode) {
                        // Spostato: torna normale. Anche un tocco senza spostarlo esce dalla modalità.
                        moveMode = false
                        if (relocated) savePosition()
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        invalidate()
                        return true
                    }
                    if (wasDrag) return true
                    if (isTouchpad && maxPointers >= 2) {
                        taps = 0
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        DesktopSession.cursor.secondaryClick()
                        return true
                    }
                    val now = SystemClock.uptimeMillis()
                    taps = if (now - lastTapAt <= multiTap + 120) taps + 1 else 1
                    lastTapAt = now
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (taps >= 3) {
                        taps = 0
                        moveMode = true
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        invalidate()
                    } else {
                        postDelayed(flushTaps, multiTap)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    reset()
                    if (relocated) savePosition()
                    moveMode = false
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            ring.color = if (moveMode) Color.argb(240, 255, 183, 77) else Color.argb(200, 110, 168, 254)
            val inset = 2 * density
            if (isTouchpad) {
                rect.set(inset, inset, width - inset, height - inset)
                val corner = 14 * density
                canvas.drawRoundRect(rect, corner, corner, base)
                canvas.drawRoundRect(rect, corner, corner, ring)
                return
            }
            val cx = width / 2f
            val cy = height / 2f
            val r = min(width, height) / 2f - inset
            canvas.drawCircle(cx, cy, r, base)
            canvas.drawCircle(cx, cy, r, ring)
            canvas.drawCircle(cx + kx, cy + ky, r * 0.42f, knob)
        }
    }
}
