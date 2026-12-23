package it.brm4t.desktopmode.web

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

/** WebSocket scritto a mano: handshake e messaggi nei due sensi. */
class LanSocketTest {
    @Test
    fun handshake_esempioDellaRfc6455() {
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", LanSocket.acceptKey("dGhlIHNhbXBsZSBub25jZQ=="))
    }

    @Test
    fun messaggioDelServer_lunghezze() {
        val small = LanSocket.frame(LanSocket.OP_TEXT, ByteArray(5))
        assertEquals(0x81.toByte(), small[0])
        assertEquals(5, small[1].toInt())
        assertEquals(7, small.size)
        val mid = LanSocket.frame(LanSocket.OP_BINARY, ByteArray(300))
        assertEquals(126, mid[1].toInt())
        assertEquals(300, ((mid[2].toInt() and 0xFF) shl 8) or (mid[3].toInt() and 0xFF))
        val big = LanSocket.frame(LanSocket.OP_BINARY, ByteArray(70_000))
        assertEquals(127, big[1].toInt())
        assertEquals(10 + 70_000, big.size)
    }

    /** Messaggio come lo manda un browser: sempre mascherato. */
    private fun masked(op: Int, payload: ByteArray): ByteArray {
        val mask = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        val head = if (payload.size < 126) {
            byteArrayOf((0x80 or op).toByte(), (0x80 or payload.size).toByte())
        } else {
            byteArrayOf((0x80 or op).toByte(), (0x80 or 126).toByte(), (payload.size shr 8).toByte(), payload.size.toByte())
        }
        val body = ByteArray(payload.size) { (payload[it].toInt() xor mask[it and 3].toInt()).toByte() }
        return head + mask + body
    }

    @Test
    fun messaggioDelBrowser_smascherato() {
        val text = """{"t":"ping","id":3}""".toByteArray()
        val r = LanSocket.readFrame(ByteArrayInputStream(masked(LanSocket.OP_TEXT, text)), 4096)!!
        assertEquals(LanSocket.OP_TEXT, r.first)
        assertArrayEquals(text, r.second)
        val bin = ByteArray(200) { it.toByte() }
        val r2 = LanSocket.readFrame(ByteArrayInputStream(masked(LanSocket.OP_BINARY, bin)), 4096)!!
        assertArrayEquals(bin, r2.second)
    }

    @Test
    fun messaggioTroppoGrande_chiude() {
        assertNull(LanSocket.readFrame(ByteArrayInputStream(masked(LanSocket.OP_TEXT, ByteArray(300))), 200))
    }

    @Test
    fun connessioneChiusa_null() {
        assertNull(LanSocket.readFrame(ByteArrayInputStream(ByteArray(0)), 4096))
    }
}
