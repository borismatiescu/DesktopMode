package it.brm4t.desktopmode.desktop

import android.os.Handler
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import java.nio.ByteBuffer

/**
 * Riceve dall'orologio Wear OS (modulo `:wear`) i comandi del touchpad e li gira al cursore
 * del desktop, come se fosse il trackpad del telefono.
 *
 * Protocollo (identico in `wear/.../WearProtocol.kt`, tenerli allineati): un messaggio su
 * [PATH] contiene uno o più comandi di 9 byte: tipo (1) + dx (float) + dy (float).
 * Chi manda accumula i movimenti e invia a blocchi (~60 Hz), così il Bluetooth non si intasa.
 */
class WearPointerService : WearableListenerService() {

    // I callback del Data Layer arrivano su un thread di lavoro: il cursore invece tocca
    // lo stato di Compose e gli handler, quindi si applica sempre sul thread principale.
    private val main = Handler(Looper.getMainLooper())

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != PATH) return
        val buf = ByteBuffer.wrap(event.data)
        val commands = ArrayList<Command>(2)
        while (buf.remaining() >= COMMAND_SIZE) {
            commands += Command(buf.get().toInt(), buf.getFloat(), buf.getFloat())
        }
        if (commands.isEmpty()) return
        main.post { commands.forEach(::apply) }
    }

    private fun apply(c: Command) {
        val cursor = DesktopSession.cursor
        // Senza un monitor (o un PC KDE) collegato non c'è niente da muovere: si ignora.
        if (cursor.displaySize.width == 0 && RemotePointers.current() == null) return
        when (c.type) {
            MOVE -> cursor.moveBy(Offset(c.x, c.y))
            CLICK -> cursor.click()
            RIGHT_CLICK -> cursor.secondaryClick()
            DRAG_START -> cursor.beginDrag()
            DRAG_MOVE -> cursor.dragBy(Offset(c.x, c.y))
            DRAG_END -> cursor.endDrag()
            SCROLL_START -> cursor.beginScroll()
            SCROLL_MOVE -> cursor.scrollBy(Offset(c.x, c.y))
            SCROLL_END -> cursor.endScroll()
        }
    }

    private class Command(val type: Int, val x: Float, val y: Float)

    private companion object {
        const val PATH = "/fdc/pointer"
        const val COMMAND_SIZE = 9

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
