package it.brm4t.desktopmode.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class AiJobBufferTest {

    @Test
    fun pezziLettiDaDoveSiEraArrivati() {
        val b = AiJobBuffer()
        b.append("Ciao ")
        b.append("a tutti")
        val r1 = b.await(0, 0)
        assertEquals("Ciao a tutti", r1.text)
        assertFalse(r1.done)
        b.finish(null)
        val r2 = b.await(r1.text.length, 0)
        assertEquals("", r2.text)
        assertTrue(r2.done)
        assertNull(r2.error)
        // Dopo la fine non si aggiunge più niente.
        b.append("x")
        assertEquals("Ciao a tutti", b.await(0, 0).text)
    }

    @Test
    fun aspettaIlPezzoNuovo() {
        val b = AiJobBuffer()
        val t0 = System.currentTimeMillis()
        thread { Thread.sleep(150); b.append("eccomi") }
        val r = b.await(0, 5_000)
        val waited = System.currentTimeMillis() - t0
        assertEquals("eccomi", r.text)
        assertTrue("ha aspettato $waited ms", waited in 100..3_000)
    }

    @Test
    fun senzaNovitaEsceAllaScadenza() {
        val b = AiJobBuffer()
        val t0 = System.currentTimeMillis()
        val r = b.await(0, 200)
        assertEquals("", r.text)
        assertFalse(r.done)
        assertTrue(System.currentTimeMillis() - t0 >= 190)
    }

    @Test
    fun erroreSoloAllaFine() {
        val b = AiJobBuffer()
        b.append("mezza")
        b.finish("Modello non scaricato")
        val r = b.await(0, 0)
        assertEquals("mezza", r.text)
        assertTrue(r.done)
        assertEquals("Modello non scaricato", r.error)
    }
}
