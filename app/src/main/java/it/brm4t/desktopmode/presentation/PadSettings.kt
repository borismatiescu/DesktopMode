package it.brm4t.desktopmode.presentation

import android.content.SharedPreferences
import android.view.KeyEvent
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject

/** Formati del pad sul telefono per i giochi nel browser. */
enum class PadLayout(val label: String) {
    XBOX("Controller Xbox"),
    WASD("WASD + tasti"),
    MOUSE("Tastiera e mouse"),
    CLASSIC("Classico"),
}

/** Come si muove con WASD (formati WASD, Tastiera e mouse, Xbox con levetta su WASD). */
enum class WasdMode(val label: String) {
    /** Joystick: i tasti laterali premuti a impulsi in base all'angolo (sterzo graduato). */
    ANALOG("Joystick graduato"),
    /** Joystick: tasti premuti o no (8 direzioni). */
    SIMPLE("Joystick semplice"),
    /** Croce fissa coi tasti W A S D (il dito può scivolare anche in diagonale). */
    CROSS("Tasti WASD"),
}

/** Cosa riceve il sito dal pad Xbox del telefono e dal controller vero. */
enum class PadOutput(val label: String) {
    /** Controller se la pagina ne cerca uno (Gamepad API), altrimenti tastiera e mouse. */
    AUTO("Automatico"),
    KEYBOARD("Tastiera e mouse"),
    /** Controller virtuale "standard" (Xbox) visto dalla pagina con la Gamepad API. */
    GAMEPAD("Controller"),
}

/**
 * Pulsanti del formato Xbox (anche quelli del controller vero usano queste assegnazioni).
 * [index] = posizione nel controller "standard" della Gamepad API.
 */
enum class XboxButton(val label: String, val index: Int) {
    A("A", 0), B("B", 1), X("X", 2), Y("Y", 3),
    LB("LB", 4), RB("RB", 5), LT("LT", 6), RT("RT", 7),
    VIEW("View", 8), MENU("Menu", 9), L3("L3", 10), R3("R3", 11),
}

/** Cosa fa un tasto: un tasto della tastiera (KeyEvent) o un clic del mouse. */
object PadAction {
    const val NONE = -1
    const val MOUSE_LEFT = -2
    const val MOUSE_RIGHT = -3

    /** Tasti proposti quando si personalizza un pulsante. */
    val CHOICES: List<Int> = buildList {
        add(MOUSE_LEFT); add(MOUSE_RIGHT)
        add(KeyEvent.KEYCODE_SPACE); add(KeyEvent.KEYCODE_ENTER); add(KeyEvent.KEYCODE_ESCAPE)
        add(KeyEvent.KEYCODE_TAB); add(KeyEvent.KEYCODE_SHIFT_LEFT); add(KeyEvent.KEYCODE_CTRL_LEFT)
        add(KeyEvent.KEYCODE_ALT_LEFT); add(KeyEvent.KEYCODE_DEL)
        add(KeyEvent.KEYCODE_DPAD_UP); add(KeyEvent.KEYCODE_DPAD_DOWN)
        add(KeyEvent.KEYCODE_DPAD_LEFT); add(KeyEvent.KEYCODE_DPAD_RIGHT)
        for (c in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) add(c)
        for (c in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) add(c)
        for (c in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12) add(c)
        add(NONE)
    }

    fun label(code: Int): String = when (code) {
        NONE -> "—"
        MOUSE_LEFT -> "Clic"
        MOUSE_RIGHT -> "Clic dx"
        KeyEvent.KEYCODE_SPACE -> "Spazio"
        KeyEvent.KEYCODE_ENTER -> "Invio"
        KeyEvent.KEYCODE_ESCAPE -> "Esc"
        KeyEvent.KEYCODE_TAB -> "Tab"
        KeyEvent.KEYCODE_SHIFT_LEFT -> "Shift"
        KeyEvent.KEYCODE_CTRL_LEFT -> "Ctrl"
        KeyEvent.KEYCODE_ALT_LEFT -> "Alt"
        KeyEvent.KEYCODE_DEL -> "⌫"
        KeyEvent.KEYCODE_DPAD_UP -> "↑"
        KeyEvent.KEYCODE_DPAD_DOWN -> "↓"
        KeyEvent.KEYCODE_DPAD_LEFT -> "←"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "→"
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('A' + (code - KeyEvent.KEYCODE_A)).toString()
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> ('0' + (code - KeyEvent.KEYCODE_0)).toString()
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> "F" + (code - KeyEvent.KEYCODE_F1 + 1)
        else -> KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")
    }
}

/** Impostazioni del pad per un sito. */
data class SitePad(
    val layout: PadLayout = PadLayout.XBOX,
    /** Formato Xbox: levetta sinistra = WASD invece delle frecce. */
    val leftStickWasd: Boolean = false,
    val xbox: Map<XboxButton, Int> = XBOX_DEFAULT,
    /** Tasti personalizzabili dei formati WASD (8) e Tastiera e mouse (i primi 4). */
    val custom: List<Int> = CUSTOM_DEFAULT,
    val wasdMode: WasdMode = WasdMode.ANALOG,
    val output: PadOutput = PadOutput.AUTO,
) {
    fun xboxKey(b: XboxButton): Int = xbox[b] ?: XBOX_DEFAULT.getValue(b)

    companion object {
        /** Come il controller vero in modalità gioco: A Spazio, B X, X Z, Y C, LB Shift, RB Ctrl… */
        val XBOX_DEFAULT = mapOf(
            XboxButton.A to KeyEvent.KEYCODE_SPACE,
            XboxButton.B to KeyEvent.KEYCODE_X,
            XboxButton.X to KeyEvent.KEYCODE_Z,
            XboxButton.Y to KeyEvent.KEYCODE_C,
            XboxButton.LB to KeyEvent.KEYCODE_SHIFT_LEFT,
            XboxButton.RB to KeyEvent.KEYCODE_CTRL_LEFT,
            XboxButton.LT to PadAction.MOUSE_RIGHT,
            XboxButton.RT to PadAction.MOUSE_LEFT,
            XboxButton.VIEW to KeyEvent.KEYCODE_ESCAPE,
            XboxButton.MENU to KeyEvent.KEYCODE_ENTER,
            XboxButton.L3 to KeyEvent.KEYCODE_Q,
            XboxButton.R3 to KeyEvent.KEYCODE_E,
        )
        val CUSTOM_DEFAULT = listOf(
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_Q,
            KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_TAB,
        )
    }
}

/** Impostazioni del pad ricordate per sito (salvate con quelle del desktop). */
object PadSettings {
    private var prefs: SharedPreferences? = null
    private val sites = mutableStateMapOf<String, SitePad>()

    fun init(p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        runCatching {
            val o = JSONObject(p.getString(KEY, null) ?: "{}")
            o.keys().forEach { host -> sites[host] = parse(o.getJSONObject(host)) }
        }
    }

    fun forHost(host: String?): SitePad = sites[host.orEmpty()] ?: SitePad()

    fun update(host: String?, change: (SitePad) -> SitePad) {
        val h = host.orEmpty()
        sites[h] = change(forHost(h))
        save()
    }

    private fun parse(o: JSONObject): SitePad {
        val layout = runCatching { PadLayout.valueOf(o.optString("layout")) }.getOrDefault(PadLayout.XBOX)
        val xbox = XboxButton.entries.associateWith { b ->
            o.optJSONObject("xbox")?.optInt(b.name, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }
                ?: SitePad.XBOX_DEFAULT.getValue(b)
        }
        val arr = o.optJSONArray("custom")
        val custom = SitePad.CUSTOM_DEFAULT.indices.map { i -> arr?.optInt(i, SitePad.CUSTOM_DEFAULT[i]) ?: SitePad.CUSTOM_DEFAULT[i] }
        val mode = runCatching { WasdMode.valueOf(o.optString("wasdMode")) }.getOrDefault(WasdMode.ANALOG)
        val output = runCatching { PadOutput.valueOf(o.optString("output")) }.getOrDefault(PadOutput.AUTO)
        return SitePad(layout, o.optBoolean("wasd", false), xbox, custom, mode, output)
    }

    private fun save() {
        val o = JSONObject()
        sites.forEach { (host, s) ->
            val x = JSONObject()
            s.xbox.forEach { (b, code) -> x.put(b.name, code) }
            o.put(
                host,
                JSONObject().put("layout", s.layout.name).put("wasd", s.leftStickWasd)
                    .put("xbox", x).put("custom", JSONArray(s.custom)).put("wasdMode", s.wasdMode.name).put("output", s.output.name),
            )
        }
        prefs?.edit()?.putString(KEY, o.toString())?.apply()
    }

    private const val KEY = "pad_settings"
}
