package it.brm4t.desktopmode.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatFilesTest {

    @Test
    fun titoloDallaPrimaDomanda() {
        val turns = listOf(ChatTurn(true, "  Scrivimi una mail\nper spostare   la riunione "), ChatTurn(false, "Certo"))
        assertEquals("Scrivimi una mail per spostare la riunione", ChatFiles.title(turns))
        val long = ChatFiles.title(listOf(ChatTurn(true, "parola ".repeat(30))))
        assertEquals(60, long.length)
        assertEquals('…', long.last())
        assertEquals("Chat", ChatFiles.title(emptyList()))
    }

    @Test
    fun fileERilettura() {
        val turns = listOf(ChatTurn(true, "Ciao"), ChatTurn(false, "Ciao! «Come» va?\nBene"))
        val chat = SavedChat(ChatInfo(1_700_000_000_000, "Ciao", 1_700_000_100_000, 2), turns)
        val back = ChatFiles.decode(ChatFiles.encode(chat))!!
        assertEquals(chat.info, back.info)
        assertEquals(turns, back.turns)
        assertNull(ChatFiles.decode("rotto"))
    }
}
