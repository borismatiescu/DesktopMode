package it.brm4t.desktopmode.presentation

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

// ---------------------------------------------------------------- Aspetto dei tondini

internal val SHAPE_NAMES = listOf("Tondo", "Quadro", "Punta", "Goccia")
internal val BODY_COLORS = listOf(
    Color(0xFFFF9F43), Color(0xFFFF6B6B), Color(0xFFFECA57), Color(0xFF1DD1A1), Color(0xFF54A0FF),
    Color(0xFF9B7BFF), Color(0xFFF78FB3), Color(0xFFC8D6E5), Color(0xFFB07A4F), Color(0xFFF1F2F6),
)
internal val COLOR_NAMES = listOf("Arancio", "Corallo", "Giallo", "Menta", "Cielo", "Viola", "Rosa", "Nebbia", "Nocciola", "Panna")
internal val EYE_NAMES = listOf("Tondi", "Felici", "Assonnati", "Grandi")
internal val PATTERN_NAMES = listOf("Liscio", "Pois", "Strisce", "Pancia")
internal val ACCESSORY_NAMES = listOf("Nessuno", "Cappello", "Fiocco", "Occhiali", "Baffi", "Cuffie", "Antenna", "Corona")
internal val SIZE_NAMES = listOf("Piccolo", "Medio", "Grande")
private val SIZE_SCALE = floatArrayOf(0.88f, 1f, 1.12f)

/** Sillabe per comporre il nome con la croce (niente tastiera sulla TV). La prima è "nessuna". */
internal val SYLLABLES = listOf(
    "", "to", "ndi", "no", "bi", "lo", "ma", "ri", "pu", "ze", "ta", "ku", "mi",
    "ra", "gio", "fa", "lu", "be", "do", "pi", "sa", "nu", "fe", "po", "li",
)

/** Aspetto completo di un tondino (indici nelle liste qui sopra). */
data class TondinoLook(
    val shape: Int = 0,
    val color: Int = 0,
    val color2: Int = 9,
    val eyes: Int = 0,
    val pattern: Int = 0,
    val accessory: Int = 0,
    val size: Int = 1,
    val syl1: Int = 1,
    val syl2: Int = 2,
    val syl3: Int = 3,
) {
    val name: String
        get() = (SYLLABLES[syl1] + SYLLABLES[syl2] + SYLLABLES[syl3]).replaceFirstChar { it.uppercase() }
    val body: Color get() = BODY_COLORS[color]
    val second: Color get() = BODY_COLORS[color2]
    val scale: Float get() = SIZE_SCALE[size]

    fun encode(): String = "2:$shape,$color,$color2,$eyes,$pattern,$accessory,$size,$syl1,$syl2,$syl3"

    companion object {
        /** Legge il formato nuovo ("2:…") e quello vecchio (forma, colore, 3 sillabe). */
        fun decode(s: String?): TondinoLook? {
            if (s.isNullOrBlank()) return null
            return runCatching {
                if (s.startsWith("2:")) {
                    val v = s.removePrefix("2:").split(',').map { it.trim().toInt() }
                    TondinoLook(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9]).fixed()
                } else {
                    val v = s.split(',').map { it.trim().toInt() }
                    TondinoLook(shape = v[0], color = v[1], syl1 = v[2], syl2 = v[3], syl3 = v[4]).fixed()
                }
            }.getOrNull()
        }

        fun random(rnd: Random): TondinoLook {
            val c = rnd.nextInt(BODY_COLORS.size)
            var c2 = rnd.nextInt(BODY_COLORS.size)
            if (c2 == c) c2 = (c + 3) % BODY_COLORS.size
            return TondinoLook(
                shape = rnd.nextInt(SHAPE_NAMES.size),
                color = c,
                color2 = c2,
                eyes = rnd.nextInt(EYE_NAMES.size),
                pattern = rnd.nextInt(PATTERN_NAMES.size),
                accessory = rnd.nextInt(ACCESSORY_NAMES.size),
                size = rnd.nextInt(SIZE_NAMES.size),
                syl1 = 1 + rnd.nextInt(SYLLABLES.size - 1),
                syl2 = 1 + rnd.nextInt(SYLLABLES.size - 1),
                syl3 = if (rnd.nextBoolean()) 0 else 1 + rnd.nextInt(SYLLABLES.size - 1),
            )
        }
    }

    /** Indici sempre validi (salvataggi vecchi o modificati). */
    fun fixed() = TondinoLook(
        shape.mod(SHAPE_NAMES.size), color.mod(BODY_COLORS.size), color2.mod(BODY_COLORS.size),
        eyes.mod(EYE_NAMES.size), pattern.mod(PATTERN_NAMES.size), accessory.mod(ACCESSORY_NAMES.size),
        size.mod(SIZE_NAMES.size), syl1.coerceIn(1, SYLLABLES.size - 1),
        syl2.coerceIn(0, SYLLABLES.size - 1), syl3.coerceIn(0, SYLLABLES.size - 1),
    )
}

/** Espressione del momento (prevale sugli occhi scelti nell'editor). */
enum class TExpr { NORMAL, BLINK, SLEEP, TIRED, HAPPY }

private val DIRT = listOf(
    Offset(-0.5f, 0.42f), Offset(0.45f, 0.32f), Offset(-0.18f, 0.66f),
    Offset(0.58f, -0.28f), Offset(-0.62f, -0.18f), Offset(0.16f, 0.56f),
)
private val POIS = listOf(
    Offset(-0.45f, -0.45f), Offset(0.35f, -0.6f), Offset(0.6f, 0.15f), Offset(-0.65f, 0.25f),
    Offset(0.05f, 0.72f), Offset(-0.25f, 0.45f), Offset(0.42f, 0.55f),
)

private fun dark(c: Color, k: Float = 0.62f) = Color(c.red * k, c.green * k, c.blue * k, c.alpha)

/** Triangolo con angoli arrotondati (curve quadratiche sugli spigoli). */
private fun roundedPolygon(pts: List<Offset>, k: Float): Path {
    val p = Path()
    val n = pts.size
    for (i in 0 until n) {
        val prev = pts[(i - 1 + n) % n]
        val cur = pts[i]
        val next = pts[(i + 1) % n]
        val d1 = hypot(prev.x - cur.x, prev.y - cur.y)
        val d2 = hypot(next.x - cur.x, next.y - cur.y)
        val a = Offset(cur.x + (prev.x - cur.x) / d1 * k, cur.y + (prev.y - cur.y) / d1 * k)
        val b = Offset(cur.x + (next.x - cur.x) / d2 * k, cur.y + (next.y - cur.y) / d2 * k)
        if (i == 0) p.moveTo(a.x, a.y) else p.lineTo(a.x, a.y)
        p.quadraticTo(cur.x, cur.y, b.x, b.y)
    }
    p.close()
    return p
}

/** Sagoma del corpo (serve per riempire, ritagliare i disegni e fare il contorno). */
private fun bodyPath(shape: Int, x: Float, y: Float, r: Float, sx: Float, sy: Float): Path = when (shape) {
    1 -> Path().apply {
        addRoundRect(RoundRect(Rect(x - r * 0.92f * sx, y - r * 0.92f * sy, x + r * 0.92f * sx, y + r * 0.92f * sy), CornerRadius(r * 0.42f, r * 0.42f)))
    }
    2 -> roundedPolygon(
        listOf(Offset(x, y - r * 1.12f * sy), Offset(x + r * 1.08f * sx, y + r * 0.88f * sy), Offset(x - r * 1.08f * sx, y + r * 0.88f * sy)),
        r * 0.32f,
    )
    3 -> {
        val circle = Path().apply { addOval(Rect(x - r * 0.92f * sx, y - r * 0.72f * sy, x + r * 0.92f * sx, y + r * 1.12f * sy)) }
        val tip = Path().apply {
            moveTo(x, y - r * 1.32f * sy)
            lineTo(x + r * 0.8f * sx, y - r * 0.1f * sy)
            lineTo(x - r * 0.8f * sx, y - r * 0.1f * sy)
            close()
        }
        Path().apply { op(circle, tip, PathOperation.Union) }
    }
    else -> Path().apply { addOval(Rect(x - r * sx, y - r * sy, x + r * sx, y + r * sy)) }
}

/** Altezza della cima della testa (per cappelli, antenne…). */
private fun headTop(shape: Int, y: Float, r: Float): Float = when (shape) {
    1 -> y - r * 0.92f
    2 -> y - r * 0.82f
    3 -> y - r * 1.05f
    else -> y - r
}

/**
 * Disegna un tondino: piedini, corpo con disegno e ombreggiatura, contorno, occhi ed espressione,
 * guance, bocca secondo l'umore, accessorio, sporco e moscerini.
 * [r] = raggio base (moltiplicato per la taglia), [walk] = fase della camminata (null = fermo).
 */
internal fun DrawScope.drawTondino(
    look: TondinoLook,
    x: Float,
    y: Float,
    baseR: Float,
    lookX: Float = 0f,
    lookY: Float = 1f,
    mood: Float = 0.8f,
    expr: TExpr = TExpr.NORMAL,
    dirt: Int = 0,
    flies: Boolean = false,
    t: Float = 0f,
    walk: Float? = null,
    lying: Boolean = false,
) {
    val r = baseR * look.scale
    val color = look.body
    val c2 = look.second
    val outline = dark(color, 0.55f)
    val squash = if (walk != null) 1f + sin(walk * 2f) * 0.05f else 1f
    val sx = 1f / squash
    val sy = squash
    val bob = if (walk != null) -kotlin.math.abs(sin(walk)) * r * 0.22f else 0f
    val by = y + bob

    // Piedini (davanti al corpo solo quando non è sdraiato).
    if (!lying) {
        val step = if (walk != null) sin(walk) * r * 0.22f else 0f
        drawOval(outline, Offset(x - r * 0.62f, y + r * 0.72f - step), Size(r * 0.5f, r * 0.32f))
        drawOval(outline, Offset(x + r * 0.12f, y + r * 0.72f + step), Size(r * 0.5f, r * 0.32f))
    }

    val body = bodyPath(look.shape, x, by, r, sx, sy)
    drawPath(body, color)
    clipPath(body) {
        when (look.pattern) {
            1 -> POIS.forEach { drawCircle(c2, r * 0.15f, Offset(x + it.x * r, by + it.y * r)) }
            2 -> {
                var yy = by - r * 1.3f
                while (yy < by + r * 1.3f) {
                    drawRect(c2.copy(alpha = 0.85f), Offset(x - r * 1.4f, yy), Size(r * 2.8f, r * 0.17f))
                    yy += r * 0.42f
                }
            }
            3 -> drawOval(c2, Offset(x - r * 0.62f, by + r * 0.05f), Size(r * 1.24f, r * 1.1f))
        }
        // Ombra in basso a destra e riflesso in alto a sinistra: volume.
        drawOval(Color.Black.copy(alpha = 0.16f), Offset(x - r * 0.4f, by - r * 0.1f), Size(r * 2.2f, r * 2.2f))
        drawOval(Color.White.copy(alpha = 0.32f), Offset(x - r * 0.68f, by - r * 0.74f), Size(r * 0.5f, r * 0.3f))
    }
    drawPath(body, outline, style = Stroke(r * 0.09f))

    for (k in 0 until dirt.coerceAtMost(DIRT.size)) {
        drawCircle(Color(0x996B4A2B), r * 0.12f, Offset(x + DIRT[k].x * r, by + DIRT[k].y * r))
    }

    val ey = by + if (look.shape == 2) r * 0.14f else -r * 0.1f
    val ex = r * 0.36f
    val ink = Color(0xFF1B1B24)
    val e = when {
        expr == TExpr.SLEEP -> TExpr.SLEEP
        expr == TExpr.BLINK -> TExpr.BLINK
        expr == TExpr.TIRED || look.eyes == 2 -> TExpr.TIRED
        expr == TExpr.HAPPY || look.eyes == 1 -> TExpr.HAPPY
        else -> TExpr.NORMAL
    }
    val big = look.eyes == 3
    val er = r * (if (big) 0.29f else 0.24f)
    for (side in listOf(-1f, 1f)) {
        val c = Offset(x + side * ex, ey)
        when (e) {
            TExpr.SLEEP -> drawArc(ink, 20f, 140f, false, Offset(c.x - r * 0.18f, c.y - r * 0.12f), Size(r * 0.36f, r * 0.24f), style = Stroke(r * 0.09f, cap = StrokeCap.Round))
            TExpr.BLINK -> drawLine(ink, Offset(c.x - r * 0.17f, c.y), Offset(c.x + r * 0.17f, c.y), r * 0.09f, StrokeCap.Round)
            TExpr.HAPPY -> drawArc(ink, 200f, 140f, false, Offset(c.x - r * 0.18f, c.y - r * 0.08f), Size(r * 0.36f, r * 0.3f), style = Stroke(r * 0.09f, cap = StrokeCap.Round))
            TExpr.TIRED, TExpr.NORMAL -> {
                drawCircle(Color.White, er, c)
                drawCircle(ink, er * 0.5f, Offset(c.x + lookX * r * 0.09f, c.y + lookY * r * 0.08f))
                if (big) drawCircle(Color.White, er * 0.2f, Offset(c.x - er * 0.3f, c.y - er * 0.3f))
                // Palpebra a metà: occhi assonnati.
                if (e == TExpr.TIRED) drawArc(color, 180f, 180f, true, Offset(c.x - er * 1.1f, c.y - er * 1.1f), Size(er * 2.2f, er * 2.2f))
                drawCircle(outline, er, c, style = Stroke(r * 0.05f))
            }
        }
    }
    // Guance.
    drawOval(Color(0x66FF7A9A), Offset(x - r * 0.78f, ey + r * 0.2f), Size(r * 0.3f, r * 0.16f))
    drawOval(Color(0x66FF7A9A), Offset(x + r * 0.48f, ey + r * 0.2f), Size(r * 0.3f, r * 0.16f))

    val my = ey + r * 0.42f
    val sw = r * 0.09f
    when {
        expr == TExpr.SLEEP -> drawCircle(ink, r * 0.08f, Offset(x, my))
        mood > 0.6f -> drawArc(ink, 20f, 140f, false, Offset(x - r * 0.26f, my - r * 0.24f), Size(r * 0.52f, r * 0.34f), style = Stroke(sw, cap = StrokeCap.Round))
        mood < 0.3f -> drawArc(ink, 200f, 140f, false, Offset(x - r * 0.24f, my - r * 0.02f), Size(r * 0.48f, r * 0.3f), style = Stroke(sw, cap = StrokeCap.Round))
        else -> drawLine(ink, Offset(x - r * 0.18f, my), Offset(x + r * 0.18f, my), sw, StrokeCap.Round)
    }

    drawAccessory(look, x, by, r, ey, t)

    if (flies) {
        for (k in 0 until 2) {
            val a = t * (6f + k) + k * 3f
            drawCircle(Color(0xFF2A2A2A), r * 0.07f, Offset(x + cos(a) * r * 1.3f, by - r * 0.9f + sin(a * 1.4f) * r * 0.35f))
        }
    }
}

private fun DrawScope.drawAccessory(look: TondinoLook, x: Float, y: Float, r: Float, ey: Float, t: Float) {
    val top = headTop(look.shape, y, r)
    val c2 = look.second
    val ink = Color(0xFF1B1B24)
    when (look.accessory) {
        1 -> { // Cappello a bombetta con nastro
            drawOval(Color(0xFF2D2D3A), Offset(x - r * 0.72f, top - r * 0.12f), Size(r * 1.44f, r * 0.28f))
            drawRoundRect(Color(0xFF2D2D3A), Offset(x - r * 0.42f, top - r * 0.62f), Size(r * 0.84f, r * 0.58f), CornerRadius(r * 0.3f, r * 0.3f))
            drawRect(c2, Offset(x - r * 0.42f, top - r * 0.22f), Size(r * 0.84f, r * 0.12f))
        }
        2 -> { // Fiocco
            val cx = x + r * 0.45f
            val cy = top + r * 0.08f
            val p = Path().apply {
                moveTo(cx, cy)
                lineTo(cx - r * 0.42f, cy - r * 0.26f)
                lineTo(cx - r * 0.42f, cy + r * 0.26f)
                close()
                moveTo(cx, cy)
                lineTo(cx + r * 0.42f, cy - r * 0.26f)
                lineTo(cx + r * 0.42f, cy + r * 0.26f)
                close()
            }
            drawPath(p, c2)
            drawCircle(dark(c2), r * 0.11f, Offset(cx, cy))
        }
        3 -> { // Occhiali tondi
            val g = Color(0xFF2D2D3A)
            drawCircle(g, r * 0.3f, Offset(x - r * 0.36f, ey), style = Stroke(r * 0.08f))
            drawCircle(g, r * 0.3f, Offset(x + r * 0.36f, ey), style = Stroke(r * 0.08f))
            drawLine(g, Offset(x - r * 0.07f, ey), Offset(x + r * 0.07f, ey), r * 0.07f)
        }
        4 -> { // Baffi
            val m = ey + r * 0.3f
            drawArc(ink, 200f, 120f, false, Offset(x - r * 0.42f, m - r * 0.02f), Size(r * 0.42f, r * 0.24f), style = Stroke(r * 0.1f, cap = StrokeCap.Round))
            drawArc(ink, 220f, 120f, false, Offset(x, m - r * 0.02f), Size(r * 0.42f, r * 0.24f), style = Stroke(r * 0.1f, cap = StrokeCap.Round))
        }
        5 -> { // Cuffie
            drawArc(dark(c2, 0.8f), 180f, 180f, false, Offset(x - r * 0.95f, top - r * 0.1f), Size(r * 1.9f, r * 1.3f), style = Stroke(r * 0.14f))
            drawRoundRect(c2, Offset(x - r * 1.12f, ey - r * 0.3f), Size(r * 0.32f, r * 0.55f), CornerRadius(r * 0.12f, r * 0.12f))
            drawRoundRect(c2, Offset(x + r * 0.8f, ey - r * 0.3f), Size(r * 0.32f, r * 0.55f), CornerRadius(r * 0.12f, r * 0.12f))
        }
        6 -> { // Antenna che dondola
            val sway = sin(t * 3f) * r * 0.15f
            drawLine(Color(0xFF2D2D3A), Offset(x, top + r * 0.05f), Offset(x + sway, top - r * 0.55f), r * 0.07f, StrokeCap.Round)
            drawCircle(c2, r * 0.15f, Offset(x + sway, top - r * 0.6f))
        }
        7 -> { // Corona
            val p = Path().apply {
                moveTo(x - r * 0.45f, top + r * 0.05f)
                lineTo(x - r * 0.45f, top - r * 0.38f)
                lineTo(x - r * 0.22f, top - r * 0.15f)
                lineTo(x, top - r * 0.46f)
                lineTo(x + r * 0.22f, top - r * 0.15f)
                lineTo(x + r * 0.45f, top - r * 0.38f)
                lineTo(x + r * 0.45f, top + r * 0.05f)
                close()
            }
            drawPath(p, Color(0xFFFFC94A))
            drawCircle(Color(0xFFFF5C7A), r * 0.07f, Offset(x, top - r * 0.12f))
        }
    }
}
