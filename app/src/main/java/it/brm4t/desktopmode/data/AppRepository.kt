package it.brm4t.desktopmode.data

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AppInfo(
    val label: String,
    val packageName: String,
    val activityName: String,
    val icon: ImageBitmap,
    /**
     * Simbolo delle app interne per le icone di vetro (ui/GlassIcon.kt, chiave di GlassGlyphs);
     * null = si usa sempre [icon] (app del telefono, web app).
     */
    val glyph: String? = null,
) {
    val component: ComponentName get() = ComponentName(packageName, activityName)
    /** Chiave stabile per salvare/riconoscere l'app. */
    val key: String get() = component.flattenToString()
}

object AppRepository {
    private const val ICON_SIZE_PX = 144

    suspend fun loadApps(context: Context): List<AppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .map { ri ->
                AppInfo(
                    label = ri.loadLabel(pm).toString(),
                    packageName = ri.activityInfo.packageName,
                    activityName = ri.activityInfo.name,
                    icon = ri.loadIcon(pm).toBitmap(ICON_SIZE_PX, ICON_SIZE_PX).asImageBitmap(),
                )
            }
            .sortedBy { it.label.lowercase() }
    }
}

object AppLauncher {
    private const val TAG = "AppLauncher"

    /** Avvia l'app; se [displayId] non è null prova ad aprirla sullo schermo esterno. */
    fun launch(context: Context, app: AppInfo, displayId: Int?) {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(app.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        start(context, intent, displayId)
    }

    /**
     * Apre l'app sullo schermo esterno:
     * - app normali → a schermo intero;
     * - app SOLO verticali → in una finestra verticale centrata (sopra la taskbar).
     *   Se il sistema non concede la finestra, Android la mostra comunque in verticale
     *   a tutto schermo (con bande ai lati).
     */
    fun launchOnDesktop(
        context: Context,
        app: AppInfo,
        displayId: Int,
        displaySize: IntSize,
        bottomReservedPx: Int,
    ) {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(app.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
        val portrait = isPortraitOnly(context, app)
        if (portrait && displaySize != IntSize.Zero) {
            val margin = displaySize.height / 30
            val h = displaySize.height - bottomReservedPx - margin * 2
            val w = h * 9 / 16
            val left = (displaySize.width - w) / 2
            options.setLaunchBounds(Rect(left, margin, left + w, margin + h))
            requestWindowingMode(options, WINDOWING_MODE_FREEFORM)
        }
        Log.d(TAG, "Avvio ${app.packageName} (solo verticale=$portrait) su display $displayId")
        try {
            context.startActivity(intent, options.toBundle())
        } catch (e: Exception) {
            Log.w(TAG, "Avvio fallito, riprovo senza opzioni", e)
            launch(context, app, displayId)
        }
    }

    /**
     * true se l'app dichiara solo l'orientamento verticale: l'activity di avvio è verticale,
     * oppure tutte le activity con un orientamento dichiarato sono verticali.
     * (Le app che bloccano l'orientamento solo a runtime non sono riconoscibili.)
     */
    fun isPortraitOnly(context: Context, app: AppInfo): Boolean {
        val pm = context.packageManager
        return try {
            val launcher = pm.getActivityInfo(app.component, 0).screenOrientation
            if (launcher in PORTRAIT_ORIENTATIONS) return true
            if (launcher != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) return false
            @Suppress("DEPRECATION")
            val declared = pm.getPackageInfo(app.packageName, PackageManager.GET_ACTIVITIES)
                .activities.orEmpty()
                .map { it.screenOrientation }
                .filter { it != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            declared.isNotEmpty() && declared.all { it in PORTRAIT_ORIENTATIONS }
        } catch (e: Exception) {
            false
        }
    }

    private val PORTRAIT_ORIENTATIONS = setOf(
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT,
    )

    /** API nascosta: su molti dispositivi non è accessibile, in quel caso restano i bounds. */
    private fun requestWindowingMode(options: ActivityOptions, mode: Int) {
        try {
            ActivityOptions::class.java
                .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                .invoke(options, mode)
            Log.d(TAG, "setLaunchWindowingMode($mode) applicato")
        } catch (e: Throwable) {
            Log.d(TAG, "setLaunchWindowingMode non disponibile: $e")
        }
    }

    private const val WINDOWING_MODE_FREEFORM = 5

    /** Porta in primo piano un'app già aperta (riusa il suo task esistente). */
    fun bringToFront(context: Context, packageName: String, displayId: Int) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        start(context, intent, displayId)
    }

    fun openAppInfo(context: Context, app: AppInfo, displayId: Int?) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.fromParts("package", app.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        start(context, intent, displayId)
    }

    private fun start(context: Context, intent: Intent, displayId: Int?) {
        if (displayId != null) {
            try {
                val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
                context.startActivity(intent, options.toBundle())
                return
            } catch (e: Exception) {
                Log.w(TAG, "Impossibile avviare su display $displayId", e)
                startOnPhone(context, intent)
                return
            }
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Avvio fallito", e)
        }
    }

    private fun startOnPhone(context: Context, intent: Intent) {
        Toast.makeText(
            context,
            "Lo schermo esterno non accetta app: apro sul telefono",
            Toast.LENGTH_SHORT,
        ).show()
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Avvio fallito", e)
        }
    }
}
