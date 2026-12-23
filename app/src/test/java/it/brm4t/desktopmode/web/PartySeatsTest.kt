package it.brm4t.desktopmode.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Posti della festa: primo libero, riconnessione col cookie, fila, posto tenuto per un minuto. */
class PartySeatsTest {
    @Test
    fun entrano_neiPostiLiberi() {
        val p = PartySeats(3)
        assertEquals(1, p.join("a", "Anna")!!.seat)
        assertEquals(2, p.join("b", "")!!.seat)
        assertEquals("Amico 2", p.get(2)!!.name)
        assertEquals(3, p.join("c", "Ciro")!!.seat)
        assertNull(p.join("d", "Dario"))
        assertEquals(1, p.waitingPosition("d"))
        assertNull(p.join("e", "Elio"))
        assertEquals(2, p.waitingPosition("e"))
    }

    @Test
    fun rientro_stessoPosto() {
        val p = PartySeats(3)
        p.join("a", "Anna")
        p.join("b", "Bea")
        p.lost("a", 1000)
        assertEquals(false, p.get(1)!!.connected)
        // Un nuovo arrivato non prende il posto di chi è caduto.
        assertEquals(3, p.join("c", "Ciro")!!.seat)
        val back = p.join("a", "")!!
        assertEquals(1, back.seat)
        assertEquals("Anna", back.name)
        assertTrue(back.connected)
    }

    @Test
    fun dopoUnMinuto_postoLibero_eLaFilaAvanza() {
        val p = PartySeats(1, graceMs = 60_000)
        p.join("a", "Anna")
        assertNull(p.join("b", "Bea"))
        p.lost("a", 0)
        assertTrue(p.expire(59_000).isEmpty())
        assertNull(p.nextWaiting())
        assertEquals(listOf("a"), p.expire(61_000).map { it.hash })
        assertEquals("b", p.nextWaiting())
        assertEquals(1, p.join("b", "Bea")!!.seat)
        assertEquals(0, p.waitingPosition("b"))
    }

    @Test
    fun liberato_vaInFilaSeRientraAPostiPieni() {
        val p = PartySeats(1)
        p.join("a", "Anna")
        p.free("a")
        p.join("b", "Bea")
        assertNull(p.join("a", "Anna"))
        assertEquals(1, p.waitingPosition("a"))
    }

    @Test
    fun nomi_puliti() {
        assertEquals("Luca", PartySeats.cleanName("  Luca \n"))
        assertEquals("Anna Maria", PartySeats.cleanName("Anna\t  Maria"))
        assertEquals("Bartolomeo d", PartySeats.cleanName("Bartolomeo detto Meo"))
        assertEquals("", PartySeats.cleanName(null))
        assertEquals(12, PartySeats.cleanName("😀".repeat(20)).codePointCount(0, 24))
    }
}
