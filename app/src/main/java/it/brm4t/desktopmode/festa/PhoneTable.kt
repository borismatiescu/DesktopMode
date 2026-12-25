package it.brm4t.desktopmode.festa

import org.json.JSONArray
import org.json.JSONObject

/*
 * Parte pura della «Festa sul telefono» (niente classi Android: si prova con i test sul PC).
 * Il resto (server, schermata, WebView dell'host) è in PhoneParty.kt e PhonePartyActivity.kt.
 *
 * Messaggi:
 * - host (ponte, `table.batch`) → telefono: lotti di operazioni `{o:"state"|"private"|"event"|"save"|"menu", …}`;
 * - telefono → amici (WebSocket): `{t:"state", d}`, `{t:"private", d}`, `{t:"event", d}`, `{t:"sync", state, private}`
 *   (subito dopo il `welcome`: chi entra o rientra riceve l'ultimo stato), `{t:"reload"}`;
 * - amico → telefono: `{t:"act", d}` → evento `{type:"action", seat, data}` per l'host (stream SSE).
 */

/** Un giocatore per le pagine (il posto 0 è sempre chi ha il telefono, l'host). */
data class TableSeat(val seat: Int, val name: String, val color: String, val connected: Boolean)

/** Voce del gioco nel menu dell'host (☰). */
data class TableMenuItem(val id: String, val label: String)

/**
 * Ultimo stato della tavola: pubblico, privato di ogni posto e "memoria" dell'host. Il telefono lo
 * tiene perché chi entra o rientra (amico scollegato, pagina dell'host ricaricata) lo riceva subito,
 * senza codice apposta nei giochi.
 */
class PhoneTableCache(private val maxSeat: Int = 7) {
    /** Messaggio da mandare: [seat] null = a tutti gli amici. */
    data class Out(val seat: Int?, val text: String)

    /** Risultato di un lotto: messaggi per gli amici, menu nuovo (null = invariato), errori da mostrare nei log. */
    class Result(val out: List<Out>, val menu: List<TableMenuItem>?, val errors: List<String>)

    private val lock = Any()
    private var state: Any? = null
    /**
     * Versione dello stato (cresce a ogni `state`): va con lo stato e col `sync`, così un amico appena
     * entrato che riceve prima uno stato nuovo e poi il `sync` (preparato un attimo prima) non torna indietro.
     */
    private var version = 0
    private val privates = HashMap<Int, Any>()
    private var saved: Any? = null

    val hasState: Boolean get() = synchronized(lock) { state != null }

    fun clear() = synchronized(lock) {
        state = null
        privates.clear()
        saved = null
    }

    /** Il posto si è liberato: i suoi dati segreti non devono andare a chi lo prenderà dopo. */
    fun clearSeat(seat: Int) = synchronized(lock) { privates.remove(seat) }

    /** Applica un lotto di operazioni dell'host, nell'ordine in cui le ha fatte. */
    fun apply(ops: JSONArray): Result = synchronized(lock) {
        val out = ArrayList<Out>()
        val errors = ArrayList<String>()
        var menu: List<TableMenuItem>? = null
        for (i in 0 until ops.length()) {
            val op = ops.optJSONObject(i)
            if (op == null) {
                errors += "operazione non valida"
                continue
            }
            val d = op.opt("d") ?: JSONObject.NULL
            val type = op.optString("o")
            if (type in DATA_OPS && size(d) > MAX_DATA_CHARS) {
                errors += "$type troppo grande (massimo ${MAX_DATA_CHARS / 1024} KB)"
                continue
            }
            when (type) {
                "state" -> {
                    state = d.takeIf { it != JSONObject.NULL }
                    version++
                    out += Out(null, JSONObject().put("t", "state").put("d", d).put("v", version).toString())
                }
                "private" -> {
                    val seat = op.optInt("seat", -1)
                    if (seat !in 0..maxSeat) {
                        errors += "posto non valido: ${op.opt("seat")}"
                        continue
                    }
                    if (d == JSONObject.NULL) privates.remove(seat) else privates[seat] = d
                    if (seat > 0) out += Out(seat, JSONObject().put("t", "private").put("d", d).toString())
                }
                "event" -> out += Out(null, JSONObject().put("t", "event").put("d", d).toString())
                "save" -> saved = d.takeIf { it != JSONObject.NULL }
                "menu" -> menu = menuItems(op.optJSONArray("items"))
                else -> errors += "operazione sconosciuta: $type"
            }
        }
        Result(out, menu, errors)
    }

    /**
     * Per l'amico del posto [seat] appena entrato o rientrato: ultimo stato e i suoi dati segreti.
     * [page] = numero della pagina in corso: chi rientra con la pagina di prima (cambio di gioco o
     * «Ricomincia» persi mentre era scollegato) la ricarica invece di mescolare due giochi.
     */
    fun sync(seat: Int, page: Int = 0): String = synchronized(lock) {
        JSONObject().put("t", "sync").put("page", page).put("v", version)
            .put("state", state ?: JSONObject.NULL)
            .put("private", privates[seat] ?: JSONObject.NULL)
            .toString()
    }

    /** Primo evento per la pagina dell'host (appena apre lo stream): chi è, chi c'è e l'ultimo stato. */
    fun hello(me: TableSeat, players: List<TableSeat>, game: String): String = synchronized(lock) {
        JSONObject().put("type", "hello")
            .put("me", seatJson(me))
            .put("players", playersJson(players))
            .put("state", state ?: JSONObject.NULL)
            .put("private", privates[0] ?: JSONObject.NULL)
            .put("saved", saved ?: JSONObject.NULL)
            .put("game", game)
            .toString()
    }

    companion object {
        /** Massimo per uno stato, un dato privato o un evento (JSON scritto). */
        const val MAX_DATA_CHARS = 256 * 1024
        /** Voci del gioco nel menu dell'host. */
        const val MAX_MENU = 8
        private val DATA_OPS = setOf("state", "private", "event", "save")

        private fun size(d: Any): Int = when (d) {
            is JSONObject, is JSONArray -> d.toString().length
            is String -> d.length
            else -> 0
        }

        /** Voci del menu: al massimo [MAX_MENU], id e testo non vuoti e corti. */
        fun menuItems(arr: JSONArray?): List<TableMenuItem> {
            if (arr == null) return emptyList()
            val list = ArrayList<TableMenuItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim().take(40)
                val label = o.optString("label").trim().take(40)
                if (id.isEmpty() || label.isEmpty() || list.any { it.id == id }) continue
                list += TableMenuItem(id, label)
                if (list.size >= MAX_MENU) break
            }
            return list
        }

        fun seatJson(s: TableSeat): JSONObject = JSONObject().put("seat", s.seat).put("name", s.name)
            .put("color", s.color).put("connected", s.connected).put("host", s.seat == 0)

        fun playersJson(list: List<TableSeat>): JSONArray = JSONArray().apply { list.sortedBy { it.seat }.forEach { put(seatJson(it)) } }

        /** Messaggio di un amico per il gioco: solo `{t:"act", d}` diventa un'azione (null = altro). */
        fun action(seat: Int, msg: JSONObject): String? {
            if (msg.optString("t") != "act") return null
            return JSONObject().put("type", "action").put("seat", seat).put("data", msg.opt("d") ?: JSONObject.NULL).toString()
        }

        fun playersEvent(list: List<TableSeat>): String =
            JSONObject().put("type", "players").put("players", playersJson(list)).toString()

        fun menuEvent(id: String): String = JSONObject().put("type", "menu").put("id", id).toString()

        const val RELOAD = """{"t":"reload"}"""

        /** Script degli amici in testa alla pagina del gioco (servito dal server della festa), col numero della pagina. */
        fun friendScript(page: Int) = """<script src="/fdc-table.js?p=$page"></script>"""

        /** Pagina del gioco per gli amici: la stessa dell'host, con `fdc.table` lato amico in testa. */
        fun friendPage(html: String, page: Int = 0): String {
            val s = friendScript(page)
            val head = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
            if (head != null) return html.substring(0, head.range.last + 1) + s + html.substring(head.range.last + 1)
            return s + html
        }
    }
}
