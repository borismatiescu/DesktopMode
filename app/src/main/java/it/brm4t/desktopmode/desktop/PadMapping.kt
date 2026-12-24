package it.brm4t.desktopmode.desktop

import android.view.KeyEvent

/**
 * Parte pura dei controller (senza chiamate Android: si prova sul PC; le costanti di KeyEvent sono
 * numeri fissi).
 */
object PadMapping {
    /** Pad "in più" nelle pagine (Gamepad API, indici 1..3): lo 0 resta quello di sempre. */
    const val MAX_EXTERNAL = 3

    /**
     * Pulsante del controller "standard" della Gamepad API per un tasto Android: 0 A, 1 B, 2 X, 3 Y,
     * 4 LB, 5 RB, 6 LT, 7 RT, 8 Select, 9 Start, 10-11 levette premute, 12-15 croce, 16 guida.
     * -1 = non è un pulsante del controller.
     */
    fun standardButton(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> 0
        KeyEvent.KEYCODE_BUTTON_B -> 1
        KeyEvent.KEYCODE_BUTTON_X -> 2
        KeyEvent.KEYCODE_BUTTON_Y -> 3
        KeyEvent.KEYCODE_BUTTON_L1 -> 4
        KeyEvent.KEYCODE_BUTTON_R1 -> 5
        KeyEvent.KEYCODE_BUTTON_L2 -> 6
        KeyEvent.KEYCODE_BUTTON_R2 -> 7
        KeyEvent.KEYCODE_BUTTON_SELECT -> 8
        KeyEvent.KEYCODE_BUTTON_START -> 9
        KeyEvent.KEYCODE_BUTTON_THUMBL -> 10
        KeyEvent.KEYCODE_BUTTON_THUMBR -> 11
        KeyEvent.KEYCODE_DPAD_UP -> 12
        KeyEvent.KEYCODE_DPAD_DOWN -> 13
        KeyEvent.KEYCODE_DPAD_LEFT -> 14
        KeyEvent.KEYCODE_DPAD_RIGHT -> 15
        KeyEvent.KEYCODE_BUTTON_MODE -> 16
        else -> -1
    }

    /**
     * Posto (1..[MAX_EXTERNAL]) del controller esterno [id] fra quelli esterni collegati
     * ([externalIds]): in ordine di collegamento (gli id di Android crescono), così non cambia
     * finché resta collegato. 0 = non è fra quelli o non c'è più posto.
     */
    fun slot(externalIds: Collection<Int>, id: Int): Int {
        val i = externalIds.sorted().indexOf(id)
        return if (i in 0 until MAX_EXTERNAL) i + 1 else 0
    }
}
