package it.brm4t.desktopmode.desktop

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.os.Build
import android.view.ViewConfiguration
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset

/**
 * Esegue click e trascinamenti su QUALSIASI finestra del display esterno,
 * tramite gesti del servizio di accessibilità.
 * I trascinamenti sono "in streaming": ogni segmento continua il precedente (continueStroke).
 */
@RequiresApi(Build.VERSION_CODES.R)
class GestureInputBackend(
    private val service: AccessibilityService,
    private val displayId: Int,
) : InputBackend {

    private var stroke: StrokeDescription? = null
    private var last = Offset.Zero
    private var target = Offset.Zero
    private var active = false
    private var inFlight = false
    private var ending = false

    private val callback = object : AccessibilityService.GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            inFlight = false
            if (stroke?.willContinue() == false) resetDrag() else pump()
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            resetDrag()
        }
    }

    override fun tap(p: Offset) {
        dispatchSingle(StrokeDescription(pointPath(p), 0, 40))
    }

    override fun longPress(p: Offset) {
        dispatchSingle(StrokeDescription(pointPath(p), 0, ViewConfiguration.getLongPressTimeout() + 200L))
    }

    override fun beginDrag(p: Offset) {
        resetDrag()
        active = true
        last = p
        target = p
        pump()
    }

    override fun dragTo(p: Offset) {
        if (!active) return
        target = p
        pump()
    }

    override fun endDrag() {
        if (!active) return
        ending = true
        pump()
    }

    private fun pump() {
        if (!active || inFlight) return
        val prev = stroke
        if (prev != null && target == last && !ending) return

        val path = Path().apply {
            moveTo(last.x, last.y)
            lineTo(target.x, target.y)
        }
        val willContinue = !ending
        val next = prev?.continueStroke(path, 0, SEGMENT_MS, willContinue)
            ?: StrokeDescription(path, 0, SEGMENT_MS, willContinue)
        last = target
        stroke = next
        inFlight = true
        val ok = service.dispatchGesture(build(next), callback, null)
        if (!ok) resetDrag()
    }

    private fun resetDrag() {
        stroke = null
        active = false
        inFlight = false
        ending = false
    }

    private fun dispatchSingle(s: StrokeDescription) {
        resetDrag()
        service.dispatchGesture(build(s), null, null)
    }

    private fun build(s: StrokeDescription) =
        GestureDescription.Builder().addStroke(s).setDisplayId(displayId).build()

    private fun pointPath(p: Offset) = Path().apply {
        moveTo(p.x, p.y)
        lineTo(p.x, p.y)
    }

    private companion object {
        const val SEGMENT_MS = 16L
    }
}
