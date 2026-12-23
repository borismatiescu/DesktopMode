package it.brm4t.desktopmode.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.ui.theme.Fdc

/**
 * Risposta al mouse comune a tutto il desktop: un velo chiaro al passaggio del cursore, un po'
 * più forte quando si preme. Prima c'era solo l'increspatura di Material al clic e nessun hover,
 * quindi col mouse non si capiva cosa fosse cliccabile.
 *
 * L'hover arriva dal cursore disegnato da noi (ViewInputBackend manda HOVER_ENTER/MOVE/EXIT).
 */
@Composable
fun Modifier.hoverClickable(
    shape: Shape = Fdc.R6,
    rest: Color = Color.Transparent,
    hover: Color = Fdc.Hover,
    pressed: Color = Fdc.Pressed,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    return hoverSurface(source, shape, rest, hover, pressed)
        .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
}

/**
 * Solo il fondo che cambia con hover e pressione, per chi ha già il suo gestore di clic
 * (passandogli lo stesso [source]).
 */
@Composable
fun Modifier.hoverSurface(
    source: MutableInteractionSource,
    shape: Shape = Fdc.R6,
    rest: Color = Color.Transparent,
    hover: Color = Fdc.Hover,
    pressed: Color = Fdc.Pressed,
): Modifier {
    val isHovered by source.collectIsHoveredAsState()
    val isPressed by source.collectIsPressedAsState()
    val target = when {
        isPressed -> pressed
        isHovered -> hover
        else -> rest
    }
    // Dissolvenza brevissima: solo il colore del fondo, nessun costo di disposizione.
    val color by animateColorAsState(target, if (DisplaySettings.animations) tween(90) else snap(), label = "hover")
    return hoverable(source).clip(shape).background(color)
}
