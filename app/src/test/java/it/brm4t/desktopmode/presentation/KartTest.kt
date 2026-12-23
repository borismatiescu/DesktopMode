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
}
