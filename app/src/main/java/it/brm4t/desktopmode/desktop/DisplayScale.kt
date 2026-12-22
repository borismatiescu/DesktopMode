package it.brm4t.desktopmode.desktop

import android.content.Context
import android.content.res.Configuration
import android.view.Display
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Scala dell'interfaccia sullo schermo esterno in base alla RISOLUZIONE, non alla densità
 * dichiarata dallo schermo (es. HDMI/4K spesso dichiarano pochi dpi → tutto minuscolo).
 * Il lato corto vale sempre [TARGET_SHORT_SIDE_DP] dp: Full HD e 4K mostrano la stessa
 * interfaccia, il 4K solo più nitida.
 */
object DisplayScale {
    private const val TARGET_SHORT_SIDE_DP = 540f

    fun densityDpiFor(display: Display): Int {
        // Zona che arriva davvero allo schermo (col Cast di Google è più piccola del display).
        val size = CastViewport.visibleSize(display)
        val shortSide = min(size.width, size.height).coerceAtLeast(1)
        // Dimensione dell'interfaccia scelta per questo monitor nell'app Schermi (1 = normale).
        val userScale = DisplaySettings.uiScale(ScreenLayout.keyOf(display))
        return (shortSide * 160f / TARGET_SHORT_SIDE_DP * userScale).roundToInt().coerceAtLeast(120)
    }

    /** Configurazione con la densità calcolata (per applyOverrideConfiguration). */
    fun configurationFor(base: Configuration, display: Display): Configuration =
        Configuration(base).apply { densityDpi = densityDpiFor(display) }

    /** Contesto con la densità calcolata: le View (Compose, WebView, widget) create da qui si adeguano. */
    fun wrap(context: Context, display: Display): Context =
        context.createConfigurationContext(configurationFor(context.resources.configuration, display))
}
