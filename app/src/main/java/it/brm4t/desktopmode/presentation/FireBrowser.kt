package it.brm4t.desktopmode.presentation

import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.brm4t.desktopmode.desktop.DisplayScale
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.desktop.TextTarget
import it.brm4t.desktopmode.ui.WordSuggestions
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import org.mozilla.geckoview.WebRequestError
import org.json.JSONObject

/** Motori di ricerca proposti (barra indirizzi e pagina iniziale). */
enum class SearchEngine(val label: String, val home: String, private val query: String) {
    GOOGLE("Google", "https://www.google.com", "https://www.google.com/search?q="),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com", "https://duckduckgo.com/?q="),
    BING("Bing", "https://www.bing.com", "https://www.bing.com/search?q="),
    ECOSIA("Ecosia", "https://www.ecosia.org", "https://www.ecosia.org/search?q="),
    STARTPAGE("Startpage", "https://www.startpage.com", "https://www.startpage.com/do/search?q="),
    QWANT("Qwant", "https://www.qwant.com", "https://www.qwant.com/?q="),
    ;

    fun searchUrl(text: String): String = query + Uri.encode(text)

    companion object {
        /** Il motore scelto dall'utente (Google di serie). */
        val current: SearchEngine
            get() = DesktopSession.loadSearchEngine()?.let { id -> entries.firstOrNull { it.name == id } } ?: GOOGLE
    }
}

/** Pagina iniziale = la home del motore di ricerca scelto. */
val HOME_URL: String get() = SearchEngine.current.home

/** Da testo scritto nella barra a indirizzo: sito se sembra un dominio, altrimenti ricerca. */
fun urlFromInput(input: String): String = when {
    input.startsWith("http://") || input.startsWith("https://") || input.startsWith("about:") -> input
    !input.contains(' ') && input.contains('.') -> "https://$input"
    else -> SearchEngine.current.searchUrl(input)
}

private const val BLANK_URL = "about:blank"

/** Dopo quanto una scheda non vista (e muta) viene scaricata dalla memoria. */
private const val UNLOAD_AFTER_MS = 10 * 60_000L
/**
 * Una scheda nascosta (dietro un'altra scheda, o con la finestra ridotta a icona) resta attiva
 * per questo tempo prima di andare in pausa (se suona non va in pausa). Le finestre aperte sul
 * monitor restano sempre attive, anche senza focus. Era 5 minuti: con molte schede aperte o
 * ripristinate ognuna teneva CPU e rete occupate per tutto quel tempo.
 */
private const val PAUSE_AFTER_MS = 60_000L
/** Unico per tutte le finestre: una scheda può passare da una finestra all'altra con la pausa in attesa. */
private val pauseHandler = android.os.Handler(android.os.Looper.getMainLooper())

/** Avviso "popup bloccato" mostrato sotto la barra degli indirizzi. */
data class BlockedNotice(val host: String?, val redirect: Boolean)

private const val FIRE_TAG = "FDC-Fire"
/** Oltre questa lunghezza lo stato Gecko di una scheda non si salva (resta l'indirizzo). */
private const val MAX_SAVED_SESSION_CHARS = 300_000
private const val UBO_ID = "uBlock0@raymondhill.net"
private const val UBO_URL = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"

/** Estensione interna (in assets) che applica lo zoom alla pagina. */
private const val ZOOM_EXT_ID = "zoom@forceddesktopcaster"
private const val ZOOM_EXT_URL = "resource://android/assets/fdc_zoom/"
private const val ZOOM_APP = "fdcZoom"

/** Livelli di zoom dei tasti − e +. */
val ZOOM_LEVELS = listOf(0.5f, 0.67f, 0.8f, 0.9f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

/**
 * Motore di FireBrowser: un solo GeckoRuntime (motore di Firefox) per tutta l'app.
 * Al primo avvio installa uBlock Origin dal sito ufficiale delle estensioni Mozilla.
 */
object FireEngine {
    private var runtime: GeckoRuntime? = null

    /** Stato di uBlock Origin, mostrato nel menu ⚙. */
    var uBlockStatus by mutableStateOf("uBlock Origin: in preparazione…")
        private set

    fun runtime(context: Context): GeckoRuntime = runtime ?: GeckoRuntime.create(
        context.applicationContext,
        GeckoRuntimeSettings.Builder()
            .consoleOutput(false)
            .apply {
                val density = desktopDensity(context)
                runtimeDensity = density
                displayDensityOverride(density)
            }
            .build(),
    ).also {
        runtime = it
        // Notifiche dei siti: pannello del monitor + notifica sul telefono.
        it.webNotificationDelegate = FireWebNotifications.delegate(context)
        applyColorScheme()
        ensureUBlock(it)
        ensureZoom(it)
    }

    /** Monitor (e schermi virtuali: Cast, Desktop nel browser, Android Auto) collegati ora. */
    private fun externalDisplays(context: Context): List<android.view.Display> = runCatching {
        val dm = context.getSystemService(android.hardware.display.DisplayManager::class.java)
        dm.getDisplays(android.hardware.display.DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            .filter { it.displayId != android.view.Display.DEFAULT_DISPLAY }
    }.getOrDefault(emptyList())

    /** Lato lungo della zona visibile (col Cast di Google è più piccola del display, vedi CastViewport). */
    private fun visibleLongSide(display: android.view.Display): Float {
        val size = it.brm4t.desktopmode.desktop.CastViewport.visibleSize(display)
        return maxOf(size.width, size.height).toFloat()
    }

    /**
     * Densità (devicePixelRatio) delle pagine, sempre "da PC".
     *
     * Gecko non guarda la densità della vista: prende quella del TELEFONO (contesto dell'app),
     * di solito 2,6–3. Su un monitor Full HD la pagina vedeva così ~650–700 px CSS di larghezza,
     * cioè un telefono: YouTube metteva il video su una colonna sola, largo quanto tutta la
     * finestra, con i suggerimenti sotto. Qui la ricaviamo dal monitor, in modo che a schermo
     * intero la pagina veda almeno [DESKTOP_CSS_WIDTH] px CSS (layout PC a più colonne).
     * Con più schermi si prende la più bassa, così il layout PC c'è su tutti.
     * Senza monitor NON si usa più quella del telefono (il motore restava a layout telefono fino
     * al riavvio, anche dopo aver collegato il monitor): si fa come un monitor 1080p. Sul telefono
     * i siti si vedono quindi in versione PC; se serve si usa lo zoom.
     */
    private fun desktopDensity(context: Context): Float {
        val fromMonitors = externalDisplays(context).mapNotNull { display ->
            runCatching {
                val ui = DisplayScale.densityDpiFor(display) / 160f
                minOf(ui, visibleLongSide(display) / DESKTOP_CSS_WIDTH).coerceAtLeast(1f)
            }.getOrNull()
        }.minOrNull()
        return (fromMonitors ?: DEFAULT_DESKTOP_DENSITY)
            .also { Log.i(FIRE_TAG, "Densità pagine: $it (${if (fromMonitors != null) "monitor" else "come 1080p"})") }
    }

    private const val DESKTOP_CSS_WIDTH = 1320f
    /** Densità di un monitor 1920x1080: quella usata quando il motore parte senza monitor. */
    private const val DEFAULT_DESKTOP_DENSITY = 1920f / DESKTOP_CSS_WIDTH
    /**
     * Sotto questa larghezza CSS (a schermo intero) i siti passano davvero al layout da
     * tablet/telefono. Prima l'avviso scattava per qualunque differenza di densità (anche
     * 1080p ↔ 1440p o la finestra del Desktop nel browser ridimensionata), con pagine già in layout PC.
     */
    private const val MIN_DESKTOP_CSS_WIDTH = 800f

    /** Densità con cui è partito il motore. Gecko non la cambia più fino al riavvio. */
    private var runtimeDensity: Float? = null

    /** "Ignora" sull'avviso del layout: non si mostra più fino al riavvio dell'app. */
    var densityNoticeDismissed by mutableStateOf(false)

    /**
     * Uno schermo collegato è così piccolo, con la densità con cui è partito il motore, che le
     * pagine a schermo intero andrebbero a layout da telefono (caso raro: schermo che si presenta
     * come mobile). Si sistema solo riavviando l'app.
     */
    fun densityMismatch(context: Context): Boolean {
        if (runtime == null || densityNoticeDismissed) return false
        val density = runtimeDensity ?: return false
        return externalDisplays(context).any { visibleLongSide(it) / density < MIN_DESKTOP_CSS_WIDTH }
    }

    /** Tema chiesto ai siti (prefers-color-scheme), dal menu ⚙. */
    fun applyColorScheme() {
        val r = runtime ?: return
        r.settings.setPreferredColorScheme(
            when (DesktopSession.loadSiteColorScheme()) {
                1 -> GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
                2 -> GeckoRuntimeSettings.COLOR_SCHEME_DARK
                else -> GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM
            },
        )
    }

    /** Scarica file e icone con la rete (cookie compresi) di Gecko. */
    fun executor(context: Context): org.mozilla.geckoview.GeckoWebExecutor =
        org.mozilla.geckoview.GeckoWebExecutor(runtime(context))

    private var zoomExtension: WebExtension? = null
    private val zoomWaiters = mutableListOf<(WebExtension) -> Unit>()

    /** Esegue [block] appena l'estensione dello zoom è pronta. */
    fun whenZoomReady(block: (WebExtension) -> Unit) {
        zoomExtension?.let(block) ?: zoomWaiters.add(block)
    }

    private fun ensureZoom(runtime: GeckoRuntime) {
        runtime.webExtensionController.ensureBuiltIn(ZOOM_EXT_URL, ZOOM_EXT_ID).accept(
            { ext ->
                if (ext != null) {
                    zoomExtension = ext
                    zoomWaiters.toList().forEach { runCatching { it(ext) } }
                    zoomWaiters.clear()
                }
            },
            { e -> Log.w(FIRE_TAG, "Estensione zoom non installata", e) },
        )
    }

    private fun ensureUBlock(runtime: GeckoRuntime) {
        val extensions = runtime.webExtensionController
        // Installazione senza domande: l'utente ha chiesto uBlock Origin.
        extensions.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>,
            ): GeckoResult<WebExtension.PermissionPromptResponse> =
                GeckoResult.fromValue(WebExtension.PermissionPromptResponse(true, false, false))
        }
        extensions.list().accept({ list ->
            if (list.orEmpty().any { it.id == UBO_ID }) {
                uBlockStatus = "uBlock Origin attivo ✓"
            } else {
                uBlockStatus = "uBlock Origin: installazione…"
                extensions.install(UBO_URL, null).accept(
                    { uBlockStatus = "uBlock Origin attivo ✓" },
                    { e ->
                        Log.w(FIRE_TAG, "Installazione uBlock Origin fallita", e)
                        uBlockStatus = "uBlock Origin non installato (riprova riaprendo)"
                    },
                )
            }
        }, { e -> Log.w(FIRE_TAG, "Elenco estensioni non disponibile", e) })
    }
}

/**
 * Indirizzo di YouTube desktop equivalente a quello mobile, con la richiesta di restare sul sito
 * desktop (`app=desktop&persist_app=1`: YouTube se lo ricorda nei cookie).
 */
internal fun desktopYouTubeUrl(url: String): String {
    val www = url.replaceFirst("://m.youtube.com", "://www.youtube.com")
    if (www.contains("app=desktop")) return www
    val uri = Uri.parse(www)
    return uri.buildUpon()
        .appendQueryParameter("app", "desktop")
        .appendQueryParameter("persist_app", "1")
        .build().toString()
}

/** Una scheda di FireBrowser = una sessione Gecko. */
/** Video/audio di una pagina: tempi in secondi, [at] = quando è stata letta la posizione (elapsedRealtime). */
data class PageMedia(
    val playing: Boolean,
    val position: Double,
    val duration: Double,
    val title: String,
    val at: Long,
    /** Volume del video della pagina (0..1, 0 anche se è muto). */
    val volume: Float = 1f,
)

class FireTab(val id: Int, val session: GeckoSession) {
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var desktopMode by mutableStateOf(false)
    /** La pagina ha chiesto lo schermo intero (es. video). */
    var fullscreen by mutableStateOf(false)
    /** Schermo intero chiesto da noi (modalità gioco, pulsante ⛶ del telefono): solo la pagina, senza barre. */
    var forcedFullscreen by mutableStateOf(false)
    /** Solo la pagina a tutto schermo (chiesto dalla pagina o da noi). */
    val immersive: Boolean get() = fullscreen || forcedFullscreen

    /** Esce dallo schermo intero (della pagina o nostro). false = non era a schermo intero. */
    fun exitFullscreen(): Boolean {
        if (!immersive) return false
        if (fullscreen) session.exitFullScreen()
        forcedFullscreen = false
        return true
    }
    /** Indirizzo che si sta scrivendo dal telefono (null = non si sta scrivendo). */
    var editingUrl by mutableStateOf<String?>(null)
    /** Cursore/selezione nell'indirizzo mentre si scrive dal telefono. */
    var editingSelection by mutableStateOf(0 to 0)
    /** Ultimo [FireUrlTarget] creato: solo lui può chiudere la modifica della barra indirizzi. */
    internal var urlTarget: FireUrlTarget? = null
    /** Zoom della pagina (1 = 100%). */
    var zoom by mutableFloatStateOf(1f)
    /** Caricamento della pagina 0..100 (100 = finito): barra sotto gli indirizzi e tasto ⟳/✕. */
    var progress by androidx.compose.runtime.mutableIntStateOf(100)
    /** Finestra di dialogo della pagina (menu a tendina, conferme, file, permessi…) in attesa di risposta. */
    var dialog by mutableStateOf<FireDialog?>(null)
    /** Menu del tasto destro aperto su un link/immagine. */
    var contextMenu by mutableStateOf<GeckoSession.ContentDelegate.ContextElement?>(null)
    /** Scheda scaricata dalla memoria (sessione chiusa): si riapre dallo stato salvato quando la si guarda. */
    var unloaded by mutableStateOf(false)
    /** Ultima volta che la scheda era visibile (per scaricare quelle dimenticate). */
    var lastSeenAt = android.os.SystemClock.elapsedRealtime()
    /** true mentre è la scheda visibile di una finestra non ridotta. */
    var visible = false
    /** Pausa programmata della scheda nascosta (vedi [FireState.updateActivity]). */
    internal var pendingPause: Runnable? = null
    /** La scheda nascosta è già in pausa (setActive(false)). */
    internal var paused = false
    /** La pagina sta suonando (musica, video): non la scarichiamo. */
    var mediaPlaying = false
    /** Media session di Gecko della pagina (dall'ultimo onPlay): serve a fermarla da fuori. */
    internal var geckoMedia: org.mozilla.geckoview.MediaSession? = null
    /** Video/audio della pagina (lo manda lo script): barra di avanzamento del telefono e notifica. */
    var pageMedia by mutableStateOf<PageMedia?>(null)
    /** true mentre nella pagina c'è un campo di testo selezionato. */
    var fieldFocused = false
    /** Incrementato quando Gecko cambia/riavvia il campo attivo, per non riusare una InputConnection vecchia. */
    var inputRevision = 0
    /**
     * Cursore nel campo della pagina come lo dice Gecko ([TextTarget.caret]):
     * -1 = non ancora noto, -2 = c'è una selezione.
     */
    var fieldCaret by mutableIntStateOf(-1)
    /**
     * Un solo bersaglio per i campi della pagina: se Gecko richiede la tastiera più volte
     * il telefono riconosce lo stesso campo e non riparte da capo.
     */
    internal val fieldTarget: GeckoFieldTarget by lazy { GeckoFieldTarget(this) }
    /** Collegamenti con lo script dello zoom nella pagina (uno per pagina caricata). */
    val zoomPorts = mutableListOf<WebExtension.Port>()
    /** Stato completo di Gecko (cronologia della scheda, scorrimento, moduli): per riaprirla uguale. */
    var sessionState: String? = null
    /** Riaperture dopo un crash/chiusura del processo della pagina (riapplica attiva/priorità). */
    var recoveries by mutableStateOf(0)
    /**
     * Incrementato per ricollegare la pagina alla sua vista sul monitor: serve quando Gecko
     * ha perso il disegno (es. il telefono apre la Fotocamera e Android chiude il processo grafico)
     * e la finestra resterebbe grigia.
     */
    var viewRevision by androidx.compose.runtime.mutableIntStateOf(0)
    /** false dopo che Gecko ha azzerato il disegno della pagina, finché non torna a disegnarla. */
    internal var painted = true
    /** Quando sono avvenuti gli ultimi crash: troppi di fila = non si riapre da solo. */
    internal val crashTimes = mutableListOf<Long>()
    /** Manifest della web app della pagina (nome, icone grandi), se il sito ne ha uno. */
    var manifest: JSONObject? = null
    /** La pagina ha cercato un controller (Gamepad API): in automatico il pad diventa un controller virtuale. */
    var pagePollsGamepad by mutableStateOf(false)
    /** Ultimi rimandi da YouTube mobile a desktop (per non andare in ciclo). */
    internal var lastYoutubeRewrite = 0L
    internal var youtubeRewrites = 0

    /** Sito della scheda; per le mini-app locali con la porta, così zoom e modalità gioco restano separati. */
    val host: String?
        get() = runCatching {
            val u = Uri.parse(url)
            if (u.host == MiniApps.LOOPBACK && u.port > 0) "${u.host}:${u.port}" else u.host
        }.getOrNull()

    /**
     * Modalità gioco: il controller e il pad del telefono diventano tastiera per la pagina
     * (vedi [BrowserGamePad]); se la pagina usa la Gamepad API riceve il controller vero.
     * Si ricorda per sito.
     */
    var gameMode by mutableStateOf(false)
        private set

    /** Incrementato a ogni accensione della modalità gioco (per mostrare l'avviso sulla TV). */
    var gameModeShown by mutableStateOf(0)
        private set

    val gamePad: BrowserGamePad by lazy { BrowserGamePad(this) }

    fun setGameMode(on: Boolean, remember: Boolean = true) {
        if (on == gameMode) return
        gameMode = on
        // Lo schermo intero NON parte da solo: lo sceglie l'utente col ⛶ del pad. Uscendo dalla
        // modalità gioco lo togliamo (quel tasto sta solo nel pad).
        if (!on) forcedFullscreen = false
        if (on) gameModeShown++ else gamePad.releaseAll()
        if (remember) DesktopSession.setSiteGameMode(host, on)
    }

    /**
     * Toglie il focus dal campo della pagina (si sta scrivendo nella barra indirizzi).
     * Così ricliccando il campo Gecko lo rifocalizza e la tastiera torna a scrivere lì.
     */
    fun blurField() {
        val msg = JSONObject().put("blur", true)
        zoomPorts.toList().forEach { runCatching { it.postMessage(msg) } }
    }

    // --- Video/audio della pagina ---
    // Lo script gira in ogni riquadro (anche nei player incorporati con iframe, es. Vimeo o
    // JW Player), ognuno con la sua porta: ogni riquadro col video manda il suo stato. Si mostra
    // quello che suona (a parità l'ultimo aggiornato) e i comandi vanno solo a quel riquadro.

    /** Ultimo stato del video per riquadro (porta), dal meno al più recente. */
    private val frameMedia = LinkedHashMap<WebExtension.Port, PageMedia>()
    /** Riquadro del video mostrato sul telefono. */
    private var mediaPort: WebExtension.Port? = null

    /** Stato del video ricevuto dal riquadro [port] (null = non ha più un video). */
    internal fun updateFrameMedia(port: WebExtension.Port, media: PageMedia?) {
        frameMedia.remove(port)
        if (media != null) frameMedia[port] = media
        val best = frameMedia.entries.lastOrNull { it.value.playing } ?: frameMedia.entries.lastOrNull()
        mediaPort = best?.key
        pageMedia = best?.value
    }

    /** Pagina chiusa, ricaricata o scaricata: niente più video. */
    internal fun clearMedia() {
        frameMedia.clear()
        mediaPort = null
        pageMedia = null
    }

    /** Comando per il video: al suo riquadro; se non si sa ancora quale, a tutti (risponde chi ha un video). */
    private fun sendMediaCommand(msg: JSONObject) {
        val p = mediaPort?.takeIf { it in zoomPorts }
        if (p != null) runCatching { p.postMessage(msg) } else zoomPorts.toList().forEach { runCatching { it.postMessage(msg) } }
    }

    /** Play/pausa del video della pagina (controller, tasto X). */
    fun playPause() = sendMediaCommand(JSONObject().put("playPause", true))

    /**
     * Ferma tutto quello che suona nella pagina. Due strade: la media session di Gecko (vale anche
     * senza lo script) e lo script in ogni riquadro (prende anche i video senza media session).
     * setActive(false) da solo non basta: Gecko lascia suonare l'audio delle schede inattive.
     */
    fun pauseMedia() {
        runCatching { geckoMedia?.pause() }
        val msg = JSONObject().put("pauseAll", true)
        zoomPorts.toList().forEach { runCatching { it.postMessage(msg) } }
    }

    /** Salto a [seconds] secondi dall'inizio del video della pagina (barra di avanzamento). */
    fun seekTo(seconds: Double) {
        sendMediaCommand(JSONObject().put("seekTo", seconds))
        pageMedia = pageMedia?.copy(position = seconds, at = android.os.SystemClock.elapsedRealtime())
    }

    /** Indietro/avanti di [seconds] secondi nel video della pagina (tasti multimediali del telefono). */
    fun seekBy(seconds: Int) = sendMediaCommand(JSONObject().put("seek", seconds))

    /** Volume del video della pagina (0..1; 0 = muto), dal menu volume del telefono. */
    fun setVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        sendMediaCommand(JSONObject().put("volume", v.toDouble()))
        pageMedia = pageMedia?.copy(volume = v)
    }

    fun sendZoom() {
        val msg = JSONObject().put("zoom", zoom.toDouble())
        zoomPorts.toList().forEach { runCatching { it.postMessage(msg) } }
    }
}

/** Schede di una finestra FireBrowser. */
class FireState(
    private val context: Context,
    private val controller: PresentationController,
    /** Navigazione privata: niente cronologia, cookie a parte, la finestra non si salva. */
    val private: Boolean = false,
    /** Finestra di una web app: niente schede né indirizzi, i link verso altri siti vanno in FireBrowser. */
    val webApp: WebApp? = null,
) {
    val tabs = mutableStateListOf<FireTab>()
    var active by mutableStateOf<FireTab?>(null)
    var blockedNotice by mutableStateOf<BlockedNotice?>(null)

    /** Area della pagina sul monitor (pixel della plancia): il pinch del touchpad la ingrandisce qui. */
    var pageBounds: androidx.compose.ui.geometry.Rect? = null
    private var nextId = 1

    // --- Cerca nella pagina ---
    var findOpen by mutableStateOf(false)
    var findQuery by mutableStateOf("")
    /** "3 di 12", "Nessun risultato" o vuoto. */
    var findStatus by mutableStateOf("")

    /** Finestra "Cancella dati di navigazione" aperta. */
    var clearDataOpen by mutableStateOf(false)

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val unloadTicker = object : Runnable {
        override fun run() {
            unloadIdleTabs()
            mainHandler.postDelayed(this, 60_000)
        }
    }

    init {
        mainHandler.postDelayed(unloadTicker, 60_000)
    }

    /**
     * Scheda mostrata ([on]) o nascosta. Mostrata: attiva subito, priorità alta.
     * Nascosta (un'altra scheda davanti o finestra ridotta a icona): resta attiva e va in pausa
     * solo dopo [PAUSE_AFTER_MS], e non mentre suona (musica, video in sottofondo).
     */
    fun updateActivity(tab: FireTab, on: Boolean) {
        tab.pendingPause?.let { pauseHandler.removeCallbacks(it) }
        tab.pendingPause = null
        if (tab.unloaded) return
        if (on) {
            tab.paused = false
            runCatching { tab.session.setActive(true) }
            // Priorità alta anche quando sul telefono c'è un'altra app (altrimenti Android può
            // chiudere il processo di Gecko e il video si blocca o crasha).
            runCatching { tab.session.setPriorityHint(GeckoSession.PRIORITY_HIGH) }
            return
        }
        val pause = object : Runnable {
            override fun run() {
                if (tab.pendingPause !== this) return
                // Anche se nel frattempo è passata in un'altra finestra: conta solo se è visibile.
                if (tab.visible || tab.unloaded) {
                    tab.pendingPause = null
                    return
                }
                if (tab.mediaPlaying) {
                    pauseHandler.postDelayed(this, PAUSE_AFTER_MS)
                    return
                }
                tab.pendingPause = null
                tab.paused = true
                runCatching { tab.session.setActive(false) }
                runCatching { tab.session.setPriorityHint(GeckoSession.PRIORITY_DEFAULT) }
            }
        }
        tab.pendingPause = pause
        pauseHandler.postDelayed(pause, PAUSE_AFTER_MS)
    }

    /** Le schede non viste da un po' (e mute) chiudono la sessione Gecko: meno memoria, meno chiusure da Android. */
    private fun unloadIdleTabs() {
        val now = android.os.SystemClock.elapsedRealtime()
        tabs.filter {
            !it.unloaded && !it.visible && !it.mediaPlaying && it.dialog == null &&
                now - it.lastSeenAt > UNLOAD_AFTER_MS
        }.forEach { unload(it) }
    }

    private fun unload(tab: FireTab) {
        if (tab.gameMode) tab.gamePad.releaseAll()
        runCatching { tab.session.close() }
        tab.zoomPorts.clear()
        tab.clearMedia()
        tab.fieldFocused = false
        tab.fullscreen = false
        tab.progress = 100
        tab.pendingPause?.let { pauseHandler.removeCallbacks(it) }
        tab.pendingPause = null
        tab.paused = false
        tab.unloaded = true
    }

    /** Riapre una scheda scaricata (o mai aperta dopo un riavvio) prima di mostrarla. */
    fun ensureLoaded(tab: FireTab) {
        tab.lastSeenAt = android.os.SystemClock.elapsedRealtime()
        if (!tab.unloaded) return
        tab.unloaded = false
        runCatching {
            if (!tab.session.isOpen) tab.session.open(runtime)
            val state = tab.sessionState?.let { runCatching { GeckoSession.SessionState.fromString(it) }.getOrNull() }
            if (state != null) tab.session.restoreState(state) else tab.session.loadUri(tab.url.ifBlank { HOME_URL })
        }.onFailure { Log.w(FIRE_TAG, "Scheda non riaperta", it) }
    }

    private val runtime get() = FireEngine.runtime(context)
    /** Finestra larga (TV, telefono in orizzontale): siti in versione desktop di serie. */
    private val wideScreen: Boolean get() = controller.areaWidthDp >= 720f

    /** Nuova scheda. [open] = false per i popup: la sessione la apre Gecko. */
    fun newTab(
        url: String?,
        open: Boolean = true,
        desktop: Boolean = wideScreen,
        /** Stato Gecko salvato: la scheda riparte con la sua cronologia e posizione. */
        restore: String? = null,
        /** true = la sessione si apre solo quando la scheda viene mostrata (ripristino, "apri in background"). */
        lazy: Boolean = false,
        /** false = la scheda nasce dietro, resta visibile quella attuale. */
        activate: Boolean = true,
    ): FireTab {
        val session = GeckoSession(sessionSettings(desktop))
        val tab = FireTab(nextId++, session).apply {
            desktopMode = desktop
            this.url = url.orEmpty()
            sessionState = restore
            unloaded = lazy
        }
        attachDelegates(tab)
        if (lazy) {
            tabs.add(tab)
            if (activate || active == null) active = tab
            controller.stateChanged()
            return tab
        }
        if (open) {
            session.open(runtime)
            val state = restore?.let { runCatching { GeckoSession.SessionState.fromString(it) }.getOrNull() }
            if (state != null) {
                session.restoreState(state)
            } else {
                session.loadUri(url?.takeIf { it.isNotBlank() } ?: HOME_URL)
            }
        }
        tabs.add(tab)
        if (activate || active == null) active = tab
        controller.stateChanged()
        return tab
    }

    fun close(tab: FireTab) {
        tab.dialog?.cancel()
        val index = tabs.indexOf(tab)
        tabs.remove(tab)
        runCatching { tab.session.close() }
        if (active === tab) active = tabs.getOrNull(index.coerceAtMost(tabs.lastIndex))
        controller.stateChanged()
    }

    /**
     * Toglie la scheda da questa finestra senza chiudere la sessione Gecko (va in un'altra finestra).
     * La vista di questa finestra passa subito a un'altra scheda e rilascia la sessione.
     */
    fun detach(tab: FireTab) {
        val index = tabs.indexOf(tab)
        if (index < 0) return
        tabs.remove(tab)
        if (active === tab) active = tabs.getOrNull(index.coerceAtMost(tabs.lastIndex))
        controller.stateChanged()
    }

    /** Accoglie una scheda staccata da un'altra finestra: i delegati ora parlano con questa. */
    fun adopt(tab: FireTab) {
        attachDelegates(tab)
        tabs.add(tab)
        active = tab
        controller.stateChanged()
    }

    /** Schede in JSON (indirizzo, versione desktop, zoom, stato Gecko) + scheda attiva. */
    fun toJson(): JSONObject {
        val arr = org.json.JSONArray()
        tabs.forEach { t ->
            val o = JSONObject()
                .put("url", t.url)
                .put("desktop", t.desktopMode)
                .put("zoom", t.zoom.toDouble())
            // Stati enormi (pagine con moduli giganti) non li salviamo: basta l'indirizzo.
            t.sessionState?.takeIf { it.length <= MAX_SAVED_SESSION_CHARS }?.let { o.put("state", it) }
            arr.put(o)
        }
        return JSONObject()
            .put("tabs", arr)
            .put("activeTab", active?.let { tabs.indexOf(it) } ?: 0)
    }

    /** Riapre le schede salvate con [toJson]. False se non c'era nulla da riaprire. */
    fun restoreTabs(o: JSONObject): Boolean {
        val arr = o.optJSONArray("tabs") ?: return false
        if (arr.length() == 0) return false
        for (j in 0 until arr.length()) {
            val to = arr.getJSONObject(j)
            val url = to.optString("url").ifBlank { HOME_URL }
            // Solo la scheda attiva si carica subito; le altre quando si aprono (avvio più veloce).
            val tab = newTab(
                url,
                open = true,
                desktop = to.optBoolean("desktop", true),
                restore = to.optString("state").takeIf { it.isNotBlank() },
                lazy = true,
            )
            val z = to.optDouble("zoom", 1.0).toFloat()
            if (z != 1f) tab.zoom = z
        }
        active = tabs.getOrNull(o.optInt("activeTab", 0).coerceIn(0, tabs.lastIndex))
        active?.let { ensureLoaded(it) }
        return true
    }

    fun closeAll() {
        mainHandler.removeCallbacks(unloadTicker)
        tabs.forEach { it.dialog?.cancel() }
        tabs.toList().forEach { runCatching { it.session.close() } }
        tabs.clear()
        active = null
    }

    /** Tasti − / + : passa al livello di zoom precedente o successivo (0 = torna al 100%). */
    fun zoomStep(tab: FireTab, direction: Int) {
        val current = tab.zoom
        val next = when {
            direction > 0 -> ZOOM_LEVELS.firstOrNull { it > current + 0.001f } ?: ZOOM_LEVELS.last()
            direction < 0 -> ZOOM_LEVELS.lastOrNull { it < current - 0.001f } ?: ZOOM_LEVELS.first()
            else -> 1f
        }
        tab.zoom = next
        DesktopSession.setSiteZoom(tab.host, next)
        tab.sendZoom()
    }

    fun setDesktopMode(tab: FireTab, desktop: Boolean) {
        tab.desktopMode = desktop
        tab.session.settings.userAgentMode =
            if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        tab.session.settings.viewportMode =
            if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        if (desktop && tab.host == "m.youtube.com") {
            tab.session.loadUri(desktopYouTubeUrl(tab.url))
        } else {
            tab.session.reload()
        }
    }

    /** Indietro: esce dallo schermo intero, poi torna indietro nella pagina. False = niente da fare. */
    fun handleBack(): Boolean {
        val tab = active ?: return false
        return when {
            tab.fullscreen -> {
                tab.session.exitFullScreen()
                true
            }
            tab.forcedFullscreen -> {
                tab.forcedFullscreen = false
                true
            }
            tab.canGoBack -> {
                tab.session.goBack()
                true
            }
            else -> false
        }
    }

    /** Mostra [make] sopra la pagina e risponde a Gecko quando l'utente sceglie (o la pagina la ritira). */
    private fun showPrompt(
        tab: FireTab,
        prompt: GeckoSession.PromptDelegate.BasePrompt,
        make: (GeckoResult<GeckoSession.PromptDelegate.PromptResponse>) -> FireDialog,
    ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
        val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
        tab.dialog?.cancel()
        val dialog = make(result)
        dialog.onFinished = { if (tab.dialog === dialog) tab.dialog = null }
        prompt.setDelegate(object : GeckoSession.PromptDelegate.PromptInstanceDelegate {
            override fun onPromptDismiss(prompt: GeckoSession.PromptDelegate.BasePrompt) {
                if (tab.dialog === dialog) tab.dialog = null
            }
        })
        tab.dialog = dialog
        // Una richiesta su una scheda nascosta: la portiamo davanti, altrimenti la pagina resta bloccata.
        if (active !== tab && tab in tabs) active = tab
        return result
    }

    /**
     * Permessi dei siti. Riproduzione automatica e archiviazione: sempre sì (è un browser da TV).
     * Contenuti protetti (Netflix & co.), posizione, cookie di terze parti, rete locale, notifiche,
     * fotocamera e microfono: si chiede all'utente; Gecko ricorda la risposta per il sito.
     */
    private fun permissionDelegate(tab: FireTab) = object : GeckoSession.PermissionDelegate {
        override fun onContentPermissionRequest(
            session: GeckoSession,
            perm: GeckoSession.PermissionDelegate.ContentPermission,
        ): GeckoResult<Int> {
            val allow = GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW
            val deny = GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY
            val host = runCatching { Uri.parse(perm.uri).host }.getOrNull() ?: perm.uri
            val question = when (perm.permission) {
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                GeckoSession.PermissionDelegate.PERMISSION_PERSISTENT_STORAGE -> return GeckoResult.fromValue(allow)
                GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS ->
                    "$host vuole riprodurre contenuti protetti (DRM), come fanno Netflix, Prime Video, Disney+."
                GeckoSession.PermissionDelegate.PERMISSION_GEOLOCATION -> "$host vuole sapere dove ti trovi."
                GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS ->
                    "${perm.thirdPartyOrigin ?: "Un servizio esterno"} vuole usare i suoi cookie su $host (es. accesso con un altro account)."
                GeckoSession.PermissionDelegate.PERMISSION_LOCAL_DEVICE_ACCESS,
                GeckoSession.PermissionDelegate.PERMISSION_LOCAL_NETWORK_ACCESS ->
                    "$host vuole collegarsi a dispositivi della tua rete locale."
                GeckoSession.PermissionDelegate.PERMISSION_DESKTOP_NOTIFICATION -> {
                    // Mini-app con il permesso "notifiche" approvato all'installazione: niente domanda.
                    if (MiniAppBridge.hasPermission(perm.uri, MiniAppBridge.PERM_NOTIFICATIONS)) {
                        return GeckoResult.fromValue(allow)
                    }
                    "$host vuole mandarti notifiche (sul monitor e sul telefono, finché il sito resta aperto)."
                }
                // Realtà virtuale: non disponibile.
                else -> return GeckoResult.fromValue(deny)
            }
            val result = GeckoResult<Int>()
            askUser(tab, "Permesso del sito", question) { result.complete(if (it) allow else deny) }
            return result
        }

        override fun onMediaPermissionRequest(
            session: GeckoSession,
            uri: String,
            video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
            audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
            callback: GeckoSession.PermissionDelegate.MediaCallback,
        ) {
            val host = runCatching { Uri.parse(uri).host }.getOrNull() ?: uri
            val cam = video?.firstOrNull { it.source == GeckoSession.PermissionDelegate.MediaSource.SOURCE_CAMERA }
                ?: video?.firstOrNull()
            val mic = audio?.firstOrNull()
            val what = listOfNotNull(cam?.let { "la fotocamera" }, mic?.let { "il microfono" }).joinToString(" e ")
            if (what.isEmpty()) {
                callback.reject()
                return
            }
            askUser(tab, "Fotocamera / microfono", "$host vuole usare $what del telefono.") {
                if (it) callback.grant(cam, mic) else callback.reject()
            }
        }

        // Fotocamera, microfono, posizione: serve anche il permesso Android, chiesto sul telefono.
        override fun onAndroidPermissionsRequest(
            session: GeckoSession,
            permissions: Array<out String>?,
            callback: GeckoSession.PermissionDelegate.Callback,
        ) {
            PermissionRequestActivity.request(context, permissions.orEmpty().toList()) { granted ->
                if (granted) callback.grant() else callback.reject()
            }
        }
    }

    /** Domanda Sì/No sopra la pagina (permessi). */
    private fun askUser(tab: FireTab, title: String, message: String, onAnswer: (Boolean) -> Unit) {
        tab.dialog?.cancel()
        val dialog = PermissionDialog(title, message, onAnswer)
        dialog.onFinished = { if (tab.dialog === dialog) tab.dialog = null }
        tab.dialog = dialog
        if (active !== tab && tab in tabs) active = tab
    }

    // --- Cerca nella pagina (Gecko evidenzia tutte le occorrenze) ---

    fun openFind() {
        findOpen = true
        findStatus = ""
        active?.let { controller.requestKeyboard(FindTarget(this, it)) }
    }

    fun closeFind() {
        findOpen = false
        findQuery = ""
        findStatus = ""
        active?.let { runCatching { it.session.finder.clear() } }
    }

    /** [query] null = occorrenza successiva/precedente della ricerca attuale. */
    fun find(query: String?, backwards: Boolean = false) {
        val tab = active ?: return
        if (query != null) findQuery = query
        if (findQuery.isEmpty()) {
            findStatus = ""
            runCatching { tab.session.finder.clear() }
            return
        }
        val finder = tab.session.finder
        finder.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL
        val flags = if (backwards) GeckoSession.FINDER_FIND_BACKWARDS else GeckoSession.FINDER_FIND_FORWARD
        finder.find(query ?: findQuery, flags).accept({ r ->
            if (r == null) return@accept
            findStatus = when {
                !r.found -> "Nessun risultato"
                r.total > 0 -> "${r.current} di ${r.total}"
                else -> "Trovato"
            }
        }, { findStatus = "" })
    }

    // --- Menu del tasto destro ---

    /** Apre [url] in una nuova scheda: dietro ([show] false, si carica solo quando la si apre) o davanti. */
    fun openInNewTab(url: String, show: Boolean) {
        newTab(url, desktop = active?.desktopMode ?: wideScreen, lazy = !show, activate = show)
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(android.content.ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(android.content.ClipData.newPlainText("link", text))
        android.widget.Toast.makeText(context, "Copiato", android.widget.Toast.LENGTH_SHORT).show()
    }

    /** Salva un'immagine o un file indicato dal menu del tasto destro. */
    fun saveUrl(url: String) {
        FireDownloads.fetch(context, url, referrer = active?.url, private = private)
    }

    /** Cancella i dati di navigazione scelti. */
    fun clearData(history: Boolean, cookies: Boolean, cache: Boolean, permissions: Boolean) {
        var flags = 0L
        if (cookies) {
            flags = flags or org.mozilla.geckoview.StorageController.ClearFlags.COOKIES or
                org.mozilla.geckoview.StorageController.ClearFlags.DOM_STORAGES or
                org.mozilla.geckoview.StorageController.ClearFlags.AUTH_SESSIONS
        }
        if (cache) flags = flags or org.mozilla.geckoview.StorageController.ClearFlags.ALL_CACHES
        if (permissions) flags = flags or org.mozilla.geckoview.StorageController.ClearFlags.SITE_SETTINGS
        if (history) DesktopSession.clearHistory()
        if (cache) FireIcons.clear(context)
        val done = { android.widget.Toast.makeText(context, "Dati di navigazione cancellati", android.widget.Toast.LENGTH_SHORT).show() }
        if (flags == 0L) {
            done()
            return
        }
        runtime.storageController.clearData(flags).accept({ done() }, { Log.w(FIRE_TAG, "Pulizia dati fallita", it) })
    }

    /** Pagina d'errore (data URI) con il motivo, Riprova, Apri senza HTTPS e Indietro. */
    private fun errorPage(uri: String?, error: WebRequestError): String {
        val url = uri.orEmpty()
        val host = runCatching { Uri.parse(url).host }.getOrNull() ?: url
        val reason = when (error.code) {
            WebRequestError.ERROR_UNKNOWN_HOST -> "Il sito $host non esiste o non è raggiungibile (indirizzo sconosciuto)."
            WebRequestError.ERROR_CONNECTION_REFUSED -> "Il sito $host ha rifiutato la connessione."
            WebRequestError.ERROR_NET_TIMEOUT -> "Il sito $host non risponde (tempo scaduto)."
            WebRequestError.ERROR_NET_RESET, WebRequestError.ERROR_NET_INTERRUPT -> "La connessione con $host si è interrotta."
            WebRequestError.ERROR_OFFLINE -> "Nessuna connessione a Internet."
            WebRequestError.ERROR_SECURITY_SSL, WebRequestError.ERROR_SECURITY_BAD_CERT, WebRequestError.ERROR_BAD_HSTS_CERT ->
                "La connessione sicura con $host non è riuscita: il sito potrebbe non supportare HTTPS o avere un certificato non valido."
            WebRequestError.ERROR_HTTPS_ONLY -> "Il sito $host non offre una connessione sicura (HTTPS)."
            WebRequestError.ERROR_REDIRECT_LOOP -> "Il sito $host rimanda all'infinito su sé stesso."
            WebRequestError.ERROR_UNKNOWN_PROTOCOL -> "Questo tipo di collegamento non si può aprire nel browser."
            WebRequestError.ERROR_MALFORMED_URI -> "L'indirizzo non è valido."
            WebRequestError.ERROR_CONTENT_CRASHED -> "La pagina si è bloccata."
            WebRequestError.ERROR_SAFEBROWSING_MALWARE_URI, WebRequestError.ERROR_SAFEBROWSING_PHISHING_URI,
            WebRequestError.ERROR_SAFEBROWSING_HARMFUL_URI, WebRequestError.ERROR_SAFEBROWSING_UNWANTED_URI ->
                "Il sito $host è segnalato come pericoloso."
            else -> "Non è stato possibile aprire $host (errore ${error.code})."
        }
        fun esc(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        val http = if (url.startsWith("https://")) "http://" + url.removePrefix("https://") else null
        val buttons = buildString {
            append("<a class=b href=\"").append(esc(url)).append("\">Riprova</a>")
            if (http != null) append("<a class=b href=\"").append(esc(http)).append("\">Apri senza HTTPS</a>")
            append("<a class=b2 href=\"javascript:history.back()\">Torna indietro</a>")
        }
        val html = """<!doctype html><html lang=it><head><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1"><title>Pagina non disponibile</title>
<style>body{background:#1b1d22;color:#e6e8ec;font-family:sans-serif;display:flex;align-items:center;justify-content:center;min-height:90vh;margin:0}
.c{max-width:640px;padding:32px}h1{font-size:26px;margin:0 0 12px}p{color:#b0b4bc;line-height:1.5}.u{color:#6b7180;font-size:13px;word-break:break-all}
a{display:inline-block;margin:16px 12px 0 0;padding:12px 20px;border-radius:10px;text-decoration:none;font-weight:bold}
.b{background:#3d7be0;color:#fff}.b2{background:#2e3138;color:#d5d8de}</style></head>
<body><div class=c><h1>Impossibile aprire la pagina</h1><p>${esc(reason)}</p><p class=u>${esc(url)}</p>$buttons</div></body></html>"""
        return "data:text/html;charset=utf-8;base64," +
            android.util.Base64.encodeToString(html.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
    }

    /** Pagina visibile rimasta senza disegno: la risveglia o (con [reattach]) la ricollega alla vista. */
    private fun repaint(tab: FireTab, reattach: Boolean) {
        if (tab.painted || !tab.visible || tab.unloaded || tab !in tabs) return
        Log.w(FIRE_TAG, "Pagina ancora grigia, ${if (reattach) "ricollego la vista" else "la risveglio"}: ${tab.url}")
        if (reattach) {
            tab.viewRevision++
        } else {
            runCatching {
                tab.session.setActive(false)
                tab.session.setActive(true)
            }
        }
    }

    /** Riapre la scheda dopo onCrash/onKill: stato salvato (cronologia, posizione) o indirizzo. */
    private fun recover(tab: FireTab) {
        if (tab !in tabs) return
        // Sessione riaperta: attiva; se è nascosta la pausa si riprogramma da capo.
        tab.paused = false
        tab.fullscreen = false
        tab.fieldFocused = false
        tab.zoomPorts.clear()
        tab.clearMedia()
        val now = android.os.SystemClock.elapsedRealtime()
        tab.crashTimes.removeAll { now - it > 60_000 }
        tab.crashTimes.add(now)
        val tooMany = tab.crashTimes.size > 3
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (tab !in tabs) return@post
            runCatching {
                if (!tab.session.isOpen) tab.session.open(runtime)
                val state = tab.sessionState?.let { runCatching { GeckoSession.SessionState.fromString(it) }.getOrNull() }
                when {
                    tooMany -> tab.session.loadUri(crashedPage(tab.url))
                    state != null -> tab.session.restoreState(state)
                    else -> tab.session.loadUri(tab.url.ifBlank { HOME_URL })
                }
                tab.recoveries++
            }.onFailure { Log.w(FIRE_TAG, "Scheda non riaperta", it) }
        }
    }

    private fun crashedPage(url: String): String {
        fun esc(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        val html = """<!doctype html><html lang=it><head><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1"><title>La pagina si è bloccata</title>
<style>body{background:#1b1d22;color:#e6e8ec;font-family:sans-serif;display:flex;align-items:center;justify-content:center;min-height:90vh;margin:0}
.c{max-width:640px;padding:32px}p{color:#b0b4bc;line-height:1.5}a{display:inline-block;margin-top:16px;padding:12px 20px;border-radius:10px;background:#3d7be0;color:#fff;text-decoration:none;font-weight:bold}</style></head>
<body><div class=c><h1>La pagina si è bloccata più volte</h1><p>Il sito si è chiuso ripetutamente in poco tempo, quindi non lo riapriamo da soli.</p>
<p style="color:#6b7180;font-size:13px;word-break:break-all">${esc(url)}</p><a href="${esc(url)}">Riprova</a></div></body></html>"""
        return "data:text/html;charset=utf-8;base64," +
            android.util.Base64.encodeToString(html.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
    }

    private fun sessionSettings(desktop: Boolean) = GeckoSessionSettings.Builder()
        .usePrivateMode(private)
        .userAgentMode(if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
        .viewportMode(if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
        .build()

    private fun attachDelegates(tab: FireTab) {
        val session = tab.session
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                val newUrl = url.orEmpty()
                // Ogni sessione nuova passa per about:blank prima della pagina vera (scheda nuova,
                // popup, ripristino): teniamo l'indirizzo che sta per aprirsi invece di mostrarlo.
                if (newUrl == BLANK_URL && tab.url.isNotBlank() && tab.url != BLANK_URL) return
                tab.url = newUrl
                tab.contextMenu = null
                if (findOpen && tab === active) closeFind()
                if (tab.url.startsWith("http")) {
                    if (!private && webApp == null) DesktopSession.lastBrowserUrl = tab.url
                    FireIcons.request(context, tab.url, private)
                }
                controller.stateChanged()
                // Lo zoom si ricorda per sito, come in Firefox.
                val zoom = DesktopSession.siteZoom(tab.host)
                if (zoom != tab.zoom) {
                    tab.zoom = zoom
                    tab.sendZoom()
                }
                // Anche la modalità gioco si ricorda per sito.
                tab.setGameMode(DesktopSession.siteGameMode(tab.host), remember = false)
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                tab.canGoBack = canGoBack
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                tab.canGoForward = canGoForward
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest,
            ): GeckoResult<AllowOrDeny>? {
                // In modalità desktop evitiamo il sito mobile di YouTube (che resta a layout telefono).
                // Chiediamo a YouTube il sito desktop in modo permanente (app=desktop); se continua a
                // rimandarci al mobile non insistiamo: prima andava in ciclo infinito e la pagina non si apriva.
                if (tab.desktopMode && runCatching { Uri.parse(request.uri).host }.getOrNull() == "m.youtube.com") {
                    val now = android.os.SystemClock.elapsedRealtime()
                    tab.youtubeRewrites = if (now - tab.lastYoutubeRewrite < 5_000) tab.youtubeRewrites + 1 else 0
                    tab.lastYoutubeRewrite = now
                    if (tab.youtubeRewrites < 2) {
                        Log.d(FIRE_TAG, "YouTube mobile → desktop: ${request.uri}")
                        session.loadUri(desktopYouTubeUrl(request.uri))
                        return GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                    Log.w(FIRE_TAG, "YouTube insiste sul sito mobile: lo lascio aprire (niente ciclo)")
                    return null
                }
                // Web app: un link cliccato verso un altro sito si apre in FireBrowser
                // (i redirect, es. l'accesso con Google, restano nell'app).
                val app = webApp
                if (app != null && request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_CURRENT &&
                    request.hasUserGesture && !request.isRedirect && request.uri.startsWith("http") &&
                    !WebApps.inScope(app, request.uri)
                ) {
                    controller.openInBrowser(request.uri)
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                return null
            }

            // Link "apri in nuova finestra" e popup consentiti: nuova scheda.
            // Nelle web app: una finestra di FireBrowser (le web app non hanno schede).
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> =
                GeckoResult.fromValue(
                    if (webApp != null) controller.newBrowserSession(uri) else newTab(uri, open = false).session,
                )

            // Pagina non raggiungibile (es. link di Google a un sito senza HTTPS): senza una pagina
            // d'errore Gecko resterebbe sulla pagina precedente e sembrerebbe che il link non si apra.
            override fun onLoadError(
                session: GeckoSession,
                uri: String?,
                error: WebRequestError,
            ): GeckoResult<String> {
                Log.w(FIRE_TAG, "Errore di caricamento ${error.category}/${error.code}: $uri")
                return GeckoResult.fromValue(errorPage(uri, error))
            }
        }
        // Gecko ci passa lo stato completo della scheda a ogni cambiamento: lo teniamo per il salvataggio.
        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (url != BLANK_URL) {
                    tab.progress = 5
                    // Pagina nuova: il manifest (se c'è) arriva di nuovo dopo il caricamento.
                    tab.manifest = null
                    // E il controller virtuale riparte da zero (la pagina nuova non lo conosce).
                    tab.pagePollsGamepad = false
                    if (tab.gameMode) tab.gamePad.releaseAll()
                }
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                if (tab.progress < 100) tab.progress = progress.coerceIn(5, 100)
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                tab.progress = 100
            }

            override fun onSessionStateChange(session: GeckoSession, sessionState: GeckoSession.SessionState) {
                tab.sessionState = sessionState.toString()
                controller.stateChanged()
            }
        }
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                tab.title = title.orEmpty()
                if (!private) DesktopSession.setHistoryTitle(tab.url, tab.title)
            }

            // Il sito ha un manifest da web app: lo teniamo per "Crea web app" (nome, icone grandi).
            override fun onWebAppManifest(session: GeckoSession, manifest: JSONObject) {
                tab.manifest = manifest
            }

            override fun onFirstComposite(session: GeckoSession) {
                tab.painted = true
            }

            // Gecko ha perso il disegno della pagina (processo grafico chiuso da Android, es. quando
            // sul telefono si apre la Fotocamera). Di solito ridisegna da solo; se non lo fa la
            // finestra resta grigia: allora la risvegliamo e, se non basta, la ricolleghiamo alla vista.
            override fun onPaintStatusReset(session: GeckoSession) {
                Log.w(FIRE_TAG, "Disegno della pagina azzerato: ${tab.url}")
                tab.painted = false
                mainHandler.postDelayed({ repaint(tab, reattach = false) }, 1_500)
                mainHandler.postDelayed({ repaint(tab, reattach = true) }, 3_500)
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                tab.fullscreen = fullScreen
            }

            override fun onCloseRequest(session: GeckoSession) {
                close(tab)
            }

            // Il processo della pagina è crashato o Android l'ha chiuso (es. telefono su un'altra app):
            // la sessione è chiusa, la riapriamo dove era invece di lasciare la finestra vuota.
            override fun onCrash(session: GeckoSession) {
                Log.w(FIRE_TAG, "Processo della pagina crashato: ${tab.url}")
                recover(tab)
            }

            override fun onKill(session: GeckoSession) {
                Log.w(FIRE_TAG, "Processo della pagina chiuso dal sistema: ${tab.url}")
                recover(tab)
            }

            // Tasto destro (pressione lunga) su link, immagini, video.
            override fun onContextMenu(
                session: GeckoSession,
                screenX: Int,
                screenY: Int,
                element: GeckoSession.ContentDelegate.ContextElement,
            ) {
                val useful = element.linkUri != null || element.srcUri != null
                tab.contextMenu = if (useful) element else null
            }

            // File da scaricare (PDF, zip, apk…): va nella cartella Download.
            override fun onExternalResponse(session: GeckoSession, response: org.mozilla.geckoview.WebResponse) {
                FireDownloads.save(context, response)
            }
        }
        // Popup: bloccati di serie, consentiti per i siti scelti dall'utente.
        session.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onPopupPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.PopupPrompt,
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val host = runCatching { Uri.parse(tab.url).host }.getOrNull()
                val allowed = DesktopSession.isPopupAllowed(host)
                if (!allowed) blockedNotice = BlockedNotice(host, redirect = false)
                return GeckoResult.fromValue(prompt.confirm(if (allowed) AllowOrDeny.ALLOW else AllowOrDeny.DENY))
            }

            // Senza queste Gecko chiude subito la richiesta: menu a tendina, conferme, caricamento file…
            // non funzionerebbero. Le mostriamo noi sopra la pagina, comandabili col cursore.
            override fun onChoicePrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.ChoicePrompt) =
                showPrompt(tab, prompt) { ChoiceDialog(prompt, it) }

            override fun onAlertPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.AlertPrompt) =
                showPrompt(tab, prompt) { AlertDialog(prompt, it) }

            override fun onButtonPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.ButtonPrompt) =
                showPrompt(tab, prompt) { ConfirmDialog(prompt, it) }

            override fun onTextPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.TextPrompt) =
                showPrompt(tab, prompt) { TextDialog(prompt, it) }

            override fun onAuthPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.AuthPrompt) =
                showPrompt(tab, prompt) { AuthDialog(prompt, it) }

            override fun onFilePrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.FilePrompt) =
                showPrompt(tab, prompt) { FileDialog(context, prompt, it) }

            override fun onDateTimePrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.DateTimePrompt) =
                showPrompt(tab, prompt) { DateTimeDialog(prompt, it) }

            override fun onColorPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.ColorPrompt) =
                showPrompt(tab, prompt) { ColorDialog(prompt, it) }

            override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.BeforeUnloadPrompt) =
                showPrompt(tab, prompt) { r ->
                    PageQuestionDialog("Lasciare la pagina?", "Le modifiche non salvate potrebbero andare perse.", "Esci", "Resta", prompt, r) {
                        prompt.confirm(if (it) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
                    }
                }

            override fun onRepostConfirmPrompt(session: GeckoSession, prompt: GeckoSession.PromptDelegate.RepostConfirmPrompt) =
                showPrompt(tab, prompt) { r ->
                    PageQuestionDialog("Inviare di nuovo i dati?", "La pagina reinvierà i dati del modulo (es. un ordine o un pagamento).", "Reinvia", "Annulla", prompt, r) {
                        prompt.confirm(if (it) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
                    }
                }
        }
        session.permissionDelegate = permissionDelegate(tab)
        // Pagina che suona: non la scarichiamo dalla memoria anche se non è visibile.
        session.mediaSessionDelegate = object : org.mozilla.geckoview.MediaSession.Delegate {
            override fun onPlay(session: GeckoSession, mediaSession: org.mozilla.geckoview.MediaSession) {
                tab.mediaPlaying = true
                tab.geckoMedia = mediaSession
            }

            override fun onPause(session: GeckoSession, mediaSession: org.mozilla.geckoview.MediaSession) {
                tab.mediaPlaying = false
            }

            override fun onStop(session: GeckoSession, mediaSession: org.mozilla.geckoview.MediaSession) {
                tab.mediaPlaying = false
            }

            override fun onDeactivated(session: GeckoSession, mediaSession: org.mozilla.geckoview.MediaSession) {
                tab.mediaPlaying = false
            }
        }
        // Cronologia: le pagine visitate (non i redirect né i frame interni).
        session.historyDelegate = object : GeckoSession.HistoryDelegate {
            override fun onVisited(
                session: GeckoSession,
                url: String,
                lastVisitedURL: String?,
                flags: Int,
            ): GeckoResult<Boolean>? {
                val topLevel = flags and GeckoSession.HistoryDelegate.VISIT_TOP_LEVEL != 0
                val redirect = flags and (
                    GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE or
                        GeckoSession.HistoryDelegate.VISIT_REDIRECT_SOURCE_PERMANENT or
                        GeckoSession.HistoryDelegate.VISIT_UNRECOVERABLE_ERROR
                    ) != 0
                if (!topLevel || redirect || private) return GeckoResult.fromValue(false)
                DesktopSession.addHistory(url, if (url == tab.url) tab.title else "")
                return GeckoResult.fromValue(true)
            }
        }
        // Zoom: lo script nella pagina si collega e riceve il livello della scheda.
        FireEngine.whenZoomReady { ext ->
            runCatching {
                session.webExtensionController.setMessageDelegate(
                    ext,
                    object : WebExtension.MessageDelegate {
                        override fun onConnect(port: WebExtension.Port) {
                            tab.zoomPorts.add(port)
                            port.setDelegate(object : WebExtension.PortDelegate {
                                override fun onDisconnect(port: WebExtension.Port) {
                                    tab.zoomPorts.remove(port)
                                    // Pagina chiusa o cambiata col mouse bloccato: torna il cursore.
                                    PagePointerLock.current?.takeIf { it.port === port }?.release(tellPage = false)
                                    // Riquadro o pagina chiusi: il suo video non c'è più.
                                    tab.updateFrameMedia(port, null)
                                }

                                // La pagina ci dice qual è la sua icona, o che sta cercando un controller.
                                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                                    val msg = message as? JSONObject ?: return
                                    if (msg.has("media")) {
                                        // Ogni riquadro (anche un player incorporato) manda il suo; il titolo
                                        // vuoto (iframe) diventa quello della scheda.
                                        val m = msg.optJSONObject("media")
                                        tab.updateFrameMedia(port, m?.let {
                                            PageMedia(
                                                playing = it.optBoolean("playing"),
                                                position = it.optDouble("pos", 0.0),
                                                duration = it.optDouble("dur", 0.0),
                                                title = it.optString("title"),
                                                at = android.os.SystemClock.elapsedRealtime(),
                                                volume = it.optDouble("vol", 1.0).toFloat().coerceIn(0f, 1f),
                                            )
                                        })
                                    }
                                    val icon = msg.optString("icon")
                                    if (icon.startsWith("http")) FireIcons.fromPage(context, tab.host, icon, private)
                                    // Il gioco blocca (o sblocca) il mouse: requestPointerLock / exitPointerLock.
                                    if (msg.has("pointerLock")) {
                                        if (msg.optBoolean("pointerLock")) lockPointer(tab, port)
                                        else PagePointerLock.current?.takeIf { it.port === port }?.release(tellPage = false)
                                    }
                                    if (msg.optBoolean("gamepadPolled") && !tab.pagePollsGamepad) {
                                        tab.pagePollsGamepad = true
                                        if (tab.gameMode) tab.gamePad.sendGamepad()
                                    }
                                }
                            })
                            if (tab.zoom != 1f) {
                                runCatching { port.postMessage(JSONObject().put("zoom", tab.zoom.toDouble())) }
                            }
                        }
                    },
                    ZOOM_APP,
                )
            }.onFailure { Log.w(FIRE_TAG, "Zoom non collegato", it) }
        }
        applyInputMode(tab)
    }

    /** true se [tab] è la scheda visibile della finestra in primo piano sul monitor. */
    internal fun isFrontTab(tab: FireTab): Boolean =
        !controller.touchMode && active === tab && controller.topWindow?.state === this

    /** La pagina chiede di bloccare il mouse: solo la scheda in primo piano sul monitor. */
    private fun lockPointer(tab: FireTab, port: WebExtension.Port) {
        if (!isFrontTab(tab)) {
            runCatching { port.postMessage(JSONObject().put("unlock", true)) }
            return
        }
        PagePointerLock.current?.takeIf { it.port !== port }?.release(tellPage = true)
        DesktopSession.cursor.pointerLock = PagePointerLock(port) { isFrontTab(tab) }
    }

    /**
     * Sulla TV la tastiera è quella del telefono (pannello del trackpad).
     * Con "Lancia su telefono" resta la tastiera normale di Android (delegato predefinito di Gecko).
     * Si richiama quando la stessa plancia passa dal telefono al monitor e viceversa.
     */
    fun applyInputMode() = tabs.forEach { applyInputMode(it) }

    private fun applyInputMode(tab: FireTab) {
        val session = tab.session
        if (controller.touchMode) {
            session.textInput.setDelegate(null)
        } else {
            session.textInput.setDelegate(object : GeckoSession.TextInputDelegate {
                override fun showSoftInput(session: GeckoSession) {
                    tab.fieldFocused = true
                    // La connessione nuova serve solo quando cambia campo (restartInput FOCUS).
                    controller.requestKeyboard(tab.fieldTarget)
                }

                // Il campo ha perso il focus (ricerca inviata, clic altrove): via la tastiera.
                override fun hideSoftInput(session: GeckoSession) {
                    DesktopSession.keyboardDismiss++
                }

                override fun restartInput(session: GeckoSession, reason: Int) {
                    when (reason) {
                        GeckoSession.TextInputDelegate.RESTART_REASON_FOCUS -> {
                            tab.fieldFocused = true
                            tab.inputRevision++
                            tab.fieldCaret = -1
                        }
                        GeckoSession.TextInputDelegate.RESTART_REASON_BLUR -> tab.fieldFocused = false
                    }
                }

                // Cursore spostato (scrittura, clic, frecce, completamento della pagina): serve alla
                // tastiera PC per capire se le lettere che ricorda sono ancora quelle prima del cursore.
                override fun updateSelection(
                    session: GeckoSession,
                    selStart: Int,
                    selEnd: Int,
                    compositionStart: Int,
                    compositionEnd: Int,
                ) {
                    tab.fieldCaret = if (selStart == selEnd && selStart >= 0) selStart else -2
                }
            })
        }
    }
}

/**
 * Mouse bloccato da una pagina (Pointer Lock dei giochi): spostamenti, tasti e rotella vanno al riquadro
 * che l'ha chiesto (anche un iframe, es. i giochi su itch.io), dove lo script dell'estensione li
 * trasforma in eventi del mouse. Se la scheda non è più quella in primo piano il blocco si toglie da solo.
 */
internal class PagePointerLock(
    val port: WebExtension.Port,
    private val stillFront: () -> Boolean,
) : it.brm4t.desktopmode.desktop.PointerLockTarget {
    /** Parti di pixel avanzate: i giochi si aspettano movementX/Y interi. */
    private var restX = 0f
    private var restY = 0f

    private fun send(o: JSONObject) {
        if (!stillFront()) return release(tellPage = true)
        runCatching { port.postMessage(o) }
    }

    override fun move(dx: Float, dy: Float) {
        restX += dx
        restY += dy
        val ix = restX.toInt()
        val iy = restY.toInt()
        if (ix == 0 && iy == 0) return
        restX -= ix
        restY -= iy
        send(JSONObject().put("pm", org.json.JSONArray().put(ix).put(iy)))
    }

    override fun button(button: Int, down: Boolean) =
        send(JSONObject().put("pb", button).put("down", down))

    override fun click() {
        button(0, true)
        button(0, false)
    }

    override fun rightClick() {
        button(2, true)
        button(2, false)
    }

    override fun press() = button(0, true)
    override fun release() = button(0, false)

    // Rotella: dy < 0 = verso il basso; nella pagina deltaY > 0 = verso il basso.
    override fun scroll(dx: Float, dy: Float) =
        send(JSONObject().put("pw", org.json.JSONArray().put(-dx.toDouble()).put(-dy.toDouble())))

    /** Toglie il blocco: torna il cursore; [tellPage] = avvisa la pagina (pointerlockchange). */
    fun release(tellPage: Boolean) {
        if (DesktopSession.cursor.pointerLock === this) DesktopSession.cursor.pointerLock = null
        if (tellPage) runCatching { port.postMessage(JSONObject().put("unlock", true)) }
    }

    companion object {
        val current: PagePointerLock? get() = DesktopSession.cursor.pointerLock as? PagePointerLock

        /** Esc, Alt+Tab, finestra chiusa o ridotta: sblocca il mouse. true = era bloccato. */
        fun releaseCurrent(): Boolean {
            val c = current ?: return false
            c.release(tellPage = true)
            return true
        }
    }
}

/** Campo di testo della pagina in Gecko, scritto dal telefono tramite la sua InputConnection. */
internal class GeckoFieldTarget(private val tab: FireTab) : TextTarget {
    private val session: GeckoSession get() = tab.session

    /** Tipo del campo della pagina (password, email…), saputo da Gecko quando dà la connessione. */
    private var fieldInputType = 0

    private fun connection(): InputConnection? {
        val info = EditorInfo()
        return session.textInput.onCreateInputConnection(info).also { fieldInputType = info.inputType }
    }

    // Niente suggerimenti (né parole imparate) nei campi password, email e indirizzi.
    override val wordSuggestions: Boolean
        get() {
            currentConnection()
            return WordSuggestions.inputTypeAllows(fieldInputType)
        }

    // Il testo non lo leggiamo (la tastiera scrive lettera per lettera): chiederlo a Gecko dal
    // thread principale apriva connessioni nuove e confondeva il campo.
    override val text: String get() = ""

    override val caret: Int get() = tab.fieldCaret

    override fun setText(text: String): Boolean {
        val ic = currentConnection() ?: return false
        ic.beginBatchEdit()
        ic.performContextMenuAction(android.R.id.selectAll)
        ic.commitText(text, 1)
        ic.endBatchEdit()
        return true
    }

    override fun submit(): Boolean {
        val ic = currentConnection() ?: return false
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        return true
    }

    override val closeOnSubmit: Boolean get() = true

    // --- Tastiera diretta: ogni tasto va nel campo della pagina, nell'ordine giusto ---
    // Mantiene la connessione finché non cambia revisione dell'input; se era null o scaduta la ricrea.
    private var cachedIc: InputConnection? = null
    private var cachedRev: Int = -1

    private fun currentConnection(): InputConnection? {
        if (cachedIc == null || cachedRev != tab.inputRevision) {
            cachedIc = connection()
            cachedRev = tab.inputRevision
        }
        return cachedIc
    }

    private fun onGecko(block: (InputConnection) -> Unit) {
        val c = currentConnection() ?: return
        val h = c.handler
        if (h != null) h.post { block(c) } else block(c)
    }

    private fun key(c: InputConnection, code: Int) {
        c.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        c.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    override fun typeText(s: String) = onGecko { it.commitText(s, 1) }

    override fun backspace() = onGecko { key(it, KeyEvent.KEYCODE_DEL) }

    // Invio lo gestisce la pagina (cerca, invia il modulo o va a capo in un'area di testo);
    // la tastiera si chiude da sola quando la pagina toglie il focus dal campo.
    override fun enter(): Boolean {
        onGecko { key(it, KeyEvent.KEYCODE_ENTER) }
        return false
    }

    override val closedByField: Boolean get() = true

    // --- Copia / incolla: li fa Gecko sulla selezione del campo ---
    override val hasCursor: Boolean get() = true

    override fun copy(cut: Boolean): String? {
        onGecko { it.performContextMenuAction(if (cut) android.R.id.cut else android.R.id.copy) }
        return null
    }

    override fun paste(s: String) = onGecko { it.commitText(s, 1) }

    override fun selectAll() = onGecko { it.performContextMenuAction(android.R.id.selectAll) }

    override fun clearAll() = onGecko {
        it.performContextMenuAction(android.R.id.selectAll)
        key(it, KeyEvent.KEYCODE_DEL)
    }

    override fun moveCursor(forward: Boolean) = onGecko {
        key(it, if (forward) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
    }

    // Tastiera fisica: il tasto va alla pagina intero (giù e su, con Shift/Ctrl/Alt), così
    // funzionano Invio, Shift+Invio, Tab, frecce e scorciatoie come su un PC. Passa dalla stessa
    // coda delle lettere, quindi resta nell'ordine giusto rispetto al testo appena scritto.
    override fun hardwareKey(event: KeyEvent): Boolean {
        if (currentConnection() == null) return false
        val copy = KeyEvent(event)
        onGecko { it.sendKeyEvent(copy) }
        return true
    }
}

/** Barra indirizzi di FireBrowser. */
internal class FireUrlTarget(private val tab: FireTab) : TextTarget {
    // Si parte dall'indirizzo attuale (come nel Blocco note): si può continuare o cancellare.
    init {
        if (tab.fieldFocused) tab.blurField()
        tab.fieldFocused = false
        tab.editingUrl = tab.editingUrl ?: tab.url
        tab.urlTarget = this
    }

    /**
     * Ogni clic sulla barra crea un target nuovo e solo DOPO il vecchio viene chiuso: senza questo
     * controllo il vecchio azzerava la modifica appena ripresa dal nuovo (niente cursore, e la prima
     * lettera sostituiva tutto l'indirizzo).
     */
    private val current: Boolean get() = tab.urlTarget === this

    override val fullEditor: Boolean get() = true
    override val text: String get() = tab.editingUrl.orEmpty()

    /** true mentre la barra indirizzi è in modifica (bordo azzurro). */
    val isEditing: Boolean get() = tab.editingUrl != null

    override fun setText(text: String): Boolean {
        tab.editingUrl = text
        return true
    }

    override fun setSelection(start: Int, end: Int) {
        tab.editingSelection = start to end
    }

    override fun onKeyboardClosed() {
        if (!current) return
        tab.urlTarget = null
        tab.editingUrl = null
        tab.editingSelection = 0 to 0
    }

    override fun submit(): Boolean {
        val input = text.trim()
        if (current) tab.urlTarget = null
        tab.editingUrl = null
        tab.editingSelection = 0 to 0
        if (input.isEmpty()) return false
        tab.session.loadUri(urlFromInput(input))
        return true
    }

    override val closeOnSubmit: Boolean get() = true
}
