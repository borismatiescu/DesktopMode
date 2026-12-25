package it.brm4t.desktopmode.presentation

import android.content.Context
import android.util.Log
import it.brm4t.desktopmode.festa.PhoneParty
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Mini-app: pagine HTML (per esempio artefatti scaricati da Claude) installate sul desktop.
 *
 * Il file viene copiato nella cartella privata dell'app (nessun'altra app può cambiarlo dopo la
 * conferma) e servito da [MiniAppServer] su 127.0.0.1 con una porta tutta sua: ogni mini-app ha
 * così un'origine separata (dati salvati, zoom, modalità gioco) e si apre come una web app.
 * "Apri una volta" usa invece una copia temporanea sulla porta [ONCE_PORT].
 */
object MiniApps {
    private const val TAG = "MiniApps"
    const val ONCE_PORT = 47800
    private const val FIRST_APP_PORT = 47801
    private const val INDEX = "index.html"
    /** Nella cartella di una pagina "aperta una volta": presente = Internet consentito. */
    private const val NET_MARKER = ".net"
    const val LOOPBACK = "127.0.0.1"
    /** Oltre questa dimensione non è una mini-app ragionevole. */
    const val MAX_BYTES = 20L * 1024 * 1024
    private const val ONCE_MAX_AGE_MS = 7L * 24 * 3600 * 1000

    fun url(port: Int) = "http://$LOOPBACK:$port/"

    internal fun appDir(context: Context, id: String) = File(context.filesDir, "miniapps/$id")
    private fun onceRoot(context: Context) = File(context.cacheDir, "miniapp-once")

    /** Avvio dell'app: rimette in ascolto le mini-app installate (le finestre salvate si riaprono da sole). */
    fun start(context: Context) {
        val ctx = context.applicationContext
        MiniAppBridge.init(ctx)
        MiniAppAi.init(ctx)
        MiniAppParty.init(ctx)
        val apps = WebApps.list.filter { it.local }
        Thread {
            apps.forEach { serveApp(ctx, it.id, it.port) }
            serveOnce(ctx)
        }.apply { isDaemon = true }.start()
    }

    private fun serveApp(context: Context, id: String, port: Int): Boolean =
        MiniAppServer.serve(port, appDir(context, id), bridgeAppId = id) { WebApps.byId(id)?.allowNet ?: false }

    private fun serveOnce(context: Context): Boolean {
        val root = onceRoot(context)
        return MiniAppServer.serve(ONCE_PORT, root) { path ->
            val key = path.substringBefore('/')
            key.isNotBlank() && File(File(root, key), NET_MARKER).exists()
        }
    }

    /** Cosa c'è nel file: titolo e siti esterni a cui la pagina rimanda. */
    data class Info(
        val title: String?,
        val hosts: List<String>,
        val size: Long,
        /** Permessi del ponte `window.fdc` dichiarati nella pagina ([MiniAppBridge.PERMS]). */
        val permissions: List<String> = emptyList(),
        /** Icona dichiarata dalla pagina ([MiniAppMeta.icon]), già nel cerchio; null = nessuna usabile. */
        val icon: android.graphics.Bitmap? = null,
        /** Descrizione della pagina (meta description), se c'è. */
        val description: String? = null,
    )

    private val TITLE_RE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val EXTERNAL_RE = Regex(
        """(?:src\s*=\s*|href\s*=\s*|from\s+|import\s*\(\s*|url\(\s*|@import\s+|fetch\(\s*)["']?(https?://[^"'\s)>]+)""",
        RegexOption.IGNORE_CASE,
    )

    suspend fun inspect(file: File): Info? = withContext(Dispatchers.IO) {
        runCatching {
            val size = file.length()
            if (!file.isFile || size > MAX_BYTES) return@runCatching null
            val text = file.readText()
            val title = title(text)
            val hosts = EXTERNAL_RE.findAll(text)
                .mapNotNull { runCatching { java.net.URI(it.groupValues[1]).host }.getOrNull()?.lowercase() }
                .distinct()
                .toList()
            Info(
                title, hosts, size, MiniAppBridge.declared(text), MiniAppMeta.icon(text)?.let(WebAppIcons::fromPage),
                MiniAppMeta.description(text),
            )
        }.onFailure { Log.w(TAG, "File non letto", it) }.getOrNull()
    }

    /** Titolo della pagina (diventa il nome dell'app), al massimo 40 caratteri. */
    fun title(html: String): String? =
        TITLE_RE.find(html)?.groupValues?.get(1)?.let(::decodeEntities)?.trim()?.take(40)?.takeIf { it.isNotBlank() }

    private fun decodeEntities(s: String) = s
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'").replace("&nbsp;", " ").replace("&amp;", "&")

    /** Mini-app già installata dallo stesso file (stesso nome file o stesso titolo): si propone di aggiornarla. */
    fun findInstalled(file: File, title: String?): WebApp? =
        WebApps.list.firstOrNull { it.local && it.source.equals(file.name, ignoreCase = true) }
            ?: title?.let { t -> WebApps.list.firstOrNull { it.local && it.name.equals(t, ignoreCase = true) } }

    /** Installa una nuova mini-app; null se non riesce. */
    /**
     * Installa una nuova mini-app; null se non riesce. [icon] = icona della pagina: se c'è diventa
     * subito quella della mini-app (nella finestra che segue resta "Attuale" e si può cambiare).
     */
    suspend fun install(
        context: Context,
        file: File,
        name: String,
        allowNet: Boolean,
        permissions: Set<String>,
        icon: android.graphics.Bitmap? = null,
    ): WebApp? {
        val ctx = context.applicationContext
        val app = withContext(Dispatchers.IO) {
            runCatching {
                val id = UUID.randomUUID().toString().take(8)
                val dir = appDir(ctx, id).apply { mkdirs() }
                file.copyTo(File(dir, INDEX), overwrite = true)
                // Prima porta libera dopo quelle già usate.
                var port = (WebApps.list.filter { it.local }.map { it.port }.maxOrNull() ?: (FIRST_APP_PORT - 1)) + 1
                var tries = 0
                while (!serveApp(ctx, id, port)) {
                    if (++tries > 50) error("nessuna porta libera")
                    port++
                }
                WebApp(
                    id = id,
                    name = name,
                    startUrl = url(port),
                    scopeHost = LOOPBACK,
                    iconPreset = if (icon != null) null else WebAppIcons.DEFAULT,
                    local = true,
                    port = port,
                    allowNet = allowNet,
                    source = file.name,
                    permissions = permissions,
                )
            }.onFailure { Log.w(TAG, "Installazione non riuscita", it) }.getOrNull()
        } ?: return null
        WebApps.put(app, icon)
        return app
    }

    /** Icona dichiarata dalla pagina di una mini-app installata (per sceglierla di nuovo dopo). */
    suspend fun pageIcon(context: Context, app: WebApp): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(appDir(context.applicationContext, app.id), INDEX)
            if (f.length() > MAX_BYTES) null else MiniAppMeta.icon(f.readText())?.let(WebAppIcons::fromPage)
        }.getOrNull()
    }

    /** Sostituisce la pagina di una mini-app installata (dati salvati, icona e nome restano). */
    suspend fun update(context: Context, app: WebApp, file: File, allowNet: Boolean, permissions: Set<String>): WebApp? {
        val ctx = context.applicationContext
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                file.copyTo(File(appDir(ctx, app.id).apply { mkdirs() }, INDEX), overwrite = true)
                serveApp(ctx, app.id, app.port)
            }.onFailure { Log.w(TAG, "Aggiornamento non riuscito", it) }.getOrDefault(false)
        }
        if (!ok) return null
        val updated = (WebApps.byId(app.id) ?: app).copy(allowNet = allowNet, source = file.name, permissions = permissions)
        WebApps.put(updated)
        return updated
    }

    /** Eliminata dal desktop: smette di servirla e cancella i suoi file. */
    fun remove(context: Context, app: WebApp) {
        MiniAppServer.stop(app.port)
        val dir = appDir(context, app.id)
        Thread { runCatching { dir.deleteRecursively() } }.apply { isDaemon = true }.start()
    }

    /** Copia temporanea per "Apri una volta": indirizzo da aprire in FireBrowser, null se non riesce. */
    suspend fun openOnce(context: Context, file: File, allowNet: Boolean): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = file.readBytes()
            val key = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }.take(12)
            val root = onceRoot(context)
            // Le copie vecchie si buttano.
            val now = System.currentTimeMillis()
            root.listFiles()?.filter { it.name != key && now - it.lastModified() > ONCE_MAX_AGE_MS }
                ?.forEach { it.deleteRecursively() }
            val dir = File(root, key).apply { mkdirs() }
            File(dir, INDEX).writeBytes(bytes)
            val marker = File(dir, NET_MARKER)
            if (allowNet) marker.createNewFile() else marker.delete()
            if (!serveOnce(context.applicationContext)) error("porta $ONCE_PORT occupata")
            url(ONCE_PORT) + key + "/"
        }.onFailure { Log.w(TAG, "Apertura non riuscita", it) }.getOrNull()
    }
}

/**
 * Server HTTP minimo, solo su 127.0.0.1 (non raggiungibile dalla rete): serve in sola lettura i
 * file di una cartella per porta. Senza Internet consentito manda una Content-Security-Policy
 * che permette solo risorse della mini-app stessa: la pagina non può caricare né inviare nulla fuori.
 */
object MiniAppServer {
    private const val TAG = "MiniAppServer"
    private const val CSP_OFFLINE =
        "default-src 'self' 'unsafe-inline' 'unsafe-eval' data: blob:; form-action 'self'; base-uri 'self'"

    /** Corpo massimo di una chiamata del ponte (un file da 20 MB in base64). */
    private const val MAX_BODY = 30 * 1024 * 1024

    /**
     * [allowNet] riceve il percorso richiesto (senza "/" iniziale).
     * [bridgeAppId] = id della mini-app installata: le sue pagine ricevono `window.fdc` (null = nessun ponte).
     */
    private class Site(val root: File, val bridgeAppId: String?, val allowNet: (String) -> Boolean)

    private val sites = ConcurrentHashMap<Int, Site>()
    private val sockets = ConcurrentHashMap<Int, ServerSocket>()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "fdc-miniapp").apply { isDaemon = true } }

    /** Mette in ascolto [port] (se non lo è già) servendo [root]. False se la porta è occupata. */
    @Synchronized
    fun serve(port: Int, root: File, bridgeAppId: String? = null, allowNet: (String) -> Boolean): Boolean {
        sites[port] = Site(root, bridgeAppId, allowNet)
        if (sockets[port]?.isClosed == false) return true
        return runCatching {
            val ss = ServerSocket(port, 50, InetAddress.getByName(MiniApps.LOOPBACK))
            sockets[port] = ss
            pool.execute { acceptLoop(port, ss) }
            true
        }.getOrElse {
            Log.w(TAG, "Porta $port non disponibile", it)
            sites.remove(port)
            false
        }
    }

    @Synchronized
    fun stop(port: Int) {
        sites.remove(port)
        sockets.remove(port)?.let { runCatching { it.close() } }
    }

    private fun acceptLoop(port: Int, ss: ServerSocket) {
        while (!ss.isClosed) {
            val s = runCatching { ss.accept() }.getOrNull() ?: break
            pool.execute { handle(port, s) }
        }
    }

    private fun handle(port: Int, socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 10_000
                val input = BufferedInputStream(s.getInputStream())
                val out = BufferedOutputStream(s.getOutputStream())
                val requestLine = readLine(input) ?: return
                // Intestazioni (nomi in minuscolo): servono solo alle chiamate del ponte.
                val headers = HashMap<String, String>()
                while (headers.size < 100) {
                    val l = readLine(input) ?: break
                    if (l.isEmpty()) break
                    val colon = l.indexOf(':')
                    if (colon > 0) headers[l.substring(0, colon).trim().lowercase()] = l.substring(colon + 1).trim()
                }
                val parts = requestLine.split(' ')
                val method = parts.getOrNull(0).orEmpty()
                val site = sites[port] ?: return error(out, 404, "Not Found")
                val raw = parts.getOrNull(1).orEmpty().substringBefore('?').substringBefore('#')
                if (method == "POST" && raw == "/" + MiniAppBridge.API_PATH) {
                    return bridge(port, site, headers, input, out)
                }
                if (method == "GET" && raw == "/" + MiniAppBridge.PARTY_PATH) {
                    return partyStream(port, site, headers, parts.getOrNull(1).orEmpty(), out)
                }
                if (method == "GET" && raw == "/" + PhoneParty.TABLE_PATH) {
                    return tableStream(port, site, headers, parts.getOrNull(1).orEmpty(), out)
                }
                if (method != "GET" && method != "HEAD") {
                    error(out, 405, "Method Not Allowed")
                    return
                }
                val path = URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8").trimStart('/')
                val rootPath = site.root.canonicalPath
                var file = File(site.root, path).canonicalFile
                // Niente uscite dalla cartella ("../") né file nascosti.
                if (file.path != rootPath && !file.path.startsWith(rootPath + File.separator)) {
                    return error(out, 404, "Not Found")
                }
                if (file.isDirectory) file = File(file, "index.html")
                if (!file.isFile || file.name.startsWith(".")) return error(out, 404, "Not Found")
                // Pagine delle mini-app installate: in testa lo script del ponte `window.fdc`.
                val html = file.extension.lowercase().let { it == "html" || it == "htm" }
                val body: ByteArray? = site.bridgeAppId?.takeIf { html }?.let { id ->
                    MiniAppBridge.inject(file.readText(), id).toByteArray(Charsets.UTF_8)
                }
                val response = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: ").append(mime(file)).append("\r\n")
                    append("Content-Length: ").append(body?.size?.toLong() ?: file.length()).append("\r\n")
                    append("Cache-Control: no-store\r\n")
                    append("X-Content-Type-Options: nosniff\r\n")
                    if (!site.allowNet(path)) append("Content-Security-Policy: ").append(CSP_OFFLINE).append("\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(response.toByteArray(Charsets.ISO_8859_1))
                if (method == "GET") {
                    if (body != null) out.write(body) else file.inputStream().use { it.copyTo(out) }
                }
                out.flush()
            }.onFailure { Log.d(TAG, "Richiesta non servita: ${it.message}") }
        }
    }

    /**
     * Chiamata del ponte `window.fdc`. Accettata solo dalla pagina stessa: codice segreto giusto
     * (scritto solo nella pagina servita) e Origin uguale a questa porta.
     */
    private fun bridge(port: Int, site: Site, headers: Map<String, String>, input: InputStream, out: OutputStream) {
        val appId = site.bridgeAppId ?: return error(out, 404, "Not Found")
        if (appId == PhoneParty.BRIDGE_ID && !loopbackHost(port, headers)) return error(out, 403, "Forbidden")
        val origin = headers["origin"]
        if (origin != null && origin != "http://${MiniApps.LOOPBACK}:$port") return error(out, 403, "Forbidden")
        if (headers[MiniAppBridge.TOKEN_HEADER] != MiniAppBridge.tokenFor(appId)) return error(out, 403, "Forbidden")
        val length = headers["content-length"]?.toIntOrNull() ?: return error(out, 411, "Length Required")
        if (length !in 0..MAX_BODY) return error(out, 413, "Payload Too Large")
        val buf = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(buf, read, length - read)
            if (n < 0) break
            read += n
        }
        val result = MiniAppBridge.handle(appId, String(buf, 0, read, Charsets.UTF_8)).toString().toByteArray(Charsets.UTF_8)
        out.write(
            ("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${result.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")
                .toByteArray(Charsets.ISO_8859_1),
        )
        out.write(result)
        out.flush()
    }

    /**
     * Eventi della festa (`fdc.party`) per la pagina: EventSource non manda intestazioni proprie,
     * quindi il codice segreto arriva nell'indirizzo (`?token=`); Origin, se c'è, deve essere questa porta.
     */
    private fun partyStream(port: Int, site: Site, headers: Map<String, String>, target: String, out: OutputStream) {
        val appId = site.bridgeAppId ?: return error(out, 404, "Not Found")
        val origin = headers["origin"]
        if (origin != null && origin != "http://${MiniApps.LOOPBACK}:$port") return error(out, 403, "Forbidden")
        if (tokenOf(target) != MiniAppBridge.tokenFor(appId)) return error(out, 403, "Forbidden")
        val app = WebApps.byId(appId)
        if (app == null || MiniAppBridge.PERM_PARTY !in app.permissions) return error(out, 403, "Forbidden")
        MiniAppParty.stream(appId, out)
    }

    /**
     * La pagina della Festa sul telefono ha dati segreti (memoria dell'arbitro): solo richieste per
     * 127.0.0.1, non per un nome che un sito ha fatto puntare qui (DNS rebinding).
     */
    private fun loopbackHost(port: Int, headers: Map<String, String>): Boolean = headers["host"] == "${MiniApps.LOOPBACK}:$port"

    private fun tokenOf(target: String): String? = target.substringAfter('?', "").split('&')
        .firstOrNull { it.startsWith("token=") }?.substringAfter('=')
        ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }

    /** Eventi della Festa sul telefono per la pagina del gioco sul telefono dell'host (`fdc.table`). */
    private fun tableStream(port: Int, site: Site, headers: Map<String, String>, target: String, out: OutputStream) {
        if (site.bridgeAppId != PhoneParty.BRIDGE_ID) return error(out, 404, "Not Found")
        if (!loopbackHost(port, headers)) return error(out, 403, "Forbidden")
        val origin = headers["origin"]
        if (origin != null && origin != "http://${MiniApps.LOOPBACK}:$port") return error(out, 403, "Forbidden")
        if (tokenOf(target) != MiniAppBridge.tokenFor(PhoneParty.BRIDGE_ID)) return error(out, 403, "Forbidden")
        val page = target.substringAfter('?', "").split('&').firstOrNull { it.startsWith("page=") }?.substringAfter('=')?.toIntOrNull() ?: -1
        PhoneParty.hostStream(out, page)
    }

    private fun error(out: OutputStream, code: Int, text: String) {
        val body = "$code $text".toByteArray()
        out.write(
            ("HTTP/1.1 $code $text\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1),
        )
        out.write(body)
        out.flush()
    }

    /** Una riga della richiesta (fino a \n, massimo 8 KB). */
    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 8192) {
            val c = input.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
        return sb.toString()
    }

    private fun mime(file: File): String = when (file.extension.lowercase()) {
        "html", "htm" -> "text/html; charset=utf-8"
        "js", "mjs" -> "text/javascript; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "json" -> "application/json; charset=utf-8"
        "txt", "md", "csv" -> "text/plain; charset=utf-8"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "ico" -> "image/x-icon"
        "woff2" -> "font/woff2"
        "woff" -> "font/woff"
        "ttf" -> "font/ttf"
        "wasm" -> "application/wasm"
        "mp3" -> "audio/mpeg"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        else -> "application/octet-stream"
    }
}
