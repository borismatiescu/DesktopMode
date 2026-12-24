package it.brm4t.desktopmode.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.hypot

/** Grafica di Curva: impostazioni, temi, bordo pista ed effetti (le parti pure). */
class KartGfxTest {

    private fun anello(): KartTrack = KartTrack(KartTrackDef.parse(File("src/main/assets/kart/anello.pista").readText()))

    @Test
    fun impostazioni_siSalvanoESiRileggono() {
        val g = KartGfx(look = 4, quality = 2, kart3d = false, clouds = false, mountains = true, props = 1, particles = false,
            fov = true, shake = false, speedLines = false, grain = true, newHud = false)
        assertEquals(g, KartGfx.decode(g.encode()))
        assertEquals(KartGfx(), KartGfx.decode(null))
        assertEquals(KartGfx(), KartGfx.decode("roba a caso;look=99;q=-1;k3=forse"))
    }

    @Test
    fun ogniRigaCambiaQualcosa_eTornaIndietro() {
        val g = KartGfx()
        assertEquals(KartGfx.ROWS, g.rows().size)
        for (row in 0 until KartGfx.ROWS) {
            val changed = g.change(row, 1)
            assertTrue("la riga $row cambia", changed != g)
            assertEquals("la riga $row torna com'era", g, changed.change(row, -1))
        }
    }

    @Test
    fun qualitaAutomatica_secondoIRiquadri() {
        val auto = KartGfx(quality = 0)
        assertEquals(2, auto.level(1))
        assertEquals(1, auto.level(2))
        assertEquals(0, auto.level(4))
        assertEquals(2, KartGfx(quality = 3).level(4))
        assertEquals(0, KartGfx(quality = 1).level(1))
    }

    @Test
    fun stile_dellaPista_diPrima_oScelto() {
        assertNull(KartGfx(look = KartGfx.LOOK_CLASSIC).theme("neve"))
        assertEquals("neve", KartGfx(look = KartGfx.LOOK_TRACK).theme("neve")?.name)
        assertEquals("notte", KartGfx(look = KartGfx.LOOK_TRACK).theme(null)?.name)
        assertEquals("giorno", KartGfx(look = 3).theme("neve")?.name)
        assertEquals(KartGfx.LOOKS.size - 2, KartTheme.ALL.size)
    }

    @Test
    fun temaNelFileDellaPista() {
        val base = """{"mondo":4000,"punti":[[500,500],[3000,500],[3000,3000],[500,3000]]"""
        assertEquals("deserto", KartTrackDef.parse("$base,\"tema\":\"Deserto\"}").theme)
        assertNull("tema sconosciuto: quello di serie", KartTrackDef.parse("$base,\"tema\":\"luna\"}").theme)
        assertNull(KartTrackDef.parse("$base}").theme)
    }

    @Test
    fun bordoPista_maiSullaStrada_eSempreUguale() {
        val t = anello()
        val props = KartScenery.build(t)
        assertEquals(props.size, KartScenery.build(t).size)
        assertTrue("gomme nelle curve", props.count { it.kind == KartScenery.TYRE } > 10)
        assertTrue("lampioni", props.count { it.kind == KartScenery.LAMP } >= 10)
        assertTrue("vegetazione", props.count { it.kind == KartScenery.VEG } > 150)
        for (o in props) {
            val i = t.nearestGlobal(o.x, o.y)
            val d = hypot(t.x[i] - o.x, t.y[i] - o.y)
            // Le gomme stanno oltre i cordoli, il resto oltre la ghiaia.
            val min = t.width / 2 + if (o.kind == KartScenery.VEG) 95f else 15f
            assertTrue("oggetto ${o.kind} a $d dalla linea centrale", d >= min)
            assertTrue(o.variant in 0..3)
        }
    }

    @Test
    fun sterzoTouchpad_piuLontanoPiuSterza() {
        assertEquals(0f, steerFromDrag(3f, 120f), 0f) // tremolio del dito
        val a = steerFromDrag(30f, 120f)
        val b = steerFromDrag(60f, 120f)
        assertTrue("più lontano più sterza: $a < $b", a > 0f && b > a)
        assertEquals(1f, steerFromDrag(500f, 120f), 0f)
        assertEquals(-steerFromDrag(60f, 120f), steerFromDrag(-60f, 120f), 1e-6f)
    }

    /** Kart lanciato sul traguardo in derapata a destra per [secs] secondi con lo sterzo [steer] (Media). */
    private fun drift(steer: Float, secs: Float): KartRace {
        val race = KartRace(anello(), 600f, KartSettings.DRIFTS[2].second, 3, listOf("Tu"), humans = 1, seed = 1)
        val k = race.karts[0]
        repeat(((KartRace.COUNTDOWN + 0.1f) / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        val t = race.track
        k.x = t.x[0]; k.y = t.y[0]; k.idx = 0; k.prevIdx = 0
        k.a = kotlin.math.atan2(t.ty[0], t.tx[0])
        k.vx = t.tx[0] * 500f
        k.vy = t.ty[0] * 500f
        val inp = race.inputs[0]
        inp.steer = 1f
        inp.drift = true
        repeat((0.15f / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        inp.steer = steer
        repeat((secs / KartRace.STEP).toInt()) { race.step(KartRace.STEP) }
        return race
    }

    /** Angolo fra muso e direzione di moto (positivo = il kart va a destra del muso). */
    private fun slip(k: Kart): Float {
        var d = kotlin.math.atan2(k.vy, k.vx) - k.a
        while (d > Math.PI) d -= (2 * Math.PI).toFloat()
        while (d < -Math.PI) d += (2 * Math.PI).toFloat()
        return d
    }

    @Test
    fun derapata_scivolaDavvero_dalLatoDInizio() {
        val inward = drift(1f, 0.6f).karts[0]
        val neutral = drift(0f, 0.6f).karts[0]
        val counter = drift(-1f, 0.6f).karts[0]
        assertTrue("ancora in derapata a destra", inward.drifting && counter.drifting && counter.driftDir == 1f)
        // Derapata a destra: il muso guarda a destra, il kart va a sinistra del muso (verso l'esterno).
        val sIn = -slip(inward)
        val sNe = -slip(neutral)
        val sCo = -slip(counter)
        assertTrue("di traverso verso l'interno: $sIn", sIn > 0.3f && sIn < 0.6f)
        assertTrue("neutro: $sNe", sNe > 0.2f && sNe < sIn)
        assertTrue("al contrario meno di traverso ma dallo stesso lato: $sCo", sCo > 0.08f && sCo < sNe)
        // Scivolare non fa andare più forte.
        assertTrue("velocità ${inward.speed}", inward.speed <= 600f * 1.02f)
    }

    @Test
    fun saltinoEGirata_aInizioDerapata() {
        val race = drift(1f, 0f)
        val fx = KartFx()
        val k = race.karts[0]
        k.drifting = false
        fx.update(race, 1f / 60, particles = false)
        k.drifting = true
        k.driftDir = 1f
        fx.update(race, 1f / 60, particles = false)
        repeat(8) { fx.update(race, 1f / 60, particles = false) }
        assertTrue("in aria: ${fx.hopHeight(0)}", fx.hopHeight(0) > 3f)
        assertTrue("girato verso destra: ${fx.hopYaw(0)}", fx.hopYaw(0) > 0.1f)
        repeat(60) { fx.update(race, 1f / 60, particles = false) }
        assertEquals("di nuovo a terra", 0f, fx.hopHeight(0), 0f)
        assertEquals("resta solo la scivolata vera", 0f, fx.hopYaw(0), 0f)
    }

    @Test
    fun effetti_fumoInDerapata_campoVisivo_scossa() {
        val t = anello()
        val race = KartRace(t, 600f, 1f, 3, listOf("Tu"), humans = 1, seed = 2)
        val fx = KartFx()
        val k = race.karts[0]
        // In corsa e in derapata: escono fumo e (dopo mezzo secondo) scintille.
        k.vx = 500f * kotlin.math.cos(k.a)
        k.vy = 500f * kotlin.math.sin(k.a)
        k.drifting = true
        k.driftT = 0.8f
        repeat(60) { fx.update(race, 1f / 60, particles = true) }
        assertTrue("particelle: ${fx.count}", fx.count > 20)
        assertTrue("scintille", (0 until fx.count).any { fx.kind[it] == KartFx.SPARK })
        assertTrue("campo visivo più largo in velocità: ${fx.fov[0]}", fx.fov[0] < 0.97f)
        // Senza particelle (impostazione spenta) quelle vecchie finiscono e non ne nascono altre.
        repeat(120) { fx.update(race, 1f / 60, particles = false) }
        assertEquals(0, fx.count)
        // Urto: la velocità crolla di colpo.
        k.vx = 0f
        k.vy = 0f
        fx.update(race, 1f / 60, particles = false)
        assertTrue("scossa: ${fx.shake[0]}", fx.shake[0] > 0.2f)
    }
}
