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
    /** Domande al modello dell'Assistente sul telefono (`fdc.ai`). */
    const val PERM_AI = "ai"
    val PERMS = listOf(PERM_FILES, PERM_NOTIFICATIONS, PERM_APPS, PERM_PARTY, PERM_AI)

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

    /**
     * Icona dichiarata dalla pagina, proposta all'installazione al posto della sola lista predefinita.
     * La mini-app è un file solo, quindi conta solo un `<link rel="icon">` (o `apple-touch-icon`) con
     * indirizzo `data:`:
     * - PNG/JPEG/WebP/GIF in base64 → [PageIcon.Raster];
     * - SVG con dentro un `<text>` corto (il classico favicon-emoji: `<svg …><text …>🐍</text></svg>`) →
     *   [PageIcon.Emoji], disegnata come le icone predefinite (Android non sa disegnare gli SVG da solo;
     *   gli altri SVG si ignorano). Colore del cerchio: `<meta name="theme-color">` se c'è.
     * `apple-touch-icon` vince su `icon` perché di solito è più grande.
     */
    sealed interface PageIcon {
        class Raster(val bytes: ByteArray) : PageIcon
        data class Emoji(val symbol: String, val color: Int?) : PageIcon
    }

    /** Oltre questa dimensione (già decodificata) l'icona non si usa: è un'icona, non una foto. */
    const val MAX_ICON_BYTES = 1024 * 1024

    // Le parti tra virgolette si saltano intere: l'SVG dentro href contiene dei ">".
    private val LINK_RE = Regex("""<link\b(?:[^>"']|"[^"]*"|'[^']*')*>""", RegexOption.IGNORE_CASE)
    private fun attr(tag: String, name: String): String? =
        Regex("""\b$name\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE).find(tag)
            ?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }
    private val THEME_RE = Regex("""<meta[^>]+name\s*=\s*["']theme-color["'][^>]*>""", RegexOption.IGNORE_CASE)
    private val SVG_TEXT_RE = Regex("""<text\b[^>]*>(.*?)</text>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val RASTER = setOf("image/png", "image/jpeg", "image/jpg", "image/webp", "image/gif")

    fun icon(html: String): PageIcon? {
        val links = LINK_RE.findAll(html).mapNotNull { m ->
            val rel = attr(m.value, "rel")?.lowercase()?.split(' ') ?: return@mapNotNull null
            val href = attr(m.value, "href")?.trim()?.takeIf { it.startsWith("data:", ignoreCase = true) }
                ?: return@mapNotNull null
            when {
                "apple-touch-icon" in rel -> 0 to href
                "icon" in rel -> 1 to href
                else -> null
            }
        }.sortedBy { it.first }.map { it.second }
        return links.firstNotNullOfOrNull { fromDataUri(it, html) }
    }

    private fun fromDataUri(uri: String, html: String): PageIcon? = runCatching {
        val comma = uri.indexOf(',')
        if (comma < 0) return null
        val head = uri.substring(5, comma).lowercase().split(';').map { it.trim() }
        val mime = head.first()
        val base64 = "base64" in head
        val payload = uri.substring(comma + 1)
        when {
            mime in RASTER && base64 -> {
                val bytes = java.util.Base64.getMimeDecoder().decode(payload)
                bytes.takeIf { it.isNotEmpty() && it.size <= MAX_ICON_BYTES }?.let { PageIcon.Raster(it) }
            }
            mime == "image/svg+xml" -> {
                val svg = if (base64) {
                    String(java.util.Base64.getMimeDecoder().decode(payload), Charsets.UTF_8)
                } else {
                    // Nei data: il "+" è un carattere vero, non uno spazio come nei moduli.
                    java.net.URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8")
                }
                val text = SVG_TEXT_RE.find(svg)?.groupValues?.get(1)?.let(::decodeEntities)?.trim()
                text?.takeIf { it.isNotEmpty() && it.codePointCount(0, it.length) <= 4 }
                    ?.let { PageIcon.Emoji(it, themeColor(html)) }
            }
            else -> null
        }
    }.getOrNull()

    private val FESTA_RE = Regex("""<meta[^>]+name\s*=\s*["']fdc-party["'][^>]*>""", RegexOption.IGNORE_CASE)

    /**
     * Gioco per la «Festa sul telefono»: `<meta name="fdc-party" content="telefono">`. Questi giochi
     * si giocano solo sui telefoni (host + amici col QR, stessa pagina, `fdc.table`), non sul monitor.
     */
    fun phoneParty(html: String): Boolean {
        val tag = FESTA_RE.find(html)?.value ?: return false
        val content = CONTENT_RE.find(tag)?.groupValues?.get(1) ?: return false
        return content.split(',', ' ', ';').any { it.trim().equals("telefono", ignoreCase = true) }
    }

    private val DESCRIPTION_RE = Regex("""<meta[^>]+name\s*=\s*["']description["'][^>]*>""", RegexOption.IGNORE_CASE)
    private val CONTENT_DQ_RE = Regex("""content\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)

    /** `<meta name="description">` (mostrata nell'installatore e negli esempi), al massimo 200 caratteri. */
    fun description(html: String): String? {
        val tag = DESCRIPTION_RE.find(html)?.value ?: return null
        val m = CONTENT_DQ_RE.find(tag) ?: return null
        return decodeEntities(m.groupValues[1].ifEmpty { m.groupValues[2] }).trim().take(200).takeIf { it.isNotEmpty() }
    }

    /** `<meta name="theme-color" content="#rgb">` o `#rrggbb`, come colore opaco; null se manca o non si capisce. */
    fun themeColor(html: String): Int? {
        val tag = THEME_RE.find(html)?.value ?: return null
        var hex = CONTENT_RE.find(tag)?.groupValues?.get(1)?.trim()?.removePrefix("#") ?: return null
        if (hex.length == 3) hex = hex.map { "$it$it" }.joinToString("")
        if (hex.length != 6) return null
        return hex.toLongOrNull(16)?.let { (0xFF000000 or it).toInt() }
    }

    private val NUM_ENTITY_RE = Regex("&#(x[0-9a-fA-F]+|[0-9]+);")

    private fun decodeEntities(s: String) = NUM_ENTITY_RE.replace(s) { m ->
        val v = m.groupValues[1]
        val cp = if (v.startsWith("x")) v.drop(1).toIntOrNull(16) else v.toIntOrNull()
        cp?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: m.value
    }
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")
}
