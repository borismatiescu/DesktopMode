package it.brm4t.desktopmode.desktop

import android.content.pm.ActivityInfo
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import it.brm4t.desktopmode.data.AppInfo
import it.brm4t.desktopmode.data.AppRepository
import it.brm4t.desktopmode.shizuku.AutoPermissions
import it.brm4t.desktopmode.shizuku.ResolutionControl
import it.brm4t.desktopmode.shizuku.ShizukuShell
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/** Stato condiviso tra trackpad (telefono), desktop (monitor) e servizio di accessibilità. */
object DesktopSession {
    val cursor = CursorController(acceptsRemote = true)

    /** Mouse esterno collegato al telefono: muove il cursore sulla TV. */
    val mouse = ExternalMouse(cursor)
    /** Controller (gamepad) in modalità Internal Apps. */
    val gamepad = GamepadInput(cursor)

    /** Incrementato per chiudere il pannello tastiera del telefono (es. clic fuori dalla barra indirizzi). */
    var keyboardCloseRequest by mutableStateOf(0)

    var apps by mutableStateOf<List<AppInfo>>(emptyList())
        private set

    /** Display su cui è attualmente aperta la DesktopActivity. */
    var desktopDisplayId by mutableStateOf<Int?>(null)

    /** Non null quando il servizio di accessibilità è attivo. */
    var systemControl by mutableStateOf<SystemControl?>(null)

    /**
     * true quando il focus di input potrebbe essere passato al telefono
     * (es. l'utente è tornato su DesktopMode dal telefono o ha usato la tastiera).
     * In quel caso prima di "Indietro" riportiamo il focus sullo schermo esterno.
     */
    var externalFocusLost = true

    /** true = lo schermo esterno duplica il telefono (nessun desktop, nessun cursore). */
    var mirroring by mutableStateOf(false)
        private set

    private var desktopActivity: WeakReference<Activity>? = null

    /** App aperte sullo schermo esterno (dalla più in alto), aggiornate dal servizio. */
    var openWindows by mutableStateOf<List<OpenWindow>>(emptyList())

    /** Menu app (tasto Home della taskbar) aperto. */
    var drawerOpen by mutableStateOf(false)

    /** Pannello notifiche (campanella della taskbar) aperto. */
    var notificationsOpen by mutableStateOf(false)

    // --- Notifiche e musica (dal DesktopNotificationListener) ---
    var notifications by mutableStateOf<List<DesktopNotification>>(emptyList())
    var nowPlaying by mutableStateOf<NowPlaying?>(null)
    /** Non null quando l'accesso alle notifiche è concesso e il servizio è collegato. */
    var notificationControl by mutableStateOf<NotificationControl?>(null)

    /** Notifica appena arrivata da mostrare come popup sul monitor (null = nessuno). */
    var notificationPopup by mutableStateOf<DesktopNotification?>(null)

    /** Nuova notifica (telefono o sito): popup in stile Windows, se non è attivo "Non disturbare". */
    fun showNotificationPopup(n: DesktopNotification) {
        if (!ScreenLayout.notificationPopups || presentationHost == null) return
        notificationPopup = n
    }

    /** Testo di ricerca del menu app, scritto dalla tastiera del telefono. */
    var searchQuery by mutableStateOf("")
    /** Cursore/selezione nella ricerca del menu app mentre si scrive dal telefono. */
    var searchSelection by mutableStateOf<Pair<Int, Int>?>(null)

    /** Incrementato quando sul monitor si clicca la ricerca: il telefono apre la tastiera. */
    var keyboardRequest by mutableStateOf(0)

    /** Incrementato quando il campo sul monitor perde il focus: il telefono chiude la tastiera. */
    var keyboardDismiss by mutableStateOf(0)

    /** App aperte dal desktop in questa sessione, dalla più recente (max 8). */
    private var recentPackages by mutableStateOf<List<String>>(emptyList())

    fun noteLaunched(packageName: String) {
        recentPackages = (listOf(packageName) + (recentPackages - packageName)).take(8)
    }

    /**
     * App da mostrare nella taskbar: quelle visibili sul monitor (la prima è quella attiva)
     * seguite da quelle aperte di recente, che a schermo intero restano nascoste dietro.
     */
    fun taskbarApps(): List<OpenWindow> {
        val visible = openWindows
        val visiblePackages = visible.map { it.packageName }.toSet()
        return visible + recentPackages.filter { it !in visiblePackages }.map { OpenWindow("", it) }
    }

    suspend fun refreshApps(context: Context) {
        init(context)
        apps = AppRepository.loadApps(context.applicationContext)
    }

    // --- Icone sul desktop (salvate nelle SharedPreferences) ---

    /** Componenti ("pacchetto/activity") delle app sul desktop, in ordine. */
    var pinned by mutableStateOf<List<String>>(emptyList())
        private set
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("desktop", Context.MODE_PRIVATE)
        prefs = p
        pinned = p.getString(KEY_PINNED, "").orEmpty().split('\n').filter { it.isNotBlank() }
        loadStartPrefs(p)
        pcKeyboard = p.getBoolean(KEY_PC_KEYBOARD, true)
        mediaKeysOpen = p.getBoolean(KEY_MEDIA_KEYS_OPEN, false)
        loadWidgets()
        ScreenLayout.init(p)
        ScreenLayout.attach(context)
        DisplaySettings.init(p)
        preferredMode = runCatching { CastMode.valueOf(p.getString(KEY_MODE, null) ?: "") }
            .getOrDefault(CastMode.APPS)
        it.brm4t.desktopmode.shizuku.AdvancedPrefs.init(p)
        it.brm4t.desktopmode.presentation.WebApps.init(context.applicationContext, p)
        it.brm4t.desktopmode.presentation.PadSettings.init(p)
        it.brm4t.desktopmode.ai.AiSettings.init(p)
        it.brm4t.desktopmode.ai.AiChats.init(context)
        // Nome nei giochi letto qui (thread principale): il getter playerName resta in sola lettura.
        partyName = p.getString(KEY_PARTY_NAME, "").orEmpty()
        PadDevices.listen(context)
        initAdvanced(context.applicationContext)
        TempFiles.cleanOld(context)
    }

    /**
     * Funzioni avanzate (opzionali): collegamento a Shizuku se presente. A ogni collegamento
     * riapplichiamo le risoluzioni scelte e, se MIUI l'ha spenta, riattiviamo l'accessibilità.
     */
    private fun initAdvanced(app: Context) {
        val scope = MainScope()
        ShizukuShell.init(app)
        // Anche senza Shizuku, se WRITE_SECURE_SETTINGS è stato concesso una volta (adb).
        scope.launch { AutoPermissions.restoreAccessibilityIfPossible(app) }
        ShizukuShell.onEachReady {
            scope.launch {
                AutoPermissions.restoreAccessibilityIfPossible(app)
                ResolutionControl.applyAll(app)
            }
        }
    }

    fun isPinned(app: AppInfo) = app.key in pinned

    fun togglePin(app: AppInfo) {
        pinned = if (isPinned(app)) pinned - app.key else pinned + app.key
        savePinned()
    }

    /** Sposta l'icona di [delta] posizioni (-1 = prima, +1 = dopo). */
    fun movePinned(app: AppInfo, delta: Int) {
        val from = pinned.indexOf(app.key)
        val to = from + delta
        if (from < 0 || to !in pinned.indices) return
        pinned = pinned.toMutableList().apply { add(to, removeAt(from)) }
        savePinned()
    }

    /** Le app sul desktop, nell'ordine scelto (ignora quelle disinstallate). */
    fun pinnedApps(): List<AppInfo> {
        val byKey = apps.associateBy { it.key }
        return pinned.mapNotNull { byKey[it] }
    }

    private fun savePinned() {
        prefs?.edit()?.putString(KEY_PINNED, pinned.joinToString("\n"))?.apply()
    }

    private const val KEY_PINNED = "pinned"

    // --- Menu Start: app fissate e file aperti di recente ---

    /** App fissate nel menu Start (chiavi AppInfo.key), in ordine; null = mai scelte (le prime app). */
    var startPins by mutableStateOf<List<String>?>(null)
        private set

    /** Fissa o togli [key] dal menu Start; [current] = l'elenco mostrato ora (serve la prima volta). */
    fun toggleStartPin(key: String, current: List<String>) {
        val list = startPins ?: current
        startPins = if (key in list) list - key else list + key
        saveStartPins()
    }

    /** Porta [key] all'inizio delle app fissate. */
    fun moveStartPinFirst(key: String, current: List<String>) {
        val list = startPins ?: current
        startPins = listOf(key) + (list - key)
        saveStartPins()
    }

    private fun saveStartPins() {
        prefs?.edit()?.putString(KEY_START_PINS, startPins.orEmpty().joinToString("\n"))?.apply()
    }

    /** File aperti di recente dal desktop (percorso, quando), dal più recente. */
    data class RecentFile(val path: String, val time: Long)

    var recentFiles by mutableStateOf<List<RecentFile>>(emptyList())
        private set

    fun addRecentFile(path: String) {
        recentFiles = (listOf(RecentFile(path, System.currentTimeMillis())) + recentFiles.filterNot { it.path == path })
            .take(MAX_RECENT_FILES)
        prefs?.edit()?.putString(KEY_RECENT_FILES, recentFiles.joinToString("\n") { "${it.time}\t${it.path}" })?.apply()
    }

    private fun loadStartPrefs(p: SharedPreferences) {
        startPins = p.getString(KEY_START_PINS, null)?.split('\n')?.filter { it.isNotBlank() }
        recentFiles = p.getString(KEY_RECENT_FILES, "").orEmpty().split('\n').mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else line.substring(0, tab).toLongOrNull()?.let { RecentFile(line.substring(tab + 1), it) }
        }
    }

    private const val KEY_START_PINS = "start_pins"
    private const val KEY_RECENT_FILES = "recent_files"
    private const val MAX_RECENT_FILES = 12

    // --- Widget sul desktop (id assegnati dall'AppWidgetHost) ---

    var widgetIds by mutableStateOf<List<Int>>(emptyList())
        private set

    private fun loadWidgets() {
        widgetIds = prefs?.getString(KEY_WIDGETS, "").orEmpty()
            .split(',').mapNotNull { it.toIntOrNull() }
    }

    fun addWidget(id: Int) {
        if (id in widgetIds) return
        widgetIds = widgetIds + id
        saveWidgets()
    }

    fun removeWidget(id: Int) {
        widgetIds = widgetIds - id
        saveWidgets()
    }

    fun moveWidget(id: Int, delta: Int) {
        val from = widgetIds.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in widgetIds.indices) return
        widgetIds = widgetIds.toMutableList().apply { add(to, removeAt(from)) }
        saveWidgets()
    }

    private fun saveWidgets() {
        prefs?.edit()?.putString(KEY_WIDGETS, widgetIds.joinToString(","))?.apply()
    }

    private const val KEY_WIDGETS = "widgets"

    fun registerDesktop(activity: Activity) {
        desktopActivity = WeakReference(activity)
    }

    fun unregisterDesktop(activity: Activity) {
        if (desktopActivity?.get() === activity) desktopActivity = null
    }

    /** Chiude il desktop "vero" (modalità App), ad es. passando alla Presentazione. */
    fun closeDesktopActivity() {
        desktopActivity?.get()?.finish()
        desktopActivity = null
    }

    // --- "Lancia su telefono": usa la stessa plancia (finestre, schede) della Presentazione ---

    private var phoneDesktop: WeakReference<Activity>? = null
    private var afterPhoneDesktopClosed: (() -> Unit)? = null

    /**
     * L'utente sta usando la plancia sul telefono (non l'ha chiusa lui): riaprendo l'app ci torna.
     * Salvato, così vale anche dopo che Android ha chiuso l'app.
     */
    var phoneDesktopWanted: Boolean
        get() = prefs?.getBoolean(KEY_PHONE_DESKTOP, false) ?: false
        set(value) {
            prefs?.edit()?.putBoolean(KEY_PHONE_DESKTOP, value)?.apply()
        }

    val phoneDesktopOpen: Boolean get() = phoneDesktop?.get() != null

    fun registerPhoneDesktop(activity: Activity) {
        phoneDesktop = WeakReference(activity)
    }

    fun unregisterPhoneDesktop(activity: Activity) {
        if (phoneDesktop?.get() !== activity) return
        phoneDesktop = null
        val then = afterPhoneDesktopClosed ?: return
        afterPhoneDesktopClosed = null
        // Dopo la distruzione: le viste Gecko del telefono sono già state staccate.
        android.os.Handler(android.os.Looper.getMainLooper()).post(then)
    }

    /**
     * Chiude la plancia del telefono (es. si collega un monitor) e poi esegue [then].
     * False se non era aperta. Una sessione Gecko non può stare in due viste: il monitor
     * mostra le finestre solo dopo che il telefono le ha rilasciate.
     */
    fun closePhoneDesktop(then: () -> Unit): Boolean {
        val a = phoneDesktop?.get() ?: return false
        afterPhoneDesktopClosed = then
        if (!a.isFinishing) a.finish()
        return true
    }

    /** Plancia del telefono a schermo (tra onStart e onStop di PhoneDesktopActivity). */
    var phoneDesktopVisible = false
        set(value) {
            field = value
            if (!value) scheduleMediaStopCheck()
        }

    private val mediaStopHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val mediaStopCheck = Runnable {
        if (presentationHost == null && !phoneDesktopVisible) savedPresentation?.stopAllMedia()
    }

    /**
     * Una plancia si è chiusa o è sparita: se fra poco non ce n'è nessun'altra visibile (monitor,
     * auto, browser web, telefono) si ferma ogni player. L'attesa serve ai passaggi da una
     * modalità all'altra (telefono → monitor, cambio di misura del browser web), in cui per un
     * attimo nessuna plancia è aperta.
     */
    fun scheduleMediaStopCheck() {
        mediaStopHandler.removeCallbacks(mediaStopCheck)
        mediaStopHandler.postDelayed(mediaStopCheck, MEDIA_STOP_DELAY_MS)
    }

    private const val MEDIA_STOP_DELAY_MS = 3_000L

    private const val KEY_PHONE_DESKTOP = "phone_desktop"

    /**
     * Torna al mirroring: lo schermo esterno duplica il telefono quando non ha
     * contenuti propri, quindi spostiamo le app sul telefono, chiudiamo il desktop
     * e togliamo il cursore.
     */
    fun enterMirroring() {
        mirroring = true
        systemControl?.moveAppsToPhone()
        desktopActivity?.get()?.finish()
        desktopActivity = null
        cursor.setDisplay(null, IntSize.Zero)
    }

    fun exitMirroring() {
        mirroring = false
        mirrorOnlyDisplay = false
        externalFocusLost = true
    }

    /** true se lo schermo esterno ha rifiutato il desktop (accetta solo la duplicazione). */
    var mirrorOnlyDisplay by mutableStateOf(false)
        private set

    // --- Modalità: app sulla TV oppure Presentazione (plancia + app interne) ---

    /** Scelta dell'utente (salvata). */
    var preferredMode by mutableStateOf(CastMode.APPS)
        private set

    /** true se lo schermo attuale non accetta app: si usa la Presentazione. */
    var appsRejected by mutableStateOf(false)
        private set

    val effectiveMode: CastMode
        get() = if (appsRejected) CastMode.PRESENTATION else preferredMode

    /** Non null mentre la Presentazione è visibile sullo schermo esterno. */
    var presentationHost by mutableStateOf<PresentationHost?>(null)

    fun setMode(mode: CastMode) {
        preferredMode = mode
        if (mode == CastMode.APPS) appsRejected = false
        prefs?.edit()?.putString(KEY_MODE, mode.name)?.apply()
    }

    /** Nuovo schermo collegato: riproviamo la modalità scelta. */
    fun resetRejection() {
        appsRejected = false
    }

    /**
     * Il desktop non può aprirsi sullo schermo esterno (es. HDMI "duplica" o Chromecast):
     * passiamo alla Presentazione, che funziona su tutti gli schermi.
     */
    fun onExternalDisplayRejected() {
        appsRejected = true
    }

    /** Indietro dal telefono: alla Presentazione se attiva, altrimenti all'app sulla TV. */
    fun backFromPhone() {
        presentationHost?.back() ?: systemControl?.backFromPhone()
    }

    private const val KEY_MODE = "mode"

    /**
     * Orientamento del telefono scelto nelle impostazioni (⚙): una costante di ActivityInfo
     * (libero, orizzontale col sensore, oppure bloccato a 0°, 90°, 180°, 270°). Resta scelto
     * anche scollegando la TV e riaprendo l'app. Chi aveva il vecchio tasto ↻ acceso parte in orizzontale.
     */
    var orientation: Int
        get() {
            val p = prefs ?: return ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (p.contains(KEY_ORIENTATION)) return p.getInt(KEY_ORIENTATION, ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
            return if (p.getBoolean(KEY_LANDSCAPE, false)) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        set(value) {
            prefs?.edit()?.putInt(KEY_ORIENTATION, value)?.apply()
        }

    /**
     * Pad a tutto schermo aperto (formato Xbox, pad di navigazione): telefono in orizzontale finché
     * resta aperto, qualunque sia [orientation]. null = vale la scelta delle impostazioni.
     */
    var padOrientation: Int? = null

    /** Orientamento da applicare ora: quello del pad aperto, altrimenti quello delle impostazioni. */
    val wantedOrientation: Int get() = padOrientation ?: orientation

    private const val KEY_LANDSCAPE = "landscape_lock"
    private const val KEY_ORIENTATION = "orientation"

    /**
     * Tastiera del trackpad: true = tastiera PC integrata (Esc, Tab, Ctrl, Alt, frecce, F1–F12),
     * false = tastiera di Android. Si sceglie tenendo premuto il tasto Tastiera.
     * Di serie quella PC (le nuove installazioni partivano con quella di Android); chi l'ha già
     * scelta tiene la sua scelta.
     */
    var pcKeyboard by mutableStateOf(true)
        private set

    fun choosePcKeyboard(value: Boolean) {
        pcKeyboard = value
        prefs?.edit()?.putBoolean(KEY_PC_KEYBOARD, value)?.apply()
    }

    private const val KEY_PC_KEYBOARD = "pc_keyboard"

    /** Riga del lettore/tasti multimediali (♪) aperta sopra il touchpad: resta come la si lascia. */
    var mediaKeysOpen by mutableStateOf(false)
        private set

    fun chooseMediaKeysOpen(value: Boolean) {
        mediaKeysOpen = value
        prefs?.edit()?.putBoolean(KEY_MEDIA_KEYS_OPEN, value)?.apply()
    }

    private const val KEY_MEDIA_KEYS_OPEN = "media_keys_open"

    // --- Browser interno: riapre l'ultima pagina visitata ---

    var lastBrowserUrl: String?
        get() = prefs?.getString(KEY_LAST_URL, null)
        set(value) {
            prefs?.edit()?.putString(KEY_LAST_URL, value)?.apply()
        }

    private const val KEY_LAST_URL = "last_browser_url"

    // --- Preferiti del browser (salvati come JSON) ---

    data class Bookmark(val title: String, val url: String)

    var bookmarks by mutableStateOf<List<Bookmark>>(emptyList())
        private set
    private var bookmarksLoaded = false

    fun loadBookmarks() {
        if (bookmarksLoaded) return
        bookmarksLoaded = true
        val json = prefs?.getString(KEY_BOOKMARKS, null) ?: return
        bookmarks = runCatching {
            val arr = org.json.JSONArray(json)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Bookmark(o.optString("title"), o.optString("url"))
            }
        }.getOrDefault(emptyList())
    }

    fun isBookmarked(url: String) = bookmarks.any { it.url == url }

    fun toggleBookmark(title: String, url: String) {
        if (url.isBlank()) return
        bookmarks = if (isBookmarked(url)) {
            bookmarks.filterNot { it.url == url }
        } else {
            bookmarks + Bookmark(title.ifBlank { url }, url)
        }
        val arr = org.json.JSONArray()
        bookmarks.forEach { arr.put(org.json.JSONObject().put("title", it.title).put("url", it.url)) }
        prefs?.edit()?.putString(KEY_BOOKMARKS, arr.toString())?.apply()
    }

    private const val KEY_BOOKMARKS = "bookmarks"

    /** Barra dei preferiti sotto la barra degli indirizzi (mostra/nascondi dal menu ⚙). */
    var bookmarksBarVisible by mutableStateOf(false)
        private set
    private var bookmarksBarLoaded = false

    fun loadBookmarksBar() {
        if (bookmarksBarLoaded) return
        bookmarksBarLoaded = true
        bookmarksBarVisible = prefs?.getBoolean(KEY_BOOKMARKS_BAR, false) ?: false
    }

    fun setBookmarksBar(visible: Boolean) {
        bookmarksBarLoaded = true
        bookmarksBarVisible = visible
        prefs?.edit()?.putBoolean(KEY_BOOKMARKS_BAR, visible)?.apply()
    }

    private const val KEY_BOOKMARKS_BAR = "bookmarks_bar"

    // --- Statistiche dei consumi (app Attività → Consumi) ---

    /** Registrazione dei consumi per funzione (EnergyRecorder): spenta finché l'utente non la accende. */
    var energyLog by mutableStateOf(false)
        private set
    private var energyLogLoaded = false

    fun loadEnergyLog(): Boolean {
        if (!energyLogLoaded) {
            energyLogLoaded = true
            energyLog = prefs?.getBoolean(KEY_ENERGY_LOG, false) ?: false
        }
        return energyLog
    }

    fun saveEnergyLog(on: Boolean) {
        energyLogLoaded = true
        energyLog = on
        prefs?.edit()?.putBoolean(KEY_ENERGY_LOG, on)?.apply()
    }

    private const val KEY_ENERGY_LOG = "energy_log"

    /** Capacità della batteria stimata (mAh) dall'ultima lettura buona: per le percentuali dei Consumi. */
    fun loadBatteryCapacityMah(): Float = prefs?.getFloat(KEY_BATTERY_CAPACITY, 0f) ?: 0f

    fun saveBatteryCapacityMah(mah: Float) {
        prefs?.edit()?.putFloat(KEY_BATTERY_CAPACITY, mah)?.apply()
    }

    private const val KEY_BATTERY_CAPACITY = "battery_capacity_mah"

    // --- FireBrowser: motore di ricerca e tema dei siti ---

    /** Motore di ricerca scelto (nome dell'enum SearchEngine; null = Google). */
    var searchEngine by mutableStateOf<String?>(null)
        private set
    private var searchEngineLoaded = false

    fun loadSearchEngine(): String? {
        if (!searchEngineLoaded) {
            searchEngineLoaded = true
            searchEngine = prefs?.getString(KEY_SEARCH_ENGINE, null)
        }
        return searchEngine
    }

    fun chooseSearchEngine(id: String) {
        searchEngineLoaded = true
        searchEngine = id
        prefs?.edit()?.putString(KEY_SEARCH_ENGINE, id)?.apply()
    }

    /** Tema chiesto ai siti: 0 = come il sistema, 1 = chiaro, 2 = scuro. */
    var siteColorScheme by mutableStateOf(0)
        private set
    private var colorSchemeLoaded = false

    fun loadSiteColorScheme(): Int {
        if (!colorSchemeLoaded) {
            colorSchemeLoaded = true
            siteColorScheme = prefs?.getInt(KEY_SITE_SCHEME, 0) ?: 0
        }
        return siteColorScheme
    }

    fun chooseSiteColorScheme(value: Int) {
        colorSchemeLoaded = true
        siteColorScheme = value
        prefs?.edit()?.putInt(KEY_SITE_SCHEME, value)?.apply()
    }

    /** Ordinamento del gestore file: "name", "date" o "size"; [filesSortDesc] = al contrario. */
    var filesSort by mutableStateOf("name")
        private set
    var filesSortDesc by mutableStateOf(false)
        private set
    private var filesSortLoaded = false

    fun loadFilesSort() {
        if (filesSortLoaded) return
        filesSortLoaded = true
        filesSort = prefs?.getString(KEY_FILES_SORT, null) ?: "name"
        filesSortDesc = prefs?.getBoolean(KEY_FILES_SORT_DESC, false) ?: false
    }

    fun chooseFilesSort(key: String, desc: Boolean) {
        filesSortLoaded = true
        filesSort = key
        filesSortDesc = desc
        prefs?.edit()?.putString(KEY_FILES_SORT, key)?.putBoolean(KEY_FILES_SORT_DESC, desc)?.apply()
    }

    private const val KEY_SEARCH_ENGINE = "browser_search_engine"
    private const val KEY_SITE_SCHEME = "browser_site_scheme"
    private const val KEY_FILES_SORT = "files_sort"
    private const val KEY_FILES_SORT_DESC = "files_sort_desc"

    // --- Cronologia del browser (salvata come JSON, dalla più recente) ---

    data class HistoryEntry(val title: String, val url: String, val time: Long)

    var history by mutableStateOf<List<HistoryEntry>>(emptyList())
        private set
    private var historyLoaded = false

    fun loadHistory() {
        if (historyLoaded) return
        historyLoaded = true
        val json = prefs?.getString(KEY_HISTORY, null) ?: return
        history = runCatching {
            val arr = org.json.JSONArray(json)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                HistoryEntry(o.optString("title"), o.optString("url"), o.optLong("time"))
            }
        }.getOrDefault(emptyList())
    }

    /** Pagina visitata: va in cima (una sola voce per indirizzo). */
    fun addHistory(url: String, title: String) {
        if (!url.startsWith("http")) return
        loadHistory()
        val old = history.firstOrNull { it.url == url }
        val entry = HistoryEntry(title.ifBlank { old?.title.orEmpty() }, url, System.currentTimeMillis())
        history = (listOf(entry) + history.filterNot { it.url == url }).take(MAX_HISTORY)
        saveHistory()
    }

    fun setHistoryTitle(url: String, title: String) {
        if (title.isBlank()) return
        loadHistory()
        val entry = history.firstOrNull { it.url == url } ?: return
        if (entry.title == title) return
        history = history.map { if (it.url == url) it.copy(title = title) else it }
        saveHistory()
    }

    fun removeHistory(url: String) {
        history = history.filterNot { it.url == url }
        saveHistory()
    }

    fun clearHistory() {
        history = emptyList()
        saveHistory()
    }

    private fun saveHistory() {
        val arr = org.json.JSONArray()
        history.forEach {
            arr.put(org.json.JSONObject().put("title", it.title).put("url", it.url).put("time", it.time))
        }
        prefs?.edit()?.putString(KEY_HISTORY, arr.toString())?.apply()
    }

    private const val KEY_HISTORY = "browser_history"
    private const val MAX_HISTORY = 500

    // --- Zoom delle pagine, ricordato per sito ---

    private var siteZooms: MutableMap<String, Float>? = null

    private fun zooms(): MutableMap<String, Float> = siteZooms ?: mutableMapOf<String, Float>().also { map ->
        siteZooms = map
        runCatching {
            val o = org.json.JSONObject(prefs?.getString(KEY_ZOOM, null) ?: "{}")
            o.keys().forEach { map[it] = o.getDouble(it).toFloat() }
        }
    }

    fun siteZoom(host: String?): Float = host?.let { zooms()[it] } ?: 1f

    /** Siti dove FireBrowser apre direttamente la modalità gioco (controller = tastiera / Gamepad API). */
    private var gameSites: Set<String>? = null

    private fun gameSites(): Set<String> = gameSites
        ?: (prefs?.getStringSet(KEY_GAME_SITES, emptySet())?.toSet() ?: emptySet()).also { gameSites = it }

    fun siteGameMode(host: String?): Boolean = host != null && host in gameSites()

    fun setSiteGameMode(host: String?, on: Boolean) {
        if (host == null) return
        val s = if (on) gameSites() + host else gameSites() - host
        gameSites = s
        prefs?.edit()?.putStringSet(KEY_GAME_SITES, s)?.apply()
    }

    private const val KEY_GAME_SITES = "browser_game_sites"

    // --- Il tuo nome nei giochi (feste delle mini-app, Curva, pad del telefono) ---

    /** Nome scelto nel ⚙ del telefono (vuoto = "Tu"). Al massimo 12 caratteri, come quelli degli amici. */
    var partyName by mutableStateOf("")
        private set
    /**
     * Il nome da mostrare: quello scelto o "Tu". Solo lettura (si legge anche dal thread del server
     * della festa): il valore salvato lo carica [init].
     */
    val playerName: String
        get() = partyName.ifBlank { "Tu" }

    fun choosePartyName(name: String) {
        partyName = it.brm4t.desktopmode.web.PartySeats.cleanName(name)
        prefs?.edit()?.putString(KEY_PARTY_NAME, partyName)?.apply()
        // Il pad del telefono già dentro una festa cambia nome subito.
        it.brm4t.desktopmode.web.Party.renamePhone(playerName)
    }

    private const val KEY_PARTY_NAME = "party_name"

    // --- Controller "esterni": giocatori a parte nelle pagine (vedi PadDevices) ---

    /**
     * Descrittori ([android.view.InputDevice.getDescriptor], stabili fra un collegamento e l'altro)
     * dei controller scelti come giocatori esterni nel ⚙ del telefono. Gli altri sono "interni".
     */
    var externalPads by mutableStateOf<Set<String>>(emptySet())
        private set
    private var externalPadsLoaded = false

    fun loadExternalPads(): Set<String> {
        if (!externalPadsLoaded) {
            externalPadsLoaded = true
            externalPads = prefs?.getStringSet(KEY_EXTERNAL_PADS, emptySet()).orEmpty().toSet()
        }
        return externalPads
    }

    fun setExternalPad(descriptor: String, external: Boolean) {
        val s = if (external) loadExternalPads() + descriptor else loadExternalPads() - descriptor
        externalPads = s
        prefs?.edit()?.putStringSet(KEY_EXTERNAL_PADS, s)?.apply()
    }

    private const val KEY_EXTERNAL_PADS = "external_pads"

    fun setSiteZoom(host: String?, zoom: Float) {
        if (host == null) return
        val map = zooms()
        if (zoom == 1f) map.remove(host) else map[host] = zoom
        val o = org.json.JSONObject()
        map.forEach { (k, v) -> o.put(k, v.toDouble()) }
        prefs?.edit()?.putString(KEY_ZOOM, o.toString())?.apply()
    }

    private const val KEY_ZOOM = "site_zoom"

    // --- Siti a cui l'utente ha permesso i popup ---

    var popupAllowedHosts by mutableStateOf<Set<String>>(emptySet())
        private set
    private var popupsLoaded = false

    fun isPopupAllowed(host: String?): Boolean {
        if (!popupsLoaded) {
            popupsLoaded = true
            popupAllowedHosts = prefs?.getStringSet(KEY_POPUPS, emptySet()).orEmpty().toSet()
        }
        return host != null && host in popupAllowedHosts
    }

    fun setPopupAllowed(host: String, allowed: Boolean) {
        isPopupAllowed(host) // carica
        popupAllowedHosts = if (allowed) popupAllowedHosts + host else popupAllowedHosts - host
        prefs?.edit()?.putStringSet(KEY_POPUPS, popupAllowedHosts)?.apply()
    }

    private const val KEY_POPUPS = "popup_allowed"

    // --- Stato della modalità Presentazione: sopravvive a scollegamento TV e riavvio ---

    @SuppressLint("StaticFieldLeak") // Usa applicationContext, nessun leak di Activity.
    private var savedPresentation: it.brm4t.desktopmode.presentation.PresentationController? = null

    fun obtainPresentation(context: Context): it.brm4t.desktopmode.presentation.PresentationController {
        init(context)
        return savedPresentation ?: it.brm4t.desktopmode.presentation.PresentationController(context.applicationContext).also {
            it.restoreState(prefs?.getString(KEY_PRESENTATION_STATE, null))
            savedPresentation = it
        }
    }

    fun pausePresentation() {
        savedPresentation?.pauseAll()
        savePresentation()
        scheduleMediaStopCheck()
    }

    /** Tutte le plance chiuse: nessun monitor registrato (le finestre ricordano il loro schermo). */
    fun detachPresentationScreens() {
        savedPresentation?.detachAllScreens()
    }

    /** [sync] = scrive su disco prima di tornare (prima di chiudere il processo, vedi RestartActivity). */
    fun savePresentation(sync: Boolean = false) {
        // Backup appena importato: il processo sta per chiudersi e lo stato in memoria (quello
        // vecchio) non deve sovrascrivere quello importato.
        if (saveFrozen) return
        val json = savedPresentation?.saveState()
        val editor = prefs?.edit() ?: return
        if (json != null) editor.putString(KEY_PRESENTATION_STATE, json)
        // commit() riscrive tutto il file "desktop", comprese le modifiche ancora in coda con apply().
        if (sync) editor.commit() else if (json != null) editor.apply()
    }

    private const val KEY_PRESENTATION_STATE = "presentation_state"

    /** Vedi [DesktopBackup.import]: da qui al riavvio non si salva più niente. */
    @Volatile
    var saveFrozen = false

    // Salvataggio automatico poco dopo ogni cambiamento (non solo all'uscita):
    // se Android chiude l'app di colpo, alla riapertura ritroviamo le pagine giuste.
    private val saveHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val saveRunnable = Runnable { savePresentation() }

    fun scheduleSavePresentation() {
        saveHandler.removeCallbacks(saveRunnable)
        saveHandler.postDelayed(saveRunnable, 1_500)
    }

    /** Schede dell'ultimo FireBrowser chiuso: riaprendolo torna com'era. */
    var closedBrowser: String?
        get() = prefs?.getString(KEY_CLOSED_BROWSER, null)
        set(value) {
            prefs?.edit()?.apply { if (value == null) remove(KEY_CLOSED_BROWSER) else putString(KEY_CLOSED_BROWSER, value) }?.apply()
        }

    private const val KEY_CLOSED_BROWSER = "closed_browser"

    // --- Curva (kart): impostazioni del gioco, comandi del telefono, record per pista ---

    /** Velocità scelta (indice in KartSettings.SPEEDS; predefinita "Veloce"). */
    var kartSpeed: Int
        get() = prefs?.getInt(KEY_KART_SPEED, 2) ?: 2
        set(value) { prefs?.edit()?.putInt(KEY_KART_SPEED, value)?.apply() }

    /** Sensibilità della derapata (indice in KartSettings.DRIFTS; predefinita la media). */
    var kartDrift: Int
        get() = prefs?.getInt(KEY_KART_DRIFT, 2) ?: 2
        set(value) { prefs?.edit()?.putInt(KEY_KART_DRIFT, value)?.apply() }

    /** Livello dei robot (indice in KartSettings.BOTS). */
    var kartBots: Int
        get() = prefs?.getInt(KEY_KART_BOTS, 1) ?: 1
        set(value) { prefs?.edit()?.putInt(KEY_KART_BOTS, value)?.apply() }

    private const val KEY_KART_BOTS = "kart_bots"

    /** Riquadri dello schermo diviso (1–4): finché non ci sono gli amici dal browser seguono i robot. */
    var kartScreens: Int
        get() = prefs?.getInt(KEY_KART_SCREENS, 1) ?: 1
        set(value) { prefs?.edit()?.putInt(KEY_KART_SCREENS, value)?.apply() }

    private const val KEY_KART_SCREENS = "kart_screens"

    /** Curva a schermo intero (senza barra del titolo né barra delle applicazioni): ricordato per la volta dopo. */
    var kartFullscreen: Boolean
        get() = prefs?.getBoolean(KEY_KART_FULLSCREEN, false) ?: false
        set(value) { prefs?.edit()?.putBoolean(KEY_KART_FULLSCREEN, value)?.apply() }

    private const val KEY_KART_FULLSCREEN = "kart_fullscreen"

    var kartLaps: Int
        get() = prefs?.getInt(KEY_KART_LAPS, 3) ?: 3
        set(value) { prefs?.edit()?.putInt(KEY_KART_LAPS, value)?.apply() }

    /**
     * Sterzo sul telefono: 0 touchpad (trascina), 1 due frecce, 2 joystick. Chi aveva scelto le frecce
     * prima che ci fosse il joystick (vecchia preferenza sì/no) le ritrova.
     */
    var kartSteerMode: Int
        get() = prefs?.getInt(KEY_KART_STEER_MODE, -1)?.takeIf { it >= 0 }
            ?: if (prefs?.getBoolean(KEY_KART_ARROWS, false) == true) 1 else 0
        set(value) { prefs?.edit()?.putInt(KEY_KART_STEER_MODE, value)?.apply() }

    private const val KEY_KART_STEER_MODE = "kart_steer_mode"

    /** Sensibilità dello sterzo sul telefono (0,5 – 2). */
    var kartSteerSens: Float
        get() = prefs?.getFloat(KEY_KART_SENS, 1f) ?: 1f
        set(value) { prefs?.edit()?.putFloat(KEY_KART_SENS, value)?.apply() }

    /** Record di una pista (tempo della gara e giro migliore, in secondi; 0 = nessuno). La chiave contiene velocità e giri. */
    fun kartRecord(key: String): Float = prefs?.getFloat(KEY_KART_RECORD + key, 0f) ?: 0f

    fun setKartRecord(key: String, seconds: Float) {
        prefs?.edit()?.putFloat(KEY_KART_RECORD + key, seconds)?.apply()
    }

    // "2": la scala delle velocità è cambiata dopo la prova, la scelta di prima non vale più.
    private const val KEY_KART_SPEED = "kart_speed2"
    // "3": la scala è cambiata dopo le prove (più bassa), la scelta di prima non vale più.
    private const val KEY_KART_DRIFT = "kart_drift3"
    private const val KEY_KART_LAPS = "kart_laps"
    private const val KEY_KART_ARROWS = "kart_arrows"
    private const val KEY_KART_SENS = "kart_steer_sens"
    private const val KEY_KART_RECORD = "kart_rec_"

    /** Suoni di Curva (motore, derapata, turbo, giri). */
    var kartSound: Boolean
        get() = prefs?.getBoolean(KEY_KART_SOUND, true) ?: true
        set(value) { prefs?.edit()?.putBoolean(KEY_KART_SOUND, value)?.apply() }

    /** Pista scelta: "anello" (nell'APK) o il nome di una pista aggiunta da file. */
    var kartTrack: String
        get() = prefs?.getString(KEY_KART_TRACK, "anello") ?: "anello"
        set(value) { prefs?.edit()?.putString(KEY_KART_TRACK, value)?.apply() }

    private const val KEY_KART_SOUND = "kart_sound"
    private const val KEY_KART_TRACK = "kart_track"

    /** Grafica di Curva (KartGfx.encode): stile, qualità e ogni miglioramento acceso o spento. */
    var kartGfx: String?
        get() = prefs?.getString(KEY_KART_GFX, null)
        set(value) { prefs?.edit()?.putString(KEY_KART_GFX, value)?.apply() }

    private const val KEY_KART_GFX = "kart_gfx"

    /** Tondino: record della sfida "Sopravvivi 7 giorni" (punti). */
    var tondinoBestScore: Int
        get() = prefs?.getInt(KEY_TONDINO_SCORE, 0) ?: 0
        set(value) {
            prefs?.edit()?.putInt(KEY_TONDINO_SCORE, value)?.apply()
        }

    /** Tondino: record della sfida "Raggiungi le monete" (ore di gioco, meno è meglio; 0 = nessuno). */
    var tondinoBestHours: Int
        get() = prefs?.getInt(KEY_TONDINO_HOURS, 0) ?: 0
        set(value) {
            prefs?.edit()?.putInt(KEY_TONDINO_HOURS, value)?.apply()
        }

    /** Tondino: aspetto dell'ultimo omino creato (riproposto alla partita dopo). */
    var tondinoLook: String?
        get() = prefs?.getString(KEY_TONDINO_LOOK, null)
        set(value) {
            prefs?.edit()?.putString(KEY_TONDINO_LOOK, value)?.apply()
        }

    private const val KEY_TONDINO_SCORE = "tondino_best_score"
    private const val KEY_TONDINO_HOURS = "tondino_best_hours"
    private const val KEY_TONDINO_LOOK = "tondino_look"

    /** Tondino: record della modalità infinita (giorni completati). */
    var tondinoBestDays: Int
        get() = prefs?.getInt(KEY_TONDINO_DAYS, 0) ?: 0
        set(value) {
            prefs?.edit()?.putInt(KEY_TONDINO_DAYS, value)?.apply()
        }

    /** Tondino: suoni e musica attivi. */
    var tondinoSound: Boolean
        get() = prefs?.getBoolean(KEY_TONDINO_SOUND, true) ?: true
        set(value) {
            prefs?.edit()?.putBoolean(KEY_TONDINO_SOUND, value)?.apply()
        }

    private const val KEY_TONDINO_DAYS = "tondino_best_days"
    private const val KEY_TONDINO_SOUND = "tondino_sound"

    /** Tondino: salvataggio manuale nello slot [slot] (0..2), in JSON; null = vuoto. */
    fun tondinoSlot(slot: Int): String? = prefs?.getString(KEY_TONDINO_SLOT + slot, null)

    fun setTondinoSlot(slot: Int, json: String?) {
        prefs?.edit()?.apply { if (json == null) remove(KEY_TONDINO_SLOT + slot) else putString(KEY_TONDINO_SLOT + slot, json) }?.apply()
    }

    private const val KEY_TONDINO_SLOT = "tondino_slot_"
}
