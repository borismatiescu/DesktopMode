package it.brm4t.desktopmode.presentation

import it.brm4t.desktopmode.ui.LocalGlass
import it.brm4t.desktopmode.ui.glassColor
import it.brm4t.desktopmode.ui.glassPanel

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Posizioni "agganciate" di una finestra, come in Windows: metà schermo, un quarto o tutto schermo.
 * Si ottengono trascinando la barra del titolo su un bordo o con Win + frecce (o Ctrl + Alt + frecce).
 */
enum class SnapZone {
    MAXIMIZE, LEFT, RIGHT, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT;

    val isLeft: Boolean get() = this == LEFT || this == TOP_LEFT || this == BOTTOM_LEFT
    val isRight: Boolean get() = this == RIGHT || this == TOP_RIGHT || this == BOTTOM_RIGHT

    /** Riquadro (pixel dell'area della plancia) occupato dalla finestra in questa posizione. */
    fun bounds(area: IntSize): Rect {
        val w = area.width.toFloat()
        val h = area.height.toFloat()
        return when (this) {
            MAXIMIZE -> Rect(0f, 0f, w, h)
            LEFT -> Rect(0f, 0f, w / 2f, h)
            RIGHT -> Rect(w / 2f, 0f, w, h)
            TOP_LEFT -> Rect(0f, 0f, w / 2f, h / 2f)
            TOP_RIGHT -> Rect(w / 2f, 0f, w, h / 2f)
            BOTTOM_LEFT -> Rect(0f, h / 2f, w / 2f, h)
            BOTTOM_RIGHT -> Rect(w / 2f, h / 2f, w, h)
        }
    }

    companion object {
        /** Distanza dal bordo (pixel del monitor) entro cui il trascinamento aggancia. */
        private const val EDGE_PX = 10f

        /** Fascia alta/bassa dei bordi laterali che aggancia a un quarto invece che a metà. */
        private const val CORNER_FRACTION = 0.22f

        /** Posizione suggerita per il puntatore in [p] (coordinate dell'area) mentre si trascina. */
        fun at(p: Offset, area: IntSize): SnapZone? {
            if (area.width <= 0 || area.height <= 0) return null
            val corner = area.height * CORNER_FRACTION
            fun side(top: SnapZone, middle: SnapZone, bottom: SnapZone) = when {
                p.y < corner -> top
                p.y > area.height - corner -> bottom
                else -> middle
            }
            return when {
                p.x <= EDGE_PX -> side(TOP_LEFT, LEFT, BOTTOM_LEFT)
                p.x >= area.width - 1 - EDGE_PX -> side(TOP_RIGHT, RIGHT, BOTTOM_RIGHT)
                p.y <= EDGE_PX -> MAXIMIZE
                else -> null
            }
        }
    }
}

/** Riquadro semitrasparente dove andrà la finestra lasciandola (sotto la finestra trascinata). */
@Composable
fun SnapPreview(zone: SnapZone, area: IntSize) {
    val b = zone.bounds(area)
    val density = LocalDensity.current
    val pad = 8f
    // Compare in dissolvenza (120 ms) invece che di colpo; ricomincia cambiando zona.
    val appear = rememberAppear(zone, 120)
    Box(
        Modifier
            .offset { IntOffset((b.left + pad).roundToInt(), (b.top + pad).roundToInt()) }
            .graphicsLayer { alpha = appear.value }
            .size(with(density) { (b.width - pad * 2).toDp() }, with(density) { (b.height - pad * 2).toDp() })
            .clip(RoundedCornerShape(12.dp))
            .background(it.brm4t.desktopmode.ui.theme.Fdc.accent.copy(alpha = 0.18f))
            .border(2.dp, it.brm4t.desktopmode.ui.theme.Fdc.accent.copy(alpha = 0.65f), RoundedCornerShape(12.dp)),
    )
}

/** Valore che va da 0 a 1 in [millis] alla comparsa (o subito 1 con le animazioni spente). */
@Composable
private fun rememberAppear(key: Any, millis: Int): androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D> {
    val on = it.brm4t.desktopmode.desktop.DisplaySettings.animations
    val a = remember(key) { androidx.compose.animation.core.Animatable(if (on) 0f else 1f) }
    LaunchedEffect(key) { a.animateTo(1f, androidx.compose.animation.core.tween<Float>(millis)) }
    return a
}

/** Titolo da mostrare per una finestra (per FireBrowser la scheda attiva). */
fun PresentationController.windowTitle(w: InternalWindow): String =
    (w.state as? FireState)?.active?.title?.takeIf { it.isNotBlank() }
        ?: w.title.ifBlank { appLabel(w.appId) }

/**
 * Selettore Alt+Tab: le finestre aperte (la prima è quella in uso), quella scelta è evidenziata.
 * Si sceglie con Tab / frecce tenendo Alt, oppure con un clic.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WindowSwitcher(controller: PresentationController) {
    val list = controller.switcherWindows ?: return
    val multi = controller.screens.size > 1
    // Col vetro lo sfondo si scurisce meno: il pannello di vetro si stacca già da solo.
    val glass = LocalGlass.current != null
    val appear = rememberAppear(Unit, 110)
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = appear.value }.background(Color(if (glass) 0x40000000 else 0x66000000)),
        contentAlignment = Alignment.Center,
    ) {
        FlowRow(
            Modifier
                .widthIn(max = 1100.dp)
                .glassPanel(RoundedCornerShape(16.dp), Color(0xF0202228), elevation = 24.dp)
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            maxItemsInEachRow = 6,
        ) {
            list.forEachIndexed { i, w ->
                val selected = i == controller.switcherIndex
                val app = controller.taskbarApps.firstOrNull { it.packageName == INTERNAL_PREFIX + w.appId }
                Column(
                    Modifier
                        .width(150.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            when {
                                selected && glass -> it.brm4t.desktopmode.ui.theme.Fdc.accent.copy(alpha = 0.26f)
                                selected -> it.brm4t.desktopmode.ui.theme.Fdc.accentFill.copy(alpha = 0.7f)
                                else -> glassColor(Color(0xFF2A2D35))
                            },
                        )
                        .border(2.dp, if (selected) it.brm4t.desktopmode.ui.theme.Fdc.accent else Color.Transparent, RoundedCornerShape(12.dp))
                        .clickable { controller.commitSwitcher(i) }
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (app != null) {
                        Image(app.icon, contentDescription = null, modifier = Modifier.size(48.dp))
                    } else {
                        Box(Modifier.size(48.dp))
                    }
                    Text(
                        controller.windowTitle(w),
                        color = Color.White,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.height(32.dp),
                    )
                    val notes = buildList {
                        if (multi) add("Schermo ${controller.screenNumber(controller.screenOf(w))}")
                        if (w.minimized) add("ridotta")
                    }
                    if (notes.isNotEmpty()) {
                        Text(notes.joinToString(" · "), color = Color(0xFF8A8F99), fontSize = 10.sp)
                    }
                }
            }
        }
    }
}
