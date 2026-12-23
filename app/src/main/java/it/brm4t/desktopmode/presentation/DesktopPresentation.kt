package it.brm4t.desktopmode.presentation

import android.app.Presentation
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import it.brm4t.desktopmode.car.CarDisplay
import it.brm4t.desktopmode.desktop.CastViewport
import it.brm4t.desktopmode.desktop.CursorController
import it.brm4t.desktopmode.desktop.DisplayScale
import it.brm4t.desktopmode.desktop.InputBackend
import it.brm4t.desktopmode.desktop.OverlayLifecycleOwner
import it.brm4t.desktopmode.desktop.ViewInputBackend
import it.brm4t.desktopmode.shizuku.ShizukuInputBackend
import it.brm4t.desktopmode.ui.theme.DesktopModeTheme

/**
 * Finestra di "presentazione" sullo schermo esterno (Presentation API, come PPSSPP o Slides).
 * Funziona anche dove Android non permette di aprire app (HDMI in duplicazione, Chromecast).
 * Click e scroll del trackpad arrivano come tocchi simulati a questa finestra.
 */
class DesktopPresentation(
    private val activity: ComponentActivity,
    display: Display,
    private val cursor: CursorController,
    private val content: @Composable () -> Unit,
) : Presentation(activity, display) {

    private var backend: InputBackend? = null
    private val displayId = display.displayId
    /**
     * Ciclo di vita tutto suo (sempre "attivo" finché la plancia è aperta): con quello dell'activity,
     * uscendo dall'app (touchpad sopra le altre app) Compose smetteva di aggiornare la plancia e la
     * taskbar non ricompariva più col cursore sul bordo basso.
     */
    private val owner = OverlayLifecycleOwner()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Accelerazione grafica: senza, la WebView disegna la pagina ma i video restano neri.
        window?.setFlags(
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        )
        // La WebView mette il video su uno strato SOTTO la finestra e "buca" la pagina per
        // mostrarlo: con una finestra opaca il buco è nero. Lo sfondo lo disegna la plancia.
        // La plancia non prende mai il focus: tastiera e mouse passano dal telefono. Così il
        // focus resta (o torna subito) al trackpad, che può catturare il mouse esterno.
        window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        window?.setFormat(PixelFormat.TRANSLUCENT)
        window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        // Cast di Google: al televisore arriva solo l'angolo in alto a sinistra del display
        // (vedi CastViewport), quindi la plancia occupa solo quello.
        val visible = CastViewport.visibleSize(display)
        if (visible != CastViewport.realSize(display)) {
            window?.setGravity(Gravity.TOP or Gravity.START)
            window?.setLayout(visible.width, visible.height)
        }
        // Se la risoluzione cambia (wm size, Impostazioni) Android chiude la Presentation e la riapriamo.
        // Interfaccia scalata in base alla risoluzione (in 4K non diventa minuscola).
        val scaled = DisplayScale.wrap(context, display)
        val view = ComposeView(scaled).apply {
            // Compose ha bisogno dei "view tree owner": ciclo di vita nostro, ViewModel dall'activity.
            owner.start()
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(activity)
            setViewTreeSavedStateRegistryOwner(owner)
            // Tema scuro dell'app anche sul monitor: senza, i pochi componenti Material (slider,
            // campi, menu a tendina) prendevano i colori chiari di base.
            setContent { DesktopModeTheme { content() } }
        }
        setContentView(view)
        // Una plancia per display: il cursore usa quella dello schermo su cui si trova.
        // Con Shizuku (opzione "mouse vero") eventi iniettati nel display, altrimenti tocchi simulati.
        backend = ShizukuInputBackend(displayId, ViewInputBackend(view)).also { cursor.registerBackend(displayId, it) }
        // Schermo dell'auto: i tocchi sul display dell'auto arrivano a questa vista.
        contentView = view
        CarDisplay.attachTouchTarget(displayId, view)
    }

    private var contentView: View? = null

    override fun onStart() {
        super.onStart()
        owner.start()
    }

    override fun onStop() {
        backend?.let { cursor.unregisterBackend(displayId, it) }
        backend = null
        contentView?.let { CarDisplay.detachTouchTarget(it) }
        owner.stop()
        super.onStop()
    }

    // Plancia chiusa per sempre (dismiss, cambio di dimensione dell'interfaccia): il ciclo di vita
    // finisce, così Compose libera la composizione e i suoi osservatori.
    override fun onDetachedFromWindow() {
        owner.destroy()
        super.onDetachedFromWindow()
    }
}
