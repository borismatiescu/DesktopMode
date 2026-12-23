package it.brm4t.desktopmode.desktop

import android.content.Context
import it.brm4t.desktopmode.gyro.Forward
import it.brm4t.desktopmode.gyro.GyroPointer
import it.brm4t.desktopmode.gyro.GyroTarget

/**
 * Il telefono come puntatore col giroscopio: lo stesso [GyroPointer] dell'orologio (modulo
 * `:gyro`), con la direzione "avanti" sul lato in alto del telefono. Girare e alzare il telefono
 * muove il cursore, una rotazione veloce attorno al telefono (girare la chiave) = click, due = tasto destro.
 *
 * I movimenti passano da [PointerCommands] come quelli dell'orologio, con la sensibilità del
 * telefono ([DisplaySettings.phoneGyroSpeed]). Il sensore è acceso solo mentre il touchpad è in
 * primo piano (anche con lo schermo bloccato nero) e l'icona è accesa: lo decide [TrackpadScreen].
 */
object PhonePointer : GyroTarget {

    private var gyro: GyroPointer? = null

    /** Vibrazione breve al click (la stessa del click del touchpad). */
    var onClickFeedback: (() -> Unit)? = null

    /** Dito appoggiato sul touchpad: il giroscopio si ferma e lavora il dito. */
    var touching: Boolean
        get() = gyro?.touching ?: false
        set(value) { gyro?.touching = value }

    /** false se il telefono non ha il giroscopio o il sensore di gravità. */
    fun available(context: Context): Boolean = pointer(context).available

    fun start(context: Context) = pointer(context).start()

    fun stop() {
        gyro?.touching = false
        gyro?.stop()
    }

    private fun pointer(context: Context): GyroPointer =
        gyro ?: GyroPointer(context.applicationContext, this, Forward.PHONE).also { gyro = it }

    override fun gyroMove(dx: Float, dy: Float) =
        PointerCommands.apply(PointerCommands.GYRO_MOVE, dx, dy, DisplaySettings.phoneGyroSpeed)

    override fun gyroDragMove(dx: Float, dy: Float) =
        PointerCommands.apply(PointerCommands.GYRO_DRAG_MOVE, dx, dy, DisplaySettings.phoneGyroSpeed)

    override fun click() {
        onClickFeedback?.invoke()
        PointerCommands.apply(PointerCommands.CLICK, 0f, 0f, 1f)
    }

    override fun rightClick() {
        onClickFeedback?.invoke()
        PointerCommands.apply(PointerCommands.RIGHT_CLICK, 0f, 0f, 1f)
    }
}
