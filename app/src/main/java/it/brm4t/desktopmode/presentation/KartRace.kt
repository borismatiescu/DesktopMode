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
import kotlin.random.Random

/** Scelte del gioco (menu di Curva): velocità massima, sensibilità della derapata, livello dei robot. */
object KartSettings {
    // Dopo la prova: la vecchia "Tranquilla" (450) è diventata "Veloce", con due più lente e due più veloci.
    val SPEEDS = listOf("Calma" to 260f, "Tranquilla" to 350f, "Veloce" to 450f, "Svelta" to 560f, "Pazza" to 680f)
    // Dopo le prove: la "Minima" di prima (0,25) è diventata la Media (predefinita), le altre in proporzione.
    val DRIFTS = listOf("Minima" to 0.11f, "Leggera" to 0.18f, "Media" to 0.25f, "Forte" to 0.32f)
    // Scelta dell'utente: i robot non escono più di pista a caso, sbagliano le curve (troppo strette o
    // troppo larghe); il livello dice quanto spesso e di quanto.
    val BOTS = listOf(
        BotLevel("Facili", speed = 0.85f, curveMiss = 0.85f, missSize = 1.2f),
        BotLevel("Normali", speed = 0.93f, curveMiss = 0.6f, missSize = 0.65f),
        BotLevel("Bravi", speed = 1f, curveMiss = 0.3f, missSize = 0.2f),
    )
}

/**
 * Livello dei robot: [speed] = frazione della velocità massima; in ogni curva con probabilità
 * [curveMiss] la sbagliano, stringendola o allargandola di [missSize] mezze larghezze di strada al
 * massimo (oltre 1 si finisce sui cordoli e sulla ghiaia, dall'interno o dall'esterno).
 */
class BotLevel(val label: String, val speed: Float, val curveMiss: Float, val missSize: Float)

/** Oggetti che si raccolgono sulla pista: uno alla volta, si usano col tasto apposito. */
enum class KartItem(val label: String) { NONE("—"), BOOST("Turbo"), BALL("Palla") }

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
    /** Usa l'oggetto (si consuma alla pressione: il gioco lo rimette a false). */
    var use = false

    fun clear() {
        steer = 0f
        brake = false
        reverse = false
        drift = false
        gas = true
        use = false
    }
}

/**
 * Un kart. [bot] può cambiare in gara: l'amico che perde il collegamento lascia guidare il robot
 * finché non rientra.
 */
class Kart(var name: String, var bot: Boolean, val skill: Float, val lane: Float) {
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
    /** Tempo dell'ultimo giro completato (-1 = nessuno ancora). */
    var lastLap = -1f
    /** Da quanti secondi si va contromano (0 = nel verso giusto). */
    var wrongT = 0f
    var boost = 0f
    /** Quanto spinge il turbo in corso (moltiplica la velocità massima). */
    var boostMul = 1.3f
    var driftT = 0f
    var drifting = false
    /** Lato della derapata in corso (-1 sinistra, 1 destra): resta quello d'inizio. */
    var driftDir = 0f
    var off = false
    var item = KartItem.NONE
    /** Ritardo della camera rispetto al muso (radianti): si azzera da solo dopo l'uscita dalla derapata. */
    var camLag = 0f
    /** Secondi che mancano perché lo sterzo torni del tutto dopo una derapata (0 = sterzo normale). */
    var exitT = 0f
    /** Colpito da una palla: fermo finché non torna a 0. */
    var stun = 0f
    // Robot: se è in una curva, corsia sbagliata scelta entrando (0 = la fa bene) e quanto la segue ora
    // (0..1, cresce e cala piano); tempo con l'oggetto in mano.
    internal var inCurve = false
    internal var mistakeSide = 0f
    internal var mistakeT = 0f
    internal var itemT = 0f
    val done get() = finish >= 0f
    val speed get() = hypot(vx, vy)
    /** Velocità lungo la direzione del kart (negativa in retromarcia). */
    val forward get() = vx * cos(a) + vy * sin(a)
}

/** Oggetto da raccogliere: sparisce quando lo si prende e torna dopo [KartRace.PICKUP_RESPAWN] secondi. */
class KartPickup(val x: Float, val y: Float) {
    var respawn = 0f
    val active get() = respawn <= 0f
}

/** Palla lanciata: va avanti, punta il kart più vicino davanti a sé e lo ferma per mezzo secondo. */
class KartBall(var x: Float, var y: Float, var a: Float, val owner: Int, val speed: Float) {
    var life = KartRace.BALL_LIFE
    var idx = 0
}

/**
 * Una gara di Curva: fisica arcade a passo fisso ([STEP]), robot che seguono la linea centrale,
 * oggetti da raccogliere, giri contati passando sul traguardo (anche all'indietro: si toglie il giro),
 * classifica.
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
    val bots: BotLevel = KartSettings.BOTS[1],
    seed: Long = System.nanoTime(),
) {
    enum class Phase { COUNTDOWN, RACE, FINISHED }

    private val rnd = Random(seed)

    var phase = Phase.COUNTDOWN
        private set
    /** Secondi dal via (negativi durante il conto alla rovescia). */
    var time = -COUNTDOWN
        private set
    val karts: List<Kart> = names.mapIndexed { i, n ->
        Kart(n, bot = i >= humans, skill = BOT_SKILL[i % BOT_SKILL.size], lane = (i - (names.size - 1) / 2f) * track.width * 0.13f)
    }
    /** Comandi delle persone (indice = kart). */
    val inputs = List(karts.size) { KartInput() }
    private val botInputs = List(karts.size) { KartInput() }
    val finishOrder = ArrayList<Kart>()
    val pickups = ArrayList<KartPickup>()
    val balls = ArrayList<KartBall>()
    private var acc = 0f

    init {
        val n = track.size
        karts.forEachIndexed { i, k ->
            // Griglia a due file dietro al traguardo.
            val s = track.wrap(n - 6 - (i / 2) * 6)
            val side = (if (i % 2 == 1) 1f else -1f) * track.width * 0.2f
            k.x = track.x[s] + track.nx[s] * side
            k.y = track.y[s] + track.ny[s] * side
            k.a = atan2(track.ty[s], track.tx[s])
            k.idx = s
        }
        // File di tre oggetti di traverso alla pista.
        for (f in track.def.items) {
            val i = (f * n).toInt().coerceIn(0, n - 1)
            for (o in floatArrayOf(-0.28f, 0f, 0.28f)) {
                pickups += KartPickup(track.x[i] + track.nx[i] * o * track.width, track.y[i] + track.ny[i] * o * track.width)
            }
        }
    }

    /**
     * Quanto e da che parte gira la pista poco più avanti di [i] (positivo = a destra): prodotto
     * vettoriale fra le direzioni a ~60 e ~380 unità.
     */
    internal fun bendAhead(i: Int): Float {
        val a = track.wrap(i + 8)
        val b = track.wrap(i + 48)
        return track.tx[a] * track.ty[b] - track.ty[a] * track.tx[b]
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
        ranksCache = null
        time += h
        if (phase == Phase.COUNTDOWN && time >= 0f) phase = Phase.RACE
        karts.forEachIndexed { i, k ->
            val inp = if (k.bot) botInput(i, k, botInputs[i], h) else inputs[i]
            if (inp.use) {
                useItem(i)
                inp.use = false
            }
            physics(k, inp, h)
        }
        collide()
        updatePickups(h)
        updateBalls(h)
        if (phase == Phase.RACE && karts.filter { !it.bot }.let { it.isNotEmpty() && it.all { k -> k.done } }) {
            phase = Phase.FINISHED
        }
    }

    /** Classifica: prima chi è arrivato (in ordine), poi chi è più avanti. Calcolata una volta per passo. */
    fun ranks(): List<Kart> = ranksCache ?: karts.sortedByDescending { progress(it) }.also { ranksCache = it }

    private var ranksCache: List<Kart>? = null

    private fun progress(k: Kart): Float =
        if (k.done) 1e9f - k.finish else (k.lap * track.size + k.idx).toFloat()

    // ------------------------------------------------------------------ Oggetti

    private fun updatePickups(h: Float) {
        for (p in pickups) {
            if (!p.active) {
                p.respawn -= h
                continue
            }
            for (k in karts) {
                if (k.item != KartItem.NONE || k.done) continue
                if (hypot(k.x - p.x, k.y - p.y) < PICKUP_R) {
                    k.item = if (rnd.nextFloat() < 0.55f) KartItem.BOOST else KartItem.BALL
                    k.itemT = 0f
                    p.respawn = PICKUP_RESPAWN
                    break
                }
            }
        }
    }

    /** Usa l'oggetto del kart [i]: Turbo = più veloce per un po'; Palla = lanciata in avanti. */
    fun useItem(i: Int) {
        val k = karts[i]
        if (phase == Phase.COUNTDOWN || k.stun > 0f) return
        when (k.item) {
            KartItem.NONE -> return
            KartItem.BOOST -> giveBoost(k, BOOST_ITEM, BOOST_MUL)
            KartItem.BALL -> {
                val b = KartBall(k.x + cos(k.a) * 24f, k.y + sin(k.a) * 24f, k.a, i, maxSpeed * 1.7f + max(0f, k.forward) * 0.3f)
                b.idx = k.idx
                balls += b
            }
        }
        k.item = KartItem.NONE
    }

    private fun updateBalls(h: Float) {
        val it = balls.iterator()
        while (it.hasNext()) {
            val b = it.next()
            b.life -= h
            if (b.life <= 0f) {
                it.remove()
                continue
            }
            // Bersaglio: il kart più vicino davanti alla palla (cono di ±70°), altrimenti segue la pista.
            var target: Kart? = null
            var best = BALL_SEEK
            karts.forEachIndexed { j, k ->
                if (j == b.owner || k.done) return@forEachIndexed
                val dx = k.x - b.x
                val dy = k.y - b.y
                val d = hypot(dx, dy)
                if (d < best && cos(atan2(dy, dx) - b.a) > 0.34f) {
                    best = d
                    target = k
                }
            }
            b.idx = track.nearest(b.x, b.y, b.idx)
            val goal = target?.let { atan2(it.y - b.y, it.x - b.x) } ?: run {
                val t = track.wrap(b.idx + 10)
                atan2(track.y[t] - b.y, track.x[t] - b.x)
            }
            var d = goal - b.a
            d = atan2(sin(d), cos(d))
            b.a += d.coerceIn(-BALL_TURN * h, BALL_TURN * h)
            b.x += cos(b.a) * b.speed * h
            b.y += sin(b.a) * b.speed * h
            if (abs(track.offset(b.idx, b.x, b.y)) > track.width / 2 + 200f) {
                it.remove()
                continue
            }
            val hit = karts.withIndex().firstOrNull { (j, k) -> j != b.owner && hypot(k.x - b.x, k.y - b.y) < KART_R + BALL_R }
            if (hit != null) {
                val k = hit.value
                k.stun = STUN
                k.vx = 0f
                k.vy = 0f
                k.boost = 0f
                k.drifting = false
                k.driftT = 0f
                it.remove()
            }
        }
    }

    // ------------------------------------------------------------------ Robot

    private fun botInput(i: Int, k: Kart, inp: KartInput, h: Float): KartInput {
        // Curve sbagliate: entrando in una curva il robot decide se la sbaglia e come; nei rettilinei guida pulito.
        val bend = bendAhead(k.idx)
        if (k.inCurve) {
            if (abs(bend) < CURVE_OUT) k.inCurve = false
        } else if (abs(bend) > CURVE_IN) {
            k.inCurve = true
            k.mistakeSide = 0f
            if (phase == Phase.RACE && rnd.nextFloat() < bots.curveMiss) {
                // Troppo stretta (verso l'interno, cioè dalla parte in cui gira: normale a destra se gira a
                // destra) o troppo larga; quanto: fra metà e tutto [BotLevel.missSize] mezze larghezze.
                val side = if (rnd.nextBoolean()) 1f else -1f
                k.mistakeSide = sign(bend) * side * bots.missSize * (0.5f + rnd.nextFloat() * 0.5f) * track.width / 2
            }
        }
        // Il robot si sposta piano verso la linea sbagliata (niente scatti) e dopo la curva torna sulla sua corsia.
        val target = if (k.inCurve && k.mistakeSide != 0f) 1f else 0f
        k.mistakeT += (target - k.mistakeT) * min(1f, h * 2.5f)
        val lane = k.lane + (k.mistakeSide - k.lane) * k.mistakeT
        val t = track.wrap(k.idx + 16)
        val gx = track.x[t] + track.nx[t] * lane
        val gy = track.y[t] + track.ny[t] * lane
        var d = atan2(gy - k.y, gx - k.x) - k.a
        d = atan2(sin(d), cos(d))
        val v = k.speed
        inp.steer = (d * 2.6f).coerceIn(-1f, 1f)
        inp.gas = v < maxSpeed * k.skill * bots.speed
        inp.brake = abs(d) > 0.7f && v > 380f * maxSpeed / 600f
        inp.reverse = false
        inp.drift = false
        // Oggetti: il Turbo dopo un attimo in rettilineo; la Palla quando c'è qualcuno davanti (o dopo 8 s).
        if (k.item != KartItem.NONE && phase == Phase.RACE) {
            k.itemT += h
            inp.use = when (k.item) {
                KartItem.BOOST -> k.itemT > 1f && abs(d) < 0.15f && !k.off
                KartItem.BALL -> k.itemT > 8f || karts.withIndex().any { (j, o) ->
                    j != i && !o.done && hypot(o.x - k.x, o.y - k.y) < 700f &&
                        cos(atan2(o.y - k.y, o.x - k.x) - k.a) > 0.9f
                } && k.itemT > 0.5f
                KartItem.NONE -> false
            }
        }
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
        val vmax = (if (k.off) maxSpeed * 0.5f else maxSpeed) * (if (k.boost > 0f) k.boostMul else 1f)

        if (k.stun > 0f) {
            // Colpito: fermo del tutto per mezzo secondo.
            k.stun -= dt
            k.vx = 0f
            k.vy = 0f
            k.drifting = false
            k.driftT = 0f
            countLap(k)
            return
        }

        // Acceleratore sempre acceso; Freno = ci si ferma e si resta fermi; Retro = frena e poi indietro.
        val racing = phase != Phase.COUNTDOWN && (!k.done || k.bot)
        val accel = ACC * (maxSpeed / 600f)
        if (racing && inp.gas && !inp.brake && !inp.reverse) {
            s += accel * dt * (if (k.boost > 0f) 1.8f else 1f) * max(0f, 1f - s / vmax)
        }
        // In derapata parte della velocità va di lato: il limite vale per la velocità totale (scivolare non fa andare più forte).
        val vlim = if (k.drifting && s > 1f) vmax * cos(atan2(abs(lat), s)) else vmax
        if (s > vlim) s += (vlim - s) * min(1f, dt * 3f)
        if (inp.brake) s = sign(s) * max(0f, abs(s) - BRAKE * dt)
        if (racing && inp.reverse) s = if (s > 0f) max(0f, s - BRAKE * dt) else max(-REVERSE_MAX, s - 380f * dt)
        if (k.done && !k.bot) s *= exp(-dt * 1.2f)
        s *= exp(-dt * (if (k.off) 0.9f else 0.15f))

        // Derapata: parte tenendo premuto mentre si sterza; il lato resta quello d'inizio finché si tiene
        // premuto (o si rallenta troppo). Mollando arriva il turbo del livello raggiunto.
        if (k.drifting) {
            if (!inp.drift || s < maxSpeed * 0.3f) {
                // Uscita (scelta dell'utente): il turbo parte nella direzione in cui il kart andava alla fine
                // della derapata (non dove guardava il muso, che in derapata punta verso l'interno), senza
                // perdere velocità; per [DRIFT_EXIT_HOLD] s lo sterzo non conta, poi riprende in [DRIFT_EXIT_RAMP] s.
                if (s > 0f) {
                    val turn = atan2(lat, s)
                    k.a += turn
                    // La camera in derapata guardava già in parte dove si andava (CAM_SLIP): resta ferma.
                    k.camLag -= turn * (1f - CAM_SLIP)
                    s = hypot(s, lat)
                    lat = 0f
                }
                k.exitT = DRIFT_EXIT_HOLD + DRIFT_EXIT_RAMP
                releaseDrift(k)
            } else {
                k.driftT += dt
            }
        } else if (inp.drift && abs(k.steer) > 0.3f && s > maxSpeed * 0.4f) {
            k.drifting = true
            k.driftDir = sign(k.steer)
            k.driftT = 0f
            k.exitT = 0f
        }
        // La camera raggiunge il muso in un attimo (niente scatto della visuale all'uscita dalla derapata).
        k.camLag *= exp(-dt * 12f)
        // Contromano: si avanza contro il verso della pista (non basta girarsi un attimo).
        val along = k.vx * track.tx[k.idx] + k.vy * track.ty[k.idx]
        k.wrongT = if (along < -60f && !k.done) k.wrongT + dt else 0f
        // In derapata lo sterzo dice solo quanto si curva: verso l'interno stretto, al contrario largo
        // (ma sempre dalla parte della derapata, scivolando). In retromarcia lo sterzo si inverte (s negativa).
        val turn = if (k.drifting) {
            // +1 = sterzo verso l'interno (continua a girarsi), 0 = neutro, -1 = al contrario: si va un poco
            // dall'altra parte (DRIFT_MIN negativo). Scelto dall'utente dopo due prove.
            val inward = (k.steer * k.driftDir).coerceIn(-1f, 1f)
            val amount = if (inward >= 0f) DRIFT_MID + (1f - DRIFT_MID) * inward else DRIFT_MID + (DRIFT_MID - DRIFT_MIN) * inward
            k.driftDir * amount * (1f + 0.2f * driftSens)
        } else if (k.exitT > 0f) {
            // Dopo la derapata: prima dritti, poi lo sterzo torna a poco a poco.
            val control = ((DRIFT_EXIT_RAMP - k.exitT) / DRIFT_EXIT_RAMP).coerceIn(0f, 1f)
            k.exitT -= dt
            k.steer * control
        } else {
            k.steer
        }
        k.a += turn * TURN * dt * (s / 220f).coerceIn(-1f, 1f)
        if (k.drifting && s > 0f) {
            // Scivolata vera: il muso punta verso l'interno e il kart va un po' di lato, verso l'esterno.
            // Più sterzo verso l'interno = più di traverso; al contrario meno, ma sempre dal lato d'inizio.
            val inward = (k.steer * k.driftDir).coerceIn(-1f, 1f)
            val slip = (if (inward >= 0f) SLIP_MID + (SLIP_MAX - SLIP_MID) * inward else SLIP_MID + (SLIP_MID - SLIP_MIN) * inward) *
                (0.6f + 1.6f * driftSens)
            val target = -k.driftDir * s * kotlin.math.tan(slip)
            lat += (target - lat) * min(1f, dt * SLIP_RATE)
        } else {
            lat *= exp(-dt * 11f)
        }

        // Frecce turbo sull'asfalto.
        for (ti in track.turboIdx) {
            if (abs(track.along(ti, k.idx)) < 4 && abs(offset) < track.width * 0.25f) giveBoost(k, 0.9f, BOOST_MUL)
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

    /**
     * Fine della derapata: turbo secondo il livello raggiunto (scintille piccole, medie, grandi).
     * Prima di [DRIFT_LEVELS][0] secondi niente.
     */
    private fun releaseDrift(k: Kart) {
        val level = driftLevel(k.driftT)
        if (level > 0) giveBoost(k, DRIFT_BOOST[level - 1], DRIFT_MUL[level - 1])
        k.drifting = false
        k.driftT = 0f
    }

    /** Turbo di [seconds] secondi; se ce n'è già uno più forte in corso resta la spinta più forte. */
    private fun giveBoost(k: Kart, seconds: Float, mul: Float) {
        if (k.boost <= 0f || mul >= k.boostMul) k.boostMul = mul
        k.boost = max(k.boost, seconds)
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
                        k.lastLap = t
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
            k.item = KartItem.NONE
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
        /** Secondi di derapata per i tre livelli: micro turbo, turbo, turbo pieno. */
        val DRIFT_LEVELS = floatArrayOf(0.5f, 1f, 2f)
        /** Durata del turbo per livello (secondi) e spinta (moltiplica la velocità massima). */
        val DRIFT_BOOST = floatArrayOf(0.4f, 0.75f, 1.2f)
        val DRIFT_MUL = floatArrayOf(1.2f, 1.3f, 1.42f)
        /**
         * Curva in derapata (frazione della sterzata piena, verso il lato della derapata): sterzo al contrario
         * DRIFT_MIN (negativo = un poco dall'altra parte), neutro DRIFT_MID, verso l'interno 1.
         */
        const val DRIFT_MIN = -0.1f
        // 0,1 e non 0,4 (scelto dall'utente): senza sterzo la derapata quasi non gira, si curva sterzando.
        const val DRIFT_MID = 0.1f
        /** Dopo la derapata: secondi dritti (lo sterzo non conta), poi secondi in cui lo sterzo torna del tutto. */
        const val DRIFT_EXIT_HOLD = 0.5f
        const val DRIFT_EXIT_RAMP = 0.5f
        /**
         * Scivolata in derapata (radianti fra muso e direzione di moto, con la derapata Media): sterzo al
         * contrario, neutro, verso l'interno. Si raggiunge in circa 1/[SLIP_RATE] secondi.
         */
        const val SLIP_MIN = 0.15f
        const val SLIP_MID = 0.3f
        const val SLIP_MAX = 0.42f
        const val SLIP_RATE = 5f
        /** Quanto della scivolata segue la camera in derapata (il resto si vede: il kart di traverso). */
        const val CAM_SLIP = 0.75f
        /** Curva dei robot: si entra sopra [CURVE_IN] (bendAhead), si esce sotto [CURVE_OUT]. */
        const val CURVE_IN = 0.25f
        const val CURVE_OUT = 0.12f
        /** Spinta dei turbo delle frecce e dell'oggetto. */
        const val BOOST_MUL = 1.3f

        /** Livello raggiunto dopo [t] secondi di derapata (0 = ancora fumo). */
        fun driftLevel(t: Float): Int = DRIFT_LEVELS.count { t >= it }
        const val KART_R = 13f
        const val PICKUP_R = 26f
        const val PICKUP_RESPAWN = 3f
        /** Durata del Turbo raccolto (secondi). */
        const val BOOST_ITEM = 2.2f
        const val BALL_LIFE = 4f
        const val BALL_R = 9f
        const val BALL_SEEK = 900f
        const val BALL_TURN = 2.6f
        /** Colpito dalla palla: fermo del tutto per tanti secondi. */
        const val STUN = 0.5f
        /** Velocità dei singoli robot rispetto al loro livello: non vanno tutti uguali. */
        private val BOT_SKILL = floatArrayOf(1f, 0.97f, 0.95f, 0.99f)
    }
}
