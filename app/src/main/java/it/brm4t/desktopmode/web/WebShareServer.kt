package it.brm4t.desktopmode.web

import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Server della condivisione nel browser, raggiungibile dagli altri dispositivi della stessa rete.
 *
 * - `GET /`        pagina del desktop (col cookie) o pagina del codice;
 * - `GET /ABCD`    codice inserito nell'indirizzo: se è giusto dà il cookie e torna su `/`;
 * - `GET /ws`      WebSocket del video (solo col cookie).
 *
 * Il video va a ogni browser con una coda sua: chi è lento (Wi‑Fi debole) salta fotogrammi
 * fino al prossimo completo invece di accumulare ritardo o rallentare gli altri.
 */
class WebShareServer private constructor(
    private val context: Context,
    private val socket: ServerSocket,
) {
    val port: Int get() = socket.localPort

    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "fdc-web").apply { isDaemon = true } }
    private val viewers = CopyOnWriteArrayList<Viewer>()
    private val nextId = AtomicInteger(1)

    /** Ultimi parametri SPS/PPS (messaggio già pronto): il primo pacchetto per chi si collega. */
    @Volatile private var config: ByteArray? = null

    /** Parametri dell'audio AAC (null = audio spento). */
    @Volatile private var audioConfig: ByteArray? = null

    @Volatile private var closed = false

    inner class Viewer(val id: Int, private val s: Socket, val tokenHash: String) {
        private val out: OutputStream = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
        private val queue = LinkedBlockingQueue<ByteArray>()
        private val queuedBytes = AtomicLong()

        /** Dopo un salto (o all'inizio) si riparte solo da un fotogramma completo. */
        @Volatile var waitingKey = true

        /** Dimensione della finestra del browser in pixel veri (per la risoluzione dello schermo). */
        @Volatile var width = 0
        @Volatile var height = 0
        @Volatile var cssWidth = 0

        @Volatile var alive = true

        /** La pagina ha detto la sua misura ("hello"): da qui riceve parametri e fotogrammi. */
        @Volatile var ready = false

        fun sendVideo(msg: ByteArray, key: Boolean) {
            if (!alive || !ready) return
            if (waitingKey) {
                if (!key) return
                waitingKey = false
            }
            // Più di ~1,5 MB in coda: questo browser non sta al passo. Svuotiamo e aspettiamo un fotogramma completo.
            if (queuedBytes.get() > MAX_QUEUE) {
                queue.clear()
                queuedBytes.set(0)
                waitingKey = !key
                if (!key) {
                    WebShare.requestKeyFrame()
                    return
                }
            }
            enqueue(frame(OP_BINARY, msg))
        }

        /** Audio: niente fotogrammi completi da aspettare; se il browser è indietro il pacchetto si perde. */
        fun sendAudio(msg: ByteArray) {
            if (!alive || !ready || queuedBytes.get() > MAX_QUEUE) return
            enqueue(frame(OP_BINARY, msg))
        }

        fun sendConfig(msg: ByteArray) {
            if (!ready) return
            waitingKey = true
            enqueue(frame(OP_BINARY, msg))
        }

        fun sendText(text: String) = enqueue(frame(OP_TEXT, text.toByteArray()))

        private fun enqueue(bytes: ByteArray) {
            if (!alive) return
            queuedBytes.addAndGet(bytes.size.toLong())
            queue.offer(bytes)
        }

        fun writeLoop() {
            try {
                while (alive) {
                    val b = queue.poll(15, TimeUnit.SECONDS) ?: continue
                    queuedBytes.addAndGet(-b.size.toLong())
                    out.write(b)
                    if (queue.isEmpty()) out.flush()
                }
            } catch (_: Exception) {
            } finally {
                close()
            }
        }

        fun close() {
            if (!alive) return
            alive = false
            runCatching { s.close() }
            queue.clear()
            viewers.remove(this)
            WebShare.onViewersChanged(this@WebShareServer)
        }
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
            pool.execute { Thread.sleep(300); v.close() }
        }
    }

    fun stop() {
        closed = true
        runCatching { socket.close() }
        viewers.forEach { v ->
            v.sendText("""{"t":"bye"}""")
        }
        pool.execute {
            Thread.sleep(300)
            viewers.forEach { it.close() }
            pool.shutdown()
        }
    }

    // ------------------------------------------------------------------ HTTP

    private fun acceptLoop() {
        while (!closed) {
            val s = runCatching { socket.accept() }.getOrNull() ?: break
            pool.execute { handle(s) }
        }
    }

    private fun handle(s: Socket) {
        var upgraded = false
        try {
            s.soTimeout = 10_000
            s.tcpNoDelay = true
            val input = BufferedInputStream(s.getInputStream())
            val out = BufferedOutputStream(s.getOutputStream())
            val requestLine = readLine(input) ?: return
            val headers = HashMap<String, String>()
            while (headers.size < 100) {
                val l = readLine(input) ?: break
                if (l.isEmpty()) break
                val colon = l.indexOf(':')
                if (colon > 0) headers[l.substring(0, colon).trim().lowercase()] = l.substring(colon + 1).trim()
            }
            val parts = requestLine.split(' ')
            if (parts.getOrNull(0) != "GET") return respond(out, 405, "text/plain", "Metodo non consentito".toByteArray())
            val path = parts.getOrNull(1).orEmpty().substringBefore('?').substringBefore('#')
            val ip = s.inetAddress?.hostAddress.orEmpty()
            val cookie = headers["cookie"]
            when {
                path == "/ws" -> {
                    if (!WebShareAuth.isAuthorized(cookie) || !sameOrigin(headers)) {
                        return respond(out, 403, "text/plain", "Accesso negato".toByteArray())
                    }
                    val key = headers["sec-websocket-key"] ?: return respond(out, 400, "text/plain", ByteArray(0))
                    upgraded = true
                    websocket(s, input, out, key, WebShareAuth.hashOfCookie(cookie).orEmpty())
                }
                path == "/" -> {
                    if (WebShareAuth.isAuthorized(cookie)) {
                        respond(out, 200, "text/html; charset=utf-8", asset("view.html"))
                    } else {
                        respond(out, 200, "text/html; charset=utf-8", loginPage(null))
                    }
                }
                CODE_PATH.matches(path) -> {
                    val attempt = path.substring(1)
                    if (WebShareAuth.isBlocked(ip)) {
                        return respond(out, 429, "text/html; charset=utf-8", loginPage("Troppi tentativi: riprova tra un minuto"))
                    }
                    val token = WebShareAuth.tryCode(ip, attempt, headers["user-agent"])
                    if (token == null) {
                        respond(out, 200, "text/html; charset=utf-8", loginPage("Codice sbagliato"))
                    } else {
                        // Lax e non Strict: aperto dal QR (fotocamera) il primo caricamento arriva "da fuori"
                        // e con Strict il cookie non verrebbe mandato. Il WebSocket controlla comunque l'Origin.
                        val cookieValue = "${WebShareAuth.COOKIE}=$token; Max-Age=${WebShareAuth.COOKIE_MAX_AGE}; " +
                            "Path=/; HttpOnly; SameSite=Lax"
                        respond(out, 303, "text/plain", ByteArray(0), listOf("Location: /", "Set-Cookie: $cookieValue"))
                    }
                }
                else -> respond(out, 404, "text/plain", "Non trovato".toByteArray())
            }
        } catch (e: Exception) {
            Log.d(TAG, "Richiesta non servita: ${e.message}")
        } finally {
            if (!upgraded) runCatching { s.close() }
        }
    }

    /** WebSocket aperto da un'altra pagina (altro sito): rifiutato. */
    private fun sameOrigin(headers: Map<String, String>): Boolean {
        val origin = headers["origin"] ?: return true
        val host = headers["host"] ?: return false
        return origin == "http://$host"
    }

    private fun loginPage(error: String?): ByteArray {
        val html = String(asset("login.html"), Charsets.UTF_8)
        val msg = error?.let { "<p class=\"err\">${it}</p>" }.orEmpty()
        return html.replace("<!--ERROR-->", msg).toByteArray(Charsets.UTF_8)
    }

    private fun asset(name: String): ByteArray =
        context.assets.open("webshare/$name").use { it.readBytes() }

    private fun respond(
        out: OutputStream,
        code: Int,
        type: String,
        body: ByteArray,
        extra: List<String> = emptyList(),
    ) {
        val status = when (code) {
            200 -> "OK"
            303 -> "See Other"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            429 -> "Too Many Requests"
            else -> "Error"
        }
        val head = buildString {
            append("HTTP/1.1 $code $status\r\n")
            append("Content-Type: $type\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            // Niente cornici di altri siti (clickjacking).
            append("X-Frame-Options: DENY\r\n")
            extra.forEach { append(it).append("\r\n") }
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }

    // ------------------------------------------------------------------ WebSocket

    private fun websocket(s: Socket, input: InputStream, out: OutputStream, key: String, tokenHash: String) {
        val accept = Base64.encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray()),
            Base64.NO_WRAP,
        )
        out.write(
            ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(Charsets.ISO_8859_1),
        )
        out.flush()
        // La pagina manda un "ping" ogni 5 secondi: 20 secondi di silenzio = browser sparito.
        s.soTimeout = 20_000
        val viewer = Viewer(nextId.getAndIncrement(), s, tokenHash)
        viewers.add(viewer)
        pool.execute { viewer.writeLoop() }
        try {
            while (viewer.alive) {
                val frame = readFrame(input) ?: break
                val op = frame.first
                val payload = frame.second
                when (op) {
                    OP_CLOSE -> break
                    OP_PING -> viewer.sendText("") // risposta qualsiasi: basta che la connessione viva
                    OP_TEXT -> onMessage(viewer, String(payload, Charsets.UTF_8))
                }
            }
        } catch (_: Exception) {
        } finally {
            viewer.close()
        }
    }

    private fun onMessage(viewer: Viewer, text: String) {
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (o.optString("t")) {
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

    /** Legge un messaggio WebSocket del browser (sempre mascherato). null = connessione chiusa. */
    private fun readFrame(input: InputStream): Pair<Int, ByteArray>? {
        val b0 = input.read()
        val b1 = input.read()
        if (b0 < 0 || b1 < 0) return null
        val op = b0 and 0x0F
        var len = (b1 and 0x7F).toLong()
        if (len == 126L) {
            len = ((input.read() shl 8) or input.read()).toLong()
        } else if (len == 127L) {
            len = 0
            repeat(8) { len = (len shl 8) or input.read().toLong() }
        }
        // Dal browser arrivano solo messaggi piccoli (misure della finestra).
        if (len < 0 || len > 64 * 1024) return null
        val mask = if (b1 and 0x80 != 0) ByteArray(4).also { readFully(input, it) } else null
        val payload = ByteArray(len.toInt())
        readFully(input, payload)
        if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        return op to payload
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var read = 0
        while (read < buf.size) {
            val n = input.read(buf, read, buf.size - read)
            if (n < 0) throw java.io.EOFException()
            read += n
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) return null
            sb.append(c.toChar())
        }
    }

    companion object {
        private const val TAG = "FDC-Web"
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val OP_TEXT = 0x1
        private const val OP_BINARY = 0x2
        private const val OP_CLOSE = 0x8
        private const val OP_PING = 0x9
        private const val MAX_QUEUE = 1_500_000L
        private val CODE_PATH = Regex("^/[A-Za-z]{4}$")

        /** Porte provate in ordine: la 80 eviterebbe ":8080" nell'indirizzo, ma Android di solito non la concede. */
        private val PORTS = listOf(80, 8080, 8081, 8088, 8090)

        fun start(context: Context): WebShareServer? {
            for (p in PORTS) {
                val ss = runCatching {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(java.net.InetSocketAddress(InetAddress.getByName("0.0.0.0"), p), 50)
                    }
                }.getOrNull() ?: continue
                val server = WebShareServer(context.applicationContext, ss)
                Thread({ server.acceptLoop() }, "fdc-web-accept").apply { isDaemon = true }.start()
                Log.i(TAG, "Condivisione nel browser sulla porta $p")
                return server
            }
            return null
        }

        /** Intestazione di un messaggio WebSocket del server (non mascherato) + contenuto. */
        fun frame(op: Int, payload: ByteArray): ByteArray {
            val len = payload.size
            val headLen = when {
                len < 126 -> 2
                len < 65536 -> 4
                else -> 10
            }
            val f = ByteArray(headLen + len)
            f[0] = (0x80 or op).toByte()
            when (headLen) {
                2 -> f[1] = len.toByte()
                4 -> {
                    f[1] = 126
                    f[2] = (len shr 8).toByte()
                    f[3] = len.toByte()
                }
                else -> {
                    f[1] = 127
                    for (i in 0 until 8) f[2 + i] = (len.toLong() shr (8 * (7 - i))).toByte()
                }
            }
            System.arraycopy(payload, 0, f, headLen, len)
            return f
        }
    }
}
