package it.brm4t.desktopmode.desktop

import android.content.Context
import android.content.Intent
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings
import android.util.Log

/**
 * Scelta dell'uscita audio (altoparlante, cuffie Bluetooth, monitor HDMI/USB...).
 *
 * Un'app normale non può spostare da sola l'audio di tutto il telefono (serve un permesso di
 * sistema), ma può aprire il selettore di uscita di Android: lo stesso pannello delle impostazioni,
 * con un tocco e senza uscire dall'app.
 */
object AudioOutput {
    private const val TAG = "AudioOutput"

    fun showPicker(context: Context) {
        // Android 14+: il selettore ufficiale di sistema.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val shown = runCatching { MediaRouter2.getInstance(context).showSystemOutputSwitcher() }
                .onFailure { Log.w(TAG, "Selettore di sistema non disponibile", it) }
                .getOrDefault(false)
            if (shown) return
        }
        // Android 11-13: pannello "Uscita multimediale" delle impostazioni.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && start(
                context,
                Intent("com.android.settings.panel.action.MEDIA_OUTPUT")
                    .putExtra("com.android.settings.panel.extra.PACKAGE_NAME", context.packageName),
            )
        ) return
        // Ultima spiaggia: impostazioni audio.
        start(context, Intent(Settings.ACTION_SOUND_SETTINGS))
    }

    private fun start(context: Context, intent: Intent): Boolean = runCatching {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
