package it.brm4t.desktopmode.kde

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.brm4t.desktopmode.desktop.MediaControls
import it.brm4t.desktopmode.desktop.MediaEntry
import it.brm4t.desktopmode.desktop.MediaKind
import it.brm4t.desktopmode.desktop.MediaNow
import it.brm4t.desktopmode.desktop.PhoneTouchpad
import it.brm4t.desktopmode.desktop.RemotePointer
import it.brm4t.desktopmode.desktop.RemotePointers
import org.json.JSONObject
import java.util.Base64

/** Un PC trovato, come lo mostra l'interfaccia. */
data class KdePc(
    val id: String,
    val name: String,
    val type: String,
    val pairState: KdePairState,
    /** Codice da confrontare con quello sul PC durante l'associazione. */
    val code: String?,
) {
    val paired: Boolean get() = pairState == KdePairState.PAIRED
}

/**
 * KDE Connect dentro DesktopMode: trova i PC sulla rete Wi‑Fi, si associa e poi il trackpad
 * (quello grande e quello sopra le altre app) e la tastiera PC comandano il PC.
 *
 * - Senza TV: il tasto KDE accanto a Trasmetti; collegati, la pagina iniziale diventa il touchpad del PC.
 * - Con la TV: KDE è un'opzione del selettore (App esterne / App interne / KDE / Mirroring);
 *   sceglierla manda trackpad e tastiera al PC, la TV resta com'è.
 */
object KdeConnect {
    private const val TAG = "KdeConnect"
    private const val PREFS = "kde_connect"
    /** Tempo di ricerca prima di scegliere da soli (un solo PC trovato). */
    private const val SEARCH_MS = 3_500L
    /** PC perso: lo cerchiamo ancora per questo tempo, poi ci si arrende. */
    private const val RECONNECT_MS = 120_000L

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    @Volatile private var core: KdeCore? = null

    /** PC raggiungibili adesso. */
    var pcs by mutableStateOf<List<KdePc>>(emptyList())
        private set

    /** PC scelto (resta anche se la connessione cade: lo si cerca di nuovo). */
    var chosenId by mutableStateOf<String?>(null)
        private set

    /** Finestra di ricerca / scelta / associazione aperta. */
    var dialogOpen by mutableStateOf(false)
        private set

    /** Ricerca in corso (i primi secondi dopo il tocco su KDE). */
    var searching by mutableStateOf(false)
        private set

    /** Avviso da mostrare nella finestra (associazione rifiutata, nessun PC…). */
    var message by mutableStateOf<String?>(null)
        private set

    /** PC perso: lo stiamo cercando di nuovo. */
    var reconnecting by mutableStateOf(false)
        private set

    /** Con la TV: true = trackpad e tastiera vanno al PC (opzione KDE del selettore). */
    var useForInput by mutableStateOf(true)

    /** Impostato dalla MainActivity: c'è una TV con il desktop (non in mirroring). */
    var tvConnected by mutableStateOf(false)

    /** PC collegato e associato, pronto da comandare. */
    val connected: KdePc? get() = chosenId?.let { id -> pcs.firstOrNull { it.id == id && it.paired } }

    /** Trackpad e tastiera vanno al PC adesso. */
    val inputActive: Boolean get() = connected != null && (useForInput || !tvConnected)

    // --- Avvio ---

    /** Va chiamato una volta (MainActivity.onCreate). */
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        RemotePointers.current = { if (inputActive) Pointer else null }
    }

    /** Su Android 17 e successivi serve il permesso "dispositivi nella rete locale". */
    const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    fun needsLocalNetworkPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 37 &&
            context.checkSelfPermission(LOCAL_NETWORK_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun prefs(): SharedPreferences? = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Crea il client (la prima volta genera la chiave RSA: lento, va chiamato fuori dal thread principale). */
    @Synchronized
    private fun ensureCore(): KdeCore? {
        core?.let { return it }
        val p = prefs() ?: return null
        val name = deviceName()
        val identity = KdeIdentity.load(p.getString("id", null), p.getString("key", null), p.getString("cert", null), name)
            ?: KdeIdentity.create(name).also { id ->
                val (i, k, c) = id.export()
                // Identità nuova: le vecchie associazioni non valgono più.
                p.edit().clear().putString("id", i).putString("key", k).putString("cert", c).apply()
            }
        val c = KdeCore(identity, PrefsStore(p), CoreListener, log = { Log.i(TAG, it) })
        core = c
        return c
    }

    /** Nome sul PC: il modello del telefono, senza i caratteri che KDE Connect scarta. */
    private fun deviceName(): String {
        val model = Build.MODEL.orEmpty().replace(Regex("[\"',;:.!?()\\[\\]<>]"), "").trim()
        return ("DesktopMode " + model).trim().take(32)
    }

    // --- Comandi dall'interfaccia ---

    /**
     * Tocco sul tasto KDE: se un PC è già collegato apre la finestra con il suo stato,
     * altrimenti cerca i PC. Uno solo = si collega da solo; più di uno = si sceglie.
     */
    fun open() {
        message = null
        dialogOpen = true
        if (connected != null) return
        search()
    }

    fun closeDialog() {
        dialogOpen = false
        searching = false
        // Associazione in sospeso: la annulliamo (sul PC sparisce la richiesta).
        val c = core
        pcs.filter { it.pairState == KdePairState.REQUESTED || it.pairState == KdePairState.REQUESTED_BY_PEER }
            .forEach { pc -> c?.device(pc.id)?.let(c::rejectPair) }
        if (connected == null && !reconnecting) chosenId = null
        endDiscovery()
    }

    /**
     * Finita la ricerca: niente più connessioni con PC non associati (quelle aperte si chiudono
     * poco dopo, così l'eventuale "pair: false" fa in tempo a partire).
     */
    private fun endDiscovery() {
        val c = core ?: return
        c.acceptUnknown = false
        main.postDelayed({ if (core === c && !dialogOpen) Thread { c.dropUnpaired() }.start() }, 1_500)
    }

    /** Cerca di nuovo i PC (pulsante "Cerca ancora"). */
    fun search() {
        message = null
        searching = true
        Thread {
            val c = ensureCore() ?: return@Thread
            c.acceptUnknown = true
            c.start()
            c.announce()
        }.start()
        // Qualche annuncio in più: il primo pacchetto UDP a volte si perde.
        main.postDelayed({ core?.announce() }, 1_000)
        main.postDelayed({ core?.announce() }, 2_200)
        main.removeCallbacks(endSearch)
        main.postDelayed(endSearch, SEARCH_MS)
    }

    private val endSearch = Runnable {
        searching = false
        if (!dialogOpen || chosenId != null) return@Runnable
        val list = pcs
        when {
            list.size == 1 -> choose(list[0].id)
            list.isEmpty() -> message = if (appContext?.let(::needsLocalNetworkPermission) == true) {
                "Manca il permesso Rete locale: Impostazioni → App → DesktopMode → Autorizzazioni."
            } else {
                "Nessun PC trovato. KDE Connect è aperto sul PC, sulla stessa Wi‑Fi?"
            }
        }
    }

    /** PC scelto dalla lista (o l'unico trovato): se è già associato è fatta, altrimenti si chiede. */
    fun choose(id: String) {
        val c = core ?: return
        val device = c.device(id) ?: return
        message = null
        chosenId = id
        prefs()?.edit()?.putString("last", id)?.apply()
        if (device.paired) {
            connectedNow(device.name)
        } else {
            c.requestPair(device)
        }
        refresh()
    }

    /** Accetta la richiesta di associazione partita dal PC. */
    fun acceptFromPc(id: String) {
        val c = core ?: return
        c.device(id)?.let {
            chosenId = id
            c.acceptPair(it)
        }
    }

    /** Scollega il PC (resta associato: la prossima volta basta toccare KDE). */
    fun disconnect() {
        chosenId = null
        reconnecting = false
        main.removeCallbacks(reconnectTick)
        dialogOpen = false
        // Spegniamo tutto: così il PC non ci ricollega da solo quando si riannuncia.
        val c = core
        core = null
        if (c != null) Thread { c.stop() }.start()
        pcs = emptyList()
        players.clear()
        mprisAsked = null
        pcMedia = null
        pcSinks = emptyList()
        updateOverlay()
    }

    /** Toglie l'associazione con il PC collegato (anche sul PC) e scollega. */
    fun forget() {
        val c = core
        val id = chosenId
        if (c != null && id != null) c.device(id)?.let(c::unpair)
        disconnect()
    }

    private fun connectedNow(name: String) {
        dialogOpen = false
        searching = false
        reconnecting = false
        useForInput = true
        main.removeCallbacks(reconnectTick)
        endDiscovery()
        appContext?.let { Toast.makeText(it, "Collegato a $name", Toast.LENGTH_SHORT).show() }
        updateOverlay()
    }

    // --- Ricollegamento ---

    private var lostAt = 0L

    private val reconnectTick = object : Runnable {
        override fun run() {
            if (chosenId == null || connected != null) {
                reconnecting = false
                return
            }
            if (System.currentTimeMillis() - lostAt > RECONNECT_MS) {
                val name = prefs()?.getString("name:$chosenId", null) ?: "il PC"
                // Ci si arrende: si spegne anche il client (server TCP, ascolto UDP, thread),
                // altrimenti resterebbe in ascolto per sempre consumando batteria.
                disconnect()
                appContext?.let { Toast.makeText(it, "Connessione con $name persa", Toast.LENGTH_LONG).show() }
                return
            }
            core?.announce()
            main.postDelayed(this, 5_000)
        }
    }

    // --- Eventi dal client (su thread di rete) ---

    private object CoreListener : KdeCore.Listener {
        override fun onDevicesChanged() {
            main.post { refresh() }
        }

        override fun onPairRequest(device: KdeDevice): Boolean {
            // Richiesta partita dal PC: la finestra KDE la mostra con il pulsante Accetta
            // (senza risposta il client la rifiuta dopo 25 s).
            main.post { if (!dialogOpen) { message = null; dialogOpen = true } }
            return false
        }

        override fun onPairResult(device: KdeDevice, ok: Boolean, reason: String?) {
            main.post {
                if (ok) {
                    if (device.id == chosenId) connectedNow(device.name)
                } else if (device.id == chosenId) {
                    if (reason != null) message = reason
                    if (dialogOpen) chosenId = null
                }
                refresh()
            }
        }

        override fun onPacket(device: KdeDevice, type: String, body: JSONObject) {
            // Del PC ci interessano solo i player multimediali (MPRIS); il resto (batteria,
            // notifiche…) lo ignoriamo.
            when (type) {
                "kdeconnect.mpris" -> main.post { if (device.id == chosenId) mprisPacket(body) }
                "kdeconnect.systemvolume" -> main.post { if (device.id == chosenId) volumePacket(body) }
            }
        }
    }

    private fun refresh() {
        val c = core
        // PC appena collegato (anche dopo una ricaduta): chiediamo i suoi player multimediali.
        val linked = chosenId?.let { c?.device(it) }?.takeIf { it.paired }
        if (linked != null && linked !== mprisAsked) {
            mprisAsked = linked
            players.clear()
            c?.send(linked, "kdeconnect.mpris.request", JSONObject().put("requestPlayerList", true))
            // ...e le sue uscite audio con il loro volume.
            pcSinks = emptyList()
            c?.send(linked, "kdeconnect.systemvolume.request", JSONObject().put("requestSinks", true))
        } else if (linked == null && mprisAsked != null) {
            mprisAsked = null
            players.clear()
            pinnedPlayer = null
            pcSinks = emptyList()
            updatePcMedia()
        }
        val list = c?.reachable.orEmpty().map { KdePc(it.id, it.name, it.type, it.pairState, it.verificationKey) }
        val wasConnected = connected != null
        pcs = list
        val id = chosenId
        // Finestra aperta e PC associato usato l'ultima volta: ci colleghiamo subito, senza aspettare.
        if (dialogOpen && searching && id == null) {
            val last = prefs()?.getString("last", null)
            list.firstOrNull { it.id == last && it.paired }?.let { choose(it.id); return }
        }
        if (id != null && wasConnected && connected == null && !reconnecting) {
            // Connessione caduta: si riprova da soli.
            lostAt = System.currentTimeMillis()
            reconnecting = true
            main.removeCallbacks(reconnectTick)
            main.postDelayed(reconnectTick, 1_000)
        }
        if (reconnecting && connected != null) {
            reconnecting = false
            main.removeCallbacks(reconnectTick)
        }
        updateOverlay()
    }

    private fun updateOverlay() {
        runCatching { PhoneTouchpad.update() }
    }

    // --- Player multimediali del PC (plugin MPRIS di KDE Connect) ---

    /** Stato di un player del PC, aggiornato a pezzi dai pacchetti "kdeconnect.mpris". */
    private class PcPlayer(val name: String) {
        var title = ""
        var artist = ""
        var album = ""
        var playing = false
        var pos = 0L
        var at = 0L
        var length = 0L
        var canSeek = false
        var canNext = false
        var canPrevious = false
        /** Volume MPRIS 0..100 (-1 = il player non lo dice). */
        var volume = -1
    }

    private val players = LinkedHashMap<String, PcPlayer>()
    private var mprisAsked: KdeDevice? = null
    /** Player mostrato: quello che suona; se nessuno suona, l'ultimo scelto. */
    private var pcPlayer: String? = null

    /** Brano in corso sul PC (null = nessun player o PC non collegato). */
    var pcMedia by mutableStateOf<MediaNow?>(null)
        private set

    /** Quanti player ha il PC (con più di uno la barra mostra ⇄ per passare all'altro). */
    var pcPlayerCount by mutableStateOf(0)
        private set

    /** ⇄: passa al player successivo del PC (es. da Firefox a VLC). */
    fun nextPcPlayer() {
        val names = players.keys.toList()
        if (names.size < 2) return
        val i = names.indexOf(pcPlayer)
        pcPlayer = names[(i + 1).mod(names.size)]
        pinnedPlayer = pcPlayer
        updatePcMedia()
    }

    /** Player scelto con ⇄: resta mostrato anche se un altro inizia a suonare, finché non si cambia. */
    private var pinnedPlayer: String? = null
    private var playerListAt = 0L

    /**
     * Chiede di nuovo al PC l'elenco dei player (barra ♪ aperta): la prima richiesta può perdersi
     * o arrivare prima che il player (es. VLC) sia aperto sul PC.
     */
    fun refreshPcPlayers() {
        if (connected == null) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - playerListAt < 3_000) return
        playerListAt = now
        mprisRequest(JSONObject().put("requestPlayerList", true))
    }

    private fun mprisRequest(body: JSONObject) {
        val c = core ?: return
        val d = chosenId?.let { c.device(it) } ?: return
        c.send(d, "kdeconnect.mpris.request", body)
    }

    private fun mprisPacket(body: JSONObject) {
        body.optJSONArray("playerList")?.let { arr ->
            val names = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotEmpty() }
            players.keys.retainAll(names.toSet())
            for (n in names) {
                if (players[n] == null) {
                    players[n] = PcPlayer(n)
                    mprisRequest(JSONObject().put("player", n).put("requestNowPlaying", true))
                }
            }
        }
        val name = body.optString("player", "")
        if (name.isNotEmpty()) {
            val p = players.getOrPut(name) { PcPlayer(name) }
            if (body.has("title")) p.title = body.optString("title")
            if (body.has("artist")) p.artist = body.optString("artist")
            if (body.has("album")) p.album = body.optString("album")
            if (body.has("length")) p.length = body.optLong("length")
            if (body.has("canSeek")) p.canSeek = body.optBoolean("canSeek")
            if (body.has("canGoNext")) p.canNext = body.optBoolean("canGoNext")
            if (body.has("canGoPrevious")) p.canPrevious = body.optBoolean("canGoPrevious")
            if (body.has("volume")) p.volume = body.optInt("volume", -1)
            val now = android.os.SystemClock.elapsedRealtime()
            if (body.has("isPlaying")) {
                // La posizione riparte da dove era arrivata (il PC manda "pos" solo ogni tanto).
                if (!body.has("pos")) {
                    if (p.playing) p.pos += now - p.at
                    p.at = now
                }
                p.playing = body.optBoolean("isPlaying")
                if (p.playing) pcPlayer = name
            }
            if (body.has("pos")) {
                p.pos = body.optLong("pos")
                p.at = now
            }
        }
        updatePcMedia()
    }

    private fun updatePcMedia() {
        if (pinnedPlayer != null && players[pinnedPlayer] == null) pinnedPlayer = null
        // Prima quello scelto con ⇄, poi quello che suona, poi l'ultimo mostrato, poi il primo.
        // Ogni player dell'elenco si mostra anche senza titolo (VLC fermo o con un flusso di rete):
        // al posto del titolo c'è il nome del player.
        val p = pinnedPlayer?.let { players[it] }
            ?: players.values.firstOrNull { it.playing }
            ?: pcPlayer?.let { players[it] }
            ?: players.values.firstOrNull { it.title.isNotEmpty() }
            ?: players.values.firstOrNull()
        pcPlayer = p?.name
        pcPlayerCount = players.size
        pcMedia = p?.let {
            MediaNow(
                kind = MediaKind.PC,
                title = it.title.ifEmpty { it.name },
                subtitle = listOf(it.artist, it.name).filter { s -> s.isNotEmpty() }.joinToString(" · "),
                playing = it.playing,
                positionMs = it.pos,
                durationMs = it.length,
                at = it.at,
                canSeek = it.canSeek && it.length > 0,
                tracks = true,
                volume = it.volume.takeIf { v -> v >= 0 }?.let { v -> v / 100f },
            )
        }
    }

    private object PcControls : MediaControls {
        private fun action(name: String) {
            val p = pcPlayer ?: return
            mprisRequest(JSONObject().put("player", p).put("action", name))
        }

        override fun playPause() = action("PlayPause")
        override fun next() = action("Next")
        override fun previous() = action("Previous")

        override fun seekTo(ms: Long) {
            val p = pcPlayer ?: return
            mprisRequest(JSONObject().put("player", p).put("SetPosition", ms))
            players[p]?.let {
                it.pos = ms
                it.at = android.os.SystemClock.elapsedRealtime()
            }
            updatePcMedia()
        }

        override fun seekBy(ms: Long) {
            val p = pcPlayer ?: return
            // MPRIS: spostamento in microsecondi.
            mprisRequest(JSONObject().put("player", p).put("Seek", ms * 1000))
        }

        // Volume del player sul PC (MPRIS 0..100), se il player lo comunica.
        override val volume: Float?
            get() = pcPlayer?.let { players[it] }?.volume?.takeIf { it >= 0 }?.let { it / 100f }

        override fun setVolume(volume: Float) {
            val p = pcPlayer ?: return
            val v = (volume.coerceIn(0f, 1f) * 100).toInt()
            mprisRequest(JSONObject().put("player", p).put("setVolume", v))
            players[p]?.volume = v
            updatePcMedia()
        }
    }

    /** Il player del PC come bersaglio multimediale (barra di avanzamento, notifica, tasti ♪). */
    fun media(): MediaEntry? {
        if (connected == null) return null
        val now = pcMedia ?: return null
        return MediaEntry(now, PcControls)
    }

    // --- Uscite audio del PC (plugin "systemvolume" di KDE Connect) ---

    /**
     * Un'uscita audio del PC (casse, cuffie, HDMI...). [volume] va da 0 a [maxVolume]: il massimo
     * dipende dal PC (100 su Windows, 65536 con PulseAudio/PipeWire). [isDefault] = quella in uso.
     */
    data class PcSink(
        val name: String,
        val description: String,
        val volume: Int,
        val maxVolume: Int,
        val muted: Boolean,
        val isDefault: Boolean,
    ) {
        /** Volume 0..1 (il muto non lo azzera: lo si mostra a parte). */
        val level: Float get() = if (maxVolume > 0) (volume.toFloat() / maxVolume).coerceIn(0f, 1f) else 0f
    }

    /** Uscite audio del PC collegato (vuoto = PC senza il plugin o non ancora risposto). */
    var pcSinks by mutableStateOf<List<PcSink>>(emptyList())
        private set

    /** L'uscita in uso sul PC: quella comandata dai tasti del volume. */
    val pcDefaultSink: PcSink? get() = if (connected == null) null else pcSinks.firstOrNull { it.isDefault } ?: pcSinks.firstOrNull()

    /** Richiede di nuovo le uscite (finestra aperta: un'uscita può essere comparsa nel frattempo). */
    fun refreshPcSinks() = volumeRequest(JSONObject().put("requestSinks", true))

    private fun volumeRequest(body: JSONObject) {
        val c = core ?: return
        val d = chosenId?.let { c.device(it) } ?: return
        c.send(d, "kdeconnect.systemvolume.request", body)
    }

    /**
     * Pacchetto dal PC: l'elenco completo ("sinkList") oppure il cambio di una sola uscita
     * ("name" con i soli campi cambiati). Il PC lo manda anche quando il volume cambia da lui.
     */
    private fun volumePacket(body: JSONObject) {
        val arr = body.optJSONArray("sinkList")
        if (arr != null) {
            pcSinks = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                PcSink(
                    name = name,
                    description = o.optString("description").ifEmpty { name },
                    volume = o.optInt("volume"),
                    maxVolume = o.optInt("maxVolume", 100),
                    muted = o.optBoolean("muted"),
                    isDefault = o.optBoolean("enabled"),
                )
            }
            return
        }
        val name = body.optString("name").takeIf { it.isNotEmpty() } ?: return
        // Uscita nuova di cui non sappiamo niente: meglio richiedere l'elenco intero.
        if (pcSinks.none { it.name == name }) {
            refreshPcSinks()
            return
        }
        val nowDefault = body.has("enabled") && body.optBoolean("enabled")
        pcSinks = pcSinks.map { s ->
            if (s.name != name) {
                // Una sola uscita in uso alla volta.
                if (nowDefault) s.copy(isDefault = false) else s
            } else {
                s.copy(
                    volume = if (body.has("volume")) body.optInt("volume") else s.volume,
                    maxVolume = if (body.has("maxVolume")) body.optInt("maxVolume") else s.maxVolume,
                    muted = if (body.has("muted")) body.optBoolean("muted") else s.muted,
                    isDefault = if (body.has("enabled")) body.optBoolean("enabled") else s.isDefault,
                )
            }
        }
    }

    /** Volume 0..1 di un'uscita del PC (subito anche qui, senza aspettare la conferma del PC). */
    fun setPcSinkVolume(name: String, level: Float) {
        val s = pcSinks.firstOrNull { it.name == name } ?: return
        val v = (level.coerceIn(0f, 1f) * s.maxVolume).toInt()
        if (v == s.volume) return
        volumeRequest(JSONObject().put("name", name).put("volume", v))
        pcSinks = pcSinks.map { if (it.name == name) it.copy(volume = v) else it }
    }

    fun setPcSinkMuted(name: String, muted: Boolean) {
        volumeRequest(JSONObject().put("name", name).put("muted", muted))
        pcSinks = pcSinks.map { if (it.name == name) it.copy(muted = muted) else it }
    }

    /** Sposta l'audio del PC su questa uscita. */
    fun setPcDefaultSink(name: String) {
        volumeRequest(JSONObject().put("name", name).put("enabled", true))
        pcSinks = pcSinks.map { it.copy(isDefault = it.name == name) }
    }

    // --- Invio al PC ---

    private fun sendInput(body: JSONObject) {
        val c = core ?: return
        val id = chosenId ?: return
        val d = c.device(id) ?: return
        c.send(d, "kdeconnect.mousepad.request", body)
    }

    /** Il nostro trackpad come mouse del PC (plugin "mousepad" di KDE Connect). */
    private object Pointer : RemotePointer {
        override fun move(dx: Float, dy: Float) {
            if (dx == 0f && dy == 0f) return
            sendInput(JSONObject().put("dx", dx.toDouble()).put("dy", dy.toDouble()))
        }

        override fun click() = sendInput(JSONObject().put("singleclick", true))
        override fun rightClick() = sendInput(JSONObject().put("rightclick", true))
        override fun press() = sendInput(JSONObject().put("singlehold", true))
        override fun release() = sendInput(JSONObject().put("singlerelease", true))
        override fun scroll(dx: Float, dy: Float) =
            sendInput(JSONObject().put("scroll", true).put("dx", dx.toDouble()).put("dy", dy.toDouble()))
    }

    /** Tasti speciali di KDE Connect (numerazione del plugin mousepad). */
    private val SPECIAL_KEYS = mapOf(
        KeyEvent.KEYCODE_DEL to 1,
        KeyEvent.KEYCODE_TAB to 2,
        KeyEvent.KEYCODE_DPAD_LEFT to 4,
        KeyEvent.KEYCODE_DPAD_UP to 5,
        KeyEvent.KEYCODE_DPAD_RIGHT to 6,
        KeyEvent.KEYCODE_DPAD_DOWN to 7,
        KeyEvent.KEYCODE_PAGE_UP to 8,
        KeyEvent.KEYCODE_PAGE_DOWN to 9,
        KeyEvent.KEYCODE_MOVE_HOME to 10,
        KeyEvent.KEYCODE_MOVE_END to 11,
        KeyEvent.KEYCODE_ENTER to 12,
        KeyEvent.KEYCODE_NUMPAD_ENTER to 12,
        KeyEvent.KEYCODE_FORWARD_DEL to 13,
        KeyEvent.KEYCODE_ESCAPE to 14,
        KeyEvent.KEYCODE_SYSRQ to 15,
        KeyEvent.KEYCODE_SCROLL_LOCK to 16,
        KeyEvent.KEYCODE_CTRL_LEFT to 17,
        KeyEvent.KEYCODE_ALT_LEFT to 18,
        KeyEvent.KEYCODE_SHIFT_LEFT to 19,
        KeyEvent.KEYCODE_META_LEFT to 20,
    ) + (0 until 12).associate { (KeyEvent.KEYCODE_F1 + it) to (21 + it) }

    /**
     * Un tasto della tastiera PC verso il PC. [text] = carattere da scrivere (già maiuscolo se c'è Shift),
     * altrimenti [keyCode] di Android (frecce, Invio, F1…). false = tasto che il PC non conosce.
     */
    fun sendKey(text: String?, keyCode: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, meta: Boolean): Boolean {
        val body = JSONObject()
        val special = SPECIAL_KEYS[keyCode]
        val combo = ctrl || alt || meta
        when {
            text != null && !combo -> body.put("key", text)
            text != null -> body.put("key", text.lowercase())
            special != null -> body.put("specialKey", special)
            keyCode == KeyEvent.KEYCODE_SPACE -> body.put("key", " ")
            else -> return false
        }
        if (ctrl) body.put("ctrl", true)
        if (alt) body.put("alt", true)
        if (meta) body.put("super", true)
        // Shift con i caratteri è già nel testo: si manda solo con tasti speciali o combinazioni.
        if (shift && (special != null || combo)) body.put("shift", true)
        sendInput(body)
        return true
    }

    /** Win premuto da solo (senza altri tasti nel frattempo): al rilascio apre il menu del PC. */
    private var metaAlone = false

    /**
     * Tastiera fisica (Bluetooth/USB) collegata al telefono: con il PC scelto i tasti vanno al PC,
     * come il mouse. Il protocollo di KDE Connect manda solo "tasto premuto" (niente tenuto premuto):
     * si scrive e le scorciatoie vanno; la ripetizione arriva dalle ripetizioni di Android.
     * true = tasto usato (anche il suo rilascio). Indietro, volume, multimediali e controller no.
     */
    fun physicalKey(e: KeyEvent): Boolean {
        if (!inputActive) return false
        val dev = e.device ?: return false
        if (dev.isVirtual || dev.keyboardType != android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC) return false
        if (e.isSystem || KeyEvent.isGamepadButton(e.keyCode)) return false
        val code = e.keyCode
        val modifier = KeyEvent.isModifierKey(code) || code == KeyEvent.KEYCODE_CAPS_LOCK ||
            code == KeyEvent.KEYCODE_NUM_LOCK || code == KeyEvent.KEYCODE_FUNCTION
        val isMeta = code == KeyEvent.KEYCODE_META_LEFT || code == KeyEvent.KEYCODE_META_RIGHT
        if (e.action == KeyEvent.ACTION_UP) {
            if (isMeta && metaAlone) home()
            if (isMeta) metaAlone = false
            return true
        }
        if (e.action != KeyEvent.ACTION_DOWN) return true
        if (isMeta) {
            if (e.repeatCount == 0) metaAlone = true
            return true
        }
        metaAlone = false
        if (modifier) return true
        // Ctrl+Esc: menu del PC (Win). Il Win fisico premuto da solo Android non lo passa alle app.
        if (code == KeyEvent.KEYCODE_ESCAPE && e.isCtrlPressed && !e.isAltPressed && !e.isShiftPressed) {
            if (e.repeatCount == 0) home()
            return true
        }
        val ctrl = e.isCtrlPressed
        // AltGr (Alt destro) sulle tastiere italiane fa @ # €: è un carattere, non una combinazione con Alt.
        val altGr = e.metaState and KeyEvent.META_ALT_RIGHT_ON != 0 && e.metaState and KeyEvent.META_ALT_LEFT_ON == 0
        val alt = e.isAltPressed && !altGr
        val win = e.isMetaPressed
        // Carattere con Shift/AltGr ma senza Ctrl/Alt/Win (è, @, €...); con le combinazioni la lettera base.
        val chars = if (ctrl || alt || win) e.getUnicodeChar(0) else e.unicodeChar
        val text = chars.takeIf { it > 0 && !Character.isISOControl(it) }?.let { String(Character.toChars(it)) }
        sendKey(text, code, ctrl, alt, e.isShiftPressed, win)
        return true
    }

    /** Tasti della barra in basso quando si comanda il PC. */
    fun back() = sendKey(null, KeyEvent.KEYCODE_DPAD_LEFT, ctrl = false, alt = true, shift = false, meta = false)
    fun home() = sendKey(null, KeyEvent.KEYCODE_META_LEFT, ctrl = false, alt = false, shift = false, meta = true)
    fun windows() = sendKey(null, KeyEvent.KEYCODE_TAB, ctrl = false, alt = true, shift = false, meta = false)

    // --- Dispositivi fidati, nelle preferenze ---

    private class PrefsStore(private val p: SharedPreferences) : KdeTrustStore {
        override fun certificate(deviceId: String): ByteArray? =
            p.getString("cert:$deviceId", null)?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }

        override fun trust(deviceId: String, name: String, certificate: ByteArray) {
            p.edit()
                .putString("cert:$deviceId", Base64.getEncoder().encodeToString(certificate))
                .putString("name:$deviceId", name)
                .putStringSet("trusted", trustedIds() + deviceId)
                .apply()
        }

        override fun forget(deviceId: String) {
            p.edit()
                .remove("cert:$deviceId")
                .remove("name:$deviceId")
                .putStringSet("trusted", trustedIds() - deviceId)
                .apply()
        }

        override fun lastAddress(deviceId: String): String? = p.getString("addr:$deviceId", null)
        override fun saveAddress(deviceId: String, address: String) {
            p.edit().putString("addr:$deviceId", address).apply()
        }

        override fun trustedIds(): Set<String> = p.getStringSet("trusted", emptySet()).orEmpty().toSet()
    }
}
