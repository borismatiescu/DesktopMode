package it.brm4t.desktopmode.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.data.AppInfo
import it.brm4t.desktopmode.desktop.DesktopNotification
import it.brm4t.desktopmode.desktop.NotificationAction
import it.brm4t.desktopmode.desktop.NotificationControl
import it.brm4t.desktopmode.desktop.NowPlaying
import it.brm4t.desktopmode.ui.theme.Fdc
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val PanelBg = Color(0xF21B1D24)
private val CardBg = Color(0xFF262932)
private val Muted = Color(0xFF8A8F99)
private val AccentBlue: Color get() = Fdc.accent

// ---------------------------------------------------------------- Taskbar

/** Campanella con il numero di notifiche. */
@Composable
fun BellButton(count: Int, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(width = 36.dp, height = 34.dp)
            .hoverClickable(
                shape = RoundedCornerShape(7.dp),
                rest = if (active) AccentBlue.copy(alpha = 0.30f) else Color.Transparent,
                hover = if (active) AccentBlue.copy(alpha = 0.38f) else Fdc.Hover,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        BellIcon(Modifier.size(16.dp))
        if (count > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-2).dp, y = 2.dp)
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFFF6B6B)),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (count > 9) "9+" else "$count", color = Color.White, fontSize = 8.sp, lineHeight = 8.sp)
            }
        }
    }
}

/** Mini lettore nella taskbar: copertina, titolo e controlli. */
@Composable
fun NowPlayingMini(np: NowPlaying, control: NotificationControl?) {
    Row(
        Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .padding(start = 4.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(np, 24.dp)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.widthIn(max = 170.dp)) {
            Text(np.title, color = Color.White, fontSize = 11.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (np.artist.isNotBlank()) {
                Text(np.artist, color = Muted, fontSize = 9.sp, lineHeight = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(2.dp))
        MediaButton(26.dp, onClick = { control?.previous() }) { SkipIcon(forward = false, Modifier.size(11.dp)) }
        MediaButton(26.dp, onClick = { control?.playPause() }) { PlayPauseIcon(np.isPlaying, Modifier.size(12.dp)) }
        MediaButton(26.dp, onClick = { control?.next() }) { SkipIcon(forward = true, Modifier.size(11.dp)) }
    }
}

// ---------------------------------------------------------------- Pannello

/** Pannello laterale con musica e notifiche (si apre dalla campanella). */
@Composable
fun NotificationPanel(
    hasAccess: Boolean,
    notifications: List<DesktopNotification>,
    nowPlaying: NowPlaying?,
    control: NotificationControl?,
    apps: List<AppInfo>,
    onOpen: (DesktopNotification) -> Unit,
    onGrantAccess: () -> Unit,
    modifier: Modifier,
    reply: NotificationReply? = null,
) {
    Column(
        modifier
            .width(380.dp)
            .heightIn(max = 640.dp)
            .glassPanel(RoundedCornerShape(20.dp), PanelBg, elevation = 24.dp)
            // Assorbe i click sul pannello (non devono chiuderlo).
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {})
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!hasAccess) {
            Text("Notifiche e musica", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(
                "Per vedere qui le notifiche del telefono e controllare la musica serve l'\"Accesso alle notifiche\" per Forced Desktop Caster.",
                color = Muted,
                fontSize = 13.sp,
            )
            Text(
                "Concedi accesso (si apre sul telefono)",
                color = AccentBlue,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onGrantAccess)
                    .padding(vertical = 6.dp),
            )
            return@Column
        }

        nowPlaying?.let { NowPlayingCard(it, control) }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Notifiche",
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                modifier = Modifier.weight(1f),
            )
            if (notifications.any { it.clearable }) {
                Text(
                    "Cancella tutte",
                    color = AccentBlue,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { control?.dismissAll() }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }

        if (notifications.isEmpty()) {
            Text("Nessuna notifica", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
        } else {
            LazyColumn(
                Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(notifications, key = { it.key }) { n ->
                    NotificationCard(
                        n = n,
                        app = apps.firstOrNull { it.packageName == n.packageName },
                        onOpen = { onOpen(n) },
                        onDismiss = { control?.dismiss(n.key) },
                        reply = reply,
                    )
                }
            }
        }
    }
}

@Composable
private fun NowPlayingCard(np: NowPlaying, control: NotificationControl?) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(glassColor(CardBg))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(np, 56.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(np.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(np.artist, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                MediaButton(34.dp, onClick = { control?.previous() }) { SkipIcon(false, Modifier.size(14.dp)) }
                MediaButton(38.dp, onClick = { control?.playPause() }, highlighted = true) {
                    PlayPauseIcon(np.isPlaying, Modifier.size(15.dp))
                }
                MediaButton(34.dp, onClick = { control?.next() }) { SkipIcon(true, Modifier.size(14.dp)) }
            }
        }
    }
}

/** Popup di una notifica appena arrivata (sopra le finestre): la ✕ chiude solo il popup. */
@Composable
fun NotificationPopupCard(
    n: DesktopNotification,
    app: AppInfo?,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    reply: NotificationReply?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .width(360.dp)
            .then(
                // Col vetro il popup è un pannello di vetro (la scheda dentro diventa un velo).
                if (LocalGlass.current != null) {
                    Modifier.glassPanel(RoundedCornerShape(12.dp), CardBg)
                } else {
                    Modifier
                        .shadow(16.dp, RoundedCornerShape(12.dp))
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                },
            ),
    ) {
        NotificationCard(n, app, onOpen, onDismiss = onClose, reply = reply, showClose = true)
    }
}

@Composable
private fun NotificationCard(
    n: DesktopNotification,
    app: AppInfo?,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    reply: NotificationReply?,
    showClose: Boolean = n.clearable,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(glassColor(CardBg)),
    ) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(10.dp),
    ) {
        if (app != null) {
            Image(app.icon, contentDescription = null, modifier = Modifier.size(28.dp))
        } else {
            Box(Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF3A3D47)))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    n.appLabel,
                    color = Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(" · ${relativeTime(n.postTime)}", color = Muted, fontSize = 11.sp)
            }
            if (n.title.isNotBlank()) {
                Text(n.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (n.text.isNotBlank()) {
                Text(n.text, color = Color(0xFFCDD1D8), fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        if (showClose) {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                CloseIcon(Modifier.size(9.dp))
            }
        }
    }
    if (reply != null && n.actions.isNotEmpty()) {
        val writing = reply.replyingKey == n.key
        if (writing) {
            // Risposta in corso: il testo arriva dalla tastiera del telefono.
            Text(
                reply.text.ifEmpty { "Scrivi la risposta sul telefono…" },
                color = if (reply.text.isEmpty()) Muted else Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(glassColor(Color(0xFF1B1D24), Color(0x40000000)))
                    .clickable { reply.onEdit() }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 48.dp, end = 10.dp, top = 4.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (writing) {
                ActionChip("Invia", primary = true) { reply.onSend() }
                ActionChip("Annulla") { reply.onCancel() }
            } else {
                n.actions.forEach { a -> ActionChip(a.title) { reply.onAction(n, a) } }
            }
        }
    }
    }
}

/** Stato e comandi della risposta rapida (solo nella Presentazione, dove si scrive dal telefono). */
class NotificationReply(
    val replyingKey: String?,
    val text: String,
    val onAction: (DesktopNotification, NotificationAction) -> Unit,
    val onEdit: () -> Unit,
    val onSend: () -> Unit,
    val onCancel: () -> Unit,
)

@Composable
private fun ActionChip(label: String, primary: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        color = if (primary) Color.White else AccentBlue,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = 140.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (primary) Color(0xFF3D7BE0) else Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

// ---------------------------------------------------------------- Pezzi comuni

@Composable
private fun Artwork(np: NowPlaying, size: Dp) {
    val art = np.art
    if (art != null) {
        Image(
            art,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(RoundedCornerShape(size / 6)),
        )
    } else {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size / 6)).background(Color(0xFF3A3D47)),
            contentAlignment = Alignment.Center,
        ) {
            PlayPauseIcon(isPlaying = false, Modifier.size(size / 3))
        }
    }
}

@Composable
private fun MediaButton(
    size: Dp,
    onClick: () -> Unit,
    highlighted: Boolean = false,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (highlighted) Color.White.copy(alpha = 0.15f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun PlayPauseIcon(isPlaying: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        if (isPlaying) {
            val w = size.width * 0.3f
            drawRect(Color.White, topLeft = Offset(size.width * 0.12f, 0f), size = androidx.compose.ui.geometry.Size(w, size.height))
            drawRect(Color.White, topLeft = Offset(size.width * 0.58f, 0f), size = androidx.compose.ui.geometry.Size(w, size.height))
        } else {
            val p = Path().apply {
                moveTo(size.width * 0.15f, 0f)
                lineTo(size.width, size.height / 2f)
                lineTo(size.width * 0.15f, size.height)
                close()
            }
            drawPath(p, Color.White)
        }
    }
}

@Composable
private fun SkipIcon(forward: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val p = Path().apply {
            if (forward) {
                moveTo(0f, 0f); lineTo(w * 0.8f, h / 2f); lineTo(0f, h); close()
            } else {
                moveTo(w, 0f); lineTo(w * 0.2f, h / 2f); lineTo(w, h); close()
            }
        }
        drawPath(p, Color.White)
        val barX = if (forward) w * 0.82f else 0f
        drawRect(Color.White, topLeft = Offset(barX, 0f), size = androidx.compose.ui.geometry.Size(w * 0.18f, h))
    }
}

@Composable
private fun BellIcon(modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val body = Path().apply {
            moveTo(w * 0.5f, h * 0.05f)
            cubicTo(w * 0.18f, h * 0.05f, w * 0.18f, h * 0.35f, w * 0.18f, h * 0.55f)
            lineTo(w * 0.05f, h * 0.78f)
            lineTo(w * 0.95f, h * 0.78f)
            lineTo(w * 0.82f, h * 0.55f)
            cubicTo(w * 0.82f, h * 0.35f, w * 0.82f, h * 0.05f, w * 0.5f, h * 0.05f)
            close()
        }
        drawPath(body, Color.White)
        drawCircle(Color.White, radius = w * 0.12f, center = Offset(w * 0.5f, h * 0.88f))
    }
}

@Composable
private fun CloseIcon(modifier: Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = 1.6.dp.toPx())
        drawLine(Color(0xFFB0B4BC), Offset.Zero, Offset(size.width, size.height), strokeWidth = s.width)
        drawLine(Color(0xFFB0B4BC), Offset(size.width, 0f), Offset(0f, size.height), strokeWidth = s.width)
    }
}

private fun relativeTime(time: Long): String {
    val minutes = (System.currentTimeMillis() - time) / 60_000
    return when {
        minutes < 1 -> "ora"
        minutes < 60 -> "$minutes min"
        minutes < 24 * 60 -> "${minutes / 60} h"
        else -> Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("d MMM"))
    }
}
