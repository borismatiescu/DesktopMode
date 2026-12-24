package it.brm4t.desktopmode.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Urti col bordo pista, robot (derapata, elastico), partenza a razzo, oggetti nuovi. */
class KartMechanicsTest {

    private fun anello(): KartTrack = KartTrack(KartTrackDef.parse(File("src/main/assets/kart/anello.pista").readText()))

    private fun KartRace.run(seconds: Float) = repeat((seconds / KartRace.STEP).toInt()) { step(KartRace.STEP) }

    /** Kart [k] sul campione [i], lanciato lungo la pista a [v]. */
    private fun place(r: KartRace, k: Kart, i: Int, v: Float, side: Float = 0f) {
        val t = r.track
        k.x = t.x[i] + t.nx[i] * side
        k.y = t.y[i] + t.ny[i] * side
        k.idx = i
        k.prevIdx = i
        k.a = atan2(t.ty[i], t.tx[i])
        k.vx = t.tx[i] * v
        k.vy = t.ty[i] * v
    }

    @Test
    fun ostacoli_maiSullAsfaltoNeSuiCordoli_eRaggiungibili() {
        val t = anello()
        for (theme in listOf(null, KartTheme.NOTTE)) {
            val o = KartScenery.obstacles(t, theme, props = true)
            assertTrue("ostacoli (${theme?.name}): ${o.size}", o.size > 10)
            for (i in 0 until o.size) {
                val n = t.nearestGlobal(o.x[i], o.y[i])
                val d = hypot(t.x[n] - o.x[i], t.y[n] - o.y[i]) - o.r[i]
                assertTrue("ostacolo $i a $d dalla linea centrale", d > t.width / 2 + KartRace.KERB)
                assertTrue("ostacolo $i irraggiungibile", d < t.width / 2 + KartRace.BARRIER + KartRace.KART_R + 1f)
            }
        }
        assertEquals("bordo pista spento: niente ostacoli", 0, KartScenery.obstacles(t, KartTheme.NOTTE, props = false).size)
    }

    @Test
    fun urtoControUnOstacolo_fermaERespinge() {
        val r = KartRace(anello(), 600f, 1f, 3, listOf("Tu"), humans = 1, seed = 1)
        r.run(KartRace.COUNTDOWN + 0.1f)
        val k = r.karts[0]
        place(r, k, 300, 400f)
        // Un palo proprio davanti al kart.
        val px = k.x + cos(k.a) * 40f
        val py = k.y + sin(k.a) * 40f
        r.obstacles = KartObstacles(floatArrayOf(px), floatArrayOf(py), floatArrayOf(10f), r.track.world)
        r.run(0.3f)
        assertTrue("non lo attraversa", hypot(k.x - px, k.y - py) >= 10f + KartRace.KART_R - 0.5f)
        val along = k.vx * cos(k.a) + k.vy * sin(k.a)
        assertTrue("rallentato contro il palo ($along)", along < 150f)
    }

    @Test
    fun cordolo_contaComeAsfalto() {
        val r = KartRace(anello(), 600f, 1f, 3, listOf("Tu"), humans = 1, seed = 1)
        r.run(KartRace.COUNTDOWN + 0.1f)
        val k = r.karts[0]
        place(r, k, 300, 300f, side = r.track.width / 2 + 10f)
        r.step(KartRace.STEP)
        assertTrue("sul cordolo non si è fuori pista", !k.off)
        place(r, k, 300, 300f, side = r.track.width / 2 + 30f)
        r.step(KartRace.STEP)
        assertTrue("oltre il cordolo sì", k.off)
    }

    @Test
    fun robotBravi_derapanoEPrendonoIlMiniTurbo() {
        val r = KartRace(anello(), 600f, 1f, 2, listOf("A", "B", "C", "D"), humans = 0, bots = KartSettings.BOTS[2], seed = 5)
        var driftSteps = 0
        var boosts = 0
        val wasDrifting = BooleanArray(4)
        var s = 0f
        while (s < 150f && r.finishOrder.size < 4) {
            r.step(KartRace.STEP)
            s += KartRace.STEP
            r.karts.forEachIndexed { i, k ->
                if (k.drifting) driftSteps++
                if (wasDrifting[i] && !k.drifting && k.boost > 0f) boosts++
                wasDrifting[i] = k.drifting
            }
        }
        assertEquals("tutti all'arrivo", 4, r.finishOrder.size)
        assertTrue("passi in derapata: $driftSteps", driftSteps > 500)
        assertTrue("mini turbo presi: $boosts", boosts >= 4)
    }

    @Test
    fun elastico_rallentaIRobotDavanti_spingeQuelliDietro() {
        val t = anello()
        val r = KartRace(t, 600f, 1f, 3, listOf("Tu", "A", "B"), humans = 1, seed = 1)
        r.run(KartRace.COUNTDOWN + 0.1f)
        place(r, r.karts[0], 1000, 0f)
        place(r, r.karts[1], 1000 + 400, 0f) // ~3200 unità avanti
        place(r, r.karts[2], 1000 - 400, 0f)
        r.karts.forEach { it.lap = 1 }
        r.step(KartRace.STEP)
        assertEquals(1f - KartRace.RB_AHEAD, r.rubberBand(r.karts[1]), 0.001f)
        assertEquals(1f + KartSettings.BOTS[1].catchUp, r.rubberBand(r.karts[2]), 0.001f)
    }

    @Test
    fun partenzaARazzo_eBruciata() {
        fun start(pressAt: Float): Kart {
            val r = KartRace(anello(), 600f, 1f, 3, listOf("Tu"), humans = 1, seed = 1)
            while (r.time < pressAt) r.step(KartRace.STEP)
            r.inputs[0].drift = true
            while (r.phase == KartRace.Phase.COUNTDOWN) r.step(KartRace.STEP)
            return r.karts[0]
        }
        val good = start(-0.5f)
        assertEquals(1, good.start)
        assertTrue("turbo al via", good.boost > 0.9f)
        val early = start(-2.2f)
        assertEquals(-1, early.start)
        assertTrue("ruote che slittano", early.spin > 0.7f)
        val r = KartRace(anello(), 600f, 1f, 3, listOf("Tu"), humans = 1, seed = 1)
        r.run(KartRace.COUNTDOWN + 0.1f)
        assertEquals("senza premere: partenza normale", 0, r.karts[0].start)
    }

    @Test
    fun oggetti_pesatiSullaPosizione() {
        val first = KartRace.itemWeights(0f)
        val last = KartRace.itemWeights(1f)
        val boost = KartRace.ROLL_ITEMS.indexOf(KartItem.BOOST)
        val shield = KartRace.ROLL_ITEMS.indexOf(KartItem.SHIELD)
        assertTrue("l'ultimo trova più turbo", last[boost] > first[boost] * 2)
        assertTrue("il primo trova più scudi", first[shield] > last[shield] * 2)
    }

    @Test
    fun scudo_paraLaPalla() {
        val r = KartRace(anello(), 600f, 1f, 3, listOf("Tu", "Amico"), humans = 2, seed = 1)
        repeat((3.1f / KartRace.STEP).toInt()) {
            r.inputs.forEach { it.brake = true }
            r.step(KartRace.STEP)
        }
        val me = r.karts[0]
        val other = r.karts[1]
        other.x = me.x + cos(me.a) * 200f
        other.y = me.y + sin(me.a) * 200f
        other.idx = me.idx
        other.prevIdx = me.idx
        other.item = KartItem.SHIELD
        r.useItem(1)
        assertTrue(other.shield > 0f)
        me.item = KartItem.BALL
        r.useItem(0)
        var s = 0f
        while (r.balls.isNotEmpty() && s < 3f) {
            r.step(KartRace.STEP)
            s += KartRace.STEP
        }
        assertEquals("niente stordimento", 0f, other.stun, 0f)
        assertEquals("scudo consumato", 0f, other.shield, 0f)
    }

    @Test
    fun olio_testacoda_poiSiRipartenellaStessaDirezione() {
        val r = KartRace(anello(), 600f, 1f, 3, listOf("Tu", "Amico"), humans = 2, seed = 1)
        r.run(KartRace.COUNTDOWN + 0.1f)
        val k = r.karts[1]
        place(r, k, 400, 350f)
        place(r, r.karts[0], 800, 0f)
        r.inputs[0].brake = true
        val a0 = k.a
        r.oils += KartOil(k.x + cos(k.a) * 30f, k.y + sin(k.a) * 30f, owner = 0)
        r.run(0.2f)
        assertTrue("testacoda", k.slide > 0f)
        assertTrue("macchia consumata", r.oils.isEmpty())
        r.run(KartRace.SLIDE_T)
        assertEquals(0f, k.slide, 0f)
        val d = atan2(sin(k.a - a0), cos(k.a - a0))
        assertTrue("muso di nuovo in avanti ($d)", abs(d) < 0.15f)
        assertTrue("rallentato", k.speed < 300f)
    }
}
