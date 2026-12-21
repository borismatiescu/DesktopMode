package it.brm4t.desktopmode.desktop

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import it.brm4t.desktopmode.MainActivity
import it.brm4t.desktopmode.R
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/**
 * Notifica stile media player (come Spotify) per il brano/video del [MediaHub]: player del PC
 * con KDE Connect, video nel FireBrowser o nel Lettore interno. Titolo, ⏮ ⏯ ⏭ e barra di
 * avanzamento trascinabile, anche dalla schermata di blocco e dalle impostazioni rapide.
 * Le app musicali del telefono hanno già la loro: qui non c'entrano.
 */
object MediaNotifier {
    private const val TAG = "MediaNotifier"
    private const val CHANNEL = "media_controls"
    private const val ID = 4711
    const val ACTION = "it.brm4t.desktopmode.MEDIA_ACTION"
    const val EXTRA = "what"

    private var appContext: Context? = null
    private var session: MediaSession? = null
    private var shown: MediaNow? = null
    private var started = false

    fun init(context: Context) {
        if (started) return
        started = true
        appContext = context.applicationContext
        MainScope().launch {
            snapshotFlow { MediaHub.current()?.now }.collect { update(it) }
        }
    }

    private fun session(context: Context): MediaSession {
        session?.let { return it }
        val s = MediaSession(context, "DesktopMode")
        s.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = toggle(wantPlaying = true)
            override fun onPause() = toggle(wantPlaying = false)
            override fun onSkipToNext() { MediaHub.current()?.controls?.next() }
            override fun onSkipToPrevious() { MediaHub.current()?.controls?.previous() }
            override fun onFastForward() { MediaHub.current()?.controls?.seekBy(10_000) }
            override fun onRewind() { MediaHub.current()?.controls?.seekBy(-10_000) }
            override fun onSeekTo(pos: Long) { MediaHub.current()?.controls?.seekTo(pos) }
            override fun onStop() { MediaHub.current()?.takeIf { it.now.playing }?.controls?.playPause() }
        })
        // Tocco sulla notifica: apre DesktopMode.
        s.setSessionActivity(openApp(context))
        session = s
        return s
    }

    private fun toggle(wantPlaying: Boolean) {
        val e = MediaHub.current() ?: return
        if (e.now.playing != wantPlaying) e.controls.playPause()
    }

    /** Pulsanti della notifica (Android 12 e precedenti; dal 13 il sistema usa la sessione). */
    fun handle(what: String?) {
        val e = MediaHub.current() ?: return
        when (what) {
            "prev" -> e.controls.previous()
            "next" -> e.controls.next()
            else -> e.controls.playPause()
        }
    }

    private var askedPermission = false

    /** Permesso delle notifiche (Android 13+): chiesto una volta, poi si riprova. */
    private fun canNotify(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 33) return true
        if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return true
        // La richiesta apre una schermata: solo con l'app in primo piano (un brano partito sul PC
        // mentre si usa un'altra app non deve far comparire DesktopMode). Si riprova al prossimo brano.
        val me = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(me)
        val foreground = me.importance == android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        if (!askedPermission && foreground) {
            askedPermission = true
            it.brm4t.desktopmode.presentation.PermissionRequestActivity.request(
                context,
                listOf(android.Manifest.permission.POST_NOTIFICATIONS),
            ) { granted ->
                if (granted) {
                    shown = null
                    update(MediaHub.current()?.now)
                }
            }
        }
        return false
    }

    @android.annotation.SuppressLint("MissingPermission") // controllato da canNotify()
    private fun update(now: MediaNow?) {
        val context = appContext ?: return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (now == null) {
            if (shown != null) {
                nm.cancel(ID)
                session?.isActive = false
                shown = null
            }
            return
        }
        try {
            val s = session(context)
            val old = shown
            shown = now
            if (old == null || old.title != now.title || old.subtitle != now.subtitle || old.durationMs != now.durationMs) {
                val meta = MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, now.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, now.subtitle)
                if (now.durationMs > 0) meta.putLong(MediaMetadata.METADATA_KEY_DURATION, now.durationMs)
                s.setMetadata(meta.build())
            }
            var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_STOP
            if (now.canSeek) actions = actions or PlaybackState.ACTION_SEEK_TO
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(actions)
                    .setState(
                        if (now.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                        now.positionNow(),
                        if (now.playing) 1f else 0f,
                        SystemClock.elapsedRealtime(),
                    )
                    .build(),
            )
            s.isActive = true
            // La notifica si ridisegna solo se cambia qualcosa che si vede (non per la posizione).
            if (old == null || old.title != now.title || old.subtitle != now.subtitle || old.playing != now.playing || old.tracks != now.tracks) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Controlli multimediali", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Brano o video in corso sul PC, nel browser o nel Lettore"
                        setShowBadge(false)
                    },
                )
                if (canNotify(context)) nm.notify(ID, build(context, s, now)) else shown = old
            }
        } catch (e: Exception) {
            Log.w(TAG, "Notifica multimediale non aggiornata", e)
        }
    }

    private fun build(context: Context, s: MediaSession, now: MediaNow): Notification {
        fun action(icon: Int, label: String, what: String) = Notification.Action.Builder(
            Icon.createWithResource(context, icon),
            label,
            PendingIntent.getBroadcast(
                context,
                what.hashCode(),
                Intent(context, MediaNotificationReceiver::class.java).setAction(ACTION).putExtra(EXTRA, what),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        ).build()
        val prevLabel = if (now.tracks) "Precedente" else "Indietro 10 s"
        val nextLabel = if (now.tracks) "Successivo" else "Avanti 10 s"
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif_pc)
            .setContentTitle(now.title)
            .setContentText(now.subtitle)
            .setContentIntent(openApp(context))
            .setOngoing(now.playing)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_previous, prevLabel, "prev"))
            .addAction(
                if (now.playing) {
                    action(android.R.drawable.ic_media_pause, "Pausa", "toggle")
                } else {
                    action(android.R.drawable.ic_media_play, "Riproduci", "toggle")
                },
            )
            .addAction(action(android.R.drawable.ic_media_next, nextLabel, "next"))
            .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Pulsanti della notifica multimediale. */
class MediaNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == MediaNotifier.ACTION) MediaNotifier.handle(intent.getStringExtra(MediaNotifier.EXTRA))
    }
}
