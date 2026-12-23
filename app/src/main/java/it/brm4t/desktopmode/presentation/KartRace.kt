package it.brm4t.desktopmode.presentation

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/** Scelte del gioco (menu di Curva): velocità massima e sensibilità della derapata. */
object KartSettings {
    val SPEEDS = listOf("Tranquilla" to 450f, "Normale" to 600f, "Veloce" to 760f, "Pazza" to 920f)
    val DRIFTS = listOf("Morbida" to 0.7f, "Media" to 1f, "Decisa" to 1.35f)
}

/** Comandi di un kart per un passo di fisica. L'acceleratore è sempre acceso ([gas] lo usano solo i robot). */
class KartInput {
    /** -1 (sinistra) .. 1 (destra). */
    var steer = 0f
    /** Ci si ferma e si resta fermi. */
    var brake = false
    /** Frena e poi va indietro. */
    var reverse = false
    var drift = false
    var gas = true

    fun clear() {
        steer = 0f
        brake = false
        reverse = false
        drift = false
        gas = true
    }
}

class Kart(val name: String, val bot: Boolean, val skill: Float, val lane: Float) {
    var x = 0f
    var y = 0f
    /** Direzione (radianti, mondo con la y verso il basso). */
    var a = 0f
    var vx = 0f
    var vy = 0f
    /** Sterzo applicato (segue il comando con un piccolo ritardo). */
    var steer = 0f
    var idx = 0
    var prevIdx = -1
    /** Giro in corso: 0 prima del via, 1 dopo il primo passaggio sul traguardo. */
    var lap = 0
    var maxLap = 0
    /** Tempo d'arrivo (secondi dal via); -1 = ancora in gara. */
    var finish = -1f
    var lapStart = 0f
    var bestLap = -1f
    var boost = 0f
    var driftT = 0f
    var drifting = false
    var off = false
    val done get() = finish >= 0f
    val speed get() = hypot(vx, vy)
    /** Velocità lungo la direzione del kart (negativa in retromarcia). */
    val forward get() = vx * cos(a) + vy * sin(a)
}

/**
 * Una gara di Curva: fisica arcade a passo fisso ([STEP]), robot che seguono la linea centrale,
 * giri contati passando sul traguardo (anche all'indietro: si toglie il giro), classifica.
 *
 * Kotlin puro (niente Android): si prova con i test unitari.
 */
class KartRace(
    val track: KartTrack,
    val maxSpeed: Float,
    val driftSens: Float,
    val laps: Int,
    names: List<String>,
    /** Quanti kart guidano persone (i primi); gli altri sono robot. */
    humans: Int,
) {
    enum class Phase { COUNTDOWN, RACE, FINISHED }

    var phase = Phase.COUNTDOWN
        private set
    /** Secondi dal via (negativi durante il conto alla rovescia). */
    var time = -COUNTDOWN
        private set
    val karts: List<Kart> = names.mapIndexed { i, n ->
        Kart(n, bot = i >= humans, skill = BOT_SKILL[i % BOT_SKILL.size], lane = (i - (names.size - 1) / 2f) * 18f)
    }
    /** Comandi delle persone (indice = kart). */
    val inputs = List(karts.size) { KartInput() }
    private val botInputs = List(karts.size) { KartInput() }
    val finishOrder = ArrayList<Kart>()
    private var acc = 0f

    init {
        val n = track.size
        karts.forEachIndexed { i, k ->
            // Griglia a due file dietro al traguardo.
            val s = track.wrap(n - 6 - (i / 2) * 6)
            val side = (if (i % 2 == 1) 1f else -1f) * 28f
            k.x = track.x[s] + track.nx[s] * side
            k.y = track.y[s] + track.ny[s] * side
            k.a = atan2(track.ty[s], track.tx[s])
            k.idx = s
        }
    }

    /** Avanza di [dt] secondi reali (in passi fissi: la fisica non dipende dai fotogrammi). */
    fun update(dt: Float) {
        acc += dt.coerceIn(0f, 0.1f)
        while (acc >= STEP) {
            acc -= STEP
            step(STEP)
        }
    }

    fun step(h: Float) {
        time += h
        if (phase == Phase.COUNTDOWN && time >= 0f) phase = Phase.RACE
        karts.forEachIndexed { i, k ->
            val inp = if (k.bot) botInput(k, botInputs[i]) else inputs[i]
            physics(k, inp, h)
        }
        collide()
        if (phase == Phase.RACE && karts.filter { !it.bot }.let { it.isNotEmpty() && it.all { k -> k.done } }) {
            phase = Phase.FINISHED
        }
    }

    /** Classifica: prima chi è arrivato (in ordine), poi chi è più avanti. */
    fun ranks(): List<Kart> = karts.sortedByDescending { progress(it) }

    private fun progress(k: Kart): Float =
        if (k.done) 1e9f - k.finish else (k.lap * track.size + k.idx).toFloat()

    // ------------------------------------------------------------------ Robot

    private fun botInput(k: Kart, inp: KartInput): KartInput {
        val t = track.wrap(k.idx + 16)
        val gx = track.x[t] + track.nx[t] * k.lane
        val gy = track.y[t] + track.ny[t] * k.lane
        var d = atan2(gy - k.y, gx - k.x) - k.a
        d = atan2(sin(d), cos(d))
        val v = k.speed
        inp.steer = (d * 2.6f).coerceIn(-1f, 1f)
        inp.gas = v < maxSpeed * k.skill
        inp.brake = abs(d) > 0.7f && v > 380f * maxSpeed / 600f
        inp.reverse = false
        inp.drift = false
        return inp
    }

    // ------------------------------------------------------------------ Fisica

    private fun physics(k: Kart, inp: KartInput, dt: Float) {
        val fx = cos(k.a)
        val fy = sin(k.a)
        var s = k.vx * fx + k.vy * fy
        var lat = k.vx * -fy + k.vy * fx
        k.steer += (inp.steer - k.steer) * min(1f, dt * 12f)

        // Pista o prato: distanza dal campione più vicino.
        k.idx = track.nearest(k.x, k.y, k.idx)
        val offset = track.offset(k.idx, k.x, k.y)
        k.off = abs(offset) > track.width / 2 + 6f
        val vmax = (if (k.off) maxSpeed * 0.5f else maxSpeed) * (if (k.boost > 0f) 1.3f else 1f)

        // Acceleratore sempre acceso; Freno = ci si ferma e si resta fermi; Retro = frena e poi indietro.
        val racing = phase != Phase.COUNTDOWN && (!k.done || k.bot)
        val accel = ACC * (maxSpeed / 600f)
        if (racing && inp.gas && !inp.brake && !inp.reverse) {
            s += accel * dt * (if (k.boost > 0f) 1.8f else 1f) * max(0f, 1f - s / vmax)
        }
        if (s > vmax) s += (vmax - s) * min(1f, dt * 3f)
        if (inp.brake) s = sign(s) * max(0f, abs(s) - BRAKE * dt)
        if (racing && inp.reverse) s = if (s > 0f) max(0f, s - BRAKE * dt) else max(-REVERSE_MAX, s - 380f * dt)
        if (k.done && !k.bot) s *= exp(-dt * 1.2f)
        s *= exp(-dt * (if (k.off) 0.9f else 0.15f))

        // Derapata: si tiene premuto in curva; più sterzo e meno aderenza; al rilascio, spinta.
        val wantDrift = inp.drift && abs(k.steer) > 0.3f && s > maxSpeed * 0.4f
        if (wantDrift) {
            k.drifting = true
            k.driftT += dt
        } else {
            if (k.drifting && k.driftT > DRIFT_CHARGE) k.boost = min(1.2f, 0.3f + k.driftT * 0.4f)
            k.drifting = false
            k.driftT = 0f
        }
        // In retromarcia lo sterzo si inverte, come in auto (s negativa).
        k.a += k.steer * TURN * dt * (s / 220f).coerceIn(-1f, 1f) * (if (k.drifting) 1f + 0.45f * driftSens else 1f)
        lat *= exp(-dt * (if (k.drifting) 2.2f / driftSens else 11f))
        if (k.drifting) lat -= k.steer * s * 0.5f * driftSens * dt

        // Frecce turbo sull'asfalto.
        for (ti in track.turboIdx) {
            if (abs(track.along(ti, k.idx)) < 4 && abs(offset) < 34f) k.boost = max(k.boost, 0.9f)
        }
        if (k.boost > 0f) k.boost -= dt

        val nfx = cos(k.a)
        val nfy = sin(k.a)
        k.vx = nfx * s - nfy * lat
        k.vy = nfy * s + nfx * lat
        k.x += k.vx * dt
        k.y += k.vy * dt

        // Barriera invisibile lontano dalla pista.
        if (abs(offset) > track.width / 2 + 240f) {
            val sg = sign(offset)
            k.x -= track.nx[k.idx] * sg * 6f
            k.y -= track.ny[k.idx] * sg * 6f
            k.vx *= 0.9f
            k.vy *= 0.9f
        }
        countLap(k)
    }

    /** Giri: passaggio sul traguardo (campione 0) in avanti o all'indietro. */
    internal fun countLap(k: Kart) {
        val n = track.size
        if (k.prevIdx >= 0) {
            if (k.prevIdx > n * 0.8f && k.idx < n * 0.2f) {
                k.lap++
                if (k.lap > k.maxLap) {
                    // Giro nuovo (non uno già fatto e perso andando all'indietro).
                    if (k.maxLap >= 1 && time > 0f) {
                        val t = time - k.lapStart
                        if (k.bestLap < 0f || t < k.bestLap) k.bestLap = t
                    }
                    k.maxLap = k.lap
                    k.lapStart = max(0f, time)
                }
            }
            if (k.prevIdx < n * 0.2f && k.idx > n * 0.8f) k.lap--
        }
        k.prevIdx = k.idx
        if (!k.done && k.lap > laps && phase != Phase.COUNTDOWN) {
            k.finish = time
            finishOrder += k
        }
    }

    private fun collide() {
        for (i in karts.indices) for (j in i + 1 until karts.size) {
            val a = karts[i]
            val b = karts[j]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val d = hypot(dx, dy)
            if (d > 0f && d < KART_R * 2) {
                val nx = dx / d
                val ny = dy / d
                val push = (KART_R * 2 - d) / 2
                a.x -= nx * push
                a.y -= ny * push
                b.x += nx * push
                b.y += ny * push
                val rv = (b.vx - a.vx) * nx + (b.vy - a.vy) * ny
                if (rv < 0f) {
                    a.vx += nx * rv * 0.6f
                    a.vy += ny * rv * 0.6f
                    b.vx -= nx * rv * 0.6f
                    b.vy -= ny * rv * 0.6f
                }
            }
        }
    }

    companion object {
        const val STEP = 1f / 120f
        const val COUNTDOWN = 3f
        const val ACC = 520f
        const val TURN = 2.5f
        const val BRAKE = 1000f
        const val REVERSE_MAX = 220f
        const val DRIFT_CHARGE = 0.6f
        const val KART_R = 13f
        /** Velocità dei robot rispetto al massimo: il giocatore può vincere senza essere perfetto. */
        private val BOT_SKILL = floatArrayOf(1f, 0.93f, 0.9f, 0.96f)
    }
}
