package it.brm4t.desktopmode.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTurnsTest {

    private fun chat(vararg texts: String) = texts.mapIndexed { i, t -> ChatTurn(user = i % 2 == 0, text = t) }

    @Test
    fun salvataggioERilettura() {
        val turns = chat("Ciao", "Ciao! «Come» va?\nRiga due", "Bene")
        assertEquals(turns, ChatTurns.decode(ChatTurns.encode(turns)))
        assertEquals(emptyList<ChatTurn>(), ChatTurns.decode(null))
        assertEquals(emptyList<ChatTurn>(), ChatTurns.decode("non è json"))
    }

    @Test
    fun salvaSoloGliUltimi() {
        val many = (1..100).map { ChatTurn(it % 2 == 1, "m$it") }
        val back = ChatTurns.decode(ChatTurns.encode(many))
        assertEquals(ChatTurns.MAX_SAVED, back.size)
        assertEquals("m100", back.last().text)
    }

    @Test
    fun cronologiaPerIlModello() {
        val turns = chat("a".repeat(50), "b".repeat(50), "c".repeat(50), "d".repeat(50))
        // Ci sta tutto.
        assertEquals(turns, ChatTurns.forContext(turns, 1_000))
        // Ci stanno gli ultimi tre, ma il primo sarebbe una risposta: si parte dalla domanda dopo.
        val cut = ChatTurns.forContext(turns, 160)
        assertEquals(2, cut.size)
        assertTrue(cut.first().user)
        // Nemmeno un messaggio ci sta: cronologia vuota.
        assertEquals(0, ChatTurns.forContext(turns, 10).size)
    }
}
