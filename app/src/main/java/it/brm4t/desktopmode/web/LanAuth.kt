package it.brm4t.desktopmode.web

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** Un browser che ha già inserito il codice: entra col cookie senza rimetterlo. */
data class WebBrowser(val hash: String, val name: String, val added: Long, val lastSeen: Long)

/**
 * Accesso con codice + cookie per i server della rete locale (Desktop nel browser, feste).
 *
 * - Codice di 4 lettere, nuovo a ogni avvio.
 * - Chi lo inserisce riceve un cookie con un gettone casuale lungo (valido [maxAgeSec]): le volte
 *   dopo entra direttamente. Qui salviamo solo l'impronta SHA-256 del gettone, non il gettone.
 * - 4 lettere sono poche (~280 mila combinazioni): dopo 5 errori quell'indirizzo aspetta un minuto.
 *
 * [onMain] porta sul thread principale le modifiche alla lista [browsers] (letta da Compose).
 */
class LanAuth(
    val cookieName: String,
    private val prefsName: String,
    val maxAgeSec: Long,
    private val onMain: (() -> Unit) -> Unit,
) {
    private val random = SecureRandom()
    private var prefs: SharedPreferences? = null

    /** Per le liste "Browser collegati" nelle finestre. */
    val browsers = mutableStateListOf<WebBrowser>()

    /** Impronta del gettone → quando è stato dato (leggibile dai thread del server). */
    private val known = ConcurrentHashMap<String, Long>()

    @Volatile var code: String = ""
        private set

    private class Fails(var count: Int, var blockedUntil: Long)
    private val fails = HashMap<String, Fails>()

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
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
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val now = System.currentTimeMillis()
        val entry = WebBrowser(hash(token), browserName(userAgent), now, now)
        known[entry.hash] = now
        onMain {
            browsers.add(0, entry)
            save()
        }
        return token
    }

    /** Intestazione Set-Cookie per un gettone appena dato. */
    fun setCookie(token: String): String =
        // Lax e non Strict: aperto dal QR (fotocamera) il primo caricamento arriva "da fuori"
        // e con Strict il cookie non verrebbe mandato. Il WebSocket controlla comunque l'Origin.
        "Set-Cookie: $cookieName=$token; Max-Age=$maxAgeSec; Path=/; HttpOnly; SameSite=Lax"

    /** Il cookie appartiene a un browser autorizzato (e non scaduto)? Aggiorna anche "ultimo accesso". */
    fun isAuthorized(cookieHeader: String?): Boolean {
        val token = tokenFrom(cookieHeader) ?: return false
        val h = hash(token)
        val added = known[h] ?: return false
        if (expired(added)) return false
        onMain {
            val i = browsers.indexOfFirst { it.hash == h }
            if (i >= 0) {
                browsers[i] = browsers[i].copy(lastSeen = System.currentTimeMillis())
                save()
            }
        }
        return true
    }

    /** Toglie un browser: dovrà rimettere il codice. Chi lo usa scollega le connessioni aperte. */
    fun revoke(hash: String) {
        known.remove(hash)
        browsers.removeAll { it.hash == hash }
        save()
    }

    fun hashOfCookie(cookieHeader: String?): String? = tokenFrom(cookieHeader)?.let(::hash)

    fun isKnownHash(hash: String): Boolean = known[hash]?.let { !expired(it) } == true

    fun tokenFrom(cookieHeader: String?): String? =
        cookieHeader?.split(';')
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("$cookieName=") }
            ?.substringAfter('=')
            ?.takeIf { it.length in 20..100 }

    private fun expired(added: Long): Boolean = System.currentTimeMillis() - added > maxAgeSec * 1000

    private fun hash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun load() {
        val raw = prefs?.getString(KEY_BROWSERS, null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            browsers.clear()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val b = WebBrowser(o.getString("h"), o.optString("n"), o.optLong("a"), o.optLong("s"))
                // I gettoni scaduti non servono più: il browser rimetterà il codice.
                if (!expired(b.added)) browsers.add(b)
            }
            known.clear()
            browsers.forEach { known[it.hash] = it.added }
        }
    }

    private fun save() {
        val arr = JSONArray()
        browsers.forEach { b ->
            arr.put(JSONObject().put("h", b.hash).put("n", b.name).put("a", b.added).put("s", b.lastSeen))
        }
        prefs?.edit()?.putString(KEY_BROWSERS, arr.toString())?.apply()
    }

    companion object {
        // Senza lettere che si confondono (I/L con 1, O con 0).
        private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ"
        private const val KEY_BROWSERS = "browsers"
        private const val MAX_FAILS = 5
        private const val BLOCK_MS = 60_000L

        /** "Chrome su Windows", "Safari su iPhone"…: solo per riconoscerli nella lista. */
        fun browserName(ua: String?): String {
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
    }
}
