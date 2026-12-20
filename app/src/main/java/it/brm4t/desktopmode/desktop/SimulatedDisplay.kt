package it.brm4t.desktopmode.desktop

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import it.brm4t.desktopmode.shizuku.AutoPermissions
import it.brm4t.desktopmode.shizuku.ShizukuShell

/**
 * "Simula display secondari" delle Opzioni sviluppatore: Android apre una finestra sopra il telefono
 * che si comporta come un monitor esterno. Serve a provare il desktop senza cavo né TV.
 *
 * Formato dell'impostazione: `LARGHEZZAxALTEZZA/DPI[,secure]`, più schermi separati da `;`.
 */
object SimulatedDisplay {
    /** L'impostazione che usano le Opzioni sviluppatore. */
    private const val KEY = "overlay_display_devices"
    private const val PREFS = "simulated_display"
    private const val PREF_LAST = "last"

    data class Preset(val label: String, val value: String)

    /** Scelte del menu (pressione lunga sulla pallina "Simula"). */
    val presets = listOf(
        Preset("1080p", "1920x1080/320"),
        Preset("720p", "1280x720/213"),
        // Protetto: mostra anche le finestre che vietano le catture (app bancarie, video protetti).
        Preset("1080p protetto", "1920x1080/320,secure"),
        // Come i due monitor dell'hub.
        Preset("1440p", "2560x1440/320"),
        Preset("Due schermi 1080p", "1920x1080/320;1920x1080/320"),
        Preset("Due schermi 1440p", "2560x1440/320;2560x1440/320"),
    )

    private val default = presets.first()

    /** Valore attuale (null = spento). */
    fun current(context: Context): String? =
        Settings.Global.getString(context.contentResolver, KEY)?.takeIf { it.isNotBlank() }

    /** Ultima scelta fatta dal menu: il tocco semplice riaccende quella. */
    fun last(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PREF_LAST, null)
            ?.takeIf { v -> presets.any { it.value == v } } ?: default.value

    /** Tocco sulla pallina: spegne, oppure riaccende con l'ultima scelta. */
    suspend fun toggle(context: Context) = apply(context, if (current(context) != null) null else last(context))

    /** Accende con [value] (e lo ricorda) o spegne con null. */
    suspend fun apply(context: Context, value: String?) {
        if (value != null) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(PREF_LAST, value).apply()
        }
        // Con WRITE_SECURE_SETTINGS (concesso una volta con Shizuku o adb) lo scriviamo noi.
        if (AutoPermissions.hasSecureSettings(context) && runCatching {
                Settings.Global.putString(context.contentResolver, KEY, value)
            }.getOrDefault(false)
        ) return
        // Altrimenti tramite Shizuku.
        val cmd = if (value != null) {
            "settings put global $KEY ${ShizukuShell.quote(value)}"
        } else {
            "settings delete global $KEY"
        }
        if (ShizukuShell.exec(cmd)?.ok == true) return
        // Niente permessi: apriamo le Opzioni sviluppatore, la voce è "Simula display secondari".
        Toast.makeText(
            context,
            "Attiva Shizuku, oppure scegli \"Simula display secondari\" nelle Opzioni sviluppatore",
            Toast.LENGTH_LONG,
        ).show()
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** Valore attuale (null = spento); si aggiorna anche se lo si cambia dalle impostazioni. */
    @Composable
    fun rememberCurrent(): String? {
        val context = LocalContext.current
        var value by remember { mutableStateOf(current(context)) }
        DisposableEffect(context) {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    value = current(context)
                }
            }
            context.contentResolver.registerContentObserver(Settings.Global.getUriFor(KEY), false, observer)
            value = current(context)
            onDispose { context.contentResolver.unregisterContentObserver(observer) }
        }
        return value
    }

    @Composable
    fun rememberIsOn(): Boolean = rememberCurrent() != null
}
