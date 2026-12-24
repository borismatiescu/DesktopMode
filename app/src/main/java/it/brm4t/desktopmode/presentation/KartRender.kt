package it.brm4t.desktopmode.presentation

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan
import kotlin.random.Random

/**
 * Tutto ciò che si prepara una volta per pista e stile (in background): l'immagine della pista
 * (di prima, o dipinta col [theme]) + una copia piccola per il lontano (lo shader di AGSL non usa
 * le mipmap, e senza la copia piccola l'erba lontana "frizza"), il bordo pista ([props] e le sue
 * immagini) e i kart visti da ogni lato ([karts]).
 */
class KartArt(
    val track: KartTrack,
    val near: Bitmap,
    val far: Bitmap,
    /** Alberi della grafica di prima (x, y, misura). */
    val trees: FloatArray,
    /** Tema della scena; null = grafica di prima. */
    val theme: KartTheme?,
    val props: List<KartProp>,
    val propAtlas: PropAtlas?,
    val karts: KartAtlas,
) {
    companion object {
        const val TEX = 2048
        const val FAR = 512

        /** Lenta (qualche decimo di secondo): va chiamata fuori dal thread principale. */
        fun build(track: KartTrack, accent: Int, theme: KartTheme?, kartColors: IntArray): KartArt {
            val bmp = if (theme == null) paintClassic(track, accent) else paintThemedTrack(track, theme, accent)
            // Copia piccola: dimezzata due volte (una sola riduzione ×4 lascerebbe lo sfarfallio).
            val half = Bitmap.createScaledBitmap(bmp, TEX / 2, TEX / 2, true)
            val far = Bitmap.createScaledBitmap(half, FAR, FAR, true)
            half.recycle()
            return KartArt(
                track, bmp, far, track.scenery(), theme,
                if (theme != null) KartScenery.build(track) else emptyList(),
                theme?.let { PropAtlas.build(it, accent) },
                KartAtlas.build(kartColors),
            )
        }

        /** Grafica di prima: prato a scacchi, ghiaia, cordoli col colore d'accento, asfalto. */
        private fun paintClassic(track: KartTrack, accent: Int): Bitmap {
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
            paintFinishAndTurbo(c, track, accent, glow = false)
            return bmp
        }
    }
}

/** Fondo in prospettiva calcolato pixel per pixel sulla GPU (AGSL, Android 13+): grafica di prima. */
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

/**
 * Fondo coi temi: cielo a tre colori con sole o luna (e alone), stelle, nuvole che seguono la
 * rotazione; terreno con grana fine vicino alla camera, nebbia del colore dell'orizzonte, vignetta.
 * Ciò che costa si spegne con le uniform ([cloud].a = 0, stars, halo, grain = 0).
 */
private const val THEME_AGSL = """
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
uniform float3 sky0;
uniform float3 sky1;
uniform float3 sky2;
uniform float3 fogCol;
uniform float3 outCol;
uniform float3 sunCol;
uniform float3 sun;
uniform float4 cloud;
uniform float stars;
uniform float halo;
uniform float grain;
uniform float fogDist;
uniform float secs;

float hash(float2 p) {
    float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
float vnoise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), f.x), mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), f.x), f.y);
}
float fbm(float2 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 4; i++) {
        v += a * vnoise(p);
        p = p * 2.03 + float2(1.7, 9.2);
        a *= 0.5;
    }
    return v;
}

half4 main(float2 p) {
    float3 col;
    if (p.y < hor) {
        float k = clamp(p.y / hor, 0.0, 1.0);
        col = k < 0.55 ? mix(sky0, sky1, k / 0.55) : mix(sky1, sky2, (k - 0.55) / 0.45);
        float az = ang + atan((p.x - size.x * 0.5) / focal);
        if (stars > 0.5) {
            float a = mod(az, 6.2831853);
            float h = hash(floor(float2(a * 520.0, p.y) / 2.5));
            col += float3(0.75, 0.8, 1.0) * step(0.9965, h) * (1.0 - k) * (0.6 + 0.4 * sin(secs * 3.0 + h * 90.0));
        }
        float r = length(p - sun.xy);
        col += sunCol * ((1.0 - smoothstep(sun.z * 0.9, sun.z * 1.03, r)) * 0.9 + 0.22 * exp(-r / (sun.z * 2.5)) + halo * 0.16 * exp(-r / (sun.z * 9.0)));
        if (cloud.a > 0.0) {
            float hh = (hor - p.y) / hor;
            float2 cp = float2(cos(az), sin(az)) * 3.0 + float2(hh * 2.3 + secs * 0.01, hh * 1.1);
            float cl = fbm(cp * 1.6);
            cl = smoothstep(0.52, 0.78, cl) * smoothstep(0.03, 0.25, hh) * (1.0 - smoothstep(0.55, 1.0, hh));
            col = mix(col, cloud.rgb, cl * cloud.a);
        }
    } else {
        float dz = camH * focal / max(p.y - hor, 0.5);
        float dx = (p.x - size.x * 0.5) * dz / focal;
        float2 fw = float2(cos(ang), sin(ang));
        float2 rt = float2(-fw.y, fw.x);
        float2 w = cam + fw * dz + rt * dx;
        col = outCol;
        if (w.x > 0.0 && w.y > 0.0 && w.x < world && w.y < world) {
            float3 nearC = float3(track.eval(w * texNear).rgb);
            float3 farC = float3(trackFar.eval(w * texFar).rgb);
            col = mix(nearC, farC, smoothstep(500.0, 1400.0, dz));
        }
        if (grain > 0.5) {
            float n = vnoise(w * 0.18) * 0.6 + vnoise(w * 0.9) * 0.4;
            col *= mix(1.0, 0.86 + 0.28 * n, 1.0 - smoothstep(150.0, 900.0, dz));
        }
        float f = clamp(dz / fogDist, 0.0, 1.0);
        col = mix(col, fogCol, f * f);
    }
    float2 q = p / size - 0.5;
    col *= 1.0 - dot(q, q) * 0.55;
    return half4(half3(col), 1.0);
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

    /** [fovMul] < 1 allarga il campo visivo (velocità, turbo); il kart resta comunque all'80% dell'altezza. */
    fun follow(k: Kart, vw: Float, vh: Float, top: Boolean, fovMul: Float = 1f) {
        this.vw = vw
        this.vh = vh
        this.top = top
        f = max(vh * 0.9f, vw * 0.42f) * fovMul
        hor = vh * 0.36f
        // Il kart sta all'80% dell'altezza qualunque sia la forma del riquadro.
        h = (vh * 0.8f - hor) * DIST / f
        // La camera segue lo sterzo con un filo di ritardo (e il muso con [Kart.camLag] dopo una derapata).
        // In derapata guarda in buona parte dove il kart va davvero: così il kart si vede di traverso.
        val slip = if (k.drifting && k.speed > 50f) wrapPi(atan2(k.vy, k.vx) - k.a) * KartRace.CAM_SLIP else 0f
        a = if (top) k.a else k.a + k.camLag - k.steer * 0.06f + slip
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
private const val KIND_PROP = 4
private const val KIND_ARCH = 5
private const val KIND_PART = 6

private const val TAU = (2 * PI).toFloat()

/** Angolo riportato fra -π e π. */
private fun wrapPi(a: Float): Float {
    var v = a % TAU
    if (v > PI) v -= TAU
    if (v < -PI) v += TAU
    return v
}

private fun rgb(c: Int) = floatArrayOf(((c shr 16) and 0xFF) / 255f, ((c shr 8) and 0xFF) / 255f, (c and 0xFF) / 255f)

/** Disegna i riquadri di gioco. Uno shader per riquadro: le uniform di un riquadro non disturbano gli altri. */
internal class KartRenderer(private val art: KartArt) {
    private val shaders = ArrayList<Any>()
    private val cam = KartCam()
    private val p = FloatArray(4)
    private val p2 = FloatArray(4)
    private val hills = Path()
    private val minimap = Path()
    private val arch = Path()
    private var sprites = arrayOfNulls<Spr>(0)
    /** Lo shader si compila solo sul telefono: se non va, vista dall'alto invece di chiudere il gioco. */
    private var agslFailed = false
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val plusPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.PLUS }
    private val dst = RectF()
    private val srcRect = android.graphics.Rect()
    private val time0 = System.nanoTime()

    /** Sagoma da disegnare: [kind] dice cosa è (albero, kart, oggetto, palla…), [ref] quale. */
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

    /** Lo shader dei temi non si è compilato su questo telefono: si usa il fondo di prima (con montagne e oggetti nuovi). */
    private var themeShaderFailed = false
    /** Tema per il fondo (null = shader di prima). */
    private val groundTheme get() = if (themeShaderFailed) null else art.theme

    @RequiresApi(33)
    private fun shader(i: Int): Paint {
        while (shaders.size <= i) {
            if (art.theme != null && !themeShaderFailed && shaders.isEmpty()) {
                themeShaderFailed = runCatching { RuntimeShader(THEME_AGSL) }
                    .onFailure { android.util.Log.e("Curva", "Shader dei temi non disponibile", it) }.isFailure
            }
            val th = groundTheme
            val rs = RuntimeShader(if (th == null) GROUND_AGSL else THEME_AGSL)
            rs.setInputShader("track", BitmapShader(art.near, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR })
            rs.setInputShader("trackFar", BitmapShader(art.far, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR })
            rs.setFloatUniform("world", art.track.world)
            rs.setFloatUniform("texNear", KartArt.TEX / art.track.world)
            rs.setFloatUniform("texFar", KartArt.FAR / art.track.world)
            if (th == null) {
                rs.setFloatUniform("grass", 0.05f, 0.09f, 0.07f)
            } else {
                rs.setFloatUniform("sky0", rgb(th.sky[0]))
                rs.setFloatUniform("sky1", rgb(th.sky[1]))
                rs.setFloatUniform("sky2", rgb(th.sky[2]))
                rs.setFloatUniform("fogCol", rgb(th.fog))
                rs.setFloatUniform("outCol", rgb(th.out))
                rs.setFloatUniform("sunCol", rgb(th.sunCol))
                rs.setFloatUniform("fogDist", th.fogDist)
            }
            shaders += Paint().apply { shader = rs }
        }
        return shaders[i] as Paint
    }

    /**
     * Disegna il riquadro [index] (pixel della finestra) seguendo il kart [kartIndex].
     * [colors]: colore di ogni kart; [hud] = disegna posizione, giro, tempo, minimappa;
     * [split] = schermo diviso (si scrive anche di chi è il riquadro); [gfx] e [level] = cosa si
     * disegna e con quanto dettaglio; [fx] = particelle, campo visivo e scosse (null = niente).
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
        gfx: KartGfx = KartGfx(look = KartGfx.LOOK_CLASSIC, kart3d = false, particles = false, fov = false, shake = false, speedLines = false, newHud = false),
        level: Int = 0,
        fx: KartFx? = null,
    ) = with(scope) {
        val k = race.karts[kartIndex]
        if (Build.VERSION.SDK_INT >= 33 && !agslFailed) {
            agslFailed = runCatching { shader(index) }.onFailure { android.util.Log.e("Curva", "Shader AGSL non disponibile", it) }.isFailure
        }
        val top = Build.VERSION.SDK_INT < 33 || agslFailed
        val fovMul = if (gfx.fov && fx != null && kartIndex < KartFx.MAX_KARTS) fx.fov[kartIndex] else 1f
        cam.follow(k, vw, vh, top, fovMul)
        cam.a = wrapPi(cam.a)
        val u = min(vh / 720f, vw / 1280f) * 1.1f
        val sh = if (gfx.shake && fx != null && kartIndex < KartFx.MAX_KARTS) fx.shake[kartIndex] else 0f
        val ox = if (sh > 0f) (Random.nextFloat() - 0.5f) * sh * 16f * u else 0f
        val oy = if (sh > 0f) (Random.nextFloat() - 0.5f) * sh * 16f * u else 0f
        clipRect(vpX, vpY, vpX + vw, vpY + vh) {
            translate(vpX + ox, vpY + oy) {
                ground(this, index, accent, gfx, level, abs(ox) + abs(oy))
                val th = art.theme
                if (!top) {
                    if (th == null) drawHills() else if (gfx.mountains) drawMountains(th, level)
                    if (th != null && th.lamps > 0f && level >= 1 && gfx.props > 0) drawLightPools(th)
                }
                drawSprites(race, kartIndex, colors, accent, gfx, level, fx)
                if (!top && gfx.speedLines && level >= 1 && k.boost > 0f) drawSpeedLines(u)
            }
            translate(vpX, vpY) {
                if (hud) {
                    if (gfx.newHud) drawHudNew(race, k, kartIndex, colors, accent, measurer, split)
                    else drawHud(race, k, kartIndex, colors, accent, measurer, split)
                }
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

    /** [pad] = margine in più (la scossa sposta il riquadro: i bordi non devono restare vuoti). */
    private fun ground(scope: DrawScope, index: Int, accent: Color, gfx: KartGfx, level: Int, pad: Float) = with(scope) {
        val th = groundTheme
        if (Build.VERSION.SDK_INT >= 33 && !agslFailed) {
            val paint = shader(index)
            val rs = paint.shader as RuntimeShader
            rs.setFloatUniform("size", cam.vw, cam.vh)
            rs.setFloatUniform("cam", cam.x, cam.y)
            rs.setFloatUniform("ang", cam.a)
            rs.setFloatUniform("camH", cam.h)
            rs.setFloatUniform("focal", cam.f)
            rs.setFloatUniform("hor", cam.hor)
            if (th == null) {
                val fog = floatArrayOf(0.05f + accent.red * 0.08f, 0.055f + accent.green * 0.08f, 0.08f + accent.blue * 0.08f)
                rs.setFloatUniform("skyTop", 0.02f, 0.024f, 0.04f)
                rs.setFloatUniform("fogCol", fog[0], fog[1], fog[2])
            } else {
                val clouds = gfx.clouds && level >= 1
                val c = rgb(th.cloud)
                rs.setFloatUniform("cloud", c[0], c[1], c[2], if (clouds) th.cloudAlpha else 0f)
                rs.setFloatUniform("stars", if (th.stars && gfx.clouds) 1f else 0f)
                rs.setFloatUniform("halo", if (gfx.clouds && level >= 2) 1f else 0f)
                rs.setFloatUniform("grain", if (gfx.grain && level >= 2) 1f else 0f)
                rs.setFloatUniform("secs", ((System.nanoTime() - time0) / 1e9f) % 1000f)
                // Sole o luna: un punto del cielo in una direzione fissa del mondo.
                val d = wrapPi(th.sunAz - cam.a)
                val sx = if (cos(d) > 0.15f) cam.vw / 2 + tan(d) * cam.f else -100000f
                rs.setFloatUniform("sun", sx, cam.hor * (1f - th.sunEl), th.sunR * cam.vh)
            }
            // Riassegnato: Paint copia lo shader nativo al momento, le uniform nuove devono arrivare.
            paint.shader = rs
            drawContext.canvas.nativeCanvas.drawRect(-pad, -pad, cam.vw + pad, cam.vh + pad, paint)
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

    /** Colline lontane che scorrono con l'angolo: fanno sentire la rotazione (grafica di prima). */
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

    /**
     * Montagne in file (dalla più lontana): creste a punta e colline; le frequenze sono intere, così
     * facendo il giro completo la sagoma si richiude. Con meno dettaglio restano solo le più vicine.
     */
    private fun DrawScope.drawMountains(th: KartTheme, level: Int) {
        val n = level + 1
        for (li in 3 - n until 3) {
            val f1 = MOUNT_F1[li]
            val f2 = MOUNT_F2[li]
            val f3 = MOUNT_F3[li]
            val ph = MOUNT_PH[li]
            val amp = MOUNT_AMP[li] * cam.vh
            hills.reset()
            hills.moveTo(0f, cam.hor + 1f)
            var x = 0f
            while (x <= cam.vw + 8f) {
                val t = cam.a + atan((x - cam.vw / 2) / cam.f)
                val h = (0.55f * (1f - abs(sin(t * f1 + ph))) + 0.3f * (sin(t * f2 + ph * 2) * 0.5f + 0.5f) + 0.15f * sin(t * f3 + ph * 3) + 0.15f) * amp
                hills.lineTo(x, cam.hor - h)
                x += 8f
            }
            hills.lineTo(cam.vw + 8f, cam.hor + 1f)
            hills.close()
            drawPath(hills, Color(th.mount[li]))
        }
    }

    /** Lampioni accesi: chiazze di luce sulla strada (si sommano al fondo). */
    private fun DrawScope.drawLightPools(th: KartTheme) {
        val atlas = art.propAtlas ?: return
        val nc = drawContext.canvas.nativeCanvas
        plusPaint.alpha = (110 * th.lamps).toInt().coerceIn(0, 255)
        for (o in art.props) {
            if (o.kind != KartScenery.LAMP) continue
            if (!cam.project(o.gx, o.gy, p) || p[3] > 1500f) continue
            val r = 85f * p[2]
            dst.set(p[0] - r, p[1] - r * 0.3f, p[0] + r, p[1] + r * 0.3f)
            nc.drawBitmap(atlas.bmp, atlas.src[PropAtlas.GLOW], dst, plusPaint)
        }
        plusPaint.alpha = 255
    }

    /** Linee di velocità col turbo: tratti che partono dai bordi verso il centro della strada. */
    private fun DrawScope.drawSpeedLines(u: Float) {
        val cx = cam.vw / 2
        val cy = cam.hor + (cam.vh - cam.hor) * 0.2f
        val c = Color.White.copy(alpha = 0.22f)
        repeat(24) {
            val an = Random.nextFloat() * TAU
            val r0 = cam.vw * (0.32f + Random.nextFloat() * 0.1f)
            val r1 = r0 + cam.vw * (0.12f + Random.nextFloat() * 0.15f)
            drawLine(c, Offset(cx + cos(an) * r0, cy + sin(an) * r0 * 0.6f), Offset(cx + cos(an) * r1, cy + sin(an) * r1 * 0.6f), strokeWidth = 2f * u)
        }
    }

    private fun DrawScope.drawSprites(race: KartRace, me: Int, colors: List<Color>, accent: Color, gfx: KartGfx, level: Int, fx: KartFx?) {
        val themed = art.theme != null && !cam.top
        val parts = fx != null && gfx.particles && level >= 1 && !cam.top
        val trees = art.trees
        val need = (if (themed) art.props.size + 1 else trees.size / 3) + race.karts.size + race.pickups.size + race.balls.size + (if (parts) fx!!.count else 0)
        if (sprites.size < need) sprites = Array(need + 8) { sprites.getOrNull(it) ?: Spr() }
        var n = 0
        fun add(wx: Float, wy: Float, kind: Int, ref: Int, maxDz: Float, minDz: Float = 0f) {
            if (!cam.project(wx, wy, p)) return
            if (p[3] > maxDz || p[3] < minDz || p[0] < -400f || p[0] > cam.vw + 400f || p[1] < -300f || p[1] > cam.vh + 400f) return
            sprites[n++]!!.apply { dz = p[3]; sx = p[0]; sy = p[1]; s = p[2]; this.kind = kind; this.ref = ref }
        }
        if (themed) {
            // Con meno dettaglio restano gli oggetti fissi (gomme, cartelloni…) e meno vegetazione.
            val lod = when (gfx.props) {
                0 -> -1f
                1 -> 0.35f
                else -> 1.01f
            } * floatArrayOf(0.5f, 0.8f, 1f)[level.coerceIn(0, 2)]
            if (gfx.props > 0) art.props.forEachIndexed { i, o -> if (o.lod <= lod) add(o.x, o.y, KIND_PROP, i, 2600f) }
            // Arco del traguardo: si disegna se si vedono tutti e due i piloni.
            val t = art.track
            val off = t.width / 2 + 26f
            if (gfx.props > 0 && cam.project(t.x[0] + t.nx[0] * off, t.y[0] + t.ny[0] * off, p) && cam.project(t.x[0] - t.nx[0] * off, t.y[0] - t.ny[0] * off, p2) && min(p[3], p2[3]) < 2600f) {
                sprites[n++]!!.apply { dz = (p[3] + p2[3]) / 2; kind = KIND_ARCH; ref = 0 }
            }
        } else {
            for (tr in 0 until trees.size / 3) add(trees[tr * 3], trees[tr * 3 + 1], KIND_TREE, tr, 2600f)
        }
        race.pickups.forEachIndexed { i, pk -> if (pk.active) add(pk.x, pk.y, KIND_PICKUP, i, 2200f) }
        race.balls.forEachIndexed { i, b -> add(b.x, b.y, KIND_BALL, i, 2600f) }
        // Un kart attaccato alla camera (chi segue da vicino) diventerebbe enorme: si salta.
        race.karts.forEachIndexed { i, k -> add(k.x, k.y, KIND_KART, i, 1e9f, if (gfx.kart3d && !cam.top) 45f else 0f) }
        if (parts) for (j in 0 until fx!!.count) add(fx.px[j], fx.py[j], KIND_PART, j, 1600f)
        // Dal più lontano al più vicino.
        java.util.Arrays.sort(sprites, 0, n) { a, b -> b!!.dz.compareTo(a!!.dz) }
        for (j in 0 until n) {
            val sp = sprites[j]!!
            when (sp.kind) {
                KIND_TREE -> drawTree(sp, trees[sp.ref * 3 + 2])
                KIND_PROP -> drawProp(sp, art.props[sp.ref])
                KIND_ARCH -> drawArch(accent)
                KIND_PART -> drawParticle(sp, fx!!, accent)
                KIND_PICKUP -> drawPickup(sp, race.time + sp.ref * 0.4f, accent)
                KIND_BALL -> race.balls.getOrNull(sp.ref)?.let { drawBall(sp, colors[it.owner]) }
                else -> {
                    val k = race.karts[sp.ref]
                    val fxOk = fx != null && sp.ref < KartFx.MAX_KARTS && !cam.top
                    // Rimbalzo sulla strada + saltino all'inizio della derapata.
                    val bounce = if (fxOk) (abs(sin(fx!!.bounce[sp.ref])) * (if (k.off) 2.2f else 0.6f) + fx.hopHeight(sp.ref)) * sp.s else 0f
                    if (gfx.kart3d && !cam.top) {
                        // Muso disegnato: segue la fisica ammorbidito, più la girata del saltino.
                        val yaw = if (fxOk) fx!!.yaw[sp.ref] + fx.hopYaw(sp.ref) else k.a
                        drawKart3d(sp, k, bounce, art.theme?.shadow ?: 0.4f, yaw)
                    } else {
                        drawKart(sp, k, colors[sp.ref], accent, drift = !parts, hop = bounce)
                    }
                    if (gfx.kart3d && !cam.top && k.drifting && !parts) drawDriftFx(sp.sx, sp.sy, 24f * sp.s, 15f * sp.s, sp.s, k, accent)
                }
            }
        }
    }

    /** Oggetto a bordo pista: una sola immagine (con l'ombra), che compare dalla nebbia in lontananza. */
    private fun DrawScope.drawProp(sp: Spr, o: KartProp) {
        val atlas = art.propAtlas ?: return
        val i = when (o.kind) {
            KartScenery.VEG -> PropAtlas.VEG + o.variant
            KartScenery.TYRE -> PropAtlas.TYRE + o.variant
            KartScenery.BOARD -> PropAtlas.BOARD + o.variant
            KartScenery.LAMP -> PropAtlas.LAMP
            else -> PropAtlas.STAND
        }
        val s = sp.s * o.size
        val w = atlas.w[i] * s
        val h = atlas.h[i] * s
        if (h < 1.5f) return
        val bottom = sp.sy + atlas.ground[i] * s
        dst.set(sp.sx - w / 2, bottom - h, sp.sx + w / 2, bottom)
        bmpPaint.alpha = (((2600f - sp.dz) / 800f).coerceIn(0f, 1f) * 255).toInt()
        drawContext.canvas.nativeCanvas.drawBitmap(atlas.bmp, atlas.src[i], dst, bmpPaint)
        bmpPaint.alpha = 255
    }

    /** Arco del traguardo: due piloni e uno striscione a scacchi sopra la strada. */
    private fun DrawScope.drawArch(accent: Color) {
        val t = art.track
        val off = t.width / 2 + 26f
        if (!cam.project(t.x[0] + t.nx[0] * off, t.y[0] + t.ny[0] * off, p)) return
        if (!cam.project(t.x[0] - t.nx[0] * off, t.y[0] - t.ny[0] * off, p2)) return
        val pillar = Color(0xFF2B2E36)
        for (q in arrayOf(p, p2)) drawRect(pillar, Offset(q[0] - 5f * q[2], q[1] - 112f * q[2]), Size(10f * q[2], 112f * q[2]))
        fun px(tt: Float) = p[0] + (p2[0] - p[0]) * tt
        fun py(tt: Float, hh: Float) = (p[1] - hh * p[2]) + ((p2[1] - hh * p2[2]) - (p[1] - hh * p[2])) * tt
        for (c in 0 until 16) for (row in 0..1) {
            val t0 = c / 16f
            val t1 = (c + 1) / 16f
            val h0 = 112f - row * 10f
            val h1 = 102f - row * 10f
            arch.reset()
            arch.moveTo(px(t0), py(t0, h0)); arch.lineTo(px(t1), py(t1, h0)); arch.lineTo(px(t1), py(t1, h1)); arch.lineTo(px(t0), py(t0, h1)); arch.close()
            drawPath(arch, if ((c + row) % 2 == 1) Color(0xFFF4F4F4) else Color(0xFF151515))
        }
        arch.reset()
        arch.moveTo(px(0f), py(0f, 92f)); arch.lineTo(px(1f), py(1f, 92f)); arch.lineTo(px(1f), py(1f, 88f)); arch.lineTo(px(0f), py(0f, 88f)); arch.close()
        drawPath(arch, accent)
    }

    /** Fumo e polvere: sbuffi che crescono e svaniscono; scintille: puntini luminosi del colore del livello. */
    private fun DrawScope.drawParticle(sp: Spr, fx: KartFx, accent: Color) {
        val j = sp.ref
        val a = (fx.life[j] / fx.max[j]).coerceIn(0f, 1f)
        val y = sp.sy - fx.pz[j] * sp.s
        val th = art.theme
        when (fx.kind[j]) {
            KartFx.SPARK -> {
                val c = when (fx.level[j]) {
                    1 -> Color(0xFFFFCF5A)
                    2 -> androidx.compose.ui.graphics.lerp(Color(0xFFFFCF5A), accent, 0.5f)
                    else -> accent
                }
                drawCircle(c.copy(alpha = a), max(0.8f, fx.size[j] * sp.s), Offset(sp.sx, y))
            }
            else -> {
                val rgbc = if (fx.kind[j] == KartFx.SMOKE) th?.smoke ?: 0xFFD0D0D8.toInt() else th?.dust ?: 0xFF8C8270.toInt()
                val grow = fx.size[j] * (1f + (1f - a) * 1.8f) * sp.s
                drawCircle(Color(rgbc).copy(alpha = 0.35f * a), grow, Offset(sp.sx, y))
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

    /**
     * Kart visto dal lato giusto: l'immagine dell'angolo più vicino fra quelle preparate, inclinata
     * un poco in curva e col rimbalzo; col turbo una fiamma dietro.
     */
    private fun DrawScope.drawKart3d(sp: Spr, k: Kart, bounce: Float, shadow: Float, yaw: Float) {
        val s = sp.s
        drawOval(Color.Black.copy(alpha = shadow), Offset(sp.sx - 18f * s, sp.sy - 5f * s), Size(36f * s, 10f * s))
        val rel = yaw - atan2(k.y - cam.y, k.x - cam.x)
        val f = KartAtlas.frame(rel)
        val cell = KartAtlas.CELL
        val dw = cell * s / KartAtlas.PXU
        val nc = drawContext.canvas.nativeCanvas
        val src = srcRect.apply { set(f * cell, sp.ref * cell, (f + 1) * cell, (sp.ref + 1) * cell) }
        nc.save()
        nc.translate(sp.sx, sp.sy - bounce)
        nc.rotate(Math.toDegrees((-k.steer * 0.07f * cos(rel)).toDouble()).toFloat())
        dst.set(-dw / 2, -cell * KartAtlas.ORY * s / KartAtlas.PXU, dw / 2, -cell * KartAtlas.ORY * s / KartAtlas.PXU + dw)
        nc.drawBitmap(art.karts.bmp, src, dst, bmpPaint)
        nc.restore()
        if (k.boost > 0f && cos(rel) > -0.2f) {
            val atlas = art.propAtlas
            if (cam.project(k.x - cos(k.a) * 21f, k.y - sin(k.a) * 21f, p2)) {
                val r = (9f + Random.nextFloat() * 4f) * p2[2]
                val cy = p2[1] - 7f * p2[2] - bounce
                if (atlas != null) {
                    dst.set(p2[0] - r, cy - r, p2[0] + r, cy + r)
                    nc.drawBitmap(atlas.bmp, atlas.src[PropAtlas.FLAME], dst, plusPaint)
                } else {
                    drawCircle(Color(0xFFFFCF5A), r * 0.6f, Offset(p2[0], cy))
                }
            }
        }
        if (k.stun > 0f) {
            val t = k.stun * 14f
            for (i in 0 until 3) {
                val an = t + i * 2.1f
                drawCircle(Color(0xFFFFE08A), 2.5f * s, Offset(sp.sx + cos(an) * 9f * s, sp.sy - 30f * s + sin(an) * 3f * s))
            }
        }
    }

    /** Kart da dietro (o dall'alto): ombra, ruote, scocca, alettone, casco. Sagome semplici, niente immagini. */
    private fun DrawScope.drawKart(sp: Spr, k: Kart, color: Color, accent: Color, drift: Boolean = true, hop: Float = 0f) {
        val s = sp.s
        val x = sp.sx
        val y = sp.sy - hop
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
        if (k.drifting && drift) drawDriftFx(x, y, w, h, s, k, accent)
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
        drawItemBox(k, me, colors, accent, u, glass, line)
        drawDriftBar(k, accent, u, rounded = false)
        // Conto alla rovescia e arrivo.
        if (race.phase == KartRace.Phase.COUNTDOWN || race.time < 0.8f) {
            val s = if (race.time < 0f) "${(-race.time).toInt() + 1}" else "Via!"
            txt(s, cam.vw / 2, cam.vh * 0.3f, 110f * u, Color.White, bold = true, center = true)
        }
        drawRaceMessages(race, k, me, colors, accent, measurer, u, glass)
    }

    /** Oggetto in mano: casella in alto al centro. */
    private fun DrawScope.drawItemBox(k: Kart, me: Int, colors: List<Color>, accent: Color, u: Float, glass: Color, line: Color) {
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
    }

    /** Carica della derapata: i segni sono i livelli (micro turbo, turbo); piena = turbo pieno. */
    private fun DrawScope.drawDriftBar(k: Kart, accent: Color, u: Float, rounded: Boolean) {
        if (!k.drifting) return
        val lv = KartRace.DRIFT_LEVELS
        val full = lv.last()
        val f = (k.driftT / full).coerceAtMost(1f)
        val bw = 180f * u
        val bx = cam.vw / 2 - bw / 2
        val by = cam.vh - 28f * u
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
        for (t in lv.dropLast(1)) {
            val mark = bx + bw * t / full
            drawRect(Color.White.copy(alpha = 0.6f), Offset(mark - 1f * u, by - 3f * u), Size(2f * u, 12f * u))
        }
    }

    /** Giro appena chiuso, "Ultimo giro!", contromano, arrivo (uguali nei due stili di scritte). */
    private fun DrawScope.drawRaceMessages(race: KartRace, k: Kart, me: Int, colors: List<Color>, accent: Color, measurer: TextMeasurer, u: Float, glass: Color) {
        fun txt(s: String, x: Float, y: Float, sizePx: Float, c: Color, bold: Boolean = false, center: Boolean = false) =
            label(measurer, s, x, y, sizePx, c, bold, false, center)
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

    /**
     * Scritte nuove: posizione grande col contorno e sfumata nel colore del kart, giro e tempo in
     * una pillola di vetro, minimappa in basso a sinistra con la pista bordata, 3-2-1-VIA! che pulsa.
     */
    private fun DrawScope.drawHudNew(race: KartRace, k: Kart, me: Int, colors: List<Color>, accent: Color, measurer: TextMeasurer, split: Boolean) {
        val u = min(cam.vh / 720f, cam.vw / 1280f) * 1.1f
        val glass = Color(0xA60E0F14)
        val line = Color.White.copy(alpha = 0.14f)
        val pos = race.ranks().indexOf(k) + 1
        val grad = Brush.verticalGradient(listOf(Color.White, colors[me]))
        val pw = bigText(measurer, "$pos", 22f * u, 6f * u, 84f * u, grad, 9f * u)
        bigText(measurer, "°", 24f * u + pw, 12f * u, 30f * u, Brush.verticalGradient(listOf(Color.White, Color.White)), 6f * u, weight = FontWeight.Bold)
        label(measurer, "/ ${race.karts.size}", 28f * u + pw, 62f * u, 18f * u, Color(0xFFD5D8DE), bold = true)
        if (split) label(measurer, k.name, 26f * u, 108f * u, 18f * u, colors[me], bold = true)
        // Giro e tempo.
        val gw = 190f * u
        val gx = cam.vw - gw - 16f * u
        drawRoundRect(glass, Offset(gx, 16f * u), Size(gw, 60f * u), CornerRadius(30f * u))
        drawRoundRect(line, Offset(gx, 16f * u), Size(gw, 60f * u), CornerRadius(30f * u), style = Stroke(1f))
        label(measurer, "GIRO", gx + 22f * u, 22f * u, 12f * u, Color(0xFFA3A8B3), bold = true)
        label(measurer, "${k.lap.coerceIn(1, race.laps)}/${race.laps}", gx + 22f * u, 36f * u, 24f * u, Color.White, bold = true)
        label(measurer, KartGame.formatTime(if (k.done) k.finish else max(0f, race.time)), gx + gw - 20f * u, 34f * u, 18f * u, Color(0xFFE8EAEE), bold = true, alignRight = true)
        // Minimappa in basso a sinistra.
        val ms = 150f * u
        val mx = 16f * u
        val my = cam.vh - ms - 16f * u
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
            val fill = if (go) Brush.verticalGradient(listOf(Color.White, accent)) else Brush.verticalGradient(listOf(Color.White, Color(0xFFD5D8DE)))
            bigText(measurer, s, cam.vw / 2, cam.vh * 0.28f, 110f * u, fill, 12f * u, center = true, scale = sc, alpha = if (go) (1f - fr).coerceIn(0f, 1f) else 1f, weight = FontWeight.Black)
        }
        drawRaceMessages(race, k, me, colors, accent, measurer, u, glass)
    }
}

private val MOUNT_F1 = floatArrayOf(2f, 3f, 5f)
private val MOUNT_F2 = floatArrayOf(5f, 7f, 13f)
private val MOUNT_F3 = floatArrayOf(11f, 17f, 29f)
private val MOUNT_PH = floatArrayOf(0f, 1.7f, 3.1f)
private val MOUNT_AMP = floatArrayOf(0.085f, 0.062f, 0.04f)

private fun Float.sp() = androidx.compose.ui.unit.TextUnit(this, androidx.compose.ui.unit.TextUnitType.Sp)
