package it.brm4t.desktopmode.ui

import android.graphics.ColorMatrixColorFilter
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import it.brm4t.desktopmode.data.AppInfo
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.desktop.DisplaySettings.IconStyle
import kotlin.math.max

/*
 * Icone di vetro delle app interne (⚙ → Icone del desktop: Limpido, Smerigliato, Vetro scuro).
 * Un'immagine non può mostrare ciò che ha dietro, quindi qui la piastra la disegna Compose:
 * sul desktop un pezzo dello sfondo, quello che sta proprio sotto l'icona, sfocato e più saturo
 * (RenderEffect, Android 12+), poi un velo, un riflesso in alto e un bordo di luce; sopra il
 * simbolo, dalle forme di GlassGlyphs colorate secondo lo stile.
 * Dove non c'è [LocalIconBackdrop] (taskbar, menu Start, Alt+Tab: sono già pannelli di vetro)
 * la piastra è solo velo e bordo. "Semplice" e le app senza simbolo usano l'immagine fissa.
 */

/** Livello di un simbolo: S secondario, M principale, T secondario sopra M, D dettaglio. */
internal enum class GlyphRole { S, M, T, D }

internal class GlyphLayer(val role: GlyphRole, val stroke: Boolean, pathData: String) {
    /** Letta alla prima icona disegnata, poi riusata da tutte. */
    val path: Path by lazy { PathParser().parsePathString(pathData).toPath() }
}

/** Simbolo su griglia 24x24 con i due colori dell'app (chiaro, scuro). */
internal class Glyph(val c1: Color, val c2: Color, val layers: List<GlyphLayer>)

/**
 * Sfondo del desktop come lo disegna la plancia, su tutto lo schermo ([draw] riceve la sua misura):
 * le icone ne ritagliano il pezzo sotto di sé. Da creare con remember (chiavi = sfondo), perché
 * chi lo legge si ridisegna quando cambia.
 */
class IconBackdrop(val draw: DrawScope.(screen: Size) -> Unit)

val LocalIconBackdrop = staticCompositionLocalOf<IconBackdrop?> { null }

private val IconShape = RoundedCornerShape(percent = 27)
private const val CORNER = 0.27f

/** Icona di un'app: di vetro per le app interne (secondo ⚙), altrimenti la sua immagine. */
@Composable
fun AppIcon(app: AppInfo, size: Dp, modifier: Modifier = Modifier, contentDescription: String? = null) {
    val glyph = app.glyph?.let { GlassGlyphs.byId[it] }
    val style = DisplaySettings.iconStyle
    if (glyph == null || style == IconStyle.PLAIN) {
        Image(app.icon, contentDescription, modifier.size(size))
        return
    }
    val backdrop = LocalIconBackdrop.current
    Box(
        modifier
            .size(size)
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
            // Ombra morbida sotto la piastra: solo con lo sfondo dietro, che la copre all'interno
            // (senza, si vedrebbe attraverso il velo e sporcherebbe il vetro).
            .then(if (backdrop != null) Modifier.drawBehind { drawIconShadow() } else Modifier),
    ) {
        if (backdrop != null) GlassBackdrop(backdrop, style)
        Canvas(Modifier.matchParentSize()) { drawGlassIcon(glyph, style, backdrop != null) }
    }
}

/** Il pezzo di sfondo sotto l'icona, sfocato e ritagliato a forma di piastra. */
@Composable
private fun BoxScope.GlassBackdrop(backdrop: IconBackdrop, style: IconStyle) {
    val density = LocalDensity.current
    var at by remember { mutableStateOf(Offset.Zero) }
    var screen by remember { mutableStateOf(Size.Zero) }
    val effect = remember(style, density) { if (Build.VERSION.SDK_INT >= 31) backdropEffect(style, density) else null }
    Box(
        Modifier
            .matchParentSize()
            .onGloballyPositioned {
                val root = it.findRootCoordinates()
                at = root.localPositionOf(it, Offset.Zero)
                screen = Size(root.size.width.toFloat(), root.size.height.toFloat())
            }
            // Livello a parte: la sfocatura si calcola una volta e resta in cache finché l'icona
            // non si sposta o non cambia lo sfondo (il passaggio del mouse non la ridisegna).
            .graphicsLayer {
                clip = true
                shape = IconShape
                renderEffect = effect
            }
            .drawBehind {
                if (screen.width > 0f) translate(-at.x, -at.y) { backdrop.draw(this, screen) }
            },
    )
}

/** Sfocatura e saturazione dello sfondo: Limpido poco sfocato, Smerigliato molto. */
@RequiresApi(31)
private fun backdropEffect(style: IconStyle, density: Density): RenderEffect {
    val (radius, saturation) = when (style) {
        IconStyle.CLEAR -> 5.dp to 1.6f
        IconStyle.FROSTED -> 14.dp to 1.8f
        else -> 12.dp to 1.4f
    }
    val r = with(density) { radius.toPx() }
    val blur = android.graphics.RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
    val matrix = android.graphics.ColorMatrix().apply { setSaturation(saturation) }
    val colors = android.graphics.RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix))
    // Prima la sfocatura, poi la saturazione: il vetro "accende" i colori che ha dietro.
    return android.graphics.RenderEffect.createChainEffect(colors, blur).asComposeRenderEffect()
}

private fun DrawScope.drawIconShadow() {
    val s = size.minDimension
    drawIntoCanvas { canvas ->
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            setShadowLayer(s * 0.14f, 0f, s * 0.06f, Color.Black.copy(alpha = 0.4f).toArgb())
        }
        canvas.nativeCanvas.drawRoundRect(0f, 0f, s, s, s * CORNER, s * CORNER, paint)
    }
}

private fun white(a: Float) = Color.White.copy(alpha = a)

private fun DrawScope.drawGlassIcon(g: Glyph, style: IconStyle, backdrop: Boolean) {
    val s = size.minDimension
    val corner = CornerRadius(s * CORNER)
    val diagonal = Offset(s, s)
    // Velo del vetro.
    val veil = when (style) {
        // Senza sfondo dietro (sopra la taskbar) un filo più chiaro, se no la piastra sparisce.
        IconStyle.CLEAR -> Brush.linearGradient(
            0f to white(if (backdrop) 0.18f else 0.22f), 0.55f to white(if (backdrop) 0.03f else 0.07f), 1f to white(0.09f),
            start = Offset.Zero, end = diagonal,
        )
        IconStyle.FROSTED -> Brush.linearGradient(
            0f to g.c1.copy(alpha = 0.53f), 0.6f to g.c1.copy(alpha = 0.2f), 1f to g.c1.copy(alpha = 0.33f),
            start = Offset.Zero, end = diagonal,
        )
        else -> Brush.linearGradient(
            listOf(Color(0x992A2D36), Color(0x990D0E12)),
            start = Offset.Zero, end = Offset(s * 0.35f, s),
        )
    }
    drawRoundRect(veil, cornerRadius = corner)
    // Riflesso in alto a sinistra.
    drawRoundRect(
        Brush.radialGradient(listOf(white(0.25f), Color.Transparent), center = Offset(s * 0.25f, 0f), radius = s * 0.75f),
        cornerRadius = corner,
    )
    // Bordo di luce: forte in alto a sinistra, quasi niente al centro, un po' in basso a destra.
    val w = max(1f, s / 48f * 1.3f)
    drawRoundRect(
        Brush.linearGradient(0f to white(0.63f), 0.5f to white(0.12f), 1f to white(0.2f), start = Offset.Zero, end = diagonal),
        topLeft = Offset(w / 2, w / 2),
        size = Size(s - w, s - w),
        cornerRadius = CornerRadius(s * CORNER - w / 2),
        style = Stroke(w),
    )
    // Simbolo: griglia 24 portata al 62% circa dell'icona, centrata.
    val k = s / 48f * 1.65f
    val o = s / 48f * 4.2f
    withTransform({
        translate(o, o)
        scale(k, k, pivot = Offset.Zero)
    }) {
        // Ombra sotto il simbolo: lo stacca dal vetro anche sugli sfondi chiari.
        translate(0f, 0.45f) {
            g.layers.forEach { l -> if (!l.stroke && l.role != GlyphRole.D) drawPath(l.path, Color.Black.copy(alpha = 0.22f)) }
        }
        g.layers.forEach { l ->
            val brush = layerBrush(l.role, g, style)
            if (l.stroke) {
                drawPath(l.path, brush, style = Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            } else {
                drawPath(l.path, brush)
            }
        }
    }
}

/** Colori dei livelli del simbolo per stile (gli stessi dell'anteprima di tools/icons). */
private fun layerBrush(role: GlyphRole, g: Glyph, style: IconStyle): Brush {
    val (c1, c2) = g.c1 to g.c2
    fun grad(a: Color, b: Color) = Brush.linearGradient(listOf(a, b), start = Offset(3f, 3f), end = Offset(21f, 21f))
    val color: Color = when (style) {
        IconStyle.FROSTED -> when (role) {
            GlyphRole.S -> white(0.6f)
            GlyphRole.M -> Color.White
            GlyphRole.T -> white(0.75f)
            GlyphRole.D -> lerp(c2, Color.Black, 0.1f)
        }
        IconStyle.CLEAR -> when (role) {
            GlyphRole.S -> c1.copy(alpha = 0.55f)
            GlyphRole.M -> return grad(lerp(c1, Color.White, 0.25f), lerp(c1, c2, 0.4f))
            GlyphRole.T -> lerp(c1, Color.White, 0.5f)
            GlyphRole.D -> Color.White
        }
        else -> when (role) {
            GlyphRole.S -> c1.copy(alpha = 0.5f)
            GlyphRole.M -> return grad(lerp(c1, Color.White, 0.15f), lerp(c1, c2, 0.55f))
            GlyphRole.T -> lerp(c1, Color.White, 0.45f)
            GlyphRole.D -> Color.White
        }
    }
    return androidx.compose.ui.graphics.SolidColor(color)
}
