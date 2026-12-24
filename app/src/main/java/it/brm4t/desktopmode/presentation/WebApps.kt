package it.brm4t.desktopmode.presentation

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import it.brm4t.desktopmode.data.AppInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import java.io.File
import java.util.UUID

/** Prefisso dell'appId delle finestre di web app ("web.<id>"). */
const val WEBAPP_PREFIX = "web."

/**
 * Una web app creata da FireBrowser: un sito che si apre come un'app, con nome e icona sul desktop.
 * [iconPreset] = chiave di [WebAppIcons.PRESETS]; null = icona del sito (file in filesDir/webapps).
 */
data class WebApp(
    val id: String,
    val name: String,
    val startUrl: String,
    /** Host del sito: i link verso altri siti si aprono in FireBrowser. */
    val scopeHost: String,
    val iconPreset: String?,
    /** Mini-app: pagina HTML installata da un file, servita in locale da [MiniAppServer]. */
    val local: Boolean = false,
    /** Mini-app: porta su 127.0.0.1 (fissa, così origine e dati salvati restano gli stessi). */
    val port: Int = 0,
    /** Mini-app: false = la pagina non può caricare né inviare nulla su Internet. */
    val allowNet: Boolean = true,
    /** Mini-app: nome del file da cui è stata installata (per riconoscere gli aggiornamenti). */
    val source: String = "",
    /** Mini-app: funzioni del ponte `window.fdc` consentite all'installazione ([MiniAppBridge.PERMS]). */
    val permissions: Set<String> = emptySet(),
    /** Mini-app: cartella dei suoi file in Documenti/Mini-app (fissata al primo uso, resta se la si rinomina). */
    val folder: String = "",
) {
    val appId: String get() = WEBAPP_PREFIX + id
}

/** Elenco delle web app (salvato con le altre impostazioni del desktop). */
object WebApps {
    val list = mutableStateListOf<WebApp>()
    private var prefs: SharedPreferences? = null
    private var filesDir: File? = null
    private var appContext: Context? = null
    /** Icone già pronte (per id), per desktop, menu e taskbar. */
    private val iconCache = HashMap<String, ImageBitmap>()

    fun init(context: Context, p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        appContext = context.applicationContext
        filesDir = File(context.filesDir, "webapps")
        runCatching {
            val arr = JSONArray(p.getString(KEY, null) ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    WebApp(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        startUrl = cleanStartUrl(o.getString("url")),
                        scopeHost = o.optString("scope"),
                        iconPreset = o.optString("preset").takeIf { it.isNotBlank() },
                        local = o.optBoolean("local", false),
                        port = o.optInt("port", 0),
                        allowNet = o.optBoolean("net", true),
                        source = o.optString("source"),
                        permissions = o.optString("perms").split(',').filter { it.isNotBlank() }.toSet(),
                        folder = o.optString("folder"),
                    ),
                )
            }
        }
        MiniApps.start(context)
    }

    /**
     * Toglie dall'indirizzo di partenza i parametri "da app installata" che alcuni siti usano per
     * passare al sito mobile (YouTube: feature=ytca, che mandava FireBrowser in ciclo).
     */
    fun cleanStartUrl(url: String): String {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return url
        if (uri.getQueryParameter("feature") != "ytca") return url
        val b = uri.buildUpon().clearQuery()
        uri.queryParameterNames.filter { it != "feature" }.forEach { k ->
            uri.getQueryParameters(k).forEach { v -> b.appendQueryParameter(k, v) }
        }
        return b.build().toString()
    }

    fun byId(id: String): WebApp? = list.firstOrNull { it.id == id }
    fun byAppId(appId: String): WebApp? = if (appId.startsWith(WEBAPP_PREFIX)) byId(appId.removePrefix(WEBAPP_PREFIX)) else null

    private fun iconFile(id: String) = File(filesDir, "$id.png")

    /** Crea una web app. [siteIcon] = icona del sito già preparata (se scelta quella). */
    fun add(name: String, startUrl: String, scopeHost: String, preset: String?, siteIcon: Bitmap?): WebApp {
        val app = WebApp(UUID.randomUUID().toString().take(8), name, startUrl, scopeHost, preset ?: if (siteIcon == null) WebAppIcons.DEFAULT else null)
        if (app.iconPreset == null && siteIcon != null) saveIcon(app.id, siteIcon)
        list.add(app)
        save()
        return app
    }

    /**
     * Rinomina e/o cambia icona: [preset] = nuova icona della lista, [siteIcon] = nuova icona del sito;
     * entrambi null = l'icona resta quella di prima.
     */
    fun update(app: WebApp, name: String, preset: String?, siteIcon: Bitmap?) {
        val i = list.indexOfFirst { it.id == app.id }
        if (i < 0) return
        val newPreset = when {
            preset != null -> preset
            siteIcon != null -> {
                saveIcon(app.id, siteIcon)
                null
            }
            else -> app.iconPreset
        }
        iconCache.remove(app.id)
        list[i] = app.copy(name = name, iconPreset = newPreset)
        save()
    }

    /**
     * Aggiunge la web app o sostituisce quella con lo stesso id (mini-app installate o aggiornate).
     * [icon] = icona propria da salvare (quella della pagina): va con `iconPreset = null`.
     */
    fun put(app: WebApp, icon: Bitmap? = null) {
        if (icon != null) saveIcon(app.id, icon)
        val i = list.indexOfFirst { it.id == app.id }
        if (i >= 0) list[i] = app else list.add(app)
        iconCache.remove(app.id)
        save()
    }

    fun remove(app: WebApp) {
        if (app.local) appContext?.let { MiniApps.remove(it, app) }
        list.removeAll { it.id == app.id }
        iconCache.remove(app.id)
        runCatching { iconFile(app.id).delete() }
        save()
    }

    private fun saveIcon(id: String, bmp: Bitmap) {
        runCatching {
            filesDir?.mkdirs()
            iconFile(id).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }.onFailure { Log.w("WebApps", "Icona non salvata", it) }
    }

    /** Icona della web app (predefinita o del sito), pronta per Compose. */
    fun icon(app: WebApp): ImageBitmap = iconCache.getOrPut(app.id) {
        val bmp = app.iconPreset?.let { WebAppIcons.render(it) }
            ?: runCatching { BitmapFactory.decodeFile(iconFile(app.id).path) }.getOrNull()
            ?: WebAppIcons.render(WebAppIcons.DEFAULT)
        bmp.asImageBitmap()
    }

    /** Come le app interne: per desktop, menu app e taskbar. */
    fun appInfos(): List<AppInfo> = list.map {
        AppInfo(label = it.name, packageName = INTERNAL_PREFIX + it.appId, activityName = "", icon = icon(it))
    }

    private fun save() {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name).put("url", it.startUrl)
                    .put("scope", it.scopeHost).put("preset", it.iconPreset ?: "")
                    .apply {
                        if (it.local) {
                            put("local", true).put("port", it.port).put("net", it.allowNet).put("source", it.source)
                                .put("perms", it.permissions.joinToString(",")).put("folder", it.folder)
                        }
                    },
            )
        }
        prefs?.edit()?.putString(KEY, arr.toString())?.apply()
    }

    /**
     * Stesso sito della web app: stesso dominio (anche sottodomini) o pagine di accesso comuni
     * (login Google, Microsoft, Apple, Facebook), così l'accesso non esce dall'app.
     */
    fun inScope(app: WebApp, url: String): Boolean {
        val host = runCatching { Uri.parse(url).host }.getOrNull()?.lowercase() ?: return true
        if (host in AUTH_HOSTS) return true
        return baseDomain(host) == baseDomain(app.scopeHost.lowercase())
    }

    private fun baseDomain(host: String): String = host.split('.').takeLast(2).joinToString(".")

    private val AUTH_HOSTS = setOf(
        "accounts.google.com", "accounts.youtube.com", "login.microsoftonline.com", "login.live.com",
        "appleid.apple.com", "www.facebook.com", "m.facebook.com", "github.com",
    )

    private const val KEY = "web_apps"
}

/** Icone delle web app: quella del manifest del sito o una della lista predefinita. */
object WebAppIcons {
    data class Preset(val key: String, val symbol: String, val color: Int)

    /** Lista di icone predefinite: simbolo su cerchio colorato, come le icone delle app interne. */
    val PRESETS = listOf(
        Preset("web", "🌐", 0xFF3D7BE0.toInt()),
        Preset("video", "📺", 0xFFD93025.toInt()),
        Preset("music", "🎵", 0xFF1DB954.toInt()),
        Preset("chat", "💬", 0xFF25A35A.toInt()),
        Preset("mail", "✉️", 0xFFE8A33D.toInt()),
        Preset("news", "📰", 0xFF5F6368.toInt()),
        Preset("shop", "🛒", 0xFFF57C00.toInt()),
        Preset("game", "🎮", 0xFF7B4DD8.toInt()),
        Preset("calendar", "📅", 0xFF1A73E8.toInt()),
        Preset("docs", "📄", 0xFF4285F4.toInt()),
        Preset("photo", "📷", 0xFFE91E63.toInt()),
        Preset("map", "🗺️", 0xFF00897B.toInt()),
        Preset("work", "💼", 0xFF6D4C41.toInt()),
        Preset("movie", "🍿", 0xFFC62828.toInt()),
        Preset("book", "📚", 0xFF8E24AA.toInt()),
        Preset("star", "⭐", 0xFF37474F.toInt()),
    )
    const val DEFAULT = "web"
    private const val SIZE = 192

    fun render(key: String): Bitmap {
        val p = PRESETS.firstOrNull { it.key == key } ?: PRESETS.first()
        return symbolIcon(p.symbol, p.color)
    }

    /**
     * Icona dichiarata dalla pagina di una mini-app ([MiniAppMeta.icon]), nel cerchio come le altre.
     * Le immagini che arrivano fino agli angoli (angoli opachi) riempiono il cerchio come le "maskable";
     * quelle con lo sfondo trasparente stanno su bianco con margine. L'emoji va sul colore del tema
     * della pagina, o sul viola dei giochi. null se l'immagine non si decodifica.
     */
    fun fromPage(icon: MiniAppMeta.PageIcon): Bitmap? = runCatching {
        when (icon) {
            is MiniAppMeta.PageIcon.Emoji -> symbolIcon(icon.symbol, icon.color ?: 0xFF7B4DD8.toInt())
            is MiniAppMeta.PageIcon.Raster -> {
                val raw = BitmapFactory.decodeByteArray(icon.bytes, 0, icon.bytes.size) ?: return null
                val corners = listOf(0 to 0, raw.width - 1 to 0, 0 to raw.height - 1, raw.width - 1 to raw.height - 1)
                val filled = corners.all { (x, y) -> android.graphics.Color.alpha(raw.getPixel(x, y)) == 255 }
                roundIcon(raw, maskable = filled)
            }
        }
    }.getOrNull()

    private fun symbolIcon(symbol: String, color: Int): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawCircle(SIZE / 2f, SIZE / 2f, SIZE / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = SIZE * 0.5f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT
        }
        val bounds = Rect()
        text.getTextBounds(symbol, 0, symbol.length, bounds)
        c.drawText(symbol, SIZE / 2f, SIZE / 2f - bounds.exactCenterY(), text)
        return bmp
    }

    /**
     * Icona migliore dal manifest della web app (la più grande fino a 512 px, non monocromatica).
     * Ritorna (url, maskable).
     */
    fun manifestIconUrl(manifest: JSONObject?, pageUrl: String): Pair<String, Boolean>? {
        val icons = manifest?.optJSONArray("icons") ?: return null
        var best: Triple<String, Int, Boolean>? = null
        for (i in 0 until icons.length()) {
            val o = icons.optJSONObject(i) ?: continue
            // Di solito Gecko dà già indirizzi completi; se no li risolviamo rispetto alla pagina.
            val src = o.optString("src").takeIf { it.isNotBlank() }
                ?.let { s -> runCatching { java.net.URI(pageUrl).resolve(s).toString() }.getOrNull() }
                ?.takeIf { it.startsWith("http") } ?: continue
            val purpose = o.optString("purpose").lowercase()
            if (purpose.contains("monochrome") && !purpose.contains("any")) continue
            if (src.endsWith(".svg")) continue
            val size = o.optString("sizes").split(' ', 'x', 'X').mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 0
            val maskable = purpose.contains("maskable") && !purpose.contains("any")
            // Preferiamo "any" (forma propria) a "maskable" a parità di dimensione; niente oltre 512.
            val score = (if (size in 1..512) size else if (size > 512) 400 else 64) + if (maskable) 0 else 1
            if (best == null || score > best.second) best = Triple(src, score, maskable)
        }
        return best?.let { it.first to it.third }
    }

    /** Scarica l'icona del manifest e la mette in un cerchio come le altre icone. null se non riesce. */
    suspend fun downloadSiteIcon(context: Context, url: String, maskable: Boolean, private: Boolean): Bitmap? {
        val raw = fetchBitmap(context, url, private) ?: return null
        return withContext(Dispatchers.Default) { roundIcon(raw, maskable) }
    }

    private suspend fun fetchBitmap(context: Context, url: String, private: Boolean): Bitmap? {
        val result = CompletableDeferred<Bitmap?>()
        val flags = if (private) GeckoWebExecutor.FETCH_FLAGS_PRIVATE else GeckoWebExecutor.FETCH_FLAGS_NONE
        runCatching {
            FireEngine.executor(context.applicationContext).fetch(WebRequest(url), flags).accept({ response ->
                val body = response?.body
                if (response == null || body == null || response.statusCode !in 200..299) {
                    result.complete(null)
                } else {
                    Thread {
                        result.complete(runCatching { body.use { BitmapFactory.decodeStream(it) } }.getOrNull())
                    }.start()
                }
            }, { result.complete(null) })
        }.onFailure { result.complete(null) }
        return withTimeoutOrNull(15_000) { result.await() }
    }

    /** Icona nel cerchio: le "maskable" riempiono il cerchio, le altre stanno su fondo bianco con margine. */
    private fun roundIcon(src: Bitmap, maskable: Boolean): Bitmap {
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val circle = Path().apply { addCircle(SIZE / 2f, SIZE / 2f, SIZE / 2f, Path.Direction.CW) }
        c.clipPath(circle)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (maskable) {
            c.drawBitmap(src, null, RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), paint)
        } else {
            c.drawColor(android.graphics.Color.WHITE)
            val inset = SIZE * 0.16f
            c.drawBitmap(src, null, RectF(inset, inset, SIZE - inset, SIZE - inset), paint)
        }
        return out
    }
}
