package it.brm4t.desktopmode.desktop

import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap

/** Una notifica del telefono da mostrare nel pannello sulla TV. */
data class DesktopNotification(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postTime: Long,
    val contentIntent: PendingIntent?,
    val clearable: Boolean,
    val autoCancel: Boolean,
    /** Pulsanti della notifica (Rispondi, Segna come letto…), al massimo 3 come sul telefono. */
    val actions: List<NotificationAction> = emptyList(),
)

/** Pulsante di una notifica; [remoteInput] != null = chiede un testo (risposta rapida). */
class NotificationAction(
    val title: String,
    val intent: PendingIntent,
    val remoteInput: RemoteInput?,
) {
    val isReply: Boolean get() = remoteInput != null

    /**
     * Esegue il pulsante; per la risposta rapida [reply] è il testo da mandare all'app.
     * true = inviato (l'app può comunque ignorarlo).
     */
    fun send(context: Context, reply: String? = null): Boolean {
        val fill = Intent()
        val ri = remoteInput
        if (ri != null) {
            if (reply.isNullOrBlank()) return false
            RemoteInput.addResultsToIntent(
                arrayOf(ri),
                fill,
                Bundle().apply { putCharSequence(ri.resultKey, reply) },
            )
            RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
        }
        return try {
            // Alcuni pulsanti aprono un'attività dell'app: permessa anche se siamo in background.
            val options = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                @Suppress("DEPRECATION")
                options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            }
            intent.send(context, 0, fill, null, null, null, options.toBundle())
            true
        } catch (e: Exception) {
            Log.w("NotificationAction", "Pulsante \"$title\" non riuscito", e)
            false
        }
    }
}

/** Brano/video in riproduzione (da qualsiasi app con una sessione multimediale). */
data class NowPlaying(
    val packageName: String,
    val title: String,
    val artist: String,
    val art: ImageBitmap?,
    val isPlaying: Boolean,
)

/** Azioni disponibili quando il servizio notifiche è attivo. */
interface NotificationControl {
    fun dismiss(key: String)
    fun dismissAll()
    fun playPause()
    fun next()
    fun previous()
}
