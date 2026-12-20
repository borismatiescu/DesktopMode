package it.brm4t.desktopmode.ui

import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.desktop.PhoneJoystick
import it.brm4t.desktopmode.desktop.SimulatedDisplay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val Bg = Color(0xFF1B1D22)
private val Cell = Color(0xFF24262D)
private val On = Color(0xFF26446E)
private val Dim = Color(0xFF9AA0AA)

/** Orientamenti del telefono che si possono scegliere. */
private val orientations = listOf(
    "Automatico" to ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
    "Orizzontale" to ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
    "Verticale 0°" to ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
    "Orizzontale 90°" to ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
    "Capovolto 180°" to ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
    "Orizzontale 270°" to ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
)

/**
 * Impostazioni del tasto ⚙ accanto alle modalità: orientamento del telefono,
 * schermo simulato e comando (joystick o touchpad) sopra le altre app.
 */
@Composable
internal fun PhoneSettingsDialog(onOrientationChanged: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var orientation by remember { mutableIntStateOf(DesktopSession.orientation) }
    val simulated = SimulatedDisplay.rememberCurrent()
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 640.dp).clip(RoundedCornerShape(18.dp)).background(Bg)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Impostazioni", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
                Text(
                    "Fatto",
                    color = Color(0xFF6EA8FE),
                    fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onDismiss).padding(8.dp),
                )
            }

            Section("Rotazione del telefono")
            Grid(orientations.map { it.first }, selected = orientations.indexOfFirst { it.second == orientation }) { i ->
                orientation = orientations[i].second
                DesktopSession.orientation = orientation
                onOrientationChanged()
            }

            Section("Schermo simulato")
            val presets = SimulatedDisplay.presets
            val labels = presets.map { it.label } + "Spento"
            val sel = if (simulated == null) presets.size else presets.indexOfFirst { it.value == simulated }
            Grid(labels, selected = sel) { i ->
                scope.launch { SimulatedDisplay.apply(context, presets.getOrNull(i)?.value) }
            }

            Section("Sopra le altre app")
            Text(
                "Quando esci dall'app con lo schermo esterno attivo. Tocco = clic, due tocchi = doppio clic, " +
                    "tre tocchi = spostalo (bordo arancione) trascinandolo.",
                color = Dim,
                fontSize = 11.sp,
            )
            val kind = when {
                !PhoneJoystick.enabled -> 2
                PhoneJoystick.touchpad -> 1
                else -> 0
            }
            Grid(listOf("Joystick", "Touchpad", "Nascosto"), selected = kind, columns = 3) { i ->
                when (i) {
                    0 -> { PhoneJoystick.chooseTouchpad(false); PhoneJoystick.chooseEnabled(true) }
                    1 -> { PhoneJoystick.chooseTouchpad(true); PhoneJoystick.chooseEnabled(true) }
                    else -> PhoneJoystick.chooseEnabled(false)
                }
            }
            if (PhoneJoystick.touchpad && PhoneJoystick.enabled) {
                Text("Touchpad: tocco con due dita = tasto destro.", color = Dim, fontSize = 11.sp)
            }
            if (PhoneJoystick.enabled) {
                // Il valore si salva quando si lascia il cursore (ridisegnare a ogni passo farebbe lampeggiare).
                var size by remember { mutableFloatStateOf(PhoneJoystick.sizeDp.toFloat()) }
                LabeledSlider(
                    "Dimensione",
                    "${size.roundToInt()} dp",
                    value = size,
                    range = PhoneJoystick.MIN_SIZE_DP.toFloat()..PhoneJoystick.MAX_SIZE_DP.toFloat(),
                    onChange = { size = it },
                    onDone = { PhoneJoystick.chooseSize(size.roundToInt()) },
                )
                var sens by remember { mutableFloatStateOf(PhoneJoystick.sensitivity) }
                LabeledSlider(
                    "Sensibilità",
                    "×" + "%.1f".format(sens),
                    value = sens,
                    range = PhoneJoystick.MIN_SENSITIVITY..PhoneJoystick.MAX_SENSITIVITY,
                    onChange = { sens = it },
                    onDone = { PhoneJoystick.chooseSensitivity(sens) },
                )
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
}

/** Scelte a griglia (una sola selezionata). */
@Composable
private fun Grid(labels: List<String>, selected: Int, columns: Int = 2, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.indices.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { i ->
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .background(if (i == selected) On else Cell)
                            .clickable { onPick(i) }
                            .padding(vertical = 11.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(labels[i], color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2)
                    }
                }
                // Riga incompleta: celle vuote per tenere la stessa larghezza.
                repeat(columns - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Cell).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row {
            Text(title, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(valueLabel, color = Dim, fontSize = 13.sp)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onDone,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Color(0xFF6EA8FE), activeTrackColor = Color(0xFF3D7BE0)),
        )
    }
}
