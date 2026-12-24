package it.brm4t.desktopmode.presentation

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.max
import kotlin.math.min

/** Colore dello scudo (bolla sul kart e icona). */
internal val SHIELD_COL = Color(0xFF7DD3FC)

/**
 * Scritte sopra un riquadro di gioco (posizione, giro, tempo, minimappa, oggetto, carica della
 * derapata, messaggi) nei due stili ([KartGfx.newHud]), e il riquadro mappa + classifica dei 3
 * schermi. Staccato da KartRenderer: qui niente prospettiva, solo la misura del riquadro.
 */
internal class KartHud(private val art: KartArt) {
    /** Pista in coordinate 0..1 (si scala alla minimappa). */
    private val minimap = Path()
    /** Icone dell'oggetto: riusate a ogni fotogramma (niente Path nuovi). */
    private val icon = Path()
    /** Misura del riquadro che si sta disegnando. */
    private var vw = 1f
    private var vh = 1f

    init {
        val t = art.track
        for (i in 0 until t.size) {
            val mx = t.x[i] / t.world
            val my = t.y[i] / t.world
            if (i == 0) minimap.moveTo(mx, my) else minimap.lineTo(mx, my)
        }
        minimap.close()
    }

    /** Scritte del riquadro [vw]×[vh] (già traslato) per il kart [me]. */
    fun draw(
        scope: DrawScope, vw: Float, vh: Float, race: KartRace, k: Kart, me: Int, colors: List<Color>, accent: Color,
        measurer: TextMeasurer, split: Boolean, newHud: Boolean,
    ) = with(scope) {
        this@KartHud.vw = vw
        this@KartHud.vh = vh
        if (newHud) drawHudNew(race, k, me, colors, accent, measurer, split)
        else drawHud(race, k, me, colors, accent, measurer, split)
    }

    /** Testo misurato al momento (TextMeasurer tiene in memoria gli ultimi: niente ricomposizione). */
    private fun DrawScope.label(
        measurer: TextMeasurer, s: String, x: Float, y: Float, sizePx: Float, c: Color,
        bold: Boolean = false, alignRight: Boolean = false, center: Boolean = false,
    ) {
        val layout = measurer.measure(s, TextStyle(fontSize = (sizePx / density / fontScale).sp(), color = c, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal))
        val dx = when {
            alignRight -> layout.size.width.toFloat()
            center -> layout.size.width / 2f
            else -> 0f
        }
        drawText(layout, topLeft = Offset(x - dx, y))
    }

    /**
     * Testo grande col contorno scuro (scritte nuove): [fill] colore o sfumatura; [scale] e
     * [alpha] per le animazioni (si misura sempre alla stessa grandezza: la cache resta valida).
     * Ritorna la larghezza.
     */
    private fun DrawScope.bigText(
        measurer: TextMeasurer, s: String, x: Float, y: Float, sizePx: Float, fill: Brush, outline: Float,
        center: Boolean = false, scale: Float = 1f, alpha: Float = 1f, weight: FontWeight = FontWeight.ExtraBold,
    ): Float {
        val fs = (sizePx / density / fontScale).sp()
        val base = TextStyle(fontSize = fs, fontWeight = weight)
        val strokeL = measurer.measure(s, base.copy(color = Color.Black.copy(alpha = 0.6f), drawStyle = Stroke(outline, join = androidx.compose.ui.graphics.StrokeJoin.Round)))
        val fillL = measurer.measure(s, base.copy(brush = fill))
        val w = fillL.size.width.toFloat()
        val left = if (center) x - w / 2 else x
        withTransform({ scale(scale, scale, Offset(left + w / 2, y + fillL.size.height / 2f)) }) {
            drawText(strokeL, topLeft = Offset(left, y), alpha = alpha)
            drawText(fillL, topLeft = Offset(left, y), alpha = alpha)
        }
        return w
    }

    /**
     * Riquadro senza giocatore (3 schermi: il quarto): mappa grande con i kart e classifica.
     */
    fun drawMapPanel(scope: DrawScope, x0: Float, y0: Float, w: Float, h: Float, race: KartRace, colors: List<Color>, measurer: TextMeasurer) = with(scope) {
        translate(x0, y0) {
            clipRect(0f, 0f, w, h) {
                drawRect(Color(0xFF101116))
                val u = min(h / 720f, w / 1280f) * 1.1f
                val t = art.track
                val side = min(w * 0.5f, h * 0.84f)
                val ox = w * 0.05f
                val oy = (h - side) / 2
                withTransform({
                    translate(ox, oy)
                    scale(side, side, Offset.Zero)
                }) {
                    drawPath(minimap, Color.White.copy(alpha = 0.22f), style = Stroke(width = max(6f, t.width * side / t.world) / side))
                }
                race.karts.forEachIndexed { i, k ->
                    drawCircle(colors[i], 8f * u, Offset(ox + k.x / t.world * side, oy + k.y / t.world * side))
                }
                val lx = ox + side + w * 0.05f
                label(measurer, "Classifica", lx, h * 0.12f, 20f * u, Color(0xFF6F7480), bold = true)
                race.ranks().forEachIndexed { j, k ->
                    val i = race.karts.indexOf(k)
                    val yy = h * 0.12f + (44f + j * 48f) * u
                    drawRoundRect(colors[i], Offset(lx, yy + 4f * u), Size(6f * u, 28f * u), CornerRadius(3f * u))
                    label(measurer, "${j + 1}°  ${k.name}", lx + 16f * u, yy, 24f * u, Color(0xFFE8EAEE), bold = true)
                    val info = if (k.done) KartGame.formatTime(k.finish) else "giro ${k.lap.coerceIn(1, race.laps)}/${race.laps}"
                    label(measurer, info, w - 24f * u, yy + 4f * u, 18f * u, Color(0xFFA3A8B3), alignRight = true)
                }
            }
        }
    }

    private fun DrawScope.drawHud(race: KartRace, k: Kart, me: Int, colors: List<Color>, accent: Color, measurer: TextMeasurer, split: Boolean) {
        val u = min(vh / 720f, vw / 1280f) * 1.1f
        fun txt(s: String, x: Float, y: Float, sizePx: Float, c: Color, bold: Boolean = false, alignRight: Boolean = false, center: Boolean = false) =
            label(measurer, s, x, y, sizePx, c, bold, alignRight, center)
        // Schermo diviso: di chi è il riquadro, sotto la posizione.
        if (split) txt(k.name, 18f * u, 98f * u, 18f * u, colors[me], bold = true)
        val glass = Color(0xB80E0F14)
        val line = Color.White.copy(alpha = 0.12f)
        // Posizione, giro, tempo.
        drawRoundRect(glass, Offset(14f * u, 14f * u), Size(210f * u, 78f * u), CornerRadius(14f * u))
        drawRoundRect(line, Offset(14f * u, 14f * u), Size(210f * u, 78f * u), CornerRadius(14f * u), style = Stroke(1f))
        val pos = race.ranks().indexOf(k) + 1
        txt("$pos°", 26f * u, 18f * u, 46f * u, colors[me], bold = true)
        txt("/ ${race.karts.size}", 86f * u, 46f * u, 18f * u, Color(0xFFA3A8B3))
        txt("giro ${k.lap.coerceIn(1, race.laps)}/${race.laps}", 212f * u, 24f * u, 17f * u, Color(0xFFE8EAEE), bold = true, alignRight = true)
        txt(KartGame.formatTime(if (k.done) k.finish else max(0f, race.time)), 212f * u, 52f * u, 17f * u, Color(0xFFA3A8B3), alignRight = true)
        // Minimappa.
        val ms = 150f * u
        val mx = vw - ms - 14f * u
        val my = 14f * u
        drawRoundRect(glass, Offset(mx, my), Size(ms, ms), CornerRadius(14f * u))
        val inner = ms * 0.84f
        val ox = mx + (ms - inner) / 2
        val oy = my + (ms - inner) / 2
        withTransform({
            translate(ox, oy)
            scale(inner, inner, Offset.Zero)
        }) {
            drawPath(minimap, Color.White.copy(alpha = 0.25f), style = Stroke(width = max(3f, art.track.width * inner / art.track.world) / inner))
        }
        race.karts.forEachIndexed { i, o ->
            drawCircle(colors[i], (if (i == me) 5f else 4f) * u, Offset(ox + o.x / art.track.world * inner, oy + o.y / art.track.world * inner))
        }
        drawItemBox(k, me, colors, accent, u, glass, line)
        drawDriftBar(k, accent, u, rounded = false)
        // Conto alla rovescia e arrivo.
        if (race.phase == KartRace.Phase.COUNTDOWN || race.time < 0.8f) {
            val s = if (race.time < 0f) "${(-race.time).toInt() + 1}" else "Via!"
            txt(s, vw / 2, vh * 0.3f, 110f * u, Color.White, bold = true, center = true)
        }
        drawRaceMessages(race, k, me, colors, accent, measurer, u, glass)
    }

    /** Oggetto in mano: casella in alto al centro. */
    private fun DrawScope.drawItemBox(k: Kart, me: Int, colors: List<Color>, accent: Color, u: Float, glass: Color, line: Color) {
        val box = 64f * u
        val bx = vw / 2 - box / 2
        val by = 14f * u
        drawRoundRect(glass, Offset(bx, by), Size(box, box), CornerRadius(14f * u))
        drawRoundRect(if (k.item == KartItem.NONE) line else accent, Offset(bx, by), Size(box, box), CornerRadius(14f * u), style = Stroke(2f * u))
        val c = Offset(bx + box / 2, by + box / 2)
        when (k.item) {
            KartItem.BOOST -> for (o in CHEVRONS) {
                icon.reset()
                icon.moveTo(c.x - 10f * u, c.y + (o + 8f) * u)
                icon.lineTo(c.x, c.y + (o - 2f) * u)
                icon.lineTo(c.x + 10f * u, c.y + (o + 8f) * u)
                drawPath(icon, Color(0xFFFFCF5A), style = Stroke(5f * u, cap = StrokeCap.Round))
            }
            KartItem.BALL -> {
                drawCircle(colors[me], 16f * u, c)
                drawCircle(Color.White.copy(alpha = 0.7f), 5f * u, c + Offset(-5f * u, -5f * u))
            }
            KartItem.SHIELD -> {
                drawCircle(SHIELD_COL.copy(alpha = 0.25f), 18f * u, c)
                drawCircle(SHIELD_COL, 18f * u, c, style = Stroke(3f * u))
                drawCircle(Color.White.copy(alpha = 0.6f), 4f * u, c + Offset(-7f * u, -7f * u))
            }
            KartItem.OIL -> {
                // Goccia: punta in alto e pancia in basso.
                icon.reset()
                icon.moveTo(c.x, c.y - 18f * u)
                icon.cubicTo(c.x + 4f * u, c.y - 8f * u, c.x + 13f * u, c.y, c.x + 13f * u, c.y + 6f * u)
                icon.cubicTo(c.x + 13f * u, c.y + 20f * u, c.x - 13f * u, c.y + 20f * u, c.x - 13f * u, c.y + 6f * u)
                icon.cubicTo(c.x - 13f * u, c.y, c.x - 4f * u, c.y - 8f * u, c.x, c.y - 18f * u)
                icon.close()
                drawPath(icon, Color(0xFF1A1826))
                drawPath(icon, Color(0xFF8D84C8), style = Stroke(2f * u))
                drawCircle(Color.White.copy(alpha = 0.5f), 3f * u, c + Offset(-5f * u, 6f * u))
            }
            KartItem.NONE -> Unit
        }
    }

    /** Carica della derapata: i segni sono i livelli (micro turbo, turbo); piena = turbo pieno. */
    private fun DrawScope.drawDriftBar(k: Kart, accent: Color, u: Float, rounded: Boolean) {
        if (!k.drifting) return
        val lv = KartRace.DRIFT_LEVELS
        val full = lv.last()
        val f = (k.driftT / full).coerceAtMost(1f)
        val bw = 180f * u
        val bx = vw / 2 - bw / 2
        val by = vh - 28f * u
        val c = when (KartRace.driftLevel(k.driftT)) {
            0 -> Color.White
            1 -> Color(0xFFFFCF5A)
            2 -> androidx.compose.ui.graphics.lerp(Color(0xFFFFCF5A), accent, 0.5f)
            else -> accent
        }
        if (rounded) {
            drawRoundRect(Color(0xB80E0F14), Offset(bx - 4f * u, by - 4f * u), Size(bw + 8f * u, 14f * u), CornerRadius(7f * u))
            drawRoundRect(c, Offset(bx, by), Size(bw * f, 6f * u), CornerRadius(3f * u))
        } else {
            drawRect(Color.White.copy(alpha = 0.12f), Offset(bx, by), Size(bw, 6f * u))
            drawRect(c, Offset(bx, by), Size(bw * f, 6f * u))
        }
        // Segni dei livelli (tutti tranne l'ultimo, che è la fine della barra).
        for (j in 0 until lv.size - 1) {
            val mark = bx + bw * lv[j] / full
            drawRect(Color.White.copy(alpha = 0.6f), Offset(mark - 1f * u, by - 3f * u), Size(2f * u, 12f * u))
        }
    }

    /** Giro appena chiuso, "Ultimo giro!", contromano, partenza, arrivo (uguali nei due stili di scritte). */
    private fun DrawScope.drawRaceMessages(race: KartRace, k: Kart, me: Int, colors: List<Color>, accent: Color, measurer: TextMeasurer, u: Float, glass: Color) {
        fun txt(s: String, x: Float, y: Float, sizePx: Float, c: Color, bold: Boolean = false, center: Boolean = false) =
            label(measurer, s, x, y, sizePx, c, bold, false, center)
        val sinceLap = race.time - k.lapStart
        if (!k.done && k.maxLap >= 2 && k.lap == k.maxLap && sinceLap in 0f..2.5f) {
            val last = k.lap == race.laps
            txt(if (last) "Ultimo giro!" else "Giro ${k.lap}", vw / 2, vh * 0.2f, 54f * u, if (last) accent else Color.White, bold = true, center = true)
            if (k.lastLap > 0f) {
                val best = k.lastLap <= k.bestLap + 0.001f && race.laps > 1 && k.maxLap > 2
                txt(KartGame.formatTime(k.lastLap) + if (best) "  ·  giro migliore" else "", vw / 2, vh * 0.2f + 64f * u, 20f * u, Color(0xFFD7DAE0), center = true)
            }
        }
        if (k.wrongT > 1f) {
            txt("Contromano!", vw / 2, vh * 0.42f, 48f * u, Color(0xFFF87171), bold = true, center = true)
        }
        // Esito della partenza, appena dopo il via (sotto il "VIA!").
        if (k.start != 0 && race.time in 0f..1.6f) {
            val rocket = k.start > 0
            txt(if (rocket) "Partenza a razzo!" else "Troppo presto!", vw / 2, vh * 0.46f, 34f * u, if (rocket) accent else Color(0xFFF87171), bold = true, center = true)
        }
        if (k.done) {
            val place = race.finishOrder.indexOf(k) + 1
            drawRoundRect(glass, Offset(vw / 2 - 180f * u, vh * 0.26f), Size(360f * u, 110f * u), CornerRadius(18f * u))
            txt("$place° posto", vw / 2, vh * 0.26f + 10f * u, 46f * u, colors[me], bold = true, center = true)
            txt(KartGame.formatTime(k.finish), vw / 2, vh * 0.26f + 70f * u, 18f * u, Color(0xFFA3A8B3), center = true)
        }
    }

    /**
     * Scritte nuove: posizione grande col contorno e sfumata nel colore del kart, giro e tempo in
     * una pillola di vetro, minimappa in basso a sinistra con la pista bordata, 3-2-1-VIA! che pulsa.
     */
    private fun DrawScope.drawHudNew(race: KartRace, k: Kart, me: Int, colors: List<Color>, accent: Color, measurer: TextMeasurer, split: Boolean) {
        val u = min(vh / 720f, vw / 1280f) * 1.1f
        val glass = Color(0xA60E0F14)
        val line = Color.White.copy(alpha = 0.14f)
        val pos = race.ranks().indexOf(k) + 1
        val grad = Brush.verticalGradient(listOf(Color.White, colors[me]))
        val pw = bigText(measurer, "$pos", 22f * u, 6f * u, 84f * u, grad, 9f * u)
        bigText(measurer, "°", 24f * u + pw, 12f * u, 30f * u, WHITE, 6f * u, weight = FontWeight.Bold)
        label(measurer, "/ ${race.karts.size}", 28f * u + pw, 62f * u, 18f * u, Color(0xFFD5D8DE), bold = true)
        if (split) label(measurer, k.name, 26f * u, 108f * u, 18f * u, colors[me], bold = true)
        // Giro e tempo.
        val gw = 190f * u
        val gx = vw - gw - 16f * u
        drawRoundRect(glass, Offset(gx, 16f * u), Size(gw, 60f * u), CornerRadius(30f * u))
        drawRoundRect(line, Offset(gx, 16f * u), Size(gw, 60f * u), CornerRadius(30f * u), style = Stroke(1f))
        label(measurer, "GIRO", gx + 22f * u, 22f * u, 12f * u, Color(0xFFA3A8B3), bold = true)
        label(measurer, "${k.lap.coerceIn(1, race.laps)}/${race.laps}", gx + 22f * u, 36f * u, 24f * u, Color.White, bold = true)
        label(measurer, KartGame.formatTime(if (k.done) k.finish else max(0f, race.time)), gx + gw - 20f * u, 34f * u, 18f * u, Color(0xFFE8EAEE), bold = true, alignRight = true)
        // Minimappa in basso a sinistra.
        val ms = 150f * u
        val mx = 16f * u
        val my = vh - ms - 16f * u
        drawRoundRect(glass, Offset(mx, my), Size(ms, ms), CornerRadius(18f * u))
        val inner = ms * 0.84f
        val ox = mx + (ms - inner) / 2
        val oy = my + (ms - inner) / 2
        val tw = max(3f, art.track.width * inner / art.track.world)
        withTransform({
            translate(ox, oy)
            scale(inner, inner, Offset.Zero)
        }) {
            drawPath(minimap, Color.Black.copy(alpha = 0.5f), style = Stroke(width = (tw + 4f) / inner))
            drawPath(minimap, Color.White.copy(alpha = 0.85f), style = Stroke(width = tw / inner))
        }
        for (i in race.karts.indices.reversed()) {
            val o = race.karts[i]
            val c = Offset(ox + o.x / art.track.world * inner, oy + o.y / art.track.world * inner)
            drawCircle(Color.White, (if (i == me) 7f else 6f) * u, c)
            drawCircle(colors[i], (if (i == me) 5f else 4.2f) * u, c)
        }
        drawItemBox(k, me, colors, accent, u, glass, line)
        drawDriftBar(k, accent, u, rounded = true)
        // 3-2-1 che pulsa, poi VIA! che cresce e svanisce.
        if (race.phase == KartRace.Phase.COUNTDOWN || race.time < 0.8f) {
            val go = race.time >= 0f
            val s = if (go) "VIA!" else "${(-race.time).toInt() + 1}"
            val fr = if (go) race.time / 0.8f else 1f - ((-race.time) % 1f)
            val sc = if (go) 1f + fr * 0.5f else 1.5f - min(1f, fr * 4f) * 0.5f
            val fill = if (go) Brush.verticalGradient(listOf(Color.White, accent)) else COUNTDOWN_FILL
            bigText(measurer, s, vw / 2, vh * 0.28f, 110f * u, fill, 12f * u, center = true, scale = sc, alpha = if (go) (1f - fr).coerceIn(0f, 1f) else 1f, weight = FontWeight.Black)
        }
        drawRaceMessages(race, k, me, colors, accent, measurer, u, glass)
    }

    private companion object {
        /** Frecce dell'icona Turbo (scarto verticale). */
        val CHEVRONS = floatArrayOf(-8f, 6f)
        val WHITE = androidx.compose.ui.graphics.SolidColor(Color.White)
        val COUNTDOWN_FILL = Brush.verticalGradient(listOf(Color.White, Color(0xFFD5D8DE)))
    }
}

private fun Float.sp() = androidx.compose.ui.unit.TextUnit(this, androidx.compose.ui.unit.TextUnitType.Sp)
