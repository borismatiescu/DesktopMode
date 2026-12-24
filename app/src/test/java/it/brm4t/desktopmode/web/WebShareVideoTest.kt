package it.brm4t.desktopmode.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Misura dello schermo del browser, velocità dei dati e livello H.264 per le scelte del video. */
class WebShareVideoTest {
    @Test
    fun finestraGrande_scendeAlTetto() {
        // Monitor 4K a schermo intero (dpr 1,5: 2560 pixel CSS).
        assertEquals(WebSize(1920, 1072, 120), WebShareVideo.sizeFor(3840, 2160, 2560, WebRes.P1080))
        assertEquals(WebSize(2560, 1440, 160), WebShareVideo.sizeFor(3840, 2160, 2560, WebRes.P1440))
        assertEquals(WebSize(3840, 2160, 240), WebShareVideo.sizeFor(3840, 2160, 2560, WebRes.P2160))
        assertEquals(WebSize(1280, 720, 100), WebShareVideo.sizeFor(3840, 2160, 2560, WebRes.P720))
    }

    @Test
    fun finestraPiccola_nonSiIngrandisce() {
        // Portatile 1366×768 con le barre del browser: il tetto 4K non cambia niente.
        val s = WebShareVideo.sizeFor(1366, 650, 1366, WebRes.P2160)
        assertEquals(1360, s.w)
        assertEquals(640, s.h)
        assertEquals(WebShareVideo.sizeFor(1366, 650, 1366, WebRes.P1080), s)
    }

    @Test
    fun verticale_latiScambiati() {
        // Telefono in verticale: 1080 di larghezza al massimo col tetto 1080p.
        val s = WebShareVideo.sizeFor(1440, 3120, 412, WebRes.P1080)
        assertTrue(s.w <= 1080 && s.h <= 1920)
        assertEquals(0, s.w % 16)
        assertEquals(0, s.h % 16)
    }

    @Test
    fun bitRate_comePrimaA1080p30_crescePiuPianoDegliFps() {
        val base = WebShareVideo.bitRate(1920, 1080, 30, WebQuality.NORMAL)
        assertEquals(1920 * 1080 * 3, base)
        val f60 = WebShareVideo.bitRate(1920, 1080, 60, WebQuality.NORMAL)
        assertTrue(f60 > base * 3 / 2 && f60 < base * 2)
        val f15 = WebShareVideo.bitRate(1920, 1080, 15, WebQuality.NORMAL)
        assertTrue(f15 > base / 2 && f15 < base)
        assertEquals(base * 2, WebShareVideo.bitRate(1920, 1080, 30, WebQuality.HIGH))
        assertEquals(100_000_000, WebShareVideo.bitRate(3840, 2160, 120, WebQuality.HIGH))
        assertEquals(1_000_000, WebShareVideo.bitRate(320, 240, 30, WebQuality.LOW))
    }

    @Test
    fun livello_bastaPerMisuraEFps() {
        assertEquals(41, WebShareVideo.avcLevel(1920, 1072, 30))
        assertEquals(42, WebShareVideo.avcLevel(1920, 1080, 60))
        assertEquals(51, WebShareVideo.avcLevel(1920, 1080, 120))
        assertEquals(51, WebShareVideo.avcLevel(2560, 1440, 60))
        assertEquals(51, WebShareVideo.avcLevel(3840, 2160, 30))
        assertEquals(52, WebShareVideo.avcLevel(3840, 2160, 60))
    }

    @Test
    fun coda_mezzoSecondoMaiMenoDi1virgola5MB() {
        assertEquals(1_500_000L, WebShareVideo.maxQueueBytes(6_000_000))
        assertEquals(5_000_000L, WebShareVideo.maxQueueBytes(80_000_000))
    }
}
