package it.brm4t.desktopmode.desktop

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** Disposizione dei monitor: ordine delle icone del desktop e lati degli schermi. */
class ScreenLayoutTest {
    @After
    fun tearDown() {
        ScreenLayout.updateIconOrder(emptyList())
    }

    @Test
    fun icone_nellOrdineScelto_nuoveInFondo() {
        ScreenLayout.updateIconOrder(listOf("c", "a"))
        val sorted = ScreenLayout.sortedIcons(listOf("a", "b", "c", "d")) { it }
        assertEquals(listOf("c", "a", "b", "d"), sorted)
    }

    @Test
    fun icone_senzaOrdine_restanoComeSono() {
        assertEquals(listOf("z", "a", "m"), ScreenLayout.sortedIcons(listOf("z", "a", "m")) { it })
    }

    @Test
    fun icone_idNonPiuPresentiIgnorati() {
        ScreenLayout.updateIconOrder(listOf("cancellata", "b", "a"))
        assertEquals(listOf("b", "a"), ScreenLayout.sortedIcons(listOf("a", "b")) { it })
    }

    @Test
    fun latiOpposti() {
        ScreenSide.entries.forEach { assertEquals(it, it.opposite.opposite) }
        assertEquals(ScreenSide.LEFT, ScreenSide.RIGHT.opposite)
        assertEquals(ScreenSide.BOTTOM, ScreenSide.TOP.opposite)
    }
}
