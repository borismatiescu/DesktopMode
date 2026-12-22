package it.brm4t.desktopmode.wear

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.wearable.Wearable
import java.nio.ByteBuffer

/**
 * Manda al telefono i comandi del touchpad via Data Layer (MessageClient).
 *
 * Protocollo identico a `app/.../desktop/WearPointerService.kt` (tenerli allineati): un messaggio
 * su [PATH] contiene uno o più comandi da 9 byte = tipo (1) + dx (float) + dy (float).
 *
 * Perché a blocchi: un messaggio per ogni evento touch (anche 120+/s) intaserebbe il Bluetooth
 * e aumenterebbe il lag. I movimenti si sommano e partono ogni [TICK_MS] ms; click e simili
 * partono subito, ma sempre DOPO i movimenti già accumulati, così l'ordine resta giusto.
 */
class PointerSender(context: Context) {

    /** true se il telefono è stato trovato (serve solo a mostrare lo stato a schermo). */
    var connected by mutableStateOf(false)
        private set

    private val messages = Wearable.getMessageClient(context)
    private val nodes = Wearable.getNodeClient(context)
    private val main = Handler(Looper.getMainLooper())

    private var nodeId: String? = null
    private var searching = false

    /** Movimento in corso (si somma finché il tipo non cambia). */
    private var accType = -1
    private var accX = 0f
    private var accY = 0f

    private class Command(val type: Int, val x: Float, val y: Float)
    private val queue = ArrayList<Command>()

    private var running = false
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            flush()
            main.postDelayed(this, TICK_MS)
        }
    }

    fun start() {
        running = true
        findPhone()
        main.postDelayed(tick, TICK_MS)
    }

    fun stop() {
        running = false
        main.removeCallbacks(tick)
        accType = -1; accX = 0f; accY = 0f
        queue.clear()
    }

    // --- Comandi (tutti dal thread principale: arrivano dal touch) ---

    fun move(dx: Float, dy: Float) = accumulate(MOVE, dx, dy)
    fun dragMove(dx: Float, dy: Float) = accumulate(DRAG_MOVE, dx, dy)
    fun scrollMove(dx: Float, dy: Float) = accumulate(SCROLL_MOVE, dx, dy)

    fun click() = event(CLICK)
    fun rightClick() = event(RIGHT_CLICK)
    fun dragStart() = event(DRAG_START)
    fun dragEnd() = event(DRAG_END)
    fun scrollStart() = event(SCROLL_START)
    fun scrollEnd() = event(SCROLL_END)

    private fun accumulate(type: Int, dx: Float, dy: Float) {
        if (accType != type) closeAccumulator()
        accType = type
        accX += dx
        accY += dy
    }

    /** Chiude il movimento in corso mettendolo in coda. */
    private fun closeAccumulator() {
        if (accType >= 0 && (accX != 0f || accY != 0f)) queue += Command(accType, accX, accY)
        accType = -1; accX = 0f; accY = 0f
    }

    private fun event(type: Int) {
        closeAccumulator()
        queue += Command(type, 0f, 0f)
        flush()
    }

    private fun flush() {
        closeAccumulator()
        if (queue.isEmpty()) return
        val id = nodeId
        if (id == null) {
            // Telefono non trovato: si scartano i comandi (un cursore in ritardo di secondi è peggio
            // di uno fermo) e si riprova a cercarlo.
            queue.clear()
            findPhone()
            return
        }
        val buf = ByteBuffer.allocate(queue.size * COMMAND_SIZE)
        queue.forEach { buf.put(it.type.toByte()).putFloat(it.x).putFloat(it.y) }
        queue.clear()
        messages.sendMessage(id, PATH, buf.array())
            .addOnFailureListener {
                nodeId = null
                connected = false
            }
    }

    /** Cerca il telefono collegato (preferisce quello vicino via Bluetooth). */
    private fun findPhone() {
        if (searching) return
        searching = true
        nodes.connectedNodes
            .addOnSuccessListener { list ->
                val node = list.firstOrNull { it.isNearby } ?: list.firstOrNull()
                nodeId = node?.id
                connected = node != null
            }
            .addOnFailureListener { connected = false }
            .addOnCompleteListener { searching = false }
    }

    companion object {
        const val PATH = "/fdc/pointer"
        const val COMMAND_SIZE = 9
        const val TICK_MS = 16L

        const val MOVE = 0
        const val CLICK = 1
        const val RIGHT_CLICK = 2
        const val DRAG_START = 3
        const val DRAG_MOVE = 4
        const val DRAG_END = 5
        const val SCROLL_START = 6
        const val SCROLL_MOVE = 7
        const val SCROLL_END = 8
    }
}
