package it.brm4t.desktopmode.presentation

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import it.brm4t.desktopmode.R
import it.brm4t.desktopmode.data.AppInfo
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.desktop.MediaControls
import it.brm4t.desktopmode.desktop.MediaEntry
import it.brm4t.desktopmode.desktop.MediaKind
import it.brm4t.desktopmode.desktop.MediaNow
import it.brm4t.desktopmode.desktop.OpenWindow
import it.brm4t.desktopmode.desktop.PresentationHost
import it.brm4t.desktopmode.desktop.ScreenLayout
import it.brm4t.desktopmode.desktop.ScreenLinks
import it.brm4t.desktopmode.desktop.ScreenSide
import it.brm4t.desktopmode.desktop.TextTarget
import it.brm4t.desktopmode.ui.filterApps
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Prefisso dei "pacchetti" delle app interne (per riusare taskbar e menu esistenti). */
const val INTERNAL_PREFIX = "internal."
const val APP_FIRE = "firebrowser"
const val APP_FILES = "files"
const val APP_NOTES = "notes"
const val APP_IMAGE = "image"
const val APP_MEDIA = "media"
const val APP_TONDINO = "tondino"
const val APP_KART = "kart"
const val APP_SCREENS = "screens"
const val APP_INSTALLER = "installer"
const val APP_TASKS = "tasks"
const val APP_TERMINAL = "terminal"
const val APP_PDF = "pdf"
const val APP_ARCHIVE = "archive"

/**
 * Una finestra di app interna sulla Presentazione. Coordinate in pixel dell'area desktop.
 * [state] contiene lo stato dell'app (FireState, FilesState, NotesState, File da aprire…).
 */
class InternalWindow(val id: Int, val appId: String, val state: Any?) {
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
    var width by mutableFloatStateOf(800f)
    var height by mutableFloatStateOf(600f)
    var minimized by mutableStateOf(false)
    var maximized by mutableStateOf(false)
    var title by mutableStateOf("")

    /** Si sta chiudendo: la cornice la fa sparire in dissolvenza, poi esce dall'elenco. */
    var closing by mutableStateOf(false)

    /** Già mostrata una volta: la dissolvenza d'apertura solo la prima (non spostandola di monitor). */
    var appeared = false

    /**
     * Schermo (uniqueId del monitor) su cui sta la finestra; null = lo schermo 1.
     * Se quel monitor è scollegato la finestra appare sull'1 e ci torna quando lo si ricollega.
     */
    var screen by mutableStateOf<String?>(null)

    /** Agganciata a metà/quarto di schermo (null = posizione libera). */
    var snap by mutableStateOf<SnapZone?>(null)

    /** Posizione e dimensione prima dell'aggancio: si ritrovano staccandola. */
    var restoreBounds: androidx.compose.ui.geometry.Rect? = null

    /** true per un attimo mentre passa da uno schermo all'altro (la vista vecchia va chiusa prima). */
    var transferring by mutableStateOf(false)

    /** Schermo intero chiesto dalla pagina (FireBrowser), dal Lettore o da Curva: niente barra del titolo, tutto lo schermo. */
    val immersive: Boolean
        get() = (state as? FireState)?.active?.immersive == true || (state as? MediaState)?.fullscreen == true ||
            (state as? KartGame)?.fullscreen == true
}

/** Un monitor con la sua plancia (Internal Apps). [key] = uniqueId del monitor. */
class DesktopScreen(val key: String, displayId: Int, size: IntSize) {
    var displayId by mutableIntStateOf(displayId)
    /** Dimensione del display in pixel (per il cursore). */
    var size by mutableStateOf(size)
    /** Area della plancia in pixel, aggiornata dalla UI. */
    var areaSize: IntSize = IntSize.Zero
}

/**
 * Stato e logica della Presentazione: finestre interne (z-order = ordine della lista,
 * l'ultima è in primo piano), menu app, pannello notifiche, testo da scrivere dal telefono.
 *
 * Con due monitor (desktop esteso) ogni finestra appartiene a uno schermo ([InternalWindow.screen]);
 * i comandi del telefono e del controller valgono per lo schermo dove si trova il cursore.
 */
class PresentationController(private val context: Context) : PresentationHost, ScreenLinks {

    val windows = mutableStateListOf<InternalWindow>()
    var drawerOpen by mutableStateOf(false)
    var notificationsOpen by mutableStateOf(false)

    /** Schermo su cui sono aperti menu app / notifiche (null = quello del cursore). */
    var panelScreen by mutableStateOf<String?>(null)

    // --- Schermi (uno per monitor collegato; vuoto per la plancia sul telefono) ---

    val screens = mutableStateListOf<DesktopScreen>()

    /** Incrementato da "Identifica": ogni monitor mostra per qualche secondo il suo numero. */
    var identifyRequest by mutableIntStateOf(0)

    private val handler = Handler(Looper.getMainLooper())

    /** true se il display [id] è ancora collegato. */
    private fun displayExists(id: Int): Boolean =
        context.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(id) != null

    fun attachScreen(key: String, displayId: Int, size: IntSize) {
        // Lo stesso display con un'altra chiave (es. uniqueId arrivato dopo): resta una voce sola.
        screens.removeAll { it.key != key && it.displayId == displayId }
        val s = screens.firstOrNull { it.key == key }
        if (s == null) {
            screens.add(DesktopScreen(key, displayId, size))
        } else {
            s.displayId = displayId
            s.size = size
        }
    }

    /** Monitor scollegato: le sue finestre passano sull'altro (i giochi vanno in pausa). */
    fun detachDisplay(displayId: Int) {
        val s = screens.firstOrNull { it.displayId == displayId } ?: return
        val moving = windows.filter { screenOf(it) == s.key }
        moving.forEach { w ->
            (w.state as? InternalGame)?.pause()
            // La plancia del monitor scollegato può essere chiusa DOPO questa chiamata: la finestra
            // aspetta un attimo prima di riapparire sull'altro schermo (una sessione Gecko sta in una vista sola).
            w.transferring = true
            handler.postDelayed({ w.transferring = false }, DETACH_DELAY_MS)
        }
        if (draggingWindow in moving) draggingWindow = null
        if (carried in moving) carried = null
        screens.remove(s)
        if (panelScreen == s.key) panelScreen = null
        // Finestre non ingrandite: dentro l'area dello schermo che le accoglie (può essere più piccolo).
        val area = primaryScreen?.areaSize?.takeIf { it != IntSize.Zero } ?: areaSize
        if (area != IntSize.Zero) moving.filter { !it.maximized }.forEach { w ->
            w.width = w.width.coerceAtMost(area.width.toFloat())
            w.height = w.height.coerceAtMost(area.height.toFloat())
            w.x = w.x.coerceIn(0f, area.width - w.width)
            w.y = w.y.coerceIn(0f, area.height - w.height)
        }
    }

    fun detachAllScreens() {
        screens.clear()
        panelScreen = null
    }

    val primaryScreen: DesktopScreen?
        get() = screens.firstOrNull { it.key == ScreenLayout.primaryKey } ?: screens.firstOrNull()

    val secondaryScreen: DesktopScreen?
        get() = primaryScreen?.let { p -> screens.firstOrNull { it !== p } }

    /** Schermo dove si trova il cursore (null senza monitor: plancia sul telefono). */
    val activeScreen: DesktopScreen?
        get() {
            val id = DesktopSession.cursor.displayId
            return screens.firstOrNull { it.displayId == id } ?: primaryScreen
        }

    /** 1 o 2 (lo schermo 1 è il principale scelto nell'app Schermi). */
    fun screenNumber(key: String?): Int = if (key != null && key == secondaryScreen?.key) 2 else 1

    /** Schermo su cui la finestra è visibile ora (null = nessun monitor registrato). */
    fun screenOf(w: InternalWindow): String? {
        if (screens.isEmpty()) return null
        return screens.firstOrNull { it.key == w.screen }?.key ?: primaryScreen?.key
    }

    /** La finestra va disegnata sulla plancia [screenKey]? (null = plancia unica: tutte). */
    fun isOn(w: InternalWindow, screenKey: String?): Boolean =
        !w.transferring && (screenKey == null || screenOf(w) == screenKey)

    /** Finestra in primo piano su uno schermo. */
    fun topWindowOn(screenKey: String?): InternalWindow? =
        windows.lastOrNull { !it.minimized && isOn(it, screenKey) }

    /** Menu app / notifiche aperti su questo schermo. */
    fun panelsOpenOn(screenKey: String?): Boolean =
        (drawerOpen || notificationsOpen) && panelHere(screenKey)

    fun panelHere(screenKey: String?): Boolean =
        screenKey == null || (panelScreen ?: activeScreen?.key ?: screenKey) == screenKey

    /** Finestra in primo piano sullo schermo del cursore, senza pannelli sopra (giochi: niente pausa). */
    fun isForeground(w: InternalWindow): Boolean =
        !w.minimized && topWindow === w && !panelsOpenOn(screenOf(w))
    var searchQuery by mutableStateOf("")
    /** Cursore/selezione nella ricerca del menu app mentre si scrive dal telefono. */
    var searchSelection by mutableStateOf<Pair<Int, Int>?>(null)

    /** Area utilizzabile (schermo meno taskbar), aggiornata dalla UI. */
    var areaSize: IntSize = IntSize.Zero

    /** Larghezza dell'area in dp: decide versione desktop/mobile dei siti in FireBrowser. */
    var areaWidthDp: Float = 0f

    private var nextId = 1
    private var cascade = 0
    private var pendingText: TextTarget? = null

    /**
     * [glyph] = simbolo per le icone di vetro (ui/GlassGlyphs), lo stesso del drawable ic_app_[glyph].
     * Scritto a mano e non ricavato dal nome della risorsa: nella release R8 può accorciare i nomi.
     */
    private fun internalApp(id: String, label: String, iconRes: Int, glyph: String) = AppInfo(
        label = label,
        packageName = INTERNAL_PREFIX + id,
        activityName = "",
        icon = ContextCompat.getDrawable(context, iconRes)!!.toBitmap(144, 144).asImageBitmap(),
        glyph = glyph,
    )

    /** App interne fisse. */
    private val builtInApps: List<AppInfo> = listOf(
        internalApp(APP_FIRE, "FireBrowser", R.drawable.ic_app_firebrowser, "firebrowser"),
        internalApp(APP_FILES, "File", R.drawable.ic_app_files, "files"),
        internalApp(APP_NOTES, "Blocco note", R.drawable.ic_app_notes, "notes"),
        internalApp(APP_TONDINO, "Tondino", R.drawable.ic_app_tondino, "tondino"),
        internalApp(APP_KART, "Curva", R.drawable.ic_app_kart, "kart"),
        internalApp(APP_SCREENS, "Impostazioni", R.drawable.ic_app_settings, "settings"),
        internalApp(APP_TASKS, "Attività", R.drawable.ic_app_tasks, "tasks"),
        internalApp(APP_TERMINAL, "Terminale", R.drawable.ic_app_terminal, "terminal"),
        internalApp(APP_MINIAPPS, "Mini-app", R.drawable.ic_app_miniapp, "miniapp"),
        internalApp(APP_ASSISTANT, "Assistente", R.drawable.ic_app_assistant, "assistant"),
    )

    /** App interne mostrate nel menu e sul desktop: quelle fisse e le web app create da FireBrowser. */
    val apps: List<AppInfo> get() = builtInApps + WebApps.appInfos()

    /** Icone anche per i visualizzatori (aperti dal gestore file, non dal menu). */
    val taskbarApps: List<AppInfo> get() = apps + viewerApps

    private val viewerApps: List<AppInfo> = listOf(
        internalApp(APP_IMAGE, "Foto", R.drawable.ic_app_photos, "photos"),
        internalApp(APP_MEDIA, "Lettore", R.drawable.ic_app_player, "player"),
        internalApp(APP_INSTALLER, "Installa app", R.drawable.ic_app_installer, "installer"),
        internalApp(APP_WEBAPP_EDIT, "Web app", R.drawable.ic_app_firebrowser, "firebrowser"),
        internalApp(APP_MINIAPP, "Installa mini-app", R.drawable.ic_app_miniapp, "miniapp"),
        internalApp(APP_PDF, "PDF", R.drawable.ic_app_pdf, "pdf"),
        internalApp(APP_ARCHIVE, "Archivio", R.drawable.ic_app_archive, "archive"),
    )

    fun appLabel(appId: String): String =
        taskbarApps.firstOrNull { it.packageName == INTERNAL_PREFIX + appId }?.label ?: appId

    /** Icona dell'app (barra del titolo, Alt+Tab); null se non c'è. */
    fun appIcon(appId: String): androidx.compose.ui.graphics.ImageBitmap? =
        taskbarApps.firstOrNull { it.packageName == INTERNAL_PREFIX + appId }?.icon

    /** Finestra in primo piano (non ridotta) sullo schermo del cursore. */
    val topWindow: InternalWindow? get() = topWindowOn(activeScreen?.key)

    /**
     * Pagina che riceve i controller esterni (PadDevices): la scheda attiva della finestra del browser
     * o della mini-app in primo piano, anche fuori dalla modalità gioco. null = nessuna.
     */
    fun externalPadTab(): FireTab? = (topWindow?.state as? FireState)?.active

    /** Gioco in primo piano (senza menu o notifiche sopra): riceve controller e comandi del telefono. */
    val activeGame: InternalGame?
        get() {
            if (panelsOpenOn(activeScreen?.key)) return null
            val s = topWindow?.state
            // FireBrowser in modalità gioco: il controller e il pad del telefono vanno alla pagina.
            return s as? InternalGame ?: (s as? FireState)?.active?.takeIf { it.gameMode && it.editingUrl == null }?.gamePad
        }

    /**
     * Finestre per la taskbar di uno schermo, in ordine di apertura (gli id crescono a ogni
     * apertura): i pulsanti non si spostano passando da una finestra all'altra. Quella attiva la
     * dice [taskbarActive].
     */
    fun taskbarEntries(screenKey: String? = null): List<OpenWindow> =
        windows.filter { screenKey == null || screenOf(it) == screenKey }
            .sortedBy { it.id }
            .map { taskbarEntry(it) }

    /** Pulsante della finestra in primo piano sullo schermo (null = nessuna). */
    fun taskbarActive(screenKey: String? = null): OpenWindow? = topWindowOn(screenKey)?.let { taskbarEntry(it) }

    private fun taskbarEntry(w: InternalWindow) = OpenWindow(title = w.id.toString(), packageName = INTERNAL_PREFIX + w.appId)

    /** Qualcosa è cambiato (pagina, schede, finestre): salvataggio automatico fra poco. */
    fun stateChanged() = DesktopSession.scheduleSavePresentation()

    fun open(appId: String, state: Any? = null) {
        closePanels()
        // FireBrowser già aperto: lo portiamo in primo piano invece di aprirne uno vuoto.
        if ((appId == APP_FIRE || appId == APP_TONDINO || appId == APP_KART || appId == APP_SCREENS || appId == APP_TASKS ||
                appId == APP_MINIAPPS || appId == APP_ASSISTANT) && state == null
        ) {
            windows.lastOrNull { it.appId == appId }?.let {
                focus(it)
                return
            }
        }
        val w = InternalWindow(nextId++, appId, state ?: defaultState(appId))
        // Con due monitor: sullo schermo del cursore (o sempre sull'1, dall'app Schermi).
        val target = if (ScreenLayout.openOnCursor) activeScreen else primaryScreen
        w.screen = target?.key
        val area = target?.areaSize?.takeIf { it != IntSize.Zero } ?: areaSize
        if (area != IntSize.Zero) {
            w.width = area.width * 0.72f
            w.height = area.height * 0.82f
            val step = area.width / 40f * cascade
            w.x = (area.width - w.width) / 2f + step
            w.y = area.height * 0.05f + step
            cascade = (cascade + 1) % 5
        }
        // Si apre a schermo intero; □ la riduce alla dimensione sopra.
        // Si apre a schermo intero, tranne le impostazioni degli schermi (piccole, centrate).
        val small = appId == APP_SCREENS || appId == APP_INSTALLER || appId == APP_TASKS || appId == APP_WEBAPP_EDIT ||
            appId == APP_MINIAPP || appId == APP_ARCHIVE || appId == APP_MINIAPPS || appId == APP_ASSISTANT
        w.maximized = !small
        if (small && area != IntSize.Zero) {
            w.width = (area.width * (if (appId == APP_INSTALLER) 0.35f else 0.5f)).coerceAtLeast(700f).coerceAtMost(area.width.toFloat())
            w.height = (area.height * (if (appId == APP_INSTALLER) 0.5f else 0.8f)).coerceAtMost(area.height.toFloat())
            w.x = (area.width - w.width) / 2f
            w.y = (area.height - w.height) / 2f
        }
        windows.add(w)
        stateChanged()
    }

    fun launch(app: AppInfo) {
        val id = app.packageName.removePrefix(INTERNAL_PREFIX)
        val web = WebApps.byAppId(id)
        if (web != null) openWebApp(web) else open(id)
    }

    // --- Web app ---

    /** Apre la web app (o porta davanti la sua finestra se è già aperta). */
    fun openWebApp(app: WebApp) {
        windows.lastOrNull { it.appId == app.appId }?.let {
            closePanels()
            focus(it)
            return
        }
        open(app.appId, FireState(context, this, webApp = app).apply { newTab(app.startUrl) })
    }

    /**
     * Porta davanti la scheda (o la web app) del sito [host]: clic su una sua notifica.
     * Preferisce la web app del sito, poi una scheda di FireBrowser che lo mostra.
     */
    fun showSite(host: String?) {
        if (host == null) return
        fun matches(t: FireTab) = t.host.equals(host, ignoreCase = true)
        val fireWindows = windows.filter { it.state is FireState }
        val w = fireWindows.lastOrNull { w -> (w.state as FireState).let { it.webApp != null && it.tabs.any(::matches) } }
            ?: fireWindows.lastOrNull { w -> (w.state as FireState).tabs.any(::matches) }
            ?: return
        val state = w.state as FireState
        state.tabs.firstOrNull(::matches)?.let { state.active = it }
        focus(w)
    }

    /** Finestra FireBrowser normale (non privata e non web app) a cui aggiungere schede. */
    private fun browserWindow(): InternalWindow? = windows.lastOrNull {
        it.appId == APP_FIRE && (it.state as? FireState)?.private == false
    }

    /** Apre [url] in FireBrowser (link di una web app verso un altro sito). */
    fun openInBrowser(url: String) {
        val w = browserWindow()
        if (w != null) {
            (w.state as FireState).newTab(url)
            focus(w)
        } else {
            open(APP_FIRE, FireState(context, this).apply { newTab(url) })
        }
    }

    /** Sessione Gecko di una nuova scheda di FireBrowser, per i popup/nuove finestre delle web app. */
    fun newBrowserSession(url: String): org.mozilla.geckoview.GeckoSession {
        val w = browserWindow()
        if (w != null) {
            focus(w)
            return (w.state as FireState).newTab(url, open = false).session
        }
        val state = FireState(context, this)
        val session = state.newTab(url, open = false).session
        open(APP_FIRE, state)
        return session
    }

    /** Mini-app aggiornata: le sue finestre aperte ricaricano la pagina nuova. */
    fun reloadWebApp(app: WebApp) {
        windows.filter { it.appId == app.appId }.forEach { w ->
            (w.state as? FireState)?.tabs?.forEach { t -> runCatching { if (!t.unloaded) t.session.reload() } }
        }
    }

    /** Elimina una web app: chiude anche le sue finestre. */
    fun removeWebApp(app: WebApp) {
        windows.filter { it.appId == app.appId }.forEach { close(it) }
        WebApps.remove(app)
    }

    /** Nuova finestra FireBrowser in navigazione privata (non salvata, niente cronologia). */
    fun openPrivateBrowser(url: String? = null) {
        open(APP_FIRE, FireState(context, this, private = true).apply { newTab(url ?: HOME_URL) })
    }

    private fun defaultState(appId: String): Any? = when (appId) {
        // Riapre le schede com'erano alla chiusura del browser (altrimenti l'ultima pagina visitata).
        APP_FIRE -> FireState(context, this).apply {
            val closed = DesktopSession.closedBrowser?.let { runCatching { JSONObject(it) }.getOrNull() }
            DesktopSession.closedBrowser = null
            if (closed == null || !restoreTabs(closed)) newTab(DesktopSession.lastBrowserUrl)
        }
        APP_FILES -> FilesState()
        APP_NOTES -> NotesState(file = null)
        APP_TONDINO -> TondinoGame()
        APP_KART -> KartGame(context)
        APP_TERMINAL -> TerminalState()
        APP_ASSISTANT -> AssistantState()
        else -> null
    }

    /** Apre un file dal gestore file con l'app giusta in base al tipo. */
    fun openFile(file: File) {
        // Per i "Recenti" del menu Start.
        DesktopSession.addRecentFile(file.absolutePath)
        when (FileKind.of(file)) {
            FileKind.IMAGE -> open(APP_IMAGE, ImageState(file))
            FileKind.MEDIA -> open(APP_MEDIA, MediaState(file))
            FileKind.APK -> open(APP_INSTALLER, InstallerState(file))
            FileKind.HTML -> open(APP_MINIAPP, MiniAppInstallState(file))
            FileKind.PDF -> open(APP_PDF, PdfState(file))
            FileKind.ZIP -> open(APP_ARCHIVE, ArchiveState(file))
            FileKind.TRACK -> openTrack(file)
            FileKind.TEXT, FileKind.OTHER -> open(APP_NOTES, NotesState(file))
        }
    }

    /** File `.pista`: controllata e aggiunta a Curva, che si apre (o torna davanti) con quella pista. */
    private fun openTrack(file: File) {
        KartTracks.install(context, file)
            .onSuccess { id ->
                DesktopSession.kartTrack = id
                val w = windows.firstOrNull { it.appId == APP_KART }
                if (w != null) {
                    (w.state as? KartGame)?.selectTrack(id)
                    focus(w)
                } else {
                    open(APP_KART)
                }
                toast("Pista aggiunta a Curva")
            }
            .onFailure { toast("Pista non valida: ${it.message ?: "file rovinato"}") }
    }

    fun focus(w: InternalWindow) {
        w.minimized = false
        if (windows.lastOrNull() !== w) {
            windows.remove(w)
            windows.add(w)
        }
        stateChanged()
    }

    /** Click su una finestra nella taskbar: se è già in primo piano la riduce, altrimenti la mostra. */
    fun switchTo(entry: OpenWindow) {
        val w = windows.firstOrNull { it.id.toString() == entry.title } ?: return
        if (w === topWindowOn(screenOf(w))) w.minimized = true else focus(w)
    }

    // --- Spostamento delle finestre fra i monitor ---

    /** Finestra trascinata ora dalla barra del titolo (impostata da WindowFrame). */
    var draggingWindow: InternalWindow? = null
    private var carried: InternalWindow? = null

    /**
     * Porta la finestra sullo schermo [key]. La vista sul vecchio schermo si chiude prima che
     * si apra la nuova ([InternalWindow.transferring]): una sessione Gecko non può stare in due viste.
     * [scale] = adatta posizione e dimensioni all'altro schermo (no durante il trascinamento).
     */
    fun moveToScreen(w: InternalWindow, key: String, scale: Boolean = true) {
        val from = screens.firstOrNull { it.key == screenOf(w) }
        val to = screens.firstOrNull { it.key == key } ?: return
        if (from === to) return
        val a = from?.areaSize ?: IntSize.Zero
        val b = to.areaSize
        if (scale && a.width > 0 && a.height > 0 && b.width > 0 && b.height > 0) {
            val sx = b.width / a.width.toFloat()
            val sy = b.height / a.height.toFloat()
            w.x *= sx
            w.y *= sy
            w.width *= sx
            w.height *= sy
        }
        w.transferring = true
        w.screen = key
        w.minimized = false
        if (windows.lastOrNull() !== w) {
            windows.remove(w)
            windows.add(w)
        }
        handler.postDelayed({ w.transferring = false }, TRANSFER_DELAY_MS)
        stateChanged()
    }

    /** Pulsante ⇄ o tasto LB: la finestra va sull'altro monitor e il cursore la segue. */
    fun moveToOtherScreen(w: InternalWindow) {
        val current = screenOf(w)
        val other = screens.firstOrNull { it.key != current } ?: return
        moveToScreen(w, other.key)
        closePanels()
        val c = if (w.maximized) {
            Offset(other.size.width / 2f, other.size.height / 2f)
        } else {
            Offset(w.x + w.width / 2f, w.y + 17f)
        }
        DesktopSession.cursor.jumpTo(other.displayId, other.size, c)
    }

    override fun moveWindowToOtherScreen() {
        topWindow?.let { moveToOtherScreen(it) }
    }

    /**
     * FireBrowser: la scheda [tab] va in una finestra tutta sua, così si vedono (e suonano) più pagine
     * insieme. Con due monitor la nuova finestra si apre sull'altro schermo, con uno solo le due
     * finestre si affiancano. Con una sola scheda e due monitor sposta la finestra sull'altro schermo.
     */
    fun openTabInNewWindow(from: InternalWindow, tab: FireTab) {
        val fs = from.state as? FireState ?: return
        if (tab !in fs.tabs) return
        closePanels()
        val here = screens.firstOrNull { it.key == screenOf(from) }
        val other = screens.firstOrNull { it !== here }
        if (fs.tabs.size < 2) {
            if (other != null) moveToOtherScreen(from)
            return
        }
        // Prima la vecchia finestra rilascia la sessione, poi (dopo un attimo) la nuova la mostra.
        fs.detach(tab)
        val state = FireState(context, this, private = fs.private).also { it.adopt(tab) }
        val w = InternalWindow(nextId++, APP_FIRE, state)
        w.title = tab.title.ifBlank { tab.url }
        if (other != null) {
            w.screen = other.key
            w.maximized = true
            val area = other.areaSize.takeIf { it != IntSize.Zero } ?: areaSize
            w.width = area.width * 0.72f
            w.height = area.height * 0.82f
            w.x = (area.width - w.width) / 2f
            w.y = area.height * 0.05f
        } else {
            // Un solo schermo: metà sinistra la finestra di partenza, metà destra la nuova.
            w.screen = from.screen
            val area = here?.areaSize?.takeIf { it != IntSize.Zero } ?: areaSize
            if (area != IntSize.Zero) {
                val half = area.width / 2f
                from.maximized = false
                from.minimized = false
                from.x = 0f
                from.y = 0f
                from.width = half
                from.height = area.height.toFloat()
                w.maximized = false
                w.x = half
                w.y = 0f
                w.width = half
                w.height = area.height.toFloat()
            } else {
                w.maximized = true
            }
        }
        w.transferring = true
        windows.add(w)
        handler.postDelayed({ w.transferring = false }, TRANSFER_DELAY_MS)
        stateChanged()
    }

    override val screenCount: Int get() = screens.size

    override val activeScreenNumber: Int get() = screenNumber(activeScreen?.key)

    /** Pulsante del telefono: il cursore va al centro dell'altro monitor. */
    override fun switchScreen() {
        val here = activeScreen
        val other = screens.firstOrNull { it !== here } ?: return
        DesktopSession.cursor.jumpTo(other.displayId, other.size, Offset(other.size.width / 2f, other.size.height / 2f))
    }

    fun identifyScreens() {
        identifyRequest++
    }

    // ScreenLinks: quale monitor sta accanto a quale (dall'app Schermi).

    override fun neighbor(displayId: Int, side: ScreenSide): Pair<Int, IntSize>? {
        if (screens.size < 2) return null
        val first = primaryScreen ?: return null
        val second = secondaryScreen ?: return null
        val target = when (displayId) {
            first.displayId -> second.takeIf { side == ScreenLayout.secondSide }
            second.displayId -> first.takeIf { side == ScreenLayout.secondSide.opposite }
            else -> null
        } ?: return null
        // Un monitor rimasto in elenco ma non più collegato (o lo stesso display due volte): il cursore
        // "passava" su di lui e ricompariva sul bordo opposto dello stesso monitor. Lo togliamo.
        if (target.displayId == displayId || !displayExists(target.displayId)) {
            screens.remove(target)
            return null
        }
        return target.displayId to target.size
    }

    override fun carryAcross(fromDisplay: Int, from: Offset, toDisplay: Int, to: Offset): Boolean {
        val w = draggingWindow ?: return false
        val target = screens.firstOrNull { it.displayId == toDisplay } ?: return false
        snapPreview = null
        if (!w.maximized) {
            // Il punto della barra del titolo che si teneva resta sotto il cursore.
            val grabX = (from.x - w.x).coerceIn(0f, w.width)
            val grabY = (from.y - w.y).coerceIn(0f, 60f)
            w.x = to.x - grabX
            w.y = (to.y - grabY).coerceAtLeast(0f)
        }
        draggingWindow = null
        carried = w
        moveToScreen(w, target.key, scale = false)
        return true
    }

    override fun carryBy(delta: Offset) {
        val w = carried ?: return
        if (w.maximized) return
        w.x += delta.x
        w.y = (w.y + delta.y).coerceAtLeast(0f)
    }

    override fun endCarry() {
        carried = null
        stateChanged()
    }

    // --- Finestre affiancate (aggancio ai bordi, Win + frecce) ---

    /** Dove andrà la finestra trascinata se la si lascia ora (null = nessun aggancio). */
    var snapPreview by mutableStateOf<SnapZone?>(null)

    /** Area della plancia su cui sta la finestra. */
    fun areaOf(w: InternalWindow): IntSize =
        screens.firstOrNull { it.key == screenOf(w) }?.areaSize?.takeIf { it != IntSize.Zero } ?: areaSize

    fun snap(w: InternalWindow, zone: SnapZone) {
        val area = areaOf(w)
        if (area == IntSize.Zero) return
        if (zone == SnapZone.MAXIMIZE) {
            w.maximized = true
            focus(w)
            return
        }
        if (w.restoreBounds == null) {
            w.restoreBounds = androidx.compose.ui.geometry.Rect(w.x, w.y, w.x + w.width, w.y + w.height)
        }
        val b = zone.bounds(area)
        w.maximized = false
        w.x = b.left
        w.y = b.top
        w.width = b.width
        w.height = b.height
        w.snap = zone
        focus(w)
    }

    /** Stacca la finestra agganciata: torna alla posizione e dimensione di prima. */
    fun unsnap(w: InternalWindow) {
        val r = w.restoreBounds
        w.snap = null
        w.restoreBounds = null
        if (r != null) {
            w.x = r.left
            w.y = r.top
            w.width = r.width
            w.height = r.height
        }
        stateChanged()
    }

    /**
     * Inizio del trascinamento dalla barra del titolo. [pointer] = punto premuto (coordinate dell'area),
     * [frame] = riquadro disegnato della finestra. Una finestra ingrandita o agganciata torna alla
     * dimensione normale e resta "appesa" al cursore nello stesso punto (in proporzione), come in Windows.
     */
    fun beginWindowDrag(w: InternalWindow, pointer: Offset, frame: androidx.compose.ui.geometry.Rect) {
        draggingWindow = w
        snapPreview = null
        if (!w.maximized && w.restoreBounds == null) return
        val restore = w.restoreBounds
        val newW = restore?.width ?: w.width
        val newH = restore?.height ?: w.height
        val ratio = if (frame.width > 0f) ((pointer.x - frame.left) / frame.width).coerceIn(0f, 1f) else 0.5f
        val grabY = (pointer.y - frame.top).coerceIn(0f, 40f)
        w.maximized = false
        w.snap = null
        w.restoreBounds = null
        w.width = newW
        w.height = newH
        w.x = pointer.x - newW * ratio
        w.y = (pointer.y - grabY).coerceAtLeast(0f)
    }

    /** Il puntatore trascina la finestra in [pointer] (coordinate dell'area): aggiorna l'anteprima. */
    fun dragWindowAt(w: InternalWindow, pointer: Offset) {
        if (draggingWindow !== w) return
        snapPreview = SnapZone.at(pointer, areaOf(w))
    }

    fun endWindowDrag(w: InternalWindow, cancelled: Boolean) {
        val zone = snapPreview
        snapPreview = null
        if (draggingWindow !== w) return
        draggingWindow = null
        if (!cancelled && zone != null) snap(w, zone) else stateChanged()
    }

    /** Win + freccia (o Ctrl + Alt + freccia) sulla finestra in primo piano. */
    private fun snapKey(keyCode: Int) {
        val w = topWindow ?: return
        val s = w.snap
        when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> when {
                s?.isRight == true && !w.maximized -> unsnap(w)
                s == SnapZone.LEFT && !w.maximized -> snapToNeighbor(w, ScreenSide.LEFT)
                else -> snap(w, SnapZone.LEFT)
            }
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> when {
                s?.isLeft == true && !w.maximized -> unsnap(w)
                s == SnapZone.RIGHT && !w.maximized -> snapToNeighbor(w, ScreenSide.RIGHT)
                else -> snap(w, SnapZone.RIGHT)
            }
            android.view.KeyEvent.KEYCODE_DPAD_UP -> if (!w.maximized) when (s) {
                SnapZone.LEFT -> snap(w, SnapZone.TOP_LEFT)
                SnapZone.RIGHT -> snap(w, SnapZone.TOP_RIGHT)
                SnapZone.BOTTOM_LEFT -> snap(w, SnapZone.LEFT)
                SnapZone.BOTTOM_RIGHT -> snap(w, SnapZone.RIGHT)
                SnapZone.TOP_LEFT, SnapZone.TOP_RIGHT -> Unit
                else -> snap(w, SnapZone.MAXIMIZE)
            }
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> when {
                w.maximized -> {
                    w.maximized = false
                    stateChanged()
                }
                s == SnapZone.LEFT -> snap(w, SnapZone.BOTTOM_LEFT)
                s == SnapZone.RIGHT -> snap(w, SnapZone.BOTTOM_RIGHT)
                s == SnapZone.TOP_LEFT -> snap(w, SnapZone.LEFT)
                s == SnapZone.TOP_RIGHT -> snap(w, SnapZone.RIGHT)
                s == SnapZone.BOTTOM_LEFT || s == SnapZone.BOTTOM_RIGHT -> Unit
                else -> minimize(w)
            }
        }
    }

    /**
     * Già agganciata a sinistra e si preme ancora Win + ←: se a sinistra c'è l'altro monitor
     * la finestra ci va, agganciata a destra (e viceversa). Il cursore la segue.
     */
    private fun snapToNeighbor(w: InternalWindow, side: ScreenSide) {
        val here = screens.firstOrNull { it.key == screenOf(w) } ?: return
        val (displayId, size) = neighbor(here.displayId, side) ?: return
        val target = screens.firstOrNull { it.displayId == displayId } ?: return
        val restore = w.restoreBounds
        moveToScreen(w, target.key, scale = false)
        w.restoreBounds = restore
        val zone = if (side == ScreenSide.LEFT) SnapZone.RIGHT else SnapZone.LEFT
        handler.post {
            snap(w, zone)
            DesktopSession.cursor.jumpTo(displayId, size, Offset(w.x + w.width / 2f, w.y + 17f))
        }
    }

    // --- Selettore Alt+Tab ---

    /** Finestre mostrate nel selettore (null = chiuso). La prima è quella in uso. */
    var switcherWindows by mutableStateOf<List<InternalWindow>?>(null)
        private set
    var switcherIndex by mutableIntStateOf(0)
        private set
    /** Schermo su cui si mostra il selettore (quello del cursore all'apertura). */
    var switcherScreen by mutableStateOf<String?>(null)
        private set

    private fun openSwitcher(backward: Boolean) {
        val top = topWindow
        val list = listOfNotNull(top) + windows.asReversed().filter { it !== top }
        if (list.isEmpty()) return
        // Si cambia finestra: niente tasti rimasti giù nel gioco, il mouse torna libero.
        releaseHeldKeys()
        closePanels()
        switcherScreen = activeScreen?.key
        switcherWindows = list
        switcherIndex = when {
            list.size == 1 -> 0
            backward -> list.lastIndex
            else -> 1
        }
    }

    private fun stepSwitcher(by: Int) {
        val list = switcherWindows ?: return
        switcherIndex = Math.floorMod(switcherIndex + by, list.size)
    }

    /** Porta in primo piano la finestra [index] del selettore (se è sull'altro monitor il cursore va lì). */
    fun commitSwitcher(index: Int = switcherIndex) {
        val list = switcherWindows ?: return
        switcherWindows = null
        val w = list.getOrNull(index)?.takeIf { it in windows } ?: return
        focus(w)
        val target = screens.firstOrNull { it.key == screenOf(w) } ?: return
        if (target !== activeScreen) {
            val c = if (w.maximized) {
                Offset(target.size.width / 2f, target.size.height / 2f)
            } else {
                Offset(w.x + w.width / 2f, w.y + w.height / 2f)
            }
            DesktopSession.cursor.jumpTo(target.displayId, target.size, c)
        }
    }

    fun cancelSwitcher() {
        switcherWindows = null
    }

    /** Esc ha appena tolto lo schermo intero: anche il suo rilascio non va alla pagina. */
    private var escapeUsed = false

    /** Win premuto e finora nessun altro tasto: al rilascio apre il menu Start. */
    private var metaAlone = false

    /** Finestra in primo piano a schermo intero (browser o Lettore): torna normale. false = non lo era. */
    fun exitFullscreen(): Boolean {
        if (drawerOpen || notificationsOpen) return false
        when (val s = topWindow?.state) {
            is FireState -> return s.active?.exitFullscreen() == true
            is MediaState -> if (s.fullscreen) {
                s.fullscreen = false
                return true
            }
        }
        return false
    }

    /**
     * Tastiera fisica: Alt+Tab (o Alt+\`) = selettore finestre, Win + frecce (o Ctrl + Alt + frecce)
     * = aggancio, Esc = sblocca il mouse preso da un gioco, Ctrl+Esc = menu Start ed esce dallo schermo intero,
     * Alt+F4 = chiude la finestra, Win da solo = menu Start. true = tasto usato (non va oltre).
     */
    override fun windowKey(event: android.view.KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == android.view.KeyEvent.ACTION_DOWN
        // Win premuto e rilasciato da solo (tastiera fisica o tastiera PC): menu Start, come su Windows.
        if (code == android.view.KeyEvent.KEYCODE_META_LEFT || code == android.view.KeyEvent.KEYCODE_META_RIGHT) {
            if (down) {
                if (event.repeatCount == 0) metaAlone = true
                return false
            }
            // FLAG_CANCELED: Win della tastiera PC sbloccato dopo una combinazione, niente menu.
            if (metaAlone && !event.isCanceled) {
                metaAlone = false
                cancelSwitcher()
                toggleWindows()
                return true
            }
            metaAlone = false
            return false
        }
        if (down) metaAlone = false
        if (switcherWindows != null) {
            when (code) {
                android.view.KeyEvent.KEYCODE_ALT_LEFT, android.view.KeyEvent.KEYCODE_ALT_RIGHT -> if (!down) commitSwitcher()
                android.view.KeyEvent.KEYCODE_TAB, android.view.KeyEvent.KEYCODE_GRAVE ->
                    if (down) stepSwitcher(if (event.isShiftPressed) -1 else 1)
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> if (down) stepSwitcher(1)
                android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_UP -> if (down) stepSwitcher(-1)
                android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                android.view.KeyEvent.KEYCODE_SPACE -> if (down) commitSwitcher()
                android.view.KeyEvent.KEYCODE_ESCAPE -> if (down) cancelSwitcher()
                android.view.KeyEvent.KEYCODE_SHIFT_LEFT, android.view.KeyEvent.KEYCODE_SHIFT_RIGHT -> Unit
                else -> return false
            }
            return true
        }
        // Ctrl+Esc: menu Start, come su Windows. Serve per la tastiera fisica: Win premuto da solo
        // Android se lo tiene (scorciatoie di sistema) e non arriva mai alle app.
        // Esce anche dallo schermo intero (Esc da solo resta alla pagina: molti giochi lo usano).
        if (code == android.view.KeyEvent.KEYCODE_ESCAPE && event.isCtrlPressed) {
            if (down && event.repeatCount == 0) {
                cancelSwitcher()
                releaseHeldKeys()
                exitFullscreen()
                toggleWindows()
            }
            return true
        }
        // Alt+F4: chiude la finestra in primo piano, come su Windows (il browser con tutte le schede).
        if (code == android.view.KeyEvent.KEYCODE_F4 && event.isAltPressed && !event.isCtrlPressed) {
            if (down && event.repeatCount == 0) topWindow?.let { close(it) }
            return true
        }
        // Esc (tastiera fisica o tastiera PC): sblocca il mouse preso da un gioco, come nei browser del PC
        // (il gioco lo sa da pointerlockchange). Lo schermo intero NON lo tocca: Esc serve ai giochi,
        // per uscire c'è Ctrl+Esc.
        if (code == android.view.KeyEvent.KEYCODE_ESCAPE) {
            if (down && event.repeatCount == 0 && PagePointerLock.releaseCurrent()) {
                escapeUsed = true
                return true
            }
            if (!down && escapeUsed) {
                escapeUsed = false
                return true
            }
            // Assistente che sta scrivendo: Esc ferma la risposta (come scritto sotto la casella).
            val assistant = topWindow?.state as? AssistantState
            if (down && event.repeatCount == 0 && assistant?.busy == true) {
                assistant.stop()
                escapeUsed = true
                return true
            }
        }
        if (event.isAltPressed && !event.isCtrlPressed &&
            (code == android.view.KeyEvent.KEYCODE_TAB || code == android.view.KeyEvent.KEYCODE_GRAVE)
        ) {
            if (down && event.repeatCount == 0) openSwitcher(backward = event.isShiftPressed)
            return true
        }
        val winCombo = event.isMetaPressed || (event.isCtrlPressed && event.isAltPressed)
        if (!winCombo) return false
        when (code) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
            android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (down && event.repeatCount == 0) snapKey(code)
                return true
            }
        }
        return false
    }

    // ------------------------------------------------------------ Tastiera fisica a pannello chiuso

    /** Tasti fisici tenuti premuti nella pagina: codice → (scheda, ora della pressione). */
    private val pageKeys = HashMap<Int, Pair<FireTab, Long>>()

    /** Tasti fisici di movimento e pulsanti tenuti premuti nel gioco interno [keyGame]. */
    private val gameKeys = HashSet<Int>()
    private val gameButtons = HashMap<Int, GameButton>()
    private var keyGame: InternalGame? = null

    /**
     * Tastiera fisica senza pannello tastiera aperto (dopo KDE e le scorciatoie delle finestre):
     * - gioco interno (Tondino, Curva): WASD/frecce = movimento, E/Spazio/Invio = A, Q = X
     *   (in Tondino il menu delle azioni), Shift = Y, P = pausa, Esc = indietro;
     * - browser: il tasto va intero alla pagina, premuto e rilasciato (W tenuta = si cammina), con
     *   lo stesso canale del pad virtuale, quindi anche senza un campo di testo selezionato.
     * true = tasto usato.
     */
    override fun keyboardKey(event: android.view.KeyEvent): Boolean {
        if (event.isSystem || android.view.KeyEvent.isGamepadButton(event.keyCode)) return false
        if (panelsOpenOn(activeScreen?.key) || switcherWindows != null) {
            releaseHeldKeys()
            return false
        }
        val s = topWindow?.state
        if (s is InternalGame) {
            releasePageKeys()
            return gameKeyboard(s, event)
        }
        releaseGameKeys()
        return pageKey((s as? FireState)?.active?.takeIf { it.editingUrl == null }, event)
    }

    private fun pageKey(tab: FireTab?, e: android.view.KeyEvent): Boolean {
        val code = e.keyCode
        when (e.action) {
            android.view.KeyEvent.ACTION_UP -> {
                // Il rilascio va dove il tasto era stato premuto (anche se nel frattempo è cambiato qualcosa).
                val held = pageKeys.remove(code)
                val target = held?.first ?: tab ?: return false
                runCatching { target.session.textInput.onKeyUp(code, e) }
                return true
            }
            android.view.KeyEvent.ACTION_DOWN -> {
                if (tab == null) {
                    releasePageKeys()
                    return false
                }
                // Cambiata scheda o finestra: i tasti rimasti giù nella vecchia si rilasciano.
                if (pageKeys.values.any { it.first !== tab }) releasePageKeys()
                pageKeys.getOrPut(code) { tab to e.downTime }
                runCatching { tab.session.textInput.onKeyDown(code, e) }
                return true
            }
        }
        return false
    }

    private fun releasePageKeys() {
        if (pageKeys.isEmpty()) return
        val now = android.os.SystemClock.uptimeMillis()
        val all = pageKeys.toList()
        pageKeys.clear()
        for ((code, held) in all) {
            val up = android.view.KeyEvent(held.second, now, android.view.KeyEvent.ACTION_UP, code, 0)
            runCatching { held.first.session.textInput.onKeyUp(code, up) }
        }
    }

    private fun gameKeyboard(g: InternalGame, e: android.view.KeyEvent): Boolean {
        if (g !== keyGame) {
            releaseGameKeys()
            keyGame = g
        }
        // Le combinazioni (Ctrl/Alt/Win + tasto) non sono comandi del gioco.
        if (e.isCtrlPressed || e.isAltPressed || e.isMetaPressed) return false
        val code = e.keyCode
        val down = e.action == android.view.KeyEvent.ACTION_DOWN
        val up = e.action == android.view.KeyEvent.ACTION_UP
        val first = down && e.repeatCount == 0
        if (code in GAME_UP + GAME_DOWN + GAME_LEFT + GAME_RIGHT) {
            if (down) gameKeys.add(code) else if (up) gameKeys.remove(code)
            applyGameKeys(g)
            return true
        }
        val button = when (code) {
            android.view.KeyEvent.KEYCODE_E, android.view.KeyEvent.KEYCODE_SPACE,
            android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> GameButton.A
            android.view.KeyEvent.KEYCODE_Q -> GameButton.X
            android.view.KeyEvent.KEYCODE_SHIFT_LEFT, android.view.KeyEvent.KEYCODE_SHIFT_RIGHT -> GameButton.Y
            else -> null
        }
        if (button != null) {
            // Solo pressione (non le ripetizioni automatiche) e rilascio, come i pulsanti del controller.
            if (first) {
                gameButtons[code] = button
                g.onButton(button, true)
            } else if (up) {
                gameButtons.remove(code)?.let { g.onButton(it, false) }
            }
            return true
        }
        when (code) {
            android.view.KeyEvent.KEYCODE_P -> if (first) g.togglePause()
            // Esc: come B del controller (chiude il menu, mette in pausa), ma non riduce la finestra.
            android.view.KeyEvent.KEYCODE_ESCAPE -> if (first) g.handleBack()
            else -> return false
        }
        return true
    }

    private fun applyGameKeys(g: InternalGame) {
        g.keyUp = gameKeys.any { it in GAME_UP }
        g.keyDown = gameKeys.any { it in GAME_DOWN }
        g.keyLeft = gameKeys.any { it in GAME_LEFT }
        g.keyRight = gameKeys.any { it in GAME_RIGHT }
    }

    private fun releaseGameKeys() {
        val g = keyGame ?: return
        keyGame = null
        if (gameKeys.isNotEmpty()) {
            gameKeys.clear()
            applyGameKeys(g)
        }
        val buttons = gameButtons.values.toList()
        gameButtons.clear()
        buttons.forEach { g.onButton(it, false) }
    }

    /** Rilascia tutto quello che la tastiera fisica teneva premuto e sblocca il mouse. */
    override fun releaseHeldKeys() {
        releasePageKeys()
        releaseGameKeys()
        PagePointerLock.releaseCurrent()
    }

    fun close(w: InternalWindow) {
        if (w.closing) return
        releaseHeldKeys()
        if (it.brm4t.desktopmode.desktop.DisplaySettings.animations && !w.minimized) {
            // Prima la dissolvenza (WindowFrame), poi la si toglie davvero: 130 ms, appena più
            // dell'animazione, così non resta un fotogramma vuoto.
            w.closing = true
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ removeWindow(w) }, 130)
            return
        }
        removeWindow(w)
    }

    private fun removeWindow(w: InternalWindow) {
        if (w !in windows) return
        windows.remove(w)
        // FireBrowser: ricordiamo le schede (per riaprirlo uguale) e chiudiamo le sessioni Gecko.
        (w.state as? FireState)?.let { fs ->
            // Le finestre private e quelle delle web app non si ricordano come "browser chiuso".
            if (fs.tabs.isNotEmpty() && !fs.private && fs.webApp == null) DesktopSession.closedBrowser = fs.toJson().toString()
            fs.closeAll()
        }
        // Curva: chiusa la finestra si chiude anche la festa (gli amici vedono "finita").
        (w.state as? KartGame)?.close()
        // Mini-app con la festa: chiusa la sua ultima finestra la festa finisce subito (prima gli amici
        // aspettavano il controllo dello stream, 10-15 s). Ricaricare la pagina non passa di qui.
        (w.state as? FireState)?.webApp?.takeIf { it.local }?.let { app ->
            if (windows.none { it.appId == w.appId }) MiniAppParty.windowClosed(app.id)
        }
        stateChanged()
    }

    fun minimize(w: InternalWindow) {
        releaseHeldKeys()
        w.minimized = true
        stateChanged()
    }

    fun toggleMaximize(w: InternalWindow) {
        w.maximized = !w.maximized
        stateChanged()
    }

    /** Campanella della taskbar di uno schermo. */
    fun toggleNotifications(screenKey: String?) {
        drawerOpen = false
        notificationsOpen = !(notificationsOpen && panelHere(screenKey))
        panelScreen = screenKey
        if (!notificationsOpen) cancelReply()
    }

    fun closePanels() {
        if (notificationsOpen) cancelReply()
        drawerOpen = false
        notificationsOpen = false
        searchQuery = ""
        searchSelection = null
    }

    /**
     * true quando la plancia è usata direttamente sul telefono ("Lancia su telefono"):
     * nei campi delle pagine web c'è la tastiera normale, non serve il pannello.
     */
    var touchMode = false
        set(value) {
            if (field == value) return
            field = value
            // La stessa plancia passa dal telefono al monitor (o viceversa): cambia la tastiera del browser.
            windows.forEach { (it.state as? FireState)?.applyInputMode() }
        }

    /** Riquadro (coordinate della plancia) della barra indirizzi che si sta modificando. */
    var editingUrlBounds: androidx.compose.ui.geometry.Rect? = null

    /** Riquadro dei suggerimenti sotto la barra indirizzi (un clic lì non chiude la modifica). */
    var suggestionsBounds: androidx.compose.ui.geometry.Rect? = null

    /**
     * Pressione del cursore (o del dito) sulla plancia: se si stava scrivendo nella barra
     * indirizzi e si clicca altrove, la barra esce dalla modifica e la tastiera si chiude.
     */
    fun onPointerDown(position: androidx.compose.ui.geometry.Offset) {
        val url = pendingText as? FireUrlTarget ?: return
        if (!url.isEditing) return
        if (editingUrlBounds?.contains(position) == true) return
        if (suggestionsBounds?.contains(position) == true) return
        url.onKeyboardClosed()
        editingUrlBounds = null
        DesktopSession.keyboardCloseRequest++
    }

    /** Chiede al telefono di aprire la tastiera per scrivere in [target]. */
    fun requestKeyboard(target: TextTarget) {
        pendingText = target
        DesktopSession.keyboardRequest++
    }

    val searchTarget = object : TextTarget {
        override val fullEditor: Boolean get() = true
        override val text: String get() = searchQuery
        override fun setText(text: String): Boolean {
            searchQuery = text
            return true
        }

        override fun setSelection(start: Int, end: Int) {
            searchSelection = start to end
        }

        override fun onKeyboardClosed() {
            searchSelection = null
        }

        override fun submit(): Boolean {
            val first = filterApps(apps, searchQuery).firstOrNull() ?: return false
            launch(first)
            return true
        }

        override val closeOnSubmit: Boolean get() = true
    }

    // --- Risposta rapida alle notifiche (si scrive con la tastiera del telefono) ---

    /** Notifica a cui si sta rispondendo e pulsante "Rispondi" scelto. */
    var replyingTo by mutableStateOf<Pair<it.brm4t.desktopmode.desktop.DesktopNotification, it.brm4t.desktopmode.desktop.NotificationAction>?>(null)
        private set
    var replyText by mutableStateOf("")
        private set

    private val replyTarget = object : TextTarget {
        override val text: String get() = replyText
        override fun setText(text: String): Boolean {
            replyText = text
            return true
        }
        override fun submit(): Boolean = sendReply()
        override val closeOnSubmit: Boolean get() = true
    }

    /** Pulsante di una notifica: "Rispondi" apre il campo e la tastiera, gli altri partono subito. */
    fun notificationAction(
        n: it.brm4t.desktopmode.desktop.DesktopNotification,
        action: it.brm4t.desktopmode.desktop.NotificationAction,
    ) {
        if (action.isReply) {
            replyingTo = n to action
            replyText = ""
            requestKeyboard(replyTarget)
            return
        }
        if (!action.send(context)) toast("Azione non riuscita")
    }

    fun editReply() {
        if (replyingTo != null) requestKeyboard(replyTarget)
    }

    fun sendReply(): Boolean {
        val action = replyingTo?.second ?: return false
        val text = replyText.trim()
        if (text.isEmpty()) return false
        val ok = action.send(context, text)
        toast(if (ok) "Risposta inviata" else "Risposta non inviata")
        if (ok) cancelReply()
        return ok
    }

    fun cancelReply() {
        replyingTo = null
        replyText = ""
        if (pendingText === replyTarget) pendingText = null
    }

    private fun toast(msg: String) =
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()

    // --- Comandi dal trackpad ---

    override fun back() {
        when {
            drawerOpen || notificationsOpen -> closePanels()
            else -> topWindow?.let { w ->
                val files = w.state as? FilesState
                val fire = w.state as? FireState
                val media = w.state as? MediaState
                val game = w.state as? InternalGame
                when {
                    fire != null && fire.handleBack() -> Unit
                    // Gioco: in partita Indietro mette in pausa, in pausa riduce la finestra.
                    game != null && game.handleBack() -> Unit
                    media != null && media.fullscreen -> media.fullscreen = false
                    // Assistente che sta scrivendo: Indietro/Esc ferma la risposta.
                    (w.state as? AssistantState)?.busy == true -> (w.state as AssistantState).stop()
                    files != null && files.canGoUp() -> files.goUp()
                    (w.state as? ArchiveState)?.folder?.isNotEmpty() == true -> (w.state as ArchiveState).goUp()
                    else -> minimize(w)
                }
            }
        }
    }

    override fun home() {
        closePanels()
        val here = activeScreen?.key
        windows.filter { here == null || screenOf(it) == here }.forEach { it.minimized = true }
    }

    override fun toggleWindows() = toggleWindows(activeScreen?.key)

    /** Menu app sullo schermo [screenKey]; se è aperto sull'altro monitor si sposta qui. */
    fun toggleWindows(screenKey: String?) {
        notificationsOpen = false
        drawerOpen = !(drawerOpen && panelHere(screenKey))
        panelScreen = screenKey
        if (!drawerOpen) {
            searchQuery = ""
            searchSelection = null
        }
    }

    override fun focusedTextField(): TextTarget? = if (drawerOpen) searchTarget else pendingText

    /** true se non c'è niente da chiudere o ridurre (per uscire con Indietro sul telefono). */
    val isIdle: Boolean
        get() = !drawerOpen && !notificationsOpen && topWindow == null

    override fun openKeyboard() {
        if (drawerOpen) {
            requestKeyboard(searchTarget)
            return
        }
        val w = topWindow
        if (w == null) {
            // Desktop vuoto: la tastiera scrive nella ricerca del menu app.
            notificationsOpen = false
            drawerOpen = true
            panelScreen = activeScreen?.key
            requestKeyboard(searchTarget)
            return
        }
        when (val s = w.state) {
            is NotesState -> if (s.loaded && !s.readOnly) {
                requestKeyboard(NoteTextTarget(s))
            } else {
                noField()
            }
            // FireBrowser: scrive nel campo selezionato della pagina, altrimenti nella barra indirizzi.
            // (Il campo lo sappiamo da Gecko: niente InputConnection di prova, che lo disturbava.)
            is FireState -> {
                val tab = s.active ?: return
                requestKeyboard(if (tab.fieldFocused) tab.fieldTarget else FireUrlTarget(tab))
            }
            is AssistantState -> requestKeyboard(AssistantTextTarget(s))
            else -> noField()
        }
    }

    override fun pcKeyboardTarget(): TextTarget? {
        if (drawerOpen) return searchTarget
        return when (val s = topWindow?.state) {
            is NotesState -> if (s.loaded && !s.readOnly) NoteTextTarget(s) else null
            is FireState -> s.active?.takeIf { it.fieldFocused }?.fieldTarget
            // L'Assistente ha una riga sola: ci si scrive sempre, senza doverci cliccare.
            is AssistantState -> AssistantTextTarget(s)
            // Altre app (Terminale…): il campo su cui si è cliccato, se è ancora quello.
            else -> pendingText?.takeIf { s != null && it !== replyTarget }
        }
    }

    /**
     * Tasti dal controller o dalla tastiera PC senza un campo: al browser in primo piano
     * (scorre la pagina, video, giochi web). Il nome resta per i tasti freccia del controller.
     * Con un gioco interno in primo piano (Curva, Tondino) i tasti della tastiera PC vanno al gioco
     * come quelli della tastiera fisica: frecce/WASD, Invio/Spazio/E = A, Q = X, Shift = Y, P, Esc.
     */
    override fun arrowKey(event: android.view.KeyEvent): Boolean {
        if (drawerOpen || notificationsOpen) return false
        (topWindow?.state as? InternalGame)?.let { g ->
            if (!android.view.KeyEvent.isGamepadButton(event.keyCode)) return gameKeyboard(g, event)
        }
        val fire = topWindow?.state as? FireState ?: return false
        val tab = fire.active ?: return false
        val input = tab.session.textInput
        when (event.action) {
            android.view.KeyEvent.ACTION_DOWN -> input.onKeyDown(event.keyCode, event)
            android.view.KeyEvent.ACTION_UP -> input.onKeyUp(event.keyCode, event)
        }
        return true
    }

    override fun playPause() {
        if (drawerOpen || notificationsOpen) return
        when (val s = topWindow?.state) {
            is FireState -> s.active?.playPause()
            is MediaState -> s.playPauseRequest++
            else -> Unit
        }
    }

    /**
     * Tasti multimediali del telefono: alla finestra in primo piano se è browser o Lettore,
     * altrimenti al browser/Lettore più in alto (es. video sull'altro monitor).
     */
    override fun mediaAction(action: it.brm4t.desktopmode.desktop.MediaAction): Boolean {
        fun isMedia(w: InternalWindow) = w.state is FireState || w.state is MediaState
        val w = topWindow?.takeIf(::isMedia) ?: windows.lastOrNull(::isMedia) ?: return false
        val seek = when (action) {
            it.brm4t.desktopmode.desktop.MediaAction.PREVIOUS -> -10
            it.brm4t.desktopmode.desktop.MediaAction.NEXT -> 10
            else -> 0
        }
        when (val s = w.state) {
            is FireState -> {
                val tab = s.active ?: return false
                if (seek == 0) tab.playPause() else tab.seekBy(seek)
            }
            is MediaState -> if (seek == 0) s.playPauseRequest++ else s.seekBy(seek)
        }
        return true
    }

    /**
     * Video/audio da mostrare sul telefono (barra di avanzamento, notifica): quello che suona,
     * cercando dalla finestra in primo piano in giù; altrimenti il primo in pausa.
     */
    override fun media(): MediaEntry? {
        val ordered = (listOfNotNull(topWindow) + windows.reversed()).distinct()
        val entries = ordered.flatMap { w ->
            when (val s = w.state) {
                is FireState -> {
                    // Prima la scheda visibile, poi le altre (musica in una scheda nascosta).
                    (listOfNotNull(s.active) + s.tabs).distinct().mapNotNull { tab -> browserMedia(tab) }
                }
                is MediaState -> listOfNotNull(playerMedia(s))
                else -> emptyList()
            }
        }
        return entries.firstOrNull { it.now.playing } ?: entries.firstOrNull()
    }

    private fun browserMedia(tab: FireTab): MediaEntry? {
        val m = tab.pageMedia ?: return null
        val now = MediaNow(
            kind = MediaKind.BROWSER,
            title = m.title.ifBlank { tab.title }.ifBlank { "FireBrowser" },
            subtitle = "FireBrowser",
            playing = m.playing,
            positionMs = (m.position * 1000).toLong(),
            durationMs = (m.duration * 1000).toLong(),
            at = m.at,
            canSeek = m.duration > 0,
            tracks = false,
            volume = m.volume,
        )
        return MediaEntry(now, object : MediaControls {
            override fun playPause() = tab.playPause()
            override fun seekTo(ms: Long) = tab.seekTo(ms / 1000.0)
            override fun seekBy(ms: Long) = tab.seekBy((ms / 1000).toInt())
            override fun next() = tab.seekBy(10)
            override fun previous() = tab.seekBy(-10)
            override val volume: Float get() = m.volume
            override fun setVolume(volume: Float) = tab.setVolume(volume)
        })
    }

    private fun playerMedia(s: MediaState): MediaEntry? {
        if (s.durationMs <= 0 && !s.playing) return null
        val now = MediaNow(
            kind = MediaKind.PLAYER,
            title = s.file.nameWithoutExtension,
            subtitle = "Lettore",
            playing = s.playing,
            positionMs = s.positionMs.toLong(),
            durationMs = s.durationMs.toLong(),
            at = s.positionAt,
            canSeek = s.durationMs > 0,
            tracks = false,
            volume = s.volume,
        )
        return MediaEntry(now, object : MediaControls {
            override fun playPause() {
                s.playPauseRequest++
            }
            override fun seekTo(ms: Long) = s.seekTo(ms.toInt())
            override fun seekBy(ms: Long) = s.seekBy((ms / 1000).toInt())
            override fun next() = s.seekBy(10)
            override fun previous() = s.seekBy(-10)
            override val volume: Float get() = s.volume
            override fun setVolume(volume: Float) {
                s.volume = volume.coerceIn(0f, 1f)
            }
        })
    }

    /** Pinch sul touchpad: scatto di zoom per la pagina del browser o la foto in primo piano. */
    override fun zoom(direction: Int): Boolean {
        if (drawerOpen || notificationsOpen) return false
        return when (val s = topWindow?.state) {
            is FireState -> {
                val tab = s.active?.takeIf { !it.gameMode } ?: return false
                s.zoomStep(tab, direction)
                true
            }
            is ImageState -> s.zoomStep(direction)
            is PdfState -> s.zoomStep(direction)
            else -> false
        }
    }

    // --- Pinch continuo dal touchpad ---
    /** Foto che si sta ingrandendo e il suo zoom all'inizio del pinch. */
    private var pinchImage: ImageState? = null
    private var pinchImageBase = 1f
    /** Distanza iniziale delle dita simulate sulla pagina (null = nessun pinch sul browser). */
    private var pinchSpan: Float? = null

    override fun pinchBegin(): Boolean {
        pinchEnd()
        if (drawerOpen || notificationsOpen) return false
        return when (val s = topWindow?.state) {
            is FireState -> {
                s.active?.takeIf { !it.gameMode } ?: return false
                val b = s.pageBounds?.takeIf { it.width > 80f && it.height > 80f } ?: return false
                // Centro dello zoom: il cursore se è sulla pagina, altrimenti il centro della pagina.
                // Le due dita devono partire dentro la pagina.
                val span = minOf(START_PINCH_SPAN, b.width * 0.4f)
                val c = DesktopSession.cursor.position.takeIf { b.contains(it) } ?: b.center
                val center = androidx.compose.ui.geometry.Offset(
                    c.x.coerceIn(b.left + span / 2f + 2f, b.right - span / 2f - 2f),
                    c.y.coerceIn(b.top + 2f, b.bottom - 2f),
                )
                if (!DesktopSession.cursor.beginPinch(center, span)) return false
                pinchSpan = span
                true
            }
            is ImageState -> {
                pinchImage = s
                // Scegliendo lo sfondo il pinch cambia la dimensione del riquadro.
                pinchImageBase = if (s.cropping) s.cropScale else s.zoom
                true
            }
            else -> false
        }
    }

    override fun pinchUpdate(scale: Float) {
        pinchSpan?.let { DesktopSession.cursor.pinchTo(it * scale) }
        pinchImage?.let { img ->
            if (img.cropping) img.resizeCrop(pinchImageBase / scale) else img.zoomTo(pinchImageBase * scale)
        }
    }

    override fun pinchEnd() {
        if (pinchSpan != null) DesktopSession.cursor.endPinch()
        pinchSpan = null
        pinchImage = null
    }

    private fun noField() {
        android.widget.Toast.makeText(context, "Qui non c'è un campo di testo", android.widget.Toast.LENGTH_SHORT).show()
    }

    /** Mette in pausa le schede Gecko (es. TV scollegata) senza chiudere le finestre. */
    fun pauseAll() {
        closePanels()
        windows.forEach { w ->
            (w.state as? InternalGame)?.pause()
            (w.state as? FireState)?.tabs?.forEach { t ->
                if (t.gameMode) t.gamePad.releaseAll()
                runCatching { t.session.setActive(false) }
            }
        }
    }

    /**
     * Nessuna plancia visibile (monitor, auto, browser web, telefono): si ferma ogni player.
     * Video e musica nelle pagine del browser; il Lettore si ferma da solo (la sua vista sparisce)
     * ma non deve ripartire da solo quando la plancia torna.
     */
    fun stopAllMedia() {
        windows.forEach { w ->
            (w.state as? InternalGame)?.pause()
            (w.state as? FireState)?.tabs?.forEach { t -> if (!t.unloaded) t.pauseMedia() }
            (w.state as? MediaState)?.resumePlaying = false
        }
    }

    /** Salva in JSON le finestre aperte (posizione, schede browser, note, cartella/file). */
    fun saveState(): String {
        val arr = JSONArray()
        windows.forEach { w ->
            // Navigazione privata: non resta niente dopo la chiusura dell'app.
            if ((w.state as? FireState)?.private == true) return@forEach
            val o = JSONObject()
                .put("appId", w.appId)
                .put("x", w.x.toDouble())
                .put("y", w.y.toDouble())
                .put("width", w.width.toDouble())
                .put("height", w.height.toDouble())
                .put("minimized", w.minimized)
                .put("maximized", w.maximized)
            w.screen?.let { o.put("screen", it) }
            when (val s = w.state) {
                is FireState -> {
                    val tabs = s.toJson()
                    o.put("tabs", tabs.getJSONArray("tabs"))
                    o.put("activeTab", tabs.getInt("activeTab"))
                }
                is NotesState -> {
                    s.file?.let { o.put("file", it.absolutePath) }
                    if (s.dirty || s.file == null) {
                        o.put("dirty", s.dirty)
                        if (s.text.length <= MAX_SAVED_NOTE_CHARS) o.put("text", s.text)
                    }
                }
                is FilesState -> o.put("dir", s.dir.absolutePath)
                is ImageState -> o.put("file", s.current.absolutePath)
                is MediaState -> o.put("file", s.file.absolutePath).put("position", s.resumeMs)
                is PdfState -> o.put("file", s.file.absolutePath).put("page", s.page).put("zoom", s.zoom.toDouble())
                is ArchiveState -> o.put("file", s.file.absolutePath).put("folder", s.folder)
                // Tondino: la partita in corso (le partite durano vari giorni di gioco).
                is TondinoGame -> s.toJson()?.let { o.put("game", it) }
            }
            arr.put(o)
        }
        return arr.toString()
    }

    /** Ripristina le finestre salvate dopo un riavvio dell'app. */
    fun restoreState(json: String?) {
        if (json.isNullOrBlank()) return
        runCatching {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val appId = o.optString("appId")
                val state: Any = when (appId) {
                    APP_FIRE -> {
                        val fs = FireState(context, this)
                        if (!fs.restoreTabs(o)) fs.newTab(DesktopSession.lastBrowserUrl, open = true, desktop = true)
                        fs
                    }
                    APP_FILES -> FilesState().apply {
                        val dirPath = o.optString("dir")
                        if (dirPath.isNotBlank()) {
                            File(dirPath).takeIf { it.isDirectory }?.let { dir = it }
                        }
                    }
                    APP_NOTES -> {
                        val path = o.optString("file").takeIf { it.isNotBlank() }
                        val f = path?.let(::File)?.takeIf { it.isFile }
                        NotesState(f).apply {
                            if (o.has("text")) {
                                text = o.optString("text")
                                dirty = o.optBoolean("dirty", false)
                                loaded = true
                            }
                        }
                    }
                                APP_KART -> KartGame(context)
                    APP_TONDINO -> TondinoGame().apply { o.optJSONObject("game")?.let { restore(it) } }
                    APP_SCREENS, APP_TASKS, APP_MINIAPPS -> Unit
                    // Il terminale riparte pulito (non salviamo l'output).
                    APP_TERMINAL -> TerminalState()
                    // Anche la chat riparte vuota (la conversazione stava nella memoria del modello).
                    APP_ASSISTANT -> AssistantState()
                    APP_IMAGE -> {
                        val f = o.optString("file").takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
                            ?: continue
                        ImageState(f)
                    }
                    APP_MEDIA -> {
                        val f = o.optString("file").takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
                            ?: continue
                        // Riprende dal punto salvato, in pausa (non parte da solo riaprendo l'app).
                        MediaState(f).apply {
                            resumeMs = o.optInt("position", 0)
                            resumePlaying = false
                        }
                    }
                    APP_PDF -> {
                        val f = o.optString("file").takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
                            ?: continue
                        PdfState(f).apply {
                            page = o.optInt("page", 0)
                            zoom = o.optDouble("zoom", 1.0).toFloat()
                        }
                    }
                    APP_ARCHIVE -> {
                        val f = o.optString("file").takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
                            ?: continue
                        ArchiveState(f).apply { folder = o.optString("folder") }
                    }
                    // Web app: si riapre com'era (se nel frattempo non è stata eliminata).
                    else -> {
                        val app = WebApps.byAppId(appId) ?: continue
                        FireState(context, this, webApp = app).apply {
                            if (!restoreTabs(o)) newTab(app.startUrl)
                        }
                    }
                }
                val w = InternalWindow(nextId++, appId, state).apply {
                    x = o.optDouble("x", 0.0).toFloat()
                    y = o.optDouble("y", 0.0).toFloat()
                    width = o.optDouble("width", 800.0).toFloat()
                    height = o.optDouble("height", 600.0).toFloat()
                    minimized = o.optBoolean("minimized", false)
                    maximized = o.optBoolean("maximized", true)
                    screen = o.optString("screen").takeIf { it.isNotBlank() }
                }
                windows.add(w)
            }
        }
    }

    private companion object {
        const val MAX_SAVED_NOTE_CHARS = 256 * 1024
        /** Distanza iniziale (pixel del monitor) delle due dita simulate per il pinch sulla pagina. */
        const val START_PINCH_SPAN = 320f
        /** Pausa fra la chiusura della vista sul vecchio schermo e l'apertura sul nuovo. */
        const val TRANSFER_DELAY_MS = 80L
        /** Monitor scollegato: tempo per chiudere la sua plancia prima di mostrare le finestre altrove. */
        const val DETACH_DELAY_MS = 150L

        /** Tasti di movimento dei giochi interni dalla tastiera fisica: WASD e frecce. */
        val GAME_UP = setOf(android.view.KeyEvent.KEYCODE_W, android.view.KeyEvent.KEYCODE_DPAD_UP)
        val GAME_DOWN = setOf(android.view.KeyEvent.KEYCODE_S, android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        val GAME_LEFT = setOf(android.view.KeyEvent.KEYCODE_A, android.view.KeyEvent.KEYCODE_DPAD_LEFT)
        val GAME_RIGHT = setOf(android.view.KeyEvent.KEYCODE_D, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
    }
}
