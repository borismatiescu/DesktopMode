package it.brm4t.desktopmode.presentation

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import it.brm4t.desktopmode.MainActivity
import it.brm4t.desktopmode.R
import it.brm4t.desktopmode.desktop.DesktopNotification
import it.brm4t.desktopmode.desktop.DesktopSession
import org.mozilla.geckoview.WebNotification
import org.mozilla.geckoview.WebNotificationDelegate

/**
 * Notifiche dei siti di FireBrowser (Gmail, WhatsApp Web, Discord… con la pagina aperta):
 * compaiono nel pannello notifiche del monitor E come notifica sul telefono.
 * Cliccandone una il sito riceve il clic e la sua scheda/web app viene portata davanti.
 * (Le notifiche push a pagina chiusa non ci sono: servirebbe un server push.)
 */
object FireWebNotifications {
    private const val CHANNEL = "fire_web_notifications"
    /** Notifiche che il sito chiede senza suono (silent: true). */
    private const val CHANNEL_SILENT = "fire_web_notifications_silent"
    private const val BASE_ID = 7000
    private const val KEY_PREFIX = "web:"
    private const val EXTRA_CLICK = "it.brm4t.desktopmode.WEB_NOTIFICATION_CLICK"
    private const val ACTION_DISMISSED = "it.brm4t.desktopmode.WEB_NOTIFICATION_DISMISSED"
    private const val EXTRA_ID = "web_notification_id"

    private class Entry(val id: Int, val web: WebNotification, val shown: DesktopNotification)

    private val entries = mutableStateListOf<Entry>()
    private var nextId = 1
    private var appContext: Context? = null

    /** Per il pannello del monitor (le più recenti prima). */
    val items: List<DesktopNotification> get() = entries.asReversed().map { it.shown }

    fun isWebKey(key: String) = key.startsWith(KEY_PREFIX)

    fun delegate(context: Context): WebNotificationDelegate {
        appContext = context.applicationContext
        return object : WebNotificationDelegate {
            override fun onShowNotification(notification: WebNotification) = show(notification)
            override fun onCloseNotification(notification: WebNotification) = closed(notification)
        }
    }

    /** Host del sito (per le mini-app con la porta, come [FireTab.host]). */
    private fun hostOf(n: WebNotification): String? = runCatching {
        val u = Uri.parse(n.source)
        if (u.host == MiniApps.LOOPBACK && u.port > 0) "${u.host}:${u.port}" else u.host
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Nome della web app del sito, altrimenti "FireBrowser · sito". */
    private fun sourceLabel(host: String?): String {
        // Mini-app: il suo nome (tutte hanno lo stesso host 127.0.0.1, cambia la porta).
        host?.takeIf { it.startsWith(MiniApps.LOOPBACK + ":") }?.let { MiniAppBridge.appForUrl("http://$it/")?.name }?.let { return it }
        val web = host?.let { h -> WebApps.list.firstOrNull { it.scopeHost.equals(h, ignoreCase = true) } }
        return web?.name ?: listOfNotNull("FireBrowser", host?.removePrefix("www.")).joinToString(" · ")
    }

    private fun show(n: WebNotification) {
        // Stessa etichetta (tag) = la nuova sostituisce la vecchia, come nei browser.
        val old = n.tag.takeIf { it.isNotEmpty() }?.let { tag -> entries.firstOrNull { it.web.tag == tag && it.web.source == n.source } }
        val id = old?.id ?: nextId++
        old?.let { entries.remove(it) }
        val host = hostOf(n)
        val shown = DesktopNotification(
            key = KEY_PREFIX + id,
            packageName = INTERNAL_PREFIX + APP_FIRE,
            appLabel = sourceLabel(host),
            title = n.title.orEmpty(),
            text = n.text.orEmpty(),
            postTime = System.currentTimeMillis(),
            contentIntent = null,
            clearable = true,
            autoCancel = true,
        )
        entries.add(Entry(id, n, shown))
        while (entries.size > 30) entries.removeAt(0).let { cancelOnPhone(it.id) }
        postOnPhone(id, n, shown)
        // Popup sul monitor, tranne per gli avvisi che il sito chiede senza suono.
        if (!n.silent) DesktopSession.showNotificationPopup(shown)
    }

    private fun closed(n: WebNotification) {
        val e = entries.firstOrNull { it.web === n || (n.tag.isNotEmpty() && it.web.tag == n.tag && it.web.source == n.source) } ?: return
        entries.remove(e)
        cancelOnPhone(e.id)
    }

    /** Clic (monitor o telefono): il sito riceve il clic e la sua scheda viene davanti sul monitor. */
    fun click(key: String) {
        val e = entries.firstOrNull { it.shown.key == key } ?: return
        entries.remove(e)
        cancelOnPhone(e.id)
        val controller = DesktopSession.presentationHost as? PresentationController
        if (controller != null) {
            controller.closePanels()
            controller.showSite(hostOf(e.web))
        }
        runCatching { e.web.click() }
    }

    /** Chiusa dall'utente (✕ nel pannello o scorrendola via sul telefono). */
    fun dismiss(key: String) {
        val e = entries.firstOrNull { it.shown.key == key } ?: return
        entries.remove(e)
        cancelOnPhone(e.id)
        runCatching { e.web.dismiss() }
    }

    fun dismissAll() = entries.map { it.shown.key }.forEach(::dismiss)

    // --- Notifica sul telefono ---

    @SuppressLint("MissingPermission") // controllato da DownloadNotifier.canNotify()
    private fun postOnPhone(id: Int, n: WebNotification, shown: DesktopNotification) {
        val context = appContext ?: return
        if (!DownloadNotifier.canNotify(context) { postOnPhone(id, n, shown) }) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Notifiche dei siti (FireBrowser)", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Messaggi e avvisi dei siti aperti in FireBrowser"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SILENT, "Notifiche silenziose dei siti (FireBrowser)", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Avvisi che i siti chiedono di mostrare senza suono"
            },
        )
        val open = PendingIntent.getActivity(
            context,
            BASE_ID + id,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_CLICK, shown.key),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val deleted = PendingIntent.getBroadcast(
            context,
            BASE_ID + id,
            Intent(context, FireNotificationReceiver::class.java).setAction(ACTION_DISMISSED).putExtra(EXTRA_ID, shown.key),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(context, if (n.silent) CHANNEL_SILENT else CHANNEL)
            .setSmallIcon(R.drawable.ic_app_firebrowser)
            .setContentTitle(shown.title.ifBlank { shown.appLabel })
            .setContentText(shown.text)
            .setStyle(Notification.BigTextStyle().bigText(shown.text))
            .setSubText(shown.appLabel)
            .setContentIntent(open)
            .setDeleteIntent(deleted)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(BASE_ID + id, notification) }
    }

    private fun cancelOnPhone(id: Int) {
        appContext?.getSystemService(NotificationManager::class.java)?.cancel(BASE_ID + id)
    }

    /** MainActivity aperta toccando la notifica sul telefono. */
    fun handleIntent(intent: Intent?) {
        val key = intent?.getStringExtra(EXTRA_CLICK) ?: return
        intent.removeExtra(EXTRA_CLICK)
        click(key)
    }

    internal fun onBroadcast(intent: Intent) {
        if (intent.action != ACTION_DISMISSED) return
        val key = intent.getStringExtra(EXTRA_ID) ?: return
        // Già tolta (es. dopo un clic): niente da fare.
        if (entries.any { it.shown.key == key }) dismiss(key)
    }
}

/** Notifica di un sito scorsa via sul telefono: la chiudiamo anche in Gecko e sul monitor. */
class FireNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = FireWebNotifications.onBroadcast(intent)
}
