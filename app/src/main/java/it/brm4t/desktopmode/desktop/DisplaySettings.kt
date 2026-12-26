package it.brm4t.desktopmode.desktop

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.brm4t.desktopmode.ui.WallpaperPreset
import it.brm4t.desktopmode.ui.theme.Accent
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Impostazioni scelte dall'utente nell'app Impostazioni:
 * - per ogni monitor (riconosciuto dal suo uniqueId): risoluzione dell'interfaccia (con Shizuku,
 *   vedi ResolutionControl) e dimensione dell'interfaccia;
 * - per il puntatore: stile, dimensione, colore, velocità.
 *
 * Niente scelta degli Hz: su HyperOS i cambi di modalità dei monitor esterni non arrivano mai a
 * SurfaceFlinger (verificato 2026-12-17). Il campo [ModeChoice.refresh] resta solo per leggere i
 * salvataggi vecchi.
 */
object DisplaySettings {

    /** Modalità chiesta per un monitor: 0 = automatica (quella di Android). */
    data class ModeChoice(val width: Int = 0, val height: Int = 0, val refresh: Float = 0f) {
        val isAuto: Boolean get() = width == 0 && refresh == 0f
    }

    private val modes = mutableStateMapOf<String, ModeChoice>()
    private val uiScales = mutableStateMapOf<String, Float>()

    /** Dimensioni dell'interfaccia proposte (1 = normale). */
    val UI_SCALES = listOf(0.8f to "Piccola", 0.9f to "Compatta", 1f to "Normale", 1.15f to "Grande", 1.3f to "Molto grande")

    /** Dimensioni del puntatore proposte (1 = la freccia originale, ora "Molto grande"). */
    val POINTER_SIZES = listOf(0.4f to "Piccolo", 0.55f to "Normale", 0.75f to "Grande", 1f to "Molto grande", 1.4f to "Enorme")

    /** Stili del puntatore. */
    enum class PointerStyle(val label: String) { CLASSIC("Classica"), MODERN("Moderna"), DOT("Pallino") }

    /** Colori del puntatore proposti (ARGB). */
    val POINTER_COLORS = listOf(
        0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFFD600.toInt(), 0xFFFF5252.toInt(),
        0xFF69F0AE.toInt(), 0xFF40C4FF.toInt(), 0xFFB388FF.toInt(), 0xFFFF80AB.toInt(),
    )

    /** Velocità proposte (moltiplicatore della velocità di base). */
    val POINTER_SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 2.5f)

    var pointerSize by mutableFloatStateOf(DEFAULT_POINTER_SIZE)
        private set
    var pointerStyle by androidx.compose.runtime.mutableStateOf(PointerStyle.CLASSIC)
        private set
    var pointerColor by mutableIntStateOf(0xFFFFFFFF.toInt())
        private set
    /** Velocità del cursore sullo schermo esterno (trackpad, mouse, controller). */
    var pointerSpeed by mutableFloatStateOf(1f)
        private set

    // Sensibilità separate (moltiplicatori, 1 = normale). Il touchpad sopra le altre app ha la sua
    // (PhoneTouchpad.sensitivity), che non si somma a queste.

    /** Scorrimento a due dita sullo schermo esterno. */
    var scrollSpeed by mutableFloatStateOf(1f)
        private set
    /** Cursore del PC comandato con KDE Connect. */
    var kdePointerSpeed by mutableFloatStateOf(1f)
        private set
    /** Scorrimento sul PC comandato con KDE Connect. */
    var kdeScrollSpeed by mutableFloatStateOf(1f)
        private set

    /**
     * Scorrimento dal bordo dei touchpad del telefono: larghezza della fascia (frazione del lato,
     * 0 = spento). Un dito appoggiato nella fascia destra scorre su e giù, in quella in basso a
     * destra e sinistra. In percentuale perché il touchpad cambia molto di dimensione
     * (verticale, orizzontale, tastiera a sinistra, touchpad sopra le altre app).
     */
    var edgeScroll by mutableFloatStateOf(DEFAULT_EDGE_SCROLL)
        private set
    const val MAX_EDGE_SCROLL = 0.25f

    fun chooseEdgeScroll(value: Float) {
        edgeScroll = value.coerceIn(0f, MAX_EDGE_SCROLL)
        prefs?.edit()?.putFloat(KEY_EDGE_SCROLL, edgeScroll)?.apply()
    }

    /**
     * Sensibilità dello scorrimento dal bordo (moltiplicatore, 1 = come le due dita): si somma a
     * quella dello scorrimento sulla TV o sul PC.
     */
    var edgeScrollSpeed by mutableFloatStateOf(1f)
        private set

    /**
     * Moltiplicatore effettivo dello scorrimento dal bordo: un dito solo sul bordo era lento,
     * quindi 100% sullo slider vale il doppio delle due dita (e il resto della scala in proporzione).
     */
    val edgeScrollGain: Float get() = edgeScrollSpeed * 2f

    fun chooseEdgeScrollSpeed(value: Float) {
        edgeScrollSpeed = value.coerceIn(MIN_SPEED, MAX_SPEED)
        prefs?.edit()?.putFloat(KEY_EDGE_SCROLL_SPEED, edgeScrollSpeed)?.apply()
    }

    /**
     * Sensibilità del puntatore col giroscopio dell'orologio (moltiplicatore, 1 = taratura di base).
     * Si applica qui sul telefono (WearPointerService) invece che sull'orologio: così non serve
     * sincronizzare impostazioni fra i due e il cambio vale subito.
     */
    var wearGyroSpeed by mutableFloatStateOf(1f)
        private set

    fun chooseWearGyroSpeed(value: Float) {
        wearGyroSpeed = value.coerceIn(MIN_SPEED, MAX_SPEED)
        prefs?.edit()?.putFloat(KEY_WEAR_GYRO_SPEED, wearGyroSpeed)?.apply()
    }

    /**
     * Telefono come puntatore col giroscopio (come l'orologio): [phonePointerEnabled] = opzione
     * nelle Impostazioni (mostra l'icona nel touchpad), [phonePointerOn] = icona accesa,
     * [phoneGyroSpeed] = sensibilità, separata dall'orologio (il telefono si muove diversamente dal polso).
     */
    var phonePointerEnabled by mutableStateOf(false)
        private set
    var phonePointerOn by mutableStateOf(false)
        private set
    var phoneGyroSpeed by mutableFloatStateOf(1f)
        private set

    fun choosePhonePointerEnabled(value: Boolean) {
        phonePointerEnabled = value
        prefs?.edit()?.putBoolean(KEY_PHONE_POINTER_ENABLED, value)?.apply()
    }

    fun choosePhonePointerOn(value: Boolean) {
        phonePointerOn = value
        prefs?.edit()?.putBoolean(KEY_PHONE_POINTER_ON, value)?.apply()
    }

    fun choosePhoneGyroSpeed(value: Float) {
        phoneGyroSpeed = value.coerceIn(MIN_SPEED, MAX_SPEED)
        prefs?.edit()?.putFloat(KEY_PHONE_GYRO_SPEED, phoneGyroSpeed)?.apply()
    }

    /**
     * Effetto vetro sul desktop (la plancia: monitor e plancia sul telefono): barre e menu
     * semitrasparenti con la sfocatura di ciò che sta sotto. Spento = tinta unita, come prima.
     */
    var desktopGlass by mutableStateOf(true)
        private set
    val glassOnDesktop: Boolean get() = desktopGlass

    fun chooseDesktopGlass(value: Boolean) {
        desktopGlass = value
        prefs?.edit()?.putBoolean(KEY_DESKTOP_GLASS, value)?.apply()
    }

    /**
     * Vetro sulle schermate del telefono: [FROSTED] con il fondo sfumato quasi nero, [OLED] con
     * il fondo nero pieno (sugli OLED i pixel neri sono spenti: consuma meno) e le superfici di
     * vetro uguali, [OFF] = grigi pieni come prima.
     */
    enum class PhoneGlass(val label: String) { FROSTED("Vetro"), OLED("Vetro su nero"), OFF("Normale") }

    var phoneGlass by mutableStateOf(PhoneGlass.FROSTED)
        private set
    val glassOnPhone: Boolean get() = phoneGlass != PhoneGlass.OFF
    /** Fondo sfumato sul telefono (solo col vetro normale; con "su nero" resta nero pieno). */
    val phoneGlassGradient: Boolean get() = phoneGlass == PhoneGlass.FROSTED

    fun choosePhoneGlass(value: PhoneGlass) {
        phoneGlass = value
        prefs?.edit()?.putString(KEY_PHONE_GLASS, value.name)?.apply()
    }

    /** Mica (sfondo sfocato) su barre del titolo e menu nelle finestre; spenta = tinta unita. */
    var micaOn by mutableStateOf(true)
        private set

    fun chooseMicaOn(value: Boolean) {
        micaOn = value
        prefs?.edit()?.putBoolean(KEY_MICA, value)?.apply()
    }

    /** Colore d'accento di tutta l'interfaccia (indicatori, selezioni, pulsanti principali). */
    var accentChoice by mutableStateOf(Accent.BLUE)
        private set

    fun chooseAccent(value: Accent) {
        accentChoice = value
        prefs?.edit()?.putString(KEY_ACCENT, value.name)?.apply()
    }

    /**
     * Icone della taskbar al centro (come Windows 11) invece che a sinistra. Il tasto Start resta
     * comunque il primo del gruppo.
     */
    var taskbarCentered by mutableStateOf(false)
        private set

    fun chooseTaskbarCentered(value: Boolean) {
        taskbarCentered = value
        prefs?.edit()?.putBoolean(KEY_TASKBAR_CENTERED, value)?.apply()
    }

    /** Sfondo predefinito del desktop (quando non c'è una foto scelta). */
    var wallpaperPreset by mutableStateOf(WallpaperPreset.DARK)
        private set

    fun chooseWallpaperPreset(value: WallpaperPreset) {
        wallpaperPreset = value
        prefs?.edit()?.putString(KEY_WALLPAPER_PRESET, value.name)?.apply()
    }

    /**
     * Stile delle icone delle app interne. I tre di vetro hanno la piastra disegnata dall'app
     * (sul desktop sfoca lo sfondo che c'è dietro, vedi ui/GlassIcon.kt); [PLAIN] = le immagini
     * fisse ic_app_*, che costano meno (niente sfocature da ridisegnare).
     */
    enum class IconStyle(val label: String) {
        CLEAR("Limpido"), FROSTED("Smerigliato"), DARK("Vetro scuro"), PLAIN("Semplice"),
    }

    var iconStyle by mutableStateOf(IconStyle.CLEAR)
        private set

    fun chooseIconStyle(value: IconStyle) {
        iconStyle = value
        prefs?.edit()?.putString(KEY_ICON_STYLE, value.name)?.apply()
    }

    /** Animazioni brevi di finestre e menu; spente = tutto istantaneo come prima. */
    var animations by mutableStateOf(true)
        private set

    fun chooseAnimations(value: Boolean) {
        animations = value
        prefs?.edit()?.putBoolean(KEY_ANIMATIONS, value)?.apply()
    }

    /**
     * Animazioni delle schermate del telefono (tasti delle modalità, barra multimediale, rotazione):
     * elastiche (rimbalzo e cascata), semplici (scorrimento breve, più leggere sui telefoni lenti)
     * o nessuna.
     */
    enum class PhoneMotion(val label: String) { BOUNCY("Elastiche"), SIMPLE("Semplici"), OFF("Nessuna") }

    var phoneMotion by mutableStateOf(PhoneMotion.BOUNCY)
        private set

    fun choosePhoneMotion(value: PhoneMotion) {
        phoneMotion = value
        prefs?.edit()?.putString(KEY_PHONE_MOTION, value.name)?.apply()
    }

    /** Velocità delle animazioni del telefono: [factor] moltiplica le durate. */
    enum class MotionSpeed(val label: String, val factor: Float) { SLOW("Lente", 1.4f), NORMAL("Normali", 1f), FAST("Veloci", 0.65f) }

    var motionSpeed by mutableStateOf(MotionSpeed.NORMAL)
        private set

    fun chooseMotionSpeed(value: MotionSpeed) {
        motionSpeed = value
        prefs?.edit()?.putString(KEY_MOTION_SPEED, value.name)?.apply()
    }

    /** Limiti degli slider delle sensibilità. */
    const val MIN_SPEED = 0.3f
    const val MAX_SPEED = 3f

    fun setSensitivity(
        scroll: Float = scrollSpeed,
        kdePointer: Float = kdePointerSpeed,
        kdeScroll: Float = kdeScrollSpeed,
    ) {
        scrollSpeed = scroll.coerceIn(MIN_SPEED, MAX_SPEED)
        kdePointerSpeed = kdePointer.coerceIn(MIN_SPEED, MAX_SPEED)
        kdeScrollSpeed = kdeScroll.coerceIn(MIN_SPEED, MAX_SPEED)
        prefs?.edit()
            ?.putFloat(KEY_SCROLL_SPEED, scrollSpeed)
            ?.putFloat(KEY_KDE_POINTER_SPEED, kdePointerSpeed)
            ?.putFloat(KEY_KDE_SCROLL_SPEED, kdeScrollSpeed)
            ?.apply()
    }

    /** Bordo del puntatore: chiaro sui colori scuri, scuro su quelli chiari (si vede su ogni sfondo). */
    val pointerOutline: Int
        get() {
            val c = pointerColor
            val lum = (0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)) / 255
            return if (lum < 0.45) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }

    /** Chi deve ridisegnare/ricreare qualcosa quando cambiano le impostazioni. */
    interface Listener {
        /** Risoluzione/Hz del monitor [key] cambiati. */
        fun onModeChanged(key: String) {}
        /** Dimensione dell'interfaccia del monitor [key] cambiata (la plancia va ricreata). */
        fun onUiScaleChanged(key: String) {}
        fun onPointerChanged() {}
    }

    private val listeners = CopyOnWriteArraySet<Listener>()
    fun addListener(l: Listener) = listeners.add(l)
    fun removeListener(l: Listener) = listeners.remove(l)

    private var prefs: SharedPreferences? = null

    fun init(p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        runCatching {
            val o = JSONObject(p.getString(KEY_MONITORS, null) ?: "{}")
            o.keys().forEach { key ->
                val m = o.getJSONObject(key)
                modes[key] = ModeChoice(m.optInt("w"), m.optInt("h"), m.optDouble("hz", 0.0).toFloat())
                val s = m.optDouble("scale", 1.0).toFloat()
                if (s != 1f) uiScales[key] = s
            }
        }
        pointerSize = p.getFloat(KEY_POINTER_SIZE, DEFAULT_POINTER_SIZE)
        pointerStyle = runCatching { PointerStyle.valueOf(p.getString(KEY_POINTER_STYLE, null) ?: "") }
            .getOrDefault(PointerStyle.CLASSIC)
        pointerColor = p.getInt(KEY_POINTER_COLOR, 0xFFFFFFFF.toInt())
        pointerSpeed = p.getFloat(KEY_POINTER_SPEED, 1f)
        scrollSpeed = p.getFloat(KEY_SCROLL_SPEED, 1f)
        // Prima il PC usava la velocità del puntatore: si parte da quella, poi è indipendente.
        kdePointerSpeed = p.getFloat(KEY_KDE_POINTER_SPEED, pointerSpeed)
        kdeScrollSpeed = p.getFloat(KEY_KDE_SCROLL_SPEED, 1f)
        edgeScroll = p.getFloat(KEY_EDGE_SCROLL, DEFAULT_EDGE_SCROLL)
        edgeScrollSpeed = p.getFloat(KEY_EDGE_SCROLL_SPEED, 1f)
        wearGyroSpeed = p.getFloat(KEY_WEAR_GYRO_SPEED, 1f)
        phonePointerEnabled = p.getBoolean(KEY_PHONE_POINTER_ENABLED, false)
        phonePointerOn = p.getBoolean(KEY_PHONE_POINTER_ON, false)
        phoneGyroSpeed = p.getFloat(KEY_PHONE_GYRO_SPEED, 1f)
        // Prima c'era una scelta sola (Spento / Solo desktop / App e desktop): la si traduce.
        val old = p.getString(KEY_GLASS_MODE, null)
        desktopGlass = p.getBoolean(KEY_DESKTOP_GLASS, old != "OFF")
        phoneGlass = runCatching { PhoneGlass.valueOf(p.getString(KEY_PHONE_GLASS, null) ?: "") }
            .getOrDefault(if (old == null || old == "ALL") PhoneGlass.FROSTED else PhoneGlass.OFF)
        micaOn = p.getBoolean(KEY_MICA, true)
        accentChoice = runCatching { Accent.valueOf(p.getString(KEY_ACCENT, null) ?: "") }.getOrDefault(Accent.BLUE)
        taskbarCentered = p.getBoolean(KEY_TASKBAR_CENTERED, false)
        animations = p.getBoolean(KEY_ANIMATIONS, true)
        phoneMotion = runCatching { PhoneMotion.valueOf(p.getString(KEY_PHONE_MOTION, null) ?: "") }.getOrDefault(PhoneMotion.BOUNCY)
        motionSpeed = runCatching { MotionSpeed.valueOf(p.getString(KEY_MOTION_SPEED, null) ?: "") }.getOrDefault(MotionSpeed.NORMAL)
        wallpaperPreset = runCatching { WallpaperPreset.valueOf(p.getString(KEY_WALLPAPER_PRESET, null) ?: "") }
            .getOrDefault(WallpaperPreset.DARK)
        iconStyle = runCatching { IconStyle.valueOf(p.getString(KEY_ICON_STYLE, null) ?: "") }
            .getOrDefault(IconStyle.CLEAR)
    }

    // --- Monitor ---

    fun mode(key: String): ModeChoice = modes[key] ?: ModeChoice()

    fun setMode(key: String, choice: ModeChoice) {
        if (mode(key) == choice) return
        if (choice.isAuto) modes.remove(key) else modes[key] = choice
        saveMonitors()
        listeners.forEach { it.onModeChanged(key) }
    }

    fun uiScale(key: String): Float = uiScales[key] ?: 1f

    fun setUiScale(key: String, scale: Float) {
        if (uiScale(key) == scale) return
        if (scale == 1f) uiScales.remove(key) else uiScales[key] = scale
        saveMonitors()
        listeners.forEach { it.onUiScaleChanged(key) }
    }

    private fun saveMonitors() {
        val o = JSONObject()
        (modes.keys + uiScales.keys).forEach { key ->
            val m = mode(key)
            o.put(
                key,
                JSONObject().put("w", m.width).put("h", m.height).put("hz", m.refresh.toDouble()).put("scale", uiScale(key).toDouble()),
            )
        }
        prefs?.edit()?.putString(KEY_MONITORS, o.toString())?.apply()
    }

    // --- Puntatore ---

    fun setPointer(
        size: Float = pointerSize,
        color: Int = pointerColor,
        speed: Float = pointerSpeed,
        style: PointerStyle = pointerStyle,
    ) {
        pointerSize = size
        pointerColor = color
        pointerSpeed = speed
        pointerStyle = style
        prefs?.edit()
            ?.putString(KEY_POINTER_STYLE, style.name)
            ?.putFloat(KEY_POINTER_SIZE, size)
            ?.putInt(KEY_POINTER_COLOR, color)
            ?.putFloat(KEY_POINTER_SPEED, speed)
            ?.apply()
        listeners.forEach { it.onPointerChanged() }
    }

    private const val KEY_MONITORS = "display_settings_monitors"
    /** v2: dimensioni rifatte (la vecchia "Normale" è ora "Molto grande"); si riparte da Normale. */
    private const val KEY_POINTER_SIZE = "pointer_size_v2"
    private const val KEY_POINTER_STYLE = "pointer_style"
    private const val DEFAULT_POINTER_SIZE = 0.55f
    private const val KEY_POINTER_COLOR = "pointer_color"
    private const val KEY_POINTER_SPEED = "pointer_speed"
    private const val KEY_SCROLL_SPEED = "scroll_speed"
    private const val KEY_KDE_POINTER_SPEED = "kde_pointer_speed"
    private const val KEY_KDE_SCROLL_SPEED = "kde_scroll_speed"
    private const val KEY_EDGE_SCROLL = "edge_scroll"
    private const val KEY_EDGE_SCROLL_SPEED = "edge_scroll_speed"
    private const val KEY_WEAR_GYRO_SPEED = "wear_gyro_speed"
    private const val KEY_PHONE_POINTER_ENABLED = "phone_pointer_enabled"
    private const val KEY_PHONE_POINTER_ON = "phone_pointer_on"
    private const val KEY_PHONE_GYRO_SPEED = "phone_gyro_speed"
    /** Vecchia scelta unica del vetro: si legge solo per tradurla nelle due nuove. */
    private const val KEY_GLASS_MODE = "glass_mode"
    private const val KEY_DESKTOP_GLASS = "glass_desktop"
    private const val KEY_PHONE_GLASS = "glass_phone"
    private const val KEY_MICA = "glass_mica"
    private const val KEY_ACCENT = "accent"
    private const val KEY_TASKBAR_CENTERED = "taskbar_centered"
    private const val KEY_ANIMATIONS = "animations"
    private const val KEY_PHONE_MOTION = "phone_motion"
    private const val KEY_MOTION_SPEED = "motion_speed"
    private const val KEY_WALLPAPER_PRESET = "wallpaper_preset"
    private const val KEY_ICON_STYLE = "icon_style"
    private const val DEFAULT_EDGE_SCROLL = 0.1f
}
