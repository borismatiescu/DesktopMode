package it.brm4t.desktopmode.presentation

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Immagine della pista generata dal codice (prato a scacchi, ghiaia, cordoli col colore d'accento,
 * asfalto, traguardo, frecce turbo) + una copia piccola per il lontano: lo shader di AGSL non usa
 * le mipmap, e senza la copia piccola l'erba lontana "frizza".
 */
class KartArt(val track: KartTrack, val near: Bitmap, val far: Bitmap, val trees: FloatArray) {
    companion object {
        const val TEX = 2048
        const val FAR = 512

        /** Lenta (~100 ms): va chiamata fuori dal thread principale. */
        fun build(track: KartTrack, accent: Int): KartArt {
            val w = track.world
            val bmp = Bitmap.createBitmap(TEX, TEX, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            c.scale(TEX / w, TEX / w)
            val p = Paint()
            // Prato a scacchi larghi + puntini: in prospettiva danno il senso della velocità.
            val tile = 64f
            var yy = 0f
            while (yy < w) {
                var xx = 0f
                while (xx < w) {
                    p.color = if (((xx + yy) / tile).toInt() and 1 == 1) 0xFF0F1A15.toInt() else 0xFF12201A.toInt()
                    c.drawRect(xx, yy, xx + tile, yy + tile, p)
                    xx += tile
                }
                yy += tile
            }
            val rnd = Random(9)
            p.color = android.graphics.Color.argb(16, 120, 200, 150)
            repeat(9000) {
                val x = rnd.nextFloat() * w
                val y = rnd.nextFloat() * w
                c.drawRect(x, y, x + 3f, y + 3f, p)
            }
            val path = android.graphics.Path()
            for (i in 0 until track.size) if (i == 0) path.moveTo(track.x[i], track.y[i]) else path.lineTo(track.x[i], track.y[i])
            path.close()
            val s = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            val tw = track.width
            s.color = 0xFF1A1C22.toInt(); s.strokeWidth = tw + 70f; c.drawPath(path, s)       // ghiaia
            s.color = 0xFFE6E8EE.toInt(); s.strokeWidth = tw + 22f; c.drawPath(path, s)       // cordoli bianchi…
            s.color = accent; s.pathEffect = DashPathEffect(floatArrayOf(30f, 30f), 0f); c.drawPath(path, s) // …e d'accento
            s.pathEffect = null
            s.color = 0xFF2A2C34.toInt(); s.strokeWidth = tw; c.drawPath(path, s)             // asfalto
            s.color = android.graphics.Color.argb(41, 255, 255, 255); s.strokeWidth = 4f
            s.pathEffect = DashPathEffect(floatArrayOf(40f, 60f), 0f); c.drawPath(path, s)
            s.pathEffect = null
            // Traguardo a scacchi sul primo campione.
            p.isAntiAlias = false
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
            // Frecce turbo.
            p.isAntiAlias = true
            p.color = accent
            for (ti in track.turboIdx) {
                c.save()
                c.translate(track.x[ti], track.y[ti])
                c.rotate(Math.toDegrees(atan2(track.ty[ti], track.tx[ti]).toDouble()).toFloat())
                for (k in 0 until 3) {
                    val o = k * 22f
                    val chevron = android.graphics.Path().apply {
                        moveTo(-30f + o, -26f); lineTo(-14f + o, 0f); lineTo(-30f + o, 26f)
                        lineTo(-40f + o, 26f); lineTo(-24f + o, 0f); lineTo(-40f + o, -26f); close()
                    }
                    c.drawPath(chevron, p)
                }
                c.restore()
            }
            // Copia piccola: dimezzata due volte (una sola riduzione ×4 lascerebbe lo sfarfallio).
            val half = Bitmap.createScaledBitmap(bmp, TEX / 2, TEX / 2, true)
            val far = Bitmap.createScaledBitmap(half, FAR, FAR, true)
            half.recycle()
            return KartArt(track, bmp, far, track.scenery())
        }
    }
}

/** Fondo in prospettiva calcolato pixel per pixel sulla GPU (AGSL, Android 13+). */
private const val GROUND_AGSL = """
uniform shader track;
uniform shader trackFar;
uniform float2 size;
uniform float2 cam;
uniform float ang;
uniform float camH;
uniform float focal;
uniform float hor;
uniform float world;
uniform float texNear;
uniform float texFar;
uniform float3 skyTop;
uniform float3 fogCol;
uniform float3 grass;

half4 main(float2 p) {
    if (p.y < hor) {
        float k = p.y / hor;
        return half4(half3(mix(skyTop, fogCol, k * k)), 1.0);
    }
    float dz = camH * focal / max(p.y - hor, 0.5);
    float dx = (p.x - size.x * 0.5) * dz / focal;
    float2 fw = float2(cos(ang), sin(ang));
    float2 rt = float2(-fw.y, fw.x);
    float2 w = cam + fw * dz + rt * dx;
    float3 col = grass;
    if (w.x > 0.0 && w.y > 0.0 && w.x < world && w.y < world) {
        float3 nearC = float3(track.eval(w * texNear).rgb);
        float3 farC = float3(trackFar.eval(w * texFar).rgb);
        col = mix(nearC, farC, smoothstep(500.0, 1400.0, dz));
    }
    float f = clamp(dz / 2600.0, 0.0, 1.0);
    return half4(half3(mix(col, fogCol, f * f)), 1.0);
}
"""

/** Telecamera di un riquadro: dietro al kart, un po' sopra. Gli stessi conti valgono per lo shader e per le sagome. */
internal class KartCam {
    var x = 0f
    var y = 0f
    var a = 0f
    var f = 1f
    var hor = 0f
    var h = 1f
    var vw = 1f
    var vh = 1f
    /** Vista dall'alto (riserva sotto Android 13). */
    var top = false
    var zoom = 1f

    fun follow(k: Kart, vw: Float, vh: Float, top: Boolean) {
        this.vw = vw
        this.vh = vh
        this.top = top
        f = max(vh * 0.9f, vw * 0.42f)
        hor = vh * 0.36f
        // Il kart sta all'80% dell'altezza qualunque sia la forma del riquadro.
        h = (vh * 0.8f - hor) * DIST / f
        // La camera segue lo sterzo con un filo di ritardo (e il muso con [Kart.camLag] dopo una derapata).
        a = if (top) k.a else k.a + k.camLag - k.steer * 0.06f
        x = k.x - cos(a) * DIST
        y = k.y - sin(a) * DIST
        zoom = vh / 620f
    }

    /** Punto del mondo → schermo: out = (x, y, scala, distanza). false = dietro la camera. */
    fun project(wx: Float, wy: Float, out: FloatArray): Boolean {
        val rx = wx - x
        val ry = wy - y
        val fx = cos(a)
        val fy = sin(a)
        val dz = rx * fx + ry * fy
        val dx = -rx * fy + ry * fx
        if (top) {
            out[0] = vw / 2 + dx * zoom
            out[1] = vh * 0.68f - (dz - DIST) * zoom
            out[2] = zoom
            out[3] = dz
            return true
        }
        if (dz < 12f) return false
        val s = f / dz
        out[0] = vw / 2 + dx * s
        out[1] = hor + h * s
        out[2] = s
        out[3] = dz
        return true
    }

    companion object {
        const val DIST = 80f
    }
}

private const val KIND_TREE = 0
private const val KIND_KART = 1
private const val KIND_PICKUP = 2
private const val KIND_BALL = 3

/** Disegna i riquadri di gioco. Uno shader per riquadro: le uniform di un riquadro non disturbano gli altri. */
internal class KartRenderer(private val art: KartArt) {
    private val shaders = ArrayList<Any>()
    private val cam = KartCam()
    private val p = FloatArray(4)
    private val hills = Path()
    private val minimap = Path()
    private var sprites = arrayOfNulls<Spr>(0)
    /** Lo shader si compila solo sul telefono: se non va, vista dall'alto invece di chiudere il gioco. */
    private var agslFailed = false

    /** Sagoma da disegnare: [kind] dice cosa è (albero, kart, oggetto, palla), [ref] quale. */
    private class Spr(var dz: Float = 0f, var sx: Float = 0f, var sy: Float = 0f, var s: Float = 0f, var kind: Int = 0, var ref: Int = 0)

    init {
        val t = art.track
        for (i in 0 until t.size) {
            val mx = t.x[i] / t.world
            val my = t.y[i] / t.world
            if (i == 0) minimap.moveTo(mx, my) else minimap.lineTo(mx, my)
        }
        minimap.close()
    }

    @RequiresApi(33)
    private fun shader(i: Int): Paint {
        while (shaders.size <= i) {
            val rs = RuntimeShader(GROUND_AGSL)
            rs.setInputShader("track", BitmapShader(art.near, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR })
            rs.setInputShader("trackFar", BitmapShader(art.far, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR })
            rs.setFloatUniform("world", art.track.world)
            rs.setFloatUniform("texNear", KartArt.TEX / art.track.world)
            rs.setFloatUniform("texFar", KartArt.FAR / art.track.world)
            rs.setFloatUniform("grass", 0.05f, 0.09f, 0.07f)
            shaders += Paint().apply { shader = rs }
        }
        return shaders[i] as Paint
    }

    /**
     * Disegna il riquadro [vp] (pixel della finestra) seguendo il kart [kartIndex].
     * [colors]: colore di ogni kart; [hud] = disegna posizione, giro, tempo, minimappa;
     * [split] = schermo diviso (si scrive anche di chi è il riquadro).
     */
    fun drawViewport(
        scope: DrawScope,
        index: Int,
        vpX: Float, vpY: Float, vw: Float, vh: Float,
        race: KartRace,
        kartIndex: Int,
        colors: List<Color>,
        accent: Color,
        measurer: TextMeasurer,
        hud: Boolean,
        split: Boolean = false,
    ) = with(scope) {
        val k = race.karts[kartIndex]
        if (Build.VERSION.SDK_INT >= 33 && !agslFailed) {
            agslFailed = runCatching { shader(index) }.onFailure { android.util.Log.e("Curva", "Shader AGSL non disponibile", it) }.isFailure
        }
        val top = Build.VERSION.SDK_INT < 33 || agslFailed
        cam.follow(k, vw, vh, top)
        translate(vpX, vpY) {
            clipRect(0f, 0f, vw, vh) {
                ground(this, index, accent)
                if (!top) drawHills()
                drawSprites(race, kartIndex, colors, accent)
                if (hud) drawHud(race, k, kartIndex, colors, accent, measurer, split)
            }
        }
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

    private fun ground(scope: DrawScope, index: Int, accent: Color) = with(scope) {
        val fog = floatArrayOf(0.05f + accent.red * 0.08f, 0.055f + accent.green * 0.08f, 0.08f + accent.blue * 0.08f)
        if (Build.VERSION.SDK_INT >= 33 && !agslFailed) {
            val paint = shader(index)
            val rs = paint.shader as RuntimeShader
            rs.setFloatUniform("size", cam.vw, cam.vh)
            rs.setFloatUniform("cam", cam.x, cam.y)
            rs.setFloatUniform("ang", cam.a)
            rs.setFloatUniform("camH", cam.h)
            rs.setFloatUniform("focal", cam.f)
            rs.setFloatUniform("hor", cam.hor)
            rs.setFloatUniform("skyTop", 0.02f, 0.024f, 0.04f)
            rs.setFloatUniform("fogCol", fog[0], fog[1], fog[2])
            // Riassegnato: Paint copia lo shader nativo al momento, le uniform nuove devono arrivare.
            paint.shader = rs
            drawContext.canvas.nativeCanvas.drawRect(0f, 0f, cam.vw, cam.vh, paint)
        } else {
            // Riserva: pista vista dall'alto che ruota attorno al kart (in alto = avanti).
            drawRect(Color(0xFF0C160F))
            val nc = drawContext.canvas.nativeCanvas
            nc.save()
            nc.translate(cam.vw / 2, cam.vh * 0.68f)
            nc.rotate(-(90f + Math.toDegrees(cam.a.toDouble()).toFloat()))
            val sc = cam.zoom * art.track.world / KartArt.TEX
            nc.scale(sc, sc)
            val kx = cam.x + cos(cam.a) * KartCam.DIST
            val ky = cam.y + sin(cam.a) * KartCam.DIST
            nc.translate(-kx * KartArt.TEX / art.track.world, -ky * KartArt.TEX / art.track.world)
            nc.drawBitmap(art.near, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            nc.restore()
        }
    }

    /** Colline lontane che scorrono con l'angolo: fanno sentire la rotazione. */
    private fun DrawScope.drawHills() {
        hills.reset()
        hills.moveTo(0f, cam.hor)
        var x = 0f
        while (x <= cam.vw + 8f) {
            val th = cam.a + atan((x - cam.vw / 2) / cam.f)
            val h = (sin(th * 3) * 0.5f + sin(th * 7 + 1) * 0.3f + sin(th * 13 + 2) * 0.2f + 1.1f) * cam.vh * 0.035f
            hills.lineTo(x, cam.hor - h)
            x += 8f
        }
        hills.lineTo(cam.vw, cam.hor)
        hills.close()
        drawPath(hills, Color(0xFF0D1018))
    }

    private fun DrawScope.drawSprites(race: KartRace, me: Int, colors: List<Color>, accent: Color) {
        val trees = art.trees
        val need = trees.size / 3 + race.karts.size + race.pickups.size + race.balls.size
        if (sprites.size < need) sprites = Array(need + 8) { sprites.getOrNull(it) ?: Spr() }
        var n = 0
        fun add(wx: Float, wy: Float, kind: Int, ref: Int, maxDz: Float) {
            if (!cam.project(wx, wy, p)) return
            if (p[3] > maxDz || p[0] < -400f || p[0] > cam.vw + 400f || p[1] < -300f || p[1] > cam.vh + 400f) return
            sprites[n++]!!.apply { dz = p[3]; sx = p[0]; sy = p[1]; s = p[2]; this.kind = kind; this.ref = ref }
        }
        for (t in 0 until trees.size / 3) add(trees[t * 3], trees[t * 3 + 1], KIND_TREE, t, 2600f)
        race.pickups.forEachIndexed { i, pk -> if (pk.active) add(pk.x, pk.y, KIND_PICKUP, i, 2200f) }
        race.balls.forEachIndexed { i, b -> add(b.x, b.y, KIND_BALL, i, 2600f) }
        race.karts.forEachIndexed { i, k -> add(k.x, k.y, KIND_KART, i, 1e9f) }
        // Dal più lontano al più vicino.
        java.util.Arrays.sort(sprites, 0, n) { a, b -> b!!.dz.compareTo(a!!.dz) }
        for (j in 0 until n) {
            val sp = sprites[j]!!
            when (sp.kind) {
                KIND_TREE -> drawTree(sp, trees[sp.ref * 3 + 2])
                KIND_PICKUP -> drawPickup(sp, race.time + sp.ref * 0.4f, accent)
                KIND_BALL -> race.balls.getOrNull(sp.ref)?.let { drawBall(sp, colors[it.owner]) }
                else -> drawKart(sp, race.karts[sp.ref], colors[sp.ref], accent)
            }
        }
    }

    /** Oggetto da raccogliere: rombo che gira su se stesso e galleggia, col colore d'accento. */
    private fun DrawScope.drawPickup(sp: Spr, t: Float, accent: Color) {
        val s = sp.s
        val hw = 13f * s * max(0.25f, kotlin.math.abs(cos(t * 3f)))
        val hh = 15f * s
        val cy = if (cam.top) sp.sy else sp.sy - (24f + sin(t * 4f) * 4f) * s
        if (!cam.top) drawOval(Color.Black.copy(alpha = 0.35f), Offset(sp.sx - 12f * s, sp.sy - 3f * s), Size(24f * s, 6f * s))
        val d = Path().apply {
            moveTo(sp.sx, cy - hh); lineTo(sp.sx + hw, cy); lineTo(sp.sx, cy + hh); lineTo(sp.sx - hw, cy); close()
        }
        drawPath(d, accent.copy(alpha = 0.85f))
        drawPath(d, Color.White, style = Stroke(max(1f, 2f * s)))
        drawCircle(Color.White, 3.5f * s, Offset(sp.sx, cy))
    }

    /** Palla lanciata: sfera col colore di chi l'ha lanciata, con ombra e riflesso. */
    private fun DrawScope.drawBall(sp: Spr, color: Color) {
        val s = sp.s
        val r = KartRace.BALL_R * s
        val cy = if (cam.top) sp.sy else sp.sy - r
        if (!cam.top) drawOval(Color.Black.copy(alpha = 0.4f), Offset(sp.sx - r, sp.sy - r * 0.25f), Size(r * 2, r * 0.5f))
        drawCircle(color, r, Offset(sp.sx, cy))
        drawCircle(Color.White.copy(alpha = 0.7f), r * 0.35f, Offset(sp.sx - r * 0.35f, cy - r * 0.35f))
    }

    private fun DrawScope.drawTree(sp: Spr, size: Float) {
        val s = sp.s * size
        if (cam.top) {
            drawCircle(Color(0xFF1C4431), 26f * s, Offset(sp.sx, sp.sy))
            drawCircle(Color(0xFF26573F), 15f * s, Offset(sp.sx - 6f * s, sp.sy - 6f * s))
            return
        }
        val alpha = ((2600f - sp.dz) / 900f).coerceIn(0f, 1f)
        drawOval(Color.Black.copy(alpha = 0.3f * alpha), Offset(sp.sx - 22f * s, sp.sy - 6f * s), Size(44f * s, 12f * s))
        drawRect(Color(0xFF2A1F18).copy(alpha = alpha), Offset(sp.sx - 3f * s, sp.sy - 34f * s), Size(6f * s, 34f * s))
        drawCircle(Color(0xFF1C4431).copy(alpha = alpha), 30f * s, Offset(sp.sx, sp.sy - 60f * s))
        drawCircle(Color(0xFF26573F).copy(alpha = alpha), 16f * s, Offset(sp.sx - 8f * s, sp.sy - 68f * s))
    }

    /** Kart da dietro (o dall'alto): ombra, ruote, scocca, alettone, casco. Sagome semplici, niente immagini. */
    private fun DrawScope.drawKart(sp: Spr, k: Kart, color: Color, accent: Color) {
        val s = sp.s
        val x = sp.sx
        val y = sp.sy
        if (cam.top) {
            withTransform({
                translate(x, y)
                rotate(Math.toDegrees((k.a - cam.a).toDouble()).toFloat(), Offset.Zero)
            }) {
                drawRoundRect(Color.Black.copy(alpha = 0.35f), Offset(-9f * s, -13f * s), Size(20f * s, 28f * s), CornerRadius(6f * s))
                for ((ax, ay) in listOf(-10f to -10f, 6f to -10f, -10f to 5f, 6f to 5f)) {
                    drawRoundRect(Color(0xFF111111), Offset(ax * s, ay * s), Size(4f * s, 7f * s), CornerRadius(1.5f * s))
                }
                drawRoundRect(color, Offset(-7f * s, -13f * s), Size(14f * s, 26f * s), CornerRadius(5f * s))
                drawCircle(Color.White, 4f * s, Offset(0f, 2f * s))
            }
            return
        }
        val w = 24f * s
        val h = 15f * s
        val lean = k.steer * 3f * s
        if (k.stun > 0f) {
            // Colpito: stelline che girano sopra il casco.
            val t = k.stun * 14f
            for (i in 0 until 3) {
                val an = t + i * 2.1f
                drawCircle(Color(0xFFFFE08A), 2.5f * s, Offset(x + cos(an) * 9f * s, y - h * 1.7f + sin(an) * 3f * s))
            }
        }
        drawOval(Color.Black.copy(alpha = 0.4f), Offset(x - w * 0.62f, y - h * 0.22f), Size(w * 1.24f, h * 0.44f))
        val wheel = Color(0xFF0C0D10)
        drawRoundRect(wheel, Offset(x - w * 0.58f, y - h * 0.62f), Size(w * 0.28f, h * 0.62f), CornerRadius(3f * s))
        drawRoundRect(wheel, Offset(x + w * 0.30f, y - h * 0.62f), Size(w * 0.28f, h * 0.62f), CornerRadius(3f * s))
        drawRoundRect(color, Offset(x - w * 0.38f, y - h * 0.78f), Size(w * 0.76f, h * 0.58f), CornerRadius(4f * s))
        drawRect(Color.White.copy(alpha = 0.25f), Offset(x - w * 0.38f, y - h * 0.78f), Size(w * 0.76f, h * 0.1f))
        drawRect(Color(0xFF1B1D24), Offset(x - w * 0.5f, y - h * 0.95f), Size(w, h * 0.13f))   // alettone
        drawCircle(Color(0xFFF2F3F6), h * 0.34f, Offset(x + lean, y - h * 1.12f))              // casco
        drawRect(color, Offset(x + lean - h * 0.34f, y - h * 1.16f), Size(h * 0.68f, h * 0.09f))
        if (k.drifting) drawDriftFx(x, y, w, h, s, k, accent)
        if (k.boost > 0f) {
            for (o in floatArrayOf(-0.18f, 0.18f)) {
                val flame = Path().apply {
                    moveTo(x + w * o - 3f * s, y - h * 0.3f)
                    lineTo(x + w * o, y + (4f + Random.nextFloat() * 5f) * s)
                    lineTo(x + w * o + 3f * s, y - h * 0.3f)
                    close()
                }
                drawPath(flame, Color(0xFFFFCF5A))
            }
        }
    }

    /**
     * Derapata: dalle ruote dietro esce fumo, poi scintille di tre livelli (KartRace.DRIFT_LEVELS):
     * piccole e gialle (micro turbo), medie (turbo), grandi con alone (turbo pieno).
     */
    private fun DrawScope.drawDriftFx(x: Float, y: Float, w: Float, h: Float, s: Float, k: Kart, accent: Color) {
        val level = KartRace.driftLevel(k.driftT)
        for (side in floatArrayOf(-0.44f, 0.44f)) {
            val wx = x + w * side
            val wy = y - h * 0.1f
            if (level == 3) {
                // Alone del colore d'accento attorno alla ruota.
                drawCircle(accent.copy(alpha = 0.25f), 9f * s, Offset(wx, wy - 2f * s))
            }
            if (level == 0) {
                repeat(3) {
                    val r = (3f + Random.nextFloat() * 4f) * s
                    drawCircle(
                        Color.White.copy(alpha = 0.18f + Random.nextFloat() * 0.2f), r,
                        Offset(wx + (Random.nextFloat() - 0.5f) * 8f * s, wy - Random.nextFloat() * 10f * s),
                    )
                }
            } else {
                // Scintille: tratti verso l'esterno e in alto, più numerose, lunghe e spesse a ogni livello.
                val count = intArrayOf(3, 5, 8)[level - 1]
                val minLen = floatArrayOf(3f, 5f, 8f)[level - 1]
                val width = floatArrayOf(1.3f, 1.8f, 2.4f)[level - 1]
                repeat(count) { i ->
                    val len = (minLen + Random.nextFloat() * minLen * 1.4f) * s
                    val dx = kotlin.math.sign(side) * (0.3f + Random.nextFloat() * 0.7f)
                    val dy = -(0.5f + Random.nextFloat() * 0.5f)
                    val from = Offset(wx, wy)
                    val to = Offset(wx + dx * len, wy + dy * len)
                    val c = when (level) {
                        1 -> Color(0xFFFFCF5A)
                        2 -> if (i % 2 == 0) Color(0xFFFFCF5A) else accent
                        else -> when (i % 3) {
                            0 -> Color(0xFFFFCF5A)
                            1 -> accent
                            else -> Color.White
                        }
                    }
                    drawLine(c, from, to, strokeWidth = max(1f, width * s))
                }
            }
        }
    }

    private fun DrawScope.drawHud(race: KartRace, k: Kart, me: Int, colors: List<Color>, accent: Color, measurer: TextMeasurer, split: Boolean) {
        val u = min(cam.vh / 720f, cam.vw / 1280f) * 1.1f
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
        val mx = cam.vw - ms - 14f * u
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
        // Oggetto in mano: casella in alto al centro.
        val box = 64f * u
        val bx = cam.vw / 2 - box / 2
        val by = 14f * u
        drawRoundRect(glass, Offset(bx, by), Size(box, box), CornerRadius(14f * u))
        drawRoundRect(if (k.item == KartItem.NONE) line else accent, Offset(bx, by), Size(box, box), CornerRadius(14f * u), style = Stroke(2f * u))
        val c = Offset(bx + box / 2, by + box / 2)
        when (k.item) {
            KartItem.BOOST -> for (o in floatArrayOf(-8f, 6f)) {
                val ch = Path().apply {
                    moveTo(c.x - 10f * u, c.y + (o + 8f) * u); lineTo(c.x, c.y + (o - 2f) * u); lineTo(c.x + 10f * u, c.y + (o + 8f) * u)
                }
                drawPath(ch, Color(0xFFFFCF5A), style = Stroke(5f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            KartItem.BALL -> {
                drawCircle(colors[me], 16f * u, c)
                drawCircle(Color.White.copy(alpha = 0.7f), 5f * u, c + Offset(-5f * u, -5f * u))
            }
            KartItem.NONE -> Unit
        }
        // Carica della derapata: i segni sono i livelli (micro turbo, turbo); piena = turbo pieno.
        if (k.drifting) {
            val lv = KartRace.DRIFT_LEVELS
            val full = lv.last()
            val f = (k.driftT / full).coerceAtMost(1f)
            val bw = 180f * u
            val bx = cam.vw / 2 - bw / 2
            val by = cam.vh - 28f * u
            drawRect(Color.White.copy(alpha = 0.12f), Offset(bx, by), Size(bw, 6f * u))
            val c = when (KartRace.driftLevel(k.driftT)) {
                0 -> Color.White
                1 -> Color(0xFFFFCF5A)
                2 -> androidx.compose.ui.graphics.lerp(Color(0xFFFFCF5A), accent, 0.5f)
                else -> accent
            }
            drawRect(c, Offset(bx, by), Size(bw * f, 6f * u))
            for (t in lv.dropLast(1)) {
                val mark = bx + bw * t / full
                drawRect(Color.White.copy(alpha = 0.6f), Offset(mark - 1f * u, by - 3f * u), Size(2f * u, 12f * u))
            }
        }
        // Conto alla rovescia e arrivo.
        if (race.phase == KartRace.Phase.COUNTDOWN || race.time < 0.8f) {
            val s = if (race.time < 0f) "${(-race.time).toInt() + 1}" else "Via!"
            txt(s, cam.vw / 2, cam.vh * 0.3f, 110f * u, Color.White, bold = true, center = true)
        }
        // Giro appena chiuso: numero del giro (o "Ultimo giro!") e tempo di quello finito.
        val sinceLap = race.time - k.lapStart
        if (!k.done && k.maxLap >= 2 && k.lap == k.maxLap && sinceLap in 0f..2.5f) {
            val last = k.lap == race.laps
            txt(if (last) "Ultimo giro!" else "Giro ${k.lap}", cam.vw / 2, cam.vh * 0.2f, 54f * u, if (last) accent else Color.White, bold = true, center = true)
            if (k.lastLap > 0f) {
                val best = k.lastLap <= k.bestLap + 0.001f && race.laps > 1 && k.maxLap > 2
                txt(KartGame.formatTime(k.lastLap) + if (best) "  ·  giro migliore" else "", cam.vw / 2, cam.vh * 0.2f + 64f * u, 20f * u, Color(0xFFD7DAE0), center = true)
            }
        }
        if (k.wrongT > 1f) {
            txt("Contromano!", cam.vw / 2, cam.vh * 0.42f, 48f * u, Color(0xFFF87171), bold = true, center = true)
        }
        if (k.done) {
            val place = race.finishOrder.indexOf(k) + 1
            drawRoundRect(glass, Offset(cam.vw / 2 - 180f * u, cam.vh * 0.26f), Size(360f * u, 110f * u), CornerRadius(18f * u))
            txt("$place° posto", cam.vw / 2, cam.vh * 0.26f + 10f * u, 46f * u, colors[me], bold = true, center = true)
            txt(KartGame.formatTime(k.finish), cam.vw / 2, cam.vh * 0.26f + 70f * u, 18f * u, Color(0xFFA3A8B3), center = true)
        }
    }
}

private fun Float.sp() = androidx.compose.ui.unit.TextUnit(this, androidx.compose.ui.unit.TextUnitType.Sp)
