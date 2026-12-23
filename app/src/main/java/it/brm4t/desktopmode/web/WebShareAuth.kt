package it.brm4t.desktopmode.web

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/** Un browser che ha già inserito il codice: entra col cookie senza rimetterlo. */
data class WebBrowser(val hash: String, val name: String, val added: Long, val lastSeen: Long)

/**
 * Accesso alla condivisione nel browser.
 *
 * - Codice di 4 lettere, nuovo a ogni avvio, mostrato solo sul telefono.
 * - Chi lo inserisce riceve un cookie con un gettone casuale lungo (valido un anno): le volte dopo
 *   entra direttamente. Qui salviamo solo l'impronta SHA-256 del gettone, non il gettone.
 * - 4 lettere sono poche (~280 mila combinazioni): dopo 5 errori quell'indirizzo aspetta un minuto.
 */
object WebShareAuth {
    const val COOKIE = "fdc_web"
    const val COOKIE_MAX_AGE = 365L * 24 * 3600

    // Senza lettere che si confondono (I/L con 1, O con 0).
    private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ"
    private const val PREFS = "web_share"
    private const val KEY_BROWSERS = "browsers"
    private const val MAX_FAILS = 5
    private const val BLOCK_MS = 60_000L

    private val random = SecureRandom()
    private var prefs: SharedPreferences? = null

    /** Per la lista "Browser collegati" nella finestra del telefono. */
    val browsers = mutableStateListOf<WebBrowser>()

    /** Impronte dei gettoni validi, leggibili dai thread del server (la lista sopra è per Compose). */
    private val knownHashes = ConcurrentHashMap.newKeySet<String>()

    @Volatile var code: String = ""
        private set

    private class Fails(var count: Int, var blockedUntil: Long)
    private val fails = HashMap<String, Fails>()

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        load()
    }

    fun newCode(): String {
        code = (1..4).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
        synchronized(fails) { fails.clear() }
        return code
    }

    /** true se [ip] ha sbagliato troppe volte e deve aspettare. */
    fun isBlocked(ip: String): Boolean = synchronized(fails) {
        val f = fails[ip] ?: return false
        f.blockedUntil > System.currentTimeMillis()
    }

    /** Controlla il codice; se è giusto restituisce il nuovo gettone da mettere nel cookie. */
    fun tryCode(ip: String, attempt: String, userAgent: String?): String? {
        if (isBlocked(ip)) return null
        val ok = code.isNotEmpty() && MessageDigest.isEqual(
            attempt.uppercase().toByteArray(), code.toByteArray(),
        )
        if (!ok) {
            synchronized(fails) {
                val f = fails.getOrPut(ip) { Fails(0, 0) }
                f.count++
                if (f.count >= MAX_FAILS) {
                    f.count = 0
                    f.blockedUntil = System.currentTimeMillis() + BLOCK_MS
                }
            }
            return null
        }
        synchronized(fails) { fails.remove(ip) }
        val bytes = ByteArray(32).also { random.nextBytes(it) }
        val token = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val now = System.currentTimeMillis()
        val entry = WebBrowser(hash(token), browserName(userAgent), now, now)
        knownHashes.add(entry.hash)
        WebShare.onMain {
            browsers.add(0, entry)
            save()
        }
        return token
    }

    /** Il cookie appartiene a un browser autorizzato? Aggiorna anche "ultimo accesso". */
    fun isAuthorized(cookieHeader: String?): Boolean {
        val token = tokenFrom(cookieHeader) ?: return false
        val h = hash(token)
        if (h !in knownHashes) return false
        WebShare.onMain {
            val i = browsers.indexOfFirst { it.hash == h }
            if (i >= 0) {
                browsers[i] = browsers[i].copy(lastSeen = System.currentTimeMillis())
                save()
            }
        }
        return true
    }

    /** Toglie un browser: dovrà rimettere il codice (e chi sta guardando viene scollegato). */
    fun revoke(hash: String) {
        knownHashes.remove(hash)
        browsers.removeAll { it.hash == hash }
        save()
        WebShare.disconnectRevoked()
    }

    fun hashOfCookie(cookieHeader: String?): String? = tokenFrom(cookieHeader)?.let(::hash)

    fun isKnownHash(hash: String): Boolean = hash in knownHashes

    internal fun tokenFrom(cookieHeader: String?): String? =
        cookieHeader?.split(';')
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("$COOKIE=") }
            ?.substringAfter('=')
            ?.takeIf { it.length in 20..100 }

    private fun hash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
            .joinToString("") { "%02x".format(it) }

    /** "Chrome su Windows", "Safari su iPhone"…: solo per riconoscerli nella lista. */
    internal fun browserName(ua: String?): String {
        val u = ua.orEmpty()
        val browser = when {
            "Edg/" in u -> "Edge"
            "OPR/" in u || "Opera" in u -> "Opera"
            "SamsungBrowser" in u -> "Samsung Internet"
            "Firefox/" in u || "FxiOS" in u -> "Firefox"
            "Chrome/" in u || "CriOS" in u -> "Chrome"
            "Safari/" in u -> "Safari"
            else -> "Browser"
        }
        val system = when {
            "iPhone" in u -> "iPhone"
            "iPad" in u -> "iPad"
            "Android" in u -> "Android"
            "Windows" in u -> "Windows"
            "CrOS" in u -> "Chromebook"
            "Mac OS X" in u || "Macintosh" in u -> "Mac"
            "Linux" in u -> "Linux"
            else -> null
        }
        return if (system != null) "$browser su $system" else browser
    }

    private fun load() {
        val raw = prefs?.getString(KEY_BROWSERS, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            browsers.clear()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                browsers.add(WebBrowser(o.getString("h"), o.optString("n"), o.optLong("a"), o.optLong("s")))
            }
            knownHashes.clear()
            browsers.forEach { knownHashes.add(it.hash) }
        }
    }

    private fun save() {
        val arr = JSONArray()
        browsers.forEach { b ->
            arr.put(JSONObject().put("h", b.hash).put("n", b.name).put("a", b.added).put("s", b.lastSeen))
        }
        prefs?.edit()?.putString(KEY_BROWSERS, arr.toString())?.apply()
    }
}
