package it.brm4t.desktopmode.desktop

import android.os.Handler
import android.os.Looper
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import java.nio.ByteBuffer

/**
 * Riceve dall'orologio Wear OS (modulo `:wear`) i comandi del touchpad e li gira al cursore
 * del desktop ([PointerCommands]), come se fosse il trackpad del telefono.
 *
 * Protocollo (identico in `wear/.../PointerSender.kt`, tenerli allineati): un messaggio su
 * [PATH] contiene uno o più comandi di 9 byte: tipo (1) + dx (float) + dy (float).
 * Chi manda accumula i movimenti e invia a blocchi (~60 Hz), così il Bluetooth non si intasa.
 * I movimenti del giroscopio (GYRO_*) si moltiplicano per la sensibilità scelta qui sul telefono;
 * PLAY_PAUSE (tasto fisico dell'orologio) va ai tasti multimediali come dal trackpad.
 */
class WearPointerService : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != PATH) return
        val buf = ByteBuffer.wrap(event.data)
        val commands = ArrayList<Command>(2)
        while (buf.remaining() >= COMMAND_SIZE) {
            commands += Command(buf.get().toInt(), buf.getFloat(), buf.getFloat())
        }
        if (commands.isEmpty()) return
        // I callback del Data Layer arrivano su un thread di lavoro: il cursore invece tocca
        // lo stato di Compose e gli handler, quindi si applica sempre sul thread principale.
        val context = applicationContext
        main.post {
            commands.forEach { c ->
                // Play/pausa (tasto fisico dell'orologio): come il tasto multimediale del trackpad,
                // funziona anche senza monitor (musica del telefono, PC con KDE).
                if (c.type == PointerCommands.PLAY_PAUSE) {
                    MediaKeys.send(context, MediaAction.PLAY_PAUSE)
                } else {
                    // Giroscopio: sensibilità dell'orologio (Impostazioni → Orologio).
                    PointerCommands.apply(c.type, c.x, c.y, DisplaySettings.wearGyroSpeed)
                }
            }
        }
    }

    private class Command(val type: Int, val x: Float, val y: Float)

    private companion object {
        const val PATH = "/fdc/pointer"
        const val COMMAND_SIZE = 9
        val main = Handler(Looper.getMainLooper())
    }
}
