package it.brm4t.desktopmode.car

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Interruttore "Android Auto" nelle impostazioni (⚙): accende o spegne due icone sul telefono.
 * - "Desktop Auto" (alias .CarLauncher → [CarDesktopActivity]): Android Auto mostra nel suo
 *   launcher solo le icone del telefono che hanno anche CAR_LAUNCHER, quindi per l'auto serve
 *   un'icona a parte.
 * - "Android Auto" ([AndroidAutoSettingsActivity]): le impostazioni di Android Auto, sempre raggiungibili.
 * Spente (di default) sul telefono resta solo l'icona normale, che apre direttamente l'app.
 */
object CarLauncher {
    private val COMPONENTS = listOf(
        "it.brm4t.desktopmode.CarLauncher",
        "it.brm4t.desktopmode.car.AndroidAutoSettingsActivity",
    )

    private fun component(context: Context, name: String) = ComponentName(context.packageName, name)

    fun isEnabled(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(component(context, COMPONENTS.first())) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    /** All'avvio: icone aggiunte dopo (es. "Android Auto") si allineano alla scelta già fatta. */
    fun sync(context: Context) {
        if (isEnabled(context)) setEnabled(context, true)
    }

    fun setEnabled(context: Context, on: Boolean) {
        val state = if (on) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            // Tornano come nel manifest (spente).
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }
        COMPONENTS.forEach { name ->
            context.packageManager.setComponentEnabledSetting(component(context, name), state, PackageManager.DONT_KILL_APP)
        }
    }
}
