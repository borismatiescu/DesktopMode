package it.brm4t.desktopmode.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MicaBlurTest {

    private fun channel(p: Int, shift: Int) = (p shr shift) and 0xFF

    @Test
    fun `un colore uniforme resta uguale`() {
        val px = IntArray(20 * 10) { 0xFF336699.toInt() }
        assertArrayEquals(px, boxBlur(px, 20, 10, radius = 4))
    }

    @Test
    fun `raggio zero non cambia niente e non tocca l'originale`() {
        val px = IntArray(6 * 4) { it * 1000 }
        val copy = px.copyOf()
        assertArrayEquals(px, boxBlur(px, 6, 4, radius = 0))
        val blurred = boxBlur(px, 6, 4, radius = 2)
        assertArrayEquals(copy, px)
        assertEquals(px.size, blurred.size)
    }

    @Test
    fun `un punto chiaro si allarga in modo morbido e simmetrico`() {
        val w = 31
        val h = 31
        val px = IntArray(w * h) { 0xFF000000.toInt() }
        px[15 * w + 15] = 0xFFFFFFFF.toInt()
        val out = boxBlur(px, w, h, radius = 1)
        val center = channel(out[15 * w + 15], 16)
        val near = channel(out[15 * w + 17], 16)
        val far = channel(out[15 * w + 25], 16)
        // Il centro si spegne, i vicini si accendono, lontano resta buio: niente quadretti netti.
        assertTrue(center in 1 until 255)
        assertTrue(near in 1..center)
        assertEquals(0, far)
        // Simmetria: a destra come a sinistra, sopra come sotto.
        assertEquals(out[15 * w + 13], out[15 * w + 17])
        assertEquals(out[13 * w + 15], out[17 * w + 15])
        // L'alfa resta pieno.
        assertTrue(out.all { it ushr 24 == 0xFF })
    }

    @Test
    fun `ai bordi niente alone scuro`() {
        // Bordo sinistro bianco, il resto nero: il pixel del bordo deve restare il più chiaro.
        val w = 12
        val h = 3
        val px = IntArray(w * h) { if (it % w == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }
        val out = boxBlur(px, w, h, radius = 2, passes = 1)
        val row = (0 until w).map { channel(out[w + it], 0) }
        assertEquals(row.sortedDescending(), row)
    }
}
