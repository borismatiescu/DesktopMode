package it.brm4t.desktopmode.ui

import androidx.core.graphics.scale
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Effetto vetro (frosted glass) della plancia, in due varianti:
 *
 * - **Acrilico** (taskbar, menu Start, notifiche, Alt+Tab, menu sul desktop): la plancia marca come
 *   "sorgente" (hazeSource, vedi [GlassSource]) sfondo, icone, widget e finestre; i pannelli sopra
 *   ne disegnano una copia sfocata (Haze, RenderEffect su Android 12+) con un velo scuro.
 *   Sotto Android 12 Haze non sfoca: disegna solo il velo, quasi opaco come prima.
 * - **Mica** (barre del titolo e menu dentro le finestre): lo SFONDO del desktop già sfocato, non
 *   le finestre sotto, come in Windows 11. Costa quasi zero (un'immagine minuscola ingrandita) e
 *   serve dove l'acrilico non può arrivare: un effetto non può sfocare la sorgente che lo contiene.
 *
 * [LocalGlass] e [LocalMica] null = vetro spento (scelta nelle ⚙, o External Apps): tutto si disegna
 * come prima, a tinta piena, e nessuna sorgente registra niente (costo zero).
 */
val LocalGlass = staticCompositionLocalOf<HazeState?> { null }

/** Sfondo per la Mica: [image] = sfondo scelto, rimpicciolito da [micaOf]; null = lo sfumato scuro. */
@Immutable
data class MicaBackdrop(val image: ImageBitmap?)

val LocalMica = staticCompositionLocalOf<MicaBackdrop?> { null }

/** Colore dietro la copia sfocata: dove la sorgente è trasparente si vede questo, non un buco. */
private val GlassBase = Color(0xFF06070B)

/** Bordo chiaro sottile del vetro. */
internal val GlassEdge = Color(0x1FFFFFFF)

/** Superficie dentro un pannello di vetro (schede, campi): un velo bianco invece del grigio pieno. */
internal val GlassFill = Color(0x10FFFFFF)

/** Velo dei pannelli con la Mica (lo sfondo sotto è più vivo della copia sfocata, serve più scuro). */
private val MicaPanelVeil = Color(0xD916181E)

/**
 * Vetro della taskbar: velo scuro al 55% sopra la sfocatura. Senza sfocatura (Android < 12)
 * il velo resta quello di prima, quasi opaco, così il testo si legge sempre.
 * Lo stile si crea una volta sola: Haze confronta gli stili per identità.
 */
internal val BarGlass: HazeBlurStyle = glassStyle(tint = Color(0x8C0E0F14), fallback = Color(0xE6101116))

private fun glassStyle(tint: Color, fallback: Color, radius: Dp = 24.dp) = HazeBlurStyle {
    blurRadius(radius)
    // Un filo di grana: è quella che fa sembrare "smerigliato" il vetro invece che appannato.
    noiseFactor(0.06f)
    backgroundColor(GlassBase)
    colorEffects(listOf(HazeColorEffect.tint(tint)))
    fallbackColorEffect(HazeColorEffect.tint(fallback))
}

/**
 * Sorgente del vetro: il contenuto (sfondo, icone, widget, finestre) che taskbar e pannelli
 * mostrano sfocato. Dentro niente acrilico ([LocalGlass] null): i menu nelle finestre usano la Mica.
 */
@Composable
fun GlassSource(glass: HazeState?, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.then(if (glass != null) Modifier.hazeSource(glass) else Modifier)) {
        CompositionLocalProvider(LocalGlass provides null) { content() }
    }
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

/** [normal] col vetro spento, [glass] col vetro acceso (es. schede dentro un pannello di vetro). */
@Composable
fun glassColor(normal: Color, glass: Color = GlassFill): Color =
    if (LocalGlass.current != null || LocalMica.current != null) glass else normal

/**
 * Pannello di vetro (menu, notifiche, Alt+Tab): acrilico se c'è, altrimenti Mica (dentro le
 * finestre), altrimenti la tinta piena di prima. Col vetro: bordo chiaro sottile e ombra morbida.
 */
@Composable
fun Modifier.glassPanel(shape: Shape, fallback: Color, elevation: Dp = 16.dp): Modifier {
    val glass = LocalGlass.current
    val style = remember(fallback) { glassStyle(tint = Color(0x990E0F14), fallback = fallback, radius = 28.dp) }
    return when {
        glass != null -> shadow(elevation, shape).hazeBlur(HazeInput.Sources(glass), style).border(1.dp, GlassEdge, shape)
        LocalMica.current != null -> shadow(elevation, shape).micaBackground(fallback, MicaPanelVeil).border(1.dp, GlassEdge, shape)
        else -> clip(shape).background(fallback)
    }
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

/** Dove sta l'elemento sullo schermo della plancia e quanto è grande lo schermo (per la Mica). */
private class ScreenSpot {
    val offset = mutableStateOf(Offset.Zero)
    val screen = mutableStateOf(Size.Zero)
}

/**
 * Mica: lo sfondo del desktop sfocato, nel punto dello schermo dove sta l'elemento, con [veil]
 * sopra. Spostando la finestra lo sfondo resta fermo, come un vetro sopra il desktop.
 */
@Composable
fun Modifier.micaBackground(fallback: Color, veil: Color): Modifier {
    val mica = LocalMica.current ?: return background(fallback)
    val spot = remember { ScreenSpot() }
    return onGloballyPositioned {
        val root = it.findRootCoordinates()
        spot.offset.value = root.localPositionOf(it, Offset.Zero)
        spot.screen.value = Size(root.size.width.toFloat(), root.size.height.toFloat())
    }.drawBehind {
        val screen = spot.screen.value
        if (screen.width > 0f) {
            val at = spot.offset.value
            clipRect {
                translate(-at.x, -at.y) { drawMica(mica, screen) }
            }
        }
        drawRect(veil)
    }
}

/** Disegna lo sfondo della Mica su tutto lo schermo ([screen]), come lo disegna la plancia (Crop). */
private fun DrawScope.drawMica(mica: MicaBackdrop, screen: Size) {
    val img = mica.image ?: return drawDarkWallpaper(screen)
    val scale = max(screen.width / img.width, screen.height / img.height)
    val w = img.width * scale
    val h = img.height * scale
    drawImage(
        img,
        dstOffset = IntOffset(((screen.width - w) / 2).roundToInt(), ((screen.height - h) / 2).roundToInt()),
        dstSize = IntSize(w.roundToInt(), h.roundToInt()),
        // Ingrandita con il filtro lineare: da 64 pixel a tutto schermo diventa una sfumatura morbida.
        filterQuality = FilterQuality.Low,
    )
}

/**
 * Sfondo per la Mica: lo sfondo rimpicciolito a circa 64 pixel di larghezza, a passi di metà
 * (ogni passo fa la media di 4 pixel; un solo salto grande salterebbe dei pixel e "sfarfallerebbe").
 * Ingrandito di nuovo sullo schermo è come sfocato fortissimo. Da chiamare fuori dal thread principale.
 */
fun micaOf(image: ImageBitmap): ImageBitmap {
    var b = image.asAndroidBitmap()
    while (b.width > 96) {
        b = b.scale(b.width / 2, max(1, b.height / 2))
    }
    return b.asImageBitmap()
}

/**
 * Sfondo predefinito col vetro acceso e nessuna immagine scelta: quasi nero, con aloni di colore
 * appena accennati. Servono al vetro per "vedersi" (sopra il nero pieno sembrerebbe solo grigio).
 */
@Composable
fun DarkGlassWallpaper(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().drawBehind { drawDarkWallpaper(size) })
}

private fun DrawScope.drawDarkWallpaper(area: Size) {
    drawRect(
        Brush.linearGradient(
            listOf(Color(0xFF0B0D14), Color(0xFF06070B), Color(0xFF040508)),
            start = Offset.Zero,
            end = Offset(area.width * 0.6f, area.height),
        ),
        size = area,
    )
    val r = max(area.width, area.height)
    fun glow(color: Color, x: Float, y: Float, radius: Float) = drawRect(
        Brush.radialGradient(
            listOf(color, Color.Transparent),
            center = Offset(area.width * x, area.height * y),
            radius = r * radius,
        ),
        size = area,
    )
    glow(Color(0x38465AC8), 0.15f, 0.25f, 0.45f)
    glow(Color(0x2E783CAA), 0.80f, 0.80f, 0.45f)
    glow(Color(0x1F1E788C), 0.60f, 0.10f, 0.35f)
}
