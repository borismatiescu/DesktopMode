package it.brm4t.desktopmode.desktop

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import it.brm4t.desktopmode.MainActivity
import it.brm4t.desktopmode.EXTRA_WEB_SHARE
import it.brm4t.desktopmode.R
import it.brm4t.desktopmode.festa.PhoneParty
import it.brm4t.desktopmode.festa.PhonePartyActivity
import it.brm4t.desktopmode.web.Party
import it.brm4t.desktopmode.web.WebShare
import it.brm4t.desktopmode.web.WebShareStopReceiver

/**
 * Servizio in primo piano attivo finché c'è la plancia sui monitor (App interne).
 *
 * Senza, quando sul telefono si usa un'altra app il processo diventa "in cache" e Android/HyperOS
 * può chiudere o rallentare i processi di Gecko: i video del browser si bloccano o la pagina crasha.
 */
class DesktopKeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        alive = false
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        // Il vecchio canale era a importanza MIN: su HyperOS e altri la notifica restava nascosta
        // (niente icona, a volte nemmeno nella tendina). L'importanza di un canale non si può
        // alzare dopo averlo creato, quindi ne usiamo uno nuovo e togliamo il vecchio.
        runCatching { nm.deleteNotificationChannel(OLD_CHANNEL) }
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Desktop sul monitor", NotificationManager.IMPORTANCE_LOW).apply {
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
        val web = WebShare.active
        shownWeb = web
        val festa = PhoneParty.active
        shownFesta = festa
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif_pc)
            .setContentIntent(open)
            .setOngoing(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (web) {
            // Condivisione nel browser: indirizzo e codice sempre a portata, e Ferma.
            val webOpen = PendingIntent.getActivity(
                this,
                1,
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(EXTRA_WEB_SHARE, true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stop = PendingIntent.getBroadcast(
                this,
                2,
                Intent(this, WebShareStopReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.setContentTitle("Desktop condiviso nel browser")
                .setContentText(WebShare.address?.let { "$it · codice ${WebShare.code}" } ?: "Codice ${WebShare.code}")
                .setContentIntent(webOpen)
                .addAction(Notification.Action.Builder(null, "Ferma", stop).build())
        } else if (festa) {
            // Festa sul telefono: il server degli amici resta acceso anche con lo schermo spento o
            // usando altre app; la notifica riporta alla festa.
            val festaOpen = PendingIntent.getActivity(
                this,
                3,
                Intent(this, PhonePartyActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.setContentTitle("Festa sul telefono")
                .setContentText("Codice ${Party.code} · tocca per tornare alla festa")
                .setContentIntent(festaOpen)
        } else {
            builder.setContentTitle("Desktop attivo sul monitor")
                .setContentText("Browser e lettori restano attivi anche usando altre app")
        }
        val notification = builder.build()
        // Audio nel browser: la cattura è concessa solo a un servizio in primo piano di tipo "mediaProjection".
        val projection = WebShare.projectionInUse
        shownProjection = projection
        val withProjection = runCatching {
            if (!projection) error("non richiesto")
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        }
        if (projection && withProjection.isFailure) {
            Log.w(TAG, "Tipo mediaProjection non concesso", withProjection.exceptionOrNull())
            WebShare.onProjectionForegroundFailed()
            shownProjection = false
        }
        runCatching {
            if (withProjection.isFailure) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            }
            alive = true
        }.onFailure {
            Log.w(TAG, "Servizio in primo piano non avviato", it)
            alive = false
            stopSelf()
        }
        if (alive && withProjection.isSuccess) WebShare.onProjectionForeground(this)
        return START_NOT_STICKY
    }

    companion object {
        private const val TAG = "FDC-KeepAlive"
        private const val OLD_CHANNEL = "desktop_keep_alive"
        private const val CHANNEL = "desktop_keep_alive_v2"
        private const val NOTIFICATION_ID = 4201

        /** Quanto aspettare prima di fermarlo: la plancia si chiude e riapre (cambio risoluzione, monitor ricollegato). */
        private const val STOP_DELAY_MS = 5_000L

        /** Il servizio è davvero in primo piano (non solo "chiesto"): si azzera se Android lo chiude o fallisce. */
        @Volatile
        private var alive = false

        /** La notifica pubblicata è quella della condivisione nel browser. */
        private var shownWeb = false

        /** La notifica pubblicata è quella della festa sul telefono. */
        private var shownFesta = false

        /** Ultima richiesta "plancia sui monitor" (per [refresh], chiamata da chi non sa se c'è il monitor). */
        private var monitorOn = false

        /** In primo piano anche col tipo "mediaProjection" (audio nel browser). */
        private var shownProjection = false
        private val handler = Handler(Looper.getMainLooper())
        private var pendingStop: Runnable? = null

        /**
         * Avvia o ferma il servizio: [on] = c'è almeno una plancia sui monitor.
         * Va chiamato anche a ogni ritorno dell'app in primo piano: se prima l'avvio non era
         * consentito (app in background) o Android l'aveva chiuso, qui si riprova.
         */
        fun update(context: Context, on: Boolean) {
            monitorOn = on
            val app = context.applicationContext
            val intent = Intent(app, DesktopKeepAliveService::class.java)
            // La condivisione nel browser lo tiene acceso anche prima che si colleghi un browser;
            // la festa sul telefono finché è aperta (anche col monitor collegato dopo).
            if (on || WebShare.active || PhoneParty.active) {
                // Una chiusura in attesa (plancia appena chiusa e riaperta) si annulla: niente buco.
                pendingStop?.let { handler.removeCallbacks(it) }
                pendingStop = null
                // Già attivo ma con la notifica dell'altro tipo (monitor ↔ browser): la ripubblichiamo.
                if (alive && shownWeb != WebShare.active) alive = false
                if (alive && shownFesta != PhoneParty.active) alive = false
                // Audio nel browser acceso o spento: cambia il tipo del servizio.
                if (alive && shownProjection != WebShare.projectionInUse) alive = false
                if (alive) return
                // Si avvia solo con l'app in primo piano; se ora non si può, riprova al prossimo onResume.
                runCatching { app.startForegroundService(intent) }
                    .onFailure { Log.w(TAG, "Avvio non consentito ora, riprovo al ritorno nell'app", it) }
            } else {
                if (pendingStop != null) return
                val stop = Runnable {
                    pendingStop = null
                    runCatching { app.stopService(intent) }
                    alive = false
                }
                pendingStop = stop
                handler.postDelayed(stop, STOP_DELAY_MS)
            }
        }

        /**
         * Festa sul telefono aperta o chiusa: stesso stato del monitor di prima, cambia solo la festa
         * (chiudendo la festa col monitor collegato il servizio deve restare acceso).
         */
        fun refresh(context: Context) = update(context, monitorOn)

        /** Codice della festa cambiato («Togli»): la notifica mostra quello nuovo. */
        fun repostFesta(context: Context) {
            if (alive && shownFesta) alive = false
            refresh(context)
        }

        /** Ripubblica la notifica (es. appena concesso il permesso delle notifiche). */
        fun repost(context: Context) {
            if (!alive) return
            alive = false
            update(context, true)
        }
    }
}
