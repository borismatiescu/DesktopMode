package it.brm4t.desktopmode.wear

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Puntatore "air mouse": ruotando il polso il cursore segue, come un telecomando da presentazione.
 *
 * Perché giroscopio + gravità invece dei soli assi del giroscopio: il polso non è mai dritto
 * (palmo in giù, di lato, un po' inclinato). Proiettando la rotazione sulla verticale vera
 * (gravità) si ottiene sempre il "girare a destra/sinistra"; proiettandola sull'asse orizzontale
 * di lato all'avambraccio si ottiene l'"alzare/abbassare". Così il cursore va dove punti
 * comunque tieni la mano.
 *
 * Il cursore si ferma:
 * - mentre il dito tocca lo schermo (così un tocco = click preciso, senza il tremolio del tocco;
 *   e tenendo il dito si può riposizionare il braccio, come alzare il mouse dal tavolo),
 *   tranne durante un trascinamento, dove il polso porta con sé quello che si trascina;
 * - con il braccio abbassato (o alzato verso l'alto): l'avambraccio non è più orizzontale.
 */
class GyroPointer(context: Context, private val sender: PointerSender) : SensorEventListener {

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val gyro: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravitySensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)

    /** false se l'orologio non ha il giroscopio o il sensore di gravità. */
    val available: Boolean get() = gyro != null && gravitySensor != null

    /** Dito appoggiato sullo schermo (impostato dal touchpad). */
    var touching = false
    /** Trascinamento in corso (impostato dal touchpad): il polso muove l'oggetto trascinato. */
    var dragging = false

    private var running = false
    private val gravity = FloatArray(3)
    private var hasGravity = false
    private var lastTimestamp = 0L

    fun start() {
        if (running || !available) return
        running = true
        lastTimestamp = 0L
        hasGravity = false
        sensors?.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_GAME)
        sensors?.registerListener(this, gyro, SensorManager.SENSOR_DELAY_GAME)
    }

    fun stop() {
        if (!running) return
        running = false
        sensors?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GRAVITY -> {
                gravity[0] = event.values[0]; gravity[1] = event.values[1]; gravity[2] = event.values[2]
                hasGravity = true
            }
            Sensor.TYPE_GYROSCOPE -> onRotation(event)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun onRotation(event: SensorEvent) {
        val prev = lastTimestamp
        lastTimestamp = event.timestamp
        if (prev == 0L || !hasGravity) return
        // Pausa lunga fra due letture (es. sensore sospeso): non la contiamo come un salto.
        val dt = ((event.timestamp - prev) / 1e9f).takeIf { it in 0f..0.1f } ?: return
        if (touching && !dragging) return

        // Verticale vera (verso l'alto) e direzione dell'avambraccio (asse X dell'orologio).
        val gn = sqrt(gravity[0] * gravity[0] + gravity[1] * gravity[1] + gravity[2] * gravity[2])
        if (gn < 1f) return
        val ux = gravity[0] / gn
        val uy = gravity[1] / gn
        val uz = gravity[2] / gn
        val fx = FORWARD_SIGN
        // Braccio abbassato o puntato in alto: l'avambraccio è quasi verticale, cursore fermo.
        if (abs(ux * fx) > ARM_VERTICAL_LIMIT) return

        val wx = event.values[0]
        val wy = event.values[1]
        val wz = event.values[2]

        // Girare a sinistra/destra = rotazione attorno alla verticale (positiva = verso sinistra).
        val yaw = wx * ux + wy * uy + wz * uz
        // Asse orizzontale di lato all'avambraccio: verticale × avanti, normalizzato.
        // (avanti = (fx, 0, 0) → verticale × avanti = (0, uz*fx, -uy*fx))
        val ay = uz * fx
        val az = -uy * fx
        val an = sqrt(ay * ay + az * az)
        if (an < 0.2f) return
        // Rotazione positiva attorno a questo asse abbassa la mano: alzarla dà un valore negativo,
        // che sullo schermo (Y verso il basso) è proprio "su".
        val pitch = (wy * ay + wz * az) / an

        val dx = -deadZone(yaw) * dt * GYRO_GAIN
        val dy = deadZone(pitch) * dt * GYRO_GAIN
        if (dx == 0f && dy == 0f) return
        if (dragging) sender.dragMove(dx, dy) else sender.move(dx, dy)
    }

    /** Toglie il tremolio della mano: sotto la soglia niente, sopra si parte da zero (senza scatti). */
    private fun deadZone(rate: Float): Float =
        if (abs(rate) < DEAD_ZONE) 0f else rate - sign(rate) * DEAD_ZONE

    private companion object {
        /** Pixel "del touchpad" per radiante di rotazione: da tarare insieme (il telefono poi moltiplica per la sua velocità). */
        const val GYRO_GAIN = 1200f
        /** Velocità di rotazione (rad/s) sotto cui il movimento si ignora (tremolio della mano). */
        const val DEAD_ZONE = 0.03f
        /** Oltre questa componente verticale (0..1) l'avambraccio è considerato abbassato/alzato. */
        const val ARM_VERTICAL_LIMIT = 0.8f
        /**
         * Verso dell'avambraccio lungo l'asse X dell'orologio: +1 = corona verso la mano
         * (orologio al polso sinistro, montaggio normale). Se il cursore va al contrario
         * (polso destro), si mette -1.
         */
        const val FORWARD_SIGN = 1f
    }
}
