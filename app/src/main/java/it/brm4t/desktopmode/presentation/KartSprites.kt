package it.brm4t.desktopmode.presentation

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Colore [c] schiarito o scurito di [k] (alfa invariato). */
internal fun shadeColor(c: Int, k: Float): Int {
    val a = (c ushr 24) and 0xFF
    val r = (((c shr 16) and 0xFF) * k).toInt().coerceIn(0, 255)
    val g = (((c shr 8) and 0xFF) * k).toInt().coerceIn(0, 255)
    val b = ((c and 0xFF) * k).toInt().coerceIn(0, 255)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

private fun withAlpha(c: Int, a: Float): Int = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or (c and 0xFFFFFF)

/**
 * Pista dipinta col tema (prato tagliato a strisce, ghiaia, cordoli a blocchi, bordo bianco,
 * asfalto con grana e traiettoria consumata, griglia di partenza, frecce turbo luminose).
 * Lenta (qualche decimo di secondo): fuori dal thread principale.
 */
internal fun paintThemedTrack(track: KartTrack, th: KartTheme, accent: Int): Bitmap {
    val tex = KartArt.TEX
    val w = track.world
    val k = tex / w
    val bmp = Bitmap.createBitmap(tex, tex, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.scale(k, k)
    val p = Paint()
    p.color = th.grassA
    c.drawRect(0f, 0f, w, w, p)
    // Prato tagliato: strisce larghe di traverso.
    c.save()
    c.translate(w / 2, w / 2)
    c.rotate(34f)
    p.color = th.grassB
    var sx = -w
    while (sx < w) {
        c.drawRect(sx, -w, sx + 120f, w, p)
        sx += 240f
    }
    c.restore()
    val rnd = Random(9)
    val light = Paint().apply { color = android.graphics.Color.argb(9, 255, 255, 255) }
    val dark = Paint().apply { color = android.graphics.Color.argb(18, 0, 0, 0) }
    repeat(26000) {
        val z = 2f + rnd.nextFloat() * 5f
        val x = rnd.nextFloat() * w
        val y = rnd.nextFloat() * w
        c.drawRect(x, y, x + z, y + z, if (rnd.nextBoolean()) light else dark)
    }
    val path = Path()
    for (i in 0 until track.size) if (i == 0) path.moveTo(track.x[i], track.y[i]) else path.lineTo(track.x[i], track.y[i])
    path.close()
    val s = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    val tw = track.width
    // Ghiaia con i sassolini.
    s.color = th.gravel; s.strokeWidth = tw + 96f; c.drawPath(path, s)
    val gl = Paint().apply { color = android.graphics.Color.argb(31, 255, 255, 255) }
    val gd = Paint().apply { color = android.graphics.Color.argb(51, 0, 0, 0) }
    for (i in 0 until track.size) repeat(12) {
        val o = (rnd.nextFloat() - 0.5f) * (tw + 92f)
        if (abs(o) >= tw / 2 + 14f) {
            val t = (rnd.nextFloat() - 0.5f) * 8f
            val x = track.x[i] + track.nx[i] * o + track.tx[i] * t
            val y = track.y[i] + track.ny[i] * o + track.ty[i] * t
            c.drawRect(x, y, x + 3f, y + 3f, if (rnd.nextBoolean()) gl else gd)
        }
    }
    // Cordoli a blocchi.
    s.color = th.kerbB; s.strokeWidth = tw + 26f; c.drawPath(path, s)
    s.strokeCap = Paint.Cap.BUTT
    s.color = if (th.kerbA == 0) accent else th.kerbA
    s.pathEffect = DashPathEffect(floatArrayOf(22f, 22f), 0f); c.drawPath(path, s)
    s.pathEffect = null
    s.strokeCap = Paint.Cap.ROUND
    // Asfalto su un foglio a parte: grana e traiettoria restano dentro la strada (SRC_ATOP).
    val layer = Bitmap.createBitmap(tex, tex, Bitmap.Config.ARGB_8888)
    val a = Canvas(layer)
    a.scale(k, k)
    s.color = th.edge; s.strokeWidth = tw; a.drawPath(path, s)
    s.color = th.asphalt; s.strokeWidth = tw - 12f; a.drawPath(path, s)
    val atop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    s.xfermode = atop
    s.color = android.graphics.Color.argb(41, 0, 0, 0); s.strokeWidth = tw * 0.42f; a.drawPath(path, s)
    val al = Paint().apply { color = android.graphics.Color.argb(18, 255, 255, 255); xfermode = atop }
    val ad = Paint().apply { color = android.graphics.Color.argb(41, 0, 0, 0); xfermode = atop }
    for (i in 0 until track.size) repeat(30) {
        val o = (rnd.nextFloat() - 0.5f) * tw
        val t = (rnd.nextFloat() - 0.5f) * 8f
        val z = 2f + rnd.nextFloat() * 3f
        val x = track.x[i] + track.nx[i] * o + track.tx[i] * t
        val y = track.y[i] + track.ny[i] * o + track.ty[i] * t
        a.drawRect(x, y, x + z, y + z, if (rnd.nextFloat() < 0.45f) al else ad)
    }
    s.color = android.graphics.Color.argb(33, 255, 255, 255); s.strokeWidth = 3f
    s.pathEffect = DashPathEffect(floatArrayOf(40f, 60f), 0f); a.drawPath(path, s)
    s.pathEffect = null
    s.xfermode = null
    c.save()
    c.scale(1 / k, 1 / k)
    c.drawBitmap(layer, 0f, 0f, null)
    c.restore()
    layer.recycle()
    // Caselle della griglia di partenza (le stesse posizioni di KartRace).
    val grid = Paint().apply { color = android.graphics.Color.argb(140, 255, 255, 255) }
    for (i in 0 until 4) {
        val j = track.wrap(track.size - 6 - (i / 2) * 6)
        val side = (if (i % 2 == 1) 1f else -1f) * tw * 0.2f
        c.save()
        c.translate(track.x[j] + track.nx[j] * side - track.tx[j] * 14f, track.y[j] + track.ny[j] * side - track.ty[j] * 14f)
        c.rotate(Math.toDegrees(atan2(track.ty[j], track.tx[j]).toDouble()).toFloat())
        c.drawRect(0f, -16f, 3f, 16f, grid)
        c.drawRect(0f, -16f, 18f, -13f, grid)
        c.drawRect(0f, 13f, 18f, 16f, grid)
        c.restore()
    }
    paintFinishAndTurbo(c, track, accent, glow = true)
    return bmp
}

/** Traguardo a scacchi e frecce turbo (comuni ai due stili). */
internal fun paintFinishAndTurbo(c: Canvas, track: KartTrack, accent: Int, glow: Boolean) {
    val tw = track.width
    val p = Paint()
    c.save()
    c.translate(track.x[0], track.y[0])
    c.rotate(Math.toDegrees(atan2(track.ny[0], track.nx[0]).toDouble()).toFloat())
    var i = -tw / 2
    var col = 0
    while (i < tw / 2) {
        for (j in 0..1) {
            p.color = if ((col + j) and 1 == 1) 0xFFFFFFFF.toInt() else 0xFF111111.toInt()
            c.drawRect(i, -13f + j * 13f, i + 13f, j * 13f, p)
        }
        i += 13f
        col++
    }
    c.restore()
    p.isAntiAlias = true
    p.color = accent
    if (glow) p.setShadowLayer(10f, 0f, 0f, accent)
    for (ti in track.turboIdx) {
        c.save()
        c.translate(track.x[ti], track.y[ti])
        c.rotate(Math.toDegrees(atan2(track.ty[ti], track.tx[ti]).toDouble()).toFloat())
        for (k in 0 until 3) {
            val o = k * 22f
            val chevron = Path().apply {
                moveTo(-30f + o, -26f); lineTo(-14f + o, 0f); lineTo(-30f + o, 26f)
                lineTo(-40f + o, 26f); lineTo(-24f + o, 0f); lineTo(-40f + o, -26f); close()
            }
            c.drawPath(chevron, p)
        }
        c.restore()
    }
}

/**
 * Immagini del bordo pista preparate una volta (una sola chiamata di disegno per oggetto, con
 * le mipmap: da lontano non sfarfallano). Ogni immagine ha la misura nel mondo ([w], [h]) e la
 * linea del terreno a [ground] unità dal basso (sotto c'è l'ombra).
 */
class PropAtlas(val bmp: Bitmap, val src: Array<Rect>, val w: FloatArray, val h: FloatArray, val ground: FloatArray) {
    companion object {
        // Indici delle immagini.
        const val VEG = 0 // 0..3: vegetazione del tema
        const val TYRE = 4 // 4..5
        const val BOARD = 6 // 6..7
        const val LAMP = 8
        const val STAND = 9
        const val GLOW = 10
        const val FLAME = 11
        private const val COUNT = 12
        /** Pixel per unità del mondo. */
        private const val PX = 2.5f

        // Sincronizzata: il pennello [fill] è condiviso e due preparazioni possono sovrapporsi (cambi rapidi di stile).
        @Synchronized
        fun build(th: KartTheme, accent: Int): PropAtlas {
            // Misure nel mondo: larghezza, altezza, linea del terreno dal basso.
            val dims = Array(COUNT) { floatArrayOf(80f, 120f, 8f) }
            for (v in 0 until 4) dims[VEG + v] = when (th.veg[v]) {
                KartTheme.Veg.TREE -> floatArrayOf(84f, 118f, 8f)
                KartTheme.Veg.PINE, KartTheme.Veg.SNOW_PINE -> floatArrayOf(70f, 112f, 8f)
                KartTheme.Veg.ROCK -> floatArrayOf(64f, 34f, 6f)
                KartTheme.Veg.CACTUS -> floatArrayOf(56f, 104f, 8f)
                KartTheme.Veg.BUSH -> floatArrayOf(60f, 34f, 6f)
            }
            dims[TYRE] = floatArrayOf(32f, 42f, 6f); dims[TYRE + 1] = dims[TYRE].clone()
            dims[BOARD] = floatArrayOf(116f, 84f, 4f); dims[BOARD + 1] = dims[BOARD].clone()
            dims[LAMP] = floatArrayOf(84f, 140f, 2f)
            dims[STAND] = floatArrayOf(316f, 96f, 6f)
            dims[GLOW] = floatArrayOf(64f, 64f, 0f)
            dims[FLAME] = floatArrayOf(32f, 32f, 0f)
            val src = Array(COUNT) { Rect() }
            var x = 0
            var hMax = 0
            for (i in 0 until COUNT) {
                val pw = (dims[i][0] * PX).toInt() + 4
                val ph = (dims[i][1] * PX).toInt() + 4
                src[i].set(x + 2, 2, x + pw - 2, ph - 2)
                x += pw
                hMax = max(hMax, ph)
            }
            val bmp = Bitmap.createBitmap(x, hMax, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            for (i in 0 until COUNT) {
                c.save()
                val r = src[i]
                // Origine: piede dell'oggetto (centro, sulla linea del terreno); y verso l'alto negativa.
                c.translate(r.left + r.width() / 2f, r.bottom - dims[i][2] * PX)
                c.scale(PX, PX)
                when (i) {
                    in VEG until VEG + 4 -> veg(c, th, th.veg[i - VEG], i - VEG)
                    TYRE, TYRE + 1 -> tyres(c, th, accent, i - TYRE)
                    BOARD, BOARD + 1 -> board(c, th, accent, i - BOARD)
                    LAMP -> lamp(c, th)
                    STAND -> stand(c, th, accent)
                    GLOW -> glow(c, 32f, intArrayOf(0xFFFFD69A.toInt(), 0x66FFC070, 0x00FFB060))
                    FLAME -> glow(c, 16f, intArrayOf(0xFFFFF4D6.toInt(), 0xCCFFB040.toInt(), 0x00FF5A14))
                }
                c.restore()
            }
            bmp.setHasMipMap(true)
            bmp.prepareToDraw()
            return PropAtlas(bmp, src, FloatArray(COUNT) { dims[it][0] }, FloatArray(COUNT) { dims[it][1] }, FloatArray(COUNT) { dims[it][2] })
        }

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

        private fun shadow(c: Canvas, th: KartTheme, rx: Float, ry: Float, dx: Float = 6f) {
            fill.shader = null
            fill.color = withAlpha(0xFF000000.toInt(), th.shadow * 0.7f)
            fill.maskFilter = BlurMaskFilter(2f, BlurMaskFilter.Blur.NORMAL)
            c.drawOval(dx - rx, -ry, dx + rx, ry, fill)
            fill.maskFilter = null
        }

        private fun circle(c: Canvas, color: Int, x: Float, y: Float, r: Float) {
            fill.color = color
            c.drawCircle(x, y, r, fill)
        }

        private fun veg(c: Canvas, th: KartTheme, kind: KartTheme.Veg, v: Int) {
            when (kind) {
                KartTheme.Veg.TREE -> {
                    shadow(c, th, 30f, 7f)
                    fill.color = th.trunk
                    c.drawRect(-3.5f, -44f, 3.5f, 0f, fill)
                    if (v % 2 == 0) {
                        // Tondo, chioma a tre toni (luce da sinistra in alto).
                        circle(c, th.leaf[0], 0f, -64f, 32f)
                        circle(c, th.leaf[1], -7f, -72f, 24f)
                        circle(c, th.leaf[2], -12f, -81f, 12f)
                    } else {
                        // Più alto e stretto (ovale).
                        fill.color = th.leaf[0]; c.drawOval(-26f, -108f, 26f, -34f, fill)
                        fill.color = th.leaf[1]; c.drawOval(-22f, -106f, 14f, -46f, fill)
                        fill.color = th.leaf[2]; c.drawOval(-16f, -102f, 2f, -72f, fill)
                    }
                }
                KartTheme.Veg.PINE, KartTheme.Veg.SNOW_PINE -> {
                    shadow(c, th, 26f, 6f)
                    fill.color = th.trunk
                    c.drawRect(-3f, -16f, 3f, 0f, fill)
                    for (j in 0 until 3) {
                        val bw = 30f - j * 7f
                        val by = -12f - j * 24f
                        val ty = by - 40f
                        fill.color = th.leaf[3]
                        c.drawPath(Path().apply { moveTo(0f, ty); lineTo(bw, by); lineTo(0f, by); close() }, fill)
                        fill.color = th.leaf[4]
                        c.drawPath(Path().apply { moveTo(0f, ty); lineTo(-bw, by); lineTo(0f, by); close() }, fill)
                        if (kind == KartTheme.Veg.SNOW_PINE) {
                            fill.color = 0xFFF4F8FC.toInt()
                            c.drawPath(Path().apply { moveTo(0f, ty); lineTo(bw * 0.45f, ty + 18f); lineTo(0f, ty + 14f); lineTo(-bw * 0.45f, ty + 18f); close() }, fill)
                        }
                    }
                }
                KartTheme.Veg.ROCK -> {
                    shadow(c, th, 22f, 5f, 3f)
                    val path = Path()
                    for (i in 0..6) {
                        val a = PI.toFloat() + i / 6f * PI.toFloat()
                        val r = 18f + 5f * sin(i * 2.3f + v * 1.7f)
                        val x = cos(a) * r * 1.2f
                        val y = -2f + sin(a) * r
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    path.close()
                    fill.color = th.rock; c.drawPath(path, fill)
                    fill.color = shadeColor(th.rock, 1.3f); c.drawOval(-12f, -17f, 0f, -10f, fill)
                    fill.color = shadeColor(th.rock, 0.75f); c.drawOval(4f, -9f, 18f, -2f, fill)
                }
                KartTheme.Veg.CACTUS -> {
                    shadow(c, th, 18f, 5f)
                    fill.color = th.leaf[0]
                    c.drawRoundRect(RectF(-7f, -90f, 7f, 0f), 7f, 7f, fill)
                    val armL = if (v % 2 == 0) -50f else -60f
                    c.drawRoundRect(RectF(-24f, armL - 24f, -14f, armL + 6f), 5f, 5f, fill)
                    c.drawRoundRect(RectF(-24f, armL, -5f, armL + 9f), 4f, 4f, fill)
                    c.drawRoundRect(RectF(14f, armL - 4f, 24f, armL + 22f), 5f, 5f, fill)
                    c.drawRoundRect(RectF(5f, armL + 14f, 24f, armL + 23f), 4f, 4f, fill)
                    fill.color = th.leaf[2]
                    c.drawRoundRect(RectF(-4f, -86f, -1f, -4f), 2f, 2f, fill)
                }
                KartTheme.Veg.BUSH -> {
                    shadow(c, th, 24f, 5f, 2f)
                    circle(c, th.leaf[3], -12f, -9f, 11f)
                    circle(c, th.leaf[4], 8f, -10f, 12f)
                    circle(c, th.leaf[3], 0f, -16f, 11f)
                    circle(c, shadeColor(th.leaf[4], 1.2f), -4f, -20f, 5f)
                }
            }
        }

        private fun tyres(c: Canvas, th: KartTheme, accent: Int, v: Int) {
            shadow(c, th, 14f, 4f, 3f)
            for (j in 0 until 3) {
                val cy = -(j * 9f + 5f)
                fill.color = 0xFF2A2B31.toInt()
                c.drawRoundRect(RectF(-12f, cy - 5f, 12f, cy + 5f), 4f, 4f, fill)
                fill.color = if ((j + v) % 2 == 1) (if (th.kerbA == 0) accent else th.kerbA) else 0xFFE8E8E8.toInt()
                c.drawRect(-11f, cy - 1f, 11f, cy + 1f, fill)
            }
            fill.color = 0xFF44464F.toInt(); c.drawOval(-12f, -33f, 12f, -26f, fill)
            fill.color = 0xFF16171B.toInt(); c.drawOval(-6f, -31f, 6f, -28f, fill)
        }

        private fun board(c: Canvas, th: KartTheme, accent: Int, v: Int) {
            fill.color = 0xFF2B2D33.toInt()
            c.drawRect(-44f, -62f, -40f, 0f, fill)
            c.drawRect(40f, -62f, 44f, 0f, fill)
            val r = RectF(-54f, -72f, 54f, -38f)
            if (th.lamps > 0f) {
                fill.color = withAlpha(accent, 0.35f * th.lamps)
                fill.maskFilter = BlurMaskFilter(8f, BlurMaskFilter.Blur.NORMAL)
                c.drawRoundRect(RectF(r.left - 4f, r.top - 4f, r.right + 4f, r.bottom + 4f), 6f, 6f, fill)
                fill.maskFilter = null
            }
            fill.color = th.board; c.drawRoundRect(r, 3f, 3f, fill)
            val st = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = accent }
            c.drawRoundRect(r, 3f, 3f, st)
            val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent; textSize = 20f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textAlign = Paint.Align.CENTER
            }
            c.drawText(if (v == 0) "CURVA" else "FDC", 0f, -48f, tp)
        }

        private fun lamp(c: Canvas, th: KartTheme) {
            fill.color = 0xFF2B2D33.toInt()
            c.drawRect(-1.8f, -102f, 1.8f, 0f, fill)
            c.drawRect(-1.8f, -104f, 14f, -100f, fill)
            fill.color = 0xFF3A3C44.toInt()
            c.drawRoundRect(RectF(4f, -108f, 22f, -101f), 2f, 2f, fill)
            if (th.lamps > 0f) {
                fill.shader = RadialGradient(13f, -100f, 26f, withAlpha(0xFFFFD69A.toInt(), 0.55f * th.lamps), 0x00FFD69A, Shader.TileMode.CLAMP)
                c.drawCircle(13f, -100f, 26f, fill)
                fill.shader = null
                fill.color = 0xFFFFF4DC.toInt()
                c.drawRect(5f, -101.5f, 21f, -99.5f, fill)
            }
        }

        private fun stand(c: Canvas, th: KartTheme, accent: Int) {
            shadow(c, th, 160f, 8f, 0f)
            val w = 300f
            val h = 72f
            fill.shader = LinearGradient(0f, -h, 0f, 0f, shadeColor(th.stand, 1.1f), shadeColor(th.stand, 0.8f), Shader.TileMode.CLAMP)
            c.drawRect(-w / 2, -h, w / 2, 0f, fill)
            fill.shader = null
            fill.color = android.graphics.Color.argb(64, 0, 0, 0)
            for (r in 1 until 5) c.drawRect(-w / 2, -h + r * h / 5, w / 2, -h + r * h / 5 + 2f, fill)
            val rnd = Random(3)
            val cols = intArrayOf(0xFFFF6B6B.toInt(), 0xFFFFD166.toInt(), 0xFF6EA8FE.toInt(), 0xFF4ADE80.toInt(), 0xFFF472B6.toInt(), 0xFFFFFFFF.toInt())
            repeat(220) {
                fill.color = cols[rnd.nextInt(cols.size)]
                val x = -w / 2 + 3f + rnd.nextFloat() * (w - 6f)
                val y = -h + 4f + rnd.nextFloat() * (h - 12f)
                c.drawRect(x, y, x + 3f, y + 4f, fill)
            }
            fill.color = accent
            c.drawRect(-w / 2 - 6f, -h - 12f, w / 2 + 6f, -h - 4f, fill)
            fill.color = 0xFF2B2D33.toInt()
            c.drawRect(-w / 2 - 4f, -h - 4f, -w / 2, 0f, fill)
            c.drawRect(w / 2, -h - 4f, w / 2 + 4f, 0f, fill)
        }

        /** Alone tondo centrato (bagliore dei lampioni, fiamma del turbo): si disegna "in somma" (PLUS). */
        private fun glow(c: Canvas, r: Float, cols: IntArray) {
            fill.shader = RadialGradient(0f, -r, r, cols, floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(0f, -r, r, fill)
            fill.shader = null
        }
    }
}

/**
 * Kart visti da [FRAMES] angoli, uno per colore (righe): modello a scatole (scocca, muso, pance,
 * motore, sedile, pilota, alettone, ruote) e casco, proiezione ortografica da poco sopra.
 * L'origine di ogni cella è il punto del kart a terra, a [ORY] dell'altezza della cella.
 */
class KartAtlas(val bmp: Bitmap) {
    companion object {
        const val FRAMES = 24
        const val CELL = 192
        /** Pixel per unità del mondo. */
        const val PXU = 3.6f
        const val ORY = 0.72f
        private const val PITCH = 0.42f

        fun build(colors: IntArray): KartAtlas {
            val bmp = Bitmap.createBitmap(CELL * FRAMES, CELL * colors.size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            for (ci in colors.indices) for (f in 0 until FRAMES) {
                render(c, f * CELL + CELL / 2f, ci * CELL + CELL * ORY, colors[ci], f * 2f * PI.toFloat() / FRAMES)
            }
            bmp.setHasMipMap(true)
            bmp.prepareToDraw()
            return KartAtlas(bmp)
        }

        /** Cella per un kart girato di [rel] radianti rispetto alla linea camera→kart (0 = di spalle). */
        fun frame(rel: Float): Int {
            val f = kotlin.math.round(rel / (2f * PI.toFloat() / FRAMES)).toInt()
            return ((f % FRAMES) + FRAMES) % FRAMES
        }

        // Scatole: x avanti, y destra, z su (unità del mondo).
        private val BOXES = arrayOf(
            floatArrayOf(-15f, 16f, -8f, 8f, 2f, 5f),
            floatArrayOf(2f, 19f, -5f, 5f, 3f, 9f),
            floatArrayOf(15f, 21f, -10f, 10f, 2f, 4f),
            floatArrayOf(-8f, 6f, -11f, -6f, 3f, 9f),
            floatArrayOf(-8f, 6f, 6f, 11f, 3f, 9f),
            floatArrayOf(-15f, -9f, -6f, 6f, 4f, 11f),
            floatArrayOf(-9f, -5f, -5f, 5f, 5f, 14f),
            floatArrayOf(-7f, 0f, -4f, 4f, 8f, 16f),
            floatArrayOf(-17f, -15f, -4f, -3f, 9f, 16f),
            floatArrayOf(-17f, -15f, 3f, 4f, 9f, 16f),
            floatArrayOf(-20f, -14f, -12f, 12f, 16f, 18f),
            floatArrayOf(-16f, -6f, -15f, -9f, 0f, 10f),
            floatArrayOf(-16f, -6f, 9f, 15f, 0f, 10f),
            floatArrayOf(7f, 16f, -14f, -9f, 0f, 9f),
            floatArrayOf(7f, 16f, 9f, 14f, 0f, 9f),
        )
        // Colore di ogni scatola: 0 = colore del kart, 1 = più scuro (sedile), 2 = un po' più scuro (pilota), altrimenti ARGB.
        private val BOX_COLORS = intArrayOf(
            0xFF202228.toInt(), 0, 0xFF202228.toInt(), 0, 0, 0xFF5A5F6B.toInt(), 1, 2,
            0xFF202228.toInt(), 0xFF202228.toInt(), 0,
            0xFF121317.toInt(), 0xFF121317.toInt(), 0xFF121317.toInt(), 0xFF121317.toInt(),
        )
        // Facce di una scatola: angoli (bit 0 = x, 1 = y, 2 = z) e normale.
        private val FACES = arrayOf(
            intArrayOf(0, 2, 6, 4) to floatArrayOf(-1f, 0f, 0f), intArrayOf(1, 3, 7, 5) to floatArrayOf(1f, 0f, 0f),
            intArrayOf(0, 1, 5, 4) to floatArrayOf(0f, -1f, 0f), intArrayOf(2, 3, 7, 6) to floatArrayOf(0f, 1f, 0f),
            intArrayOf(0, 1, 3, 2) to floatArrayOf(0f, 0f, -1f), intArrayOf(4, 5, 7, 6) to floatArrayOf(0f, 0f, 1f),
        )

        private fun render(c: Canvas, cx: Float, cy: Float, color: Int, yaw: Float) {
            val cp = cos(PITCH)
            val sp = sin(PITCH)
            val cyw = cos(yaw)
            val syw = sin(yaw)
            val ll = hypot(hypot(-0.45f, -0.35f), 0.82f)
            val lx = -0.45f / ll
            val ly = -0.35f / ll
            val lz = 0.82f / ll
            fun rx(x: Float, y: Float) = x * cyw - y * syw
            fun ry(x: Float, y: Float) = x * syw + y * cyw
            fun depth(fx: Float, z: Float) = fx * cp - z * sp
            val order = BOXES.indices.sortedByDescending { i ->
                val b = BOXES[i]
                val mx = (b[0] + b[1]) / 2
                val my = (b[2] + b[3]) / 2
                depth(rx(mx, my), (b[4] + b[5]) / 2)
            }
            val hx = rx(-3.5f, 0f)
            val hy = ry(-3.5f, 0f)
            val helmetDepth = depth(hx, 20.5f)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; this.color = 0x59000000 }
            val path = Path()
            val sx = FloatArray(8)
            val sy = FloatArray(8)
            var helmetDone = false
            fun helmet() {
                val px = cx + hy * PXU
                val py = cy - (hx * sp + 20.5f * cp) * PXU
                val r = 4.8f * PXU
                fill.shader = RadialGradient(px - r * 0.35f, py - r * 0.4f, r * 1.1f, 0xFFFFFFFF.toInt(), 0xFF9AA0AD.toInt(), Shader.TileMode.CLAMP)
                c.drawCircle(px, py, r, fill)
                fill.shader = null
                val st = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = PXU * 1.3f; this.color = color }
                c.drawArc(px - r * 0.82f, py - r * 0.82f, px + r * 0.82f, py + r * 0.82f, 198f, 144f, false, st)
                if (cyw < 0.5f) {
                    // Visiera: si vede quando il kart non è di spalle.
                    val a = min(1f, (0.5f - cyw) * 1.4f)
                    fill.color = withAlpha(0xFF141824.toInt(), a)
                    val vx = syw * r * 0.5f
                    val vy = -cyw * sp * r * 0.5f
                    val rw = r * 0.8f * (0.35f + 0.65f * abs(cyw))
                    c.drawOval(px + vx - rw, py + vy + r * 0.05f - r * 0.28f, px + vx + rw, py + vy + r * 0.05f + r * 0.28f, fill)
                }
            }
            for (bi in order) {
                val b = BOXES[bi]
                val mx = (b[0] + b[1]) / 2
                val my = (b[2] + b[3]) / 2
                if (!helmetDone && helmetDepth > depth(rx(mx, my), (b[4] + b[5]) / 2)) {
                    helmet()
                    helmetDone = true
                }
                val base = when (val bc = BOX_COLORS[bi]) {
                    0 -> color
                    1 -> shadeColor(color, 0.55f)
                    2 -> shadeColor(color, 0.7f)
                    else -> bc
                }
                for (i in 0 until 8) {
                    val x = b[i and 1]
                    val y = b[2 + ((i shr 1) and 1)]
                    val z = b[4 + ((i shr 2) and 1)]
                    val fx = rx(x, y)
                    val fy = ry(x, y)
                    sx[i] = cx + fy * PXU
                    sy[i] = cy - (fx * sp + z * cp) * PXU
                }
                for ((idx, n) in FACES) {
                    val nfx = rx(n[0], n[1])
                    val nfy = ry(n[0], n[1])
                    val nz = n[2]
                    // Visibile se guarda verso la camera (che guarda avanti e in basso).
                    if (nfx * cp + nz * -sp >= -1e-3f) continue
                    val lit = 0.45f + 0.55f * max(0f, nfx * lx + nfy * ly + nz * lz)
                    fill.color = shadeColor(base, lit)
                    path.reset()
                    path.moveTo(sx[idx[0]], sy[idx[0]])
                    for (j in 1..3) path.lineTo(sx[idx[j]], sy[idx[j]])
                    path.close()
                    c.drawPath(path, fill)
                    c.drawPath(path, edge)
                }
            }
            if (!helmetDone) helmet()
        }
    }
}
