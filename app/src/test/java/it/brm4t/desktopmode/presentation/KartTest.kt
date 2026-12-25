package it.brm4t.desktopmode.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

class KartTest {

    private fun anello(): KartTrack = KartTrack(KartTrackDef.parse(File("src/main/assets/kart/anello.pista").readText()))

    @Test
    fun pistaDelloApkSiLegge() {
        val t = anello()
        assertEquals("Anello del parco", t.def.name)
        assertEquals(3, t.def.laps)
        // ~11.800 unità: lunga ma non infinita
        assertTrue("lunghezza ${t.length}", t.length in 9000f..15000f)
        // campioni a passo costante e pista chiusa
        for (i in 0 until t.size) {
            val j = t.wrap(i + 1)
            val d = hypot(t.x[j] - t.x[i], t.y[j] - t.y[i])
            assertTrue("passo $d al campione $i", d in 4f..12f)
        }
    }

    @Test
    fun trattiDiversiNonSiToccano() {
        val t = anello()
        var min = Float.MAX_VALUE
        for (i in 0 until t.size) for (j in i + 60 until t.size) {
            if (t.size - (j - i) < 60) continue
            min = minOf(min, hypot(t.x[i] - t.x[j], t.y[i] - t.y[j]))
        }
        // asfalto + cordoli + ghiaia di due tratti vicini non devono sovrapporsi
        assertTrue("distanza minima $min", min > t.width + 140f)
    }

    @Test
    fun alberiMaiSullaPista() {
        val t = anello()
        val s = t.scenery()
        assertTrue(s.size / 3 > 50)
        for (k in s.indices step 3) {
            val i = t.nearestGlobal(s[k], s[k + 1])
            assertTrue(abs(t.offset(i, s[k], s[k + 1])) > t.width / 2 + 40f || hypot(t.x[i] - s[k], t.y[i] - s[k + 1]) > t.width / 2 + 40f)
        }
    }

    @Test
    fun pisteSbagliateRifiutate() {
        val cattive = listOf(
            "non json",
            """{"mondo":4000,"punti":[[500,500],[600,600],[700,500]]}""",            // pochi punti
            """{"mondo":4000,"punti":[[500,500],[3000,500],[3000,3000],[5000,3000]]}""", // fuori dal mondo
            """{"mondo":4000,"larghezza":10,"punti":[[500,500],[3000,500],[3000,3000],[500,3000]]}""",
        )
        for (c in cattive) {
            try {
                KartTrackDef.parse(c)
                fail("doveva rifiutare: $c")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun iRobotFinisconoLaGara() {
        val t = anello()
        val race = KartRace(t, maxSpeed = 600f, driftSens = 1f, laps = 2, names = listOf("A", "B", "C", "D"), humans = 0)
        var s = 0f
        while (s < 120f && race.finishOrder.size < 4) {
            race.step(KartRace.STEP)
            s += KartRace.STEP
        }
        assertEquals("tutti all'arrivo", 4, race.finishOrder.size)
        race.karts.forEach { assertTrue("${it.name} giro migliore ${it.bestLap}", it.bestLap > 5f) }
    }

    @Test
    fun freno_restaFermo_retro_vaIndietro() {
        val t = anello()
        val race = KartRace(t, 600f, 1f, 3, listOf("Tu"), humans = 1)
        val me = race.karts[0]
        repeat((4f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) } // conto alla rovescia + un secondo di gas
        assertTrue("parte da solo (acceleratore sempre acceso): ${me.forward}", me.forward > 200f)
        race.inputs[0].brake = true
        repeat((3f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        assertEquals("fermo col freno", 0f, me.forward, 1f)
        race.inputs[0].brake = false
        race.inputs[0].reverse = true
        repeat((2f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        assertTrue("indietro: ${me.forward}", me.forward < -100f)
    }

    /** Gara di soli robot fino all'arrivo: tempo medio, passi fuori pista sui rettilinei, scarto medio dalla corsia in curva. */
    private class BotStats(val time: Float, val offStraight: Int, val straightSteps: Int, val curveError: Float)

    private fun botRace(level: BotLevel): BotStats {
        val race = KartRace(anello(), 600f, 1f, 2, listOf("A", "B", "C", "D"), humans = 0, bots = level, seed = 42)
        var s = 0f
        var offStraight = 0
        var straight = 0
        var err = 0.0
        var curveSteps = 0
        while (s < 180f && race.finishOrder.size < 4) {
            race.step(KartRace.STEP)
            s += KartRace.STEP
            if (race.phase != KartRace.Phase.RACE) continue
            for (k in race.karts) {
                if (k.done) continue
                val bend = abs(race.bendAhead(k.idx))
                if (bend < 0.03f && !k.inCurve && k.mistakeT < 0.05f) {
                    straight++
                    if (k.off) offStraight++
                }
                if (k.inCurve) {
                    err += abs(race.track.offset(k.idx, k.x, k.y) - k.lane)
                    curveSteps++
                }
            }
        }
        assertEquals("tutti all'arrivo (${level.label})", 4, race.finishOrder.size)
        return BotStats(race.karts.map { it.finish }.average().toFloat(), offStraight, straight, (err / curveSteps.coerceAtLeast(1)).toFloat())
    }

    @Test
    fun robot_sbaglianoLeCurve_nonEsconoACaso() {
        val easy = botRace(KartSettings.BOTS[0])
        val normal = botRace(KartSettings.BOTS[1])
        val hard = botRace(KartSettings.BOTS[2])
        assertTrue("facili ${easy.time} s, bravi ${hard.time} s", easy.time > hard.time + 3f)
        // Sui rettilinei guidano puliti (anche i facili).
        for (b in listOf(easy, normal, hard)) {
            assertTrue("fuori pista sui rettilinei: ${b.offStraight} su ${b.straightSteps}", b.offStraight <= b.straightSteps / 100)
        }
        // In curva sbagliano tanto di più quanto più il livello è basso.
        assertTrue(
            "scarto in curva: facili ${easy.curveError}, normali ${normal.curveError}, bravi ${hard.curveError}",
            easy.curveError > normal.curveError && normal.curveError > hard.curveError,
        )
    }

    @Test
    fun classificaInOrdineDArrivo() {
        // Arrivi a 10 secondi di distanza: prima erano pari (1e9 - tempo in Float va a passi di 64) e
        // vinceva l'ordine dei kart. Chi non è arrivato viene dopo, in ordine di strada fatta.
        val race = KartRace(anello(), 600f, 1f, 3, listOf("Tu", "A", "B", "C"), humans = 1, seed = 1)
        val (k0, k1, k2, k3) = race.karts
        k2.finish = 50f
        race.finishOrder += k2
        k0.finish = 60f
        race.finishOrder += k0
        k1.lap = 3
        k3.lap = 2
        assertEquals(listOf(k2, k0, k1, k3), race.ranks())
    }

    @Test
    fun siRaccoglieUnOggetto() {
        val race = KartRace(anello(), 600f, 1f, 3, listOf("Tu"), humans = 1, seed = 1)
        val p = race.pickups.first()
        val k = race.karts[0]
        k.x = p.x
        k.y = p.y
        k.idx = race.track.nearestGlobal(p.x, p.y)
        k.prevIdx = k.idx
        race.step(KartRace.STEP)
        assertTrue("oggetto in mano: ${k.item}", k.item != KartItem.NONE)
        assertTrue("l'oggetto sparisce dalla pista", !p.active)
    }

    @Test
    fun laPallaFermaIlKartDavanti() {
        val race = KartRace(anello(), 600f, 1f, 3, listOf("Tu", "Amico"), humans = 2, seed = 1)
        repeat((3.1f / KartRace.STEP).toInt()) {
            race.inputs.forEach { it.brake = true }
            race.step(KartRace.STEP)
        }
        val me = race.karts[0]
        val other = race.karts[1]
        other.x = me.x + kotlin.math.cos(me.a) * 200f
        other.y = me.y + kotlin.math.sin(me.a) * 200f
        other.idx = me.idx
        other.prevIdx = me.idx
        me.item = KartItem.BALL
        race.useItem(0)
        assertEquals(KartItem.NONE, me.item)
        var s = 0f
        while (race.balls.isNotEmpty() && s < 3f) {
            race.step(KartRace.STEP)
            s += KartRace.STEP
        }
        assertTrue("colpito: fermo per mezzo secondo (${other.stun})", other.stun > 0.3f)
        assertEquals(0f, other.speed, 0.01f)
        assertEquals("chi lancia non si colpisce", 0f, me.stun, 0f)
    }

    @Test
    fun derapata_treLivelliDiTurbo() {
        val race = KartRace(anello(), 600f, 0.55f, 3, listOf("Tu"), humans = 1, seed = 1)
        val k = race.karts[0]
        k.drifting = true
        k.driftT = 0.3f
        race.step(KartRace.STEP) // mollata troppo presto: niente
        assertEquals(0f, k.boost, 0f)
        for (level in 1..3) {
            k.boost = 0f
            k.drifting = true
            k.driftT = KartRace.DRIFT_LEVELS[level - 1]
            race.step(KartRace.STEP)
            assertEquals("durata livello $level", KartRace.DRIFT_BOOST[level - 1], k.boost, 0.05f)
            assertEquals("spinta livello $level", KartRace.DRIFT_MUL[level - 1], k.boostMul, 0f)
        }
        assertEquals(1, KartRace.driftLevel(0.5f))
        assertEquals(2, KartRace.driftLevel(1.5f))
        assertEquals(3, KartRace.driftLevel(2f))
    }

    @Test
    fun inDerapata_ilLatoRestaQuelloDInizio() {
        val race = KartRace(anello(), 600f, 0.55f, 3, listOf("Tu"), humans = 1, seed = 1)
        val k = race.karts[0]
        repeat(((KartRace.COUNTDOWN + 0.1f) / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        // Kart sul traguardo, lanciato lungo la pista (andando dritto a lungo finirebbe sull'erba).
        val t = race.track
        k.x = t.x[0]
        k.y = t.y[0]
        k.idx = 0
        k.prevIdx = 0
        k.a = kotlin.math.atan2(t.ty[0], t.tx[0])
        k.vx = t.tx[0] * 450f
        k.vy = t.ty[0] * 450f
        val inp = race.inputs[0]
        inp.steer = 1f
        inp.drift = true
        repeat((0.3f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        assertTrue("derapata a destra: drifting=${k.drifting} dir=${k.driftDir} v=${k.forward} steer=${k.steer} off=${k.off} t=${race.time}", k.drifting && k.driftDir == 1f)
        // Sterzo al contrario tenendo premuto: resta la derapata a destra ma si va un poco a sinistra (-10%).
        inp.steer = -1f
        repeat((0.2f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        val a0 = k.a
        repeat((0.4f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        assertTrue("ancora in derapata a destra", k.drifting && k.driftDir == 1f)
        val counter = k.a - a0
        assertTrue("sterzo al contrario: un poco a sinistra ($counter)", counter < -0.02f && counter > -0.2f)
        // Sterzo verso l'interno: continua a girarsi, molto più stretto.
        inp.steer = 1f
        repeat((0.2f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        val a1 = k.a
        repeat((0.4f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        val inward = k.a - a1
        assertTrue("verso l'interno ($inward) molto più che al contrario ($counter)", inward > -counter * 5)
        // Mollando finisce, con il turbo del primo livello.
        inp.drift = false
        race.step(KartRace.STEP)
        assertTrue(!k.drifting && k.boost > 0f)
    }

    @Test
    fun usciteDallaDerapata_mezzoSecondoDritti_poiLoSterzoTorna() {
        // Derapata a destra mollata sterzando tutto a sinistra: il kart parte nella direzione in cui andava,
        // senza perdere velocità; per mezzo secondo lo sterzo non conta, poi torna e il kart gira.
        fun exit(steer: Float): KartRace {
            val race = KartRace(anello(), 600f, 0.55f, 3, listOf("Tu"), humans = 1, seed = 1)
            val k = race.karts[0]
            repeat(((KartRace.COUNTDOWN + 0.1f) / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
            val t = race.track
            k.x = t.x[0]
            k.y = t.y[0]
            k.idx = 0
            k.prevIdx = 0
            k.a = kotlin.math.atan2(t.ty[0], t.tx[0])
            k.vx = t.tx[0] * 450f
            k.vy = t.ty[0] * 450f
            val inp = race.inputs[0]
            inp.steer = 1f
            inp.drift = true
            repeat((0.6f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
            assertTrue(k.drifting)
            // Lo sterzo si sposta mentre si tiene ancora premuto (come farebbe una persona).
            inp.steer = steer
            // (lo sterzo applicato segue il comando con un piccolo ritardo: si aspetta che arrivi)
            repeat((0.4f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
            assertTrue("ancora in derapata", k.drifting)
            val travel = kotlin.math.atan2(k.vy, k.vx)
            val speed = hypot(k.vx, k.vy)
            inp.drift = false
            race.step(KartRace.STEP)
            assertTrue(!k.drifting)
            assertEquals("velocità conservata", speed, hypot(k.vx, k.vy), speed * 0.03f)
            assertEquals("si parte dove si andava", travel, k.a, 0.02f)
            return race
        }
        val race = exit(-1f)
        val k = race.karts[0]
        val a0 = k.a
        repeat((0.45f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        assertEquals("primo mezzo secondo dritti", a0, k.a, 0.01f)
        repeat((0.6f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        assertTrue("poi lo sterzo riprende (${k.a - a0})", k.a - a0 < -0.1f)
        assertTrue("sterzo di nuovo normale", k.exitT <= 0f)
    }

    @Test
    fun all_indietro_sul_traguardo_si_perde_il_giro() {
        val t = anello()
        val race = KartRace(t, 600f, 1f, 3, listOf("Tu"), humans = 1)
        val k = race.karts[0]
        k.prevIdx = t.size - 2
        k.idx = 1
        race.countLap(k)
        assertEquals(1, k.lap)
        k.idx = t.size - 2
        race.countLap(k)
        assertEquals(0, k.lap)
        k.idx = 2
        race.countLap(k)
        assertEquals("ripassando avanti torna 1, non conta un giro in più", 1, k.lap)
        assertEquals(1, k.maxLap)
    }

    @Test
    fun pisteDellaCartella() {
        // Le piste in più (cartella piste/ del progetto, fuori dall'APK): valide, senza tratti che si
        // toccano, e i robot le finiscono.
        val files = File("../piste").listFiles { f -> f.name.endsWith(".pista") }.orEmpty().toList()
        assertTrue("piste trovate: ${files.size}", files.size >= 2)
        for (f in files + File("src/main/assets/kart/anello.pista")) {
            val t = KartTrack(KartTrackDef.parse(f.readText()))
            assertEquals("${f.name}: ${t.problem()}", null, t.problem())
            val race = KartRace(t, maxSpeed = 450f, driftSens = 1f, laps = 1, names = listOf("A", "B", "C", "D"), humans = 0, bots = KartSettings.BOTS[2], seed = 3)
            var s = 0f
            while (s < 150f && race.finishOrder.size < 4) {
                race.step(KartRace.STEP)
                s += KartRace.STEP
            }
            assertEquals("${f.name}: robot all'arrivo in ${s.toInt()} s", 4, race.finishOrder.size)
        }
    }

    @Test
    fun pistaCheSiIncrocia_rifiutata() {
        // Un "otto": i due tratti si incrociano nel mezzo.
        val otto = """{"mondo":4000,"larghezza":140,"punti":[[600,600],[2000,2000],[3400,3400],[3400,600],[2000,2000],[600,3400]]}"""
        val t = KartTrack(KartTrackDef.parse(otto))
        assertTrue(t.problem() != null)
        assertEquals("pista", KartTracks.safeId("../"))
        assertEquals("mia_pista-2", KartTracks.safeId("Mia pista-2"))
    }

    @Test
    fun contromano_dopoUnSecondo() {
        val race = KartRace(anello(), 600f, 1f, 3, listOf("Tu"), humans = 1, seed = 1)
        val k = race.karts[0]
        repeat(((KartRace.COUNTDOWN + 0.1f) / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        // Muso al contrario e acceleratore sempre acceso: si va contro il verso della pista.
        val t = race.track
        k.x = t.x[200]
        k.y = t.y[200]
        k.idx = 200
        k.prevIdx = 200
        k.a = kotlin.math.atan2(-t.ty[200], -t.tx[200])
        k.vx = -t.tx[200] * 200f
        k.vy = -t.ty[200] * 200f
        repeat((0.5f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        assertTrue("mezzo secondo: ancora niente scritta", k.wrongT in 0.01f..1f)
        repeat((0.8f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        assertTrue("contromano (${k.wrongT})", k.wrongT > 1f)
    }

    @Test
    fun amicoScollegato_guidaIlRobot_eLaGaraFinisce() {
        val t = anello()
        // Kart 0 e 1 guidati da persone: lo 0 fermo (freno), l'1 perde il collegamento e lo guida il robot.
        val race = KartRace(t, maxSpeed = 600f, driftSens = 1f, laps = 1, names = listOf("A", "B", "C", "D"), humans = 2)
        race.inputs[0].brake = true
        race.karts[1].bot = true
        var s = 0f
        while (s < 90f && !race.karts[1].done) {
            race.step(KartRace.STEP)
            s += KartRace.STEP
        }
        assertTrue("il kart dell'amico arriva col robot", race.karts[1].done)
        assertEquals("la gara aspetta la persona rimasta", KartRace.Phase.RACE, race.phase)
    }
}
