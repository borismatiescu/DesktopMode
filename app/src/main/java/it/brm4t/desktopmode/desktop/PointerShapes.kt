package it.brm4t.desktopmode.desktop

import android.graphics.Path
import android.graphics.PointF

/**
 * Forme del puntatore, in "unità" (la freccia classica è alta circa 20 unità).
 * Il punto (0, 0) è la punta che clicca: per il pallino è il centro.
 */
object PointerShapes {

    /** Ingombro massimo di una forma (unità), per dimensionare la finestra del cursore. */
    const val BOX_UNITS = 22f

    fun path(style: DisplaySettings.PointerStyle): Path = when (style) {
        // Freccia con la "coda", come su Windows.
        DisplaySettings.PointerStyle.CLASSIC -> Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, 17f)
            lineTo(4.5f, 13f)
            lineTo(7.5f, 19.5f)
            lineTo(10f, 18.5f)
            lineTo(7f, 12f)
            lineTo(12.5f, 12f)
            close()
        }
        // Freccia senza coda, più affusolata (stile tablet/macOS).
        DisplaySettings.PointerStyle.MODERN -> Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, 16.5f)
            lineTo(4.6f, 12.4f)
            lineTo(11.8f, 12.2f)
            close()
        }
        // Pallino: si clicca col centro.
        DisplaySettings.PointerStyle.DOT -> Path().apply {
            addCircle(0f, 0f, 5.5f, Path.Direction.CW)
        }
    }

    /**
     * Spostamento (unità) dell'angolo in alto a sinistra della forma rispetto alla punta:
     * serve a chi disegna in una finestra che parte dalla punta (servizio di accessibilità).
     */
    fun origin(style: DisplaySettings.PointerStyle): PointF = when (style) {
        DisplaySettings.PointerStyle.DOT -> PointF(-6.5f, -6.5f)
        else -> PointF(-1f, -1f)
    }

    /** Il pallino è un po' trasparente: non copre quello che c'è sotto. */
    fun fillAlpha(style: DisplaySettings.PointerStyle): Float =
        if (style == DisplaySettings.PointerStyle.DOT) 0.8f else 1f
}
