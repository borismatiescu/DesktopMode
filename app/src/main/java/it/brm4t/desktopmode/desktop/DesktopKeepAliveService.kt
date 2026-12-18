package it.brm4t.desktopmode.desktop

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import it.brm4t.desktopmode.MainActivity
import it.brm4t.desktopmode.R

/**
 * Servizio in primo piano attivo finché c'è la plancia sui monitor (App interne).
 *
 * Senza, quando sul telefono si usa un'altra app il processo diventa "in cache" e Android/HyperOS
 * può chiudere o rallentare i processi di Gecko: i video del browser si bloccano o la pagina crasha.
 */
class DesktopKeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Desktop sul monitor", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Tiene attivi browser e lettori sul monitor mentre usi altre app"
                setShowBadge(false)
            },
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_app_screens)
            .setContentTitle("Desktop attivo sul monitor")
            .setContentText("Browser e lettori restano attivi anche usando altre app")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        runCatching {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        }.onFailure {
            Log.w(TAG, "Servizio in primo piano non avviato", it)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val TAG = "FDC-KeepAlive"
        private const val CHANNEL = "desktop_keep_alive"
        private const val NOTIFICATION_ID = 4201
        private var running = false

        /** Avvia o ferma il servizio: [on] = c'è almeno una plancia sui monitor. */
        fun update(context: Context, on: Boolean) {
            if (on == running) return
            val intent = Intent(context, DesktopKeepAliveService::class.java)
            if (on) {
                // Si avvia solo con l'app in primo piano (la plancia si apre da MainActivity).
                runCatching { context.startForegroundService(intent) }
                    .onSuccess { running = true }
                    .onFailure { Log.w(TAG, "Avvio non consentito", it) }
            } else {
                runCatching { context.stopService(intent) }
                running = false
            }
        }
    }
}
