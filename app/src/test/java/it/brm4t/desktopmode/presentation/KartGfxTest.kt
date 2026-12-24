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
