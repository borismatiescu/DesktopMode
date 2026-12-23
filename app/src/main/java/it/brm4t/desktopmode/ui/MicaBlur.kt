package it.brm4t.desktopmode.ui

/**
 * Sfocatura dello sfondo per la Mica, in puro Kotlin (gira una volta sola, quando cambia lo sfondo,
 * su un'immagine già rimpicciolita a ~320 pixel: pochi millisecondi).
 *
 * Sfocatura "a scatola" (media dei pixel vicini) separabile, prima in orizzontale poi in verticale,
 * ripetuta [passes] volte: con 3 passate il risultato è praticamente una gaussiana, morbido e senza
 * i quadretti che dà un'immagine minuscola ingrandita. Ai bordi si ripete il pixel del bordo
 * (niente aloni scuri). Pixel ARGB come in Bitmap.getPixels.
 */
internal fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int, passes: Int = 3): IntArray {
    require(pixels.size == width * height) { "pixels deve avere width*height elementi" }
    if (radius <= 0 || width == 0 || height == 0) return pixels.copyOf()
    val src = pixels.copyOf()
    val dst = IntArray(src.size)
    repeat(passes) {
        // Righe
        for (y in 0 until height) blurLine(src, dst, start = y * width, step = 1, n = width, r = radius)
        // Colonne (sul risultato delle righe)
        for (x in 0 until width) blurLine(dst, src, start = x, step = width, n = height, r = radius)
    }
    return src
}

/** Media mobile di [n] pixel a passo [step] da [start], finestra 2r+1, bordi ripetuti. */
private fun blurLine(src: IntArray, dst: IntArray, start: Int, step: Int, n: Int, r: Int) {
    val div = 2 * r + 1
    var a = 0
    var red = 0
    var g = 0
    var b = 0
    for (k in -r..r) {
        val p = src[start + step * k.coerceIn(0, n - 1)]
        a += p ushr 24
        red += (p shr 16) and 0xFF
        g += (p shr 8) and 0xFF
        b += p and 0xFF
    }
    for (i in 0 until n) {
        dst[start + step * i] = ((a / div) shl 24) or ((red / div) shl 16) or ((g / div) shl 8) or (b / div)
        // La finestra scorre di uno: esce il pixel più a sinistra, entra quello dopo la destra.
        val out = src[start + step * (i - r).coerceAtLeast(0)]
        val inn = src[start + step * (i + r + 1).coerceAtMost(n - 1)]
        a += (inn ushr 24) - (out ushr 24)
        red += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
        g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
        b += (inn and 0xFF) - (out and 0xFF)
    }
}
