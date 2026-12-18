package it.brm4t.desktopmode.desktop

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.ui.geometry.Offset

/**
 * Fallback senza accessibilità: inietta MotionEvent sintetici nella View del nostro desktop.
 * Non può toccare le finestre delle altre app.
 */
class ViewInputBackend(private val view: View) : InputBackend {

    private val handler = Handler(Looper.getMainLooper())
    private var hovering = false
    private var dragDownTime = 0L
    private var dragLast = Offset.Zero
    private var dragging = false

    override fun tap(p: Offset) {
        exitHover(p)
        val t = SystemClock.uptimeMillis()
        val l = local(p)
        send(MotionEvent.ACTION_DOWN, t, t, l)
        send(MotionEvent.ACTION_UP, t, t + 40, l)
    }

    override fun longPress(p: Offset) {
        exitHover(p)
        val t = SystemClock.uptimeMillis()
        val l = local(p)
        val hold = ViewConfiguration.getLongPressTimeout() + 150L
        send(MotionEvent.ACTION_DOWN, t, t, l)
        handler.postDelayed({ send(MotionEvent.ACTION_UP, t, t + hold, l) }, hold)
    }

    override fun beginDrag(p: Offset) {
        exitHover(p)
        dragging = true
        dragDownTime = SystemClock.uptimeMillis()
        dragLast = local(p)
        send(MotionEvent.ACTION_DOWN, dragDownTime, dragDownTime, dragLast)
    }

    override fun dragTo(p: Offset) {
        if (!dragging) return
        dragLast = local(p)
        send(MotionEvent.ACTION_MOVE, dragDownTime, SystemClock.uptimeMillis(), dragLast)
    }

    override fun endDrag() {
        if (!dragging) return
        dragging = false
        send(MotionEvent.ACTION_UP, dragDownTime, SystemClock.uptimeMillis(), dragLast)
    }

    override fun hover(p: Offset) {
        dispatchHover(if (hovering) MotionEvent.ACTION_HOVER_MOVE else MotionEvent.ACTION_HOVER_ENTER, local(p))
        hovering = true
        lastHover = p
    }

    private var lastHover = Offset.Zero

    /** Il cursore è passato all'altro schermo: niente più "hover" su questa plancia. */
    override fun hoverExit() = exitHover(lastHover)

    private fun exitHover(p: Offset) {
        if (hovering) {
            dispatchHover(MotionEvent.ACTION_HOVER_EXIT, local(p))
            hovering = false
        }
    }

    /** Coordinate display → coordinate della finestra. */
    private fun local(p: Offset): Offset {
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return Offset(p.x - loc[0], p.y - loc[1])
    }

    private fun send(action: Int, downTime: Long, eventTime: Long, p: Offset) {
        val e = obtain(action, downTime, eventTime, p, mouse = false)
        view.dispatchTouchEvent(e)
        e.recycle()
    }

    private fun dispatchHover(action: Int, p: Offset) {
        val t = SystemClock.uptimeMillis()
        val e = obtain(action, t, t, p, mouse = true)
        view.dispatchGenericMotionEvent(e)
        e.recycle()
    }

    private fun obtain(action: Int, downTime: Long, eventTime: Long, p: Offset, mouse: Boolean): MotionEvent {
        val props = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = if (mouse) MotionEvent.TOOL_TYPE_MOUSE else MotionEvent.TOOL_TYPE_FINGER
        }
        val coords = MotionEvent.PointerCoords().apply {
            x = p.x
            y = p.y
            pressure = 1f
            size = 1f
        }
        return MotionEvent.obtain(
            downTime, eventTime, action, 1, arrayOf(props), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0,
            if (mouse) InputDevice.SOURCE_MOUSE else InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
    }
}
