package it.brm4t.desktopmode.web

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Server della condivisione nel browser, raggiungibile dagli altri dispositivi della stessa rete.
 *
 * - `GET /`        pagina del desktop (col cookie) o pagina del codice;
 * - `GET /ABCD`    codice inserito nell'indirizzo: se è giusto dà il cookie e torna su `/`;
 * - `GET /ws`      WebSocket del video (solo col cookie).
 *
 * HTTP e WebSocket sono in [LanServer]; qui c'è solo il video. Va a ogni browser con una coda sua:
 * chi è lento (Wi‑Fi debole) salta fotogrammi fino al prossimo completo invece di accumulare
 * ritardo o rallentare gli altri.
 */
class WebShareServer private constructor(private val context: Context) : LanServer.Handler {
    private lateinit var lan: LanServer

    val port: Int get() = lan.port

    private val viewers = CopyOnWriteArrayList<Viewer>()
    private val nextId = AtomicInteger(1)

    /** Ultimi parametri SPS/PPS (messaggio già pronto): il primo pacchetto per chi si collega. */
    @Volatile private var config: ByteArray? = null

    /** Parametri dell'audio AAC (null = audio spento). */
    @Volatile private var audioConfig: ByteArray? = null

    class Viewer(val id: Int, private val ws: LanSocket, val tokenHash: String) {
        /** Dopo un salto (o all'inizio) si riparte solo da un fotogramma completo. */
        @Volatile var waitingKey = true

        /** Dimensione della finestra del browser in pixel veri (per la risoluzione dello schermo). */
        @Volatile var width = 0
        @Volatile var height = 0
        @Volatile var cssWidth = 0

        val alive: Boolean get() = ws.alive

        /** La pagina ha detto la sua misura ("hello"): da qui riceve parametri e fotogrammi. */
        @Volatile var ready = false

        // FDC-WebNet (diagnosi temporanea della rete): contatori azzerati a ogni resoconto del browser.
        @Volatile var dFrames = 0
        @Volatile var dKeys = 0
        @Volatile var dSkipped = 0
        @Volatile var dClears = 0
        @Volatile var dKeyReq = 0
        @Volatile var dAudioDrop = 0
        @Volatile var dBytes = 0L
        @Volatile var dMaxQueued = 0L

        fun sendVideo(msg: ByteArray, key: Boolean) {
            if (!alive || !ready) return
            val queued = ws.queuedBytes
            if (queued > dMaxQueued) dMaxQueued = queued
            if (waitingKey) {
                if (!key) { dSkipped++; return }
                waitingKey = false
            }
            // Troppo in coda (mezzo secondo di video): questo browser non sta al passo. Svuotiamo e aspettiamo un fotogramma completo.
            if (queued > maxQueueBytes) {
                ws.clearQueue()
                dClears++
                waitingKey = !key
                if (!key) {
                    dKeyReq++
                    dSkipped++
                    WebShare.requestKeyFrame()
                    return
                }
            }
            dFrames++
            if (key) dKeys++
            dBytes += msg.size
            ws.sendBinary(msg)
        }

        /** Audio: niente fotogrammi completi da aspettare; se il browser è indietro il pacchetto si perde. */
        fun sendAudio(msg: ByteArray) {
            if (!alive || !ready) return
            if (ws.queuedBytes > maxQueueBytes) { dAudioDrop++; return }
            ws.sendBinary(msg)
        }

        fun sendConfig(msg: ByteArray) {
            if (!ready) return
            waitingKey = true
            ws.sendBinary(msg)
        }

        fun sendText(text: String) = ws.sendText(text)

        fun close() = ws.close()
    }

    // ------------------------------------------------------------------ Video

    fun broadcastConfig(msg: ByteArray) {
        config = msg
        viewers.forEach { it.sendConfig(msg) }
    }

    fun broadcastFrame(msg: ByteArray, key: Boolean) {
        viewers.forEach { it.sendVideo(msg, key) }
    }

    fun broadcastAudioConfig(msg: ByteArray) {
        audioConfig = msg
        viewers.forEach { if (it.ready) it.sendAudio(msg) }
    }

    fun broadcastAudio(msg: ByteArray) {
        if (audioConfig == null) return
        viewers.forEach { it.sendAudio(msg) }
    }

    /** Audio spento: le pagine chiudono il loro lettore audio. */
    fun audioOff() {
        audioConfig = null
        viewers.forEach { if (it.ready) it.sendText("""{"t":"noaudio"}""") }
    }

    fun viewerCount(): Int = viewers.count { it.ready }

    /** Il browser che decide la risoluzione: il primo collegato (che ha già detto la sua misura). */
    fun mainViewer(): Viewer? = viewers.firstOrNull { it.width > 0 }

    fun disconnectWhere(predicate: (Viewer) -> Boolean) {
        viewers.filter(predicate).forEach { v ->
            v.sendText("""{"t":"bye"}""")
            lan.later(300) { v.close() }
        }
    }

    fun stop() {
        viewers.forEach { it.sendText("""{"t":"bye"}""") }
        lan.stop(300)
    }

    // ------------------------------------------------------------------ HTTP

    override fun onHttp(req: LanRequest): LanResponse {
        val path = req.path
        return when {
            path == "/" -> {
                if (WebShareAuth.isAuthorized(req.cookie)) LanResponse.html(asset("view.html"))
                else LanResponse.html(loginPage(null))
            }
            CODE_PATH.matches(path) -> {
                if (WebShareAuth.isBlocked(req.ip)) {
                    return LanResponse(429, "text/html; charset=utf-8", loginPage("Troppi tentativi: riprova tra un minuto"))
                }
                val token = WebShareAuth.tryCode(req.ip, path.substring(1), req.userAgent)
                if (token == null) {
                    LanResponse.html(loginPage("Codice sbagliato"))
                } else {
                    LanResponse(303, "text/plain", ByteArray(0), listOf("Location: /", WebShareAuth.setCookie(token)))
                }
            }
            else -> LanResponse.text(404, "Non trovato")
        }
    }

    override fun allowSocket(req: LanRequest): Boolean = WebShareAuth.isAuthorized(req.cookie)

    override fun onSocketOpen(ws: LanSocket) {
        val viewer = Viewer(nextId.getAndIncrement(), ws, WebShareAuth.hashOfCookie(ws.request.cookie).orEmpty())
        ws.tag = viewer
        viewers.add(viewer)
    }

    override fun onSocketClosed(ws: LanSocket) {
        val viewer = ws.tag as? Viewer ?: return
        viewers.remove(viewer)
        WebShare.onViewersChanged(this)
    }

    override fun onText(ws: LanSocket, text: String) {
        val viewer = ws.tag as? Viewer ?: return
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (o.optString("t")) {
            // FDC-WebNet: il browser misura il tempo di andata e ritorno con l'eco del suo orario.
            "ping" -> if (o.has("c")) viewer.sendText("""{"t":"pong","c":${o.optDouble("c")}}""")
            "stats" -> logStats(viewer, o)
            "hello", "size" -> {
                val dpr = o.optDouble("dpr", 1.0).coerceIn(0.5, 4.0)
                val w = o.optInt("w").coerceIn(0, 10_000)
                val h = o.optInt("h").coerceIn(0, 10_000)
                if (w <= 0 || h <= 0) return
                viewer.cssWidth = w
                viewer.width = (w * dpr).toInt()
                viewer.height = (h * dpr).toInt()
                if (o.optString("t") == "hello") {
                    viewer.ready = true
                    config?.let { viewer.sendConfig(it) }
                    audioConfig?.let { viewer.sendAudio(it) }
                    WebShare.onViewersChanged(this)
                    WebShare.requestKeyFrame()
                } else {
                    WebShare.onViewersChanged(this)
                }
            }
        }
    }

    /**
     * FDC-WebNet (diagnosi temporanea): ogni 10 s una riga col lato telefono (fotogrammi mandati,
     * saltati, svuotamenti della coda, coda massima) e il lato browser (ritardo, buchi di arrivo,
     * salti in avanti, attese del lettore).
     */
    private fun logStats(v: Viewer, o: JSONObject) {
        val sec = o.optDouble("s", 10.0).coerceAtLeast(1.0)
        android.util.Log.i(
            NET_TAG,
            "v${v.id} TEL fr=${v.dFrames} key=${v.dKeys} salt=${v.dSkipped} svuot=${v.dClears} " +
                "keyReq=${v.dKeyReq} audioPersi=${v.dAudioDrop} " +
                "kbit/s=${(v.dBytes * 8 / 1000 / sec).toInt()} codaMax=${v.dMaxQueued / 1024}KB " +
                "limite=${maxQueueBytes / 1024}KB | BROWSER fr=${o.optInt("fr")} " +
                "rtt=${o.optInt("rtt")}/${o.optInt("rttMax")}ms pingPersi=${o.optInt("pingLost")} " +
                "buchi>250=${o.optInt("gaps")} buchiMax=${o.optInt("gapMax")}ms " +
                "ritardo=${o.optInt("lag")}/${o.optInt("lagMax")}ms salti=${o.optInt("jumps")} " +
                "saltiAudio=${o.optInt("aJumps")} attese=${o.optInt("stalls")} " +
                "troppiInCoda=${o.optInt("overflow")} riconn=${o.optInt("reconn")} " +
                "nascosta=${o.optBoolean("hidden")}"
        )
        v.dFrames = 0; v.dKeys = 0; v.dSkipped = 0; v.dClears = 0; v.dKeyReq = 0
        v.dAudioDrop = 0; v.dBytes = 0; v.dMaxQueued = 0
    }

    private fun loginPage(error: String?): ByteArray {
        val html = String(asset("login.html"), Charsets.UTF_8)
        val msg = error?.let { "<p class=\"err\">${it}</p>" }.orEmpty()
        return html.replace("<!--ERROR-->", msg).toByteArray(Charsets.UTF_8)
    }

    private fun asset(name: String): ByteArray =
        context.assets.open("webshare/$name").use { it.readBytes() }

    companion object {
        private const val TAG = "FDC-Web"
        private const val NET_TAG = "FDC-WebNet"

        /**
         * Byte in coda oltre i quali un browser "non sta al passo": mezzo secondo di video
         * (min 1,5 MB), deciso da WebShare a ogni encoder nuovo. In 4K un solo fotogramma
         * completo può superare il vecchio limite fisso.
         */
        @Volatile var maxQueueBytes = 1_500_000L
        private val CODE_PATH = Regex("^/[A-Za-z]{4}$")

        /** Porte provate in ordine: la 80 eviterebbe ":8080" nell'indirizzo, ma Android di solito non la concede. */
        private val PORTS = listOf(80, 8080, 8081, 8088, 8090)

        fun start(context: Context): WebShareServer? {
            val server = WebShareServer(context.applicationContext)
            // Dal browser arrivano solo messaggi piccoli (misure della finestra).
            server.lan = LanServer.start(PORTS, server, LanServer.Options(maxMessage = 64 * 1024), TAG) ?: return null
            return server
        }
    }
}
