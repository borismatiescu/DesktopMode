package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pulsanti del controller inoltrati al gioco (B, Start e Select li gestisce GamepadInput). */
enum class GameButton { A, X, Y, L1, R1, L2, R2 }

/**
 * Gioco interno della plancia (Orbita, Tondino…): riceve i comandi dal controller (GamepadInput)
 * e mostra i propri comandi sul telefono al posto del touchpad (TrackpadScreen).
 *
 * Gli input continui (levette, croce, joystick del telefono) sono campi letti a ogni fotogramma;
 * i pulsanti arrivano come eventi di pressione/rilascio.
 */
interface InternalGame {
    /** Levetta sinistra del controller (-1..1). */
    var padMove: Offset
    /** Levetta destra del controller (-1..1). */
    var padAim: Offset
    /** Joystick virtuale del telefono (-1..1). */
    var touchMove: Offset
    var keyUp: Boolean
    var keyDown: Boolean
    var keyLeft: Boolean
    var keyRight: Boolean

    /** Pulsante del controller premuto ([pressed] = true) o rilasciato. true = usato dal gioco. */
    fun onButton(button: GameButton, pressed: Boolean): Boolean

    /** Start / Pausa. */
    fun togglePause()

    /** Pausa automatica (finestra ridotta o coperta, TV scollegata). */
    fun pause()

    /** Indietro: true se il gioco l'ha usato (pausa, chiude un menu…), false = si può ridurre la finestra. */
    fun handleBack(): Boolean

    /** Comandi sul telefono al posto del touchpad. */
    @Composable
    fun PhoneControls(modifier: Modifier, onTouchpad: () -> Unit)

    /** true = i comandi occupano tutto lo schermo del telefono (es. formato Controller Xbox). */
    val fullScreenControls: Boolean get() = false
}

// ---------------------------------------------------------------- Comandi comuni sul telefono

/** Pulsantino della riga in alto (Pausa, Touchpad). */
@Composable
internal fun GameSmallButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1C1E24))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color(0xFFD5D8DE), fontSize = 14.sp)
    }
}

/**
 * Joystick "mobile": il centro è dove si appoggia il dito. Segue solo il proprio dito,
 * quindi si usa insieme ai pulsanti (multitouch). [onMove] riceve il vettore -1..1.
 */
@Composable
internal fun GameJoystick(
    key: Any,
    color: Color,
    label: String,
    modifier: Modifier,
    onMove: (Offset) -> Unit,
) {
    var center by remember { mutableStateOf<Offset?>(null) }
    var knob by remember { mutableStateOf(Offset.Zero) }
    val move by rememberUpdatedState(onMove)
    val radius = with(LocalDensity.current) { 64.dp.toPx() }
    val shape = RoundedCornerShape(16.dp)
    // Tornando al touchpad col dito ancora giù il gesto si interrompe: fermiamo il movimento.
    DisposableEffect(key) { onDispose { move(Offset.Zero) } }
    Box(
        modifier
            .clip(shape)
            .background(Color(0xFF12151E))
            .pointerInput(key) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val id = down.id
                    val c = down.position
                    center = c
                    knob = c
                    move(Offset.Zero)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val ch = event.changes.firstOrNull { it.id == id } ?: break
                        if (!ch.pressed) break
                        val d = ch.position - c
                        val len = d.getDistance()
                        val clamped = if (len > radius) d * (radius / len) else d
                        knob = c + clamped
                        move(clamped / radius)
                        ch.consume()
                    }
                    center = null
                    move(Offset.Zero)
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center ?: Offset(size.width / 2, size.height / 2)
            drawCircle(Color(0x33FFFFFF), radius, c, style = Stroke(3.dp.toPx()))
            drawCircle(Color(0x22FFFFFF), radius, c)
            drawCircle(color.copy(alpha = if (center != null) 0.9f else 0.5f), radius * 0.42f, if (center != null) knob else c)
        }
        if (center == null) {
            Text(
                label,
                color = Color(0xFF6B7180),
                fontSize = 13.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            )
        }
    }
}

/**
 * Pulsante grande: agisce appena si appoggia il dito (non al rilascio), con vibrazione leggera.
 * Ogni pulsante segue il proprio dito: si preme insieme al joystick.
 */
@Composable
internal fun GamePadButton(
    label: String,
    color: Color,
    modifier: Modifier,
    fontSize: Float = 20f,
    onRelease: () -> Unit = {},
    onPress: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .clip(shape)
            .background(color.copy(alpha = if (pressed) 0.5f else 0.18f))
            .border(2.dp, color.copy(alpha = 0.8f), shape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    pressed = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    press()
                    waitForUpOrCancellation()
                    pressed = false
                    release()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = fontSize.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}
