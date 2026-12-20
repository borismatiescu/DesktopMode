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
    private var core: KdeCore? = null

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
    }

    /** Cerca di nuovo i PC (pulsante "Cerca ancora"). */
    fun search() {
        val c = ensureCore() ?: return
        message = null
        searching = true
        Thread { c.start(); c.announce() }.start()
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
            list.isEmpty() -> message = "Nessun PC trovato. Controlla che KDE Connect sia aperto sul PC e che telefono e PC siano sulla stessa rete Wi‑Fi."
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
        appContext?.let { Toast.makeText(it, "Collegato a $name: il touchpad comanda il PC", Toast.LENGTH_SHORT).show() }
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
                reconnecting = false
                val name = prefs()?.getString("name:$chosenId", null) ?: "il PC"
                chosenId = null
                appContext?.let { Toast.makeText(it, "Connessione con $name persa", Toast.LENGTH_LONG).show() }
                updateOverlay()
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
            // Fase 1-2: niente da fare con i pacchetti del PC (batteria, notifiche, mpris…).
        }
    }

    private fun refresh() {
        val c = core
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
        runCatching { it.brm4t.desktopmode.desktop.PhoneTouchpad.update() }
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
