package it.brm4t.desktopmode.desktop

import android.content.Context
import android.media.AudioManager

/**
 * Tasti multimediali del trackpad:
 * - volume e muto agiscono sull'audio del telefono (che esce anche su monitor/TV)
 * - play/pausa e ±10 s vanno al player del PC (KDE Connect), al browser o al Lettore interno; se non ce n'è uno,
 *   all'app musicale del telefono (brano precedente/successivo) tramite il servizio notifiche.
 */
object MediaKeys {
    fun send(context: Context, action: MediaAction) {
        when (action) {
            MediaAction.VOLUME_DOWN -> adjust(context, AudioManager.ADJUST_LOWER)
            MediaAction.VOLUME_UP -> adjust(context, AudioManager.ADJUST_RAISE)
            MediaAction.MUTE -> adjust(context, AudioManager.ADJUST_TOGGLE_MUTE)
            else -> {
                // Brano/video scelto dal bersaglio unico (PC con KDE, browser, Lettore).
                MediaHub.current()?.controls?.let { c ->
                    when (action) {
                        MediaAction.PREVIOUS -> c.seekBy(-10_000)
                        MediaAction.NEXT -> c.seekBy(10_000)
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

    private fun adjust(context: Context, direction: Int) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        // Senza il pannello del volume di sistema: lo schermo bloccato resta nero.
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0) }
    }
}
