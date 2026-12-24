package it.brm4t.desktopmode.presentation

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Pista di Curva letta da un file `.pista` (JSON di pochi KB: l'immagine si genera dal codice,
 * così le piste in più non pesano sull'APK):
 *
 * ```json
 * { "formato": "curva-pista-1", "nome": "Anello del parco", "mondo": 4250, "scala": 1.25,
 *   "larghezza": 140, "giri": 3, "punti": [[620, 3070], [580, 2160]], "turbo": [0.22, 0.62] }
 * ```
 * - `punti`: linea centrale chiusa (curva morbida che passa per i punti), in unità del mondo
 *   moltiplicate per `scala` (facoltativa, 1 se manca); il traguardo è sul primo punto e si corre
 *   verso il secondo;
 * - `mondo`: lato del quadrato del mondo; `larghezza`: larghezza dell'asfalto;
 * - `turbo`: frecce di spinta, come frazione della pista (0..1);
 * - `oggetti`: file di oggetti da raccogliere (Turbo o Palla), frazione della pista (facoltativo);
 * - `tema`: aspetto della scena (`notte`, `giorno`, `tramonto`, `neve`, `deserto`; facoltativo,
 *   di serie notte). Vale quando nella Grafica del gioco lo stile è "Della pista".
 *
 * Il file arriva anche da fuori (passo delle piste da file): [parse] controlla misure e limiti.
 */
class KartTrackDef(
    val name: String,
    val world: Float,
    val width: Float,
    val laps: Int,
    val points: List<FloatArray>,
    val turbo: List<Float>,
    /** File di oggetti da raccogliere (frazione della pista, 0..1). */
    val items: List<Float> = DEFAULT_ITEMS,
    /** Tema della scena (uno di [KartTheme.ALL]); null = di serie. */
    val theme: String? = null,
) {
    companion object {
        const val MAX_BYTES = 64 * 1024
        val DEFAULT_ITEMS = listOf(0.12f, 0.45f, 0.8f)

        /** Legge il JSON di una pista; IllegalArgumentException con un messaggio da mostrare se non va. */
        fun parse(text: String): KartTrackDef {
            require(text.length <= MAX_BYTES) { "File troppo grande per una pista" }
            val o = runCatching { JSONObject(text) }.getOrElse { throw IllegalArgumentException("Il file non è una pista valida") }
            val world = o.optDouble("mondo", 4096.0).toFloat()
            require(world in 1000f..20000f) { "Misura del mondo fuori limite (1000–20000)" }
            val scale = o.optDouble("scala", 1.0).toFloat()
            require(scale in 0.1f..10f) { "Scala fuori limite" }
            val width = o.optDouble("larghezza", 140.0).toFloat()
            require(width in 60f..400f) { "Larghezza della pista fuori limite (60–400)" }
            val arr = o.optJSONArray("punti") ?: throw IllegalArgumentException("Mancano i punti della pista")
            require(arr.length() in 4..300) { "Servono da 4 a 300 punti" }
            val margin = width
            val pts = (0 until arr.length()).map { i ->
                val p = arr.optJSONArray(i) ?: throw IllegalArgumentException("Punto ${i + 1} non valido")
                val x = p.optDouble(0, Double.NaN).toFloat() * scale
                val y = p.optDouble(1, Double.NaN).toFloat() * scale
                require(!x.isNaN() && !y.isNaN()) { "Punto ${i + 1} non valido" }
                require(x in margin..world - margin && y in margin..world - margin) { "Il punto ${i + 1} è fuori dal mondo" }
                floatArrayOf(x, y)
            }
            val turbo = o.optJSONArray("turbo")?.let { t ->
                (0 until minOf(t.length(), 20)).map { t.optDouble(it, -1.0).toFloat() }.filter { it in 0f..1f }
            }.orEmpty()
            val items = o.optJSONArray("oggetti")?.let { t ->
                (0 until minOf(t.length(), 20)).map { t.optDouble(it, -1.0).toFloat() }.filter { it in 0f..1f }
            } ?: DEFAULT_ITEMS
            return KartTrackDef(
                name = o.optString("nome").trim().take(40).ifEmpty { "Pista" },
                world = world,
                width = width,
                laps = o.optInt("giri", 3).coerceIn(1, 9),
                points = pts,
                turbo = turbo,
                items = items,
                // Un tema sconosciuto non rovina la pista: si usa quello di serie.
                theme = KartTheme.byName(o.optString("tema"))?.name,
            )
        }
    }
}

/**
 * Geometria della pista: la linea centrale ricampionata a passo costante ([STEP] unità).
 * Avanzamento, giri, robot e "fuori pista" lavorano su questi campioni.
 */
class KartTrack(val def: KartTrackDef) {
    val world get() = def.world
    val width get() = def.width
    val x: FloatArray
    val y: FloatArray
    /** Direzione della pista (unitaria). */
    val tx: FloatArray
    val ty: FloatArray
    /** Normale: a destra di chi corre. */
    val nx: FloatArray
    val ny: FloatArray
    val size: Int

    init {
        val dense = catmullRom(def.points)
        val sx = ArrayList<Float>()
        val sy = ArrayList<Float>()
        sx += dense[0]
        sy += dense[1]
        var acc = 0f
        val n = dense.size / 2
        for (i in 1..n) {
            val ax = dense[(i - 1) * 2]
            val ay = dense[(i - 1) * 2 + 1]
            val bx = dense[(i % n) * 2]
            val by = dense[(i % n) * 2 + 1]
            val d = hypot(bx - ax, by - ay)
            if (d <= 0f) continue
            acc += d
            while (acc >= STEP) {
                acc -= STEP
                val k = 1f - acc / d
                sx += ax + (bx - ax) * k
                sy += ay + (by - ay) * k
            }
        }
        // Pista chiusa: se l'ultimo campione cade quasi sopra il primo lo togliamo, così anche il passo
        // fra l'ultimo e il primo resta vicino a STEP (altrimenti un "buco" o un doppione sul traguardo).
        if (hypot(sx.last() - sx[0], sy.last() - sy[0]) < STEP / 2) {
            sx.removeAt(sx.lastIndex)
            sy.removeAt(sy.lastIndex)
        }
        size = sx.size
        x = sx.toFloatArray()
        y = sy.toFloatArray()
        tx = FloatArray(size)
        ty = FloatArray(size)
        nx = FloatArray(size)
        ny = FloatArray(size)
        for (i in 0 until size) {
            val a = (i + 1) % size
            val b = (i - 1 + size) % size
            val dx = x[a] - x[b]
            val dy = y[a] - y[b]
            val l = hypot(dx, dy).coerceAtLeast(1e-4f)
            tx[i] = dx / l
            ty[i] = dy / l
            // Mondo con la y verso il basso: la destra di chi va verso (1,0) è (0,1).
            nx[i] = -ty[i]
            ny[i] = tx[i]
        }
    }

    val length: Float get() = size * STEP

    /**
     * Pista da file: null se si può correre, altrimenti cosa non va (da mostrare). Due tratti lontani
     * lungo la pista non devono avvicinarsi tanto da toccarsi (asfalto + cordoli + ghiaia): il kart
     * salterebbe da uno all'altro e i giri non tornerebbero. Niente incroci, quindi niente "otto".
     */
    fun problem(): String? {
        if (length < MIN_LENGTH) return "Pista troppo corta"
        val minD = width + 140f
        val min2 = minD * minD
        for (i in 0 until size) for (j in i + GAP until size) {
            if (size - (j - i) < GAP) continue
            val dx = x[i] - x[j]
            val dy = y[i] - y[j]
            if (dx * dx + dy * dy < min2) return "Due tratti della pista sono troppo vicini o si incrociano"
        }
        return null
    }

    fun wrap(i: Int): Int = ((i % size) + size) % size

    /** Campione più vicino cercando attorno a [from] (il kart non salta: basta una finestra piccola). */
    fun nearest(px: Float, py: Float, from: Int, span: Int = 20): Int {
        var best = from
        var bd = Float.MAX_VALUE
        for (k in -span..span) {
            val i = wrap(from + k)
            val dx = x[i] - px
            val dy = y[i] - py
            val d = dx * dx + dy * dy
            if (d < bd) {
                bd = d
                best = i
            }
        }
        return best
    }

    fun nearestGlobal(px: Float, py: Float): Int {
        var best = 0
        var bd = Float.MAX_VALUE
        for (i in 0 until size) {
            val dx = x[i] - px
            val dy = y[i] - py
            val d = dx * dx + dy * dy
            if (d < bd) {
                bd = d
                best = i
            }
        }
        return best
    }

    /** Distanza con segno dalla linea centrale (positiva = a destra). */
    fun offset(i: Int, px: Float, py: Float): Float = (px - x[i]) * nx[i] + (py - y[i]) * ny[i]

    /** Indici dei campioni con le frecce turbo. */
    val turboIdx: IntArray = def.turbo.map { (it * size).toInt().coerceIn(0, size - 1) }.toIntArray()

    /** Distanza in campioni lungo la pista, da -size/2 a size/2. */
    fun along(from: Int, to: Int): Int {
        var d = to - from
        if (d > size / 2) d -= size
        if (d < -size / 2) d += size
        return d
    }

    /**
     * Alberi attorno alla pista (x, y, misura) sempre uguali per la stessa pista: vicino al bordo,
     * mai sopra l'asfalto o la ghiaia.
     */
    fun scenery(max: Int = 220): FloatArray {
        val rnd = Random(def.name.hashCode())
        val out = ArrayList<Float>()
        var tries = 0
        while (out.size / 3 < max && tries < max * 12) {
            tries++
            val px = 60f + rnd.nextFloat() * (world - 120f)
            val py = 60f + rnd.nextFloat() * (world - 120f)
            val i = nearestGlobal(px, py)
            val d = abs(offset(i, px, py)).coerceAtLeast(hypot(x[i] - px, y[i] - py))
            if (d > width / 2 + 70f && d < width / 2 + 420f) {
                out += px
                out += py
                out += 0.8f + rnd.nextFloat() * 0.5f
            }
        }
        return out.toFloatArray()
    }

    companion object {
        const val STEP = 8f
        /** Lunghezza minima di una pista (unità del mondo): sotto è un giro di pochi secondi. */
        const val MIN_LENGTH = 3000f
        /** Campioni lungo la pista oltre i quali due punti contano come "tratti diversi" (~480 unità). */
        const val GAP = 60

        /** Curva chiusa che passa per i punti: coppie x,y una dopo l'altra. */
        private fun catmullRom(p: List<FloatArray>): FloatArray {
            val n = p.size
            val out = FloatArray(n * SUB * 2)
            var o = 0
            for (i in 0 until n) {
                val p0 = p[(i - 1 + n) % n]
                val p1 = p[i]
                val p2 = p[(i + 1) % n]
                val p3 = p[(i + 2) % n]
                for (k in 0 until SUB) {
                    val t = k.toFloat() / SUB
                    val t2 = t * t
                    val t3 = t2 * t
                    for (c in 0..1) {
                        out[o++] = 0.5f * (2f * p1[c] + (-p0[c] + p2[c]) * t +
                            (2f * p0[c] - 5f * p1[c] + 4f * p2[c] - p3[c]) * t2 +
                            (-p0[c] + 3f * p1[c] - 3f * p2[c] + p3[c]) * t3)
                    }
                }
            }
            return out
        }

        private const val SUB = 60
    }
}
