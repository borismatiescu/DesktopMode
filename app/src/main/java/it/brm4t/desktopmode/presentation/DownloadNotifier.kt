package it.brm4t.desktopmode.presentation

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import it.brm4t.desktopmode.MainActivity
import it.brm4t.desktopmode.desktop.DesktopSession
import java.io.File

/**
 * Notifiche sul telefono per i download di FireBrowser: avanzamento con "Annulla",
 * poi "Scaricato" (toccandola il file si apre sul monitor, o sul telefono se non c'è la plancia).
 */
object DownloadNotifier {
    private const val CHANNEL = "fire_downloads"
    private const val BASE_ID = 5000
    const val EXTRA_OPEN_DOWNLOAD = "it.brm4t.desktopmode.OPEN_DOWNLOAD"
    private const val ACTION_CANCEL = "it.brm4t.desktopmode.CANCEL_DOWNLOAD"
    private const val EXTRA_ID = "download_id"

    /** Permesso delle notifiche chiesto una volta per avvio dell'app (Android 13+). */
    private var askedPermission = false

    private fun manager(context: Context): NotificationManager? {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return null
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Download di FireBrowser", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Avanzamento dei download e file scaricati"
                setShowBadge(false)
            },
        )
        return nm
    }

    /** Senza permesso delle notifiche lo chiede sul telefono (una volta), poi riprova. */
    internal fun canNotify(context: Context, retry: () -> Unit): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return true
        if (!askedPermission) {
            askedPermission = true
            PermissionRequestActivity.request(context, listOf(Manifest.permission.POST_NOTIFICATIONS)) { granted ->
                if (granted) retry()
            }
        }
        return false
    }

    @SuppressLint("MissingPermission") // controllato da canNotify()
    fun progress(context: Context, item: FireDownloads.Item) {
        if (!item.running || !canNotify(context) { progress(context, item) }) return
        val nm = manager(context) ?: return
        val p = item.progress
        val cancel = PendingIntent.getBroadcast(
            context,
            item.id,
            Intent(context, DownloadActionReceiver::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, item.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(item.name)
            .setContentText(if (p < 0f) "Download in corso…" else "Download in corso · ${(p * 100).toInt()}%")
            .setProgress(100, (p.coerceAtLeast(0f) * 100).toInt(), p < 0f)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context, item.id, null))
            .addAction(Notification.Action.Builder(null, "Annulla", cancel).build())
            .build()
        runCatching { nm.notify(BASE_ID + item.id, n) }
    }

    @SuppressLint("MissingPermission") // controllato da canNotify()
    fun finished(context: Context, item: FireDownloads.Item) {
        val nm = manager(context) ?: return
        if (item.cancelled) {
            nm.cancel(BASE_ID + item.id)
            return
        }
        if (!canNotify(context) { finished(context, item) }) return
        val file = item.file
        val n = Notification.Builder(context, CHANNEL)
            .setSmallIcon(if (item.done) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(if (item.done) "Scaricato" else "Download non riuscito")
            .setContentText(item.name)
            .setAutoCancel(true)
            .setContentIntent(openApp(context, item.id, file?.takeIf { item.done }))
            .build()
        runCatching { nm.notify(BASE_ID + item.id, n) }
    }

    /** Tocco sulla notifica: apre DesktopMode (col file da aprire, se c'è). */
    private fun openApp(context: Context, id: Int, file: File?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        file?.let { intent.putExtra(EXTRA_OPEN_DOWNLOAD, it.absolutePath) }
        return PendingIntent.getActivity(
            context,
            BASE_ID + id,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /**
     * MainActivity aperta dalla notifica "Scaricato": con la plancia sui monitor il file si apre lì,
     * altrimenti con un'app del telefono.
     */
    fun handleIntent(activity: Activity, intent: Intent?) {
        val path = intent?.getStringExtra(EXTRA_OPEN_DOWNLOAD) ?: return
        intent.removeExtra(EXTRA_OPEN_DOWNLOAD)
        val file = File(path)
        if (!file.exists()) {
            Toast.makeText(activity, "File non trovato: ${file.name}", Toast.LENGTH_SHORT).show()
            return
        }
        val controller = DesktopSession.presentationHost as? PresentationController
        if (controller != null && controller.screens.isNotEmpty()) {
            FireDownloads.openOnDesktop(controller, file)
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(activity, activity.packageName + ".files", file)
            val mime = android.webkit.MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
            activity.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }.onFailure {
            Toast.makeText(activity, "Nessuna app per aprire ${file.name}", Toast.LENGTH_SHORT).show()
        }
    }

    internal fun onCancel(intent: Intent) {
        if (intent.action == ACTION_CANCEL) FireDownloads.cancel(intent.getIntExtra(EXTRA_ID, -1))
    }
}

/** Pulsante "Annulla" della notifica di download. */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = DownloadNotifier.onCancel(intent)
}
