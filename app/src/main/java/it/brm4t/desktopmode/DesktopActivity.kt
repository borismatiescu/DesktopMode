package it.brm4t.desktopmode

import android.app.ActivityOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import it.brm4t.desktopmode.desktop.WidgetController
import it.brm4t.desktopmode.desktop.DisplayScale
import it.brm4t.desktopmode.ui.WidgetColumn
import it.brm4t.desktopmode.ui.WidgetPicker
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import it.brm4t.desktopmode.data.AppLauncher
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.desktop.ViewInputBackend
import it.brm4t.desktopmode.ui.DesktopScreen
import it.brm4t.desktopmode.ui.TASKBAR_HEIGHT_DP
import it.brm4t.desktopmode.ui.theme.DesktopModeTheme
import kotlinx.coroutines.launch

/**
 * Il "desktop" sullo schermo esterno. È una vera Activity (non un Presentation),
 * così le app aperte come finestre stanno SOPRA di lei.
 * È dichiarata anche come SECONDARY_HOME: se DesktopMode è la Home predefinita,
 * il sistema la avvia da solo sugli schermi esterni in modalità desktop.
 */
class DesktopActivity : ComponentActivity() {

    private val cursor = DesktopSession.cursor
    private var backend: ViewInputBackend? = null
    private var myDisplayId = Display.INVALID_DISPLAY

    // --- Widget ---
    private var widgets: WidgetController? = null

    /** Interfaccia scalata in base alla risoluzione dello schermo esterno (4K compreso). */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val display = runCatching { newBase.display }.getOrNull() ?: return
            if (display.displayId != Display.DEFAULT_DISPLAY) {
                applyOverrideConfiguration(DisplayScale.configurationFor(newBase.resources.configuration, display))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        myDisplayId = currentDisplayId()
        if (DesktopSession.mirroring) {
            finish()
            return
        }
        if (myDisplayId == Display.DEFAULT_DISPLAY) {
            val target = intent.getIntExtra(EXTRA_TARGET_DISPLAY, Display.INVALID_DISPLAY)
            if (target != Display.INVALID_DISPLAY) {
                // Volevamo lo schermo esterno ma Android ci ha messo sul telefono:
                // quello schermo accetta solo la duplicazione → lasciamolo duplicare.
                DesktopSession.onExternalDisplayRejected()
            } else {
                Toast.makeText(this, "Il desktop va aperto sullo schermo esterno", Toast.LENGTH_SHORT).show()
            }
            finish()
            return
        }
        // Su un display a finestre il sistema può riusare un vecchio task "a finestrella":
        // in quel caso lo eliminiamo e ne apriamo uno nuovo a tutto schermo (una sola volta).
        if (!isFullDisplay() && fixAttempts < 1) {
            fixAttempts++
            finishAndRemoveTask()
            start(applicationContext, myDisplayId, fresh = true)
            return
        }
        enableEdgeToEdge()
        DesktopSession.desktopDisplayId = myDisplayId
        DesktopSession.registerDesktop(this)
        DesktopSession.init(this)
        val widgets = WidgetController(this).also { this.widgets = it }

        setContent {
            DesktopModeTheme {
                BackHandler { /* desktop: niente "indietro" */ }
                val withTaskbar = DesktopSession.systemControl != null
                DesktopScreen(
                    apps = DesktopSession.apps,
                    pinnedApps = DesktopSession.pinnedApps(),
                    cursor = cursor,
                    showCursor = !cursor.systemCursorVisible,
                    // Con il servizio attivo app e orologio sono nella taskbar: qui le icone scelte.
                    fallbackMode = !withTaskbar,
                    onLaunch = {
                        DesktopSession.noteLaunched(it.packageName)
                        val taskbarPx = if (withTaskbar) {
                            (TASKBAR_HEIGHT_DP * resources.displayMetrics.density).toInt()
                        } else {
                            0
                        }
                        AppLauncher.launchOnDesktop(this, it, myDisplayId, cursor.displaySize, taskbarPx)
                    },
                    onAppInfo = { AppLauncher.openAppInfo(this, it, myDisplayId) },
                    onUnpin = DesktopSession::togglePin,
                    onMove = DesktopSession::movePinned,
                    iconsEndPadding = if (DesktopSession.widgetIds.isEmpty()) 0.dp else 500.dp,
                    extraContent = {
                        WidgetColumn(
                            widgetIds = DesktopSession.widgetIds,
                            host = widgets.host,
                            manager = widgets.manager,
                            onAddClick = widgets::openPicker,
                            onRemove = widgets::remove,
                            onMove = DesktopSession::moveWidget,
                            modifier = Modifier.align(Alignment.TopEnd),
                        )
                        if (widgets.pickerOpen) {
                            WidgetPicker(
                                providers = widgets.providers,
                                onPick = { widgets.add(it.info) },
                                onDismiss = widgets::closePicker,
                            )
                        }
                    },
                )
            }
        }
        backend = ViewInputBackend(window.decorView).also { cursor.viewBackend = it }
    }

    override fun onResume() {
        super.onResume()
        if (DesktopSession.apps.isEmpty()) {
            lifecycleScope.launch { DesktopSession.refreshApps(this@DesktopActivity) }
        }
    }

    override fun onStart() {
        super.onStart()
        widgets?.start()
    }

    override fun onStop() {
        widgets?.stop()
        super.onStop()
    }

    @Deprecated("Necessario per startAppWidgetConfigureActivityForResult")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        widgets?.handleActivityResult(requestCode, resultCode)
    }

    override fun onDestroy() {
        if (backend != null && cursor.viewBackend === backend) cursor.viewBackend = null
        if (DesktopSession.desktopDisplayId == myDisplayId) DesktopSession.desktopDisplayId = null
        DesktopSession.unregisterDesktop(this)
        super.onDestroy()
    }

    private fun isFullDisplay(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        val current = windowManager.currentWindowMetrics.bounds
        val max = windowManager.maximumWindowMetrics.bounds
        return current.width() >= max.width() && current.height() >= max.height()
    }

    private fun currentDisplayId(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.displayId ?: Display.DEFAULT_DISPLAY
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.displayId
        }

    companion object {
        private const val EXTRA_FRESH = "fresh"
        private const val EXTRA_TARGET_DISPLAY = "target_display"
        /** Tentativi di riaprire il desktop a tutto schermo (uno per avvio dell'app, niente loop). */
        private var fixAttempts = 0

        /**
         * Apre (o riporta in primo piano) il desktop sul display indicato, a tutto schermo.
         * [fresh] = crea sempre un task nuovo invece di riusare quello esistente.
         */
        fun start(context: Context, displayId: Int, fresh: Boolean = false) {
            val intent = Intent(context, DesktopActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_FRESH, fresh)
                .putExtra(EXTRA_TARGET_DISPLAY, displayId)
            if (fresh) intent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
            // Su un display a finestre: finestra grande quanto tutto lo schermo.
            context.getSystemService(DisplayManager::class.java).getDisplay(displayId)?.let { d ->
                val size = Point()
                @Suppress("DEPRECATION")
                d.getRealSize(size)
                options.setLaunchBounds(Rect(0, 0, size.x, size.y))
            }
            try {
                context.startActivity(intent, options.toBundle())
            } catch (e: Exception) {
                Toast.makeText(context, "Impossibile aprire il desktop: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
