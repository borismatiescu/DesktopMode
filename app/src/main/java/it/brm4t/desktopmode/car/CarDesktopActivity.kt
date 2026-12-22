package it.brm4t.desktopmode.car

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import it.brm4t.desktopmode.MainActivity

/**
 * Android Auto, a macchina ferma: il desktop sullo schermo dell'auto. La apre [CarEntryActivity]
 * (icona "Desktop Auto" aperta da Android Auto) sullo schermo dell'auto. Qui dentro c'è solo una
 * superficie a tutto schermo su cui [CarDisplay] crea il NOSTRO schermo virtuale, che MainActivity
 * tratta come un monitor (plancia sull'auto, telefono come trackpad). Così il resto dell'app non cambia.
 */
class CarDesktopActivity : Activity() {

    @SuppressLint("ClickableViewAccessibility") // i tocchi non sono clic: vanno girati alla plancia
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Sul telefono non ha senso (succedeva quando l'icona apriva direttamente questa activity).
        if (displayIdOfWindow() == Display.DEFAULT_DISPLAY) {
            openPhoneApp()
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        val view = SurfaceView(this)
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                CarDisplay.onSurfaceAvailable(this@CarDesktopActivity, holder.surface, width, height)
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                CarDisplay.onSurfaceDestroyed()
            }
        })
        // Tocchi sullo schermo dell'auto: alla plancia, come se si toccasse lei (vedi CarDisplay).
        view.setOnTouchListener { _, e -> CarDisplay.onCarTouch(e) }
        setContentView(view)
    }

    /**
     * Già aperta sull'auto (singleTask) e riaperta da Android Auto: l'app sul telefono (il
     * trackpad) torna davanti, se Android lo permette.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openPhoneApp()
    }

    private fun openPhoneApp() {
        if (displayIdOfWindow() == Display.DEFAULT_DISPLAY) {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            )
        } else {
            CarDisplay.openHost()
        }
    }

    private fun displayIdOfWindow(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.displayId ?: Display.DEFAULT_DISPLAY
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.displayId
        }
}
