package it.brm4t.desktopmode.ui

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.os.Build
import android.os.Bundle
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import it.brm4t.desktopmode.ui.theme.Fdc
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

/** Un tipo di widget installato, per il selettore. */
data class WidgetProvider(
    val info: AppWidgetProviderInfo,
    val label: String,
    val appLabel: String,
    val icon: ImageBitmap?,
)

private val WidgetCard = Color(0xFF15171C)
private val WidgetVeil = Color(0xB3121318)
private val Muted = Color(0xFF8A8F99)

/** Dimensione del widget in dp, dalle dimensioni minime dichiarate dal widget (in px). */
fun widgetSizeDp(info: AppWidgetProviderInfo, density: Float): Pair<Dp, Dp> {
    var w = info.minWidth / density
    var h = info.minHeight / density
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        // Se il widget indica quante "celle" vorrebbe occupare, gli diamo quello spazio.
        if (info.targetCellWidth > 0) w = maxOf(w, info.targetCellWidth * 90f)
        if (info.targetCellHeight > 0) h = maxOf(h, info.targetCellHeight * 90f)
    }
    return w.coerceIn(220f, 480f).dp to h.coerceIn(90f, 420f).dp
}

/** Colonna dei widget a destra del desktop, con pulsante "+ Widget". */
@Composable
fun WidgetColumn(
    widgetIds: List<Int>,
    host: AppWidgetHost,
    manager: AppWidgetManager,
    onAddClick: () -> Unit,
    onRemove: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    modifier: Modifier,
    /** Nasconde la colonna (resta un tasto per farla ricomparire). */
    onHide: (() -> Unit)? = null,
) {
    val density = LocalDensity.current.density
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(top = 16.dp, end = 16.dp, bottom = (TASKBAR_HEIGHT_DP + 16).dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onHide != null) PillButton("Nascondi", FdcIcons.Forward, onHide)
            PillButton("Widget", FdcIcons.Plus, onAddClick)
        }
        widgetIds.forEachIndexed { index, id ->
            key(id) {
                val info = remember(id) { manager.getAppWidgetInfo(id) }
                val (w, h) = if (info != null) widgetSizeDp(info, density) else 220.dp to 60.dp
                val cardShape = RoundedCornerShape(14.dp)
                Column(
                    Modifier
                        .width(w)
                        .clip(cardShape)
                        // Col vetro: lo sfondo del desktop sfocato sotto un velo (come le barre del
                        // titolo); prima era un grigio pieno, l'unica superficie del desktop senza vetro.
                        .micaBackground(WidgetCard, WidgetVeil)
                        .border(1.dp, Fdc.Line, cardShape),
                ) {
                    WidgetHeader(
                        title = info?.loadLabel(LocalContextPackageManager())?.toString() ?: "Widget non disponibile",
                        canMoveUp = index > 0,
                        canMoveDown = index < widgetIds.lastIndex,
                        onUp = { onMove(id, -1) },
                        onDown = { onMove(id, +1) },
                        onRemove = { onRemove(id) },
                    )
                    if (info != null) {
                        AndroidView(
                            factory = { ctx ->
                                host.createView(ctx, id, info).apply {
                                    setPadding(0, 0, 0, 0)
                                    @Suppress("DEPRECATION")
                                    updateAppWidgetSize(
                                        Bundle(),
                                        w.value.toInt(), h.value.toInt(), w.value.toInt(), h.value.toInt(),
                                    )
                                }
                            },
                            modifier = Modifier.width(w).heightIn(min = h, max = h),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalContextPackageManager() =
    androidx.compose.ui.platform.LocalContext.current.packageManager

@Composable
private fun WidgetHeader(
    title: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 4.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = Muted,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (canMoveUp) HeaderButton(FdcIcons.ChevronUp, onUp)
        if (canMoveDown) HeaderButton(FdcIcons.ChevronDown, onDown)
        HeaderButton(FdcIcons.Close, onRemove)
    }
}

@Composable
private fun HeaderButton(icon: ImageVector, onClick: () -> Unit, size: Dp = 24.dp) {
    Box(
        Modifier
            .size(size)
            .hoverClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Fdc.Text2, modifier = Modifier.size(size * 0.55f))
    }
}

/** Pulsante a pillola con icona (Nascondi, + Widget). */
@Composable
private fun PillButton(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier
            .hoverClickable(shape = RoundedCornerShape(8.dp), rest = Color(0x33000000), hover = Color(0x4D000000), onClick = onClick)
            .border(1.dp, Fdc.Line, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Fdc.Text2, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Fdc.Text, fontSize = 12.sp)
    }
}

/** Elenco dei widget installati, per sceglierne uno da aggiungere. */
@Composable
fun WidgetPicker(
    providers: List<WidgetProvider>?,
    onPick: (WidgetProvider) -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(520.dp)
                .heightIn(max = 460.dp)
                .glassPanel(RoundedCornerShape(14.dp), Color(0xF21B1D24), elevation = 24.dp)
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {})
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Aggiungi un widget",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    modifier = Modifier.weight(1f),
                )
                HeaderButton(FdcIcons.Close, onDismiss, size = 30.dp)
            }
            Spacer(Modifier.size(10.dp))
            when {
                providers == null -> Text("Caricamento…", color = Muted, fontSize = 13.sp)
                providers.isEmpty() -> Text("Nessun widget installato", color = Muted, fontSize = 13.sp)
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(providers, key = { it.info.provider.flattenToString() }) { p ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .hoverClickable(shape = RoundedCornerShape(8.dp)) { onPick(p) }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (p.icon != null) {
                                Image(p.icon, contentDescription = null, modifier = Modifier.size(32.dp))
                            } else {
                                Box(Modifier.size(32.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.label, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(p.appLabel, color = Muted, fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}
