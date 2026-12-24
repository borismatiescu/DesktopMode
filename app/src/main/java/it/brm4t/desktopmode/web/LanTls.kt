package it.brm4t.desktopmode.web

import android.content.Context
import android.util.Log
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * https per il server della festa: certificato autofirmato fatto dall'app per l'IP del telefono.
 *
 * Serve perché i browser danno i sensori di movimento (giroscopio, inclinazione) solo alle pagine
 * https. Non esiste un certificato "vero" per 192.168.x.x: la prima volta il browser dell'amico
 * avvisa («Connessione non privata» → Avanzate → Procedi) e poi si ricorda la scelta per quel
 * certificato. Per questo il certificato si conserva e si rifà solo quando cambia l'IP; la chiave
 * RSA si crea una volta sola (circa un secondo, fuori dal thread principale).
 * Scelta dell'utente (24/12): questo invece di servizi tipo local-ip.sh, che hanno la chiave pubblica.
 */
object LanTls {
    private const val TAG = "FDC-Party"
    private const val DIR = "party-tls"

    private var cached: Pair<String, SSLContext>? = null

    /** Contesto TLS col certificato per [ip]; null se non riesce. Lento la prima volta: non dal thread principale. */
    @Synchronized
    fun context(context: Context, ip: String): SSLContext? {
        cached?.takeIf { it.first == ip }?.let { return it.second }
        return runCatching {
            val dir = File(context.filesDir, DIR).apply { mkdirs() }
            val keyFile = File(dir, "key.der")
            val pubFile = File(dir, "pub.der")
            val certFile = File(dir, "cert.der")
            val ipFile = File(dir, "cert.ip")
            val kf = KeyFactory.getInstance("RSA")
            var key: PrivateKey? = runCatching { kf.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes())) }.getOrNull()
            var pub: ByteArray? = pubFile.takeIf { it.isFile }?.readBytes()
            if (key == null || pub == null) {
                val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
                key = kp.private
                pub = kp.public.encoded
                keyFile.writeBytes(kp.private.encoded)
                pubFile.writeBytes(pub)
                certFile.delete()
            }
            val cf = CertificateFactory.getInstance("X.509")
            var cert = runCatching {
                if (ipFile.readText() != ip) null
                else (cf.generateCertificate(certFile.inputStream()) as X509Certificate).takeIf { it.notAfter.after(Date()) }
            }.getOrNull()
            if (cert == null) {
                cert = cf.generateCertificate(create(ip, pub!!, key!!).inputStream()) as X509Certificate
                certFile.writeBytes(cert.encoded)
                ipFile.writeText(ip)
                Log.i(TAG, "Certificato https nuovo per $ip")
            }
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setKeyEntry("key", key, CharArray(0), arrayOf(cert))
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, CharArray(0)) }
            val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, SecureRandom()) }
            cached = ip to ctx
            ctx
        }.onFailure { Log.w(TAG, "https non disponibile", it) }.getOrNull()
    }

    /** Certificato per [ip], valido due anni (numero di serie casuale: ogni certificato è diverso). */
    internal fun create(ip: String, publicKeyInfo: ByteArray, key: PrivateKey, now: Long = System.currentTimeMillis()): ByteArray {
        val day = 24L * 3600 * 1000
        return selfSignedCertificate(
            commonName = ip,
            organization = "DesktopMode",
            unit = "Festa",
            publicKeyInfo = publicKeyInfo,
            privateKey = key,
            notBefore = Date(now - day),
            notAfter = Date(now + 730 * day),
            serial = BigInteger(63, SecureRandom()).add(BigInteger.ONE),
            ipAddresses = listOf(ip),
        )
    }
}
