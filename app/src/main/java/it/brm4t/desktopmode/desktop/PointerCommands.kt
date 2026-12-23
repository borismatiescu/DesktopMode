package it.brm4t.desktopmode.desktop

import android.os.Handler
import android.os.Looper
import androidx.compose.ui.geometry.Offset

/**
 * Comandi del puntatore che non vengono dal touchpad del telefono: dall'orologio
 * ([WearPointerService]) e dal giroscopio del telefono stesso ([PhonePointer]). Arrivano al
 * cursore del desktop come se fossero il trackpad (e quindi anche al PC con KDE).
 *
 * I numeri dei tipi sono quelli del protocollo dell'orologio (identici in
 * `wear/.../PointerSender.kt`, tenerli allineati).
 *
 * Sicurezza: durante un trascinamento o uno scorrimento l'orologio manda un segnale di vita
 * almeno ogni mezzo secondo. Se si perde la fine del gesto (messaggio perso, orologio spento o
 * fuori portata) dopo [GESTURE_TIMEOUT_MS] senza notizie lo chiudiamo noi: altrimenti sul
 * monitor il tasto resterebbe premuto.
 *
 * Stato in un object: il servizio dell'orologio può essere distrutto e ricreato fra un messaggio
 * e l'altro, il gesto aperto e il timer di sicurezza devono sopravvivergli.
 * Tutto dal thread principale (il cursore tocca lo stato di Compose).
 */
internal object PointerCommands {
    /** Senza notizie dall'orologio per così tanto, il gesto aperto si chiude da solo. */
    private const val GESTURE_TIMEOUT_MS = 1500L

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

    private val main = Handler(Looper.getMainLooper())

    /** Gesto aperto: DRAG_START o SCROLL_START, -1 = nessuno. */
    private var openGesture = -1

    private val gestureTimeout = Runnable { closeOpenGesture() }

    private fun closeOpenGesture() {
        when (openGesture) {
            DRAG_START -> DesktopSession.cursor.endDrag()
            SCROLL_START -> DesktopSession.cursor.endScroll()
        }
        openGesture = -1
    }

    /**
     * Applica un comando al cursore. [gyroSpeed] = sensibilità del giroscopio di chi manda
     * (orologio o telefono, Impostazioni), si applica solo a GYRO_MOVE e GYRO_DRAG_MOVE.
     */
    fun apply(type: Int, x: Float, y: Float, gyroSpeed: Float) {
        // Giroscopio: stessa cosa del dito, con la sua sensibilità.
        var t = type
        var dx = x
        var dy = y
        if (t == GYRO_MOVE || t == GYRO_DRAG_MOVE) {
            t = if (t == GYRO_MOVE) MOVE else DRAG_MOVE
            dx *= gyroSpeed
            dy *= gyroSpeed
        }
        val cursor = DesktopSession.cursor
        // Senza un monitor (o un PC KDE) collegato non c'è niente da muovere: si ignora
        // (ma un gesto rimasto aperto si chiude comunque).
        if (cursor.displaySize.width == 0 && RemotePointers.current() == null &&
            t != DRAG_END && t != SCROLL_END
        ) return
        when (t) {
            MOVE -> cursor.moveBy(Offset(dx, dy))
            CLICK -> cursor.click()
            RIGHT_CLICK -> cursor.secondaryClick()
            DRAG_START -> { closeOpenGesture(); cursor.beginDrag(); openGesture = DRAG_START }
            // Trascinamento già chiuso dal timer (orologio tornato dopo un buco): solo movimento.
            DRAG_MOVE -> if (openGesture == DRAG_START) cursor.dragBy(Offset(dx, dy))
                else cursor.moveBy(Offset(dx, dy))
            DRAG_END -> if (openGesture == DRAG_START) closeOpenGesture()
            SCROLL_START -> { closeOpenGesture(); cursor.beginScroll(); openGesture = SCROLL_START }
            SCROLL_MOVE -> if (openGesture == SCROLL_START) cursor.scrollBy(Offset(dx, dy))
            SCROLL_END -> if (openGesture == SCROLL_START) closeOpenGesture()
            KEEPALIVE -> Unit
        }
        main.removeCallbacks(gestureTimeout)
        if (openGesture >= 0) main.postDelayed(gestureTimeout, GESTURE_TIMEOUT_MS)
    }
}
