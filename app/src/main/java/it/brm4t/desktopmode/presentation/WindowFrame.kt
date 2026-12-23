package it.brm4t.desktopmode.presentation

import it.brm4t.desktopmode.ui.FdcIcons
import it.brm4t.desktopmode.desktop.DisplaySettings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import it.brm4t.desktopmode.ui.hoverSurface
import it.brm4t.desktopmode.ui.micaBackground
import it.brm4t.desktopmode.ui.theme.Fdc
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp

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
private val MicaActive = Color(0xCC121318)
private val MicaInactive = Color(0xEB121318)
private val BorderActive = Color(0x21FFFFFF)
private val BorderInactive = Color(0x12FFFFFF)
private val TitleInactiveText = Color(0xFF8B909A)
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

    // --- Animazioni brevi (si spengono nelle ⚙) ---
    // Solo graphicsLayer (scala, opacità, spostamento): la GPU sposta l'immagine già disegnata,
    // niente nuova disposizione né ridimensionamento della pagina di GeckoView.
    val animate = DisplaySettings.animations
    // Apertura (0 → 1) e chiusura (1 → 0, poi il controller la toglie).
    val shown = remember(window.id) {
        Animatable(if (animate && !window.appeared) 0f else 1f).also { window.appeared = true }
    }
    LaunchedEffect(window.id, window.closing) {
        if (window.closing) shown.animateTo(0f, tween(110)) else shown.animateTo(1f, tween(170, easing = FastOutSlowInEasing))
    }
    // Riduzione: la finestra scende rimpicciolendosi verso la taskbar, poi esce dallo schermo.
    val minimizing = remember(window.id) { Animatable(if (window.minimized) 1f else 0f) }
    LaunchedEffect(window.minimized) {
        val target = if (window.minimized) 1f else 0f
        if (animate) minimizing.animateTo(target, tween(180, easing = FastOutSlowInEasing)) else minimizing.snapTo(target)
    }
    // Ingrandita, ripristinata o agganciata: un attimo di assestamento (98% → 100%).
    val settle = remember(window.id) { Animatable(1f) }
    var lastLayout by remember(window.id) { mutableStateOf(window.maximized to window.snap) }
    LaunchedEffect(window.maximized, window.snap) {
        val now = window.maximized to window.snap
        if (now != lastLayout) {
            lastLayout = now
            if (animate) {
                settle.snapTo(0.97f)
                settle.animateTo(1f, tween(160, easing = FastOutSlowInEasing))
            }
        }
    }
    // Letto con derivedStateOf: la cornice si ricompone solo quando la finestra esce davvero
    // dallo schermo, non a ogni fotogramma dell'animazione (era quello a renderla scattosa:
    // ogni fotogramma ricomponeva tutta la finestra, browser compreso).
    val hidden by remember(window.id) { derivedStateOf { window.minimized && minimizing.value >= 0.999f } }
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
        hidden -> -100_000f
        maximized -> 0f
        area.width > 0 -> window.x.coerceIn(-w + 120f, (area.width - 120f).coerceAtLeast(0f))
        else -> window.x
    }
    val y = when {
        maximized || hidden -> 0f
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
            // Livello grafico fisso (con le animazioni accese): i valori si leggono solo dentro il
            // blocco, quindi a ogni fotogramma cambia solo il livello, senza ricomporre né
            // ridisegnare il contenuto. Prima il livello si aggiungeva e toglieva a ogni animazione.
            .then(
                if (animate) {
                    Modifier.graphicsLayer {
                        val o = shown.value
                        val m = minimizing.value
                        alpha = o * (1f - m)
                        val s = (0.94f + 0.06f * o) * (1f - 0.75f * m) * settle.value
                        scaleX = s
                        scaleY = s
                        // Riducendo scende verso la taskbar.
                        translationY = m * (area.height - (y + h / 2f)).coerceAtLeast(0f)
                    }
                } else {
                    Modifier
                },
            )
            // A tutto schermo niente ombra/ritaglio: sono livelli grafici in più sopra i video.
            .then(if (maximized) Modifier else Modifier.shadow(if (isActive) 16.dp else 6.dp, shape).clip(shape))
            .background(FrameColor)
            // Bordo chiaro di 1 dp: stacca la finestra dallo sfondo scuro e da quelle sotto (più
            // visibile se attiva). Solo un contorno disegnato, nessun livello in più.
            .then(if (maximized) Modifier else Modifier.border(1.dp, if (isActive) BorderActive else BorderInactive, shape))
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
        // Icona dell'app: si riconosce la finestra a colpo d'occhio (spenta se inattiva).
        val icon = remember(window.appId) { controller.appIcon(window.appId) }
        if (icon != null) {
            Image(
                icon,
                contentDescription = null,
                modifier = Modifier.padding(end = 8.dp).size(16.dp),
                alpha = if (isActive) 1f else 0.55f,
            )
        }
        if (titleContent != null) {
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) { titleContent() }
        } else {
            Text(
                window.title.ifBlank { controller.appLabel(window.appId) },
                color = if (isActive) Color.White else TitleInactiveText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        // Due monitor: sposta la finestra sull'altro schermo (il cursore la segue).
        if (controller.screens.size > 1) TitleButton(FdcIcons.Swap, isActive) { controller.moveToOtherScreen(window) }
        TitleButton(FdcIcons.Minimize, isActive) { controller.minimize(window) }
        TitleButton(if (window.maximized) FdcIcons.Restore else FdcIcons.Maximize, isActive, iconSize = 13.dp) {
            controller.toggleMaximize(window)
        }
        TitleButton(FdcIcons.Close, isActive, close = true) { controller.close(window) }
    }
}

/**
 * Pulsante della barra del titolo: icona vettoriale (prima caratteri Unicode, diversi da telefono
 * a telefono), velo chiaro al passaggio del mouse; il chiudi diventa rosso pieno come in Windows.
 */
@Composable
private fun TitleButton(
    icon: ImageVector,
    isActive: Boolean,
    close: Boolean = false,
    iconSize: Dp = 15.dp,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val tint = when {
        close && hovered -> Color.White
        hovered -> Color.White
        isActive -> Color(0xFFC9CCD3)
        else -> Color(0xFF7D828C)
    }
    Box(
        Modifier
            .width(46.dp)
            .fillMaxHeight()
            .hoverSurface(
                source,
                shape = RectangleShape,
                hover = if (close) Fdc.CloseHover else Fdc.Hover,
                pressed = if (close) Fdc.ClosePressed else Color(0x0AFFFFFF),
            )
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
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
