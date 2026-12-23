package it.brm4t.desktopmode.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

data class MenuAction(val label: String, val onClick: () -> Unit)

private val MenuWidth = 220.dp
private val ItemHeight = 40.dp

/**
 * Menu contestuale (tasto destro) disegnato DENTRO la composizione, senza popup:
 * funziona anche nelle finestre overlay del servizio. Un click fuori lo chiude.
 * [anchor] è in coordinate della radice della composizione.
 */
@Composable
fun ContextMenuLayer(anchor: Offset?, actions: List<MenuAction>, onDismiss: () -> Unit) {
    if (anchor == null || actions.isEmpty()) return
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
    ) {
        val density = LocalDensity.current
        // Tiene il menu dentro lo schermo.
        val menuW = with(density) { MenuWidth.toPx() }
        val menuH = with(density) { (ItemHeight * actions.size + 12.dp).toPx() }
        val maxX = constraints.maxWidth - menuW
        val maxY = constraints.maxHeight - menuH
        val x = anchor.x.coerceIn(0f, maxX.coerceAtLeast(0f))
        val y = anchor.y.coerceIn(0f, maxY.coerceAtLeast(0f))
        Column(
            Modifier
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .width(MenuWidth)
                // Vetro: acrilico sul desktop, Mica dentro le finestre, tinta piena col vetro spento.
                .glassPanel(RoundedCornerShape(12.dp), Color(0xF52A2D36), elevation = 12.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(vertical = 6.dp),
        ) {
            actions.forEach { action ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            action.onClick()
                        }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                ) {
                    Text(action.label, color = Color.White, fontSize = 14.sp)
                }
            }
        }
    }
}
