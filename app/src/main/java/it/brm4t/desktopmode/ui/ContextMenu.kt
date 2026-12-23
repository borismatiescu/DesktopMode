package it.brm4t.desktopmode.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.ui.theme.Fdc
import kotlin.math.roundToInt

/**
 * Voce di un menu contestuale: [icon] facoltativa, [separatorBefore] = riga sottile sopra (per
 * raggruppare), [danger] = azione distruttiva (in rosso: Elimina, Chiudi).
 */
data class MenuAction(
    val label: String,
    val icon: ImageVector? = null,
    val separatorBefore: Boolean = false,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

private val MenuWidth = 240.dp
private val ItemHeight = 34.dp
private val SeparatorHeight = 9.dp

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
        val separators = actions.drop(1).count { it.separatorBefore }
        val menuW = with(density) { MenuWidth.toPx() }
        val menuH = with(density) { (ItemHeight * actions.size + SeparatorHeight * separators + 8.dp).toPx() }
        val maxX = constraints.maxWidth - menuW
        val maxY = constraints.maxHeight - menuH
        val x = anchor.x.coerceIn(0f, maxX.coerceAtLeast(0f))
        val y = anchor.y.coerceIn(0f, maxY.coerceAtLeast(0f))
        // Comparsa: dissolvenza e un filo di ingrandimento dall'angolo del cursore (120 ms, solo
        // graphicsLayer: niente nuova disposizione).
        val appear = remember(anchor) { Animatable(if (DisplaySettings.animations) 0f else 1f) }
        LaunchedEffect(anchor) { appear.animateTo(1f, tween(120)) }
        val withIcons = actions.any { it.icon != null }
        Column(
            Modifier
                .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                .graphicsLayer {
                    alpha = appear.value
                    val s = 0.96f + 0.04f * appear.value
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(if (x < anchor.x) 1f else 0f, if (y < anchor.y) 1f else 0f)
                }
                .width(MenuWidth)
                // Vetro: acrilico sul desktop, Mica dentro le finestre, tinta piena col vetro spento.
                .glassPanel(RoundedCornerShape(10.dp), Color(0xF52A2D36), elevation = 12.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(4.dp),
        ) {
            actions.forEachIndexed { i, action ->
                if (i > 0 && action.separatorBefore) {
                    Box(
                        Modifier.fillMaxWidth().height(SeparatorHeight).padding(horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Fdc.Line))
                    }
                }
                val color = if (action.danger) Fdc.Danger else Fdc.Text
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(ItemHeight)
                        .hoverClickable {
                            onDismiss()
                            action.onClick()
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (withIcons) {
                        if (action.icon != null) {
                            Icon(
                                action.icon,
                                contentDescription = null,
                                tint = if (action.danger) Fdc.Danger else Fdc.Text2,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Spacer(Modifier.width(if (action.icon != null) 10.dp else 26.dp))
                    }
                    Text(action.label, color = color, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }
}
