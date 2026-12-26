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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import it.brm4t.desktopmode.desktop.MediaKind
import it.brm4t.desktopmode.kde.KdeConnect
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
    // Schermata visibile (non in background né a schermo spento): solo allora il tempo avanza.
    @Suppress("DEPRECATION")
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    var started by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            started = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Posizione che avanza da sola mentre suona (ridisegno ogni mezzo secondo).
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(media.playing, media.at, started) {
        now = SystemClock.elapsedRealtime()
        while (media.playing && started) {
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
            // Icone disegnate (FdcIcons): le emoji cambiavano aspetto col font del telefono.
            Icon(
                when (media.kind) {
                    MediaKind.PC -> FdcIcons.Monitor
                    MediaKind.BROWSER -> FdcIcons.Globe
                    MediaKind.PLAYER -> FdcIcons.Play
                },
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp),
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
            // Più player aperti sul PC (es. VLC e il browser): si passa da uno all'altro.
            if (media.kind == MediaKind.PC && KdeConnect.pcPlayerCount > 1) {
                Icon(
                    FdcIcons.Swap,
                    contentDescription = "Cambia player",
                    tint = fg,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (dim) phoneColor(Color(0xFF0E0F12), PhoneLockGlass) else phoneColor(Color(0xFF1C1E24)))
                        .clickable { KdeConnect.nextPcPlayer() }
                        .padding(horizontal = 10.dp, vertical = 2.dp)
                        .size(15.dp),
                )
            }
            // Brano precedente/successivo: solo per il player del PC (gli altri saltano di 10 s).
            if (media.tracks) {
                listOf(
                    Triple(FdcIcons.Previous, "Precedente", entry.controls::previous),
                    Triple(FdcIcons.Next, "Successivo", entry.controls::next),
                ).forEach { (icon, label, act) ->
                    Icon(
                        icon,
                        contentDescription = label,
                        tint = fg,
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (dim) phoneColor(Color(0xFF0E0F12), PhoneLockGlass) else phoneColor(Color(0xFF1C1E24)))
                            .clickable { act() }
                            .padding(horizontal = 10.dp, vertical = 2.dp)
                            .size(15.dp),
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
                        activeTrackColor = if (dim) Color(0xFF2A3A55) else it.brm4t.desktopmode.ui.theme.Fdc.accentFill,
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
