package it.brm4t.desktopmode.web

import android.content.Context

/**
 * Accesso alla condivisione nel browser: codice di 4 lettere mostrato solo sul telefono, cookie
 * valido un anno. La logica (gettoni, blocco dopo 5 errori) è in [LanAuth].
 */
object WebShareAuth {
    const val COOKIE = "fdc_web"
    const val COOKIE_MAX_AGE = 365L * 24 * 3600

    // Il lambda tocca WebShare solo quando serve (non nei test sul PC, dove manca il Looper).
    private val auth = LanAuth(COOKIE, "web_share", COOKIE_MAX_AGE) { WebShare.onMain(it) }

    /** Per la lista "Browser collegati" nella finestra del telefono. */
    val browsers get() = auth.browsers

    val code: String get() = auth.code

    fun init(context: Context) = auth.init(context)

    fun newCode(): String = auth.newCode()

    fun isBlocked(ip: String): Boolean = auth.isBlocked(ip)

    fun tryCode(ip: String, attempt: String, userAgent: String?): String? = auth.tryCode(ip, attempt, userAgent)

    fun setCookie(token: String): String = auth.setCookie(token)

    fun isAuthorized(cookieHeader: String?): Boolean = auth.isAuthorized(cookieHeader)

    /** Toglie un browser: dovrà rimettere il codice (e chi sta guardando viene scollegato). */
    fun revoke(hash: String) {
        auth.revoke(hash)
        WebShare.disconnectRevoked()
    }

    fun hashOfCookie(cookieHeader: String?): String? = auth.hashOfCookie(cookieHeader)

    fun isKnownHash(hash: String): Boolean = auth.isKnownHash(hash)

    internal fun tokenFrom(cookieHeader: String?): String? = auth.tokenFrom(cookieHeader)

    internal fun browserName(ua: String?): String = LanAuth.browserName(ua)
}
