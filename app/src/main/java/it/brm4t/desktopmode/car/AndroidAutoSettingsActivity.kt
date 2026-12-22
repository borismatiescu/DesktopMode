package it.brm4t.desktopmode.car

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Icona "Android Auto" (accesa insieme a "Desktop Auto", vedi [CarLauncher]): apre le impostazioni
 * di Android Auto. Android Auto non ha un'icona sua, e su HyperOS le impostazioni non si trovano
 * finché l'auto non è collegata: da qui si arriva sempre a opzioni sviluppatore, Origini
 * sconosciute e "Avvia server dell'unità principale" (per il DHU sul PC). Finestra trasparente
 * che si chiude subito: niente schermata d'avvio.
 */
class AndroidAutoSettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val intents = listOf(
            // Azione pubblica delle impostazioni di Android Auto.
            Intent("com.google.android.projection.gearhead.SETTINGS").setPackage(GEARHEAD),
            // Stessa schermata, per nome (versioni che non hanno l'azione).
            Intent().setClassName(GEARHEAD, "$GEARHEAD.companion.settings.DefaultSettingsActivity"),
        )
        val opened = intents.any { intent ->
            try {
                startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
        if (!opened) Toast.makeText(this, "Android Auto non è installato", Toast.LENGTH_SHORT).show()
        finish()
    }

    private companion object {
        const val GEARHEAD = "com.google.android.projection.gearhead"
    }
}
