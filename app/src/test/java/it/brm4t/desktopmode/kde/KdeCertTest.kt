package it.brm4t.desktopmode.kde

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * Identità KDE Connect: il certificato è scritto a mano in DER, quindi qui si controlla che Java
 * lo legga come un X.509 valido e firmato, e che il codice di verifica sia uguale dai due lati.
 */
class KdeCertTest {
    companion object {
        // RSA 2048 costa qualche centinaio di ms: due identità per tutta la classe.
        private lateinit var phone: KdeIdentity
        private lateinit var pc: KdeIdentity

        @JvmStatic
        @BeforeClass
        fun setUp() {
            phone = KdeIdentity.create("Telefono")
            pc = KdeIdentity.create("PC")
        }
    }

    @Test
    fun certificato_validoEAutofirmato() {
        val c = phone.certificate
        c.checkValidity()
        c.verify(c.publicKey) // lancia un'eccezione se la firma non torna
        assertTrue(c.subjectX500Principal.name.contains("CN=${phone.deviceId}"))
    }

    @Test
    fun id_comeLoVuoleKdeConnect() {
        assertEquals(32, phone.deviceId.length)
        assertTrue(KdeCore.validId(phone.deviceId))
        assertNotEquals(phone.deviceId, pc.deviceId)
    }

    @Test
    fun esportaERicarica() {
        val (id, key, cert) = phone.export()
        val loaded = KdeIdentity.load(id, key, cert, "Telefono")!!
        assertEquals(phone.deviceId, loaded.deviceId)
        assertArrayEquals(phone.certificate.encoded, loaded.certificate.encoded)
        assertArrayEquals(phone.privateKey.encoded, loaded.privateKey.encoded)
    }

    @Test
    fun ricarica_datiMancantiORovinati() {
        assertNull(KdeIdentity.load(null, "x", "y", "n"))
        assertNull(KdeIdentity.load("id", "non-base64!", "nemmeno", "n"))
    }

    @Test
    fun codiceDiVerifica_ugualeDaiDueLati() {
        val ts = 1_700_000_000L
        val mine = kdeVerificationKey(phone.certificate, pc.certificate, ts)
        val theirs = kdeVerificationKey(pc.certificate, phone.certificate, ts)
        assertEquals(mine, theirs)
        assertTrue(mine.matches(Regex("[0-9A-F]{8}")))
    }

    @Test
    fun codiceDiVerifica_protocollo7SenzaOra() {
        val v7 = kdeVerificationKey(phone.certificate, pc.certificate, null)
        val v8 = kdeVerificationKey(phone.certificate, pc.certificate, 1_700_000_000L)
        val v8later = kdeVerificationKey(phone.certificate, pc.certificate, 1_700_000_001L)
        assertNotEquals(v7, v8)
        assertNotEquals(v8, v8later)
    }

    @Test
    fun idValidi() {
        assertTrue(KdeCore.validId("a".repeat(32)))
        assertTrue(KdeCore.validId("_abc-DEF_0123456789abcdef0123456789"))
        assertFalse(KdeCore.validId("corto"))
        assertFalse(KdeCore.validId("a".repeat(39)))
        assertFalse(KdeCore.validId("a".repeat(31) + "/"))
    }

    @Test
    fun letturaRighe() {
        val input = ByteArrayInputStream("uno\ndue".toByteArray())
        assertEquals("uno", KdeCore.readLine(input))
        assertEquals("due", KdeCore.readLine(input))
        assertNull(KdeCore.readLine(input))
    }

    @Test(expected = IllegalStateException::class)
    fun letturaRighe_troppoLunga() {
        KdeCore.readLine(ByteArrayInputStream("abcdef\n".toByteArray()), max = 3)
    }
}
