package it.brm4t.desktopmode.desktop

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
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
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign

/**
 * Joystick sul telefono quando si esce da DesktopMode (con lo schermo esterno collegato):
 * un pallino sopra le altre app. Trascinandolo il cursore sul monitor si muove (più lo si
 * sposta dal centro, più va veloce), toccandolo fa clic. Tenendolo premuto un attimo senza
 * muoverlo lo si sposta in un altro punto dello schermo.
 *
 * Lo disegna il servizio di accessibilità (finestra sopra tutte le app, senza permessi in più).
 */
object PhoneJoystick {
    private const val TAG = "PhoneJoystick"
    private val handler = Handler(Looper.getMainLooper())

    /** Servizio di accessibilità attivo (serve la sua finestra sopra le app). */
    private var service: Context? = null
    private var view: JoystickView? = null
    private var wm: WindowManager? = null
    private var params: WindowManager.LayoutParams? = null

    /** Attività di DesktopMode visibili: con 0 l'utente è uscito dall'app. */
    private var startedActivities = 0
    private var callbacksRegistered = false

    /** Posizione scelta dall'utente (resta finché l'app è in memoria). */
    private var savedX: Int? = null
    private var savedY: Int? = null

    /** Da chiamare all'avvio: segue quando si entra e si esce dall'app. */
    fun install(app: Application) {
        if (callbacksRegistered) return
        callbacksRegistered = true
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

    private val updateRunnable = Runnable { update() }

    /** Servizio di accessibilità collegato o scollegato. */
    fun attachService(context: Context?) {
        if (context == null) hide()
        service = context
        update()
    }

    /** Mostra o nasconde il joystick: solo fuori dall'app, con lo schermo esterno attivo. */
    fun update() {
        val wanted = startedActivities == 0 && service != null && DesktopSession.cursor.displayId != null
        if (wanted) show() else hide()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun show() {
        if (view != null) return
        val ctx = service ?: return
        try {
            val w = ctx.getSystemService(WindowManager::class.java)
            val density = ctx.resources.displayMetrics.density
            val size = (72 * density).toInt()
            val metrics = ctx.resources.displayMetrics
            val lp = WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = savedX ?: (metrics.widthPixels - size - (12 * density).toInt())
                y = savedY ?: (metrics.heightPixels * 0.6f).toInt()
            }
            val v = JoystickView(ctx, size)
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

    /** Sposta il pallino sullo schermo del telefono. */
    private fun moveWindow(dx: Int, dy: Int) {
        val lp = params ?: return
        val v = view ?: return
        lp.x += dx
        lp.y += dy
        savedX = lp.x
        savedY = lp.y
        runCatching { wm?.updateViewLayout(v, lp) }
    }

    private class JoystickView(context: Context, private val sizePx: Int) : View(context) {
        private val density = context.resources.displayMetrics.density
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private val longPress = ViewConfiguration.getLongPressTimeout().toLong()
        private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 20, 22, 28) }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2 * density
            color = Color.argb(200, 110, 168, 254)
        }
        private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(230, 61, 123, 224) }

        /** Spostamento della manopola dal centro (px). */
        private var kx = 0f
        private var ky = 0f
        private var downX = 0f
        private var downY = 0f
        private var downAt = 0L
        private var dragging = false
        private var relocating = false
        private var lastRawX = 0f
        private var lastRawY = 0f

        private val maxR get() = sizePx * 0.32f

        /** Mentre la manopola è spostata il cursore si muove a ogni fotogramma. */
        private val tick = object : Runnable {
            override fun run() {
                if (!dragging) return
                val r = maxR
                val nx = (kx / r).coerceIn(-1f, 1f)
                val ny = (ky / r).coerceIn(-1f, 1f)
                // Curva: piccoli spostamenti = precisione, in fondo = veloce.
                val step = 22f * density / 2.6f
                val dx = sign(nx) * abs(nx).pow(1.8f) * step
                val dy = sign(ny) * abs(ny).pow(1.8f) * step
                if (dx != 0f || dy != 0f) DesktopSession.cursor.moveBy(Offset(dx, dy))
                postDelayed(this, 16)
            }
        }

        private val startRelocate = Runnable {
            if (!dragging) {
                relocating = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                invalidate()
            }
        }

        fun stop() {
            dragging = false
            removeCallbacks(tick)
            removeCallbacks(startRelocate)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    lastRawX = e.rawX
                    lastRawY = e.rawY
                    downAt = SystemClock.uptimeMillis()
                    dragging = false
                    relocating = false
                    postDelayed(startRelocate, longPress)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (relocating) {
                        moveWindow((e.rawX - lastRawX).toInt(), (e.rawY - lastRawY).toInt())
                        lastRawX = e.rawX
                        lastRawY = e.rawY
                        return true
                    }
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (!dragging && hypot(dx, dy) > slop) {
                        dragging = true
                        removeCallbacks(startRelocate)
                        post(tick)
                    }
                    if (dragging) {
                        val d = hypot(dx, dy)
                        val k = if (d > maxR) maxR / d else 1f
                        kx = dx * k
                        ky = dy * k
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(startRelocate)
                    val wasTap = !dragging && !relocating && SystemClock.uptimeMillis() - downAt < longPress
                    stop()
                    relocating = false
                    kx = 0f
                    ky = 0f
                    invalidate()
                    if (wasTap) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        DesktopSession.cursor.click()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    stop()
                    relocating = false
                    kx = 0f
                    ky = 0f
                    invalidate()
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            val c = sizePx / 2f
            val r = min(width, height) / 2f - 2 * density
            canvas.drawCircle(c, c, r, base)
            ring.color = if (relocating) Color.argb(230, 255, 183, 77) else Color.argb(200, 110, 168, 254)
            canvas.drawCircle(c, c, r, ring)
            canvas.drawCircle(c + kx, c + ky, r * 0.42f, knob)
        }
    }
}
