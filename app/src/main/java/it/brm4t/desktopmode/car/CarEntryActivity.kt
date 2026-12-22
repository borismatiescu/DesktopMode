package it.brm4t.desktopmode.car

import android.app.Activity
import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.widget.Toast

/**
 * Icona "Desktop Auto" (alias .CarLauncher con LAUNCHER + CAR_LAUNCHER, vedi [CarLauncher]):
 * solo un passaggio, che si chiude subito.
 * - Aperta da Android Auto (schermo dell'auto): apre [CarDesktopActivity] sullo stesso schermo.
 * - Toccata sul telefono: apre le impostazioni di Android Auto (che non ha un'icona sua).
 *
 * Perché un passaggio separato: se l'icona aprisse direttamente CarDesktopActivity, toccandola sul
 * telefono con l'auto collegata Android ritroverebbe la copia che gira sull'auto (stessa icona,
 * stesso task) e la tirerebbe fuori, lasciando l'app aperta ma scollegata dal desktop. Questa
 * activity invece non resta mai aperta (noHistory) e ha un task suo: dal telefono non tocca l'auto.
 */
class CarEntryActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val displayId = displayIdOfWindow()
        if (displayId == Display.DEFAULT_DISPLAY) {
            openAndroidAutoSettings(this)
        } else {
            openCarDesktop(displayId)
        }
        finish()
    }

    /** Il desktop sullo schermo dell'auto da cui siamo stati aperti. */
    private fun openCarDesktop(displayId: Int) {
        val intent = Intent(this, CarDesktopActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
        try {
            startActivity(intent, options.toBundle())
        } catch (_: SecurityException) {
            // Senza permesso esplicito per quello schermo: Android usa comunque quello di chi apre.
            startActivity(intent)
        }
    }

    private fun displayIdOfWindow(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.displayId ?: Display.DEFAULT_DISPLAY
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.displayId
        }

    companion object {
        private const val GEARHEAD = "com.google.android.projection.gearhead"

        /**
         * Impostazioni di Android Auto: opzioni sviluppatore, Origini sconosciute e "Avvia server
         * dell'unità principale" (DHU sul PC). Su HyperOS altrimenti non si trovano finché l'auto
         * non è collegata.
         */
        fun openAndroidAutoSettings(context: Context) {
            val intents = listOf(
                // Azione pubblica delle impostazioni di Android Auto.
                Intent("com.google.android.projection.gearhead.SETTINGS").setPackage(GEARHEAD),
                // Stessa schermata, per nome (versioni che non hanno l'azione).
                Intent().setClassName(GEARHEAD, "$GEARHEAD.companion.settings.DefaultSettingsActivity"),
            )
            val opened = intents.any { intent ->
                try {
                    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                } catch (_: ActivityNotFoundException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
            if (!opened) Toast.makeText(context, "Android Auto non è installato", Toast.LENGTH_SHORT).show()
        }
    }
}
