package it.brm4t.desktopmode.festa

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.brm4t.desktopmode.desktop.DesktopKeepAliveService
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.presentation.MiniAppMeta
import it.brm4t.desktopmode.presentation.MiniAppParty
import it.brm4t.desktopmode.presentation.MiniApps
import it.brm4t.desktopmode.presentation.WebAppIcons
import it.brm4t.desktopmode.presentation.WebApps
import it.brm4t.desktopmode.web.Party
import it.brm4t.desktopmode.web.PartyHost
import it.brm4t.desktopmode.web.PartyPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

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

    private var appContext: Context? = null
    /** Pagina del gioco per gli amici (con lo script della festa); null = sala d'attesa. */
    @Volatile private var friendPage: ByteArray? = null

    // ------------------------------------------------------------------ PartyHost

    override val page: String get() = "festa.html"
    override val title: String get() = "Festa sul telefono"
    override val seats: Int get() = Party.MAX_SEATS
    override fun seatColor(seat: Int): String = MiniAppParty.DEFAULT_COLORS[seat % MiniAppParty.DEFAULT_COLORS.size]
    override fun pageHtml(): ByteArray? = friendPage

    override fun onPlayers(players: List<PartyPlayer>) {
        DesktopKeepAliveService.refresh(appContext ?: return)
    }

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
        Log.i(TAG, "Festa aperta su ${Party.address}")
        DesktopKeepAliveService.refresh(app)
        return null
    }

    /** Chiude la festa: gli amici vedono «La festa è finita». */
    fun close() {
        if (!active) return
        Log.i(TAG, "Festa chiusa")
        game = null
        friendPage = null
        Party.stop(this)
        active = false
        appContext?.let { DesktopKeepAliveService.refresh(it) }
    }

    /** Il gioco [g] per tutti (null = di nuovo la sala d'attesa): le pagine degli amici si ricaricano. */
    suspend fun selectGame(context: Context, g: PhoneGame?) {
        if (g == null) {
            friendPage = null
            game = null
            Party.broadcast(PhoneTableCache.RELOAD)
            return
        }
        val html = withContext(Dispatchers.IO) { runCatching { readHtml(context, g) }.getOrNull() }
        if (html == null) {
            error = "Non riesco a leggere «${g.title}»"
            return
        }
        friendPage = PhoneTableCache.friendPage(html).toByteArray(Charsets.UTF_8)
        game = g
        error = null
        Log.i(TAG, "Gioco: ${g.title}")
        Party.broadcast(PhoneTableCache.RELOAD)
    }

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
}
