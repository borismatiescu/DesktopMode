package it.brm4t.desktopmode.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Statistiche dei consumi: formato del file, totali, sessioni, stima del costo aggiuntivo. */
class EnergyStatsTest {

    private fun row(
        start: Long,
        uah: Long = 10_000,
        charging: Boolean = false,
        tags: Map<String, Int> = emptyMap(),
        dur: Int = 60,
        cpuApp: Long = 0,
    ) = EnergyRow(start, dur, uah, charging, 80, 300, cpuApp, 0, 0, 0, tags)

    @Test
    fun rigaAndataERitorno() {
        val r = EnergyRow(1_766_740_000_000, 61, 9_500, true, 77, 312, 1200, 340, 5000, 700,
            mapOf("cast:cavo" to 61, "app:firebrowser" to 40))
        assertEquals(r, EnergyRow.decode(r.encode()))
        val noTags = r.copy(tags = emptyMap())
        assertEquals(noTags, EnergyRow.decode(noTags.encode()))
    }

    @Test
    fun righeRovinateSiSaltano() {
        assertNull(EnergyRow.decode(""))
        assertNull(EnergyRow.decode("1;60;100"))
        assertNull(EnergyRow.decode("x;60;1;0;1;1;1;1;1;1;"))
        assertNull(EnergyRow.decode("1;0;1;0;1;1;1;1;1;1;")) // durata zero
    }

    @Test
    fun separatoriTolti() {
        assertEquals("a_b_c_d", EnergyRow.cleanTag("a;b|c=d"))
    }

    @Test
    fun milliampereDelMinuto() {
        // 10 mAh in un minuto = 600 mA.
        assertEquals(600.0, row(0).milliAmps, 1e-9)
    }

    @Test
    fun iMinutiInCaricaNonContanoPerIMilliampere() {
        val rows = listOf(
            row(0, uah = 10_000, tags = mapOf("cast:cavo" to 60)),
            row(60_000, uah = -20_000, charging = true, tags = mapOf("cast:cavo" to 60)),
        )
        val s = EnergyStats.summarize(rows)
        assertEquals(120, s.seconds)
        assertEquals(60, s.batterySeconds)
        assertEquals(10.0, s.usedMah, 1e-9)
        assertEquals(600.0, s.avgMilliAmps!!, 1e-9)
        val cavo = s.tags.single { it.tag == "cast:cavo" }
        assertEquals(120.0, cavo.seconds, 1e-9)
        assertEquals(60.0, cavo.batterySeconds, 1e-9)
        assertEquals(600.0, cavo.avgMilliAmps!!, 1e-9)
    }

    @Test
    fun quoteDelMinutoPerFunzione() {
        // Browser attivo metà minuto: gli va metà dei mAh e metà della CPU.
        val s = EnergyStats.summarize(listOf(row(0, uah = 12_000, cpuApp = 1000, tags = mapOf("app:firebrowser" to 30))))
        val b = s.tags.single()
        assertEquals(6.0, b.usedMah, 1e-9)
        assertEquals(500.0, b.cpuMs, 1e-9)
        assertNull(b.avgMilliAmps) // solo 30 s a batteria: troppo poco
    }

    @Test
    fun sessioniDivisePerPause() {
        val rows = listOf(
            row(0), row(60_000), row(120_000 + 2 * 60_000), // pausa di 2 min: stessa sessione
            row(10 * 60_000 + 3 * 60_000 + 1), // pausa di più di 3 min: nuova
        )
        val s = EnergyStats.sessions(rows.shuffled(Random(1)))
        assertEquals(listOf(3, 1), s.map { it.size })
    }

    @Test
    fun costoAggiuntivoRitrovato() {
        // Telefono finto: base 400 mA, il cavo aggiunge 300, il browser (rispetto al desktop vuoto) 200, KDE 15.
        val rnd = Random(7)
        val rows = (0 until 600).map { i ->
            val cavo = rnd.nextBoolean()
            val browser = if (cavo) rnd.nextInt(0, 61) else 0
            val kde = rnd.nextInt(0, 2) * 60
            val ma = 400.0 + (if (cavo) 300.0 else 0.0) + 200.0 * browser / 60 + 15.0 * kde / 60 + rnd.nextDouble(-40.0, 40.0)
            val tags = buildMap {
                if (cavo) {
                    put("cast:cavo", 60)
                    if (browser > 0) put("app:firebrowser", browser)
                    if (browser < 60) put("app:desktop", 60 - browser)
                }
                if (kde > 0) put("kde", kde)
            }
            row(i * 60_000L, uah = (ma * 1000 / 60).toLong(), tags = tags)
        }
        val extra = EnergyStats.extraCosts(rows)
        assertEquals(300.0, extra.getValue("cast:cavo"), 15.0)
        assertEquals(200.0, extra.getValue("app:firebrowser"), 15.0)
        assertEquals(15.0, extra.getValue("kde"), 10.0)
        assertTrue("il desktop vuoto è il riferimento", "app:desktop" !in extra)
    }

    @Test
    fun costoAggiuntivoSenzaDatiBastanti() {
        // Pochi minuti, o funzione sempre accesa (non c'è il confronto): niente stima.
        assertTrue(EnergyStats.extraCosts((0 until 20).map { row(it * 60_000L, tags = mapOf("kde" to 60)) }).isEmpty())
        assertTrue(EnergyStats.extraCosts((0 until 200).map { row(it * 60_000L, tags = mapOf("kde" to 60)) }).isEmpty())
        // In carica non conta.
        assertTrue(EnergyStats.extraCosts((0 until 200).map { row(it * 60_000L, charging = true, tags = mapOf("kde" to it % 2 * 60)) }).isEmpty())
    }

    @Test
    fun csvConEtichetteLeggibili() {
        val csv = EnergyStats.toCsv(
            listOf(row(0, uah = 1_500, tags = mapOf("app:kart" to 60))),
            time = { "ora" },
            label = { EnergyStats.label(it) { id -> if (id == "kart") "Curva" else id } },
        )
        val lines = csv.trim().lines()
        assertEquals(2, lines.size)
        assertEquals("ora;60;1,500;no;80;30,0;0;0;0;0;Curva 60s", lines[1])
    }
}
