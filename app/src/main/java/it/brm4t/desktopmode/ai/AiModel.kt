package it.brm4t.desktopmode.ai

import java.util.Locale

/**
 * Il modello dell'Assistente: Gemma 4 E2B in formato LiteRT-LM (Apache 2.0, libero su Hugging Face,
 * niente accesso da chiedere). File "generico" che gira su CPU e GPU: quello col suffisso -gpu è
 * per il Web, gli altri (Tensor, Qualcomm QCS…) sono per NPU di altri chip.
 */
object AiModel {
    const val NAME = "Gemma 4 E2B"
    const val FILE = "gemma-4-E2B-it.litertlm"
    const val URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/$FILE"

    /** Dimensione esatta (API di Hugging Face, 25/12/2026): il file è completo solo se è lunga così. */
    const val SIZE = 2_481_831_936L

    /** Spazio da lasciare libero oltre al modello (il telefono non deve restare a zero). */
    const val SPACE_MARGIN = 1_000_000_000L
}

/** Conti dello scaricamento, staccati da Android per i test sul PC. */
internal object DownloadMath {

    /**
     * Cosa fare con la risposta del server quando si avevano già [have] byte:
     * - 206 con [have] > 0 = riprende da lì;
     * - 200 = il server ricomincia dall'inizio (non sa riprendere): si butta il pezzo vecchio;
     * - 416 con [have] == [total] = era già tutto scaricato;
     * - altro = errore.
     */
    enum class Resume { APPEND, RESTART, COMPLETE, FAIL }

    fun resume(code: Int, have: Long, total: Long): Resume = when {
        code == 206 && have > 0 -> Resume.APPEND
        code == 200 -> Resume.RESTART
        code == 416 && have == total -> Resume.COMPLETE
        else -> Resume.FAIL
    }

    /** Intestazione Range per riprendere (null = si parte da zero). */
    fun rangeHeader(have: Long): String? = if (have > 0) "bytes=$have-" else null

    /** Spazio libero sufficiente per i byte che mancano più il margine. */
    fun enoughSpace(free: Long, have: Long, total: Long, margin: Long = AiModel.SPACE_MARGIN): Boolean =
        free >= (total - have).coerceAtLeast(0) + margin

    /** "1.234 / 2.482 MB" (megabyte decimali, come li mostra Android). */
    fun progressText(done: Long, total: Long): String {
        val f = { b: Long -> String.format(Locale.ITALY, "%,d", b / 1_000_000) }
        return "${f(done)} / ${f(total)} MB"
    }

    /** Tempo che manca a [bytesPerSecond]: "circa 3 min", "40 s", "" se non si sa ancora. */
    fun etaText(remaining: Long, bytesPerSecond: Double): String {
        if (bytesPerSecond < 1.0 || remaining <= 0) return ""
        val s = (remaining / bytesPerSecond).toLong()
        return if (s >= 90) "circa ${(s + 30) / 60} min" else "$s s"
    }

    /** "18,4 MB/s". */
    fun speedText(bytesPerSecond: Double): String =
        String.format(Locale.ITALY, "%.1f MB/s", bytesPerSecond / 1_000_000)
}

/** Conti delle risposte (velocità mostrata e scritta nel log). */
internal object AiText {
    /** Parole in [text]: pezzi separati da spazi. */
    fun words(text: String): Int = text.split(Regex("\\s+")).count { it.isNotEmpty() }

    /** Parole al secondo dopo [millis] ms di scrittura (0 se troppo presto per dirlo). */
    fun wordsPerSecond(text: String, millis: Long): Double =
        if (millis < 200) 0.0 else words(text) * 1000.0 / millis
}
