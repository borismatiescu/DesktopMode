package it.brm4t.desktopmode.wear

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.core.view.ViewConfigurationCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp

/**
 * Touchpad a schermo intero:
 * - un dito: sposta il cursore; un tocco = click;
 * - tieni premuto e poi muovi: trascinamento;
 * - due dita: scorrimento; un tocco con due dita = tasto destro.
 * Con [EXTRA_GYRO] (dalla tessera) si aggiunge il puntatore col giroscopio ([GyroPointer]),
 * con il click fatto ruotando il polso. La corona girevole scorre come la rotella del mouse,
 * il tasto fisico in basso fa play/pausa.
 * Lo schermo resta acceso finché l'app è aperta (altrimenti il touchpad si spegne a metà gesto).
 * Lo "scorri a destra per chiudere" è tolto dal tema: si esce col tasto dell'orologio.
 */
class MainActivity : ComponentActivity() {

    private lateinit var sender: PointerSender
    private lateinit var gyro: GyroPointer
    private var gyroMode by mutableStateOf(false)
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sender = PointerSender(applicationContext)
        gyro = GyroPointer(applicationContext, sender)
        gyroMode = intent.getBooleanExtra(EXTRA_GYRO, false)
        setContent { Touchpad(sender, gyro, gyroMode) }
    }

    /** Tessera toccata col touchpad già aperto: cambia solo la modalità. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        gyroMode = intent.getBooleanExtra(EXTRA_GYRO, false)
        if (started) updateGyro()
    }

    override fun onStart() {
        super.onStart()
        started = true
        sender.start()
        updateGyro()
    }

    override fun onStop() {
        started = false
        handler.removeCallbacks(endCrownScroll)
        crownScrolling = false // la fine dello scorrimento la manda sender.stop()
        gyro.stop()
        sender.stop()
        super.onStop()
    }

    /** Il sensore resta acceso solo in modalità giroscopio e con l'app in primo piano (batteria). */
    private fun updateGyro() {
        if (gyroMode) gyro.start() else gyro.stop()
    }

    // --- Corona girevole = rotella del mouse ---
    // Intercettata qui (prima di Compose): nessun elemento a schermo ha il focus per riceverla.
    // Ogni giro apre uno scorrimento sul telefono e lo chiude dopo [CROWN_IDLE_MS] di quiete.

    private val handler = Handler(Looper.getMainLooper())
    private var crownScrolling = false
    private val endCrownScroll = Runnable {
        if (crownScrolling) {
            crownScrolling = false
            sender.scrollEnd()
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_SCROLL &&
            event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        ) {
            if (gyro.touching) return true
            // Positivo = contenuto verso il basso (come la rotella girata verso di sé).
            val down = -event.getAxisValue(MotionEvent.AXIS_SCROLL) *
                ViewConfigurationCompat.getScaledVerticalScrollFactor(ViewConfiguration.get(this), this)
            if (!crownScrolling) {
                crownScrolling = true
                sender.scrollStart()
            }
            // Scorrere = trascinare il contenuto: per farlo scendere il "dito" va verso l'alto.
            sender.scrollMove(0f, -down * CROWN_GAIN)
            handler.removeCallbacks(endCrownScroll)
            handler.postDelayed(endCrownScroll, CROWN_IDLE_MS)
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    /** Tasto fisico in basso (arriva come STEM_1 sullo Xiaomi Watch 2 Pro) = play/pausa. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_STEM_1 || keyCode == KeyEvent.KEYCODE_STEM_2 ||
            keyCode == KeyEvent.KEYCODE_STEM_3
        ) {
            if (event.repeatCount == 0) sender.playPause()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    companion object {
        /** true = touchpad + puntatore col giroscopio. */
        const val EXTRA_GYRO = "gyro"
        /** Moltiplicatore della corona: da tarare insieme. */
        private const val CROWN_GAIN = 1.5f
        /** Quiete della corona (ms) dopo cui lo scorrimento si chiude. */
        private const val CROWN_IDLE_MS = 250L
    }
}

/** Moltiplicatore dello spostamento del dito: lo schermo dell'orologio è minuscolo, serve un po' di guadagno. */
private const val GAIN = 2.5f
/** Pressione prolungata (ms) per iniziare il trascinamento. */
private const val LONG_PRESS_MS = 450L
/** Un tocco a due dita più breve di così (ms) e senza scorrimento vale come tasto destro. */
private const val TWO_FINGER_TAP_MS = 300L

private enum class Phase { TAP, MOVE, LONG_PRESS, TWO_FINGERS, LOST }
private enum class Mode { MOVE, DRAG, SCROLL }

@Composable
private fun Touchpad(sender: PointerSender, gyro: GyroPointer, gyroMode: Boolean) {
    val slop = LocalViewConfiguration.current.touchSlop
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(sender, slop) {
                // Se il gestore del touch viene interrotto a metà gesto (schermata ricomposta,
                // app chiusa) il rilascio non arriva mai: chiudiamo noi il gesto aperto.
                try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startTime = down.uptimeMillis
                    // Col dito appoggiato il giroscopio si ferma (tocchi precisi), tranne nel trascinamento.
                    gyro.touching = true
                    try {

                    // Fase 1: capire che gesto è (tocco, movimento, pressione lunga, due dita).
                    var phase = Phase.LONG_PRESS
                    try {
                        withTimeout(LONG_PRESS_MS) {
                            while (true) {
                                val e = awaitPointerEvent()
                                if (e.changes.count { it.pressed } >= 2) { phase = Phase.TWO_FINGERS; break }
                                val c = e.changes.firstOrNull { it.id == down.id }
                                // Dito sparito senza un rilascio vero (touch annullato): nessun gesto,
                                // altrimenti resterebbe LONG_PRESS e partirebbe un trascinamento.
                                if (c == null) { phase = Phase.LOST; break }
                                if (!c.pressed) { phase = Phase.TAP; break }
                                if ((c.position - down.position).getDistance() > slop) { phase = Phase.MOVE; break }
                            }
                        }
                    } catch (_: PointerEventTimeoutCancellationException) {
                        // Scaduto il tempo senza muoversi: pressione lunga.
                    }

                    if (phase == Phase.LOST) return@awaitEachGesture
                    if (phase == Phase.TAP) {
                        sender.click()
                        return@awaitEachGesture
                    }

                    var mode = when (phase) {
                        Phase.TWO_FINGERS -> Mode.SCROLL
                        Phase.LONG_PRESS -> { sender.dragStart(); gyro.dragging = true; Mode.DRAG }
                        else -> Mode.MOVE
                    }
                    var scrollStarted = false
                    var scrolled = 0f
                    val twoStart = if (mode == Mode.SCROLL) startTime else 0L
                    var lastTime = startTime

                    // Fase 2: segue il dito fino al rilascio.
                    while (true) {
                        val e = awaitPointerEvent()
                        val pressed = e.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        lastTime = e.changes.maxOf { it.uptimeMillis }
                        if (mode == Mode.MOVE && pressed.size >= 2) mode = Mode.SCROLL

                        // Spostamento medio dei diti appoggiati.
                        var d = Offset.Zero
                        pressed.forEach { d += it.position - it.previousPosition }
                        d = d / pressed.size.toFloat() * GAIN

                        when (mode) {
                            Mode.MOVE -> sender.move(d.x, d.y)
                            Mode.DRAG -> sender.dragMove(d.x, d.y)
                            Mode.SCROLL -> {
                                scrolled += d.getDistance()
                                // Si parte a scorrere solo dopo un po' di movimento, così un tocco
                                // a due dita non diventa un clic fantasma.
                                if (!scrollStarted && scrolled > slop * GAIN) {
                                    scrollStarted = true
                                    sender.scrollStart()
                                }
                                if (scrollStarted) sender.scrollMove(d.x, d.y)
                            }
                        }
                        e.changes.forEach { it.consume() }
                    }

                    when (mode) {
                        Mode.DRAG -> sender.dragEnd()
                        Mode.SCROLL -> {
                            if (scrollStarted) sender.scrollEnd()
                            else if (twoStart != 0L && lastTime - twoStart < TWO_FINGER_TAP_MS) sender.rightClick()
                        }
                        Mode.MOVE -> Unit
                    }
                    } finally {
                        gyro.touching = false
                        gyro.dragging = false
                    }
                }
                } finally {
                    // awaitEachGesture non finisce mai da solo: qui si arriva solo se interrotto.
                    sender.endOpenGesture()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = when {
                !sender.connected -> "Cerco il telefono…"
                gyroMode && !gyro.available -> "Touchpad\n(giroscopio assente)"
                gyroMode -> "Puntatore\nruota il polso = click\nabbassa il braccio\nper fermarlo"
                else -> "Touchpad"
            },
            style = TextStyle(color = Color(0x55FFFFFF), fontSize = 14.sp, textAlign = TextAlign.Center),
        )
    }
}
