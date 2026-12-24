package it.brm4t.desktopmode.web

import kotlin.math.pow

/**
 * Scelte del video per il browser (risoluzione massima, fotogrammi al secondo, qualità) e i
 * conti che ne derivano. Solo logica pura: si prova coi test unitari senza Android.
 */

/** Tetto della risoluzione: le proporzioni restano quelle della finestra del browser. */
enum class WebRes(val label: String, val longSide: Int, val shortSide: Int, val experimental: Boolean = false) {
    P720("720p", 1280, 720),
    P1080("1080p", 1920, 1080),
    P1440("1440p", 2560, 1440),
    P2160("4K", 3840, 2160, experimental = true),
}

enum class WebFps(val fps: Int, val experimental: Boolean = false) {
    // Risparmio: Wi‑Fi deboli o batteria (desktop di testo, presentazioni).
    F15(15),
    F30(30),
    F60(60),
    F120(120, experimental = true),
}

/** Quanti dati per pixel: più alta = meno quadrettoni quando si muove molto (video, giochi). */
enum class WebQuality(val label: String, val factor: Float) {
    LOW("Bassa", 0.5f),
    NORMAL("Normale", 1f),
    HIGH("Alta", 2f),
}

data class WebVideoSettings(
    val res: WebRes = WebRes.P1080,
    val fps: WebFps = WebFps.F30,
    val quality: WebQuality = WebQuality.NORMAL,
)

/** Misura dello schermo virtuale: larghezza, altezza (pixel) e densità. */
data class WebSize(val w: Int, val h: Int, val dpi: Int)

internal object WebShareVideo {
    /**
     * Misura dello schermo virtuale per un browser di [pw]×[ph] pixel veri ([cssW] = larghezza in
     * pixel CSS), al massimo [res] (in verticale i lati si scambiano). Mai più grande della finestra:
     * pixel in più che il browser rimpicciolirebbe costerebbero solo batteria. Multipli di 16 per
     * l'encoder. La densità fa sì che il desktop sia largo quanto la finestra del browser (minimo
     * 900 dp, altrimenti su un telefono non ci starebbe niente): testi della stessa misura delle
     * pagine web, e una risoluzione più alta rende il desktop più nitido, non più piccolo.
     */
    fun sizeFor(pw: Int, ph: Int, cssW: Int, res: WebRes): WebSize {
        val landscape = pw >= ph
        val maxW = if (landscape) res.longSide else res.shortSide
        val maxH = if (landscape) res.shortSide else res.longSide
        val scale = minOf(1f, maxW / pw.toFloat(), maxH / ph.toFloat())
        val w = ((pw * scale).toInt() / 16 * 16).coerceAtLeast(320)
        val h = ((ph * scale).toInt() / 16 * 16).coerceAtLeast(240)
        val dpWidth = maxOf(cssW, 900)
        val dpi = (160f * w / dpWidth).toInt().coerceIn(100, 320)
        return WebSize(w, h, dpi)
    }

    /**
     * Bit al secondo: ~0,1 bit per pixel a 30 fps in qualità normale (1080p ≈ 6 Mbit/s, come
     * prima). Raddoppiando i fotogrammi non serve il doppio: due immagini vicine si somigliano di
     * più, quindi si moltiplica per (fps/30)^0,7 (60 fps ≈ ×1,6; 120 ≈ ×2,6). Col desktop fermo
     * l'encoder ne usa molto meno.
     */
    fun bitRate(w: Int, h: Int, fps: Int, quality: WebQuality): Int {
        val base = w.toDouble() * h * 3.0
        val fpsFactor = (fps / 30.0).pow(0.7)
        return (base * quality.factor * fpsFactor).toLong().coerceIn(1_000_000L, 100_000_000L).toInt()
    }

    /**
     * Livello H.264 che basta per [w]×[h] a [fps] (macroblocchi 16×16 al secondo). Il 4.1 di prima
     * arriva solo a 1080p30: chiedendo di più con quel livello alcuni encoder rifiutano o rallentano.
     * Restituisce il numero del livello ×10 (41, 42, 51, 52); oltre il 5.2 (4K60) si chiede il 5.2
     * e decide l'encoder (solo prove: il 4K a 120 fps non lo regge quasi nessuno).
     */
    fun avcLevel(w: Int, h: Int, fps: Int): Int {
        val mbs = ((w + 15) / 16).toLong() * ((h + 15) / 16)
        val mbps = mbs * fps
        return when {
            mbs <= 8_192 && mbps <= 245_760 -> 41
            mbs <= 8_704 && mbps <= 522_240 -> 42
            mbs <= 36_864 && mbps <= 983_040 -> 51
            else -> 52
        }
    }

    /** Coda massima per browser: mezzo secondo di video, mai meno di 1,5 MB (un fotogramma completo grande). */
    fun maxQueueBytes(bitRate: Int): Long = maxOf(1_500_000L, bitRate / 8L / 2L)

    fun describe(w: Int, h: Int, fps: Int, bitRate: Int): String =
        "${w}×$h · $fps fps · ${"%.1f".format(java.util.Locale.ITALY, bitRate / 1_000_000.0)} Mbit/s"
}
