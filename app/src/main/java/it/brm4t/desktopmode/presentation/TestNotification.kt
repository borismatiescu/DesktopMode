package it.brm4t.desktopmode.presentation

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

/**
 * Notifica di prova (Impostazioni → Notifiche): come un messaggio di chat, con "Segna come letto"
 * e "Rispondi". Serve a provare pannello, popup, pulsanti e risposta rapida dal monitor
 * senza aspettare un messaggio vero. La risposta ricevuta si vede nella notifica stessa.
 */
object TestNotification {
    /** Il listener delle notifiche mostra sul monitor solo questo canale fra le nostre notifiche. */
    const val CHANNEL = "test_notifications"
    private const val ID = 9100
    private const val ACTION_READ = "it.brm4t.desktopmode.TEST_NOTIFICATION_READ"
    private const val ACTION_REPLY = "it.brm4t.desktopmode.TEST_NOTIFICATION_REPLY"
    private const val KEY_TEXT = "test_reply_text"

    private var count = 0

    private fun manager(context: Context): NotificationManager? {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return null
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Notifica di prova", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Notifica inviata da Impostazioni per provare popup e risposta rapida"
            },
        )
        return nm
    }

    @SuppressLint("MissingPermission") // controllato da DownloadNotifier.canNotify()
    fun send(context: Context) {
        val app = context.applicationContext
        if (!DownloadNotifier.canNotify(app) { send(app) }) {
            Toast.makeText(app, "Consenti le notifiche sul telefono, poi riprova", Toast.LENGTH_SHORT).show()
            return
        }
        val nm = manager(app) ?: return
        count++
        val read = PendingIntent.getBroadcast(
            app,
            1,
            Intent(app, TestNotificationReceiver::class.java).setAction(ACTION_READ),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // La risposta rapida deve poter aggiungere il testo all'intent: PendingIntent modificabile.
        val reply = PendingIntent.getBroadcast(
            app,
            2,
            Intent(app, TestNotificationReceiver::class.java).setAction(ACTION_REPLY),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val input = RemoteInput.Builder(KEY_TEXT).setLabel("Rispondi").build()
        val n = Notification.Builder(app, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle("Notifica di prova #$count")
            .setContentText("Ciao! Rispondi da qui o dal monitor con la tastiera del telefono.")
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Segna come letto", read).build())
            .addAction(Notification.Action.Builder(null, "Rispondi", reply).addRemoteInput(input).build())
            .build()
        runCatching { nm.notify(ID, n) }
    }

    @SuppressLint("MissingPermission")
    internal fun onBroadcast(context: Context, intent: Intent) {
        val nm = manager(context) ?: return
        when (intent.action) {
            ACTION_READ -> {
                nm.cancel(ID)
                Toast.makeText(context, "Notifica di prova: segnata come letta", Toast.LENGTH_SHORT).show()
            }
            ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString().orEmpty()
                // Aggiorna la notifica (così sul telefono la risposta non resta "in invio") senza suonare di nuovo.
                val n = Notification.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setContentTitle("Risposta ricevuta")
                    .setContentText(text.ifBlank { "(vuota)" })
                    .setStyle(Notification.BigTextStyle().bigText("Hai risposto: $text"))
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(true)
                    .build()
                runCatching { nm.notify(ID, n) }
                Toast.makeText(context, "Risposta ricevuta: $text", Toast.LENGTH_LONG).show()
            }
        }
    }
}

/** Pulsanti della notifica di prova. */
class TestNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = TestNotification.onBroadcast(context, intent)
}
