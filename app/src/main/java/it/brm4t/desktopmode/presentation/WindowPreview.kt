package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.OpenWindow

/**
 * Anteprima di una finestra interna nella taskbar (cursore fermo sul suo pulsante):
 * icona, titolo e ✕ per chiudere la finestra.
 */
@Composable
fun WindowPreviewCard(controller: PresentationController, entry: OpenWindow, onClosed: () -> Unit) {
    val window = controller.windows.firstOrNull { it.id.toString() == entry.title } ?: return
    val app = controller.taskbarApps.firstOrNull { it.packageName == entry.packageName }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            app?.let { Image(it.icon, contentDescription = null, modifier = Modifier.size(18.dp)) }
            Text(
                window.title.ifBlank { app?.label ?: "" },
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                "✕",
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFB3261E))
                    .clickable {
                        controller.close(window)
                        onClosed()
                    }
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        if (window.minimized) Text("Ridotta a icona", color = Color(0xFF8A8F99), fontSize = 11.sp)
    }
}
