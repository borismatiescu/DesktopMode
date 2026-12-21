package it.brm4t.desktopmode.desktop

import android.app.Notification
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Con l'"Accesso alle notifiche" concesso:
 * - legge le notifiche del telefono → pannello notifiche sulla TV;
 * - vede le sessioni multimediali (Spotify, YouTube…) → "Ora in riproduzione" con i controlli.
 */
class DesktopNotificationListener : NotificationListenerService() {

    private var sessionManager: MediaSessionManager? = null
    private var controllers: List<MediaController> = emptyList()
    private val callbacks = mutableMapOf<MediaController, MediaController.Callback>()
    private var current: MediaController? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        updateControllers(list.orEmpty())
    }

    private val control = object : NotificationControl {
        override fun dismiss(key: String) {
            runCatching { cancelNotification(key) }
        }

        override fun dismissAll() {
            runCatching { cancelAllNotifications() }
        }

        override fun playPause() {
            val c = current ?: return
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) {
                c.transportControls.pause()
            } else {
                c.transportControls.play()
            }
        }

        override fun next() {
            current?.transportControls?.skipToNext()
        }

        override fun previous() {
            current?.transportControls?.skipToPrevious()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        DesktopSession.notificationControl = control
        refreshNotifications()
        try {
            val msm = getSystemService(MediaSessionManager::class.java)
            val me = ComponentName(this, DesktopNotificationListener::class.java)
            msm.addOnActiveSessionsChangedListener(sessionsListener, me)
            sessionManager = msm
            updateControllers(msm.getActiveSessions(me))
        } catch (e: SecurityException) {
            Log.w(TAG, "Sessioni multimediali non accessibili", e)
        }
    }

    override fun onListenerDisconnected() {
        sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
        sessionManager = null
        updateControllers(emptyList())
        if (DesktopSession.notificationControl === control) DesktopSession.notificationControl = null
        DesktopSession.notifications = emptyList()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshNotifications()
        if (sbn != null && shouldPopup(sbn)) {
            DesktopSession.notifications.firstOrNull { it.key == sbn.key }?.let(DesktopSession::showNotificationPopup)
        }
    }

    /** Ultima volta che ogni notifica ha fatto il popup (gli aggiornamenti "silenziosi" non lo rifanno). */
    private val popped = mutableMapOf<String, Long>()

    /**
     * Popup solo per notifiche che sul telefono avvisano davvero (importanza normale o alta),
     * non per quelle in corso (download, navigatore) né per gli aggiornamenti "avvisa una volta".
     */
    private fun shouldPopup(sbn: StatusBarNotification): Boolean {
        if (!shouldShow(sbn)) return false
        val n = sbn.notification
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return false
        val seen = popped[sbn.key]
        if (seen != null && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0) return false
        if (seen == sbn.postTime) return false
        val ranking = Ranking()
        val alerting = runCatching {
            currentRanking.getRanking(sbn.key, ranking) &&
                ranking.importance >= android.app.NotificationManager.IMPORTANCE_DEFAULT
        }.getOrDefault(true)
        if (!alerting) return false
        popped[sbn.key] = sbn.postTime
        if (popped.size > 200) popped.keys.take(100).forEach(popped::remove)
        return true
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = refreshNotifications()

    // --- Notifiche ---

    private fun refreshNotifications() {
        val list = try {
            activeNotifications.orEmpty()
        } catch (e: Exception) {
            return
        }
        DesktopSession.notifications = list
            .filter { shouldShow(it) }
            .sortedByDescending { it.postTime }
            .take(50)
            .map { toDesktopNotification(it) }
    }

    private fun shouldShow(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        // Le nostre notifiche no (download, siti: hanno già il loro posto), tranne quella di prova.
        if (sbn.packageName == packageName && n.channelId != it.brm4t.desktopmode.presentation.TestNotification.CHANNEL) return false
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        // La musica va in "Ora in riproduzione", non nella lista.
        if (n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return false
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)
        return !title.isNullOrBlank() || !text.isNullOrBlank()
    }

    private fun toDesktopNotification(sbn: StatusBarNotification): DesktopNotification {
        val n = sbn.notification
        val extras = n.extras
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
        return DesktopNotification(
            key = sbn.key,
            packageName = sbn.packageName,
            appLabel = appLabel(sbn.packageName),
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            text = text?.toString().orEmpty(),
            postTime = sbn.postTime,
            contentIntent = n.contentIntent,
            clearable = sbn.isClearable,
            autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0,
            actions = actionsOf(n),
        )
    }

    /** Pulsanti della notifica; per la risposta rapida serve un RemoteInput che accetti testo libero. */
    private fun actionsOf(n: Notification): List<NotificationAction> =
        n.actions.orEmpty().mapNotNull { a ->
            val intent = a.actionIntent ?: return@mapNotNull null
            val title = a.title?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val input = a.remoteInputs?.firstOrNull { it.allowFreeFormInput }
            NotificationAction(title, intent, input)
        }.take(3)

    private val labelCache = mutableMapOf<String, String>()

    private fun appLabel(pkg: String): String = labelCache.getOrPut(pkg) {
        try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    // --- Musica ---

    private fun updateControllers(list: List<MediaController>) {
        callbacks.forEach { (c, cb) -> c.unregisterCallback(cb) }
        callbacks.clear()
        // La nostra sessione (notifica multimediale di PC/browser/Lettore) non è "musica del telefono".
        controllers = list.filter { it.packageName != packageName }
        controllers.forEach { c ->
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = refreshNowPlaying()
                override fun onMetadataChanged(metadata: MediaMetadata?) = refreshNowPlaying()
                override fun onSessionDestroyed() = refreshNowPlaying()
            }
            c.registerCallback(cb)
            callbacks[c] = cb
        }
        refreshNowPlaying()
    }

    /** Sceglie la sessione da mostrare: quella che sta suonando, altrimenti la più recente. */
    private fun refreshNowPlaying() {
        val playing = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val chosen = playing ?: controllers.firstOrNull { it.metadata != null }
        current = chosen
        val meta = chosen?.metadata
        DesktopSession.nowPlaying = if (chosen == null || meta == null) {
            null
        } else {
            val art: Bitmap? = meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            NowPlaying(
                packageName = chosen.packageName,
                title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
                    ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty(),
                artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty(),
                art = art?.let { runCatching { it.asImageBitmap() }.getOrNull() },
                isPlaying = chosen.playbackState?.state == PlaybackState.STATE_PLAYING,
            )
        }
    }

    private companion object {
        const val TAG = "DesktopNotifListener"
    }
}
