package it.brm4t.desktopmode.desktop

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

/** Controller: pulsanti della Gamepad API e posti dei controller esterni. */
class PadMappingTest {
    @Test
    fun pulsantiStandard() {
        assertEquals(0, PadMapping.standardButton(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(3, PadMapping.standardButton(KeyEvent.KEYCODE_BUTTON_Y))
        assertEquals(9, PadMapping.standardButton(KeyEvent.KEYCODE_BUTTON_START))
        assertEquals(15, PadMapping.standardButton(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals(16, PadMapping.standardButton(KeyEvent.KEYCODE_BUTTON_MODE))
        assertEquals(-1, PadMapping.standardButton(KeyEvent.KEYCODE_A))
    }

    @Test
    fun postiInOrdineDiCollegamento() {
        // Gli id di Android crescono a ogni collegamento: il primo collegato è il giocatore +1.
        val ids = listOf(31, 12, 20)
        assertEquals(1, PadMapping.slot(ids, 12))
        assertEquals(2, PadMapping.slot(ids, 20))
        assertEquals(3, PadMapping.slot(ids, 31))
        assertEquals(0, PadMapping.slot(ids, 7))
        // Oltre il terzo non c'è posto.
        assertEquals(0, PadMapping.slot(listOf(1, 2, 3, 4), 4))
        // Tolto il primo, gli altri avanzano.
        assertEquals(1, PadMapping.slot(listOf(20, 31), 20))
    }
}
