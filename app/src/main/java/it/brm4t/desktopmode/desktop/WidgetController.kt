package it.brm4t.desktopmode.desktop

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.lifecycleScope
import it.brm4t.desktopmode.ui.WidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Widget Android sul desktop: elenco, aggiunta (autorizzazione + configurazione), rimozione.
 * Usato sia dalla DesktopActivity (modalità App) sia dalla MainActivity (Presentazione).
 * Va creato in onCreate (registra un ActivityResult).
 */
class WidgetController(private val activity: ComponentActivity) {

    val manager: AppWidgetManager = AppWidgetManager.getInstance(activity)
    val host = AppWidgetHost(activity, HOST_ID)

    var pickerOpen by mutableStateOf(false)
        private set
    var providers by mutableStateOf<List<WidgetProvider>?>(null)
        private set

    /** Widget in fase di aggiunta (in attesa di autorizzazione o configurazione). */
    private var pending: Pair<Int, AppWidgetProviderInfo>? = null

    private val bindLauncher =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val (id, info) = pending ?: return@registerForActivityResult
            if (r.resultCode == Activity.RESULT_OK) configureOrCommit(id, info) else cancelPending()
        }

    fun start() {
        runCatching { host.startListening() }
    }

    fun stop() {
        runCatching { host.stopListening() }
    }

    fun openPicker() {
        pickerOpen = true
        providers = null
        activity.lifecycleScope.launch {
            providers = withContext(Dispatchers.IO) {
                val pm = activity.packageManager
                manager.installedProviders.map { info ->
                    val appLabel = runCatching {
                        pm.getApplicationLabel(pm.getApplicationInfo(info.provider.packageName, 0)).toString()
                    }.getOrDefault(info.provider.packageName)
                    val icon = runCatching {
                        pm.getApplicationIcon(info.provider.packageName).toBitmap(96, 96).asImageBitmap()
                    }.getOrNull()
                    WidgetProvider(info, info.loadLabel(pm), appLabel, icon)
                }.sortedWith(compareBy({ it.appLabel.lowercase() }, { it.label.lowercase() }))
            }
        }
    }

    fun closePicker() {
        pickerOpen = false
    }

    /** 1) id → 2) autorizzazione (dialogo di sistema, una volta per widget) → 3) configurazione. */
    fun add(info: AppWidgetProviderInfo) {
        pickerOpen = false
        val id = host.allocateAppWidgetId()
        pending = id to info
        if (manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)) {
            configureOrCommit(id, info)
        } else {
            bindLauncher.launch(
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
            )
        }
    }

    fun remove(id: Int) {
        runCatching { host.deleteAppWidgetId(id) }
        DesktopSession.removeWidget(id)
    }

    /** Da chiamare in onActivityResult dell'activity. Ritorna true se il risultato era nostro. */
    fun handleActivityResult(requestCode: Int, resultCode: Int): Boolean {
        if (requestCode != REQUEST_CONFIGURE) return false
        val (id, _) = pending ?: return true
        if (resultCode == Activity.RESULT_OK) commit(id) else cancelPending()
        return true
    }

    private fun configureOrCommit(id: Int, info: AppWidgetProviderInfo) {
        if (info.configure == null) {
            commit(id)
            return
        }
        try {
            host.startAppWidgetConfigureActivityForResult(activity, id, 0, REQUEST_CONFIGURE, null)
        } catch (_: Exception) {
            // Configurazione non avviabile: aggiungiamo comunque il widget.
            commit(id)
        }
    }

    private fun commit(id: Int) {
        pending = null
        DesktopSession.addWidget(id)
    }

    private fun cancelPending() {
        pending?.let { (id, _) -> runCatching { host.deleteAppWidgetId(id) } }
        pending = null
    }

    private companion object {
        const val HOST_ID = 1024
        const val REQUEST_CONFIGURE = 7
    }
}
