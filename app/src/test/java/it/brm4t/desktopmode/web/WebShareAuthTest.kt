package it.brm4t.desktopmode.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Accesso al Desktop nel browser: codice di 4 lettere e blocco dopo troppi errori.
 * (Il caso "codice giusto" crea il gettone con android.util.Base64: non si prova sul PC.)
 */
class WebShareAuthTest {
    private lateinit var code: String

    @Before
    fun setUp() {
        code = WebShareAuth.newCode() // azzera anche gli errori
    }

    private fun wrongCode(): String = if (code == "AAAA") "BBBB" else "AAAA"

    @Test
    fun codice_quattroLettereSenzaQuelleCheSiConfondono() {
        repeat(200) {
            val c = WebShareAuth.newCode()
            assertEquals(4, c.length)
            assertTrue(c, c.all { it in 'A'..'Z' && it !in "ILO" })
        }
    }

    @Test
    fun cinqueErrori_bloccano() {
        val ip = "192.168.1.50"
        repeat(4) { assertNull(WebShareAuth.tryCode(ip, wrongCode(), null)) }
        assertFalse(WebShareAuth.isBlocked(ip))
        assertNull(WebShareAuth.tryCode(ip, wrongCode(), null))
        assertTrue(WebShareAuth.isBlocked(ip))
        // Bloccato: nemmeno il codice giusto entra.
        assertNull(WebShareAuth.tryCode(ip, code, null))
        // Gli altri indirizzi no.
        assertFalse(WebShareAuth.isBlocked("192.168.1.51"))
    }

    @Test
    fun nuovoCodice_sblocca() {
        val ip = "10.0.0.2"
        repeat(5) { WebShareAuth.tryCode(ip, wrongCode(), null) }
        assertTrue(WebShareAuth.isBlocked(ip))
        WebShareAuth.newCode()
        assertFalse(WebShareAuth.isBlocked(ip))
    }

    @Test
    fun cookie_letturaDelGettone() {
        val token = "x".repeat(43)
        assertEquals(token, WebShareAuth.tokenFrom("lang=it; ${WebShareAuth.COOKIE}=$token; altro=1"))
        assertNull(WebShareAuth.tokenFrom("${WebShareAuth.COOKIE}=corto"))
        assertNull(WebShareAuth.tokenFrom("altro=$token"))
        assertNull(WebShareAuth.tokenFrom(null))
    }

    @Test
    fun nomeDelBrowser() {
        assertEquals(
            "Chrome su Windows",
            WebShareAuth.browserName("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"),
        )
        assertEquals(
            "Edge su Windows",
            WebShareAuth.browserName("Mozilla/5.0 (Windows NT 10.0) AppleWebKit/537.36 Chrome/131.0 Safari/537.36 Edg/131.0"),
        )
        assertEquals(
            "Safari su iPhone",
            WebShareAuth.browserName("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 Version/17.0 Mobile/15E148 Safari/604.1"),
        )
        assertEquals(
            "Firefox su Android",
            WebShareAuth.browserName("Mozilla/5.0 (Android 14; Mobile; rv:133.0) Gecko/133.0 Firefox/133.0"),
        )
        assertEquals("Browser", WebShareAuth.browserName(null))
    }
}
