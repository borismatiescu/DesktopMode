package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.ui.theme.Fdc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Colori dei kart: il primo è l'accento (il giocatore), gli altri restano distinti da lui. */
private fun kartColors(accent: Color): List<Color> {
    val others = listOf(
        Color(0xFFFB923C), Color(0xFFF472B6), Color(0xFF4ADE80), Color(0xFFFACC15), Color(0xFFA78BFA), Color(0xFF2DD4BF),
    ).filter { it.toArgb() != accent.toArgb() }
    return listOf(accent) + others.take(3)
}

// ------------------------------------------------------------------ Finestra sul monitor

@Composable
fun KartApp(window: InternalWindow, controller: PresentationController) {
    val game = window.state as KartGame
    SideEffect { window.title = "Curva" }

    // Pausa automatica se la finestra è ridotta, coperta o il cursore è sull'altro monitor.
    val visible = controller.isForeground(window)
    LaunchedEffect(visible) { if (!visible) game.pause() }
    DisposableEffect(game) { onDispose { game.pause() } }

    val accent = Fdc.accent
    val colors = remember(accent) { kartColors(accent) }
    val track = game.track
    // Immagine della pista generata in background (rifatta se cambia l'accento: i cordoli lo usano).
    val art by produceState<KartArt?>(null, track, accent.toArgb()) {
        value = track?.let { t -> withContext(Dispatchers.Default) { KartArt.build(t, accent.toArgb()) } }
    }
    val renderer = remember(art) { art?.let { KartRenderer(it) } }
    val measurer = rememberTextMeasurer()

    // Ciclo: a ogni fotogramma finché la finestra è visibile e non si è in pausa.
    val running = game.phase != KartGame.Phase.PAUSED && art != null
    LaunchedEffect(running, visible) {
        if (!running || !visible) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                game.update(dt)
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF07080C))) {
        val unit = minOf(maxHeight.value / 9f, maxWidth.value / 16f)
        val fs = (unit / 3.2f).coerceAtLeast(11f)
        Canvas(Modifier.fillMaxSize()) {
            game.frame // lettura: ridisegna a ogni fotogramma
            val r = game.race ?: return@Canvas
            val rd = renderer ?: return@Canvas
            // Nel menu una sola vista (la gara dimostrativa); in gara lo schermo diviso scelto.
            val n = if (game.phase == KartGame.Phase.MENU) 1 else game.screens.coerceAtMost(r.karts.size)
            val w = size.width
            val h = size.height
            val gap = maxOf(2f, h / 400f)
            val w2 = (w - gap) / 2
            val h2 = (h - gap) / 2
            // 2 = sopra e sotto (larghi: si vede di più la strada); 3 e 4 = quadranti.
            val rects = when (n) {
                1 -> listOf(floatArrayOf(0f, 0f, w, h))
                2 -> listOf(floatArrayOf(0f, 0f, w, h2), floatArrayOf(0f, h2 + gap, w, h2))
                else -> listOf(
                    floatArrayOf(0f, 0f, w2, h2), floatArrayOf(w2 + gap, 0f, w2, h2),
                    floatArrayOf(0f, h2 + gap, w2, h2), floatArrayOf(w2 + gap, h2 + gap, w2, h2),
                )
            }
            rects.forEachIndexed { i, q ->
                if (i < n) {
                    val kart = if (n == 1) game.followed else i
                    rd.drawViewport(
                        this, i, q[0], q[1], q[2], q[3], r, kart, colors, accent, measurer,
                        hud = game.phase != KartGame.Phase.MENU, split = n > 1,
                    )
                } else {
                    // 3 schermi: il quarto riquadro mostra mappa e classifica.
                    rd.drawMapPanel(this, q[0], q[1], q[2], q[3], r, colors, measurer)
                }
            }
        }
        when {
            track == null -> CenterNote("Pista non leggibile: ${game.loadError}", fs)
            art == null -> CenterNote("Preparo la pista…", fs)
            game.phase == KartGame.Phase.MENU -> KartMenu(game, accent, fs)
            game.phase == KartGame.Phase.PAUSED -> KartPause(game, accent, fs)
            game.phase == KartGame.Phase.RESULTS -> KartResults(game, colors, accent, fs)
        }
    }
}

@Composable
private fun CenterNote(text: String, fs: Float) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = Fdc.Text2, fontSize = fs.sp)
    }
}

/** Riquadro di vetro scuro al centro (menu, pausa, classifica). */
@Composable
private fun KartCard(fs: Float, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = (fs * 34).dp)
                .clip(Fdc.R20)
                .background(Color(0xE60E0F14))
                .border(1.dp, Color.White.copy(alpha = 0.12f), Fdc.R20)
                .padding((fs * 1.6f).dp),
            verticalArrangement = Arrangement.spacedBy((fs * 0.7f).dp),
        ) { content() }
    }
}

@Composable
private fun KartButton(label: String, fill: Color?, fs: Float, selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(Fdc.R14)
            .background(fill ?: if (selected) Fdc.Pressed else Fdc.Raised)
            .then(if (selected) Modifier.border(2.dp, Color.White.copy(alpha = 0.8f), Fdc.R14) else Modifier)
            .clickable(onClick = onClick)
            .padding(vertical = (fs * 0.7f).dp, horizontal = (fs * 1.2f).dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = (fs * 1.05f).sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun KartMenu(game: KartGame, accent: Color, fs: Float) {
    KartCard(fs) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size((fs * 0.8f).dp).clip(CircleShape).background(accent))
            Spacer(Modifier.width((fs * 0.6f).dp))
            Text("Curva", color = Fdc.Text, fontSize = (fs * 2.6f).sp, fontWeight = FontWeight.Bold)
        }
        Text("${game.track?.def?.name} · 4 kart", color = Fdc.Text2, fontSize = fs.sp)
        val rows = listOf(
            "Velocità" to KartSettings.SPEEDS[game.speedIdx].first,
            "Derapata" to KartSettings.DRIFTS[game.driftIdx].first,
            "Giri" to "${game.laps}",
            "Robot" to KartSettings.BOTS[game.botsIdx].label,
            "Schermi" to "${game.screens}",
        )
        rows.forEachIndexed { i, (label, value) ->
            val sel = game.menuRow == i
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(Fdc.R10)
                    .background(if (sel) accent.copy(alpha = 0.2f) else Color.Transparent)
                    .padding(horizontal = (fs * 0.6f).dp, vertical = (fs * 0.3f).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, color = Fdc.Text2, fontSize = fs.sp, modifier = Modifier.weight(1f))
                Text("◀", color = Fdc.Text2, fontSize = (fs * 1.1f).sp, modifier = Modifier.clip(Fdc.R6).clickable { game.changeSetting(i, -1) }.padding((fs * 0.4f).dp))
                Text(value, color = Fdc.Text, fontSize = (fs * 1.1f).sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.width((fs * 7).dp))
                Text("▶", color = Fdc.Text2, fontSize = (fs * 1.1f).sp, modifier = Modifier.clip(Fdc.R6).clickable { game.changeSetting(i, 1) }.padding((fs * 0.4f).dp))
            }
        }
        // Per ora i riquadri in più seguono i robot: servono a provare lo schermo diviso.
        if (game.screens > 1) Text("Schermo diviso: i riquadri in più seguono i robot (poi saranno gli amici dal browser).", color = Fdc.Text3, fontSize = (fs * 0.8f).sp)
        KartButton("Inizia gara", Fdc.accentFill, fs, selected = game.menuRow == KartGame.START_ROW, modifier = Modifier.fillMaxWidth()) { game.start() }
        val rec = game.menuRecord()
        if (rec > 0f) Text("Record con queste scelte: ${KartGame.formatTime(rec)}", color = Fdc.Text2, fontSize = (fs * 0.9f).sp)
        Text(
            "Sterzo: levetta, frecce/A-D o telefono · Derapata: A, RB, Spazio (tenuta in curva) · " +
                "Usa l'oggetto: Y, Shift · Freno: LT, ↓ · Retro: X, Q · Pausa: Start, P. L'acceleratore è sempre acceso.\n" +
                "Sulla pista si raccolgono Turbo (più veloce per 2 secondi) e Palla (ferma per mezzo secondo il kart che colpisce).",
            color = Fdc.Text3, fontSize = (fs * 0.8f).sp,
        )
    }
}

@Composable
private fun KartPause(game: KartGame, accent: Color, fs: Float) {
    KartCard(fs) {
        Text("Pausa", color = Fdc.Text, fontSize = (fs * 2.2f).sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy((fs * 0.6f).dp)) {
            KartButton("Riprendi (A)", Fdc.accentFill, fs) { game.resume() }
            KartButton("Ricomincia (X)", null, fs) { game.start() }
            KartButton("Menu (Y)", null, fs) { game.toMenu() }
        }
    }
}

@Composable
private fun KartResults(game: KartGame, colors: List<Color>, accent: Color, fs: Float) {
    KartCard(fs) {
        Text("Arrivo", color = Fdc.Text, fontSize = (fs * 2.2f).sp, fontWeight = FontWeight.Bold)
        game.results.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${r.pos}°", color = Fdc.Text, fontSize = (fs * 1.2f).sp, fontWeight = FontWeight.Bold, modifier = Modifier.width((fs * 2.6f).dp))
                Box(Modifier.size((fs * 0.7f).dp).clip(CircleShape).background(colors[r.kartIndex]))
                Spacer(Modifier.width((fs * 0.6f).dp))
                Text(r.name, color = Fdc.Text, fontSize = (fs * 1.1f).sp, fontWeight = if (r.kartIndex == 0) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
                Text(if (r.time >= 0f) KartGame.formatTime(r.time) else "in gara", color = Fdc.Text2, fontSize = fs.sp, modifier = Modifier.width((fs * 5).dp))
                Text("giro ${KartGame.formatTime(r.bestLap)}", color = Fdc.Text3, fontSize = (fs * 0.85f).sp)
            }
        }
        if (game.newRecord) Text("Nuovo record!", color = accent, fontSize = (fs * 1.2f).sp, fontWeight = FontWeight.Bold)
        else if (game.record > 0f) Text("Record: ${KartGame.formatTime(game.record)}", color = Fdc.Text2, fontSize = fs.sp)
        Row(horizontalArrangement = Arrangement.spacedBy((fs * 0.6f).dp)) {
            KartButton("Rivincita (A)", Fdc.accentFill, fs) { game.start() }
            KartButton("Menu (B)", null, fs) { game.toMenu() }
        }
    }
}

// ------------------------------------------------------------------ Comandi sul telefono (sempre in orizzontale)

/**
 * Al posto del touchpad, a tutto schermo e in orizzontale: a sinistra lo sterzo (zona da trascinare
 * o due frecce, con la sensibilità scelta in ⚙), a destra Usa (oggetto), Derapata, Freno e Retro.
 * L'acceleratore è sempre acceso. Ogni zona segue il proprio dito (si usano insieme).
 */
@Composable
internal fun KartPhoneControls(game: KartGame, onTouchpad: () -> Unit) {
    LandscapeFullscreenEffect()
    var settings by remember { mutableStateOf(false) }
    val accent = Fdc.accent
    // Uscendo dai comandi niente deve restare premuto.
    DisposableEffect(game) {
        onDispose {
            game.phoneSteer = 0f
            game.phoneLeft = false
            game.phoneRight = false
            game.phoneBrake = false
            game.phoneReverse = false
            game.phoneDrift = false
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF07080B)).safeDrawingPadding().padding(10.dp)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val label = when (game.phase) {
                    KartGame.Phase.MENU -> "▶  Inizia"
                    KartGame.Phase.PLAYING -> "❚❚  Pausa"
                    KartGame.Phase.PAUSED -> "▶  Riprendi"
                    KartGame.Phase.RESULTS -> "▶  Rivincita"
                }
                GameSmallButton(label, Modifier.weight(1f)) { game.togglePause() }
                if (game.phase == KartGame.Phase.PAUSED || game.phase == KartGame.Phase.RESULTS) {
                    GameSmallButton("Menu", Modifier.weight(0.7f)) { game.toMenu() }
                }
                Box(Modifier.weight(1.2f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Text(if (game.phase == KartGame.Phase.PLAYING) game.phoneInfo else "Curva", color = Fdc.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                GameSmallButton("⚙", Modifier.weight(0.45f)) { settings = true }
                GameSmallButton("Touchpad", Modifier.weight(0.9f), onClick = onTouchpad)
            }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (game.arrows) {
                    Row(Modifier.weight(1.25f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GamePadButton("◀", accent, Modifier.weight(1f).fillMaxHeight(), 34f, onRelease = { game.phoneLeft = false }) { game.phoneLeft = true }
                        GamePadButton("▶", accent, Modifier.weight(1f).fillMaxHeight(), 34f, onRelease = { game.phoneRight = false }) { game.phoneRight = true }
                    }
                } else {
                    SteerZone(game, accent, Modifier.weight(1.25f).fillMaxHeight())
                }
                Column(Modifier.weight(0.6f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Usa: mostra l'oggetto in mano (spento se non c'è niente).
                    val item = game.heldItem
                    GamePadButton(
                        if (item == KartItem.NONE) "Usa" else "Usa\n${item.label}",
                        if (item == KartItem.NONE) Fdc.Text3 else Color(0xFFFFCF5A),
                        Modifier.weight(1f).fillMaxWidth(),
                        16f,
                    ) { game.phoneUse() }
                    GamePadButton("Derapata", accent, Modifier.weight(1.3f).fillMaxWidth(), 17f, onRelease = { game.phoneDrift = false }) { game.phoneDrift = true }
                }
                Column(Modifier.weight(0.5f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    GamePadButton("Freno", Fdc.Danger, Modifier.weight(1f).fillMaxWidth(), 16f, onRelease = { game.phoneBrake = false }) { game.phoneBrake = true }
                    GamePadButton("Retro", Fdc.Warning, Modifier.weight(1f).fillMaxWidth(), 16f, onRelease = { game.phoneReverse = false }) { game.phoneReverse = true }
                }
            }
        }
        if (settings) KartPadSettings(game, accent) { settings = false }
    }
}

/** Zona da trascinare: lo sterzo è lo spostamento orizzontale dal punto in cui si appoggia il dito. */
@Composable
private fun SteerZone(game: KartGame, accent: Color, modifier: Modifier) {
    var angle by remember { mutableFloatStateOf(0f) }
    val full = with(LocalDensity.current) { 80.dp.toPx() }
    Box(
        modifier
            .clip(Fdc.R20)
            .background(Color(0xFF12141B))
            .border(1.dp, Color.White.copy(alpha = 0.08f), Fdc.R20)
            .pointerInput(game) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val id = down.id
                    val x0 = down.position.x
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == id } ?: break
                        if (!ch.pressed) break
                        // Sensibilità: con 2 basta metà del trascinamento per sterzare tutto.
                        val v = ((ch.position.x - x0) * game.steerSens / full).coerceIn(-1f, 1f)
                        game.phoneSteer = v
                        angle = v * 90f
                        ch.consume()
                    }
                    game.phoneSteer = 0f
                    angle = 0f
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(130.dp)) {
            rotate(angle) {
                drawCircle(accent.copy(alpha = 0.7f), size.minDimension / 2 - 8.dp.toPx(), style = Stroke(12.dp.toPx()))
                drawRoundRect(
                    Color.White,
                    topLeft = Offset(size.width / 2 - 4.dp.toPx(), 0f),
                    size = androidx.compose.ui.geometry.Size(8.dp.toPx(), 22.dp.toPx()),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                )
            }
        }
        Text("trascina per sterzare", color = Fdc.Text3, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }
}

/** ⚙ del telefono: come si sterza e quanto è sensibile (vale solo su questo telefono). */
@Composable
private fun KartPadSettings(game: KartGame, accent: Color, onClose: () -> Unit) {
    Box(
        Modifier.fillMaxSize().clip(Fdc.R20).background(Color(0xF507080B)).clickable(enabled = false) {},
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Comandi (solo su questo telefono)", style = Fdc.Heading)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sterzo", color = Fdc.Text2, fontSize = 14.sp, modifier = Modifier.width(110.dp))
                AppChip("Trascina", selected = !game.arrows) { game.setPhoneArrows(false) }
                AppChip("Due frecce", selected = game.arrows) { game.setPhoneArrows(true) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sensibilità", color = Fdc.Text2, fontSize = 14.sp, modifier = Modifier.width(110.dp))
                Slider(
                    value = game.steerSens,
                    onValueChange = { game.setPhoneSensitivity(it) },
                    valueRange = 0.5f..2f,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
                )
                Text(String.format(java.util.Locale.ITALY, "%.1f", game.steerSens), style = TextStyle(color = Fdc.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.width(48.dp), textAlign = TextAlign.End)
            }
            Spacer(Modifier.weight(1f))
            KartButton("Fatto", Fdc.accentFill, 14f, modifier = Modifier.fillMaxWidth(), onClick = onClose)
        }
    }
}
