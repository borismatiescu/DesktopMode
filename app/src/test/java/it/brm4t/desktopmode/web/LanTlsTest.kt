package it.brm4t.desktopmode.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** Certificato https della festa ([LanTls.create], scritto a mano in DER). */
class LanTlsTest {
    private val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun parse(der: ByteArray) =
        CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate

    @Test
    fun certificatoValidoConIpNelSubjectAltName() {
        val now = System.currentTimeMillis()
        val cert = parse(LanTls.create("192.168.1.42", kp.public.encoded, kp.private, now))
        cert.verify(kp.public)
        cert.checkValidity()
        assertEquals(3, cert.version)
        assertTrue(cert.subjectX500Principal.name.contains("CN=192.168.1.42"))
        // GeneralName di tipo 7 = indirizzo IP.
        val san = cert.subjectAlternativeNames!!.map { it[0] as Int to it[1] as String }
        assertEquals(listOf(7 to "192.168.1.42"), san)
        assertTrue(cert.notAfter.time - now > 700L * 24 * 3600 * 1000)
    }

    @Test
    fun numeroDiSerieDiversoOgniVolta() {
        val a = parse(LanTls.create("10.0.0.2", kp.public.encoded, kp.private))
        val b = parse(LanTls.create("10.0.0.2", kp.public.encoded, kp.private))
        assertNotEquals(a.serialNumber, b.serialNumber)
        assertTrue(a.serialNumber.signum() > 0)
    }
}
