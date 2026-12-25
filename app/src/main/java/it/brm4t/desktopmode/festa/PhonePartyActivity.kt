package it.brm4t.desktopmode.festa

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.ui.theme.DesktopModeTheme

/**
 * Schermata della «Festa sul telefono» (sala d'attesa e gioco a schermo intero).
 *
 * Activity a parte, nel suo task: MainActivity è singleTask e, collegando un monitor durante la
 * festa, apre la plancia sul monitor; se la festa fosse nello stesso task un riavvio di MainActivity
 * la chiuderebbe. Così la festa resta sul telefono e il desktop va sul monitor.
 * Lo schermo resta acceso finché la schermata è davanti; il server resta acceso anche dietro
 * (servizio in primo piano) finché non si chiude la festa.
 */
class PhonePartyActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DesktopSession.init(this)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        PhoneParty.open(this)
        setContent {
            DesktopModeTheme {
                // «Lasciala aperta» manda dietro il task senza distruggere l'activity: il gioco nel
                // WebView continua a fare da arbitro mentre si usa un'altra app.
                PhonePartyScreen(onFinish = ::finish, onBackground = { moveTaskToBack(true) })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Tornando alla schermata: se la festa era stata chiusa (o non era partita) si riprova.
        if (!PhoneParty.active) PhoneParty.open(this)
    }

    companion object {
        fun open(context: Context) {
            context.startActivity(
                Intent(context, PhonePartyActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
