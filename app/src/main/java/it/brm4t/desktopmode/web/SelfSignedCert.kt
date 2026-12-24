package it.brm4t.desktopmode.web

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.security.PrivateKey
import java.security.Signature
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Certificato X.509 autofirmato, scritto a mano in DER (così non serve BouncyCastle). Lo usano
 * l'identità di KDE Connect (KdeCert) e l'https della festa ([LanTls]).
 *
 * [ipAddresses] = indirizzi IP del server nell'estensione subjectAltName: i browser confrontano
 * l'indirizzo con quelli (senza, oltre a "autorità sconosciuta" segnalerebbero anche "nome sbagliato").
 */
internal fun selfSignedCertificate(
    commonName: String,
    organization: String,
    unit: String,
    publicKeyInfo: ByteArray,
    privateKey: PrivateKey,
    notBefore: Date,
    notAfter: Date,
    serial: BigInteger = BigInteger.ONE,
    ipAddresses: List<String> = emptyList(),
): ByteArray {
    val sha256WithRsa = Der.seq(Der.oid("1.2.840.113549.1.1.11"), Der.NULL)
    val name = Der.seq(
        Der.set(Der.seq(Der.oid("2.5.4.3"), Der.utf8(commonName))),
        Der.set(Der.seq(Der.oid("2.5.4.10"), Der.utf8(organization))),
        Der.set(Der.seq(Der.oid("2.5.4.11"), Der.utf8(unit))),
    )
    val fields = mutableListOf(
        Der.explicit(0, Der.integer(BigInteger.valueOf(2))), // v3
        Der.integer(serial),
        sha256WithRsa,
        name,
        Der.seq(Der.utcTime(notBefore), Der.utcTime(notAfter)),
        name,
        publicKeyInfo,
    )
    if (ipAddresses.isNotEmpty()) {
        // subjectAltName (2.5.29.17): GeneralName iPAddress = [7] con i 4 (o 16) byte dell'indirizzo.
        val names = ipAddresses.map { Der.tlv(0x87, InetAddress.getByName(it).address) }
        val san = Der.seq(Der.oid("2.5.29.17"), Der.octetString(Der.seq(*names.toTypedArray())))
        fields += Der.explicit(3, Der.seq(san))
    }
    val tbs = Der.seq(*fields.toTypedArray())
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
    fun octetString(b: ByteArray) = tlv(0x04, b)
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
