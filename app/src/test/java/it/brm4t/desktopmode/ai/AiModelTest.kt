package it.brm4t.desktopmode.ai

import it.brm4t.desktopmode.ai.DownloadMath.Resume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiModelTest {

    private val total = AiModel.SIZE

    @Test
    fun ripresaDelloScaricamento() {
        // Da zero il server risponde 200: si scrive dall'inizio.
        assertEquals(Resume.RESTART, DownloadMath.resume(200, 0, total))
        // Con un pezzo già scaricato e Range accettato: si continua in coda.
        assertEquals(Resume.APPEND, DownloadMath.resume(206, 1_000, total))
        // Il server ignora il Range e manda tutto: il pezzo vecchio va buttato.
        assertEquals(Resume.RESTART, DownloadMath.resume(200, 1_000, total))
        // Range oltre la fine con il file già intero: era finito.
        assertEquals(Resume.COMPLETE, DownloadMath.resume(416, total, total))
        assertEquals(Resume.FAIL, DownloadMath.resume(416, 10, total))
        assertEquals(Resume.FAIL, DownloadMath.resume(404, 0, total))
        // 206 senza aver chiesto un Range non ha senso.
        assertEquals(Resume.FAIL, DownloadMath.resume(206, 0, total))
    }

    @Test
    fun intestazioneRange() {
        assertNull(DownloadMath.rangeHeader(0))
        assertEquals("bytes=1234-", DownloadMath.rangeHeader(1234))
    }

    @Test
    fun spazioLibero() {
        val margin = AiModel.SPACE_MARGIN
        assertTrue(DownloadMath.enoughSpace(total + margin, 0, total))
        assertFalse(DownloadMath.enoughSpace(total + margin - 1, 0, total))
        // Con metà già scaricata basta lo spazio per l'altra metà.
        assertTrue(DownloadMath.enoughSpace(total / 2 + margin + 1, total / 2, total))
    }

    @Test
    fun testiDiAvanzamento() {
        assertEquals("1.234 / 2.481 MB", DownloadMath.progressText(1_234_000_000, total))
        assertEquals("", DownloadMath.etaText(1_000, 0.0))
        assertEquals("40 s", DownloadMath.etaText(40_000_000, 1_000_000.0))
        assertEquals("circa 3 min", DownloadMath.etaText(180_000_000, 1_000_000.0))
        assertEquals("18,4 MB/s", DownloadMath.speedText(18_400_000.0))
    }

    @Test
    fun paroleAlSecondo() {
        assertEquals(4, AiText.words("  Ciao a tutti,\nbuongiorno "))
        assertEquals(0.0, AiText.wordsPerSecond("uno due", 100), 0.0)
        assertEquals(10.0, AiText.wordsPerSecond("a b c d e f g h i j", 1_000), 0.001)
    }
}
