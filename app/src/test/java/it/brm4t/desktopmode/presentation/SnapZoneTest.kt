package it.brm4t.desktopmode.presentation

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Aggancio delle finestre trascinate sui bordi (e Win + frecce). */
class SnapZoneTest {
    private val area = IntSize(1000, 500)

    private fun at(x: Float, y: Float) = SnapZone.at(Offset(x, y), area)

    @Test
    fun bordiLaterali_meta() {
        assertEquals(SnapZone.LEFT, at(0f, 250f))
        assertEquals(SnapZone.RIGHT, at(999f, 250f))
    }

    @Test
    fun angoli_quarti() {
        // La fascia degli angoli è il 22% dell'altezza (110 px).
        assertEquals(SnapZone.TOP_LEFT, at(0f, 10f))
        assertEquals(SnapZone.BOTTOM_LEFT, at(5f, 495f))
        assertEquals(SnapZone.TOP_RIGHT, at(995f, 100f))
        assertEquals(SnapZone.BOTTOM_RIGHT, at(999f, 490f))
    }

    @Test
    fun bordoAlto_schermoIntero() {
        assertEquals(SnapZone.MAXIMIZE, at(500f, 0f))
    }

    @Test
    fun inMezzo_nessunAggancio() {
        assertNull(at(500f, 250f))
        assertNull(at(20f, 250f))
    }

    @Test
    fun areaVuota_nessunAggancio() {
        assertNull(SnapZone.at(Offset.Zero, IntSize(0, 0)))
    }

    @Test
    fun riquadri() {
        assertEquals(Rect(0f, 0f, 1000f, 500f), SnapZone.MAXIMIZE.bounds(area))
        assertEquals(Rect(500f, 0f, 1000f, 500f), SnapZone.RIGHT.bounds(area))
        assertEquals(Rect(0f, 250f, 500f, 500f), SnapZone.BOTTOM_LEFT.bounds(area))
    }

    @Test
    fun latiDestraSinistra() {
        assertTrue(SnapZone.TOP_LEFT.isLeft)
        assertTrue(SnapZone.BOTTOM_RIGHT.isRight)
        assertFalse(SnapZone.MAXIMIZE.isLeft)
        assertFalse(SnapZone.MAXIMIZE.isRight)
    }
}
