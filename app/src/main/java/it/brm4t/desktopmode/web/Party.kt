package it.brm4t.desktopmode.web

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.brm4t.desktopmode.desktop.DesktopSession
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Un giocatore per l'interfaccia (istantanea che non cambia: Compose la confronta).
 * [phone] = è il pad aperto sul telefono stesso: chi ha il telefono gioca da quel posto.
 */
data class PartyPlayer(val seat: Int, val name: String, val connected: Boolean, val rtt: Int, val phone: Boolean = false)

/**
 * Il gioco che ospita la festa. I metodi "on…" senza nota arrivano dai thread del server: devono
 * solo salvare i dati (il motore li legge al suo passo).
 */
interface PartyHost {
    /** Pagina servita su `/` agli amici (in `assets/party/`). */
    val page: String
    /** Nome del gioco: nella pagina degli amici e nell'errore "collegamento già usato da…". */
    val title: String get() = "un altro gioco"
    /** Posti per gli amici (1..[Party.MAX_SEATS]); lo 0 è sempre chi gioca col telefono. */
    val seats: Int get() = 3
    /**
     * Quanto si tiene il posto a chi si scollega. Un minuto nei giochi veloci; la Festa sul telefono
     * tiene di più (fra un turno e l'altro gli amici posano il telefono e lo schermo si spegne).
     */
    val seatGraceMs: Long get() = 60_000
    /** Pagina propria al posto dell'asset [page] (il pad di una mini-app); null = l'asset. */
    fun pageHtml(): ByteArray? = null
    /** File in più della pagina su `/m/<nome>` (tipo MIME e contenuto); null = non c'è. */
    fun extraFile(name: String): Pair<String, ByteArray>? = null
    /** Nome di chi gioca col telefono nella lista dei giocatori. */
    val hostName: String get() = DesktopSession.playerName
    /** Colore del posto (`#rrggbb`), uguale a quello del kart sul monitor. */
    fun seatColor(seat: Int): String

    /** Comandi binari di un amico (es. sterzo e pulsanti). */
    fun onInput(seat: Int, data: ByteArray) {}

    /** Messaggi di testo del gioco (quelli della festa li gestisce il server). */
    fun onMessage(seat: Int, msg: JSONObject) {}

    /** Thread principale: un posto si è liberato (l'amico non c'è più: il suo comando va azzerato). */
    fun onSeatFreed(seat: Int) {}

    /** Thread principale: lista degli amici aggiornata (dopo gli [onSeatFreed] dello stesso cambio). */
    fun onPlayers(players: List<PartyPlayer>) {}

    /**
     * Messaggi da mandare all'amico del posto [seat] subito dopo il `welcome` (thread del server):
     * la Festa sul telefono ci manda l'ultimo stato del gioco, così chi entra o rientra lo vede subito.
     */
    fun welcomeMessages(seat: Int): List<String> = emptyList()
}

/**
 * Festa sulla rete locale: gli amici aprono il QR mostrato sul monitor e giocano dal loro browser.
 *
 * Un server separato da quello del Desktop nel browser (che funziona solo senza monitor), sulle
 * porte 8000–8003, con un cookie suo (`fdc_party`, valido un giorno: i cookie non distinguono le
 * porte). È acceso solo mentre il gioco è aperto. In più rispetto a WebShare: solo dispositivi della
 * rete locale, Host solo come indirizzo IP (niente DNS rebinding), limiti sui messaggi.
 *
 * Messaggi (testo JSON; i comandi del gioco sono binari):
 * - pagina → telefono: `hello {name}`, `ping {id, rtt}`, `name {name}`, `leave`;
 * - telefono → pagina: `welcome {seat, name, color}`, `wait {pos}`, `pong {id}`, `lobby {players}`,
 *   `replaced`, `kick`, `bye`.
 */
object Party {
    private const val TAG = "FDC-Party"
    const val COOKIE = "fdc_party"
    /** Posti per gli amici al massimo (il server accetta 8 WebSocket: 7 posti + uno in fila). */
    const val MAX_SEATS = 7

    var active by mutableStateOf(false)
        private set
    /** "IP:porta" del telefono nella rete locale (null = niente rete). */
    var address by mutableStateOf<String?>(null)
        private set
    var code by mutableStateOf("")
        private set
    /** Amici seduti (posti 1..3). */
    var players by mutableStateOf<List<PartyPlayer>>(emptyList())
        private set
    var waiting by mutableIntStateOf(0)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Indirizzo completo col codice (per il QR): chi lo inquadra entra senza scrivere nulla. */
    val qrUrl: String? get() = address?.let { "http://$it/$code" }
    val shortUrl: String? get() = address?.let { "http://$it" }
    /**
     * Indirizzo del pad per il telefono stesso («Gioca col pad»): 127.0.0.1 invece dell'IP della rete,
     * così va anche senza Wi‑Fi e la pagina è "sicura" per il browser (sensori di movimento senza https).
     */
    val localUrl: String? get() = server?.let { "http://127.0.0.1:${it.port}/$code" }

    private val main = Handler(Looper.getMainLooper())
    val auth = LanAuth(COOKIE, "party", 24L * 3600) { onMain(it) }

    private var server: PartyServer? = null
    private var host: PartyHost? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val tick = object : Runnable {
        override fun run() {
            server?.tick()
            refreshAddress()
            if (active) main.postDelayed(this, 5_000)
        }
    }

    fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /** Il gioco che ha la festa adesso (null = nessuno). */
    val owner: PartyHost? get() = host

    fun isOwner(h: PartyHost): Boolean = active && host === h

    /** Amici seduti, solo se la festa è di [h] (un altro gioco non deve vederli). */
    fun playersOf(h: PartyHost): List<PartyPlayer> = if (host === h) players else emptyList()

    /**
     * Apre la festa per [h]. Un solo gioco alla volta: se è già aperta per un gioco di un altro tipo
     * (Curva contro una mini-app) non la tocca e restituisce il motivo da mostrare; null = aperta.
     * Se è di un gioco dello stesso tipo (un'altra finestra di Curva) passa a [h], come prima.
     */
    fun start(context: Context, h: PartyHost): String? {
        val app = context.applicationContext
        val current = host
        if (active && current != null && current !== h && current.javaClass != h.javaClass) {
            return "Il collegamento per gli amici è già usato da «${current.title}»: chiudilo e riprova"
        }
        auth.init(app)
        host = h
        if (active) return null
        val s = PartyServer.start(app, ::currentHost)
        if (s == null) {
            host = null
            error = "Non riesco ad aprire il collegamento per gli amici"
            return error
        }
        server = s
        code = auth.newCode()
        error = null
        active = true
        refreshAddress()
        wifiLock = LanNet.lowLatencyLock(app, "fdc:party")
        main.postDelayed(tick, 5_000)
        Log.i(TAG, "Festa aperta su $address")
        return null
    }

    /** Chiude la festa se è ancora di [h]: gli amici vedono "festa finita". */
    fun stop(h: PartyHost) {
        if (host !== h) return
        host = null
        if (!active) return
        active = false
        main.removeCallbacks(tick)
        server?.stop()
        server = null
        runCatching { wifiLock?.release() }
        wifiLock = null
        players = emptyList()
        waiting = 0
    }

    private fun currentHost(): PartyHost? = host

    private fun refreshAddress() {
        val s = server ?: return
        val a = LanNet.address(s.port)
        if (a != address) address = a
        s.ensureTls(LanNet.localIp())
    }

    /** Manda un messaggio di testo all'amico del posto [seat] (da qualsiasi thread). */
    fun send(seat: Int, text: String) {
        server?.send(seat, text)
    }

    fun broadcast(text: String) {
        server?.broadcast(text)
    }

    /** Posto del pad aperto sul telefono stesso («Gioca col pad»), anche se ora è chiuso; null = nessuno. */
    val phoneSeat: Int? get() = players.firstOrNull { it.phone }?.seat

    /**
     * «Esci dal pad»: il telefono lascia subito il suo posto (senza aspettare il minuto che si tiene a
     * chi si scollega), così il gioco rimette il posto 0 con tastiera e controller.
     */
    fun releasePhone() {
        server?.releasePhone()
    }

    /** Il tuo nome è cambiato (⚙ del telefono): il pad aperto sul telefono lo prende subito. */
    fun renamePhone(name: String) {
        server?.renamePhone(name)
    }

    /** Manda via l'amico del posto [seat]: dovrà rimettere il codice (che intanto cambia). */
    fun kick(seat: Int) {
        val s = server ?: return
        s.kick(seat)?.let { hash -> auth.revoke(hash) }
        code = auth.newCode()
    }

    internal fun publish(list: List<PartyPlayer>, waitingCount: Int, freed: List<Int>) = onMain {
        if (!active) return@onMain
        if (list != players) players = list
        waiting = waitingCount
        freed.forEach { host?.onSeatFreed(it) }
        host?.onPlayers(list)
    }
}

/** Il server della festa: posti, ping, inoltro dei comandi al gioco. */
internal class PartyServer private constructor(
    private val context: Context,
    private val host: () -> PartyHost?,
) : LanServer.Handler {
    private lateinit var lan: LanServer
    val port: Int get() = lan.port

    /**
     * Stesso server anche in https (porte 8443–8446), per i pad che usano i sensori di movimento:
     * stesso gestore, stessi posti e cookie (i cookie non distinguono porta e http/https). Parte
     * poco dopo (il certificato si crea la prima volta); null = non ancora o non disponibile.
     */
    @Volatile private var tls: LanServer? = null
    @Volatile private var stopped = false
    /** IP per cui c'è (o sta partendo) l'https: il certificato vale solo per quello. */
    @Volatile private var tlsIp: String? = null

    /**
     * Avvia l'https per [ip] se non c'è o se l'IP è cambiato (chiamata all'avvio e ogni 5 secondi).
     * Prima partiva una volta sola: senza rete all'apertura (hotspot acceso dopo) non partiva mai, e
     * con l'IP cambiato restava il certificato del vecchio indirizzo. In un thread: la prima volta la
     * chiave RSA richiede circa un secondo.
     */
    fun ensureTls(ip: String?) {
        if (ip == null || stopped) return
        synchronized(this) {
            if (ip == tlsIp) return
            tlsIp = ip
        }
        Thread({
            val ctx = LanTls.context(context, ip) ?: return@Thread
            val old = synchronized(this) { tls.also { tls = null } }
            old?.stop(300)
            val t = LanServer.start(TLS_PORTS, this, options(), "FDC-Party", ctx) ?: return@Thread
            val keep = synchronized(this) { if (stopped || tlsIp != ip) false else { tls = t; true } }
            if (!keep) {
                t.stop(0)
                return@Thread
            }
            // I pad già collegati scoprono dov'è l'https (per "Attiva il movimento").
            broadcast("""{"t":"tls","port":${t.port}}""")
        }, "FDC-Party-tls").apply { isDaemon = true }.start()
    }
    val tlsPort: Int? get() = tls?.port

    private val lock = Any()
    private val seats = PartySeats((host()?.seats ?: 3).coerceIn(1, Party.MAX_SEATS), host()?.seatGraceMs ?: 60_000)
    /** Connessione attuale di ogni browser (impronta del gettone → socket). */
    private val byHash = ConcurrentHashMap<String, LanSocket>()

    /** [phone] = pad aperto sul telefono stesso (connessione da 127.0.0.1, «Gioca col pad»). */
    private class Conn(val hash: String, val phone: Boolean) {
        @Volatile var seat = 0
        @Volatile var hello = false
    }

    // ------------------------------------------------------------------ HTTP

    override fun onHttp(req: LanRequest): LanResponse {
        val authorized = Party.auth.isAuthorized(req.cookie)
        val h = host() ?: return page(req, loginPage("La festa è finita"))
        return when {
            req.path == "/" -> page(req, if (authorized) h.pageHtml() ?: asset(h.page) else loginPage(null))
            req.path == "/test" -> page(req, if (authorized) asset("test.html") else loginPage(null))
            // Script comuni delle pagine (nessun segreto dentro: li si serve anche senza cookie).
            req.path == "/party.js" -> LanResponse(200, "text/javascript; charset=utf-8", asset("party.js"))
            req.path == "/fdc-pad.js" -> LanResponse(200, "text/javascript; charset=utf-8", asset("fdc-pad.js"))
            req.path == "/motion.js" -> LanResponse(200, "text/javascript; charset=utf-8", asset("motion.js"))
            req.path == "/fdc-table.js" -> LanResponse(200, "text/javascript; charset=utf-8", asset("fdc-table.js"))
            // File della pagina del gioco (immagini, suoni del pad di una mini-app): solo col cookie.
            req.path.startsWith("/m/") -> {
                val f = if (authorized) h.extraFile(req.path.removePrefix("/m/")) else null
                if (f == null) LanResponse.text(404, "Non trovato") else LanResponse(200, f.first, f.second)
            }
            CODE_PATH.matches(req.path) -> {
                // Già dentro (QR inquadrato di nuovo, «Gioca col pad» riaperto): stesso cookie, quindi
                // stesso posto. Prima un gettone nuovo dava un secondo posto e il primo restava "scollegato".
                if (authorized) return LanResponse(303, "text/plain", ByteArray(0), listOf("Location: /"))
                if (Party.auth.isBlocked(req.ip)) {
                    return page(req, loginPage("Troppi tentativi: riprova tra un minuto"), 429)
                }
                val token = Party.auth.tryCode(req.ip, req.path.substring(1), req.userAgent)
                if (token == null) page(req, loginPage("Codice sbagliato"))
                else LanResponse(303, "text/plain", ByteArray(0), listOf("Location: /", Party.auth.setCookie(token)))
            }
            else -> LanResponse.text(404, "Non trovato")
        }
    }

    /**
     * Pagine del telefono e basta: script solo da qui (party.js o dentro la pagina), niente altri
     * siti, il WebSocket può andare solo al telefono. L'Host è già controllato (solo IP privato).
     */
    private fun page(req: LanRequest, body: ByteArray, code: Int = 200): LanResponse {
        val ws = if (req.secure) "wss" else "ws"
        val csp = "Content-Security-Policy: default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'unsafe-inline'; " +
            "img-src 'self' data:; media-src 'self'; connect-src $ws://${req.headers["host"]}; base-uri 'none'; form-action 'none'"
        return LanResponse(code, "text/html; charset=utf-8", body, listOf(csp))
    }

    private fun loginPage(error: String?): ByteArray {
        val html = String(asset("login.html"), Charsets.UTF_8)
        val msg = error?.let { "<p class=\"err\">$it</p>" }.orEmpty()
        return html.replace("<!--ERROR-->", msg).toByteArray(Charsets.UTF_8)
    }

    private fun asset(name: String): ByteArray = context.assets.open("party/$name").use { it.readBytes() }

    // ------------------------------------------------------------------ WebSocket

    override fun allowSocket(req: LanRequest): Boolean = host() != null && Party.auth.isAuthorized(req.cookie)

    override fun onSocketOpen(ws: LanSocket) {
        val ip = ws.request.ip
        ws.tag = Conn(Party.auth.hashOfCookie(ws.request.cookie).orEmpty(), phone = ip == "127.0.0.1" || ip == "::1")
    }

    override fun onText(ws: LanSocket, text: String) {
        val c = ws.tag as? Conn ?: return
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (o.optString("t")) {
            "hello" -> hello(ws, c, PartySeats.cleanName(o.optString("name")))
            "ping" -> {
                ws.sendText("""{"t":"pong","id":${o.optInt("id")}}""")
                val rtt = o.optInt("rtt", -1).coerceIn(-1, 9999)
                if (c.seat > 0 && rtt >= 0) {
                    var changed = false
                    synchronized(lock) {
                        val s = seats.get(c.seat)
                        if (s != null && s.hash == c.hash && kotlin.math.abs(s.rtt - rtt) >= 3) {
                            s.rtt = rtt
                            changed = true
                        }
                    }
                    if (changed) publish()
                }
            }
            "name" -> {
                val name = PartySeats.cleanName(o.optString("name"))
                if (name.isEmpty() || c.seat == 0) return
                synchronized(lock) { seats.get(c.seat)?.takeIf { it.hash == c.hash }?.name = name }
                publish()
            }
            "leave" -> {
                val freed = synchronized(lock) { seats.free(c.hash) }
                c.seat = 0
                ws.sendText("""{"t":"bye"}""")
                lan.later(200) { ws.close() }
                promote()
                publish(listOfNotNull(freed?.seat))
            }
            else -> if (c.seat > 0) host()?.onMessage(c.seat, o)
        }
    }

    override fun onBinary(ws: LanSocket, data: ByteArray) {
        val c = ws.tag as? Conn ?: return
        if (c.seat > 0) host()?.onInput(c.seat, data)
    }

    private fun hello(ws: LanSocket, c: Conn, name: String) {
        if (c.hello) return
        c.hello = true
        // Lo stesso browser aperto in un'altra scheda: vince l'ultima.
        val old = byHash.put(c.hash, ws)
        if (old != null && old !== ws) {
            (old.tag as? Conn)?.seat = 0
            old.sendText("""{"t":"replaced"}""")
            lan.later(200) { old.close() }
        }
        // Il pad aperto sul telefono stesso arriva da 127.0.0.1: è chi ha il telefono. Il suo nome è
        // quello scelto nel ⚙ del telefono, non quello salvato nella pagina.
        val seat = synchronized(lock) {
            seats.join(c.hash, if (c.phone) DesktopSession.playerName else name)?.also { it.phone = c.phone }
        }
        greet(ws, c, seat)
        publish()
    }

    private fun greet(ws: LanSocket, c: Conn, seat: PartySeat?) {
        val h = host()
        if (seat != null) {
            c.seat = seat.seat
            ws.sendText(
                JSONObject().put("t", "welcome").put("seat", seat.seat).put("name", seat.name)
                    .put("color", h?.seatColor(seat.seat) ?: "#888888").put("game", h?.title ?: "")
                    .put("tls", tlsPort ?: 0).toString(),
            )
            h?.welcomeMessages(seat.seat)?.forEach(ws::sendText)
        } else {
            c.seat = 0
            val pos = synchronized(lock) { seats.waitingPosition(c.hash) }
            ws.sendText("""{"t":"wait","pos":$pos}""")
        }
    }

    override fun onSocketClosed(ws: LanSocket) {
        val c = ws.tag as? Conn ?: return
        // Chiusa perché sostituita da un'altra scheda: il posto resta alla nuova.
        if (!byHash.remove(c.hash, ws)) return
        synchronized(lock) { seats.lost(c.hash, System.currentTimeMillis()) }
        // Se aspettava in fila, chi era dietro avanza di un numero.
        promote()
        publish()
    }

    /** Ogni 5 secondi: libera i posti di chi è sparito da un minuto e fa avanzare la fila. */
    fun tick() {
        val freed = synchronized(lock) { seats.expire(System.currentTimeMillis()) }
        if (freed.isEmpty()) return
        promote()
        publish(freed.map { it.seat })
    }

    /** Posti liberi: entra chi aspetta (in ordine); agli altri in fila si aggiorna il numero. */
    private fun promote() {
        while (true) {
            val (hash, seat) = synchronized(lock) {
                val next = seats.nextWaiting() ?: return@synchronized null
                next to seats.join(next, "")
            } ?: break
            val ws = byHash[hash]
            // Il pad del telefono che entra dalla fila: anche qui segnato come telefono, col suo nome
            // (prima diventava «Amico N» e la mini-app non sapeva che era chi ha il telefono).
            if ((ws?.tag as? Conn)?.phone == true) {
                synchronized(lock) { seat?.phone = true; seat?.name = DesktopSession.playerName }
            }
            if (ws == null || seat == null) {
                // In fila ma non più collegato: niente posto.
                synchronized(lock) { seats.free(hash) }
                continue
            }
            greet(ws, ws.tag as Conn, seat)
        }
        byHash.values.forEach { ws ->
            val c = ws.tag as? Conn ?: return@forEach
            if (c.hello && c.seat == 0) greet(ws, c, null)
        }
    }

    fun releasePhone() {
        val freed = synchronized(lock) { seats.all().filter { it.phone }.onEach { seats.free(it.hash) } }
        if (freed.isEmpty()) return
        freed.forEach { s ->
            byHash.remove(s.hash)?.let { ws ->
                (ws.tag as? Conn)?.seat = 0
                ws.sendText("""{"t":"left"}""")
                lan.later(200) { ws.close() }
            }
        }
        promote()
        publish(freed.map { it.seat })
    }

    fun renamePhone(name: String) {
        val changed = synchronized(lock) {
            seats.all().filter { it.phone && it.name != name }.onEach { it.name = name }.isNotEmpty()
        }
        if (changed) publish()
    }

    fun kick(seat: Int): String? {
        val s = synchronized(lock) { seats.get(seat)?.also { seats.free(it.hash) } } ?: return null
        byHash.remove(s.hash)?.let { ws ->
            (ws.tag as? Conn)?.seat = 0
            ws.sendText("""{"t":"kick"}""")
            lan.later(200) { ws.close() }
        }
        promote()
        publish(listOf(seat))
        return s.hash
    }

    fun send(seat: Int, text: String) {
        byHash.values.firstOrNull { (it.tag as? Conn)?.seat == seat }?.sendText(text)
    }

    fun broadcast(text: String) {
        byHash.values.forEach { if ((it.tag as? Conn)?.hello == true) it.sendText(text) }
    }

    /** Lista aggiornata: al telefono (Compose) e a tutte le pagine (sala d'attesa). */
    private fun publish(freed: List<Int> = emptyList()) {
        val h = host()
        val (list, waitingCount) = synchronized(lock) {
            seats.all().sortedBy { it.seat }.map { PartyPlayer(it.seat, it.name, it.connected, it.rtt, it.phone) } to
                byHash.values.count { (it.tag as? Conn)?.let { c -> c.hello && c.seat == 0 } == true }
        }
        Party.publish(list, waitingCount, freed)
        val arr = JSONArray()
        arr.put(JSONObject().put("seat", 0).put("name", h?.hostName ?: "Telefono").put("color", h?.seatColor(0) ?: "#888888").put("on", true))
        list.forEach { p ->
            arr.put(
                JSONObject().put("seat", p.seat).put("name", p.name).put("color", h?.seatColor(p.seat) ?: "#888888")
                    .put("on", p.connected).put("rtt", p.rtt).put("phone", p.phone),
            )
        }
        broadcast(JSONObject().put("t", "lobby").put("players", arr).put("waiting", waitingCount).toString())
    }

    fun stop() {
        // Insieme al thread che avvia l'https: non deve restare aperto un server partito a festa chiusa.
        val t = synchronized(this) {
            stopped = true
            tls.also { tls = null }
        }
        broadcast("""{"t":"bye"}""")
        lan.stop(300)
        t?.stop(300)
        synchronized(lock) { seats.clear() }
        byHash.clear()
    }

    companion object {
        private val CODE_PATH = Regex("^/[A-Za-z]{4}$")
        private val PORTS = listOf(8000, 8001, 8002, 8003)
        private val TLS_PORTS = listOf(8443, 8444, 8445, 8446)

        private fun options() = LanServer.Options(
            maxMessage = 4096,
            socketTimeoutMs = 20_000,
            // Comandi ogni 50 ms + cambi + ping: 120 al secondo è già molto più del normale.
            maxMessagesPerSecond = 120,
            maxSockets = 8,
            requireIpHost = true,
            privateClientsOnly = true,
        )

        fun start(context: Context, host: () -> PartyHost?): PartyServer? {
            val s = PartyServer(context, host)
            s.lan = LanServer.start(PORTS, s, options(), "FDC-Party") ?: return null
            s.ensureTls(LanNet.localIp())
            return s
        }
    }
}
