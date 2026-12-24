package it.brm4t.desktopmode.presentation

import org.json.JSONObject
import java.io.File
import java.util.Locale

/*
 * Parte pura della festa delle mini-app (niente classi Android: si prova con i test sul PC).
 * Il resto (server, finestra, ponte) è in MiniAppParty.kt.
 */

/**
 * Eventi della festa in attesa che la pagina della mini-app li legga (stream SSE).
 *
 * Gli `input` dello stesso posto non ancora letti si fondono: resta solo l'ultimo, spostato in coda
 * (dopo i messaggi arrivati prima di lui). Così una pagina lenta non accumula ritardo sui comandi,
 * e i messaggi (rari, importanti) non si perdono. Oltre [max] eventi si buttano i più vecchi.
 */
class PartyEventQueue(private val max: Int = 1000) {
    private class Ev(val inputSeat: Int, val json: String)

    private val list = ArrayDeque<Ev>()
    private val lock = Object()

    /** Eventi buttati perché la pagina non leggeva (per i log e i test). */
    var dropped = 0
        private set

    fun add(json: String) = synchronized(lock) {
        push(Ev(-1, json))
        lock.notifyAll()
    }

    /** Comando del posto [seat]: sostituisce quello non ancora letto dello stesso posto. */
    fun input(seat: Int, json: String) = synchronized(lock) {
        val i = list.indexOfFirst { it.inputSeat == seat }
        if (i >= 0) list.removeAt(i)
        push(Ev(seat, json))
        lock.notifyAll()
    }

    private fun push(e: Ev) {
        if (list.size >= max) {
            list.removeFirst()
            dropped++
        }
        list.addLast(e)
    }

    val size: Int get() = synchronized(lock) { list.size }

    /**
     * Aspetta fino a [timeoutMs] che ci sia qualcosa e lo prende tutto (lista vuota = niente di
     * nuovo). null = [valid] è diventato falso (lo stream è stato sostituito): non prende nulla,
     * così gli eventi restano al lettore nuovo.
     */
    fun take(timeoutMs: Long, valid: () -> Boolean = { true }): List<String>? = synchronized(lock) {
        val end = System.currentTimeMillis() + timeoutMs
        while (list.isEmpty() && valid()) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) break
            lock.wait(left)
        }
        if (!valid()) return null
        val out = list.map { it.json }
        list.clear()
        out
    }

    /** Sveglia chi aspetta in [take] (per controllare di nuovo `valid`). */
    fun wake() = synchronized(lock) { lock.notifyAll() }

    fun clear() = synchronized(lock) {
        list.clear()
        lock.notifyAll()
    }
}

/**
 * Comandi veloci dal pad: binari, 4 byte `[2][x][y][pulsanti]`, con x e y da -127 a 127 (interi con
 * segno) e i pulsanti a bit: 1 A, 2 B, 4 C, 8 D, 16 Start. Il primo byte distingue il formato
 * (quello di Curva comincia con 1).
 * Con i sensori di movimento accesi (`fdc.pad.motion`) il pad aggiunge 2 byte `[tx][ty]`:
 * l'inclinazione del telefono, da -127 a 127 come gli assi. 4 byte = niente inclinazione.
 */
object PadInput {
    const val TYPE = 2
    const val A = 1
    const val B = 2
    const val C = 4
    const val D = 8
    const val START = 16
    private const val ALL = A or B or C or D or START

    /** [tiltX]/[tiltY] = inclinazione del telefono (-1..1), null se il pad non usa i sensori. */
    data class State(val x: Float, val y: Float, val buttons: Int, val tiltX: Float? = null, val tiltY: Float? = null)

    // I byte di Kotlin hanno già il segno: -127..127 (il -128 vale come -127).
    private fun axis(b: Byte) = (b.toInt() / 127f).coerceIn(-1f, 1f)
    private fun byte(v: Float) = Math.round(v.coerceIn(-1f, 1f) * 127).toByte()

    fun decode(data: ByteArray): State? {
        if (data.size < 4 || data[0].toInt() != TYPE) return null
        val tilt = data.size >= 6
        return State(
            axis(data[1]), axis(data[2]), data[3].toInt() and ALL,
            if (tilt) axis(data[4]) else null, if (tilt) axis(data[5]) else null,
        )
    }

    fun encode(x: Float, y: Float, buttons: Int, tiltX: Float? = null, tiltY: Float? = null): ByteArray {
        val base = byteArrayOf(TYPE.toByte(), byte(x), byte(y), (buttons and ALL).toByte())
        return if (tiltX == null) base else base + byteArrayOf(byte(tiltX), byte(tiltY ?: 0f))
    }
}

/** Eventi per la pagina della mini-app (JSON, un oggetto per evento). */
object PartyEvents {
    private fun num(v: Float) = String.format(Locale.ROOT, "%.3f", v).trimEnd('0').trimEnd('.').let { if (it == "-0") "0" else it }

    fun input(seat: Int, s: PadInput.State): String =
        """{"type":"input","seat":$seat,"x":${num(s.x)},"y":${num(s.y)},""" +
            """"a":${s.buttons and PadInput.A != 0},"b":${s.buttons and PadInput.B != 0},""" +
            """"c":${s.buttons and PadInput.C != 0},"d":${s.buttons and PadInput.D != 0},""" +
            """"start":${s.buttons and PadInput.START != 0},""" +
            """"tilt":${if (s.tiltX == null) "null" else """{"x":${num(s.tiltX)},"y":${num(s.tiltY ?: 0f)}}"""}}"""

    /** [phone] = è il pad aperto sul telefono stesso (chi ha il telefono gioca da questo posto). */
    fun join(seat: Int, name: String, color: String, phone: Boolean = false): String =
        JSONObject().put("type", "join").put("seat", seat).put("name", name).put("color", color).put("phone", phone).toString()

    /** Chi ha il telefono gioca col pad dal posto [pad] (null = di nuovo con tastiera e controller, posto 0). */
    fun host(pad: Int?): String = """{"type":"host","pad":${pad ?: "null"}}"""

    fun leave(seat: Int): String = """{"type":"leave","seat":$seat}"""

    /** Nome cambiato o collegamento perso/ritrovato. */
    fun player(seat: Int, name: String, connected: Boolean): String =
        JSONObject().put("type", "player").put("seat", seat).put("name", name).put("connected", connected).toString()

    /**
     * Messaggio di testo dal browser di un amico: solo `{t:"m", d:…}` diventa un evento "message"
     * (gli altri tipi sono della festa o sconosciuti: null).
     */
    fun fromPad(seat: Int, msg: JSONObject): String? {
        if (msg.optString("t") != "m") return null
        return JSONObject().put("type", "message").put("seat", seat).put("data", msg.opt("d") ?: JSONObject.NULL).toString()
    }

    /** Messaggio della mini-app per il browser di un amico. */
    fun toPad(data: Any?): String = JSONObject().put("t", "m").put("d", data ?: JSONObject.NULL).toString()
}

/** Pagina del pad di una mini-app: dal file `pad.html` della sua cartella o dal `<template id="fdc-pad">`. */
object PadPage {
    private val TEMPLATE_RE = Regex(
        """<template[^>]*\bid\s*=\s*["']fdc-pad["'][^>]*>(.*?)</template\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private val COMMENT_RE = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)

    /**
     * Contenuto del `<template id="fdc-pad">` di [html] (null = la mini-app usa il pad generico).
     * Senza i commenti HTML: uno che cita il template (come nella spiegazione in testa) non conta.
     */
    fun fromTemplate(html: String): String? =
        TEMPLATE_RE.find(html.replace(COMMENT_RE, ""))?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    /** Script della festa in testa al pad: `Party` (party.js), `PartyMotion` (motion.js) e `fdc.pad` (fdc-pad.js). */
    const val SCRIPTS = """<script src="/party.js"></script><script src="/motion.js"></script><script src="/fdc-pad.js"></script>"""

    fun inject(html: String): String {
        val head = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
        if (head != null) return html.substring(0, head.range.last + 1) + SCRIPTS + html.substring(head.range.last + 1)
        // Pezzo di pagina senza <head> (come nei template): gli script davanti.
        return SCRIPTS + html
    }

    private val EXTRA_EXT = setOf("png", "jpg", "jpeg", "gif", "webp", "svg", "mp3", "ogg", "wav", "css", "js", "json", "woff2")

    /**
     * File in più del pad (`/m/<nome>`) nella cartella [root] della mini-app: solo nomi semplici
     * (niente cartelle, "..", file nascosti), solo tipi da pagina, mai la pagina della mini-app.
     */
    fun extraFile(root: File, name: String): File? {
        if (name.isEmpty() || name.length > 80 || name.startsWith(".")) return null
        if (name.any { it == '/' || it == '\\' || it == '%' || it < ' ' || it == ':' }) return null
        if (name.substringAfterLast('.', "").lowercase() !in EXTRA_EXT) return null
        val f = File(root, name)
        val rootPath = root.canonicalPath
        val canon = runCatching { f.canonicalFile }.getOrNull() ?: return null
        if (canon.parentFile?.path != rootPath) return null
        return canon.takeIf { it.isFile }
    }
}
