package it.brm4t.desktopmode.presentation

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import it.brm4t.desktopmode.desktop.DesktopSession

/**
 * Pad Xbox sul telefono per navigare il desktop (fuori dai giochi): fa esattamente quello che fa
 * il controller vero collegato al telefono, perché passa per la stessa logica (GamepadInput).
 * Levetta destra = cursore, sinistra = scorrimento, A/RT = clic (tenuto + levetta = trascina),
 * RB = clic destro, B = Indietro, X = play/pausa, Y = tastiera, Menu = finestre, View = Home,
 * LB = finestra sull'altro schermo, croce = frecce; Esc sempre in alto.
 */
@Composable
fun NavPad(onClose: () -> Unit) {
    LandscapeFullscreenEffect()
    val g = DesktopSession.gamepad
    var left by remember { mutableStateOf(Offset.Zero) }
    var right by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(Unit) { onDispose { g.virtualSticks(Offset.Zero, Offset.Zero) } }
    val gray = Color(0xFF8A8F99)

    @Composable
    fun key(label: String, code: Int, color: Color, modifier: Modifier, size: Float = 15f) {
        GamePadButton(label, color, modifier, fontSize = size, onRelease = { g.virtualKey(code, false) }) { g.virtualKey(code, true) }
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF0B0D14)).safeDrawingPadding().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GameSmallButton("Esc", Modifier.weight(0.6f)) { g.escape() }
            GameSmallButton("🎮 Pad di navigazione (come il controller vero)", Modifier.weight(2.4f)) {}
            GameSmallButton("Touchpad", Modifier.weight(1f), onClick = onClose)
        }
        Row(Modifier.fillMaxWidth().height(46.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GamePadButton("LT\nEsc", gray, Modifier.weight(1f), fontSize = 12f) { g.escape() }
            key("LB\nSposta", KeyEvent.KEYCODE_BUTTON_L1, gray, Modifier.weight(1f), 12f)
            Spacer(Modifier.weight(0.3f))
            key("View\nHome", KeyEvent.KEYCODE_BUTTON_SELECT, gray, Modifier.weight(0.8f), 11f)
            key("Menu\nFinestre", KeyEvent.KEYCODE_BUTTON_START, gray, Modifier.weight(0.8f), 11f)
            Spacer(Modifier.weight(0.3f))
            key("RB\nClic dx", KeyEvent.KEYCODE_BUTTON_R1, gray, Modifier.weight(1f), 12f)
            key("RT\nClic", KeyEvent.KEYCODE_BUTTON_R2, gray, Modifier.weight(1f), 12f)
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GameJoystick("navL", Color(0xFF6EA8FE), "Scorri", Modifier.weight(1.2f).fillMaxWidth()) {
                    left = it
                    g.virtualSticks(left, right)
                }
                // Croce = frecce (le usa l'app in primo piano; altrimenti scorre).
                Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val c = Color(0xFF6B7180)
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        key("▲", KeyEvent.KEYCODE_DPAD_UP, c, Modifier.fillMaxHeight().aspectRatio(1.2f), 16f)
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
                        key("◀", KeyEvent.KEYCODE_DPAD_LEFT, c, Modifier.fillMaxHeight().aspectRatio(1.2f), 16f)
                        Spacer(Modifier.fillMaxHeight().aspectRatio(0.8f))
                        key("▶", KeyEvent.KEYCODE_DPAD_RIGHT, c, Modifier.fillMaxHeight().aspectRatio(1.2f), 16f)
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        key("▼", KeyEvent.KEYCODE_DPAD_DOWN, c, Modifier.fillMaxHeight().aspectRatio(1.2f), 16f)
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1.2f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        key("Y\nTastiera", KeyEvent.KEYCODE_BUTTON_Y, Color(0xFFF1C40F), Modifier.fillMaxHeight().aspectRatio(1.4f), 13f)
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                        key("X\nPlay", KeyEvent.KEYCODE_BUTTON_X, Color(0xFF3498DB), Modifier.fillMaxHeight().aspectRatio(1.4f), 13f)
                        Spacer(Modifier.fillMaxHeight().aspectRatio(0.6f))
                        key("B\nIndietro", KeyEvent.KEYCODE_BUTTON_B, Color(0xFFE74C3C), Modifier.fillMaxHeight().aspectRatio(1.4f), 13f)
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        key("A\nClic", KeyEvent.KEYCODE_BUTTON_A, Color(0xFF5CB85C), Modifier.fillMaxHeight().aspectRatio(1.4f), 13f)
                    }
                }
                GameJoystick("navR", Color(0xFFB9AEF0), "Cursore", Modifier.weight(1f).fillMaxWidth()) {
                    right = it
                    g.virtualSticks(left, right)
                }
            }
        }
    }
}
