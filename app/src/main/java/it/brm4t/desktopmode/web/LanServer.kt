package it.brm4t.desktopmode.web

import android.util.Log
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Richiesta HTTP già letta (solo la riga e le intestazioni: dai browser arrivano solo GET).
 * [secure] = arrivata sul server https (WebSocket `wss://`, Origin `https://`).
 */
class LanRequest(val path: String, val headers: Map<String, String>, val ip: String, val secure: Boolean = false) {
    val cookie: String? get() = headers["cookie"]
    val userAgent: String? get() = headers["user-agent"]
}

class LanResponse(
    val code: Int,
    val type: String,
    val body: ByteArray,
    val extra: List<String> = emptyList(),
) {
    companion object {
        fun html(body: ByteArray) = LanResponse(200, "text/html; charset=utf-8", body)
        fun text(code: Int, msg: String) = LanResponse(code, "text/plain; charset=utf-8", msg.toByteArray())
    }
}

/**
 * Una connessione WebSocket aperta. Chi manda non aspetta mai la rete: i messaggi vanno in una
 * coda svuotata da un thread suo, così un browser lento non blocca il motore né gli altri.
 */
class LanSocket internal constructor(
    private val s: Socket,
    val request: LanRequest,
    private val onClosed: (LanSocket) -> Unit,
) {
    private val out: OutputStream = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val counter = AtomicLong()

    /** Byte in coda non ancora scritti (per capire chi non sta al passo). */
    val queuedBytes: Long get() = counter.get()

    @Volatile var alive = true
        private set

    /** Dato libero di chi usa il server (es. il giocatore di questa connessione). */
    @Volatile var tag: Any? = null

    fun sendText(text: String) = enqueue(frame(OP_TEXT, text.toByteArray(Charsets.UTF_8)))

    fun sendBinary(payload: ByteArray) = enqueue(frame(OP_BINARY, payload))

    /** Butta quello che è in coda (chi è rimasto indietro riparte da adesso). */
    fun clearQueue() {
        queue.clear()
        counter.set(0)
    }

    internal fun sendPong(payload: ByteArray) = enqueue(frame(OP_PONG, payload))

    private fun enqueue(bytes: ByteArray) {
        if (!alive) return
        counter.addAndGet(bytes.size.toLong())
        queue.offer(bytes)
    }

    internal fun writeLoop() {
        try {
            while (alive) {
                val b = queue.poll(15, TimeUnit.SECONDS) ?: continue
                counter.addAndGet(-b.size.toLong())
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
        onClosed(this)
    }

    companion object {
        const val OP_TEXT = 0x1
        const val OP_BINARY = 0x2
        const val OP_CLOSE = 0x8
        const val OP_PING = 0x9
        const val OP_PONG = 0xA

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

        /**
         * Legge un messaggio WebSocket del browser (sempre mascherato). null = connessione chiusa
         * o messaggio più grande di [maxLen] (chi manda roba enorme viene scollegato).
         */
        fun readFrame(input: InputStream, maxLen: Int): Pair<Int, ByteArray>? {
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
            if (len < 0 || len > maxLen) return null
            val mask = if (b1 and 0x80 != 0) ByteArray(4).also { readFully(input, it) } else null
            val payload = ByteArray(len.toInt())
            readFully(input, payload)
            if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
            return op to payload
        }

        /** Risposta all'handshake: SHA-1 della chiave del browser + GUID fisso, in Base64. */
        fun acceptKey(key: String): String =
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray()))

        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        internal fun readFully(input: InputStream, buf: ByteArray) {
            var read = 0
            while (read < buf.size) {
                val n = input.read(buf, read, buf.size - read)
                if (n < 0) throw EOFException()
                read += n
            }
        }
    }
}

/**
 * Piccolo server HTTP + WebSocket scritto a mano per la rete locale (niente librerie: servono
 * poche pagine e qualche WebSocket). Lo usano il Desktop nel browser e il server delle feste.
 *
 * Fa da sé le cose comuni e delicate: solo GET, intestazioni di sicurezza, handshake e Origin del
 * WebSocket (una pagina di un altro sito non può aprirlo), limiti sulla misura dei messaggi.
 * Cosa servire e chi far entrare lo decide il [Handler].
 */
class LanServer private constructor(
    private val socket: ServerSocket,
    private val handler: Handler,
    private val options: Options,
    tag: String,
) {
    interface Handler {
        /** Pagine normali. Il percorso `/ws` va invece a [allowSocket]. */
        fun onHttp(req: LanRequest): LanResponse

        /** Può aprire il WebSocket? (no = 403). */
        fun allowSocket(req: LanRequest): Boolean

        fun onSocketOpen(ws: LanSocket) {}
        fun onText(ws: LanSocket, text: String) {}
        fun onBinary(ws: LanSocket, data: ByteArray) {}
        fun onSocketClosed(ws: LanSocket) {}
    }

    class Options(
        /** Messaggio più lungo accettato dal browser. */
        val maxMessage: Int = 64 * 1024,
        /** Silenzio massimo sul WebSocket (le pagine mandano un "ping" ogni pochi secondi). */
        val socketTimeoutMs: Int = 20_000,
        /** Messaggi al secondo oltre i quali la connessione si chiude (0 = nessun limite). */
        val maxMessagesPerSecond: Int = 0,
        /** WebSocket aperti insieme al massimo (0 = nessun limite). */
        val maxSockets: Int = 0,
        /**
         * L'intestazione Host deve essere un indirizzo IP privato (con la nostra porta): una pagina
         * con un nome di dominio che punta al telefono (DNS rebinding) non passa.
         */
        val requireIpHost: Boolean = false,
        /** Solo dispositivi della rete locale (Wi‑Fi, hotspot): niente indirizzi pubblici. */
        val privateClientsOnly: Boolean = false,
    )

    val port: Int get() = socket.localPort

    private val logTag = tag
    private val pool: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "$tag-lan").apply { isDaemon = true }
    }
    private val sockets = CopyOnWriteArrayList<LanSocket>()

    @Volatile private var closed = false

    fun sockets(): List<LanSocket> = sockets

    /** Esegue [block] dopo [delayMs] su un thread del server (es. chiudere dopo l'ultimo messaggio). */
    fun later(delayMs: Long, block: () -> Unit) {
        runCatching {
            pool.execute {
                Thread.sleep(delayMs)
                block()
            }
        }
    }

    /** Chiude l'ascolto subito; i WebSocket aperti dopo [graceMs] (il tempo di mandare un "bye"). */
    fun stop(graceMs: Long = 300) {
        closed = true
        runCatching { socket.close() }
        runCatching {
            pool.execute {
                Thread.sleep(graceMs)
                sockets.forEach { it.close() }
                pool.shutdown()
            }
        }
    }

    private fun acceptLoop() {
        while (!closed) {
            val s = runCatching { socket.accept() }.getOrNull() ?: break
            runCatching { pool.execute { handle(s) } }.onFailure { runCatching { s.close() } }
        }
    }

    private fun handle(s: Socket) {
        var upgraded = false
        try {
            if (options.privateClientsOnly && !isPrivate(s.inetAddress)) return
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
            if (parts.getOrNull(0) != "GET") return respond(out, LanResponse.text(405, "Metodo non consentito"))
            if (options.requireIpHost && !ipHost(headers["host"])) return respond(out, LanResponse.text(403, "Accesso negato"))
            val path = parts.getOrNull(1).orEmpty().substringBefore('?').substringBefore('#')
            val req = LanRequest(path, headers, s.inetAddress?.hostAddress.orEmpty(), secure = s is javax.net.ssl.SSLSocket)
            if (path == "/ws") {
                if (!handler.allowSocket(req) || !sameOrigin(headers, req.secure)) {
                    return respond(out, LanResponse.text(403, "Accesso negato"))
                }
                if (options.maxSockets > 0 && sockets.size >= options.maxSockets) {
                    return respond(out, LanResponse.text(503, "Troppe connessioni"))
                }
                val key = headers["sec-websocket-key"] ?: return respond(out, LanResponse.text(400, ""))
                upgraded = true
                websocket(s, input, out, key, req)
            } else {
                respond(out, handler.onHttp(req))
            }
        } catch (e: Exception) {
            Log.d(logTag, "Richiesta non servita: ${e.message}")
        } finally {
            if (!upgraded) runCatching { s.close() }
        }
    }

    /** WebSocket aperto da un'altra pagina (altro sito): rifiutato. */
    private fun sameOrigin(headers: Map<String, String>, secure: Boolean): Boolean {
        val origin = headers["origin"] ?: return true
        val host = headers["host"] ?: return false
        return origin == (if (secure) "https://" else "http://") + host
    }

    private fun ipHost(host: String?): Boolean {
        if (host == null) return false
        val name = host.substringBefore(':')
        val p = host.substringAfter(':', "").ifEmpty { "80" }
        if (p != port.toString()) return false
        if (!IPV4.matches(name)) return false
        return isPrivate(runCatching { InetAddress.getByName(name) }.getOrNull())
    }

    private fun isPrivate(a: InetAddress?): Boolean =
        a != null && (a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress ||
            // Indirizzi IPv6 locali (fc00::/7): alcuni hotspot li danno.
            (a !is Inet4Address && (a.address[0].toInt() and 0xFE) == 0xFC))

    private fun respond(out: OutputStream, r: LanResponse) {
        val status = when (r.code) {
            200 -> "OK"
            303 -> "See Other"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            429 -> "Too Many Requests"
            503 -> "Service Unavailable"
            else -> "Error"
        }
        val head = buildString {
            append("HTTP/1.1 ${r.code} $status\r\n")
            append("Content-Type: ${r.type}\r\n")
            append("Content-Length: ${r.body.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            // Niente cornici di altri siti (clickjacking).
            append("X-Frame-Options: DENY\r\n")
            r.extra.forEach { append(it).append("\r\n") }
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(r.body)
        out.flush()
    }

    private fun websocket(s: Socket, input: InputStream, out: OutputStream, key: String, req: LanRequest) {
        out.write(
            ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: ${LanSocket.acceptKey(key)}\r\n\r\n").toByteArray(Charsets.ISO_8859_1),
        )
        out.flush()
        s.soTimeout = options.socketTimeoutMs
        val ws = LanSocket(s, req) { closedWs ->
            sockets.remove(closedWs)
            handler.onSocketClosed(closedWs)
        }
        sockets.add(ws)
        pool.execute { ws.writeLoop() }
        handler.onSocketOpen(ws)
        var windowStart = System.currentTimeMillis()
        var count = 0
        try {
            while (ws.alive) {
                val (op, payload) = LanSocket.readFrame(input, options.maxMessage) ?: break
                if (options.maxMessagesPerSecond > 0) {
                    val now = System.currentTimeMillis()
                    if (now - windowStart >= 1000) {
                        windowStart = now
                        count = 0
                    }
                    if (++count > options.maxMessagesPerSecond) {
                        Log.d(logTag, "Troppi messaggi da ${req.ip}: scollegato")
                        break
                    }
                }
                when (op) {
                    LanSocket.OP_CLOSE -> break
                    LanSocket.OP_PING -> ws.sendPong(payload)
                    LanSocket.OP_TEXT -> handler.onText(ws, String(payload, Charsets.UTF_8))
                    LanSocket.OP_BINARY -> handler.onBinary(ws, payload)
                }
            }
        } catch (_: Exception) {
        } finally {
            ws.close()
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
        private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

        /**
         * Apre il server sulla prima porta libera di [ports]; null se nessuna è disponibile.
         * Con [ssl] è un server https (la stretta di mano TLS avviene alla prima lettura, nel thread
         * della connessione: un browser lento o un errore di certificato non bloccano gli altri).
         */
        fun start(
            ports: List<Int>,
            handler: Handler,
            options: Options = Options(),
            tag: String,
            ssl: javax.net.ssl.SSLContext? = null,
        ): LanServer? {
            for (p in ports) {
                val ss = runCatching {
                    (ssl?.serverSocketFactory?.createServerSocket() ?: ServerSocket()).apply {
                        reuseAddress = true
                        bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), p), 50)
                    }
                }.getOrNull() ?: continue
                val server = LanServer(ss, handler, options, tag)
                Thread({ server.acceptLoop() }, "$tag-accept").apply { isDaemon = true }.start()
                Log.i(tag, "Server ${if (ssl != null) "https" else "http"} sulla porta $p")
                return server
            }
            return null
        }
    }
}
