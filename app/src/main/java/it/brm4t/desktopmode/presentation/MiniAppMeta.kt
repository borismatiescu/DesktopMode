package it.brm4t.desktopmode.presentation

/**
 * Cosa dichiara la pagina di una mini-app (permessi del ponte `window.fdc`).
 *
 * Kotlin puro, staccato da [MiniAppBridge] (che usa classi Android): si prova con i test sul PC.
 */
object MiniAppMeta {
    const val PERM_FILES = "files"
    const val PERM_NOTIFICATIONS = "notifications"
    const val PERM_APPS = "apps"
    /** Gioco "party": collegamento per gli amici (QR) e comandi dai loro browser. */
    const val PERM_PARTY = "party"
    val PERMS = listOf(PERM_FILES, PERM_NOTIFICATIONS, PERM_APPS, PERM_PARTY)

    private val PERMS_RE = Regex(
        """<meta[^>]+name\s*=\s*["']fdc-permissions["'][^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val CONTENT_RE = Regex("""content\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)

    /** Permessi dichiarati nella pagina (solo quelli che conosciamo, senza doppioni). */
    fun declared(html: String): List<String> {
        val tag = PERMS_RE.find(html)?.value ?: return emptyList()
        val content = CONTENT_RE.find(tag)?.groupValues?.get(1) ?: return emptyList()
        return content.split(',', ' ', ';').map { it.trim().lowercase() }.filter { it in PERMS }.distinct()
    }
}
