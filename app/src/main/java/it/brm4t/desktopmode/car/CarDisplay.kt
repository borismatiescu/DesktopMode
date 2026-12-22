package it.brm4t.desktopmode.car

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import it.brm4t.desktopmode.MainActivity
import it.brm4t.desktopmode.desktop.DesktopSession
import java.lang.ref.WeakReference

/**
 * Schermo dell'auto (Android Auto): la superficie di [CarDesktopActivity] diventa uno schermo
 * virtuale privato dell'app, di tipo "presentazione", come quello del desktop nel browser. Per il
 * resto dell'app è un monitor come gli altri: MainActivity ci apre la plancia e il telefono fa da trackpad.
 *
 * La plancia la apre solo MainActivity: finché non c'è, sullo schermo dell'auto disegniamo noi
 * un messaggio e lo schermo virtuale non esiste (sarebbe solo nero).
 */
object CarDisplay {
    private const val TAG = "CarDisplay"
    const val DISPLAY_NAME = "Android Auto"

    /** MainActivity aperta dall'auto: niente ritorno automatico alla plancia del telefono. */
    const val EXTRA_FROM_CAR = "it.brm4t.desktopmode.FROM_CAR"

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    private var surface: Surface? = null
    private var surfaceW = 0
    private var surfaceH = 0
    private var virtualDisplay: VirtualDisplay? = null

    /**
     * MainActivity aperta (l'unica che mostra le plance). Si ricorda QUALE: a volte Android ne tiene
     * due copie, e la chiusura di quella vecchia (dopo che la nuova si è agganciata) spegneva lo
     * schermo dell'auto lasciando auto e telefono aperti ma scollegati.
     */
    private var host: WeakReference<Activity>? = null
    private val hostAttached: Boolean get() = host?.get() != null

    val displayId: Int? get() = virtualDisplay?.display?.displayId

    /** L'auto sta mostrando la nostra app (anche se lo schermo virtuale non c'è ancora). */
    val active: Boolean get() = surface != null

    fun isCarDisplay(d: Display?): Boolean = d != null && virtualDisplay != null && d.displayId == displayId

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    // ------------------------------------------------------------------ Dall'auto

    fun onSurfaceAvailable(context: Context, s: Surface, width: Int, height: Int) = onMain {
        appContext = context.applicationContext
        if (width <= 0 || height <= 0) {
            onSurfaceDestroyed()
            return@onMain
        }
        // Surface nuova o misura cambiata: lo schermo virtuale si rifà da capo.
        if (s !== surface || width != surfaceW || height != surfaceH) releaseDisplay()
        surface = s
        surfaceW = width
        surfaceH = height
        if (!hostAttached) openHost()
        update()
    }

    fun onSurfaceDestroyed() = onMain {
        releaseDisplay()
        surface = null
        surfaceW = 0
        surfaceH = 0
    }

    /**
     * Apre l'app sullo schermo del telefono (non su quello dell'auto, dove andrebbe di default se
     * la chiede un'activity che sta lì). Se Android non lo permette resta il messaggio sull'auto.
     */
    fun openHost() {
        val ctx = appContext ?: return
        runCatching {
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
            ctx.startActivity(
                Intent(ctx, MainActivity::class.java)
                    .putExtra(EXTRA_FROM_CAR, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                options.toBundle(),
            )
        }.onFailure { Log.w(TAG, "App sul telefono non aperta", it) }
    }

    // ------------------------------------------------------------------ Da MainActivity

    fun attachHost(activity: Activity) = onMain {
        appContext = activity.applicationContext
        host = WeakReference(activity)
        update()
    }

    /** Solo se [activity] è quella agganciata (non una copia vecchia che si chiude dopo). */
    fun detachHost(activity: Activity) = onMain {
        if (host?.get() !== activity) return@onMain
        host = null
        update()
    }

    // ------------------------------------------------------------------ Tocco sullo schermo dell'auto

    /** Vista della plancia aperta sullo schermo virtuale dell'auto: riceve i tocchi della Surface. */
    private var touchView: WeakReference<View>? = null

    /** Chiamata da DesktopPresentation per ogni plancia: tiene solo quella dello schermo dell'auto. */
    fun attachTouchTarget(displayId: Int, view: View) {
        if (displayId == this.displayId) touchView = WeakReference(view)
    }

    fun detachTouchTarget(view: View) {
        if (touchView?.get() === view) touchView = null
    }

    /**
     * Tocco sullo schermo dell'auto (la SurfaceView di [CarDesktopActivity]): va alla plancia così
     * com'è, dita multiple comprese. Tocco, trascinamento, pressione lunga (= tasto destro) e pinch
     * li riconoscono Compose e GeckoView come per i tocchi simulati del trackpad.
     * Coordinate 1:1: lo schermo virtuale ha la stessa misura della Surface.
     */
    fun onCarTouch(e: MotionEvent): Boolean {
        val view = touchView?.get()
        val id = displayId
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_UP) {
            Log.d("FDC-Car", "tocco ${MotionEvent.actionToString(e.action)} (${e.x}, ${e.y}) " +
                "surface=${surfaceW}x$surfaceH vista=${view?.width}x${view?.height} display=$id")
        }
        if (view == null || id == null) return true
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            DesktopSession.cursor.touchAt(id, IntSize(surfaceW, surfaceH), Offset(e.x, e.y))
        }
        val copy = MotionEvent.obtain(e)
        // Per sicurezza, se la plancia non è grande come la Surface (non dovrebbe succedere).
        if (view.width > 0 && view.height > 0 && (view.width != surfaceW || view.height != surfaceH)) {
            copy.transform(Matrix().apply {
                setScale(view.width.toFloat() / surfaceW, view.height.toFloat() / surfaceH)
            })
        }
        view.dispatchTouchEvent(copy)
        copy.recycle()
        return true
    }

    // ------------------------------------------------------------------ Schermo virtuale

    private fun update() {
        val s = surface ?: return
        if (!hostAttached) {
            releaseDisplay()
            drawMessage(s, "Apri Forced Desktop Caster sul telefono")
            return
        }
        if (virtualDisplay != null) return
        val app = appContext ?: return
        val w = surfaceW
        val h = surfaceH
        val dm = app.getSystemService(DisplayManager::class.java)
        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        val vd = runCatching { dm.createVirtualDisplay(DISPLAY_NAME, w, h, dpiFor(w), s, flags) }
            .onFailure { Log.w(TAG, "Schermo virtuale non creato", it) }
            .getOrNull()
        if (vd == null) {
            drawMessage(s, "Non riesco a creare lo schermo per l'auto")
            return
        }
        virtualDisplay = vd
    }

    private fun releaseDisplay() {
        val vd = virtualDisplay ?: return
        virtualDisplay = null
        // Prima stacchiamo la Surface: dopo ci si può di nuovo disegnare sopra il messaggio.
        runCatching { vd.surface = null }
        runCatching { vd.release() }
    }

    /**
     * Densità: il desktop largo almeno 900 dp (sotto non ci sta la plancia) e al massimo 1366 dp
     * (oltre i testi diventano minuscoli su uno schermo da auto). 800 px → 142 dpi, 1920 px → 224.
     */
    private fun dpiFor(w: Int): Int {
        val dpWidth = w.coerceIn(900, 1366)
        return (160f * w / dpWidth).toInt().coerceIn(100, 320)
    }

    /** Messaggio disegnato direttamente sulla Surface dell'auto (senza schermo virtuale). */
    private fun drawMessage(s: Surface, text: String) {
        if (!s.isValid) return
        runCatching {
            val canvas = s.lockCanvas(null)
            try {
                canvas.drawColor(Color.rgb(0x12, 0x14, 0x18))
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textAlign = Paint.Align.CENTER
                    textSize = canvas.height / 16f
                }
                canvas.drawText(text, canvas.width / 2f, canvas.height / 2f, paint)
            } finally {
                s.unlockCanvasAndPost(canvas)
            }
        }.onFailure { Log.w(TAG, "Messaggio non disegnato", it) }
    }
}
