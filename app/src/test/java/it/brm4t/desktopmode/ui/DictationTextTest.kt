package it.brm4t.desktopmode.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DictationTextTest {

    @Test
    fun pezziAttaccatiConSpazioEMaiuscola() {
        assertEquals("Ciao", DictationText.join("", "ciao"))
        assertEquals("Ciao come stai", DictationText.join("Ciao", "come stai"))
        assertEquals("Fatto. Poi andiamo", DictationText.join("Fatto.", "poi andiamo"))
        assertEquals("Ciao, Marco", DictationText.join("Ciao", ", Marco"))
        // Pezzo vuoto: il testo (magari scritto a mano) resta com'è.
        assertEquals("Ciao  ", DictationText.join("Ciao  ", "   "))
        // Testo scritto a mano nella casella che finisce con lo spazio.
        assertEquals("Uno due", DictationText.join("Uno ", "due"))
    }

    @Test
    fun storicoRecentePerPrimoSenzaDoppioni() {
        var h = DictationText.remember(emptyList(), "uno")
        h = DictationText.remember(h, "due")
        h = DictationText.remember(h, " uno ")
        assertEquals(listOf("uno", "due"), h)
        assertEquals(listOf("uno", "due"), DictationText.remember(h, "   "))
    }

    @Test
    fun correzioneSostituisceLaVersionePrecedente() {
        val h = listOf("ciao mondo", "altro")
        assertEquals(listOf("Ciao, mondo!", "altro"), DictationText.remember(h, "Ciao, mondo!", old = "ciao mondo"))
        // Testo cancellato tutto: la vecchia versione sparisce.
        assertEquals(listOf("altro"), DictationText.remember(h, "", old = "ciao mondo"))
    }

    @Test
    fun storicoTagliato() {
        val h = (1..12).fold(emptyList<String>()) { acc, i -> DictationText.remember(acc, "t$i") }
        assertEquals(DictationText.MAX_HISTORY, h.size)
        assertEquals("t12", h.first())
    }
}
