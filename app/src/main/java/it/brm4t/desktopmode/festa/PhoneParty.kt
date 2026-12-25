package it.brm4t.desktopmode.festa

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.brm4t.desktopmode.desktop.DesktopKeepAliveService
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.presentation.MiniAppAi
import it.brm4t.desktopmode.presentation.MiniAppBridge
import it.brm4t.desktopmode.presentation.MiniAppMeta
import it.brm4t.desktopmode.presentation.MiniAppParty
import it.brm4t.desktopmode.presentation.MiniAppServer
import it.brm4t.desktopmode.presentation.MiniApps
import it.brm4t.desktopmode.presentation.PartyEventQueue
import it.brm4t.desktopmode.presentation.WebApp
import it.brm4t.desktopmode.presentation.WebAppIcons
import it.brm4t.desktopmode.presentation.WebApps
import it.brm4t.desktopmode.web.Party
import it.brm4t.desktopmode.web.PartyHost
import it.brm4t.desktopmode.web.PartyPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream

/**
 * Un gioco della festa: un file HTML col segno `<meta name="fdc-party" content="telefono">`, preso
 * dagli esempi dell'app ([asset]) o da una mini-app installata ([appId]).
 * [ai] = può usare `fdc.ai` (dichiarato dalla pagina; per le mini-app solo se concesso all'installazione).
 */
data class PhoneGame(
    val key: String,
    val title: String,
    val description: String?,
    val icon: Bitmap?,
    val asset: String? = null,
    val appId: String? = null,
    val ai: Boolean = false,
)

/**
 * «Festa sul telefono»: giochi party solo sui telefoni, senza monitor. Il server è sempre questo
 * telefono (lo stesso di Curva e delle mini-app, [Party]); gli amici entrano col QR e, quando parte un
 * gioco, tutti vedono la stessa pagina: chi ha il telefono la vede in un WebView a schermo intero
 * (fa da arbitro), gli amici nel loro browser.
 *
 * Senza gioco scelto gli amici vedono la sala d'attesa (`assets/party/festa.html`); con un gioco la
 * sua pagina. Un solo gioco party alla volta: se la festa è già di Curva o di una mini-app sul
 * monitor, [open] restituisce il motivo.
 */
object PhoneParty : PartyHost {
    private const val TAG = "FDC-Festa"
    private const val EXAMPLES_DIR = "esempi"

    /** Festa aperta (server acceso e nostro). */
    var active by mutableStateOf(false)
        private set
    /** Gioco in corso (null = sala d'attesa). */
    var game by mutableStateOf<PhoneGame?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Porta su 127.0.0.1 della pagina del gioco per l'host (WebView a schermo intero). */
    const val TABLE_PORT = 47799
    /** Id del ponte `window.fdc` della pagina dell'host (non è una mini-app installata). */
    const val BRIDGE_ID = "festa"
    /** Stream SSE degli eventi per la pagina dell'host (azioni degli amici, giocatori, menu). */
    const val TABLE_PATH = "__fdc/table"

    /** Voci del gioco nel menu dell'host (`fdc.table.menu`). */
    var menuItems by mutableStateOf<List<TableMenuItem>>(emptyList())
        private set
    /** Cresce a ogni «Ricomincia» o gioco nuovo: il WebView dell'host ricarica la pagina. */
    var hostReload by mutableStateOf(0)
        private set

    private var appContext: Context? = null
    /** Pagina del gioco per gli amici (con lo script della festa); null = sala d'attesa. */
    @Volatile private var friendPage: ByteArray? = null
    /** HTML del gioco in corso (per rifare la pagina degli amici a «Ricomincia»). */
    private var friendHtml: String? = null
    private val cache = PhoneTableCache(Party.MAX_SEATS)
    /** Eventi per la pagina dell'host, letti dallo stream SSE ([hostStream]). */
    private val events = PartyEventQueue()
    @Volatile private var streamGen = 0
    /** Numero della pagina degli amici: cresce a ogni gioco nuovo e a ogni «Ricomincia». */
    @Volatile private var pageGen = 0

    // ------------------------------------------------------------------ PartyHost

    override val page: String get() = "festa.html"
    override val title: String get() = "Festa sul telefono"
    override val seats: Int get() = Party.MAX_SEATS
    /** 15 minuti: chi posa il telefono fra un turno e l'altro ritrova il suo posto (e i suoi punti). */
    override val seatGraceMs: Long get() = 15 * 60_000L
    override fun seatColor(seat: Int): String = MiniAppParty.DEFAULT_COLORS[seat % MiniAppParty.DEFAULT_COLORS.size]
    override fun pageHtml(): ByteArray? = friendPage

    override fun onPlayers(players: List<PartyPlayer>) {
        // La lista arriva anche quando cambia solo il ping di un amico (ogni paio di secondi): alla pagina
        // si manda solo se cambia davvero chi c'è (prima Disegna ritrasmetteva tutto il disegno a ogni ping).
        val seats = tableSeats()
        if (seats == lastSeats) return
        lastSeats = seats
        events.add(PhoneTableCache.playersEvent(seats))
    }

    /** Ultima lista dei giocatori mandata alla pagina dell'host (solo thread principale). */
    private var lastSeats: List<TableSeat>? = null

    override fun onSeatFreed(seat: Int) {
        cache.clearSeat(seat)
    }

    override fun onMessage(seat: Int, msg: JSONObject) {
        // Azione partita dalla pagina di prima (gioco cambiato o ricominciato un attimo fa): non è per questo gioco.
        if (msg.has("p") && msg.optInt("p", -1) != pageGen) return
        PhoneTableCache.action(seat, msg)?.let(events::add)
    }

    /** Chi entra o rientra in un gioco riceve subito l'ultimo stato e i suoi dati segreti. */
    override fun welcomeMessages(seat: Int): List<String> = synchronized(tableLock) {
        listOf(cache.sync(seat, if (friendPage != null) pageGen else 0))
    }

    /** Fermo fra un lotto in corso e un cambio di gioco: controllo della pagina, cache e invii insieme. */
    private val tableLock = Any()

    /** «Togli»: l'amico se ne va e il codice cambia (anche quello nella notifica). */
    fun kick(seat: Int) {
        Party.kick(seat)
        appContext?.let { DesktopKeepAliveService.repostFesta(it) }
    }

    /** Tutti i giocatori per le pagine: tu al posto 0 e gli amici. */
    private fun tableSeats(): List<TableSeat> =
        listOf(TableSeat(0, myName, seatColor(0), true)) +
            Party.playersOf(this).map { TableSeat(it.seat, it.name, seatColor(it.seat), it.connected) }

    // ------------------------------------------------------------------ Apertura e chiusura

    /** Apre la festa (server, WifiLock, servizio in primo piano). null = aperta; altrimenti il motivo. */
    fun open(context: Context): String? {
        val app = context.applicationContext
        appContext = app
        if (active && Party.isOwner(this)) return null
        val err = Party.start(app, this)
        if (err != null) {
            error = err
            return err
        }
        error = null
        active = true
        // Pagina del gioco per l'host: servita come le mini-app, col ponte `window.fdc` + `fdc.table`.
        MiniAppServer.serve(TABLE_PORT, hostDir(app), bridgeAppId = BRIDGE_ID) { false }
        Log.i(TAG, "Festa aperta su ${Party.address}")
        DesktopKeepAliveService.refresh(app)
        return null
    }

    private fun hostDir(context: Context) = File(context.cacheDir, "festa-gioco").apply { mkdirs() }

    /** Chiude la festa: gli amici vedono «La festa è finita». */
    fun close() {
        if (!active) return
        Log.i(TAG, "Festa chiusa")
        game = null
        friendPage = null
        friendHtml = null
        resetTable()
        Party.stop(this)
        MiniAppServer.stop(TABLE_PORT)
        active = false
        // La pagina dell'host smette di ascoltare.
        streamGen++
        events.add("""{"type":"stop"}""")
        appContext?.let { DesktopKeepAliveService.refresh(it) }
    }

    /**
     * Pagina nuova (gioco nuovo, «Ricomincia», sala d'attesa): numero di pagina in avanti e cache
     * vuota nello stesso momento, così un lotto della pagina di prima non ci scrive più; lo stream
     * della pagina di prima smette (quella nuova ne apre un altro). Restituisce il numero nuovo.
     */
    private fun resetTable(): Int {
        val page = synchronized(tableLock) {
            cache.clear()
            events.clear()
            ++pageGen
        }
        streamGen++
        events.wake()
        menuItems = emptyList()
        lastSeats = null
        return page
    }

    /** «Ricomincia»: stato dimenticato e pagina ricaricata su tutti i telefoni. */
    fun restart() {
        val g = game ?: return
        val html = friendHtml ?: return
        val page = resetTable()
        friendPage = PhoneTableCache.friendPage(html, page).toByteArray(Charsets.UTF_8)
        Log.i(TAG, "Ricomincia: ${g.title}")
        hostReload++
        Party.broadcast(PhoneTableCache.RELOAD)
    }

    /** Voce del gioco scelta nel menu dell'host. */
    fun menuClick(id: String) {
        events.add(PhoneTableCache.menuEvent(id))
    }

    /** Il gioco [g] per tutti (null = di nuovo la sala d'attesa): le pagine degli amici si ricaricano. */
    suspend fun selectGame(context: Context, g: PhoneGame?) {
        if (g == null) {
            friendPage = null
            friendHtml = null
            game = null
            resetTable()
            Party.broadcast(PhoneTableCache.RELOAD)
            return
        }
        // Doppio tocco su due giochi: vale il primo (prima l'host poteva vedere un gioco e gli amici l'altro).
        if (loading) return
        loading = true
        val html = try {
            withContext(Dispatchers.IO) {
                runCatching {
                    readHtml(context, g).also { File(hostDir(context), "index.html").writeText(it) }
                }.onFailure { Log.w(TAG, "Gioco ${g.title} non letto", it) }.getOrNull()
            }
        } finally {
            loading = false
        }
        if (html == null) {
            error = "Non riesco a leggere «${g.title}»"
            return
        }
        val page = resetTable()
        friendHtml = html
        friendPage = PhoneTableCache.friendPage(html, page).toByteArray(Charsets.UTF_8)
        game = g
        hostReload++
        error = null
        Log.i(TAG, "Gioco: ${g.title}")
        Party.broadcast(PhoneTableCache.RELOAD)
    }

    /** Un gioco si sta caricando (la lista non accetta altri tocchi). */
    var loading by mutableStateOf(false)
        private set

    fun clearError() {
        error = null
    }

    // ------------------------------------------------------------------ Elenco dei giochi

    /**
     * Giochi da telefono: gli esempi dell'app (giocabili senza installarli) e le mini-app installate
     * col segno. Una mini-app installata da un esempio non compare due volte: vale l'esempio.
     */
    suspend fun loadGames(context: Context): List<PhoneGame> = withContext(Dispatchers.IO) {
        val out = ArrayList<PhoneGame>()
        val names = runCatching { context.assets.list(EXAMPLES_DIR)?.toList() }.getOrNull().orEmpty()
            .filter { it.endsWith(".html", ignoreCase = true) }.sorted()
        for (name in names) {
            runCatching {
                val html = context.assets.open("$EXAMPLES_DIR/$name").use { it.readBytes().toString(Charsets.UTF_8) }
                if (MiniAppMeta.phoneParty(html)) out += gameOf("a:$name", html, asset = name, ai = MiniAppMeta.PERM_AI in MiniAppMeta.declared(html))
            }.onFailure { Log.w(TAG, "Esempio $name non letto", it) }
        }
        val assetNames = names.map { it.lowercase() }.toSet()
        for (app in WebApps.list.filter { it.local }) {
            if (app.source.lowercase() in assetNames) continue
            runCatching {
                val f = File(MiniApps.appDir(context, app.id), "index.html")
                if (!f.isFile || f.length() > MiniApps.MAX_BYTES) return@runCatching
                val html = f.readText()
                if (MiniAppMeta.phoneParty(html)) {
                    out += gameOf("w:${app.id}", html, appId = app.id, ai = MiniAppMeta.PERM_AI in app.permissions)
                        .copy(title = app.name)
                }
            }.onFailure { Log.w(TAG, "Mini-app ${app.name} non letta", it) }
        }
        out
    }

    private fun gameOf(key: String, html: String, asset: String? = null, appId: String? = null, ai: Boolean): PhoneGame =
        PhoneGame(
            key = key,
            title = MiniApps.title(html) ?: asset?.substringBeforeLast('.') ?: "Gioco",
            description = MiniAppMeta.description(html),
            icon = MiniAppMeta.icon(html)?.let(WebAppIcons::fromPage),
            asset = asset,
            appId = appId,
            ai = ai,
        )

    private fun readHtml(context: Context, g: PhoneGame): String = when {
        g.asset != null -> context.assets.open("$EXAMPLES_DIR/${g.asset}").use { it.readBytes().toString(Charsets.UTF_8) }
        g.appId != null -> File(MiniApps.appDir(context, g.appId), "index.html").readText()
        else -> error("gioco senza file")
    }

    /** Nome di chi ha il telefono (⚙ del telefono «Il tuo nome nei giochi»). */
    val myName: String get() = DesktopSession.playerName

    // ------------------------------------------------------------------ Ponte della pagina dell'host

    /**
     * Chiamate POST della pagina dell'host (`/__fdc/api` sulla porta [TABLE_PORT], col codice segreto
     * del ponte): `table.batch` (operazioni di `fdc.table` in ordine), `ai.*` se il gioco può, `info`.
     */
    fun bridge(body: String): JSONObject = try {
        val req = JSONObject(body)
        val args = req.optJSONObject("args") ?: JSONObject()
        val g = game ?: throw MiniAppBridge.BridgeError("Nessun gioco in corso")
        val result: Any = when (val action = req.optString("action")) {
            "info" -> JSONObject().put("name", g.title).put("permissions", JSONArray(if (g.ai) listOf(MiniAppMeta.PERM_AI) else emptyList<String>()))
                .put("folder", JSONObject.NULL)
            // Lotto della pagina di prima ancora in volo dopo un cambio di gioco o «Ricomincia»:
            // non deve finire nello stato del gioco nuovo (controllo dentro batch, sotto il fermo).
            "table.batch" -> batch(args.optJSONArray("ops") ?: JSONArray(), args.optInt("page", -1))
            else -> when {
                action.startsWith("ai.") -> {
                    if (!g.ai) throw MiniAppBridge.BridgeError("Permesso \"ai\" non concesso a questo gioco")
                    MiniAppAi.handle(aiApp(g), action, args)
                }
                else -> throw MiniAppBridge.BridgeError("Nella festa sul telefono ci sono solo fdc.table e fdc.ai")
            }
        }
        JSONObject().put("ok", true).put("result", result)
    } catch (e: Exception) {
        JSONObject().put("ok", false).put("error", e.message ?: "Errore")
    }

    /** Il gioco visto da [MiniAppAi] (usa solo id e nome): le domande in corso restano sue. */
    private fun aiApp(g: PhoneGame) = WebApp(
        id = "$BRIDGE_ID:${g.key}", name = g.title, startUrl = "", scopeHost = MiniApps.LOOPBACK, iconPreset = null,
        local = true, permissions = setOf(MiniAppMeta.PERM_AI),
    )

    private fun batch(ops: JSONArray, page: Int): Boolean {
        if (!active) throw MiniAppBridge.BridgeError("Festa chiusa")
        val r = synchronized(tableLock) {
            if (page != pageGen) throw MiniAppBridge.BridgeError("Pagina vecchia")
            cache.apply(ops).also { r -> r.out.forEach { o -> if (o.seat == null) Party.broadcast(o.text) else Party.send(o.seat, o.text) } }
        }
        r.errors.forEach { Log.w(TAG, "fdc.table: $it") }
        r.menu?.let { m -> Party.onMain { if (page == pageGen) menuItems = m } }
        if (r.errors.isNotEmpty()) throw MiniAppBridge.BridgeError(r.errors.first())
        return true
    }

    /**
     * Stream SSE degli eventi per la pagina dell'host (thread del server delle mini-app). Il primo
     * evento è `hello` (chi sei, chi c'è, l'ultimo stato): la pagina ricaricata riparte da lì. Uno solo
     * per volta: quello nuovo sostituisce il vecchio.
     */
    fun hostStream(out: OutputStream, page: Int) {
        if (!active || game == null || page != pageGen) {
            out.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            out.flush()
            return
        }
        val gen = ++streamGen
        events.wake()
        try {
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\nCache-Control: no-store\r\n" +
                    "X-Content-Type-Options: nosniff\r\nConnection: keep-alive\r\n\r\nretry: 1000\n\n").toByteArray(Charsets.UTF_8),
            )
            // Niente svuotamento qui: le azioni arrivate fra «Ricomincia» e l'apertura di questo stream
            // sono già della pagina nuova (quelle della vecchia le scarta il numero di pagina).
            val hello = cache.hello(TableSeat(0, myName, seatColor(0), true), tableSeats(), game?.title.orEmpty())
            out.write("data: [$hello]\n\n".toByteArray(Charsets.UTF_8))
            out.flush()
            while (true) {
                val batch = events.take(5_000) { gen == streamGen } ?: break
                val text = if (batch.isEmpty()) ": .\n\n" else "data: [" + batch.joinToString(",") + "]\n\n"
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        } catch (_: Exception) {
        }
    }

    /** `fdc.table` lato host, in testa alla pagina dopo `window.fdc` (vedi [MiniAppBridge.inject]). */
    fun hostScript(token: String): String = """<script>(function(){var f=window.fdc;if(!f||f.table)return;var T="$token",PG=$pageGen;
$HOST_JS})();</script>"""
}

/**
 * `fdc.table` sul telefono di chi ospita: le operazioni vanno in coda e partono a lotti in un solo POST
 * alla volta (l'ordine degli stati non si mescola), gli eventi arrivano dallo stream SSE. Stessa API
 * di `fdc-table.js` (amici). I dati si copiano con JSON: il gioco può cambiare i suoi oggetti dopo.
 */
private const val HOST_JS = """var h={},q=[],busy=false,cbs=[],ready=false,last=null,priv=null,saved=null,players=[],es=null;
function cp(o){return o===undefined?null:JSON.parse(JSON.stringify(o))}
function emit(n,a,b){(h[n]||[]).slice().forEach(function(fn){try{fn(a,b)}catch(e){console.error(e)}})}
function flush(){if(busy||!q.length)return;busy=true;var ops=q.splice(0,q.length);
fetch("/__fdc/api",{method:"POST",headers:{"Content-Type":"application/json","X-FDC-Token":T},body:JSON.stringify({action:"table.batch",args:{ops:ops,page:PG}})})
.then(function(r){return r.json()}).then(function(j){if(!j.ok)console.error("fdc.table: "+j.error)}).catch(function(e){console.error(e)})
.then(function(){busy=false;flush()})}
function op(o){q.push(o);if(q.length===1)setTimeout(flush,0)}
function diff(old,now){now.forEach(function(p){if(!old.some(function(o){return o.seat===p.seat}))emit("join",p)});
old.forEach(function(o){if(!now.some(function(p){return p.seat===o.seat}))emit("leave",o.seat)})}
var t={isHost:true,me:null,players:[],game:"",
ready:function(cb){if(ready)setTimeout(function(){cb(t)},0);else cbs.push(cb);return t},
on:function(n,fn){(h[n]=h[n]||[]).push(fn);return t},
off:function(n,fn){h[n]=(h[n]||[]).filter(function(g){return g!==fn});return t},
state:function(o){if(!arguments.length)return cp(last);last=cp(o);op({o:"state",d:last});emit("state",cp(last));return t},
"private":function(s,o){if(!arguments.length)return cp(priv);s=s|0;var d=cp(o);op({o:"private",seat:s,d:d});if(s===0){priv=d;emit("private",cp(d))}return t},
event:function(o){var d=cp(o);op({o:"event",d:d});emit("event",cp(d));return t},
action:function(o){var d=cp(o);setTimeout(function(){emit("action",0,d)},0);return t},
menu:function(items){op({o:"menu",items:(items||[]).map(function(i){return{id:String(i.id),label:String(i.label)}})});return t},
save:function(o){saved=cp(o);op({o:"save",d:saved});return t},
saved:function(){return cp(saved)},
player:function(s){return t.players.filter(function(p){return p.seat===s})[0]||null},
setName:function(){}};
function onEv(e){switch(e.type){
case"hello":t.me=e.me;t.game=e.game;last=e.state;priv=e.private;saved=e.saved;var old=t.players;t.players=e.players;
if(!ready){ready=true;cbs.splice(0).forEach(function(cb){try{cb(t)}catch(x){console.error(x)}})}else diff(old,t.players);
emit("players",t.players);if(last!=null)emit("state",cp(last));if(priv!=null)emit("private",cp(priv));break;
case"players":var o2=t.players;t.players=e.players;t.me=e.players.filter(function(p){return p.seat===0})[0]||t.me;diff(o2,t.players);emit("players",t.players);break;
case"action":emit("action",e.seat,e.data);break;
case"menu":emit("menu",e.id);break;
case"stop":if(es){es.close();es=null}break}}
es=new EventSource("/__fdc/table?token="+encodeURIComponent(T)+"&page="+PG);
es.onmessage=function(m){var a;try{a=JSON.parse(m.data)}catch(x){return}a.forEach(onEv)};
f.table=t;"""
