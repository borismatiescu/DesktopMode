package it.brm4t.desktopmode.gyro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

class AirMathTest {

    /**
     * Il calcolo dell'orologio com'era prima del modulo comune (asse avanti fisso su X):
     * il calcolo generale con [Forward.WATCH] deve dare esattamente gli stessi numeri.
     */
    private fun oldWatch(g: FloatArray, wx: Float, wy: Float, wz: Float): Triple<Float, Float, Float>? {
        val gn = sqrt(g[0] * g[0] + g[1] * g[1] + g[2] * g[2])
        if (gn < 1f) return null
        val ux = g[0] / gn
        val uy = g[1] / gn
        val uz = g[2] / gn
        val fx = 1f
        if (abs(ux * fx) > 0.8f) return null
        val yaw = wx * ux + wy * uy + wz * uz
        val ay = uz * fx
        val az = -uy * fx
        val an = sqrt(ay * ay + az * az)
        if (an < 0.2f) return null
        val pitch = (wy * ay + wz * az) / an
        return Triple(yaw, pitch, wx * fx)
    }

    @Test
    fun orologio_stessi_valori_di_prima() {
        val rnd = Random(42)
        repeat(2000) {
            val g = FloatArray(3) { rnd.nextFloat() * 20f - 10f }
            val wx = rnd.nextFloat() * 8f - 4f
            val wy = rnd.nextFloat() * 8f - 4f
            val wz = rnd.nextFloat() * 8f - 4f
            val old = oldWatch(g, wx, wy, wz)
            val new = AirMath.rates(g, wx, wy, wz, Forward.WATCH)
            if (old == null) {
                assertNull(new)
            } else {
                assertNotNull(new)
                assertEquals(old.first, new!!.yaw, 1e-4f)
                assertEquals(old.second, new.pitch, 1e-4f)
                assertEquals(old.third, new.roll, 1e-4f)
            }
        }
    }

    // Telefono tenuto come un telecomando: schermo verso l'alto, lato in alto verso il monitor.
    private val flat = floatArrayOf(0f, 0f, 9.81f)

    @Test
    fun telefono_girare_a_sinistra_va_a_sinistra() {
        // Rotazione attorno alla verticale (Z verso l'alto), positiva = verso sinistra.
        val r = AirMath.rates(flat, 0f, 0f, 1f, Forward.PHONE)!!
        assertTrue(r.yaw > 0f) // GyroPointer usa dx = -yaw: cursore a sinistra
        assertEquals(0f, r.pitch, 1e-6f)
        assertEquals(0f, r.roll, 1e-6f)
    }

    @Test
    fun telefono_alzare_la_punta_va_in_su() {
        // Alzare il lato in alto = rotazione positiva attorno a X (Y verso Z).
        val r = AirMath.rates(flat, 1f, 0f, 0f, Forward.PHONE)!!
        assertTrue(r.pitch < 0f) // negativo = su sullo schermo
        assertEquals(0f, r.yaw, 1e-6f)
        assertEquals(0f, r.roll, 1e-6f)
    }

    @Test
    fun telefono_girare_la_chiave_e_solo_roll() {
        val r = AirMath.rates(flat, 0f, 5f, 0f, Forward.PHONE)!!
        assertEquals(5f, r.roll, 1e-6f)
        assertEquals(0f, r.yaw, 1e-6f)
        assertEquals(0f, r.pitch, 1e-6f)
    }

    @Test
    fun telefono_inclinato_verso_di_se_funziona_ancora() {
        // Schermo inclinato di 45° verso chi guarda: gravità fra Y e Z.
        val g = floatArrayOf(0f, 6.94f, 6.94f)
        val r = AirMath.rates(g, 0f, 0.707f, 0.707f, Forward.PHONE)!!
        // Rotazione attorno alla verticale vera: tutto yaw, niente roll "spurio" nel pitch.
        assertEquals(1f, r.yaw, 1e-3f)
        assertEquals(0f, r.pitch, 1e-3f)
    }

    @Test
    fun telefono_puntato_a_terra_o_in_alto_fermo() {
        // In piedi (lato in alto verso il soffitto): gravità lungo Y.
        assertNull(AirMath.rates(floatArrayOf(0f, 9.81f, 0f), 1f, 1f, 1f, Forward.PHONE))
        assertNull(AirMath.rates(floatArrayOf(0f, -9.81f, 0f), 1f, 1f, 1f, Forward.PHONE))
    }

    @Test
    fun zona_morta() {
        assertEquals(0f, AirMath.deadZone(0.02f), 0f)
        assertEquals(0f, AirMath.deadZone(-0.02f), 0f)
        assertEquals(0.07f, AirMath.deadZone(0.1f), 1e-6f)
        assertEquals(-0.07f, AirMath.deadZone(-0.1f), 1e-6f)
    }
}
