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
 * Protocollo (identico in `wear/.../PointerSender.kt`, tenerli allineati): un messaggio su
 * [PATH] contiene uno o più comandi di 9 byte: tipo (1) + dx (float) + dy (float).
 * Chi manda accumula i movimenti e invia a blocchi (~60 Hz), così il Bluetooth non si intasa.
 * I movimenti del giroscopio (GYRO_*) si moltiplicano per la sensibilità scelta qui sul telefono;
 * PLAY_PAUSE (tasto fisico dell'orologio) va ai tasti multimediali come dal trackpad.
 *
 * Sicurezza: durante un trascinamento o uno scorrimento l'orologio manda un segnale di vita
 * almeno ogni mezzo secondo. Se si perde la fine del gesto (messaggio perso, orologio spento o
 * fuori portata) dopo [GESTURE_TIMEOUT_MS] senza notizie lo chiudiamo noi: altrimenti sul
 * monitor il tasto resterebbe premuto.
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
                if (c.type == PLAY_PAUSE) MediaKeys.send(context, MediaAction.PLAY_PAUSE) else apply(c)
            }
        }
    }

    private class Command(val type: Int, val x: Float, val y: Float)

    // Stato nel companion: il servizio può essere distrutto e ricreato fra un messaggio e
    // l'altro, il gesto aperto e il timer di sicurezza devono sopravvivergli.
    private companion object {
        const val PATH = "/fdc/pointer"
        const val COMMAND_SIZE = 9
        /** Senza notizie dall'orologio per così tanto, il gesto aperto si chiude da solo. */
        const val GESTURE_TIMEOUT_MS = 1500L

        const val MOVE = 0
        const val CLICK = 1
        const val RIGHT_CLICK = 2
        const val DRAG_START = 3
        const val DRAG_MOVE = 4
        const val DRAG_END = 5
        const val SCROLL_START = 6
        const val SCROLL_MOVE = 7
        const val SCROLL_END = 8
        const val KEEPALIVE = 9
        const val PLAY_PAUSE = 10
        // 11 e 12 (volume dalla tessera) non più usati: l'host tessere di Xiaomi non richiama l'app.
        /** Movimento dal giroscopio: come MOVE, ma moltiplicato per la sensibilità scelta sul telefono. */
        const val GYRO_MOVE = 13
        /** Trascinamento col giroscopio: come DRAG_MOVE, con la stessa sensibilità. */
        const val GYRO_DRAG_MOVE = 14

        val main = Handler(Looper.getMainLooper())

        /** Gesto aperto: DRAG_START o SCROLL_START, -1 = nessuno. Solo dal thread principale. */
        var openGesture = -1

        val gestureTimeout = Runnable { closeOpenGesture() }

        fun closeOpenGesture() {
            when (openGesture) {
                DRAG_START -> DesktopSession.cursor.endDrag()
                SCROLL_START -> DesktopSession.cursor.endScroll()
            }
            openGesture = -1
        }

        fun apply(command: Command) {
            // Giroscopio: stessa cosa del dito, con la sensibilità dell'orologio (Impostazioni → Orologio).
            val c = when (command.type) {
                GYRO_MOVE, GYRO_DRAG_MOVE -> {
                    val k = DisplaySettings.wearGyroSpeed
                    Command(if (command.type == GYRO_MOVE) MOVE else DRAG_MOVE, command.x * k, command.y * k)
                }
                else -> command
            }
            val cursor = DesktopSession.cursor
            // Senza un monitor (o un PC KDE) collegato non c'è niente da muovere: si ignora
            // (ma un gesto rimasto aperto si chiude comunque).
            if (cursor.displaySize.width == 0 && RemotePointers.current() == null &&
                c.type != DRAG_END && c.type != SCROLL_END
            ) return
            when (c.type) {
                MOVE -> cursor.moveBy(Offset(c.x, c.y))
                CLICK -> cursor.click()
                RIGHT_CLICK -> cursor.secondaryClick()
                DRAG_START -> { closeOpenGesture(); cursor.beginDrag(); openGesture = DRAG_START }
                // Trascinamento già chiuso dal timer (orologio tornato dopo un buco): solo movimento.
                DRAG_MOVE -> if (openGesture == DRAG_START) cursor.dragBy(Offset(c.x, c.y))
                    else cursor.moveBy(Offset(c.x, c.y))
                DRAG_END -> if (openGesture == DRAG_START) closeOpenGesture()
                SCROLL_START -> { closeOpenGesture(); cursor.beginScroll(); openGesture = SCROLL_START }
                SCROLL_MOVE -> if (openGesture == SCROLL_START) cursor.scrollBy(Offset(c.x, c.y))
                SCROLL_END -> if (openGesture == SCROLL_START) closeOpenGesture()
                KEEPALIVE -> Unit
            }
            main.removeCallbacks(gestureTimeout)
            if (openGesture >= 0) main.postDelayed(gestureTimeout, GESTURE_TIMEOUT_MS)
        }
    }
}
