package it.brm4t.desktopmode.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaProgressTest {
    @Test
    fun formatMs_minutiESecondi() {
        assertEquals("0:00", formatMs(0))
        assertEquals("0:59", formatMs(59_999))
        assertEquals("3:07", formatMs(187_000))
    }

    @Test
    fun formatMs_conLeOre() {
        assertEquals("1:00:05", formatMs(3_605_000))
    }

    @Test
    fun formatMs_negativoDiventaZero() {
        assertEquals("0:00", formatMs(-5_000))
    }
}
