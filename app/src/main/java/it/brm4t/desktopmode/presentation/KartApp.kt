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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.drawText
import kotlin.math.PI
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
internal fun kartColors(accent: Color): List<Color> {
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

    // Suoni: generati e caricati una volta, rilasciati quando la finestra si chiude (o il monitor si scollega).
    val context = androidx.compose.ui.platform.LocalContext.current
    val audio = remember(game) { KartAudio(context.applicationContext) }
    DisposableEffect(audio) {
        game.audio = audio
        audio.enabled = game.soundOn
        onDispose {
            if (game.audio === audio) game.audio = null
            audio.release()
        }
    }
    LaunchedEffect(audio) { audio.prepare() }
    // Motore e gomme solo in gara con la finestra davanti.
    val live = visible && (game.phase == KartGame.Phase.PLAYING || game.phase == KartGame.Phase.RESULTS)
    LaunchedEffect(audio, live) { if (!live) audio.stopLoops() }

    val accent = Fdc.accent
    val colors = remember(accent) { kartColors(accent) }
    val track = game.track
    // Stile della scena: quello scelto nella Grafica o quello scritto nella pista (null = grafica di prima).
    val theme = game.gfx.theme(track?.def?.theme)
    // Pista, bordo pista e kart preparati in background (rifatti se cambia l'accento: cordoli e kart lo usano).
    // Cambiando stile resta la scena vecchia finché quella nuova non è pronta.
    val art by produceState<KartArt?>(null, track, accent.toArgb(), theme?.name) {
        value = track?.let { t ->
            withContext(Dispatchers.Default) { KartArt.build(t, accent.toArgb(), theme, colors.map { it.toArgb() }.toIntArray()) }
        }
    }
    val renderer = remember(art) { art?.let { KartRenderer(it) } }
    // Con 4 riquadri i testi dell'HUD sono una ventina: con la cache predefinita (8) si rimisuravano
    // tutti a ogni fotogramma (fotogrammi al 99° percentile a 31 ms nella prova).
    val measurer = rememberTextMeasurer(cacheSize = 64)

    // Ciclo: a ogni fotogramma finché la finestra è visibile. In pausa gira solo per le frecce del
    // menu pausa (update non avanza la gara e non chiede un fotogramma nuovo: niente ridisegno).
    val running = art != null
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
            // Pista appena cambiata: l'immagine nuova si sta ancora preparando (quella vecchia non va).
            if (art?.track !== r.track) return@Canvas
            // Nel menu una sola vista (la gara dimostrativa); in gara un riquadro per giocatore vero
            // (telefono + amici), più quelli sui robot se "Schermi" è di più.
            val views = game.views
            val n = views.size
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
            val gfx = game.gfx
            val level = gfx.level(n)
            rects.forEachIndexed { i, q ->
                if (i < n) {
                    val kart = views[i]
                    rd.drawViewport(
                        this, i, q[0], q[1], q[2], q[3], r, kart, colors, accent, measurer,
                        hud = game.phase != KartGame.Phase.MENU, split = n > 1,
                        gfx = gfx, level = level, fx = game.fx,
                    )
                } else {
                    // 3 schermi: il quarto riquadro mostra mappa e classifica.
                    rd.drawMapPanel(this, q[0], q[1], q[2], q[3], r, colors, measurer)
                }
            }
        }
        when {
            track == null -> CenterNote("Pista non leggibile: ${game.loadError}", fs)
            art == null || art?.track !== track -> CenterNote("Preparo la pista…", fs)
            game.phase == KartGame.Phase.MENU && game.gfxOpen -> KartGfxPanel(game, accent, fs)
            game.phase == KartGame.Phase.MENU -> KartMenu(game, accent, fs)
            game.phase == KartGame.Phase.PAUSED -> KartPause(game, accent, fs)
            game.phase == KartGame.Phase.RESULTS -> KartResults(game, colors, accent, fs, art)
        }
    }
}

@Composable
private fun CenterNote(text: String, fs: Float) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = Fdc.Text2, fontSize = fs.sp)
    }
}

private fun fullscreenLabel(game: KartGame) = if (game.fullscreen) "⛶  Esci da schermo intero (Esc)" else "⛶  Schermo intero"

/** Riquadro di vetro scuro al centro (menu, pausa, classifica). */
@Composable
private fun KartCard(fs: Float, widthEm: Float = 34f, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = (fs * widthEm).dp)
                // Finestra bassa: si scorre invece di tagliare i pulsanti.
                .verticalScroll(rememberScrollState())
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
    // Due colonne: a sinistra le scelte, a destra Inizia, record e comandi (in una colonna sola
    // Inizia finiva sotto il bordo della finestra).
    KartCard(fs, widthEm = 58f) {
        Row(horizontalArrangement = Arrangement.spacedBy((fs * 1.6f).dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy((fs * 0.45f).dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size((fs * 0.8f).dp).clip(CircleShape).background(accent))
                    Spacer(Modifier.width((fs * 0.6f).dp))
                    Text("Curva", color = Fdc.Text, fontSize = (fs * 2.4f).sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    if (game.tracks.size > 1) "${game.tracks.size} piste · 4 kart" else "4 kart · altre piste: apri un file .pista",
                    color = Fdc.Text2, fontSize = fs.sp,
                )
                KartMenuRows(game, accent, fs)
            }
            Column(Modifier.weight(0.85f), verticalArrangement = Arrangement.spacedBy((fs * 0.7f).dp)) {
                Spacer(Modifier.height((fs * 0.6f).dp))
                KartButton("Inizia gara", Fdc.accentFill, fs, selected = game.menuRow == KartGame.START_ROW, modifier = Modifier.fillMaxWidth()) { game.start() }
                KartButton(fullscreenLabel(game), null, fs, modifier = Modifier.fillMaxWidth()) { game.toggleFullscreen() }
                KartButton("Grafica…  (${KartGfx.LOOKS[game.gfx.look]})", null, fs, modifier = Modifier.fillMaxWidth()) { game.openGfx(true) }
                KartFriendsPanel(game, remember(accent) { kartColors(accent) }, fs)
                if (game.trackId != KartTracks.BUILT_IN) {
                    Text(
                        "Togli la pista «${game.trackName}»",
                        color = Fdc.Danger, fontSize = (fs * 0.85f).sp,
                        modifier = Modifier.clip(Fdc.R6).clickable { game.removeCurrentTrack() }.padding((fs * 0.3f).dp),
                    )
                }
                val rec = game.menuRecord()
                if (rec > 0f) Text("Record con queste scelte: ${KartGame.formatTime(rec)}", color = Fdc.Text2, fontSize = (fs * 0.9f).sp)
                Text(
                    "Schermo diviso: un riquadro per ogni giocatore vero; se «Schermi» è di più, gli altri seguono i robot.",
                    color = Fdc.Text3, fontSize = (fs * 0.8f).sp,
                )
                Text(
                    "Sterzo: levetta, frecce/A-D o telefono · Derapata: A, RB, Spazio (tenuta in curva; poi lo sterzo stringe o allarga " +
                        "la curva; mollando: 0,5 s micro turbo, 1 s turbo, 2 s turbo pieno) · Usa l'oggetto: Y, Shift · Freno: LT, ↓ · Retro: X, Q · Pausa: Start, P. " +
                        "L'acceleratore è sempre acceso.\nSulla pista si raccolgono Turbo e Palla (ferma per mezzo secondo il kart che colpisce).",
                    color = Fdc.Text3, fontSize = (fs * 0.8f).sp,
                )
            }
        }
    }
}

/** Scelte del menu (velocità, derapata, giri, robot, schermi) con ◀ ▶; la riga scelta col controller è evidenziata. */
@Composable
private fun KartMenuRows(game: KartGame, accent: Color, fs: Float) {
    kartMenuRows(game).forEachIndexed { i, (label, value) ->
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
            Text(
                value, color = Fdc.Text, fontSize = (fs * 1.1f).sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.width((fs * 9).dp),
            )
            Text("▶", color = Fdc.Text2, fontSize = (fs * 1.1f).sp, modifier = Modifier.clip(Fdc.R6).clickable { game.changeSetting(i, 1) }.padding((fs * 0.4f).dp))
        }
    }
}

/** Voci del menu (etichetta, valore), uguali sul monitor e sul telefono. */
private fun kartMenuRows(game: KartGame): List<Pair<String, String>> = KartMenuRow.entries.map { row ->
    row.label to when (row) {
        KartMenuRow.TRACK -> game.trackName
        KartMenuRow.SPEED -> KartSettings.SPEEDS[game.speedIdx].first
        KartMenuRow.DRIFT -> KartSettings.DRIFTS[game.driftIdx].first
        KartMenuRow.LAPS -> "${game.laps}"
        KartMenuRow.BOTS -> KartSettings.BOTS[game.botsIdx].label
        KartMenuRow.SCREENS -> "${game.screens}"
        KartMenuRow.SOUND -> if (game.soundOn) "Sì" else "No"
    }
}

/**
 * Pannello "Grafica": ogni miglioramento si accende o si spegne; la qualità decide quanto
 * dettaglio (in automatico secondo i riquadri). Si cambia anche col controller (croce e A).
 */
@Composable
private fun KartGfxPanel(game: KartGame, accent: Color, fs: Float) {
    KartCard(fs, widthEm = 62f) {
        Text("Grafica", color = Fdc.Text, fontSize = (fs * 2.2f).sp, fontWeight = FontWeight.Bold)
        val rows = game.gfx.rows()
        val half = (rows.size + 1) / 2
        Row(horizontalArrangement = Arrangement.spacedBy((fs * 1.2f).dp)) {
            for (col in 0..1) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy((fs * 0.3f).dp)) {
                    for (i in col * half until minOf(rows.size, (col + 1) * half)) {
                        val (label, value) = rows[i]
                        val sel = game.gfxRow == i
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(Fdc.R10)
                                .background(if (sel) accent.copy(alpha = 0.2f) else Color.Transparent)
                                .padding(horizontal = (fs * 0.6f).dp, vertical = (fs * 0.25f).dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, color = Fdc.Text2, fontSize = fs.sp, modifier = Modifier.weight(1f))
                            Text("◀", color = Fdc.Text2, fontSize = (fs * 1.1f).sp, modifier = Modifier.clip(Fdc.R6).clickable { game.changeGfx(i, -1) }.padding((fs * 0.4f).dp))
                            Text(
                                value, color = Fdc.Text, fontSize = (fs * 1.05f).sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.width((fs * 8.5f).dp),
                            )
                            Text("▶", color = Fdc.Text2, fontSize = (fs * 1.1f).sp, modifier = Modifier.clip(Fdc.R6).clickable { game.changeGfx(i, 1) }.padding((fs * 0.4f).dp))
                        }
                    }
                }
            }
        }
        Text(
            "Qualità automatica: tutto con un riquadro, meno dettagli con due, l'essenziale con tre o quattro. " +
                "«Della pista»: lo stile scritto nel file della pista (di serie Notte).",
            color = Fdc.Text3, fontSize = (fs * 0.8f).sp,
        )
        KartButton("Fatto", Fdc.accentFill, fs, selected = game.gfxRow == KartGfx.ROWS, modifier = Modifier.fillMaxWidth()) { game.openGfx(false) }
    }
}

@Composable
private fun KartPause(game: KartGame, accent: Color, fs: Float) {
    KartCard(fs) {
        Text("Pausa", color = Fdc.Text, fontSize = (fs * 2.2f).sp, fontWeight = FontWeight.Bold)
        // Frecce (tastiera) o croce/levetta (controller) scelgono il pulsante, A/Invio lo preme.
        Row(horizontalArrangement = Arrangement.spacedBy((fs * 0.6f).dp)) {
            KartButton("Riprendi", Fdc.accentFill, fs, selected = game.pauseRow == 0) { game.pressPause(0) }
            KartButton("Ricomincia (X)", null, fs, selected = game.pauseRow == 1) { game.pressPause(1) }
            KartButton("Menu (Y)", null, fs, selected = game.pauseRow == 2) { game.pressPause(2) }
        }
        KartButton(fullscreenLabel(game), null, fs, selected = game.pauseRow == 3) { game.pressPause(3) }
        Text("Frecce o croce per scegliere, A o Invio per confermare", color = Fdc.Text3, fontSize = (fs * 0.8f).sp)
    }
}

@Composable
private fun KartResults(game: KartGame, colors: List<Color>, accent: Color, fs: Float, art: KartArt?) {
    KartCard(fs) {
        Text("Arrivo", color = Fdc.Text, fontSize = (fs * 2.2f).sp, fontWeight = FontWeight.Bold)
        if (game.gfx.newHud && art != null && game.results.isNotEmpty()) KartPodium(game.results, colors, art, fs)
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

/** Podio dei primi tre: gradini col colore del kart e sopra il kart visto di tre quarti. */
@Composable
private fun KartPodium(results: List<KartResult>, colors: List<Color>, art: KartArt, fs: Float) {
    val image = remember(art) { art.karts.bmp.asImageBitmap() }
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.fillMaxWidth().height((fs * 10f).dp)) {
        val stepW = size.width / 4.2f
        val base = size.height
        val cell = KartAtlas.CELL
        val frame = KartAtlas.frame(PI.toFloat() * 0.78f)
        // Ordine sul podio: secondo, primo, terzo.
        listOf(1 to 0.55f, 0 to 0.78f, 2 to 0.4f).forEachIndexed { slot, (place, hFrac) ->
            val r = results.getOrNull(place) ?: return@forEachIndexed
            val x = size.width / 2 + (slot - 1) * stepW * 1.05f - stepW / 2
            val h = base * 0.42f * hFrac / 0.78f
            val top = base - h
            val c = colors[r.kartIndex]
            drawRoundRect(c.copy(alpha = 0.35f), Offset(x, top), androidx.compose.ui.geometry.Size(stepW, h), androidx.compose.ui.geometry.CornerRadius(8f))
            drawRect(c, Offset(x, top), androidx.compose.ui.geometry.Size(stepW, 4f))
            val num = measurer.measure("${place + 1}", TextStyle(color = Color.White, fontSize = (fs * 1.6f).sp, fontWeight = FontWeight.Black))
            drawText(num, topLeft = Offset(x + stepW / 2 - num.size.width / 2f, top + h / 2 - num.size.height / 2f))
            val k = minOf(stepW * 0.95f, top * 1.1f)
            drawImage(
                image,
                srcOffset = androidx.compose.ui.unit.IntOffset(frame * cell, r.kartIndex * cell),
                srcSize = androidx.compose.ui.unit.IntSize(cell, cell),
                dstOffset = androidx.compose.ui.unit.IntOffset((x + stepW / 2 - k / 2).toInt(), (top - k * KartAtlas.ORY).toInt()),
                dstSize = androidx.compose.ui.unit.IntSize(k.toInt(), k.toInt()),
            )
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
                Box(Modifier.weight(1.2f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Text(if (game.phase == KartGame.Phase.PLAYING) game.phoneInfo else "Curva", color = Fdc.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                GameSmallButton(if (game.fullscreen) "⛶ Esci" else "⛶", Modifier.weight(0.6f)) { game.toggleFullscreen() }
                GameSmallButton("⚙", Modifier.weight(0.45f)) { settings = true }
                GameSmallButton("Touchpad", Modifier.weight(0.9f), onClick = onTouchpad)
            }
            // Fuori dalla gara il telefono mostra il menu del gioco (non serve passare al touchpad).
            if (game.phase != KartGame.Phase.PLAYING) {
                KartPhoneMenu(game, accent, Modifier.weight(1f).fillMaxWidth())
            } else Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (game.steerMode) {
                    // Frecce strette e attaccate al bordo: il pollice sinistro arriva a tutte e due senza
                    // andare a metà schermo (prima riempivano tutta la metà sinistra).
                    KartGame.STEER_ARROWS -> Row(Modifier.weight(1.25f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GamePadButton("◀", accent, Modifier.width(96.dp).fillMaxHeight(), 34f, onRelease = { game.phoneLeft = false }) { game.phoneLeft = true }
                        GamePadButton("▶", accent, Modifier.width(96.dp).fillMaxHeight(), 34f, onRelease = { game.phoneRight = false }) { game.phoneRight = true }
                    }
                    KartGame.STEER_JOY -> SteerJoystick(game, accent, Modifier.weight(1.25f).fillMaxHeight())
                    else -> SteerZone(game, accent, Modifier.weight(1.25f).fillMaxHeight())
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

/**
 * Menu del gioco sul telefono (fuori dalla gara): scelte con ◀ ▶ grandi e Inizia; in pausa
 * Riprendi / Ricomincia / Menu; a fine gara la classifica con Rivincita e Menu.
 */
@Composable
private fun KartPhoneMenu(game: KartGame, accent: Color, modifier: Modifier) {
    val gray = Fdc.Text3
    when (game.phase) {
        KartGame.Phase.MENU -> if (game.gfxOpen) Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Grafica: tante voci, si scorre.
            Column(Modifier.weight(1.7f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                game.gfx.rows().forEachIndexed { i, (label, value) ->
                    Row(
                        Modifier.height(52.dp).fillMaxWidth().clip(Fdc.R14).background(Color(0xFF12141B)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, color = Fdc.Text2, fontSize = 14.sp, modifier = Modifier.padding(start = 14.dp).width(130.dp))
                        GamePadButton("◀", gray, Modifier.fillMaxHeight().width(60.dp), 18f) { game.changeGfx(i, -1) }
                        Text(
                            value, color = Fdc.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        GamePadButton("▶", gray, Modifier.fillMaxHeight().width(60.dp), 18f) { game.changeGfx(i, 1) }
                    }
                }
            }
            GamePadButton("Fatto", accent, Modifier.weight(1f).fillMaxHeight(), 22f) { game.openGfx(false) }
        } else Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1.7f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                kartMenuRows(game).forEachIndexed { i, (label, value) ->
                    Row(
                        Modifier.weight(1f).fillMaxWidth().clip(Fdc.R14).background(Color(0xFF12141B)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, color = Fdc.Text2, fontSize = 14.sp, modifier = Modifier.padding(start = 14.dp).width(84.dp))
                        GamePadButton("◀", gray, Modifier.fillMaxHeight().width(64.dp), 18f) { game.changeSetting(i, -1) }
                        Text(
                            value, color = Fdc.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        GamePadButton("▶", gray, Modifier.fillMaxHeight().width(64.dp), 18f) { game.changeSetting(i, 1) }
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GamePadButton("Inizia\ngara", accent, Modifier.weight(1.6f).fillMaxWidth(), 24f) { game.start() }
                GamePadButton("Grafica", gray, Modifier.weight(0.6f).fillMaxWidth(), 16f) { game.openGfx(true) }
            }
        }
        KartGame.Phase.PAUSED -> Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GamePadButton("Riprendi", accent, Modifier.weight(1.4f).fillMaxHeight(), 24f) { game.resume() }
            GamePadButton("Ricomincia", Fdc.Warning, Modifier.weight(1f).fillMaxHeight(), 18f) { game.start() }
            GamePadButton("Menu", gray, Modifier.weight(1f).fillMaxHeight(), 18f) { game.toMenu() }
        }
        KartGame.Phase.RESULTS -> Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val colors = kartColors(accent)
            Column(
                Modifier.weight(1.4f).fillMaxHeight().clip(Fdc.R14).background(Color(0xFF12141B)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            ) {
                game.results.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${r.pos}°", color = Fdc.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(40.dp))
                        Box(Modifier.size(12.dp).clip(CircleShape).background(colors[r.kartIndex]))
                        Spacer(Modifier.width(10.dp))
                        Text(r.name, color = Fdc.Text, fontSize = 16.sp, fontWeight = if (r.kartIndex == 0) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
                        Text(if (r.time >= 0f) KartGame.formatTime(r.time) else "in gara", color = Fdc.Text2, fontSize = 14.sp)
                    }
                }
                if (game.newRecord) Text("Nuovo record!", color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GamePadButton("Rivincita", accent, Modifier.weight(1.4f).fillMaxWidth(), 22f) { game.start() }
                GamePadButton("Menu", gray, Modifier.weight(1f).fillMaxWidth(), 18f) { game.toMenu() }
            }
        }
        KartGame.Phase.PLAYING -> Unit
    }
}

/**
 * Touchpad dello sterzo: si appoggia il dito dove si vuole e si trascina; più ci si allontana dal
 * punto d'appoggio (a destra o a sinistra) più si sterza, fino in fondo a [STEER_FULL] della
 * larghezza della zona (meno con più sensibilità). Disegna il punto d'appoggio, il dito e la sterzata.
 */
@Composable
private fun SteerZone(game: KartGame, accent: Color, modifier: Modifier) {
    var start by remember { mutableStateOf<Offset?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var steer by remember { mutableFloatStateOf(0f) }
    val minFull = with(LocalDensity.current) { 90.dp.toPx() }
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
                    start = down.position
                    finger = down.position
                    down.consume()
                    // Trascinamento per sterzare tutto: una parte della zona (con sensibilità 2 metà strada).
                    val full = maxOf(minFull, size.width * STEER_FULL) / game.steerSens
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == id } ?: break
                        if (!ch.pressed) break
                        finger = ch.position
                        steer = steerFromDrag(ch.position.x - x0, full)
                        game.phoneSteer = steer
                        ch.consume()
                    }
                    game.phoneSteer = 0f
                    steer = 0f
                    start = null
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val s0 = start
        if (s0 == null) {
            Text("tocca ovunque e trascina  ◀ ▶", color = Fdc.Text3, fontSize = 14.sp)
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val r = 10.dp.toPx()
                // Barra della sterzata dal punto d'appoggio verso il dito: più lunga e piena = più sterzo.
                val y = s0.y
                drawLine(Color.White.copy(alpha = 0.15f), Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
                drawLine(accent.copy(alpha = 0.35f + 0.65f * kotlin.math.abs(steer)), s0, Offset(finger.x, y), strokeWidth = 14.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(Color.White.copy(alpha = 0.5f), r, s0, style = Stroke(2.dp.toPx()))
                drawCircle(Color.White, r * 1.6f, Offset(finger.x, y))
            }
            Text(
                "${(kotlin.math.abs(steer) * 100).toInt()}%  " + if (steer < 0f) "◀" else if (steer > 0f) "▶" else "",
                color = Fdc.Text2, fontSize = 13.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
            )
        }
    }
}

/**
 * Joystick: base fissa in centro alla zona e un po' in basso (dove cade il pollice); la manopola
 * segue il dito ovunque si tocchi e lo sterzo è quanto è spostata a destra o a sinistra dal centro
 * (tutto al bordo della base; con più sensibilità prima).
 */
@Composable
private fun SteerJoystick(game: KartGame, accent: Color, modifier: Modifier) {
    var knob by remember { mutableStateOf<Offset?>(null) }
    var steer by remember { mutableFloatStateOf(0f) }
    val radius = with(LocalDensity.current) { JOY_RADIUS.dp.toPx() }
    Box(
        modifier
            .clip(Fdc.R20)
            .background(Color(0xFF12141B))
            .border(1.dp, Color.White.copy(alpha = 0.08f), Fdc.R20)
            .pointerInput(game) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val id = down.id
                    val center = Offset(size.width / 2f, size.height * JOY_Y)
                    fun move(p: Offset) {
                        val d = p - center
                        val len = d.getDistance()
                        // La manopola resta dentro la base; lo sterzo conta solo la parte orizzontale.
                        knob = if (len > radius) center + d * (radius / len) else p
                        steer = steerFromDrag(d.x, radius / game.steerSens)
                        game.phoneSteer = steer
                    }
                    move(down.position)
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == id } ?: break
                        if (!ch.pressed) break
                        move(ch.position)
                        ch.consume()
                    }
                    game.phoneSteer = 0f
                    steer = 0f
                    knob = null
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height * JOY_Y)
            drawCircle(Color.White.copy(alpha = 0.06f), radius, center)
            drawCircle(accent.copy(alpha = 0.35f + 0.5f * kotlin.math.abs(steer)), radius, center, style = Stroke(3.dp.toPx()))
            // Segni di destra e sinistra.
            for (sgn in floatArrayOf(-1f, 1f)) {
                drawLine(Color.White.copy(alpha = 0.25f), center + Offset(sgn * radius * 0.7f, 0f), center + Offset(sgn * radius * 0.9f, 0f), strokeWidth = 3.dp.toPx())
            }
            drawCircle(Color.White, radius * 0.42f, knob ?: center)
        }
        Text("joystick", color = Fdc.Text3, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp))
    }
}

/** Raggio della base del joystick (dp) e sua altezza nella zona (frazione: un po' sotto il centro). */
private const val JOY_RADIUS = 62f
private const val JOY_Y = 0.62f

/** Parte della larghezza della zona da trascinare per sterzare tutto (sensibilità 1). */
private const val STEER_FULL = 0.38f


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
                AppChip("Touchpad", selected = game.steerMode == KartGame.STEER_DRAG) { game.setPhoneSteerMode(KartGame.STEER_DRAG) }
                AppChip("Due frecce", selected = game.steerMode == KartGame.STEER_ARROWS) { game.setPhoneSteerMode(KartGame.STEER_ARROWS) }
                AppChip("Joystick", selected = game.steerMode == KartGame.STEER_JOY) { game.setPhoneSteerMode(KartGame.STEER_JOY) }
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
