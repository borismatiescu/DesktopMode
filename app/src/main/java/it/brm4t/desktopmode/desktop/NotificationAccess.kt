package it.brm4t.desktopmode.desktop

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Display

/**
 * Apre sul TELEFONO (non sulla TV) la schermata per concedere l'accesso alle notifiche.
 * Funziona da qualsiasi contesto: overlay, Presentazione o activity.
 */
fun openNotificationAccessOnPhone(context: Context) {
    val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
    val detail = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
            Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
            ComponentName(context, DesktopNotificationListener::class.java).flattenToString(),
        )
    } else {
        null
    }
    val candidates = listOfNotNull(detail, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    for (intent in candidates) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options)
            return
        } catch (e: Exception) {
            Log.w("FDC", "Impostazioni accesso notifiche non disponibili: ${intent.action}", e)
        }
    }
}
