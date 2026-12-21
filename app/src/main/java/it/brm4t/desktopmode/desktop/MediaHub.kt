package it.brm4t.desktopmode.desktop

import android.os.SystemClock
import it.brm4t.desktopmode.kde.KdeConnect

/** Da dove viene il brano/video comandato dalla barra di avanzamento e dalla notifica. */
enum class MediaKind { PC, BROWSER, PLAYER }

/**
 * Brano/video in corso: tempi in millisecondi, [at] = quando è stata letta [positionMs]
 * (elapsedRealtime). Mentre suona la posizione vera si ricava con [positionNow].
 */
data class MediaNow(
    val kind: MediaKind,
    val title: String,
    val subtitle: String,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val at: Long,
    val canSeek: Boolean,
    /** ⏮ ⏭ cambiano brano (player del PC); altrimenti saltano di 10 secondi. */
    val tracks: Boolean,
    /** Volume del player (0..1, 0 = muto); null = non ne ha uno suo. */
    val volume: Float? = null,
) {
    fun positionNow(now: Long = SystemClock.elapsedRealtime()): Long {
        val p = if (playing) positionMs + (now - at) else positionMs
        return if (durationMs > 0) p.coerceIn(0, durationMs) else p.coerceAtLeast(0)
    }
}

/** Comandi del brano/video in corso. */
interface MediaControls {
    fun playPause()
    fun seekTo(ms: Long)
    fun seekBy(ms: Long)
    /** Brano successivo (PC) o +10 s. */
    fun next()
    /** Brano precedente (PC) o −10 s. */
    fun previous()

    /** Volume del player (0..1, 0 = muto); null = il player non ha un volume suo (si usa quello del telefono). */
    val volume: Float? get() = null
    fun setVolume(volume: Float) {}
}

class MediaEntry(val now: MediaNow, val controls: MediaControls)

/**
 * Un solo "bersaglio" multimediale per la barra di avanzamento del telefono e la notifica:
 * il player del PC collegato con KDE Connect, il video nel FireBrowser o il Lettore interno.
 * Vince quello che sta suonando; a pari merito il PC se lo si sta comandando (opzione KDE),
 * altrimenti le app interne. Legge solo stato Compose: chi lo chiama si aggiorna da solo.
 */
object MediaHub {
    fun current(): MediaEntry? {
        val pc = KdeConnect.media()
        val local = DesktopSession.presentationHost?.media()
        val ordered = if (KdeConnect.inputActive) listOf(pc, local) else listOf(local, pc)
        return ordered.firstOrNull { it?.now?.playing == true } ?: ordered.firstOrNull { it != null }
    }

    fun playPause() = current()?.controls?.playPause()
    fun seekTo(ms: Long) = current()?.controls?.seekTo(ms)
}
