package it.brm4t.desktopmode.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.MediaHub
import it.brm4t.desktopmode.desktop.MediaKind
import kotlinx.coroutines.delay

/**
 * Brano/video in corso (PC con KDE Connect, FireBrowser o Lettore): titolo, tempo e barra
 * di avanzamento trascinabile per spostarsi dove si vuole. Niente in corso = niente barra.
 */
@Composable
internal fun MediaProgress(dim: Boolean) {
    val entry = MediaHub.current() ?: return
    val media = entry.now
    val fg = if (dim) Color(0xFF6A6E78) else Color(0xFFD5D8DE)
    val sub = if (dim) Color(0xFF4A4E56) else Color(0xFF8A8F99)
    // Posizione che avanza da sola mentre suona (ridisegno ogni mezzo secondo).
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(media.playing, media.at) {
        now = SystemClock.elapsedRealtime()
        while (media.playing) {
            delay(500)
            now = SystemClock.elapsedRealtime()
        }
    }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val duration = media.durationMs.coerceAtLeast(0)
    val position = if (dragging) dragValue.toLong() else media.positionNow(now)
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (media.kind) {
                    MediaKind.PC -> "🖥"
                    MediaKind.BROWSER -> "🌐"
                    MediaKind.PLAYER -> "▶"
                },
                fontSize = 12.sp,
                color = fg,
            )
            Text(
                media.title,
                color = fg,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 6.dp),
            )
            if (media.subtitle.isNotEmpty()) {
                Text(
                    media.subtitle,
                    color = sub,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp).weight(0.6f, fill = false),
                )
            }
            // Brano precedente/successivo: solo per il player del PC (gli altri saltano di 10 s).
            if (media.tracks) {
                listOf("⏮" to entry.controls::previous, "⏭" to entry.controls::next).forEach { (label, act) ->
                    Text(
                        label,
                        color = fg,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (dim) Color(0xFF0E0F12) else Color(0xFF1C1E24))
                            .clickable { act() }
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                    )
                }
            }
        }
        if (duration > 0) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(32.dp)) {
                Text(formatMs(position), color = sub, fontSize = 11.sp, modifier = Modifier.width(44.dp))
                Slider(
                    value = position.coerceIn(0, duration).toFloat(),
                    onValueChange = {
                        dragging = true
                        dragValue = it
                    },
                    onValueChangeFinished = {
                        if (media.canSeek) entry.controls.seekTo(dragValue.toLong())
                        dragging = false
                    },
                    enabled = media.canSeek,
                    valueRange = 0f..duration.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = if (dim) Color(0xFF6A6E78) else Color.White,
                        activeTrackColor = if (dim) Color(0xFF2A3A55) else Color(0xFF3D7BE0),
                        inactiveTrackColor = if (dim) Color(0xFF16171B) else Color(0xFF2E3138),
                    ),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    formatMs(duration),
                    color = sub,
                    fontSize = 11.sp,
                    modifier = Modifier.width(44.dp).padding(start = 6.dp),
                )
            }
        }
    }
}

/** 83 000 ms → "1:23", oltre l'ora "1:02:03". */
internal fun formatMs(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
