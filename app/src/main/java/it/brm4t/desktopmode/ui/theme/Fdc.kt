package it.brm4t.desktopmode.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.DisplaySettings

/**
 * Gettoni comuni dell'aspetto (tavolozza, raggi, testi): prima ogni file aveva i suoi grigi, i suoi
 * blu e i suoi raggi, e le app sembravano fatte da persone diverse. Le cose nuove usano questi;
 * quelle vecchie ci passano un file alla volta.
 *
 * Tutto scuro e fisso: niente colori dinamici di Android (con il telefono in tema chiaro facevano
 * diventare chiara e viola la lista delle app, staccata da tutto il resto).
 */
object Fdc {
    // --- Superfici ---
    /** Fondo delle app interne. */
    val Bg = Color(0xFF15161B)
    /** Schede e riquadri dentro le app. */
    val Surface = Color(0xFF1D1F25)
    /** Barre (strumenti, schede) a tinta piena, quando il vetro è spento. */
    val Bar = Color(0xFF24262D)
    /** Rilievo: pulsanti, chip, campi (un velo bianco, sta bene su ogni fondo scuro e sul vetro). */
    val Raised = Color(0x0FFFFFFF)
    /** Al passaggio del mouse. */
    val Hover = Color(0x14FFFFFF)
    /** Premuto. */
    val Pressed = Color(0x1FFFFFFF)
    /** Linee e bordi sottili. */
    val Line = Color(0x14FFFFFF)

    // --- Testi ---
    val Text = Color(0xFFE8EAEE)
    val Text2 = Color(0xFFA3A8B3)
    val Text3 = Color(0xFF6F7480)

    // --- Stati ---
    val Danger = Color(0xFFFF6B6B)
    /** Fondo del pulsante chiudi al passaggio del mouse (il rosso di Windows). */
    val CloseHover = Color(0xFFC42B1C)
    val ClosePressed = Color(0xFFA52618)
    val Warning = Color(0xFFFFB74D)
    val Success = Color(0xFF4ADE80)

    // --- Accento (scelto nelle Impostazioni) ---
    /** Accento chiaro: indicatori, linee, testi evidenziati, cursore del testo. */
    val accent: Color get() = DisplaySettings.accentChoice.light
    /** Accento pieno: pulsanti e scelte attive con il testo bianco sopra. */
    val accentFill: Color get() = DisplaySettings.accentChoice.fill
    /** Fondo di una riga o scheda selezionata. */
    val accentSoft: Color get() = accent.copy(alpha = 0.20f)

    // --- Raggi ---
    val R6 = RoundedCornerShape(6.dp)
    val R10 = RoundedCornerShape(10.dp)
    val R14 = RoundedCornerShape(14.dp)
    val R20 = RoundedCornerShape(20.dp)

    // --- Testi: una scala sola ---
    val Title = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Text)
    val Heading = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Text)
    val Body = TextStyle(fontSize = 13.sp, color = Text)
    val Secondary = TextStyle(fontSize = 12.sp, color = Text2)
    val Caption = TextStyle(fontSize = 11.sp, color = Text3)
}

/** Colori d'accento proposti: [light] per indicatori e testi, [fill] per i fondi pieni col testo bianco. */
enum class Accent(val label: String, val light: Color, val fill: Color) {
    BLUE("Blu", Color(0xFF6EA8FE), Color(0xFF3D7BE0)),
    VIOLET("Viola", Color(0xFFA78BFA), Color(0xFF6A55C8)),
    TEAL("Verde acqua", Color(0xFF2DD4BF), Color(0xFF0F8F84)),
    GREEN("Verde", Color(0xFF4ADE80), Color(0xFF1F9D55)),
    ORANGE("Arancio", Color(0xFFFB923C), Color(0xFFD0651A)),
    PINK("Rosa", Color(0xFFF472B6), Color(0xFFC93C8A)),
}
