package it.brm4t.desktopmode.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * Effetto vetro (frosted glass) della plancia.
 *
 * La plancia marca come "sorgente" (hazeSource) quello che sta sotto: sfondo, icone, widget e
 * finestre. Taskbar e pannelli sopra ne disegnano una copia sfocata (Haze, RenderEffect su
 * Android 12+) con un velo scuro sopra. Sotto Android 12 Haze non sfoca: disegna solo il velo,
 * quasi opaco come prima.
 *
 * [LocalGlass] null = vetro spento (scelta nelle ⚙, o External Apps): tutto si disegna come prima,
 * a tinta piena, e nessuna sorgente registra niente (costo zero).
 */
val LocalGlass = staticCompositionLocalOf<HazeState?> { null }

/** Colore dietro la copia sfocata: dove la sorgente è trasparente si vede questo, non un buco. */
private val GlassBase = Color(0xFF06070B)

/** Bordo chiaro sottile del vetro. */
internal val GlassEdge = Color(0x1FFFFFFF)

/**
 * Vetro della taskbar: velo scuro al 55% sopra la sfocatura. Senza sfocatura (Android < 12)
 * il velo resta quello di prima, quasi opaco, così il testo si legge sempre.
 * Lo stile si crea una volta sola: Haze confronta gli stili per identità.
 */
internal val BarGlass: HazeBlurStyle = HazeBlurStyle {
    blurRadius(24.dp)
    // Un filo di grana: è quella che fa sembrare "smerigliato" il vetro invece che appannato.
    noiseFactor(0.06f)
    backgroundColor(GlassBase)
    colorEffects(listOf(HazeColorEffect.tint(Color(0x8C0E0F14))))
    fallbackColorEffect(HazeColorEffect.tint(Color(0xE6101116)))
}

/**
 * Sfondo di vetro: con [LocalGlass] acceso la sfocatura di ciò che sta sotto, altrimenti
 * la tinta piena di prima ([fallback]). Il ritaglio (angoli arrotondati) va messo prima.
 */
@Composable
fun Modifier.glassBackground(fallback: Color, style: HazeBlurStyle): Modifier {
    val state = LocalGlass.current ?: return background(fallback)
    return hazeBlur(HazeInput.Sources(state), style)
}

/**
 * Taskbar di vetro: sfocatura, riga chiara sul bordo alto e un'ombra morbida che sale sopra la
 * barra (le ombre di Android cadono verso il basso, qui serve verso l'alto).
 */
@Composable
fun Modifier.glassBar(fallback: Color): Modifier {
    if (LocalGlass.current == null) return background(fallback)
    return drawWithContent {
        val shadow = 18.dp.toPx()
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, Color(0x59000000)), startY = -shadow, endY = 0f),
            topLeft = Offset(0f, -shadow),
            size = Size(size.width, shadow),
        )
        drawContent()
        drawRect(GlassEdge, size = Size(size.width, 1.dp.toPx()))
    }.glassBackground(fallback, BarGlass)
}

/**
 * Sfondo predefinito col vetro acceso e nessuna immagine scelta: quasi nero, con aloni di colore
 * appena accennati. Servono al vetro per "vedersi" (sopra il nero pieno sembrerebbe solo grigio).
 */
@Composable
fun DarkGlassWallpaper(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(
                    Brush.linearGradient(
                        listOf(Color(0xFF0B0D14), Color(0xFF06070B), Color(0xFF040508)),
                        start = Offset.Zero,
                        end = Offset(size.width * 0.6f, size.height),
                    ),
                )
                val r = maxOf(size.width, size.height)
                fun glow(color: Color, x: Float, y: Float, radius: Float) = drawRect(
                    Brush.radialGradient(
                        listOf(color, Color.Transparent),
                        center = Offset(size.width * x, size.height * y),
                        radius = r * radius,
                    ),
                )
                glow(Color(0x38465AC8), 0.15f, 0.25f, 0.45f)
                glow(Color(0x2E783CAA), 0.80f, 0.80f, 0.45f)
                glow(Color(0x1F1E788C), 0.60f, 0.10f, 0.35f)
            },
    )
}
