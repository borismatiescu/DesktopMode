package it.brm4t.desktopmode.car

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Interruttore "Android Auto" nelle impostazioni (⚙): accende o spegne l'icona "Desktop Auto"
 * (alias .CarLauncher → [CarDesktopActivity]).
 *
 * Android Auto mostra nel suo launcher solo le icone del telefono che hanno anche CAR_LAUNCHER,
 * quindi per l'auto serve una seconda icona. Spenta (di default) sul telefono resta solo l'icona
 * normale, che apre direttamente l'app senza passaggi in più.
 */
object CarLauncher {
    private const val ALIAS = "it.brm4t.desktopmode.CarLauncher"

    private fun component(context: Context) = ComponentName(context.packageName, ALIAS)

    fun isEnabled(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(component(context)) ==
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun setEnabled(context: Context, on: Boolean) {
        val state = if (on) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            // Torna come nel manifest (spenta).
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }
        context.packageManager.setComponentEnabledSetting(component(context), state, PackageManager.DONT_KILL_APP)
    }
}
