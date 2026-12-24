package it.brm4t.desktopmode.ui

import android.graphics.Bitmap
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import it.brm4t.desktopmode.desktop.DisplaySettings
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
private val MicaPanelVeil = Color(0xEB121318)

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
    drawWallpaperImage(img, screen)
}

/**
 * Un'immagine di sfondo su tutto lo schermo ([screen]) come la disegna la plancia (Crop: riempie
 * tutto, tagliando i bordi in eccesso). Usata dalla Mica e dalle icone di vetro.
 */
fun DrawScope.drawWallpaperImage(img: ImageBitmap, screen: Size) {
    val scale = max(screen.width / img.width, screen.height / img.height)
    val w = img.width * scale
    val h = img.height * scale
    drawImage(
        img,
        dstOffset = IntOffset(((screen.width - w) / 2).roundToInt(), ((screen.height - h) / 2).roundToInt()),
        dstSize = IntSize(w.roundToInt(), h.roundToInt()),
        // Filtro lineare: la Mica (320 pixel) ingrandita a tutto schermo diventa una sfumatura morbida.
        filterQuality = FilterQuality.Low,
    )
}

/**
 * Sfondo per la Mica: lo sfondo rimpicciolito a circa 320 pixel di larghezza, a passi di metà
 * (ogni passo fa la media di 4 pixel; un solo salto grande salterebbe dei pixel), poi sfocato
 * davvero con [boxBlur]. Solo rimpicciolirlo di più e ingrandirlo sullo schermo lasciava i
 * quadretti. Da chiamare fuori dal thread principale.
 */
fun micaOf(image: ImageBitmap): ImageBitmap {
    var b = image.asAndroidBitmap()
    while (b.width > 320) {
        b = b.scale(b.width / 2, max(1, b.height / 2))
    }
    val w = b.width
    val h = b.height
    val px = IntArray(w * h)
    // getPixels dà sempre ARGB, qualunque sia il formato della Bitmap (software).
    b.getPixels(px, 0, w, 0, 0, w, h)
    // Raggio ~1/32 della larghezza: sullo schermo è una sfocatura forte, come quella di Windows.
    val blurred = boxBlur(px, w, h, radius = max(2, w / 32))
    return Bitmap.createBitmap(blurred, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/**
 * Sfondo predefinito col vetro acceso e nessuna immagine scelta: quasi nero, con aloni di colore
 * appena accennati. Servono al vetro per "vedersi" (sopra il nero pieno sembrerebbe solo grigio).
 */
@Composable
fun DarkGlassWallpaper(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().drawBehind { drawDarkWallpaper(size) })
}

/**
 * Sfondi predefiniti del desktop, disegnati da codice (nessuna immagine nell'APK): uno sfumato
 * scuro con tre aloni di colore. Valgono quando non c'è una foto scelta; la Mica li usa uguali,
 * così le barre del titolo restano intonate. [base] = sfumato, [glows] = colore, x, y, raggio.
 */
enum class WallpaperPreset(val label: String, val base: List<Color>, val glows: List<Glow>) {
    DARK(
        "Scuro",
        listOf(Color(0xFF0B0D14), Color(0xFF06070B), Color(0xFF040508)),
        listOf(Glow(Color(0xFF465AC8), 0.22f, 0.15f, 0.25f, 0.45f), Glow(Color(0xFF783CAA), 0.18f, 0.80f, 0.80f, 0.45f), Glow(Color(0xFF1E788C), 0.12f, 0.60f, 0.10f, 0.35f)),
    ),
    NIGHT(
        "Notte blu",
        listOf(Color(0xFF0B1226), Color(0xFF070B18), Color(0xFF04060D)),
        listOf(Glow(Color(0xFF3A6BFF), 0.40f, 0.20f, 0.30f, 0.50f), Glow(Color(0xFF2CB3FF), 0.22f, 0.85f, 0.75f, 0.45f), Glow(Color(0xFF6A4BFF), 0.18f, 0.55f, 0.05f, 0.35f)),
    ),
    AURORA(
        "Aurora",
        listOf(Color(0xFF07161A), Color(0xFF050D10), Color(0xFF030608)),
        listOf(Glow(Color(0xFF14C8A0), 0.34f, 0.25f, 0.15f, 0.50f), Glow(Color(0xFF2E8BFF), 0.24f, 0.85f, 0.70f, 0.45f), Glow(Color(0xFF7CFFB0), 0.12f, 0.50f, 0.45f, 0.30f)),
    ),
    SUNSET(
        "Tramonto",
        listOf(Color(0xFF1A0B12), Color(0xFF10070C), Color(0xFF070407)),
        listOf(Glow(Color(0xFFFF7A3D), 0.32f, 0.80f, 0.85f, 0.50f), Glow(Color(0xFFE8386E), 0.28f, 0.20f, 0.70f, 0.45f), Glow(Color(0xFF8B3DFF), 0.16f, 0.45f, 0.05f, 0.40f)),
    ),
    AMETHYST(
        "Ametista",
        listOf(Color(0xFF130B1E), Color(0xFF0B0713), Color(0xFF06040B)),
        listOf(Glow(Color(0xFF9B5CFF), 0.36f, 0.25f, 0.30f, 0.50f), Glow(Color(0xFFE05CC8), 0.20f, 0.80f, 0.75f, 0.45f), Glow(Color(0xFF4B6BFF), 0.14f, 0.65f, 0.10f, 0.35f)),
    ),
    GRAPHITE(
        "Grafite",
        listOf(Color(0xFF1C1E24), Color(0xFF131418), Color(0xFF0C0D10)),
        listOf(Glow(Color(0xFFFFFFFF), 0.05f, 0.30f, 0.20f, 0.55f)),
    ),
    BLACK("Nero", listOf(Color.Black, Color.Black), emptyList()),
}

/** Alone di uno sfondo predefinito: colore, intensità, centro (frazioni dello schermo), raggio. */
@Immutable
data class Glow(val color: Color, val alpha: Float, val x: Float, val y: Float, val radius: Float)

/** Uno sfondo predefinito disegnato in un riquadro qualsiasi (anche le anteprime nelle ⚙). */
fun DrawScope.drawWallpaperPreset(preset: WallpaperPreset, area: Size, dim: Float = 1f) {
    drawRect(
        Brush.linearGradient(preset.base, start = Offset.Zero, end = Offset(area.width * 0.6f, area.height)),
        size = area,
    )
    val r = max(area.width, area.height)
    preset.glows.forEach { g ->
        drawRect(
            Brush.radialGradient(
                listOf(g.color.copy(alpha = g.alpha * dim), Color.Transparent),
                center = Offset(area.width * g.x, area.height * g.y),
                radius = r * g.radius,
            ),
            size = area,
        )
    }
}

private fun DrawScope.drawDarkWallpaper(area: Size, phone: Boolean = false) {
    if (phone) {
        // Telefono: sempre lo "Scuro", con la base ancora più nera e gli aloni più deboli
        // (OLED: quasi tutti i pixel restano spenti).
        drawRect(
            Brush.linearGradient(
                listOf(Color(0xFF07080C), Color(0xFF030304), Color(0xFF010102)),
                start = Offset.Zero,
                end = Offset(area.width * 0.6f, area.height),
            ),
            size = area,
        )
        val r = max(area.width, area.height)
        WallpaperPreset.DARK.glows.forEach { g ->
            drawRect(
                Brush.radialGradient(
                    listOf(g.color.copy(alpha = g.alpha * 0.6f), Color.Transparent),
                    center = Offset(area.width * g.x, area.height * g.y),
                    radius = r * g.radius,
                ),
                size = area,
            )
        }
    } else {
        drawWallpaperPreset(DisplaySettings.wallpaperPreset, area)
    }
}

// ---------------------------------------------------------------- Telefono

/*
 * Vetro scuro sulle schermate del telefono (⚙ Effetto vetro sul telefono = "Vetro" o "Vetro su nero";
 * la seconda tiene il fondo nero pieno per gli OLED).
 * Sotto le superfici c'è solo lo sfondo scuro, quindi niente sfocatura (non si vedrebbe):
 * veli bianchi leggerissimi con un bordo chiaro sottile, come vetro scuro. La sfocatura vera
 * c'è dietro i dialoghi ([DialogGlass]), dove sotto c'è la schermata.
 * Le funzioni leggono [DisplaySettings.phoneGlass]: cambiando la scelta la schermata si ridisegna.
 */

/** Superficie di vetro (pannelli, tasti di modalità, chip). */
internal val PhoneGlassFill = Color(0x12FFFFFF)

/** Tasti della barra in basso: un filo più trasparenti delle superfici. */
internal val PhoneGlassButton = Color(0x0CFFFFFF)

/** Bordo chiaro sottile del vetro sul telefono. */
internal val PhoneGlassEdge = Color(0x1CFFFFFF)

/** Superfici sulla schermata di blocco (fondo nero pieno): velo ancora più leggero, resta quasi tutto spento. */
internal val PhoneLockGlass = Color(0x0AFFFFFF)

/** Blu della scelta attiva, velato. */
internal val PhoneGlassAccent: Color get() = it.brm4t.desktopmode.ui.theme.Fdc.accentFill.copy(alpha = 0.6f)

/** [normal] col vetro del telefono spento, [glass] acceso. */
fun phoneColor(normal: Color, glass: Color = PhoneGlassFill): Color =
    if (DisplaySettings.glassOnPhone) glass else normal

/** Blu delle scelte attive (pieno senza vetro, velato col vetro). */
fun phoneAccent(): Color = phoneColor(it.brm4t.desktopmode.ui.theme.Fdc.accentFill, PhoneGlassAccent)

/** Superficie: col vetro velo + bordo chiaro, altrimenti la tinta piena di sempre. */
fun Modifier.phoneSurface(shape: Shape, normal: Color, glass: Color = PhoneGlassFill): Modifier =
    if (DisplaySettings.glassOnPhone) {
        clip(shape).background(glass).border(1.dp, PhoneGlassEdge, shape)
    } else {
        clip(shape).background(normal)
    }

/** Bordo dei tasti col vetro acceso (null senza vetro: come prima). */
fun phoneGlassBorder(): BorderStroke? =
    if (DisplaySettings.glassOnPhone) BorderStroke(1.dp, PhoneGlassEdge) else null

/** Fondo delle schermate del telefono: lo sfumato quasi nero col vetro, nero pieno con "Vetro su nero" o senza vetro. */
fun Modifier.phoneBackdrop(): Modifier =
    if (DisplaySettings.phoneGlassGradient) drawBehind { drawDarkWallpaper(size, phone = true) } else background(Color.Black)

/** Velo dei dialoghi di vetro sul telefono. */
private val PhoneGlassDialog = Color(0xC7101116)

/** Fondo di un dialogo: vetro scuro con bordo chiaro, o la tinta piena [normal] senza vetro. */
fun Modifier.phoneDialogSurface(shape: Shape, normal: Color): Modifier = phoneSurface(shape, normal, PhoneGlassDialog)

/**
 * Dialogo di vetro: sfoca la schermata dietro (Android 12+, se il sistema lo permette: su alcuni
 * telefoni la sfocatura tra finestre è spenta, allora resta solo il velo scuro del dialogo).
 * Va chiamata dentro il contenuto del Dialog.
 */
@Composable
fun DialogGlass() {
    val view = LocalView.current
    val on = DisplaySettings.glassOnPhone
    val radius = with(LocalDensity.current) { 24.dp.roundToPx() }
    DisposableEffect(on) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null && Build.VERSION.SDK_INT >= 31) {
            if (on) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.also { it.blurBehindRadius = radius }
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            }
        }
        onDispose {}
    }
}
