package it.brm4t.desktopmode.presentation

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Oggetto a bordo pista. [kind]: [KartScenery.VEG] (vegetazione del tema, [variant] 0–3),
 * TYRE (barriera di gomme), BOARD (cartellone), LAMP (lampione: [gx], [gy] = dove illumina la
 * strada), STAND (tribuna). [lod] 0..1: con meno dettaglio si disegnano solo quelli con lod basso.
 */
class KartProp(
    val kind: Int, val x: Float, val y: Float, val size: Float, val variant: Int, val lod: Float,
    val gx: Float = x, val gy: Float = y,
)

/** Bordo pista generato dalla geometria: sempre uguale per la stessa pista, mai sull'asfalto o sulla ghiaia. */
object KartScenery {
    /**
     * Oltre metà strada, fin dove un kart può arrivare: barriera invisibile ([KartRace.BARRIER]) +
     * raggio del kart + margine per le piante più larghe.
     */
    const val REACH = KartRace.BARRIER + 60f
    const val VEG = 0
    const val TYRE = 1
    const val BOARD = 2
    const val LAMP = 3
    const val STAND = 4

    /** Distanza minima dalla linea centrale (oltre metà strada) per ogni tipo: gomme e lampioni stanno vicini. */
    private fun margin(kind: Int) = when (kind) {
        TYRE -> 40f
        LAMP -> 20f
        BOARD -> 90f
        STAND -> 130f
        else -> 100f
    }

    fun build(t: KartTrack, maxVeg: Int = 300): List<KartProp> {
        val rnd = Random(t.def.name.hashCode() * 31 + 7)
        val out = ArrayList<KartProp>()
        val hw = t.width / 2
        fun free(kind: Int, x: Float, y: Float): Boolean {
            if (x < 40f || y < 40f || x > t.world - 40f || y > t.world - 40f) return false
            val i = t.nearestGlobal(x, y)
            return hypot(t.x[i] - x, t.y[i] - y) >= hw + margin(kind) - 1f
        }
        fun at(i: Int, side: Float, off: Float): FloatArray {
            val j = t.wrap(i)
            return floatArrayOf(t.x[j] + t.nx[j] * side * off, t.y[j] + t.ny[j] * side * off)
        }
        // Gomme all'esterno delle curve (dove si esce di pista).
        var i = 0
        while (i < t.size) {
            val a = t.wrap(i - 10)
            val b = t.wrap(i + 10)
            val cross = t.tx[a] * t.ty[b] - t.ty[a] * t.tx[b]
            if (abs(cross) > 0.1f) {
                val toC = t.nx[i] * (t.tx[b] - t.tx[a]) + t.ny[i] * (t.ty[b] - t.ty[a])
                val p = at(i, if (toC > 0f) -1f else 1f, hw + 64f)
                if (free(TYRE, p[0], p[1])) out += KartProp(TYRE, p[0], p[1], 1f, (i / 3) % 2, 0f)
            }
            i += 3
        }
        // Cartelloni a lati alterni.
        for (k in 0 until 6) {
            val p = at(((k + 0.5f) / 6f * t.size).toInt(), if (k % 2 == 1) 1f else -1f, hw + 130f)
            if (free(BOARD, p[0], p[1])) out += KartProp(BOARD, p[0], p[1], 1f, k % 2, 0f)
        }
        // Lampioni a lati alterni; illuminano la strada accanto.
        for (k in 0 until 20) {
            val idx = (k / 20f * t.size).toInt() + 12
            val side = if (k % 2 == 1) 1f else -1f
            val p = at(idx, side, hw + 36f)
            val g = at(idx, side, hw - 30f)
            if (free(LAMP, p[0], p[1])) out += KartProp(LAMP, p[0], p[1], 1f, 0, 0f, g[0], g[1])
        }
        // Tribune: dopo il traguardo e prima.
        for ((idx, side) in listOf(28 to 1f, t.size - 70 to -1f)) {
            val p = at(idx, side, hw + 170f)
            if (free(STAND, p[0], p[1])) out += KartProp(STAND, p[0], p[1], 1f, 0, 0f)
        }
        // Vegetazione: vicino alla pista, lontano dagli altri oggetti.
        val fixed = out.toList()
        var veg = 0
        var tries = 0
        while (veg < maxVeg && tries < maxVeg * 16) {
            tries++
            val x = 60f + rnd.nextFloat() * (t.world - 120f)
            val y = 60f + rnd.nextFloat() * (t.world - 120f)
            val n = t.nearestGlobal(x, y)
            val d = hypot(t.x[n] - x, t.y[n] - y)
            if (d < hw + 100f || d > hw + 620f) continue
            if (fixed.any { hypot(it.x - x, it.y - y) < if (it.kind == STAND) 220f else 60f }) continue
            val r = rnd.nextFloat()
            val size = 0.75f + rnd.nextFloat() * 0.6f
            val variant = if (r < 0.3f) 0 else if (r < 0.55f) 1 else if (r < 0.85f) 2 else 3
            // Quella che un kart può toccare è solida: si disegna sempre (lod 0), anche col dettaglio
            // basso, altrimenti ci si scontrerebbe con piante invisibili.
            val lod = rnd.nextFloat()
            out += KartProp(VEG, x, y, size, variant, if (d < hw + REACH) 0f else lod)
            veg++
        }
        return out
    }

    /**
     * Raggio d'urto (unità del mondo) di un oggetto del bordo pista: le sagome sono disegnate sempre
     * di fronte alla camera, quindi si urta il "piede" (tronco, palo, pila di gomme), non la chioma.
     */
    private fun radius(o: KartProp, theme: KartTheme): Float = o.size * when (o.kind) {
        TYRE -> 15f
        LAMP -> 6f
        BOARD -> 34f
        STAND -> 110f
        else -> when (theme.veg[o.variant]) {
            KartTheme.Veg.ROCK -> 26f
            KartTheme.Veg.BUSH -> 22f
            KartTheme.Veg.CACTUS -> 11f
            else -> 9f // tronco di albero e pino
        }
    }

    /**
     * Ostacoli della gara per la grafica in uso: [theme] null = grafica di prima (alberi di
     * [KartTrack.scenery]); con un tema gli oggetti di [build] + i piloni dell'arco del traguardo.
     * [props] false = bordo pista spento nella Grafica: nessun ostacolo (non si urta ciò che non si vede).
     */
    fun obstacles(t: KartTrack, theme: KartTheme?, props: Boolean): KartObstacles {
        val xs = ArrayList<Float>()
        val ys = ArrayList<Float>()
        val rs = ArrayList<Float>()
        val hw = t.width / 2
        fun add(x: Float, y: Float, r: Float) {
            // Solo quelli raggiungibili: gli altri non servono ai conti.
            val i = t.nearestGlobal(x, y)
            if (hypot(t.x[i] - x, t.y[i] - y) - r > hw + KartRace.BARRIER + KartRace.KART_R) return
            xs += x
            ys += y
            rs += r
        }
        if (theme == null) {
            val tr = t.scenery()
            for (j in 0 until tr.size / 3) add(tr[j * 3], tr[j * 3 + 1], 8f * tr[j * 3 + 2])
        } else if (props) {
            for (o in build(t)) add(o.x, o.y, radius(o, theme))
            // Piloni dell'arco (come in KartRenderer.drawArch).
            val off = hw + ARCH_OFF
            add(t.x[0] + t.nx[0] * off, t.y[0] + t.ny[0] * off, 7f)
            add(t.x[0] - t.nx[0] * off, t.y[0] - t.ny[0] * off, 7f)
        }
        return KartObstacles(xs.toFloatArray(), ys.toFloatArray(), rs.toFloatArray(), t.world)
    }

    /** Distanza dei piloni dell'arco del traguardo oltre metà strada. */
    const val ARCH_OFF = 26f
}

/**
 * Ostacoli rotondi fissi, raccolti in una griglia di celle di [CELL] unità: ogni kart controlla solo
 * le celle attorno a sé (centinaia di oggetti × 4 kart × 120 passi al secondo sarebbero troppi).
 * Kotlin puro.
 */
class KartObstacles(val x: FloatArray, val y: FloatArray, val r: FloatArray, world: Float) {
    private val cols = (world / CELL).toInt() + 1
    /** Per ogni cella: inizio in [items] (celle in fila, [start] ha una voce in più). */
    private val start = IntArray(cols * cols + 1)
    private val items = IntArray(x.size)
    val size get() = x.size

    init {
        // Conteggio per cella, poi somme progressive e riempimento (niente liste per cella).
        val cell = IntArray(x.size) { cellOf(x[it], y[it]) }
        for (c in cell) start[c + 1]++
        for (i in 1 until start.size) start[i] += start[i - 1]
        val fill = start.copyOf()
        for (i in cell.indices) items[fill[cell[i]]++] = i
    }

    private fun cellOf(px: Float, py: Float): Int {
        val cx = (px / CELL).toInt().coerceIn(0, cols - 1)
        val cy = (py / CELL).toInt().coerceIn(0, cols - 1)
        return cy * cols + cx
    }

    /**
     * Spinge fuori il kart [k] dagli ostacoli che tocca: la parte di velocità verso l'ostacolo si
     * perde (ne torna indietro un poco) e si rallenta. true = c'è stato un urto.
     */
    fun collide(k: Kart): Boolean {
        val cx = (k.x / CELL).toInt()
        val cy = (k.y / CELL).toInt()
        var hit = false
        // Gli oggetti più grandi (tribune, 110) stanno in una cella sola: ±1 cella basta (CELL ≥ 110 + 13 + 110).
        for (gy in cy - 1..cy + 1) {
            if (gy !in 0 until cols) continue
            for (gx in cx - 1..cx + 1) {
                if (gx !in 0 until cols) continue
                val c = gy * cols + gx
                for (s in start[c] until start[c + 1]) {
                    val i = items[s]
                    val dx = k.x - x[i]
                    val dy = k.y - y[i]
                    val min = r[i] + KartRace.KART_R
                    val d2 = dx * dx + dy * dy
                    if (d2 >= min * min) continue
                    val d = kotlin.math.sqrt(d2).coerceAtLeast(0.01f)
                    val nx = dx / d
                    val ny = dy / d
                    k.x = x[i] + nx * min
                    k.y = y[i] + ny * min
                    val vn = k.vx * nx + k.vy * ny
                    if (vn < 0f) {
                        // Via la velocità contro l'ostacolo, più un piccolo rimbalzo; quella di lato resta in parte.
                        k.vx -= nx * vn * (1f + BOUNCE)
                        k.vy -= ny * vn * (1f + BOUNCE)
                        k.vx *= GRIP
                        k.vy *= GRIP
                        hit = true
                    }
                }
            }
        }
        return hit
    }

    companion object {
        const val CELL = 256f
        const val BOUNCE = 0.3f
        /** Velocità che resta (di lato) dopo un urto. */
        const val GRIP = 0.7f
        val EMPTY = KartObstacles(FloatArray(0), FloatArray(0), FloatArray(0), 1000f)
    }
}

/**
 * Effetti che non cambiano la gara: campo visivo che si allarga con la velocità, scossa negli urti,
 * rimbalzo del kart, particelle (fumo in derapata, scintille, polvere fuori pista).
 * Si aggiorna una volta per fotogramma (non per riquadro). Kotlin puro.
 */
class KartFx {
    /** Fattore della focale (1 = fermo; più piccolo = campo visivo più largo). */
    val fov = FloatArray(MAX_KARTS) { 1f }
    /** Secondi di scossa che restano. */
    val shake = FloatArray(MAX_KARTS)
    /** Fase del rimbalzo (cresce con la strada fatta). */
    val bounce = FloatArray(MAX_KARTS)
    private val lastSpeed = FloatArray(MAX_KARTS)
    private val lastStun = BooleanArray(MAX_KARTS)
    /** Muso disegnato: segue quello della fisica ammorbidito (all'uscita dalla derapata il muso gira di colpo). */
    val yaw = FloatArray(MAX_KARTS)
    private val yawSet = BooleanArray(MAX_KARTS)
    /** Secondi dall'inizio dell'ultima derapata (saltino e girata) e suo lato. */
    private val hopT = FloatArray(MAX_KARTS) { 10f }
    private val hopDir = FloatArray(MAX_KARTS)
    private val lastDrift = BooleanArray(MAX_KARTS)

    /** Altezza del saltino a inizio derapata (unità del mondo). */
    fun hopHeight(i: Int): Float {
        val t = hopT[i]
        return if (t < HOP_TIME) sin(PI.toFloat() * t / HOP_TIME) * HOP_HEIGHT else 0f
    }

    /** Girata in più verso il lato della derapata durante il saltino (radianti), poi resta la scivolata vera. */
    fun hopYaw(i: Int): Float {
        val t = hopT[i]
        val env = if (t < HOP_KICK_IN) t / HOP_KICK_IN else maxOf(0f, 1f - (t - HOP_KICK_IN) / HOP_KICK_OUT)
        return hopDir[i] * HOP_YAW * env
    }

    // Particelle (array paralleli: niente oggetti a ogni fotogramma).
    val px = FloatArray(CAP)
    val py = FloatArray(CAP)
    val pz = FloatArray(CAP)
    private val vx = FloatArray(CAP)
    private val vy = FloatArray(CAP)
    private val vz = FloatArray(CAP)
    val life = FloatArray(CAP)
    val max = FloatArray(CAP)
    val size = FloatArray(CAP)
    val kind = IntArray(CAP)
    /** Livello della derapata per le scintille (1–3: colore). */
    val level = IntArray(CAP)
    var count = 0
        private set
    private val rnd = Random(3)

    fun clear() {
        count = 0
        fov.fill(1f)
        shake.fill(0f)
        lastSpeed.fill(0f)
        lastStun.fill(false)
        yawSet.fill(false)
        hopT.fill(10f)
        lastDrift.fill(false)
    }

    fun update(r: KartRace, dt: Float, particles: Boolean) {
        if (dt <= 0f) return
        val n = min(r.karts.size, MAX_KARTS)
        for (i in 0 until n) {
            val k = r.karts[i]
            val sp = k.speed
            val target = 1f - 0.1f * min(1.3f, abs(k.forward) / r.maxSpeed) - if (k.boost > 0f) 0.07f else 0f
            fov[i] += (target - fov[i]) * min(1f, dt * 3f)
            bounce[i] += dt * sp * 0.06f
            // Urto: la velocità cambia di colpo (frenare o andare sul prato non arriva a tanto).
            val dv = abs(sp - lastSpeed[i])
            if (dv > BUMP) shake[i] = maxOf(shake[i], min(0.35f, dv / 400f))
            lastSpeed[i] = sp
            val stun = k.stun > 0f
            if (stun && !lastStun[i]) shake[i] = maxOf(shake[i], 0.3f)
            lastStun[i] = stun
            shake[i] = maxOf(0f, shake[i] - dt)
            if (!yawSet[i]) {
                yaw[i] = k.a
                yawSet[i] = true
            }
            var d = (k.a - yaw[i]) % TAU
            if (d > PI) d -= TAU
            if (d < -PI) d += TAU
            yaw[i] += d * min(1f, dt * 14f)
            if (k.drifting && !lastDrift[i]) {
                hopT[i] = 0f
                hopDir[i] = k.driftDir
            } else {
                hopT[i] = min(10f, hopT[i] + dt)
            }
            lastDrift[i] = k.drifting
            if (particles) emit(k, dt)
        }
        // Avanti le particelle; quelle finite prendono il posto dell'ultima.
        var j = 0
        while (j < count) {
            life[j] -= dt
            if (life[j] <= 0f) {
                copy(count - 1, j)
                count--
                continue
            }
            px[j] += vx[j] * dt
            py[j] += vy[j] * dt
            pz[j] = maxOf(0f, pz[j] + vz[j] * dt)
            if (kind[j] == SPARK) {
                vz[j] -= 400f * dt
            } else {
                val d = 1f - min(1f, dt * 2.5f)
                vx[j] *= d
                vy[j] *= d
            }
            j++
        }
    }

    private fun emit(k: Kart, dt: Float) {
        val fx = cos(k.a)
        val fy = sin(k.a)
        // Quantità per secondo (indipendente dagli fps). Fumo anche nel testacoda e con le ruote che slittano al via.
        if ((k.drifting || k.slide > 0f || k.spin > 0f) && !k.done) {
            for (side in SIDES) {
                if (rnd.nextFloat() < dt * 40f) {
                    add(SMOKE, k.x - fx * 12f - fy * 12f * side, k.y - fy * 12f + fx * 12f * side, 3f,
                        (rnd.nextFloat() - 0.5f) * 30f - k.vx * 0.1f, (rnd.nextFloat() - 0.5f) * 30f - k.vy * 0.1f, 18f, 0.7f, 6f, 0)
                }
            }
            val lv = KartRace.driftLevel(k.driftT)
            if (lv > 0) repeat(2) {
                if (rnd.nextFloat() < dt * 60f) {
                    val side = if (rnd.nextBoolean()) -1f else 1f
                    add(SPARK, k.x - fx * 14f - fy * 11f * side, k.y - fy * 14f + fx * 11f * side, 2f,
                        (rnd.nextFloat() - 0.5f) * 160f, (rnd.nextFloat() - 0.5f) * 160f, 60f + rnd.nextFloat() * 80f, 0.3f, 1.4f + 0.4f * lv, lv)
                }
            }
        }
        if (k.off && k.speed > 120f && rnd.nextFloat() < dt * 45f) {
            add(DUST, k.x - fx * 14f, k.y - fy * 14f, 2f, (rnd.nextFloat() - 0.5f) * 40f, (rnd.nextFloat() - 0.5f) * 40f, 25f, 0.9f, 8f, 0)
        }
    }

    private fun add(kd: Int, x: Float, y: Float, z: Float, ax: Float, ay: Float, az: Float, l: Float, s: Float, lv: Int) {
        // Pieno: si sostituisce la più vecchia (la prima).
        val j = if (count < CAP) count++ else 0
        kind[j] = kd
        px[j] = x
        py[j] = y
        pz[j] = z
        vx[j] = ax
        vy[j] = ay
        vz[j] = az
        life[j] = l
        max[j] = l
        size[j] = s
        level[j] = lv
    }

    private fun copy(from: Int, to: Int) {
        kind[to] = kind[from]
        px[to] = px[from]
        py[to] = py[from]
        pz[to] = pz[from]
        vx[to] = vx[from]
        vy[to] = vy[from]
        vz[to] = vz[from]
        life[to] = life[from]
        max[to] = max[from]
        size[to] = size[from]
        level[to] = level[from]
    }

    companion object {
        const val MAX_KARTS = 4
        const val CAP = 300
        const val SMOKE = 0
        const val SPARK = 1
        const val DUST = 2
        /** Cambio di velocità in un fotogramma che conta come urto. */
        const val BUMP = 70f
        /** Saltino a inizio derapata: durata (s) e altezza (unità del mondo). */
        const val HOP_TIME = 0.28f
        const val HOP_HEIGHT = 7f
        /** Girata del saltino: quanto (radianti), in quanto arriva e in quanto lascia il posto alla scivolata. */
        const val HOP_YAW = 0.3f
        const val HOP_KICK_IN = 0.12f
        const val HOP_KICK_OUT = 0.4f
        private const val TAU = (2 * PI).toFloat()
        private val SIDES = floatArrayOf(-1f, 1f)
    }
}
