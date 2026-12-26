package it.brm4t.desktopmode.kde

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/** Dispositivi associati (PC fidati): certificato e nome, salvati dall'app. */
interface KdeTrustStore {
    fun certificate(deviceId: String): ByteArray?
    fun trust(deviceId: String, name: String, certificate: ByteArray)
    fun forget(deviceId: String)
    /** Ultimo indirizzo noto: gli mandiamo l'annuncio anche senza broadcast. */
    fun lastAddress(deviceId: String): String?
    fun saveAddress(deviceId: String, address: String)
    fun trustedIds(): Set<String>
}

/** Stato dell'associazione con un PC. */
enum class KdePairState { NOT_PAIRED, REQUESTED, REQUESTED_BY_PEER, PAIRED }

/** Un PC con KDE Connect raggiungibile (connessione TLS aperta). */
class KdeDevice internal constructor(
    val id: String,
    val name: String,
    val type: String,
    val certificate: X509Certificate,
    val address: InetAddress,
    internal val socket: SSLSocket,
    /** 8 = KDE Connect 24.02 e successivi, 7 = versioni precedenti (es. Ubuntu 24.04). */
    val protocolVersion: Int,
) {
    @Volatile var pairState = KdePairState.NOT_PAIRED
        internal set
    /** Codice di verifica dell'associazione in corso (uguale a quello sul PC), null altrimenti. */
    @Volatile var verificationKey: String? = null
        internal set
    @Volatile internal var pairTimestamp = 0L
    @Volatile internal var closed = false
    /** Quando è stata aperta la connessione (per riconoscere i doppioni, vedi KdeCore.secure). */
    internal val connectedAt = System.currentTimeMillis()
    internal val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "kde-send-$name").apply { isDaemon = true } }

    val paired: Boolean get() = pairState == KdePairState.PAIRED
}

/**
 * Client KDE Connect (protocollo 8) senza dipendenze Android, per poterlo provare anche sul PC.
 *
 * Scoperta: annunciamo la nostra identità in UDP (porta 1716) e i PC con KDE Connect si collegano
 * al nostro server TCP; ascoltiamo anche i loro annunci e in quel caso ci colleghiamo noi.
 * Poi la connessione passa in TLS (certificati autofirmati: chi ha aperto il TCP fa da server TLS)
 * e ci si scambia di nuovo l'identità, cifrata. I pacchetti sono righe JSON.
 */
class KdeCore(
    private val identity: KdeIdentity,
    private val store: KdeTrustStore,
    private val listener: Listener,
    private val log: (String) -> Unit = {},
) {
    interface Listener {
        /** Elenco dei dispositivi raggiungibili o il loro stato (associazione) è cambiato. */
        fun onDevicesChanged()
        /** Il PC chiede di associarsi: true = accetta. */
        fun onPairRequest(device: KdeDevice): Boolean = false
        /** Associazione riuscita, rifiutata, scaduta o tolta ([ok] = associati adesso). */
        fun onPairResult(device: KdeDevice, ok: Boolean, reason: String?) {}
        /** Un altro pacchetto da un PC associato. */
        fun onPacket(device: KdeDevice, type: String, body: JSONObject) {}
    }

    /** Capacità annunciate: quali pacchetti sappiamo ricevere e quali mandiamo. */
    // "systemvolume" = volume e uscite audio del PC (senza annunciarlo il PC non manda le sue uscite).
    var incomingCapabilities = listOf(
        "kdeconnect.mousepad.keyboardstate", "kdeconnect.mpris", "kdeconnect.systemvolume", "kdeconnect.ping",
    )
    var outgoingCapabilities = listOf(
        "kdeconnect.mousepad.request", "kdeconnect.mpris.request", "kdeconnect.systemvolume.request", "kdeconnect.ping",
    )

    /**
     * true = ci colleghiamo anche ai PC non ancora associati (finestra KDE aperta: ricerca e
     * associazione). false = solo ai PC fidati: un PC sconosciuto sulla rete non apre connessioni.
     */
    @Volatile var acceptUnknown = false

    private val devices = ConcurrentHashMap<String, KdeDevice>()
    /** PC con un collegamento in uscita in corso: niente secondo tentativo in parallelo. */
    private val connecting = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var tcpServer: ServerSocket? = null
    @Volatile private var udpServer: DatagramSocket? = null
    @Volatile private var running = false
    @Volatile private var timers: ScheduledExecutorService? = null

    /**
     * Lavori brevi di rete (connessioni in arrivo, annunci ricevuti e mandati): pochi thread fissi
     * e coda limitata, così una raffica di pacchetti dalla rete non crea thread senza fine
     * (quelli in più si scartano: il PC riprova da solo).
     */
    private val workers = ThreadPoolExecutor(
        4, 4, 30, TimeUnit.SECONDS, ArrayBlockingQueue(16),
        { r -> Thread(r, "kde-work").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }

    private fun schedule(delaySec: Long, block: () -> Unit) {
        runCatching { timers?.schedule(block, delaySec, TimeUnit.SECONDS) }
    }

    private fun isKnown(id: String) = acceptUnknown || store.certificate(id) != null

    val reachable: List<KdeDevice> get() = devices.values.filter { !it.closed }.sortedBy { it.name.lowercase() }

    fun device(id: String): KdeDevice? = devices[id]

    // --- Avvio e scoperta ---

    @Synchronized
    fun start() {
        if (running) return
        running = true
        timers = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "kde-timer").apply { isDaemon = true } }
        openTcpServer()
        openUdpListener()
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { tcpServer?.close() }
        runCatching { udpServer?.close() }
        tcpServer = null
        udpServer = null
        timers?.shutdownNow()
        timers = null
        devices.values.toList().forEach { close(it) }
        devices.clear()
        listener.onDevicesChanged()
    }

    /** Manda il nostro annuncio in broadcast e agli ultimi indirizzi dei PC associati. */
    fun announce(extra: List<InetAddress> = emptyList()) {
        val port = tcpServer?.localPort ?: return
        workers.execute {
            val packet = packet("kdeconnect.identity", identityBody().put("tcpPort", port)).toByteArray()
            val targets = ArrayList<InetAddress>()
            runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
            targets.addAll(extra)
            store.trustedIds().forEach { id ->
                if (devices[id] == null) store.lastAddress(id)?.let { a -> runCatching { targets.add(InetAddress.getByName(a)) } }
            }
            runCatching {
                DatagramSocket().use { s ->
                    s.broadcast = true
                    for (t in targets.distinct()) {
                        runCatching { s.send(DatagramPacket(packet, packet.size, t, UDP_PORT)) }
                            .onFailure { log("annuncio a $t non riuscito: $it") }
                    }
                }
            }.onFailure { log("annuncio UDP non riuscito: $it") }
        }
    }

    /** Chiude le connessioni con i PC non associati (finita la ricerca). */
    fun dropUnpaired() {
        devices.values.filter { it.pairState == KdePairState.NOT_PAIRED }.forEach { disconnect(it) }
    }

    /** Dopo un errore di accept/receive: si esce se il socket è chiuso, altrimenti una pausa. */
    private fun keepListening(closed: Boolean): Boolean {
        if (!running || closed) return false
        runCatching { Thread.sleep(500) }
        return true
    }

    private fun openTcpServer() {
        var server: ServerSocket? = null
        for (p in MIN_PORT..MAX_PORT) {
            server = runCatching { ServerSocket(p) }.getOrNull()
            if (server != null) break
        }
        if (server == null) {
            log("nessuna porta TCP libera")
            return
        }
        tcpServer = server
        log("server TCP sulla porta ${server.localPort}")
        Thread({
            while (running && !server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull()
                if (s == null) {
                    if (!keepListening(server.isClosed)) break
                    continue
                }
                // Coda piena: la connessione si chiude subito (scartata in silenzio resterebbe aperta).
                if (workers.queue.remainingCapacity() == 0) {
                    runCatching { s.close() }
                    continue
                }
                workers.execute {
                    runCatching { incomingTcp(s) }.onFailure { log("connessione in arrivo fallita: $it"); runCatching { s.close() } }
                }
            }
        }, "kde-tcp").apply { isDaemon = true }.start()
    }

    private fun openUdpListener() {
        val udp = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(UDP_PORT))
            }
        }.getOrElse {
            // Porta occupata (es. app KDE Connect sul telefono): basta il nostro annuncio.
            log("ascolto UDP non disponibile: $it")
            return
        }
        udpServer = udp
        Thread({
            val buf = ByteArray(64 * 1024)
            while (running && !udp.isClosed) {
                val p = DatagramPacket(buf, buf.size)
                if (runCatching { udp.receive(p) }.isFailure) {
                    if (!keepListening(udp.isClosed)) break
                    continue
                }
                val text = String(p.data, 0, p.length, Charsets.UTF_8)
                val address = p.address
                workers.execute { runCatching { udpAnnounce(text, address) }.onFailure { log("annuncio UDP ricevuto non gestito: $it") } }
            }
        }, "kde-udp").apply { isDaemon = true }.start()
    }

    // --- Connessione ---

    /** Un PC ha ricevuto il nostro annuncio e si collega a noi: noi facciamo da client TLS. */
    private fun incomingTcp(socket: Socket) {
        socket.tcpNoDelay = true
        socket.soTimeout = 10_000
        val line = readLine(socket.getInputStream()) ?: return socket.close()
        val np = JSONObject(line)
        val body = np.optJSONObject("body") ?: return socket.close()
        if (np.optString("type") != "kdeconnect.identity") return socket.close()
        val id = body.optString("deviceId")
        if (!validId(id) || id == identity.deviceId) return socket.close()
        val target = body.optString("targetDeviceId", "")
        if (target.isNotEmpty() && target != identity.deviceId) return socket.close()
        val version = body.optInt("protocolVersion", 0)
        if (version < MIN_PROTOCOL_VERSION) return socket.close()
        if (!isKnown(id)) return socket.close()
        secure(socket, id, clientMode = true, version.coerceAtMost(PROTOCOL_VERSION), body)
    }

    /** Annuncio di un PC: ci colleghiamo noi al suo TCP e facciamo da server TLS. */
    private fun udpAnnounce(text: String, address: InetAddress) {
        val np = JSONObject(text)
        if (np.optString("type") != "kdeconnect.identity") return
        val body = np.optJSONObject("body") ?: return
        val id = body.optString("deviceId")
        if (!validId(id) || id == identity.deviceId) return
        val version = body.optInt("protocolVersion", 0)
        if (version < MIN_PROTOCOL_VERSION) return
        if (devices[id]?.closed == false) return
        if (!isKnown(id)) return
        val port = body.optInt("tcpPort", MIN_PORT)
        if (port !in MIN_PORT..MAX_PORT) return
        if (!connecting.add(id)) return
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(address, port), 5_000)
            socket.tcpNoDelay = true
            socket.soTimeout = 10_000
            val hello = identityBody()
                .put("targetDeviceId", id)
                .put("targetProtocolVersion", PROTOCOL_VERSION)
            socket.getOutputStream().apply {
                write(packet("kdeconnect.identity", hello).toByteArray())
                flush()
            }
            secure(socket, id, clientMode = false, version.coerceAtMost(PROTOCOL_VERSION), body)
        } catch (e: Exception) {
            log("collegamento a $address non riuscito: $e")
            runCatching { socket.close() }
        } finally {
            connecting.remove(id)
        }
    }

    /**
     * Passa la connessione in TLS. [version] = protocollo in comune; [plainIdentity] = identità
     * ricevuta in chiaro (con il protocollo 7 è l'unica, con l'8 arriva di nuovo cifrata).
     */
    private fun secure(plain: Socket, deviceId: String, clientMode: Boolean, version: Int, plainIdentity: JSONObject) {
        val address = plain.inetAddress
        val ssl = sslContext().socketFactory.createSocket(plain, address.hostAddress, plain.port, true) as SSLSocket
        ssl.soTimeout = 10_000
        ssl.useClientMode = clientMode
        if (!clientMode) ssl.wantClientAuth = true
        try {
            ssl.startHandshake()
            val cert = ssl.session.peerCertificates.firstOrNull() as? X509Certificate
                ?: throw IllegalStateException("nessun certificato dal PC")
            val body = if (version >= 8) {
                // Protocollo 8: l'identità vera si scambia solo ora, cifrata.
                ssl.outputStream.apply {
                    write(packet("kdeconnect.identity", identityBody()).toByteArray())
                    flush()
                }
                val line = readLine(ssl.inputStream) ?: throw IllegalStateException("identità cifrata mancante")
                JSONObject(line).getJSONObject("body")
            } else {
                plainIdentity
            }
            if (body.optString("deviceId") != deviceId) throw IllegalStateException("id cambiato durante la connessione")
            val trusted = store.certificate(deviceId)
            if (trusted != null && !trusted.contentEquals(cert.encoded)) {
                throw IllegalStateException("certificato diverso da quello associato")
            }
            val name = body.optString("deviceName", "PC").ifBlank { "PC" }
            ssl.soTimeout = 0
            val device = KdeDevice(deviceId, name, body.optString("deviceType", "desktop"), cert, address, ssl, version)
            if (trusted != null) {
                device.pairState = KdePairState.PAIRED
                store.trust(deviceId, name, cert.encoded)
            }
            // Chiuso nel frattempo (Scollega): niente PC rimesso in elenco con un socket orfano.
            if (!running) throw IllegalStateException("client fermato")
            // Due connessioni quasi insieme (la nostra e quella del PC): teniamo la prima, così non
            // si azzera lo stato (player, associazione). Se la vecchia ha più di qualche secondo,
            // il PC si sta ricollegando perché per lui è caduta: vince la nuova.
            val old = devices[deviceId]
            if (old != null && !old.closed && System.currentTimeMillis() - old.connectedAt < DUPLICATE_MS) {
                throw IllegalStateException("connessione doppia con $name")
            }
            store.saveAddress(deviceId, address.hostAddress ?: "")
            devices.put(deviceId, device)?.let { prev -> if (prev !== device) close(prev) }
            log("collegato a $name ($deviceId, protocollo $version) come ${if (clientMode) "client" else "server"} TLS")
            startReading(device)
            listener.onDevicesChanged()
        } catch (e: Exception) {
            runCatching { ssl.close() }
            throw e
        }
    }

    private fun startReading(device: KdeDevice) {
        Thread({
            // L'identità è già stata letta: da qui si può leggere con un buffer.
            val input = device.socket.inputStream.buffered()
            try {
                while (!device.closed) {
                    val line = readLine(input, MAX_PACKET) ?: break
                    if (line.isBlank()) continue
                    val np = runCatching { JSONObject(line) }.getOrNull() ?: continue
                    handle(device, np.optString("type"), np.optJSONObject("body") ?: JSONObject())
                }
            } catch (e: Exception) {
                if (!device.closed) log("connessione con ${device.name} chiusa: $e")
            }
            close(device)
            if (devices.remove(device.id, device)) listener.onDevicesChanged()
        }, "kde-read-${device.name}").apply { isDaemon = true }.start()
    }

    private fun close(device: KdeDevice) {
        if (device.closed) return
        device.closed = true
        runCatching { device.socket.close() }
        device.writer.shutdown()
    }

    /** Chiude la connessione con [device] (resta associato). */
    fun disconnect(device: KdeDevice) {
        close(device)
        if (devices.remove(device.id, device)) listener.onDevicesChanged()
    }

    // --- Pacchetti ---

    private fun handle(device: KdeDevice, type: String, body: JSONObject) {
        when (type) {
            "kdeconnect.pair" -> pairPacket(device, body)
            "kdeconnect.identity" -> Unit
            else -> if (device.paired) listener.onPacket(device, type, body)
        }
    }

    /** Manda un pacchetto (in ordine, su un thread a parte). Solo ai PC associati, tranne "pair". */
    fun send(device: KdeDevice, type: String, body: JSONObject) {
        if (device.closed) return
        if (!device.paired && type != "kdeconnect.pair") return
        val bytes = packet(type, body).toByteArray()
        runCatching {
            device.writer.execute {
                try {
                    device.socket.outputStream.apply {
                        write(bytes)
                        flush()
                    }
                } catch (e: Exception) {
                    log("invio a ${device.name} non riuscito: $e")
                    disconnect(device)
                }
            }
        }
    }

    // --- Associazione ---

    // Lo stato dell'associazione cambia da più thread (lettura dal PC, interfaccia, timer):
    // tutte le funzioni che lo toccano sono @Synchronized sullo stesso oggetto.

    /** Chiede al PC di associarsi: sul PC compare la richiesta con il codice di verifica. */
    @Synchronized
    fun requestPair(device: KdeDevice) {
        when (device.pairState) {
            KdePairState.PAIRED, KdePairState.REQUESTED -> return
            KdePairState.REQUESTED_BY_PEER -> return acceptPair(device)
            KdePairState.NOT_PAIRED -> Unit
        }
        val ts = System.currentTimeMillis() / 1000
        device.pairTimestamp = ts
        device.verificationKey = verificationKey(device, ts)
        device.pairState = KdePairState.REQUESTED
        val request = JSONObject().put("pair", true)
        if (device.protocolVersion >= 8) request.put("timestamp", ts)
        send(device, "kdeconnect.pair", request)
        listener.onDevicesChanged()
        schedule(30) { pairTimeout(device, ts) }
    }

    @Synchronized
    private fun pairTimeout(device: KdeDevice, ts: Long) {
        if (device.pairState == KdePairState.REQUESTED && device.pairTimestamp == ts) {
            device.pairState = KdePairState.NOT_PAIRED
            device.verificationKey = null
            send(device, "kdeconnect.pair", JSONObject().put("pair", false))
            listener.onPairResult(device, false, "Nessuna risposta dal PC")
            listener.onDevicesChanged()
        }
    }

    @Synchronized
    private fun peerRequestTimeout(device: KdeDevice, ts: Long) {
        if (device.pairState == KdePairState.REQUESTED_BY_PEER && device.pairTimestamp == ts) rejectPair(device)
    }

    @Synchronized
    fun acceptPair(device: KdeDevice) {
        if (device.pairState != KdePairState.REQUESTED_BY_PEER) return
        send(device, "kdeconnect.pair", JSONObject().put("pair", true))
        paired(device)
    }

    @Synchronized
    fun rejectPair(device: KdeDevice) {
        if (device.pairState == KdePairState.PAIRED) return
        device.pairState = KdePairState.NOT_PAIRED
        device.verificationKey = null
        send(device, "kdeconnect.pair", JSONObject().put("pair", false))
        listener.onDevicesChanged()
    }

    /** Toglie l'associazione (anche sul PC). */
    @Synchronized
    fun unpair(device: KdeDevice) {
        val was = device.pairState
        device.pairState = KdePairState.NOT_PAIRED
        device.verificationKey = null
        store.forget(device.id)
        if (was != KdePairState.NOT_PAIRED) send(device, "kdeconnect.pair", JSONObject().put("pair", false))
        listener.onDevicesChanged()
    }

    @Synchronized
    private fun paired(device: KdeDevice) {
        device.pairState = KdePairState.PAIRED
        device.verificationKey = null
        store.trust(device.id, device.name, device.certificate.encoded)
        log("associato a ${device.name}")
        listener.onPairResult(device, true, null)
        listener.onDevicesChanged()
    }

    @Synchronized
    private fun pairPacket(device: KdeDevice, body: JSONObject) {
        if (body.optBoolean("pair", false)) {
            when (device.pairState) {
                KdePairState.REQUESTED -> paired(device)
                KdePairState.REQUESTED_BY_PEER -> Unit
                KdePairState.PAIRED, KdePairState.NOT_PAIRED -> {
                    val now = System.currentTimeMillis() / 1000
                    val ts = if (device.protocolVersion >= 8) body.optLong("timestamp", -1) else now
                    if (ts == -1L || ts < now - 1800 || ts > now + 1800) {
                        // Orologi troppo diversi (o richiesta malformata): rifiutiamo.
                        device.pairState = KdePairState.NOT_PAIRED
                        send(device, "kdeconnect.pair", JSONObject().put("pair", false))
                        listener.onPairResult(device, false, "Data e ora del PC e del telefono non coincidono")
                        listener.onDevicesChanged()
                        return
                    }
                    device.pairTimestamp = ts
                    device.verificationKey = verificationKey(device, ts)
                    device.pairState = KdePairState.REQUESTED_BY_PEER
                    listener.onDevicesChanged()
                    if (listener.onPairRequest(device)) {
                        acceptPair(device)
                    } else {
                        schedule(25) { peerRequestTimeout(device, ts) }
                    }
                }
            }
        } else {
            val was = device.pairState
            device.pairState = KdePairState.NOT_PAIRED
            device.verificationKey = null
            if (was == KdePairState.PAIRED) store.forget(device.id)
            if (was != KdePairState.NOT_PAIRED) {
                listener.onPairResult(device, false, if (was == KdePairState.PAIRED) "Associazione tolta dal PC" else "Richiesta rifiutata sul PC")
            }
            listener.onDevicesChanged()
        }
    }

    // --- Utilità ---

    private fun verificationKey(device: KdeDevice, timestamp: Long): String =
        kdeVerificationKey(identity.certificate, device.certificate, if (device.protocolVersion >= 8) timestamp else null)

    private fun identityBody(): JSONObject = JSONObject()
        .put("deviceId", identity.deviceId)
        .put("deviceName", identity.name)
        .put("deviceType", "phone")
        .put("protocolVersion", PROTOCOL_VERSION)
        .put("incomingCapabilities", JSONArray(incomingCapabilities))
        .put("outgoingCapabilities", JSONArray(outgoingCapabilities))

    private fun packet(type: String, body: JSONObject): String =
        JSONObject().put("id", System.currentTimeMillis()).put("type", type).put("body", body).toString() + "\n"

    private var cachedContext: SSLContext? = null

    @Synchronized
    private fun sslContext(): SSLContext {
        cachedContext?.let { return it }
        val ks = KeyStore.getInstance(KeyStore.getDefaultType())
        ks.load(null, null)
        ks.setKeyEntry("key", identity.privateKey, CharArray(0), arrayOf(identity.certificate))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, CharArray(0))
        // Certificati autofirmati: li accettiamo tutti qui e confrontiamo poi quello del PC associato.
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLSv1.2")
        ctx.init(kmf.keyManagers, arrayOf(trustAll), SecureRandom())
        cachedContext = ctx
        return ctx
    }

    companion object {
        const val PROTOCOL_VERSION = 8
        /** Accettiamo anche i PC con KDE Connect più vecchio (protocollo 7, es. Ubuntu 24.04). */
        const val MIN_PROTOCOL_VERSION = 7
        const val UDP_PORT = 1716
        const val MIN_PORT = 1716
        const val MAX_PORT = 1764
        /** Due connessioni con lo stesso PC entro questo tempo sono un doppione (vedi secure). */
        private const val DUPLICATE_MS = 5_000L
        private const val MAX_PACKET = 4 * 1024 * 1024
        private const val MAX_IDENTITY = 512 * 1024

        private val ID_REGEX = Regex("^[a-zA-Z0-9_-]{32,38}$")
        fun validId(id: String) = ID_REGEX.matches(id)

        /** Legge una riga byte per byte (niente buffer: dopo l'identità il socket passa al TLS). */
        internal fun readLine(input: InputStream, max: Int = MAX_IDENTITY): String? {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return if (out.size() == 0) null else out.toString("UTF-8")
                if (b == '\n'.code) return out.toString("UTF-8")
                out.write(b)
                if (out.size() > max) throw IllegalStateException("pacchetto troppo grande")
            }
        }
    }
}
