package it.brm4t.desktopmode.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.res.stringResource
import it.brm4t.desktopmode.R
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.data.AppInfo
import it.brm4t.desktopmode.desktop.CursorController
import java.time.format.DateTimeFormatter

/** UI mostrata sullo schermo esterno. */
@Composable
fun DesktopScreen(
    apps: List<AppInfo>,
    /** App aggiunte al desktop, nell'ordine scelto. */
    pinnedApps: List<AppInfo>,
    cursor: CursorController,
    showCursor: Boolean,
    /** Senza servizio di accessibilità (niente taskbar): mostra orologio e TUTTE le app. */
    fallbackMode: Boolean,
    onLaunch: (AppInfo) -> Unit,
    onAppInfo: (AppInfo) -> Unit,
    onUnpin: (AppInfo) -> Unit,
    onMove: (AppInfo, Int) -> Unit,
    /** Spazio a destra lasciato libero per i widget. */
    iconsEndPadding: Dp = 0.dp,
    /** Widget e selettore widget, disegnati sopra le icone. */
    extraContent: @Composable BoxScope.() -> Unit = {},
) {
    var menuApp by remember { mutableStateOf<AppInfo?>(null) }
    var menuAnchor by remember { mutableStateOf<Offset?>(null) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (fallbackMode) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                TopBar()
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(apps, key = { it.key }) { app ->
                        DesktopAppTile(app, onClick = { onLaunch(app) }, onLongClick = { onAppInfo(app) })
                    }
                }
            }
        } else if (pinnedApps.isEmpty()) {
            Text(
                "Apri il menu app dalla barra in basso e usa il tasto destro su un'app\nper aggiungerla al desktop",
                color = Color(0xFF55595F),
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            // Icone in colonne dall'alto a sinistra, come su un PC.
            LazyHorizontalGrid(
                rows = GridCells.Adaptive(110.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp, top = 16.dp, end = 16.dp + iconsEndPadding, bottom = (TASKBAR_HEIGHT_DP + 16).dp,
                ),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(pinnedApps, key = { it.key }) { app ->
                    var center by remember { mutableStateOf(Offset.Zero) }
                    DesktopAppTile(
                        app = app,
                        modifier = Modifier.width(96.dp).onGloballyPositioned {
                            center = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f)
                        },
                        onClick = { onLaunch(app) },
                        onLongClick = {
                            menuApp = app
                            menuAnchor = center
                        },
                    )
                }
            }
        }

        if (!fallbackMode) extraContent()

        menuApp?.let { app ->
            val index = pinnedApps.indexOf(app)
            ContextMenuLayer(
                anchor = menuAnchor,
                actions = buildList {
                    add(MenuAction("Apri") { onLaunch(app) })
                    if (index > 0) add(MenuAction("Sposta prima") { onMove(app, -1) })
                    if (index in 0 until pinnedApps.lastIndex) add(MenuAction("Sposta dopo") { onMove(app, +1) })
                    add(MenuAction("Rimuovi dal desktop") { onUnpin(app) })
                    add(MenuAction("Info app") { onAppInfo(app) })
                },
                onDismiss = {
                    menuApp = null
                    menuAnchor = null
                },
            )
        }

        // Se il servizio di accessibilità è attivo il cursore è disegnato sopra tutte le finestre.
        if (showCursor) CursorOverlay(cursor)
    }
}

@Composable
private fun TopBar() {
    val now = rememberMinuteClock()
    Row(
        Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.35f))
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.app_name), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        Spacer(Modifier.weight(1f))
        Text(
            now.format(DateTimeFormatter.ofPattern("EEE d MMM  HH:mm")),
            color = Color.White,
            fontSize = 16.sp,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DesktopAppTile(
    app: AppInfo,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (hovered) Color.White.copy(alpha = 0.18f) else Color.Transparent)
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(app.icon, contentDescription = null, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(6.dp))
        Text(
            app.label,
            color = Color.White,
            fontSize = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/** Cursore disegnato nella nostra UI (quando non lo disegna il servizio di accessibilità). */
@Composable
fun CursorOverlay(cursor: CursorController) {
    // Stile, dimensione e colore scelti nell'app Schermi.
    val settings = it.brm4t.desktopmode.desktop.DisplaySettings
    val style = settings.pointerStyle
    val shape = remember(style) { it.brm4t.desktopmode.desktop.PointerShapes.path(style).asComposePath() }
    val size = settings.pointerSize
    val fill = Color(settings.pointerColor)
    val outline = Color(settings.pointerOutline)
    // Posizione della finestra sul display: il cursore è in coordinate display.
    var origin by remember { mutableStateOf(Offset.Zero) }
    // Il Canvas non intercetta input: gli eventi passano alla UI sottostante.
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionOnScreen() }) {
        // Mouse bloccato da un gioco del browser: come sul PC, la freccia sparisce.
        if (cursor.activeLock != null) return@Canvas
        val unit = 1.4.dp.toPx() * size
        val p = cursor.position - origin
        translate(p.x, p.y) {
            drawPointerShape(shape, style, fill, outline, if (cursor.isPressed) unit * 0.85f else unit)
        }
    }
}

/** Disegna la forma del puntatore con la punta in (0, 0); [unit] = pixel per unità della forma. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawPointerShape(
    shape: androidx.compose.ui.graphics.Path,
    style: it.brm4t.desktopmode.desktop.DisplaySettings.PointerStyle,
    fill: Color,
    outline: Color,
    unit: Float,
) {
    scale(unit, pivot = Offset.Zero) {
        // Ombra leggera sotto le frecce: si staccano da qualsiasi sfondo.
        if (style != it.brm4t.desktopmode.desktop.DisplaySettings.PointerStyle.DOT) {
            translate(0.7f, 0.9f) { drawPath(shape, Color.Black.copy(alpha = 0.28f)) }
        }
        drawPath(shape, fill.copy(alpha = it.brm4t.desktopmode.desktop.PointerShapes.fillAlpha(style)))
        drawPath(
            shape,
            outline,
            style = Stroke(width = 1.2f, join = androidx.compose.ui.graphics.StrokeJoin.Round),
        )
    }
}
