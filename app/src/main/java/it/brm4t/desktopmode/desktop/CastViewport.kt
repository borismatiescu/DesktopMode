package it.brm4t.desktopmode.desktop

import android.graphics.Point
import android.util.Log
import android.view.Display
import androidx.compose.ui.unit.IntSize
import it.brm4t.desktopmode.shizuku.ShizukuShell
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Zona del display che arriva davvero allo schermo.
 *
 * Il Cast di Google (Nest, Chromecast) crea un display virtuale "Cast Receiver" grande quanto il
 * telefono (es. 2670×1200), ma il video che manda è più piccolo (es. 1280×560) e Android ci
 * disegna dentro 1:1 senza scalare: al televisore arriva solo l'angolo in alto a sinistra
 * (verificato con dumpsys SurfaceFlinger, `framebufferSpace` 1280×560 con `content` 2670×1200).
 * È un difetto dei Play Services, che non possiamo correggere: disegniamo la plancia solo in
 * quell'angolo. Per tutti gli altri schermi la zona visibile è il display intero.
 */
object CastViewport {

    private const val TAG = "CastViewport"
    /** Lato lungo del video del Cast misurato sul Nest; usato quando non si può leggere (senza Shizuku). */
    private const val CAST_LONG_SIDE = 1280

    /** Dimensioni lette con Shizuku, per display (uniqueId + dimensione dichiarata). */
    private val measured = ConcurrentHashMap<String, IntSize>()

    /**
     * L'uniqueId passa da un'API nascosta che può essere bloccata: ripieghiamo sul nome che i
     * Play Services danno al display ("Cast Receiver", non tradotto).
     */
    fun isGoogleCast(display: Display): Boolean =
        ScreenLayout.uniqueId(display)?.startsWith("virtual:com.google.android.gms") == true ||
            display.name == "Cast Receiver"

    fun realSize(display: Display): IntSize {
        val p = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(p)
        return IntSize(p.x, p.y)
    }

    /** Dimensione utile per plancia, cursore e scala dell'interfaccia. */
    fun visibleSize(display: Display): IntSize {
        val real = realSize(display)
        if (!isGoogleCast(display)) return real
        return measured[cacheKey(display, real)] ?: estimate(real)
    }

    /**
     * Stima senza Shizuku: lato lungo a [CAST_LONG_SIDE], stesse proporzioni, arrotondato per
     * difetto a multipli di 16 (come fa il codificatore: 2670×1200 → 1280×560, quanto misurato).
     * Meglio qualche pixel in meno che una plancia tagliata.
     */
    private fun estimate(real: IntSize): IntSize {
        val long = maxOf(real.width, real.height)
        if (long <= CAST_LONG_SIDE) return real
        val k = CAST_LONG_SIDE / long.toFloat()
        fun fit(v: Int) = ((v * k).roundToInt() / 16 * 16).coerceIn(16, v)
        return IntSize(fit(real.width), fit(real.height))
    }

    /**
     * Con Shizuku legge la dimensione vera del video da SurfaceFlinger. Ritorna true se è
     * diversa da quella usata finora (la plancia va ricreata).
     */
    suspend fun measure(display: Display): Boolean {
        if (!isGoogleCast(display) || !ShizukuShell.ready) return false
        val real = realSize(display)
        val before = visibleSize(display)
        // Sezione "Display <id> (virtual, "Cast Receiver")" → framebufferSpace=ProjectionSpace{bounds=Rect(0, 0, W, H).
        // Filtrata già sul telefono: il dump intero può superare il limite di una chiamata binder.
        val header = "(virtual, \"${display.name.replace("'", "")}\")"
        val out = ShizukuShell.exec("dumpsys SurfaceFlinger | grep -F -A 12 '$header'")?.output ?: return false
        val m = Regex("""framebufferSpace=ProjectionSpace\{bounds=Rect\(0, 0, (\d+), (\d+)\)""")
            .find(out) ?: return false
        val w = m.groupValues[1].toInt().coerceIn(16, real.width)
        val h = m.groupValues[2].toInt().coerceIn(16, real.height)
        val size = IntSize(w, h)
        measured[cacheKey(display, real)] = size
        Log.i(TAG, "Cast ${real.width}x${real.height}: video ${w}x$h")
        return size != before
    }

    private fun cacheKey(display: Display, real: IntSize) =
        "${ScreenLayout.uniqueId(display)}:${real.width}x${real.height}"
}
