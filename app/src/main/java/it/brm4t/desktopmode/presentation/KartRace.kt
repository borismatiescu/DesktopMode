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
        // Facili 1,3 e non 1,2: da quando i cordoli contano come asfalto, con 1,2 restavano sul cordolo.
        BotLevel("Facili", speed = 0.85f, curveMiss = 0.85f, missSize = 1.3f, drift = 0.15f, catchUp = 0.03f, rocket = 0.1f),
        BotLevel("Normali", speed = 0.93f, curveMiss = 0.6f, missSize = 0.65f, drift = 0.45f, catchUp = 0.05f, rocket = 0.3f),
        BotLevel("Bravi", speed = 1f, curveMiss = 0.3f, missSize = 0.2f, drift = 0.8f, catchUp = 0.07f, rocket = 0.55f),
    )
}

/**
 * Livello dei robot: [speed] = frazione della velocità massima; in ogni curva con probabilità
 * [curveMiss] la sbagliano, stringendola o allargandola di [missSize] mezze larghezze di strada al
 * massimo (oltre 1 si finisce sui cordoli e sulla ghiaia, dall'interno o dall'esterno).
 * [drift] = probabilità di fare in derapata una curva lunga (e prendere il mini turbo all'uscita);
 * [catchUp] = quanto vanno più forte al massimo quando sono molto dietro al giocatore più avanti
 * ("elastico": la gara resta combattuta); [rocket] = probabilità della partenza a razzo.
 */
class BotLevel(
    val label: String,
    val speed: Float,
    val curveMiss: Float,
    val missSize: Float,
    val drift: Float = 0f,
    val catchUp: Float = 0f,
    val rocket: Float = 0f,
)

/**
 * Oggetti che si raccolgono sulla pista: uno alla volta, si usano col tasto apposito.
 * Scudo = protegge da una palla o da una macchia d'olio per [KartRace.SHIELD_T] secondi;
 * Olio = macchia lasciata dietro, chi ci passa sopra fa un testacoda.
 */
enum class KartItem(val label: String) { NONE("—"), BOOST("Turbo"), BALL("Palla"), SHIELD("Scudo"), OIL("Olio") }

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
    // Posizione e direzione al passo prima: il disegno sta fra le due ([KartRace.alpha]), così su
    // monitor a 75/90/144 Hz il moto non scatta (la fisica va a 120 passi al secondo).
    var px = 0f
    var py = 0f
    var pa = 0f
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
    /** Scudo attivo: secondi che restano (0 = niente). */
    var shield = 0f
    /** Testacoda sull'olio: secondi che restano; [slideDir] verso della girata, [slideA] muso all'inizio. */
    var slide = 0f
    var slideDir = 1f
    var slideA = 0f
    /** Partenza bruciata: le ruote slittano (niente spinta) per tanti secondi. */
    var spin = 0f
    /** Esito della partenza: 1 a razzo, -1 bruciata, 0 normale (per la scritta). */
    var start = 0
    /** Quando è stata premuta la derapata nel conto alla rovescia (tempo di gara; NaN = non premuta). */
    internal var startPress = Float.NaN
    // Robot: se è in una curva, corsia sbagliata scelta entrando (0 = la fa bene) e quanto la segue ora
    // (0..1, cresce e cala piano); tempo con l'oggetto in mano.
    internal var inCurve = false
    internal var mistakeSide = 0f
    internal var mistakeT = 0f
    internal var itemT = 0f
    /** Robot: questa curva la fa in derapata (deciso entrando). */
    internal var wantDrift = false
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

/** Macchia d'olio lasciata da [owner]: chi ci passa sopra fa un testacoda; dura [KartRace.OIL_LIFE] secondi. */
class KartOil(val x: Float, val y: Float, val owner: Int) {
    var age = 0f
}

/** Palla lanciata: va avanti, punta il kart più vicino davanti a sé e lo ferma per mezzo secondo. */
class KartBall(var x: Float, var y: Float, var a: Float, val owner: Int, val speed: Float) {
    var life = KartRace.BALL_LIFE
    var idx = 0
    /** Posizione al passo prima (per il disegno interpolato). */
    var px = x
    var py = y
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
    val oils = ArrayList<KartOil>()
    /**
     * Oggetti solidi del bordo pista (alberi, gomme, lampioni…): dipendono dalla grafica scelta,
     * li passa il gioco ([KartScenery.obstacles]).
     */
    var obstacles: KartObstacles = KartObstacles.EMPTY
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
            k.px = k.x
            k.py = k.y
            k.pa = k.a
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

    /**
     * Frazione del passo in corso già trascorsa (0..1): il disegno mostra lo stato a metà fra il passo
     * prima ([Kart.px]…) e l'ultimo.
     */
    val alpha: Float get() = (acc / STEP).coerceIn(0f, 1f)

    fun step(h: Float) {
        ranksCache = null
        // Riferimento dell'elastico dei robot: il giocatore vero più avanti ancora in gara (-1 = nessuno).
        leadHuman = -1f
        for (k in karts) {
            k.px = k.x
            k.py = k.y
            k.pa = k.a
            if (!k.bot && !k.done) leadHuman = max(leadHuman, progress(k))
        }
        for (b in balls) {
            b.px = b.x
            b.py = b.y
        }
        time += h
        if (phase == Phase.COUNTDOWN && time >= 0f) {
            phase = Phase.RACE
            launch()
        }
        for (i in karts.indices) {
            val k = karts[i]
            val inp = if (k.bot) botInput(i, k, botInputs[i], h) else inputs[i]
            if (phase == Phase.COUNTDOWN) {
                // Partenza a razzo: conta da quando si tiene premuta la derapata (mollando si riparte da capo).
                if (!inp.drift) k.startPress = Float.NaN else if (k.startPress.isNaN()) k.startPress = time
            }
            if (inp.use) {
                useItem(i)
                inp.use = false
            }
            physics(k, inp, h)
        }
        collide()
        for (k in karts) obstacles.collide(k)
        updatePickups(h)
        updateBalls(h)
        updateOils(h)
        if (phase == Phase.RACE && allHumansDone()) phase = Phase.FINISHED
    }

    private fun allHumansDone(): Boolean {
        var humans = 0
        for (k in karts) {
            if (k.bot) continue
            if (!k.done) return false
            humans++
        }
        return humans > 0
    }

    /**
     * Il via: chi tiene premuta la derapata da meno di [ROCKET_WINDOW] secondi (cioè l'ha premuta dopo
     * l'ultimo bip) parte a razzo; chi la tiene da prima brucia la partenza e slitta. I robot partono a
     * razzo con la probabilità del loro livello.
     */
    private fun launch() {
        for ((i, k) in karts.withIndex()) {
            val held = if (k.bot) false else inputs[i].drift && !k.startPress.isNaN()
            k.start = when {
                k.bot -> if (rnd.nextFloat() < bots.rocket) 1 else 0
                !held -> 0
                k.startPress >= -ROCKET_WINDOW -> 1
                else -> -1
            }
            when (k.start) {
                1 -> giveBoost(k, ROCKET_T, ROCKET_MUL)
                -1 -> k.spin = SPIN_T
            }
            k.startPress = Float.NaN
        }
    }

    /**
     * Classifica: prima chi è arrivato (nell'ordine d'arrivo), poi chi è più avanti. Calcolata una volta per
     * passo. Gli arrivati vengono da [finishOrder] e non da un punteggio: prima era 1e9 - tempo in Float, che
     * vicino a un miliardo va a passi di 64 e rendeva pari arrivi distanti meno di un minuto (vinceva
     * l'ordine dei kart, non il tempo).
     */
    fun ranks(): List<Kart> = ranksCache
        ?: (finishOrder.filter { it in karts } + karts.filter { !it.done }.sortedByDescending { progress(it) })
            .also { ranksCache = it }

    private var ranksCache: List<Kart>? = null
    private var leadHuman = -1f

    /**
     * Elastico: robot molto avanti al giocatore più avanti rallentano un poco ([RB_AHEAD]), molto dietro
     * accelerano un poco ([BotLevel.catchUp]); pieno a [RB_RANGE] unità di distanza lungo la pista.
     */
    internal fun rubberBand(k: Kart): Float {
        if (leadHuman < 0f || phase != Phase.RACE) return 1f
        val gap = (progress(k) - leadHuman) * KartTrack.STEP / RB_RANGE
        return if (gap > 0f) 1f - min(gap, 1f) * RB_AHEAD else 1f + min(-gap, 1f) * bots.catchUp
    }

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
                    k.item = rollItem(k)
                    k.itemT = 0f
                    p.respawn = PICKUP_RESPAWN
                    break
                }
            }
        }
    }

    /**
     * Oggetto a caso, pesato sulla posizione: chi è davanti trova più spesso Scudo e Olio (difesa), chi
     * è dietro più spesso il Turbo per recuperare.
     */
    private fun rollItem(k: Kart): KartItem {
        val n = karts.size
        val f = if (n > 1) ranks().indexOf(k).toFloat() / (n - 1) else 0.5f
        val w = itemWeights(f)
        var r = rnd.nextFloat() * w.sum()
        for (j in w.indices) {
            r -= w[j]
            if (r <= 0f) return ROLL_ITEMS[j]
        }
        return ROLL_ITEMS.last()
    }

    /** Usa l'oggetto del kart [i]: Turbo = più veloce per un po'; Palla = lanciata in avanti; Scudo; Olio dietro. */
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
            KartItem.SHIELD -> k.shield = SHIELD_T
            KartItem.OIL -> oils += KartOil(k.x - cos(k.a) * 30f, k.y - sin(k.a) * 30f, i)
        }
        k.item = KartItem.NONE
    }

    /** Olio: chi ci passa sopra fa un testacoda (chi l'ha lasciato è al sicuro per un attimo); lo scudo lo assorbe. */
    private fun updateOils(h: Float) {
        val it = oils.iterator()
        while (it.hasNext()) {
            val o = it.next()
            o.age += h
            if (o.age > OIL_LIFE) {
                it.remove()
                continue
            }
            for ((j, k) in karts.withIndex()) {
                if (k.done || k.slide > 0f || k.stun > 0f) continue
                if (j == o.owner && o.age < OIL_SAFE) continue
                val dx = k.x - o.x
                val dy = k.y - o.y
                if (dx * dx + dy * dy > (OIL_R + KART_R) * (OIL_R + KART_R)) continue
                if (k.shield > 0f) {
                    k.shield = 0f
                } else {
                    k.slide = SLIDE_T
                    k.slideA = k.a
                    // Gira dalla parte verso cui si scivola sulla macchia.
                    k.slideDir = if (dx * -sin(k.a) + dy * cos(k.a) >= 0f) 1f else -1f
                    k.drifting = false
                    k.driftT = 0f
                    k.boost = 0f
                }
                it.remove()
                break
            }
        }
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
            var hit: Kart? = null
            for (j in karts.indices) {
                val k = karts[j]
                // Chi è già arrivato non si colpisce più (prima sì: mirava solo ai kart in gara ma li urtava tutti).
                if (j != b.owner && !k.done && hypot(k.x - b.x, k.y - b.y) < KART_R + BALL_R) {
                    hit = k
                    break
                }
            }
            if (hit != null) {
                val k = hit
                it.remove()
                if (k.shield > 0f) {
                    // Lo scudo para la palla e si consuma.
                    k.shield = 0f
                    continue
                }
                k.stun = STUN
                k.vx = 0f
                k.vy = 0f
                k.boost = 0f
                k.drifting = false
                k.driftT = 0f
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
            // Questa curva si fa in derapata? (si parte solo se si fa abbastanza decisa: [botDrift])
            val driftRoll = rnd.nextFloat()
            if (phase == Phase.RACE && rnd.nextFloat() < bots.curveMiss) {
                // Troppo stretta (verso l'interno, cioè dalla parte in cui gira: normale a destra se gira a
                // destra) o troppo larga; quanto: fra metà e tutto [BotLevel.missSize] mezze larghezze.
                val side = if (rnd.nextBoolean()) 1f else -1f
                k.mistakeSide = sign(bend) * side * bots.missSize * (0.5f + rnd.nextFloat() * 0.5f) * track.width / 2
            }
            // Una curva sbagliata apposta non si fa anche in derapata (si finirebbe sul prato).
            k.wantDrift = phase == Phase.RACE && k.mistakeSide == 0f && driftRoll < bots.drift
        }
        // Il robot si sposta piano verso la linea sbagliata (niente scatti) e dopo la curva torna sulla sua corsia.
        val target = if (k.inCurve && k.mistakeSide != 0f) 1f else 0f
        k.mistakeT += (target - k.mistakeT) * min(1f, h * 2.5f)
        val lane = k.lane + (k.mistakeSide - k.lane) * k.mistakeT
        val t = track.wrap(k.idx + 16)
        val gx = track.x[t] + track.nx[t] * lane
        val gy = track.y[t] + track.ny[t] * lane
        // In derapata il muso punta verso l'interno e il kart scivola verso l'esterno: si mira con la
        // direzione di moto, altrimenti il robot si allarga e all'uscita (mezzo secondo dritto) va sul prato.
        val heading = if (k.drifting && k.speed > 50f) atan2(k.vy, k.vx) else k.a
        var d = atan2(gy - k.y, gx - k.x) - heading
        d = atan2(sin(d), cos(d))
        val v = k.speed
        inp.steer = (d * 2.6f).coerceIn(-1f, 1f)
        // Il limite del robot sale coi turbo (prima non acceleravano oltre il loro limite e il turbo
        // non serviva quasi a niente) e cambia con l'elastico.
        val cap = maxSpeed * k.skill * bots.speed * rubberBand(k) * (if (k.boost > 0f) k.boostMul else 1f)
        inp.gas = v < cap
        inp.brake = abs(d) > 0.7f && v > 380f * maxSpeed / 600f
        inp.reverse = false
        inp.drift = botDrift(k, bend)
        // Oggetti: il Turbo dopo un attimo in rettilineo; la Palla quando c'è qualcuno davanti (o dopo 8 s).
        if (k.item != KartItem.NONE && phase == Phase.RACE) {
            k.itemT += h
            inp.use = when (k.item) {
                KartItem.BOOST -> k.itemT > 1f && abs(d) < 0.15f && !k.off
                KartItem.BALL -> k.itemT > 8f || anyoneAt(i, k, 700f, 0.9f) && k.itemT > 0.5f
                // Lo scudo appena preso (dura poco: tenerlo in mano non protegge).
                KartItem.SHIELD -> k.itemT > 1f
                // L'olio quando c'è qualcuno dietro, vicino (o dopo 8 s).
                KartItem.OIL -> k.itemT > 8f || anyoneAt(i, k, 600f, -0.8f, behind = true) && k.itemT > 0.5f
                KartItem.NONE -> false
            }
        }
        return inp
    }

    /**
     * C'è un altro kart in gara entro [dist] davanti al kart [k] (coseno dell'angolo col muso > [cosMin]),
     * o dietro con [behind] (coseno < [cosMin]).
     */
    private fun anyoneAt(i: Int, k: Kart, dist: Float, cosMin: Float, behind: Boolean = false): Boolean {
        for (j in karts.indices) {
            val o = karts[j]
            if (j == i || o.done || hypot(o.x - k.x, o.y - k.y) >= dist) continue
            val c = cos(atan2(o.y - k.y, o.x - k.x) - k.a)
            if (if (behind) c < cosMin else c > cosMin) return true
        }
        return false
    }

    /**
     * Derapata dei robot: parte in curva quando lo sterzo va già dalla parte della curva. Si molla
     * (in curva dopo il secondo livello, a fine curva appena si può) solo se il mezzo secondo "dritto"
     * dell'uscita resta sull'asfalto: altrimenti si continua a girare in derapata.
     */
    private fun botDrift(k: Kart, bend: Float): Boolean {
        if (!k.wantDrift) return false
        if (k.drifting) {
            if (k.driftT > BOT_DRIFT_MAX || k.off) return false
            val ready = !k.inCurve || k.driftT >= DRIFT_LEVELS[1]
            return !(ready && straightExitOnTrack(k))
        }
        return k.inCurve && abs(bend) > CURVE_DRIFT && k.steer * sign(bend) > 0.35f && k.speed > maxSpeed * 0.45f
    }

    /**
     * Mollando ora la derapata il kart va dritto per [DRIFT_EXIT_HOLD] secondi nella direzione di moto:
     * il punto a metà e quello d'arrivo restano sull'asfalto?
     */
    private fun straightExitOnTrack(k: Kart): Boolean {
        for (f in EXIT_CHECK) {
            val px = k.x + k.vx * DRIFT_EXIT_HOLD * f
            val py = k.y + k.vy * DRIFT_EXIT_HOLD * f
            val j = track.nearest(px, py, k.idx, 80)
            if (abs(track.offset(j, px, py)) > track.width * 0.38f) return false
        }
        return true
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
        // I cordoli contano come asfalto (prima si rallentava già sulla loro metà esterna).
        k.off = abs(offset) > track.width / 2 + KERB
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
        if (k.shield > 0f) k.shield = max(0f, k.shield - dt)
        if (k.slide > 0f) {
            slidePhysics(k, offset, dt)
            return
        }

        // Acceleratore sempre acceso; Freno = ci si ferma e si resta fermi; Retro = frena e poi indietro.
        val racing = phase != Phase.COUNTDOWN && (!k.done || k.bot)
        val accel = ACC * (maxSpeed / 600f)
        // Partenza bruciata: le ruote girano a vuoto.
        if (k.spin > 0f) k.spin = max(0f, k.spin - dt)
        if (racing && inp.gas && !inp.brake && !inp.reverse && k.spin <= 0f) {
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
        val sens = if (k.bot) min(driftSens, BOT_DRIFT_SENS) else driftSens
        val turn = if (k.drifting) {
            // +1 = sterzo verso l'interno (continua a girarsi), 0 = neutro, -1 = al contrario: si va un poco
            // dall'altra parte (DRIFT_MIN negativo). Scelto dall'utente dopo due prove.
            val inward = (k.steer * k.driftDir).coerceIn(-1f, 1f)
            val amount = if (inward >= 0f) DRIFT_MID + (1f - DRIFT_MID) * inward else DRIFT_MID + (DRIFT_MID - DRIFT_MIN) * inward
            k.driftDir * amount * (1f + 0.2f * sens)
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
                (0.6f + 1.6f * sens)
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

        barrier(k, offset)
        countLap(k)
    }

    /** Barriera invisibile lontano dalla pista. */
    private fun barrier(k: Kart, offset: Float) {
        if (abs(offset) > track.width / 2 + BARRIER) {
            val sg = sign(offset)
            k.x -= track.nx[k.idx] * sg * 6f
            k.y -= track.ny[k.idx] * sg * 6f
            k.vx *= 0.9f
            k.vy *= 0.9f
        }
    }

    /**
     * Testacoda sull'olio: il kart scivola dove andava rallentando, il muso fa un giro completo e
     * torna dov'era (così alla fine si riparte dritti), comandi ignorati.
     */
    private fun slidePhysics(k: Kart, offset: Float, dt: Float) {
        k.slide -= dt
        if (k.slide <= 0f) {
            k.slide = 0f
            k.a = k.slideA + k.slideDir * TAU
        } else {
            k.a = k.slideA + k.slideDir * TAU * (1f - k.slide / SLIDE_T)
        }
        val f = exp(-dt * SLIDE_DRAG)
        k.vx *= f
        k.vy *= f
        k.x += k.vx * dt
        k.y += k.vy * dt
        barrier(k, offset)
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
        /** Sopra questa curvatura ([bendAhead]) la curva è abbastanza lunga per farla in derapata. */
        const val CURVE_DRIFT = 0.3f
        /** Robot: derapata più lunga di così (secondi) si molla comunque. */
        const val BOT_DRIFT_MAX = 4f
        /** I robot derapano al massimo con questa sensibilità (la Forte del menu). */
        const val BOT_DRIFT_SENS = 0.32f
        /** Frazioni del mezzo secondo dritto dell'uscita da controllare (robot). */
        private val EXIT_CHECK = floatArrayOf(0.5f, 1f)
        /** Elastico: rallentamento massimo dei robot davanti, e distanza (unità) a cui è pieno. */
        const val RB_AHEAD = 0.06f
        const val RB_RANGE = 1500f
        /** Spinta dei turbo delle frecce e dell'oggetto. */
        const val BOOST_MUL = 1.3f

        /** Livello raggiunto dopo [t] secondi di derapata (0 = ancora fumo). */
        fun driftLevel(t: Float): Int = DRIFT_LEVELS.count { t >= it }
        const val KART_R = 13f
        /** Oltre metà strada: fin qui è ancora asfalto (cordoli: 11 unità nella grafica di prima, 13 coi temi). */
        const val KERB = 13f
        /** Barriera invisibile, oltre metà strada (centro del kart). */
        const val BARRIER = 240f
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
        /** Durata dello scudo (secondi). */
        const val SHIELD_T = 8f
        /** Macchia d'olio: raggio, durata, secondi in cui chi l'ha lasciata non ci scivola. */
        const val OIL_R = 26f
        const val OIL_LIFE = 25f
        const val OIL_SAFE = 1.5f
        /** Testacoda: durata (un giro completo del muso) e quanto in fretta si rallenta. */
        const val SLIDE_T = 0.9f
        const val SLIDE_DRAG = 1.6f
        /**
         * Partenza a razzo: la derapata premuta da meno di tanti secondi al via (dopo l'ultimo bip) dà il
         * turbo; premuta da prima, le ruote slittano per [SPIN_T] secondi.
         */
        const val ROCKET_WINDOW = 1f
        const val ROCKET_T = 1f
        const val ROCKET_MUL = 1.3f
        const val SPIN_T = 0.8f
        private const val TAU = (2 * Math.PI).toFloat()
        /** Oggetti che si trovano e loro peso per il primo e per l'ultimo (in mezzo: via di mezzo). */
        val ROLL_ITEMS = arrayOf(KartItem.BOOST, KartItem.BALL, KartItem.SHIELD, KartItem.OIL)
        private val W_FIRST = floatArrayOf(0.15f, 0.25f, 0.3f, 0.3f)
        private val W_LAST = floatArrayOf(0.55f, 0.35f, 0.05f, 0.05f)

        /** Pesi degli oggetti per la posizione [f] (0 = primo, 1 = ultimo). */
        fun itemWeights(f: Float): FloatArray = FloatArray(ROLL_ITEMS.size) { W_FIRST[it] + (W_LAST[it] - W_FIRST[it]) * f.coerceIn(0f, 1f) }
        /** Velocità dei singoli robot rispetto al loro livello: non vanno tutti uguali. */
        private val BOT_SKILL = floatArrayOf(1f, 0.97f, 0.95f, 0.99f)
    }
}
