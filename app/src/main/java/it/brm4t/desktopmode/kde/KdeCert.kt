package it.brm4t.desktopmode.kde

import it.brm4t.desktopmode.web.selfSignedCertificate
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Identità di DesktopMode verso KDE Connect: id del dispositivo, chiave RSA e certificato
 * autofirmato con CN = id (come fa KDE Connect), scritto in DER da [selfSignedCertificate].
 */
class KdeIdentity(
    val deviceId: String,
    val name: String,
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
) {
    /** Da salvare: id, chiave (PKCS#8) e certificato, in Base64. */
    fun export(): Triple<String, String, String> = Triple(
        deviceId,
        Base64.getEncoder().encodeToString(privateKey.encoded),
        Base64.getEncoder().encodeToString(certificate.encoded),
    )

    companion object {
        /** Ricarica un'identità salvata con [export]; null se manca o non è valida. */
        fun load(deviceId: String?, key: String?, cert: String?, name: String): KdeIdentity? = runCatching {
            if (deviceId == null || key == null || cert == null) return null
            val pk = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(key)))
            val c = parseCertificate(Base64.getDecoder().decode(cert))
            if (c.notAfter.before(Date())) return null
            KdeIdentity(deviceId, name, pk, c)
        }.getOrNull()

        /** Nuova identità: id casuale di 32 caratteri, RSA 2048, certificato valido 10 anni. */
        fun create(name: String): KdeIdentity {
            val id = UUID.randomUUID().toString().replace("-", "")
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048)
            val kp = kpg.generateKeyPair()
            val now = System.currentTimeMillis()
            val year = 365L * 24 * 3600 * 1000
            val der = selfSignedCertificate(
                commonName = id,
                organization = "KDE",
                unit = "KDE Connect",
                publicKeyInfo = kp.public.encoded,
                privateKey = kp.private,
                notBefore = Date(now - year),
                notAfter = Date(now + 10 * year),
            )
            return KdeIdentity(id, name, kp.private, parseCertificate(der))
        }

        fun parseCertificate(der: ByteArray): X509Certificate =
            CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
    }
}

/** Codice di verifica a 8 caratteri mostrato durante l'associazione (uguale a quello sul PC). */
fun kdeVerificationKey(mine: X509Certificate, theirs: X509Certificate, timestamp: Long?): String {
    val a = mine.publicKey.encoded
    val b = theirs.publicKey.encoded
    // Prima la chiave "maggiore" (confronto byte per byte senza segno), come KDE Connect.
    val concat = if (compareUnsigned(a, b) < 0) b + a else a + b
    // Protocollo 8: c'entra anche l'ora della richiesta; con il 7 solo le chiavi.
    val data = if (timestamp != null) concat + timestamp.toString().toByteArray() else concat
    val hash = MessageDigest.getInstance("SHA-256").digest(data)
    return hash.joinToString("") { "%02x".format(it) }.substring(0, 8).uppercase(Locale.ROOT)
}

private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
    for (i in 0 until minOf(a.size, b.size)) {
        val x = a[i].toInt() and 0xFF
        val y = b[i].toInt() and 0xFF
        if (x != y) return x - y
    }
    return a.size - b.size
}
