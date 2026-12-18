package it.brm4t.desktopmode.shizuku

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import it.brm4t.desktopmode.desktop.InputBackend

/** Preferenze delle funzioni avanzate (salvate con le altre impostazioni del desktop). */
object AdvancedPrefs {
    private var prefs: SharedPreferences? = null

    /** Punto 2: eventi mouse veri (Shizuku) invece dei tocchi simulati nella plancia. */
    var realInput by mutableStateOf(false)
        private set

    fun init(p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        realInput = p.getBoolean(KEY_REAL_INPUT, false)
    }



    fun updateRealInput(on: Boolean) {
        realInput = on
        prefs?.edit()?.putBoolean(KEY_REAL_INPUT, on)?.apply()
    }

    private const val KEY_REAL_INPUT = "adv_real_input"
}

/**
 * Input della plancia di un monitor (punto 2 del piano Shizuku).
 *
 * Con Shizuku (e l'opzione attiva) inietta eventi mouse veri nel display: passaggio del mouse,
 * clic e trascinamenti come un mouse USB, e soprattutto la rotella vera per scorrere
 * (pagine web e liste scorrono in modo nativo, senza "trascinare" il contenuto).
 * Senza Shizuku usa [fallback] (tocchi simulati nella View della plancia), come sempre.
 */
class ShizukuInputBackend(
    private val displayId: Int,
    private val fallback: InputBackend,
) : InputBackend {

    private val handler = Handler(Looper.getMainLooper())
    private var dragging = false
    private var lastDrag = Offset.Zero

    /** Valutato a ogni evento: se Shizuku cade si torna subito al fallback. */
    private val real: Boolean get() = AdvancedPrefs.realInput && ShizukuShell.ready

    override val supportsWheel: Boolean get() = real

    private fun mouse(action: Int, p: Offset, buttons: Int = 0, actionButton: Int = 0, v: Float = 0f, h: Float = 0f) =
        ShizukuShell.injectMouse(displayId, action, p.x, p.y, buttons, actionButton, v, h)

    private fun press(p: Offset): Boolean {
        if (!mouse(MotionEvent.ACTION_DOWN, p, PRIMARY)) return false
        mouse(MotionEvent.ACTION_BUTTON_PRESS, p, PRIMARY, PRIMARY)
        return true
    }

    private fun release(p: Offset) {
        mouse(MotionEvent.ACTION_BUTTON_RELEASE, p, 0, PRIMARY)
        mouse(MotionEvent.ACTION_UP, p)
    }

    override fun tap(p: Offset) {
        if (real && press(p)) release(p) else fallback.tap(p)
    }

    /** "Tasto destro" della plancia = pressione lunga (i menu contestuali delle app interne la usano). */
    override fun longPress(p: Offset) {
        if (real && press(p)) {
            handler.postDelayed({ release(p) }, ViewConfiguration.getLongPressTimeout() + 150L)
        } else {
            fallback.longPress(p)
        }
    }

    override fun beginDrag(p: Offset) {
        dragging = real && press(p)
        lastDrag = p
        if (!dragging) fallback.beginDrag(p)
    }

    override fun dragTo(p: Offset) {
        lastDrag = p
        if (dragging) mouse(MotionEvent.ACTION_MOVE, p, PRIMARY) else fallback.dragTo(p)
    }

    override fun endDrag() {
        if (dragging) {
            dragging = false
            release(lastDrag)
        } else {
            fallback.endDrag()
        }
    }

    override fun hover(p: Offset) {
        if (!(real && mouse(MotionEvent.ACTION_HOVER_MOVE, p))) fallback.hover(p)
    }

    override fun hoverExit() {
        fallback.hoverExit()
    }

    // Pinch: sempre con i tocchi simulati nella plancia (il mouse vero ha un solo puntatore).
    override fun beginPinch(center: Offset, span: Float): Boolean = fallback.beginPinch(center, span)
    override fun pinchTo(span: Float) = fallback.pinchTo(span)
    override fun endPinch() = fallback.endPinch()

    /** Rotella vera: [delta] come un trascinamento del contenuto (stesso verso del trackpad). */
    override fun wheel(p: Offset, delta: Offset): Boolean {
        if (!real) return false
        val v = delta.y / WHEEL_PX
        val h = -delta.x / WHEEL_PX
        if (v == 0f && h == 0f) return true
        return mouse(MotionEvent.ACTION_SCROLL, p, v = v, h = h)
    }

    private companion object {
        const val PRIMARY = MotionEvent.BUTTON_PRIMARY
        /** Pixel di trascinamento per uno "scatto" di rotella. */
        const val WHEEL_PX = 60f
    }
}
