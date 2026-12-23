package it.brm4t.desktopmode.gyro

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Chi riceve i movimenti del puntatore: sull'orologio [PointerSender] (li manda al telefono via
 * Bluetooth), sul telefono il cursore del desktop direttamente.
 */
interface GyroTarget {
    fun gyroMove(dx: Float, dy: Float)
    fun gyroDragMove(dx: Float, dy: Float)
    fun click()
    fun rightClick()
}

/**
 * Direzione "avanti" del dispositivo (dove punta), negli assi del sensore, di lunghezza 1.
 * Orologio: l'avambraccio, asse X. Telefono tenuto come un telecomando: il lato in alto, asse Y.
 */
class Forward(val x: Float, val y: Float, val z: Float) {
    companion object {
        /**
         * Orologio al polso sinistro, montaggio normale (corona verso la mano). Al polso destro il
         * cursore andrebbe al contrario: lì servirebbe (-1, 0, 0).
         */
        val WATCH = Forward(1f, 0f, 0f)
        /** Telefono in verticale tenuto come un telecomando, col lato in alto verso il monitor. */
        val PHONE = Forward(0f, 1f, 0f)
    }
}

/**
 * Puntatore "air mouse": ruotando il polso (o il telefono) il cursore segue, come un telecomando
 * da presentazione.
 *
 * Perché giroscopio + gravità invece dei soli assi del giroscopio: la mano non è mai dritta
 * (palmo in giù, di lato, un po' inclinato). Proiettando la rotazione sulla verticale vera
 * (gravità) si ottiene sempre il "girare a destra/sinistra"; proiettandola sull'asse orizzontale
 * di lato alla direzione in cui si punta si ottiene l'"alzare/abbassare". Così il cursore va
 * dove punti comunque tieni la mano. Il calcolo è in [AirMath].
 *
 * Il cursore si ferma:
 * - mentre il dito tocca lo schermo (così un tocco = click preciso, senza il tremolio del tocco;
 *   e tenendo il dito si può riposizionare il braccio, come alzare il mouse dal tavolo),
 *   tranne durante un trascinamento, dove il polso porta con sé quello che si trascina;
 * - con il braccio abbassato (o alzato verso l'alto): la direzione [forward] non è più orizzontale.
 *
 * Click senza toccare: una rotazione veloce attorno alla direzione in cui si punta (come girare
 * una chiave) = click, due ravvicinate = tasto destro. Il puntamento usa solo gli altri due assi,
 * quindi i due movimenti non si confondono.
 */
class GyroPointer(
    context: Context,
    private val target: GyroTarget,
    private val forward: Forward = Forward.WATCH,
) : SensorEventListener {

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val gyro: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravitySensor: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)

    /** false se il dispositivo non ha il giroscopio o il sensore di gravità. */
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
        main.removeCallbacks(fireClick)
        pendingClick = false
        dropHeld()
        twistCooldown = false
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

        val r = AirMath.rates(gravity, event.values[0], event.values[1], event.values[2], forward) ?: return

        val dx = -AirMath.deadZone(r.yaw) * dt * GYRO_GAIN
        val dy = AirMath.deadZone(r.pitch) * dt * GYRO_GAIN

        // Rotazione attorno alla direzione in cui si punta (girare la chiave): il cursore la ignora, serve al click.
        if (!dragging && twist(r.roll, event.timestamp, dx, dy)) return

        if (dx == 0f && dy == 0f) return
        if (dragging) target.gyroDragMove(dx, dy) else target.gyroMove(dx, dy)
    }

    // --- Click ruotando: rotazione veloce avanti e indietro (come girare una chiave) ---
    //
    // Il movimento "sporca" un po' anche il puntamento: appena la rotazione supera [ROLL_HOLD]
    // gli spostamenti si mettono da parte invece di mandarli. Se diventa un click si buttano
    // (il click arriva dove stavi puntando), se no si mandano in ritardo di qualche centesimo.
    // Dopo un click si ignora il ritorno della mano finché non è ferma ([twistCooldown]).
    // Due rotazioni ravvicinate = tasto destro: per questo il click parte solo dopo [DOUBLE_TWIST_MS].

    private var holding = false
    private var heldX = 0f
    private var heldY = 0f
    private var twistCooldown = false
    private var calmSince = 0L
    private var pendingClick = false
    private val main = Handler(Looper.getMainLooper())
    private val fireClick = Runnable {
        pendingClick = false
        target.click()
    }

    /** true se il movimento di questa lettura è stato trattenuto o scartato (non va mandato). */
    private fun twist(roll: Float, now: Long, dx: Float, dy: Float): Boolean {
        val r = abs(roll)
        if (twistCooldown) {
            // Aspetta che la mano si fermi davvero: il ritorno della chiave non è un secondo click.
            if (r < ROLL_CALM) {
                if (calmSince == 0L) calmSince = now
                if (now - calmSince > TWIST_CALM_NS) twistCooldown = false
            } else {
                calmSince = 0L
            }
            return true
        }
        if (r >= ROLL_TRIGGER) {
            dropHeld()
            twistCooldown = true
            calmSince = 0L
            if (pendingClick) {
                // Seconda rotazione entro il tempo: tasto destro al posto del click.
                main.removeCallbacks(fireClick)
                pendingClick = false
                target.rightClick()
            } else {
                pendingClick = true
                main.postDelayed(fireClick, DOUBLE_TWIST_MS)
            }
            return true
        }
        if (r >= ROLL_HOLD) {
            holding = true
            heldX += dx; heldY += dy
            return true
        }
        if (holding) {
            // Era solo un movimento normale della mano: mandiamo quello trattenuto.
            if (heldX != 0f || heldY != 0f) target.gyroMove(heldX, heldY)
            dropHeld()
        }
        return false
    }

    private fun dropHeld() {
        holding = false
        heldX = 0f
        heldY = 0f
    }

    private companion object {
        /**
         * Pixel "del touchpad" per radiante di rotazione (taratura di base). L'utente la regola sul
         * telefono (Impostazioni → Orologio / Telefono come puntatore), che moltiplica i movimenti ricevuti.
         */
        const val GYRO_GAIN = 1200f

        /** Rotazione attorno a [forward] (rad/s) che vale come click (provata sull'orologio: né click involontari né troppa forza). */
        const val ROLL_TRIGGER = 5f
        /** Oltre questa rotazione (rad/s) il cursore si trattiene: potrebbe essere l'inizio di un click. */
        const val ROLL_HOLD = 1.5f
        /** Sotto questa rotazione (rad/s) la mano è considerata ferma dopo un click. */
        const val ROLL_CALM = 1f
        /** Per quanto la mano deve restare ferma dopo un click prima di accettarne un altro (ns). */
        const val TWIST_CALM_NS = 120_000_000L
        /** Tempo per la seconda rotazione del tasto destro (ms): è anche il ritardo del click. */
        const val DOUBLE_TWIST_MS = 450L
    }
}

/**
 * Geometria del puntatore, senza Android (si prova coi test sul PC).
 *
 * Tre rotazioni, tutte in rad/s:
 * - yaw: girare a sinistra/destra = rotazione attorno alla verticale vera (positiva = verso sinistra);
 * - pitch: alzare/abbassare = rotazione attorno all'asse orizzontale di lato a [Forward]
 *   (verticale × avanti); negativa = mano che sale, che sullo schermo (Y verso il basso) è "su";
 * - roll: girare la chiave = rotazione attorno a [Forward].
 */
internal object AirMath {

    class Rates(val yaw: Float, val pitch: Float, val roll: Float)

    /** Velocità di rotazione (rad/s) sotto cui il movimento si ignora (tremolio della mano). */
    const val DEAD_ZONE = 0.03f
    /** Oltre questa componente verticale (0..1) la direzione in cui si punta è considerata abbassata/alzata. */
    const val ARM_VERTICAL_LIMIT = 0.8f

    /**
     * [gravity] = lettura del sensore di gravità (verso l'alto), (wx, wy, wz) = giroscopio.
     * null = cursore fermo: dispositivo puntato a terra o al soffitto, o lettura inutilizzabile.
     */
    fun rates(gravity: FloatArray, wx: Float, wy: Float, wz: Float, f: Forward): Rates? {
        // Verticale vera (verso l'alto).
        val gn = sqrt(gravity[0] * gravity[0] + gravity[1] * gravity[1] + gravity[2] * gravity[2])
        if (gn < 1f) return null
        val ux = gravity[0] / gn
        val uy = gravity[1] / gn
        val uz = gravity[2] / gn
        // Puntato in basso o in alto: la direzione avanti è quasi verticale, cursore fermo.
        if (abs(ux * f.x + uy * f.y + uz * f.z) > ARM_VERTICAL_LIMIT) return null

        val yaw = wx * ux + wy * uy + wz * uz
        // Asse orizzontale di lato: verticale × avanti, normalizzato.
        val sx = uy * f.z - uz * f.y
        val sy = uz * f.x - ux * f.z
        val sz = ux * f.y - uy * f.x
        val sn = sqrt(sx * sx + sy * sy + sz * sz)
        if (sn < 0.2f) return null
        val pitch = (wx * sx + wy * sy + wz * sz) / sn
        val roll = wx * f.x + wy * f.y + wz * f.z
        return Rates(yaw, pitch, roll)
    }

    /** Toglie il tremolio della mano: sotto la soglia niente, sopra si parte da zero (senza scatti). */
    fun deadZone(rate: Float): Float =
        if (abs(rate) < DEAD_ZONE) 0f else rate - sign(rate) * DEAD_ZONE
}
