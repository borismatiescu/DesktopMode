package it.brm4t.desktopmode.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import it.brm4t.desktopmode.desktop.AudioOutput
import it.brm4t.desktopmode.kde.KdeConnect
import kotlin.math.roundToInt

private val DialogBg = Color(0xFF1B1D22)
private val RowBg = Color(0xFF24262D)
private val Muted = Color(0xFF9AA0AA)

/** Durante il trascinamento al PC si manda al massimo un volume ogni tanto (il PC risponde a ognuno). */
private const val SEND_EVERY_MS = 80L

/**
 * Uscite audio del PC collegato con KDE Connect (tasto 🎧 della barra multimediale):
 * per ognuna volume e muto; un tocco sul nome sposta l'audio del PC su quell'uscita.
 * In fondo il selettore di Android per le uscite del telefono.
 */
@Composable
internal fun PcAudioDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Aperta la finestra: elenco fresco (cuffie collegate al PC nel frattempo...).
    LaunchedEffect(Unit) { KdeConnect.refreshPcSinks() }
    val pc = KdeConnect.connected
    LaunchedEffect(pc) { if (pc == null) onDismiss() }
    Dialog(onDismissRequest = onDismiss) {
        DialogGlass()
        Column(
            Modifier.fillMaxWidth().phoneDialogSurface(RoundedCornerShape(18.dp), DialogBg)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Audio di ${pc?.name ?: "PC"}", color = Color.White, fontSize = 17.sp)
            val sinks = KdeConnect.pcSinks
            if (sinks.isEmpty()) {
                Text("Il PC non ha mandato le sue uscite audio.", color = Muted, fontSize = 13.sp)
            }
            sinks.forEach { s -> SinkRow(s) }
            // Uscite del telefono (altoparlante, cuffie, monitor): il selettore di Android.
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(phoneColor(RowBg))
                    .clickable {
                        onDismiss()
                        AudioOutput.showPicker(context)
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(FdcIcons.Headphones, contentDescription = null, tint = Muted, modifier = Modifier.size(18.dp))
                Text("Uscite del telefono", color = Color.White, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun SinkRow(s: KdeConnect.PcSink) {
    // Valore mostrato mentre si trascina (il PC conferma con un attimo di ritardo).
    var dragging by remember { mutableStateOf<Float?>(null) }
    var lastSent by remember { mutableStateOf(0L) }
    val level = dragging ?: s.level
    val bg = if (s.isDefault) phoneColor(Color(0xFF26446E), PhoneGlassAccent) else phoneColor(RowBg)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg)
            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Tocco sul nome: l'audio del PC passa su questa uscita.
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = !s.isDefault) { KdeConnect.setPcDefaultSink(s.name) }
                    .padding(vertical = 4.dp),
            ) {
                Text(s.description, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (s.isDefault) "In uso" else "Tocca per usarla",
                    color = Muted,
                    fontSize = 11.sp,
                )
            }
            Text(
                if (s.muted) "Muto" else "${(level * 100).roundToInt()}%",
                color = Muted,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            // Muto dell'uscita (il volume resta quello di prima).
            Box(
                Modifier.size(36.dp).clip(CircleShape).clickable { KdeConnect.setPcSinkMuted(s.name, !s.muted) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (s.muted) FdcIcons.Mute else FdcIcons.VolumeUp,
                    contentDescription = if (s.muted) "Togli il muto" else "Muto",
                    tint = if (s.muted) Color(0xFFE57373) else Color.White,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        Slider(
            value = level,
            onValueChange = { v ->
                dragging = v
                val now = SystemClock.elapsedRealtime()
                if (now - lastSent >= SEND_EVERY_MS) {
                    lastSent = now
                    KdeConnect.setPcSinkVolume(s.name, v)
                }
            },
            onValueChangeFinished = {
                dragging?.let { KdeConnect.setPcSinkVolume(s.name, it) }
                dragging = null
            },
            colors = SliderDefaults.colors(
                thumbColor = it.brm4t.desktopmode.ui.theme.Fdc.accent,
                activeTrackColor = it.brm4t.desktopmode.ui.theme.Fdc.accentFill,
                inactiveTrackColor = Color(0x33FFFFFF),
            ),
        )
    }
}
