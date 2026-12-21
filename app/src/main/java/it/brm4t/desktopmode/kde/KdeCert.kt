package it.brm4t.desktopmode.kde

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Identità di DesktopMode verso KDE Connect: id del dispositivo, chiave RSA e certificato
 * autofirmato con CN = id (come fa KDE Connect). Il certificato lo scriviamo noi in DER,
 * così non serve BouncyCastle.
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

// --- Certificato X.509 autofirmato, scritto a mano in DER ---

private fun selfSignedCertificate(
    commonName: String,
    publicKeyInfo: ByteArray,
    privateKey: PrivateKey,
    notBefore: Date,
    notAfter: Date,
): ByteArray {
    val sha256WithRsa = Der.seq(Der.oid("1.2.840.113549.1.1.11"), Der.NULL)
    val name = Der.seq(
        Der.set(Der.seq(Der.oid("2.5.4.3"), Der.utf8(commonName))),
        Der.set(Der.seq(Der.oid("2.5.4.10"), Der.utf8("KDE"))),
        Der.set(Der.seq(Der.oid("2.5.4.11"), Der.utf8("KDE Connect"))),
    )
    val tbs = Der.seq(
        Der.explicit(0, Der.integer(BigInteger.valueOf(2))), // v3
        Der.integer(BigInteger.ONE),
        sha256WithRsa,
        name,
        Der.seq(Der.utcTime(notBefore), Der.utcTime(notAfter)),
        name,
        publicKeyInfo,
    )
    val sig = Signature.getInstance("SHA256withRSA").run {
        initSign(privateKey)
        update(tbs)
        sign()
    }
    return Der.seq(tbs, sha256WithRsa, Der.bitString(sig))
}

private object Der {
    val NULL = byteArrayOf(0x05, 0x00)

    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val n = content.size
        when {
            n < 0x80 -> out.write(n)
            n < 0x100 -> { out.write(0x81); out.write(n) }
            n < 0x10000 -> { out.write(0x82); out.write(n shr 8); out.write(n and 0xFF) }
            else -> { out.write(0x83); out.write(n shr 16); out.write((n shr 8) and 0xFF); out.write(n and 0xFF) }
        }
        out.write(content)
        return out.toByteArray()
    }

    fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { acc, p -> acc + p })
    fun set(vararg parts: ByteArray) = tlv(0x31, parts.fold(ByteArray(0)) { acc, p -> acc + p })
    fun integer(v: BigInteger) = tlv(0x02, v.toByteArray())
    fun utf8(s: String) = tlv(0x0C, s.toByteArray(Charsets.UTF_8))
    fun bitString(b: ByteArray) = tlv(0x03, byteArrayOf(0) + b)
    fun explicit(n: Int, content: ByteArray) = tlv(0xA0 + n, content)

    fun utcTime(d: Date): ByteArray {
        val f = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return tlv(0x17, f.format(d).toByteArray(Charsets.US_ASCII))
    }

    fun oid(dotted: String): ByteArray {
        val parts = dotted.split('.').map { it.toLong() }
        val out = ByteArrayOutputStream()
        out.write((parts[0] * 40 + parts[1]).toInt())
        for (p in parts.drop(2)) {
            var v = p
            val stack = ArrayList<Int>()
            stack.add((v and 0x7F).toInt())
            v = v shr 7
            while (v > 0) {
                stack.add(((v and 0x7F) or 0x80).toInt())
                v = v shr 7
            }
            stack.reversed().forEach { out.write(it) }
        }
        return tlv(0x06, out.toByteArray())
    }
}
