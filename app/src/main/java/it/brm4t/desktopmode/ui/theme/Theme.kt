package it.brm4t.desktopmode.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Tema dell'app: sempre scuro e con i colori di [Fdc], su telefono e monitor. Prima seguiva i
 * colori dinamici di Android: con il telefono in tema chiaro la lista delle app e i pochi
 * componenti Material (pulsanti di testo, menu a tendina, interruttori, slider) uscivano chiari e
 * viola, staccati da tutto il resto, che è scritto a mano scuro. L'accento segue la scelta nelle
 * Impostazioni.
 */
@Composable
fun DesktopModeTheme(content: @Composable () -> Unit) {
    val accent = Fdc.accent
    val fill = Fdc.accentFill
    val colorScheme = darkColorScheme(
        primary = accent,
        onPrimary = Color(0xFF0B0D12),
        primaryContainer = fill,
        onPrimaryContainer = Color.White,
        secondary = accent,
        onSecondary = Color(0xFF0B0D12),
        secondaryContainer = Color(0xFF2A2D35),
        onSecondaryContainer = Fdc.Text,
        tertiary = accent,
        background = Color.Black,
        onBackground = Fdc.Text,
        surface = Color(0xFF1B1D22),
        onSurface = Fdc.Text,
        surfaceVariant = Color(0xFF24262D),
        onSurfaceVariant = Fdc.Text2,
        surfaceContainer = Color(0xFF24262D),
        surfaceContainerHigh = Color(0xFF2A2D35),
        surfaceContainerHighest = Color(0xFF30333B),
        outline = Color(0xFF4A4E58),
        outlineVariant = Color(0xFF33363E),
        error = Fdc.Danger,
        onError = Color.White,
    )
    MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
