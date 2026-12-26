package it.brm4t.desktopmode.desktop

import android.content.Context
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Lato dello schermo 1 a cui è attaccato lo schermo 2. */
enum class ScreenSide {
    LEFT, RIGHT, TOP, BOTTOM;

    val opposite: ScreenSide
        get() = when (this) {
            LEFT -> RIGHT
            RIGHT -> LEFT
            TOP -> BOTTOM
            BOTTOM -> TOP
        }
}

/** Su quale schermo mostrare qualcosa (icone, widget). */
enum class ScreenChoice { FIRST, SECOND, BOTH }

/**
 * Disposizione dei monitor in Internal Apps quando ce ne sono due (desktop esteso):
 * quale è l'1, dove sta il 2, dove si aprono le app, dove stanno icone, widget e taskbar.
 * Gli schermi sono riconosciuti dal loro uniqueId (non cambia ricollegandoli, il displayId sì).
 */
object ScreenLayout {
    /** uniqueId dello schermo 1 (null = il primo trovato). */
    var primaryKey by mutableStateOf<String?>(null)
        private set

    /** Dove sta lo schermo 2 rispetto all'1. */
    var secondSide by mutableStateOf(ScreenSide.RIGHT)
        private set

    /** true = le app nuove si aprono sullo schermo del cursore; false = sempre sull'1. */
    var openOnCursor by mutableStateOf(true)
        private set

    var iconsOn by mutableStateOf(ScreenChoice.FIRST)
        private set

    /** Solo FIRST o SECOND: un widget non può essere disegnato su due schermi insieme. */
    var widgetsOn by mutableStateOf(ScreenChoice.FIRST)
        private set

    var taskbarOnBoth by mutableStateOf(true)
        private set

    /** Barra delle applicazioni sempre visibile (non si nasconde; si nasconde solo coi video a schermo intero). */
    var taskbarLocked by mutableStateOf(false)
        private set

    /** Su quali schermi si vede lo sfondo personalizzato (se c'è). */
    var wallpaperOn by mutableStateOf(ScreenChoice.BOTH)
        private set

    /** Ordine delle icone del desktop (id delle app); quelle non elencate seguono nell'ordine di sempre. */
    var iconOrder by mutableStateOf<List<String>>(emptyList())
        private set

    /**
     * Icone del desktop come su Windows: un clic seleziona, il doppio clic apre.
     * Di serie false (un clic apre): col touchpad del telefono il doppio tocco è più scomodo.
     */
    var iconDoubleClick by mutableStateOf(false)
        private set

    /** Popup delle notifiche in arrivo (in basso a destra, 3 s). false = "Non disturbare". */
    var notificationPopups by mutableStateOf(true)
        private set

    private var prefs: SharedPreferences? = null
    private var displayManager: DisplayManager? = null

    /** Serve a [keyOf] per distinguere due monitor identici quando l'uniqueId non è leggibile. */
    fun attach(context: Context) {
        if (displayManager == null) displayManager = context.applicationContext.getSystemService(DisplayManager::class.java)
    }

    fun init(p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        primaryKey = p.getString(KEY_PRIMARY, null)
        secondSide = enumOr(p.getString(KEY_SIDE, null), ScreenSide.RIGHT)
        openOnCursor = p.getBoolean(KEY_OPEN_ON_CURSOR, true)
        iconsOn = enumOr(p.getString(KEY_ICONS, null), ScreenChoice.FIRST)
        widgetsOn = enumOr(p.getString(KEY_WIDGETS, null), ScreenChoice.FIRST)
            .let { if (it == ScreenChoice.BOTH) ScreenChoice.FIRST else it }
        taskbarOnBoth = p.getBoolean(KEY_TASKBAR_BOTH, true)
        taskbarLocked = p.getBoolean(KEY_TASKBAR_LOCKED, false)
        wallpaperOn = enumOr(p.getString(KEY_WALLPAPER, null), ScreenChoice.BOTH)
        iconOrder = p.getString(KEY_ICON_ORDER, "").orEmpty().split('\n').filter { it.isNotBlank() }
        notificationPopups = p.getBoolean(KEY_POPUPS, true)
        iconDoubleClick = p.getBoolean(KEY_ICON_DOUBLE_CLICK, false)
    }

    fun updateIconDoubleClick(value: Boolean) {
        iconDoubleClick = value
        prefs?.edit()?.putBoolean(KEY_ICON_DOUBLE_CLICK, value)?.apply()
    }

    fun updateNotificationPopups(value: Boolean) {
        notificationPopups = value
        if (!value) DesktopSession.notificationPopup = null
        prefs?.edit()?.putBoolean(KEY_POPUPS, value)?.apply()
    }

    fun updateWallpaperOn(choice: ScreenChoice) {
        wallpaperOn = choice
        prefs?.edit()?.putString(KEY_WALLPAPER, choice.name)?.apply()
    }

    /** [ids] nell'ordine scelto (si chiama con l'elenco completo delle icone visibili). */
    fun updateIconOrder(ids: List<String>) {
        iconOrder = ids
        prefs?.edit()?.putString(KEY_ICON_ORDER, ids.joinToString("\n"))?.apply()
    }

    /** [items] ordinati come [iconOrder]; i nuovi (es. web app appena create) in fondo. */
    fun <T> sortedIcons(items: List<T>, id: (T) -> String): List<T> {
        val pos = iconOrder.withIndex().associate { it.value to it.index }
        return items.withIndex()
            .sortedWith(compareBy({ pos[id(it.value)] ?: Int.MAX_VALUE }, { it.index }))
            .map { it.value }
    }

    fun setPrimary(key: String) {
        primaryKey = key
        prefs?.edit()?.putString(KEY_PRIMARY, key)?.apply()
    }

    fun updateSecondSide(side: ScreenSide) {
        secondSide = side
        prefs?.edit()?.putString(KEY_SIDE, side.name)?.apply()
    }

    fun updateOpenOnCursor(value: Boolean) {
        openOnCursor = value
        prefs?.edit()?.putBoolean(KEY_OPEN_ON_CURSOR, value)?.apply()
    }

    fun updateIconsOn(choice: ScreenChoice) {
        iconsOn = choice
        prefs?.edit()?.putString(KEY_ICONS, choice.name)?.apply()
    }

    fun updateWidgetsOn(choice: ScreenChoice) {
        widgetsOn = if (choice == ScreenChoice.BOTH) ScreenChoice.FIRST else choice
        prefs?.edit()?.putString(KEY_WIDGETS, widgetsOn.name)?.apply()
    }

    fun updateTaskbarLocked(value: Boolean) {
        taskbarLocked = value
        prefs?.edit()?.putBoolean(KEY_TASKBAR_LOCKED, value)?.apply()
    }

    fun updateTaskbarOnBoth(value: Boolean) {
        taskbarOnBoth = value
        prefs?.edit()?.putBoolean(KEY_TASKBAR_BOTH, value)?.apply()
    }

    /**
     * Identificativo stabile del monitor: uniqueId ("local:<porta>…"), che Android non espone
     * fra le API pubbliche. Se non è leggibile (API nascosta bloccata) ripieghiamo su nome,
     * modello (EDID) e risoluzione fisica: NON sul displayId, che cambia a ogni ricollegamento
     * (le scelte come la dimensione dell'interfaccia si perdevano). Due monitor identici si
     * distinguono per ordine di collegamento.
     */
    fun keyOf(display: Display): String {
        uniqueId(display)?.let { return it }
        val fp = fingerprint(display)
        val twins = runCatching { displayManager?.displays }.getOrNull().orEmpty()
            .filter { it.displayId != Display.DEFAULT_DISPLAY && fingerprint(it) == fp }
            .sortedBy { it.displayId }
        val index = twins.indexOfFirst { it.displayId == display.displayId }.coerceAtLeast(0)
        return "display:$fp" + if (index > 0) "#$index" else ""
    }

    private val uniqueIdMethod by lazy { runCatching { Display::class.java.getMethod("getUniqueId") }.getOrNull() }

    fun uniqueId(display: Display): String? =
        runCatching { uniqueIdMethod?.invoke(display) as? String }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun fingerprint(display: Display): String {
        val product = if (Build.VERSION.SDK_INT >= 31) {
            display.deviceProductInfo?.let { listOfNotNull(it.manufacturerPnpId, it.productId) }
        } else {
            null
        }
        val mode = display.mode
        return (listOf(display.name) + product.orEmpty() + "${mode.physicalWidth}x${mode.physicalHeight}")
            .joinToString(":")
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        runCatching { enumValueOf<T>(name ?: "") }.getOrDefault(default)

    private const val KEY_PRIMARY = "screens_primary"
    private const val KEY_SIDE = "screens_second_side"
    private const val KEY_OPEN_ON_CURSOR = "screens_open_on_cursor"
    private const val KEY_ICONS = "screens_icons"
    private const val KEY_WIDGETS = "screens_widgets"
    private const val KEY_TASKBAR_BOTH = "screens_taskbar_both"
    private const val KEY_TASKBAR_LOCKED = "screens_taskbar_locked"
    private const val KEY_WALLPAPER = "screens_wallpaper"
    private const val KEY_ICON_ORDER = "desktop_icon_order"
    private const val KEY_POPUPS = "desktop_notification_popups"
    private const val KEY_ICON_DOUBLE_CLICK = "desktop_icon_double_click"
}
