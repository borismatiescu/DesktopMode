package it.brm4t.desktopmode.presentation

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.ui.theme.Fdc
import it.brm4t.desktopmode.web.Party
import it.brm4t.desktopmode.web.PartyHost
import it.brm4t.desktopmode.web.PartyPlayer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Festa delle mini-app (`fdc.party`, permesso `party`): una mini-app sul monitor apre lo stesso
 * server degli amici di Curva ([Party]) e riceve i loro comandi.
 *
 * Collegamento con la pagina (che gira in GeckoView, senza interfacce JS dirette):
 * - pagina → telefono: le solite chiamate POST del ponte (`party.start`, `party.send`, …);
 * - telefono → pagina: uno stream SSE (`GET /__fdc/party?token=…`, EventSource) da [stream], con
 *   gli eventi in coda in [PartyEventQueue]. Su 127.0.0.1 arriva subito; gli input dello stesso
 *   posto non ancora letti si fondono.
 *
 * Un solo gioco party alla volta (Curva o una mini-app): [Party.start] dice chi ce l'ha.
 * La festa si chiude subito quando si chiude l'ultima finestra della mini-app ([windowClosed]) e,
 * per riserva (pagina bloccata, crash di Gecko), quando la pagina non ascolta più da [ORPHAN_MS].
 */
object MiniAppParty {
    private const val TAG = "MiniAppParty"
    private const val ORPHAN_MS = 10_000L
    private const val MAX_SEND_CHARS = 16 * 1024

    const val PANEL_FULL = "full"
    const val PANEL_MINI = "mini"
    const val PANEL_HIDDEN = "hidden"

    /** Colori dei posti se la mini-app non li sceglie (lo 0 è chi gioca col telefono). */
    val DEFAULT_COLORS = listOf("#60A5FA", "#FB923C", "#F472B6", "#4ADE80", "#FACC15", "#A78BFA", "#2DD4BF", "#FF6B6B")

    /** Mini-app che ha la festa (null = nessuna). */
    var appId by mutableStateOf<String?>(null)
        private set
    /** Come si vede il riquadro Amici sopra la finestra della mini-app. */
    var panel by mutableStateOf(PANEL_FULL)
        private set

    @Volatile private var host: Host? = null
    private var appContext: Context? = null
    private val queue = PartyEventQueue()
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var streamGen = 0
    @Volatile private var streamAlive = false

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Il gioco della mini-app visto dal server della festa. */
    private class Host(
        val appId: String,
        override val title: String,
        override val seats: Int,
        val colors: List<String>,
        val root: File,
    ) : PartyHost {
        override val page: String get() = "pad.html"
        /** Ultimo comando di ogni posto (si manda alla pagina solo quando cambia). */
        private val last = arrayOfNulls<PadInput.State>(Party.MAX_SEATS + 1)
        /** Posti noti alla pagina: nome e collegamento (solo thread principale). */
        private val known = HashMap<Int, PartyPlayer>()
        /** Posto del pad aperto sul telefono stesso (null = chi ha il telefono gioca dal posto 0). */
        var phoneSeat: Int? = null
            private set

        override fun seatColor(seat: Int): String = colors[seat % colors.size]

        /** Pad della mini-app: `pad.html` nella sua cartella o `<template id="fdc-pad">`; null = generico. */
        override fun pageHtml(): ByteArray? {
            val own = File(root, "pad.html").takeIf { it.isFile }?.readText()
                ?: File(root, "index.html").takeIf { it.isFile }?.readText()?.let(PadPage::fromTemplate)
                ?: return null
            return PadPage.inject(own).toByteArray(Charsets.UTF_8)
        }

        override fun extraFile(name: String): Pair<String, ByteArray>? {
            val f = PadPage.extraFile(root, name) ?: return null
            if (f.name.equals("index.html", ignoreCase = true)) return null
            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase())
                ?: "application/octet-stream"
            return mime to f.readBytes()
        }

        override fun onInput(seat: Int, data: ByteArray) {
            val s = PadInput.decode(data) ?: return
            synchronized(last) {
                if (last.getOrNull(seat) == s) return
                if (seat in last.indices) last[seat] = s
            }
            queue.input(seat, PartyEvents.input(seat, s))
        }

        override fun onMessage(seat: Int, msg: JSONObject) {
            PartyEvents.fromPad(seat, msg)?.let(queue::add)
        }

        override fun onSeatFreed(seat: Int) {
            synchronized(last) { if (seat in last.indices) last[seat] = null }
            if (known.remove(seat) != null) queue.add(PartyEvents.leave(seat))
        }

        override fun onPlayers(players: List<PartyPlayer>) {
            for (p in players) {
                val k = known[p.seat]
                if (k == null) {
                    queue.add(PartyEvents.join(p.seat, p.name, seatColor(p.seat), p.phone))
                } else if (k.name != p.name || k.connected != p.connected) {
                    queue.add(PartyEvents.player(p.seat, p.name, p.connected))
                }
                known[p.seat] = p
            }
            // Chi ha il telefono è passato al pad (o ne è uscito): la pagina lo sa con l'evento "host".
            val ps = players.firstOrNull { it.phone }?.seat
            if (ps != phoneSeat) {
                phoneSeat = ps
                queue.add(PartyEvents.host(ps))
            }
        }
    }

    /** Esegue [block] sul thread principale e ne aspetta il risultato (le chiamate arrivano dal server). */
    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        var result: Result<T>? = null
        val done = CountDownLatch(1)
        main.post {
            result = runCatching(block)
            done.countDown()
        }
        if (!done.await(5, TimeUnit.SECONDS)) throw MiniAppBridge.BridgeError("Il telefono non risponde")
        return result!!.getOrThrow()
    }

    private fun mine(app: WebApp): Host {
        val h = host
        if (h == null || h.appId != app.id || !Party.isOwner(h)) throw MiniAppBridge.BridgeError("Festa non avviata: chiama prima fdc.party.start()")
        return h
    }

    // ------------------------------------------------------------------ Chiamate del ponte

    fun handle(app: WebApp, action: String, args: JSONObject): Any = when (action) {
        "party.start" -> onMain { start(app, args) }
        "party.stop" -> onMain {
            if (host?.appId == app.id) stop()
            true
        }
        "party.info" -> onMain { info(app) }
        "party.players" -> onMain { players(mine(app)) }
        "party.send" -> {
            mine(app)
            val seat = args.optInt("seat", -1)
            if (seat !in 1..Party.MAX_SEATS) throw MiniAppBridge.BridgeError("Posto non valido: $seat")
            Party.send(seat, payload(args))
            true
        }
        "party.broadcast" -> {
            mine(app)
            Party.broadcast(payload(args))
            true
        }
        "party.panel" -> onMain {
            mine(app)
            panel = when (val m = args.optString("mode")) {
                PANEL_FULL, PANEL_MINI, PANEL_HIDDEN -> m
                else -> throw MiniAppBridge.BridgeError("Riquadro: \"full\", \"mini\" o \"hidden\"")
            }
            true
        }
        else -> throw MiniAppBridge.BridgeError("Funzione sconosciuta: $action")
    }

    private fun payload(args: JSONObject): String {
        val s = PartyEvents.toPad(args.opt("data"))
        if (s.length > MAX_SEND_CHARS) throw MiniAppBridge.BridgeError("Messaggio troppo lungo (massimo 16 KB)")
        return s
    }

    private fun start(app: WebApp, args: JSONObject): JSONObject {
        val ctx = appContext ?: throw MiniAppBridge.BridgeError("App non pronta")
        val current = host
        if (current != null && current.appId == app.id && Party.isOwner(current)) return info(app)
        val seats = args.optInt("seats", 3).coerceIn(1, Party.MAX_SEATS)
        val title = args.optString("name").trim().take(40).ifEmpty { app.name }
        val colors = args.optJSONArray("colors")?.let { arr ->
            (0 until arr.length()).map { arr.optString(it) }.filter { COLOR_RE.matches(it) }
        }?.takeIf { it.isNotEmpty() } ?: DEFAULT_COLORS
        val h = Host(app.id, title, seats, colors, MiniApps.appDir(ctx, app.id))
        // Un'altra mini-app ha la festa: se la sua pagina ascolta ancora si dice di chiuderla; se non
        // ascolta più la si chiude subito (senza aspettare i 10 secondi del controllo).
        if (current != null && current.appId != app.id) {
            if (streamAlive && Party.isOwner(current)) {
                throw MiniAppBridge.BridgeError("Il collegamento per gli amici è già usato da «${current.title}»: chiudilo e riprova")
            }
            stop()
        }
        Party.start(ctx, h)?.let { throw MiniAppBridge.BridgeError(it) }
        host = h
        appId = app.id
        panel = PANEL_FULL
        queue.clear()
        // Lo stream vecchio (di un'altra pagina) smette; quello nuovo lo apre la pagina dopo la risposta.
        streamGen++
        streamAlive = false
        queue.wake()
        Log.i(TAG, "Festa della mini-app ${app.name}")
        // Se la pagina non apre lo stream (o è già stata chiusa) la festa non resta accesa per niente.
        main.postDelayed({ checkOrphan(h) }, ORPHAN_MS)
        return info(app)
    }

    /** Chiude la festa della mini-app (dalla pagina o perché la finestra è stata chiusa). */
    fun stop() {
        val h = host ?: return
        host = null
        appId = null
        Party.stop(h)
        // La pagina lo sa con l'evento "stop" (e chiude lo stream; se non lo fa, resta muto).
        queue.clear()
        queue.add("""{"type":"stop"}""")
    }

    /** Chiusa l'ultima finestra della mini-app [id]: se ha la festa la chiude subito. */
    fun windowClosed(id: String) {
        if (host?.appId != id) return
        Log.i(TAG, "Finestra della mini-app chiusa: festa chiusa")
        stop()
    }

    private fun info(app: WebApp): JSONObject {
        val h = host?.takeIf { it.appId == app.id && Party.isOwner(it) }
        return JSONObject()
            .put("active", h != null)
            .put("url", if (h != null) Party.qrUrl ?: JSONObject.NULL else JSONObject.NULL)
            .put("address", if (h != null) Party.shortUrl ?: JSONObject.NULL else JSONObject.NULL)
            .put("code", if (h != null) Party.code else JSONObject.NULL)
            .put("seats", h?.seats ?: 0)
            .put("players", if (h != null) players(h) else JSONArray())
    }

    /** Posti occupati, compreso lo 0 (chi gioca col telefono). */
    private fun players(h: Host): JSONArray {
        val arr = JSONArray()
        // "pad" = posto da cui chi ha il telefono gioca col pad (null = gioca dal posto 0 con tastiera e controller).
        arr.put(
            JSONObject().put("seat", 0).put("name", h.hostName).put("color", h.seatColor(0)).put("connected", true).put("rtt", 0)
                .put("host", true).put("pad", h.phoneSeat ?: JSONObject.NULL),
        )
        Party.playersOf(h).forEach { p ->
            arr.put(
                JSONObject().put("seat", p.seat).put("name", p.name).put("color", h.seatColor(p.seat))
                    .put("connected", p.connected).put("rtt", p.rtt).put("host", false).put("phone", p.phone),
            )
        }
        return arr
    }

    // ------------------------------------------------------------------ Stream degli eventi

    /**
     * Stream SSE per la pagina di [appId] (thread del server delle mini-app, finché la pagina
     * ascolta). Uno solo per volta: quello nuovo (pagina ricaricata) sostituisce il vecchio.
     */
    fun stream(appId: String, out: OutputStream) {
        if (host?.appId != appId) {
            // Festa non sua (o chiusa): 204 = EventSource smette di riprovare.
            out.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            out.flush()
            return
        }
        val gen = ++streamGen
        queue.wake()
        streamAlive = true
        try {
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\nCache-Control: no-store\r\n" +
                    "X-Content-Type-Options: nosniff\r\nConnection: keep-alive\r\n\r\nretry: 1000\n\n").toByteArray(Charsets.UTF_8),
            )
            out.flush()
            while (true) {
                val batch = queue.take(5_000) { gen == streamGen } ?: break
                // Riga di commento ogni 5 s: tiene viva la connessione e scopre presto se la pagina
                // se n'è andata (finestra chiusa: la scrittura fallisce e la festa si chiude dopo poco).
                val text = if (batch.isEmpty()) ": .\n\n" else "data: [" + batch.joinToString(",") + "]\n\n"
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        } catch (_: Exception) {
        } finally {
            if (gen == streamGen) {
                streamAlive = false
                host?.let { h -> main.postDelayed({ checkOrphan(h) }, ORPHAN_MS) }
            }
        }
    }

    /** Nessuna pagina in ascolto da un po': finestra chiusa, si chiude la festa. */
    private fun checkOrphan(h: Host) {
        if (host === h && !streamAlive) {
            Log.i(TAG, "La mini-app non ascolta più: festa chiusa")
            stop()
        }
    }

    private val COLOR_RE = Regex("^#[0-9a-fA-F]{6}$")

    /** Il gioco party di questa mini-app, se ha la festa (per il riquadro sopra la finestra). */
    internal fun ownerFor(id: String?): PartyHost? = host?.takeIf { id != null && it.appId == id }

    internal fun showPanel(mode: String) {
        panel = mode
    }
}

/**
 * Riquadro "Amici" sopra la finestra della mini-app che ha la festa: intero (QR e posti) o ridotto
 * a un'etichetta; la pagina sceglie con `fdc.party.panel()`, l'utente lo apre o lo riduce col clic.
 */
@Composable
internal fun MiniAppPartyOverlay(appId: String?, modifier: Modifier = Modifier) {
    // Prima lo stato osservabile (appId): così il riquadro compare appena la festa parte.
    if (appId == null || MiniAppParty.appId != appId) return
    val owner = MiniAppParty.ownerFor(appId) ?: return
    val fs = 13f
    when (MiniAppParty.panel) {
        MiniAppParty.PANEL_HIDDEN -> Unit
        MiniAppParty.PANEL_MINI -> {
            val n = Party.playersOf(owner).count { it.connected }
            Text(
                "Amici $n/${owner.seats}" + if (Party.isOwner(owner)) " · ${Party.code}" else "",
                color = Fdc.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = modifier.padding(8.dp).clip(Fdc.R6).background(Color(0xE6181A20))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), Fdc.R6)
                    .clickable { MiniAppParty.showPanel(MiniAppParty.PANEL_FULL) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        else -> PartyFriendsPanel(
            owner = owner,
            colorOf = { partySeatColor(owner, it) },
            fs = fs,
            emptySeat = "libero",
            modifier = modifier.padding(8.dp).width(340.dp).clip(Fdc.R14).background(Color(0xF0181A20))
                .border(1.dp, Color.White.copy(alpha = 0.12f), Fdc.R14).padding(12.dp),
            header = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Amici dal browser · ${owner.title}",
                        color = Fdc.Text, fontSize = (fs * 1.05f).sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier.clip(Fdc.R6).clickable { MiniAppParty.showPanel(MiniAppParty.PANEL_MINI) }.padding(horizontal = 8.dp, vertical = 2.dp),
                    ) { Text("Riduci", color = Fdc.Text2, fontSize = 12.sp) }
                }
            },
        )
    }
}
