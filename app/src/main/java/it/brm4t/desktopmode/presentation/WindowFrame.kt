package it.brm4t.desktopmode.presentation

import it.brm4t.desktopmode.ui.micaBackground

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private val FrameColor = Color(0xFF202228)
private val TitleColor = Color(0xFF2A2D35)
private val TitleActive = Color(0xFF33373F)
private val MicaActive = Color(0xA616181E)
private val MicaInactive = Color(0xD616181E)
private const val MIN_W = 360f
private const val MIN_H = 240f

/**
 * Cornice di una finestra interna:
 * - barra del titolo trascinabile (doppio click = ingrandisci/ripristina)
 * - pulsanti riduci / ingrandisci / chiudi
 * - angolo in basso a destra per ridimensionare
 */
@Composable
fun WindowFrame(
    window: InternalWindow,
    isActive: Boolean,
    area: IntSize,
    controller: PresentationController,
    /** Contenuto della barra del titolo al posto del titolo (es. le schede del browser). */
    titleContent: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    // Schermo intero chiesto dalla pagina: come ingrandita, ma senza barra del titolo.
    val immersive = window.immersive
    val maximized = window.maximized || immersive
    // Ridotta: resta in memoria (non perde la pagina) ma fuori dallo schermo.
    val w = when {
        maximized -> area.width.toFloat()
        area.width > 0 -> window.width.coerceIn(MIN_W, area.width.toFloat().coerceAtLeast(MIN_W))
        else -> window.width
    }
    val h = when {
        maximized -> area.height.toFloat()
        area.height > 0 -> window.height.coerceIn(MIN_H, area.height.toFloat().coerceAtLeast(MIN_H))
        else -> window.height
    }
    val x = when {
        window.minimized -> -100_000f
        maximized -> 0f
        area.width > 0 -> window.x.coerceIn(-w + 120f, (area.width - 120f).coerceAtLeast(0f))
        else -> window.x
    }
    val y = when {
        maximized || window.minimized -> 0f
        area.height > 0 -> window.y.coerceIn(0f, (area.height - 32f).coerceAtLeast(0f))
        else -> window.y
    }
    val shape = RoundedCornerShape(if (maximized) 0.dp else 10.dp)
    // Riquadro disegnato ora: serve al trascinamento per sapere dove sta il puntatore.
    val frame = rememberUpdatedState(Rect(x, y, x + w, y + h))

    Box(
        Modifier
            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
            .size(with(density) { w.toDp() }, with(density) { h.toDp() })
            // A tutto schermo niente ombra/ritaglio: sono livelli grafici in più sopra i video.
            .then(if (maximized) Modifier else Modifier.shadow(if (isActive) 16.dp else 6.dp, shape).clip(shape))
            .background(FrameColor)
            // Qualsiasi click nella finestra la porta in primo piano.
            .pointerInput(window.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    controller.focus(window)
                }
            },
    ) {
        Column(Modifier.fillMaxSize()) {
            if (!immersive) TitleBar(window, isActive, area, controller, frame, titleContent)
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
        if (!maximized) {
            ResizeHandle(
                modifier = Modifier.align(Alignment.BottomEnd),
                onDrag = { d ->
                    // Ridimensionata a mano: non è più agganciata.
                    window.snap = null
                    window.restoreBounds = null
                    window.width = (window.width + d.x).coerceIn(MIN_W, area.width.toFloat())
                    window.height = (window.height + d.y).coerceIn(MIN_H, area.height.toFloat())
                },
            )
        }
    }
}

@Composable
private fun TitleBar(
    window: InternalWindow,
    isActive: Boolean,
    area: IntSize,
    controller: PresentationController,
    frame: State<Rect>,
    titleContent: (@Composable () -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(34.dp)
            // Mica col vetro acceso: lo sfondo del desktop sfocato sotto un velo (più coprente se inattiva).
            .micaBackground(
                fallback = if (isActive) TitleActive else TitleColor,
                veil = if (isActive) MicaActive else MicaInactive,
            )
            .pointerInput(window.id) {
                detectTapGestures(onDoubleTap = { controller.toggleMaximize(window) })
            }
            .pointerInput(window.id, area) {
                // Con due monitor: trascinando oltre il bordo la finestra passa sull'altro schermo.
                // Su un bordo dello schermo invece si aggancia (metà, quarto, tutto schermo).
                detectDragGestures(
                    onDragStart = { start -> controller.beginWindowDrag(window, frame.value.topLeft + start, frame.value) },
                    onDragEnd = { controller.endWindowDrag(window, cancelled = false) },
                    onDragCancel = { controller.endWindowDrag(window, cancelled = true) },
                ) { change, drag ->
                    change.consume()
                    if (window.maximized) return@detectDragGestures
                    window.x = (window.x + drag.x).coerceIn(-window.width + 120f, area.width - 120f)
                    window.y = (window.y + drag.y).coerceIn(0f, (area.height - 32f).coerceAtLeast(0f))
                    controller.dragWindowAt(window, frame.value.topLeft + change.position)
                }
            }
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (titleContent != null) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) { titleContent() }
        } else {
            Text(
                window.title.ifBlank { controller.appLabel(window.appId) },
                color = if (isActive) Color.White else Color(0xFFB0B4BC),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        // Due monitor: sposta la finestra sull'altro schermo (il cursore la segue).
        if (controller.screens.size > 1) TitleButton("⇄") { controller.moveToOtherScreen(window) }
        TitleButton("—") { controller.minimize(window) }
        TitleButton(if (window.maximized) "❐" else "□") { controller.toggleMaximize(window) }
        TitleButton("✕", color = Color(0xFFFF8A8E)) { controller.close(window) }
    }
}

@Composable
private fun TitleButton(label: String, color: Color = Color(0xFFD5D8DE), onClick: () -> Unit) {
    Box(
        Modifier
            .width(42.dp)
            .fillMaxHeight()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = color, fontSize = 13.sp)
    }
}

@Composable
private fun ResizeHandle(modifier: Modifier, onDrag: (Offset) -> Unit) {
    Box(
        modifier
            .size(22.dp)
            .pointerInput(Unit) {
                detectDragGestures { change, drag ->
                    change.consume()
                    onDrag(drag)
                }
            },
    ) {
        Canvas(Modifier.size(22.dp).padding(5.dp)) {
            val c = Color(0x99FFFFFF)
            val s = size.width
            drawLine(c, Offset(s, s * 0.2f), Offset(s * 0.2f, s), strokeWidth = 1.5.dp.toPx())
            drawLine(c, Offset(s, s * 0.6f), Offset(s * 0.6f, s), strokeWidth = 1.5.dp.toPx())
        }
    }
}
