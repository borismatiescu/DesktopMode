package it.brm4t.desktopmode.car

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
 * Android Auto, a macchina ferma: è l'icona "Desktop Auto" (alias .CarLauncher con LAUNCHER +
 * CAR_LAUNCHER, come DroidDeck; si accende da ⚙, vedi [CarLauncher]) e Android Auto la apre su
 * un suo schermo. Qui dentro c'è solo una superficie a tutto schermo su cui [CarDisplay] crea il
 * NOSTRO schermo virtuale, che MainActivity tratta come un monitor (plancia sull'auto, telefono
 * come trackpad). Così il resto dell'app non cambia.
 *
 * Toccata sul telefono, la stessa icona passa subito a MainActivity.
 */
class CarDesktopActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        setContentView(view)
    }

    /**
     * Già aperta sull'auto (singleTask): l'icona toccata sul telefono arriva qui invece di aprire
     * una copia sul telefono. Apriamo comunque l'app sul telefono (è il trackpad).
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
