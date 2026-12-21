package it.brm4t.desktopmode.desktop

import android.content.Context
import android.media.AudioManager

/**
 * Tasti multimediali del trackpad:
 * - volume e muto agiscono sul player in corso (PC con KDE Connect, browser, Lettore) se ha un
 *   volume suo; altrimenti sull'audio del telefono (che esce anche su monitor/TV). Con il player
 *   già al massimo, Vol + alza il volume del telefono.
 * - play/pausa e ⏮/⏭ vanno allo stesso player (⏮/⏭ cambiano brano sul PC, altrimenti ±10 s);
 *   se non ce n'è uno, all'app musicale del telefono tramite il servizio notifiche.
 */
object MediaKeys {
    /** Passo del volume del player per ogni tocco. */
    private const val VOLUME_STEP = 0.1f

    /** Volume del player prima del muto, per ripristinarlo. */
    private var beforeMute = 1f

    fun send(context: Context, action: MediaAction) {
        when (action) {
            MediaAction.VOLUME_DOWN, MediaAction.VOLUME_UP, MediaAction.MUTE -> volume(context, action)
            else -> {
                // Brano/video scelto dal bersaglio unico (PC con KDE, browser, Lettore).
                MediaHub.current()?.let { entry ->
                    val c = entry.controls
                    when (action) {
                        MediaAction.PREVIOUS -> if (entry.now.tracks) c.previous() else c.seekBy(-10_000)
                        MediaAction.NEXT -> if (entry.now.tracks) c.next() else c.seekBy(10_000)
                        else -> c.playPause()
                    }
                    return
                }
                if (DesktopSession.presentationHost?.mediaAction(action) == true) return
                val control = DesktopSession.notificationControl ?: return
                when (action) {
                    MediaAction.PREVIOUS -> control.previous()
                    MediaAction.NEXT -> control.next()
                    else -> control.playPause()
                }
            }
        }
    }

    private fun volume(context: Context, action: MediaAction) {
        val c = MediaHub.current()?.controls
        val v = c?.volume
        if (c == null || v == null) {
            adjust(
                context,
                when (action) {
                    MediaAction.VOLUME_DOWN -> AudioManager.ADJUST_LOWER
                    MediaAction.VOLUME_UP -> AudioManager.ADJUST_RAISE
                    else -> AudioManager.ADJUST_TOGGLE_MUTE
                },
            )
            return
        }
        when (action) {
            MediaAction.MUTE -> if (v > 0f) {
                beforeMute = v
                c.setVolume(0f)
            } else {
                c.setVolume(beforeMute.coerceAtLeast(VOLUME_STEP))
            }
            MediaAction.VOLUME_DOWN -> c.setVolume(stepped(v, -1))
            else -> if (v >= 0.999f) adjust(context, AudioManager.ADJUST_RAISE) else c.setVolume(stepped(v, 1))
        }
    }

    /** Volume al passo successivo (arrotondato ai decimi, così i tocchi tornano sempre agli stessi valori). */
    private fun stepped(v: Float, dir: Int): Float =
        ((Math.round(v / VOLUME_STEP) + dir) * VOLUME_STEP).coerceIn(0f, 1f)

    private fun adjust(context: Context, direction: Int) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        // Senza il pannello del volume di sistema: lo schermo bloccato resta nero.
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0) }
    }
}
