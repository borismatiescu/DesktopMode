package it.brm4t.desktopmode.presentation

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import it.brm4t.desktopmode.desktop.DesktopSession

/** Pulsante da personalizzare scelto con ✎. */
private sealed interface PadSlot {
    val title: String
    data class Xbox(val button: XboxButton) : PadSlot {
        override val title get() = "Pulsante ${button.label}"
    }
    data class Custom(val index: Int) : PadSlot {
        override val title get() = "Tasto ${index + 1}"
    }
}

private val PadBg = Color(0xFF0B0D14)
private val Gray = Color(0xFF8A8F99)

/** Pad del telefono per i giochi nel browser: formato scelto per il sito, personalizzazione, schermo intero. */
@Composable
internal fun BrowserPadControls(pad: BrowserGamePad, modifier: Modifier, onTouchpad: () -> Unit) {
    val s = pad.settings
    var editing by remember { mutableStateOf(false) }
    var slot by remember { mutableStateOf<PadSlot?>(null) }
    var layoutMenu by remember { mutableStateOf(false) }
    val edit: (PadSlot) -> Unit = { slot = it }
    val top: @Composable (Modifier) -> Unit = { m ->
        PadTopBar(pad, s, editing, m, onEdit = { editing = !editing }, onLayout = { layoutMenu = true }, onTouchpad = onTouchpad)
    }
    // Cambiando formato si rilascia tutto (un tasto non deve restare premuto nella pagina).
    LaunchedEffect(s.layout) { pad.releaseAll() }

    Box(modifier) {
        when (s.layout) {
            PadLayout.XBOX -> XboxPad(pad, s, editing, edit, top)
            PadLayout.WASD -> WasdPad(pad, s, editing, edit, top)
            PadLayout.MOUSE -> MousePad(pad, s, editing, edit, top)
            PadLayout.CLASSIC -> ClassicPad(pad, top)
        }
        if (layoutMenu) LayoutMenu(pad, s) { layoutMenu = false }
        slot?.let { current ->
            KeyPicker(
                title = current.title,
                selected = when (current) {
                    is PadSlot.Xbox -> s.xboxKey(current.button)
                    is PadSlot.Custom -> s.custom[current.index]
                },
            ) { code ->
                if (code != null) {
                    pad.updateSettings { old ->
                        when (current) {
                            is PadSlot.Xbox -> old.copy(xbox = old.xbox + (current.button to code))
                            is PadSlot.Custom -> old.copy(custom = old.custom.toMutableList().also { it[current.index] = code })
                        }
                    }
                }
                slot = null
            }
        }
    }
}

/** Riga in alto: esci, formato, personalizza, schermo intero, touchpad. */
@Composable
private fun PadTopBar(
    pad: BrowserGamePad,
    s: SitePad,
    editing: Boolean,
    modifier: Modifier,
    onEdit: () -> Unit,
    onLayout: () -> Unit,
    onTouchpad: () -> Unit,
) {
    Row(modifier.height(40.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GameSmallButton("✕ Esci", Modifier.weight(0.8f)) { pad.exit() }
        // Esc sempre a portata (pausa e menu dei giochi), anche in modalità controller.
        GameSmallButton("Esc", Modifier.weight(0.6f)) { pad.tap(KeyEvent.KEYCODE_ESCAPE) }
        // Col formato Xbox si vede se il sito riceve un controller o tastiera e mouse.
        val output = if (s.layout == PadLayout.XBOX) (if (pad.gamepadMode) " · controller" else " · tastiera") else ""
        GameSmallButton("🎮 ${s.layout.label}$output ▾", Modifier.weight(1.6f), onClick = onLayout)
        GameSmallButton(if (editing) "✔ Fine" else "✎ Tasti", Modifier.weight(0.9f), onClick = onEdit)
        GameSmallButton(if (pad.tab.forcedFullscreen || pad.tab.fullscreen) "⛶ Esci" else "⛶", Modifier.weight(0.7f)) {
            if (pad.tab.fullscreen) pad.tab.session.exitFullScreen()
            pad.tab.forcedFullscreen = !(pad.tab.forcedFullscreen || pad.tab.fullscreen)
        }
        GameSmallButton("Touchpad", Modifier.weight(1f), onClick = onTouchpad)
    }
}

// ------------------------------------------------------------------ Formato Controller Xbox

/**
 * Controller Xbox a tutto schermo, telefono in orizzontale: levette, croce, A B X Y, dorsali,
 * View, Menu, L3, R3. Levetta destra = cursore; RT e LT di serie clic sinistro/destro.
 */
@Composable
private fun XboxPad(pad: BrowserGamePad, s: SitePad, editing: Boolean, edit: (PadSlot) -> Unit, top: @Composable (Modifier) -> Unit) {
    LandscapeFullscreenEffect()
    var aim by remember { mutableStateOf(Offset.Zero) }
    // Modalità controller: la levetta destra è un asse del controller, non il cursore.
    val gamepad = pad.gamepadMode
    AimTicker(pad) { if (gamepad) Offset.Zero else aim }
    val key: @Composable (XboxButton, Color, Modifier, Float) -> Unit = { b, color, m, size ->
        if (gamepad && !editing) {
            GamePadButton(b.label, color, m, fontSize = size, onRelease = { pad.xbox(b, false) }) { pad.xbox(b, true) }
        } else {
            PadKey(pad, b.label, s.xboxKey(b), color, m, editing, size) { edit(PadSlot.Xbox(b)) }
        }
    }

    Column(
        Modifier.fillMaxSize().background(PadBg).safeDrawingPadding().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // In cima i pulsanti dell'app, sotto dorsali e grilletti (in mezzo View / Menu).
        top(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().height(46.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            key(XboxButton.LT, Gray, Modifier.weight(1f), 15f)
            key(XboxButton.LB, Gray, Modifier.weight(1f), 15f)
            Spacer(Modifier.weight(0.3f))
            key(XboxButton.VIEW, Gray, Modifier.weight(0.8f), 13f)
            key(XboxButton.MENU, Gray, Modifier.weight(0.8f), 13f)
            Spacer(Modifier.weight(0.3f))
            key(XboxButton.RB, Gray, Modifier.weight(1f), 15f)
            key(XboxButton.RT, Gray, Modifier.weight(1f), 15f)
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // Sinistra: levetta in alto, croce + L3 in basso.
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (gamepad) {
                    GameJoystick(pad to "lx", Color(0xFF6EA8FE), "Levetta sinistra", Modifier.weight(1.2f).fillMaxWidth()) {
                        pad.setVAxes(0, it)
                    }
                } else if (s.leftStickWasd) {
                    WasdControl(pad, s, Modifier.weight(1.2f).fillMaxWidth())
                } else {
                    GameJoystick(pad, Color(0xFF6EA8FE), "Levetta (frecce)", Modifier.weight(1.2f).fillMaxWidth()) { pad.touchMove = it }
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Dpad(pad, Modifier.weight(1f).fillMaxHeight())
                    key(XboxButton.L3, Gray, Modifier.weight(0.45f).fillMaxHeight(), 14f)
                }
            }
            // Destra: A B X Y in alto, R3 + levetta destra (cursore) in basso.
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FaceButtons(key, Modifier.weight(1.2f).fillMaxWidth())
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    key(XboxButton.R3, Gray, Modifier.weight(0.45f).fillMaxHeight(), 14f)
                    GameJoystick(pad.tab to gamepad, Color(0xFFB9AEF0), if (gamepad) "Levetta destra" else "Levetta (cursore)", Modifier.weight(1f).fillMaxHeight()) {
                        if (gamepad) pad.setVAxes(2, it) else aim = it
                    }
                }
            }
        }
    }
}

/** Telefono in orizzontale e senza barre di sistema finché il composable è visibile (pad a tutto schermo). */
@Composable
internal fun LandscapeFullscreenEffect() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        // Lo ricorda anche la sessione: chi rimette l'orientamento (cambi del monitor) lascia l'orizzontale.
        DesktopSession.padOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val insets = activity?.let { WindowCompat.getInsetsController(it.window, it.window.decorView) }
        insets?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            DesktopSession.padOrientation = null
            // Mirroring: telefono libero; altrimenti l'orientamento delle impostazioni.
            activity?.requestedOrientation =
                if (DesktopSession.mirroring) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else DesktopSession.orientation
            insets?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/** A B X Y a rombo, coi colori Xbox. */
@Composable
private fun FaceButtons(key: @Composable (XboxButton, Color, Modifier, Float) -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            key(XboxButton.Y, Color(0xFFF1C40F), Modifier.fillMaxHeight().aspectRatio(1.4f), 18f)
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
            key(XboxButton.X, Color(0xFF3498DB), Modifier.fillMaxHeight().aspectRatio(1.4f), 18f)
            Spacer(Modifier.fillMaxHeight().aspectRatio(0.6f))
            key(XboxButton.B, Color(0xFFE74C3C), Modifier.fillMaxHeight().aspectRatio(1.4f), 18f)
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            key(XboxButton.A, Color(0xFF5CB85C), Modifier.fillMaxHeight().aspectRatio(1.4f), 18f)
        }
    }
}

/** Croce direzionale = frecce (come la croce del controller vero). */
@Composable
private fun Dpad(pad: BrowserGamePad, modifier: Modifier) {
    val c = Color(0xFF6B7180)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            GamePadButton("▲", c, Modifier.fillMaxHeight().aspectRatio(1.2f), 16f, onRelease = { pad.dpad(BrowserGamePad.UP, false) }) { pad.dpad(BrowserGamePad.UP, true) }
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
            GamePadButton("◀", c, Modifier.fillMaxHeight().aspectRatio(1.2f), 16f, onRelease = { pad.dpad(BrowserGamePad.LEFT, false) }) { pad.dpad(BrowserGamePad.LEFT, true) }
            Spacer(Modifier.fillMaxHeight().aspectRatio(0.8f))
            GamePadButton("▶", c, Modifier.fillMaxHeight().aspectRatio(1.2f), 16f, onRelease = { pad.dpad(BrowserGamePad.RIGHT, false) }) { pad.dpad(BrowserGamePad.RIGHT, true) }
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            GamePadButton("▼", c, Modifier.fillMaxHeight().aspectRatio(1.2f), 16f, onRelease = { pad.dpad(BrowserGamePad.DOWN, false) }) { pad.dpad(BrowserGamePad.DOWN, true) }
        }
    }
}

/** Muove il cursore a ogni fotogramma finché la levetta destra è spostata. */
@Composable
private fun AimTicker(pad: BrowserGamePad, aim: () -> Offset) {
    LaunchedEffect(pad) {
        while (true) {
            withFrameNanos { }
            val a = aim()
            if (a != Offset.Zero) pad.moveCursor(a * AIM_SPEED)
        }
    }
}

private const val AIM_SPEED = 10f

// ------------------------------------------------------------------ Formato WASD + tasti

@Composable
private fun WasdPad(pad: BrowserGamePad, s: SitePad, editing: Boolean, edit: (PadSlot) -> Unit, top: @Composable (Modifier) -> Unit) {
    PadFrame {
        top(Modifier.fillMaxWidth())
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            WasdControl(pad, s, Modifier.weight(1.1f).fillMaxHeight())
            CustomGrid(pad, s, editing, edit, indices = 0 until 8, Modifier.weight(1f).fillMaxHeight())
        }
    }
}

// ------------------------------------------------------------------ Formato Tastiera e mouse

@Composable
private fun MousePad(pad: BrowserGamePad, s: SitePad, editing: Boolean, edit: (PadSlot) -> Unit, top: @Composable (Modifier) -> Unit) {
    PadFrame {
        top(Modifier.fillMaxWidth())
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                WasdControl(pad, s, Modifier.weight(1f).fillMaxWidth())
                CustomGrid(pad, s, editing, edit, indices = 0 until 4, Modifier.weight(0.8f).fillMaxWidth())
            }
            Column(Modifier.weight(1.1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MouseArea(pad, Modifier.weight(1f).fillMaxWidth())
                Row(Modifier.height(64.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GamePadButton("Clic", Color(0xFF1DD1A1), Modifier.weight(1f).fillMaxHeight(), 16f,
                        onRelease = { pad.action(PadAction.MOUSE_LEFT, false) }) { pad.action(PadAction.MOUSE_LEFT, true) }
                    GamePadButton("Clic dx", Color(0xFFFECA57), Modifier.weight(1f).fillMaxHeight(), 16f) {
                        pad.action(PadAction.MOUSE_RIGHT, true)
                    }
                }
            }
        }
    }
}

/** Zona touchpad: trascinare muove il cursore, un tocco è un clic. */
@Composable
private fun MouseArea(pad: BrowserGamePad, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .clip(shape)
            .background(Color(0xFF12151E))
            .border(1.dp, Color(0xFF2E3138), shape)
            .pointerInput(pad) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val id = down.id
                    val start = down.uptimeMillis
                    var moved = 0f
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == id } ?: break
                        if (!ch.pressed) {
                            if (moved < 16f && ch.uptimeMillis - start < 250) {
                                pad.action(PadAction.MOUSE_LEFT, true)
                                pad.action(PadAction.MOUSE_LEFT, false)
                            }
                            break
                        }
                        val d = ch.positionChange()
                        moved += d.getDistance()
                        if (d != Offset.Zero) pad.moveCursor(d * 0.6f)
                        ch.consume()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text("Mouse: trascina per muovere, tocca per cliccare", color = Color(0xFF6B7180), fontSize = 12.sp, textAlign = TextAlign.Center)
    }
}

// ------------------------------------------------------------------ Formato Classico

/** Il pad di sempre: joystick = frecce, Z C X Spazio, Esc Shift Invio. */
@Composable
private fun ClassicPad(pad: BrowserGamePad, top: @Composable (Modifier) -> Unit) {
    val blue = Color(0xFF6EA8FE)
    PadFrame {
        top(Modifier.fillMaxWidth())
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GameJoystick(pad, blue, "Frecce", Modifier.weight(1.1f).fillMaxHeight()) { pad.touchMove = it }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HoldKey(pad, "Z", KeyEvent.KEYCODE_Z, Color(0xFF54A0FF), Modifier.weight(1f))
                    HoldKey(pad, "C", KeyEvent.KEYCODE_C, Color(0xFFFECA57), Modifier.weight(1f))
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HoldKey(pad, "X", KeyEvent.KEYCODE_X, Color(0xFFFF6B6B), Modifier.weight(1f))
                    HoldKey(pad, "Spazio", KeyEvent.KEYCODE_SPACE, Color(0xFF1DD1A1), Modifier.weight(1f), 17f)
                }
                Row(Modifier.weight(0.7f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HoldKey(pad, "Esc", KeyEvent.KEYCODE_ESCAPE, Gray, Modifier.weight(1f), 14f)
                    HoldKey(pad, "Shift", KeyEvent.KEYCODE_SHIFT_LEFT, Gray, Modifier.weight(1f), 14f)
                    HoldKey(pad, "Invio", KeyEvent.KEYCODE_ENTER, Gray, Modifier.weight(1f), 14f)
                }
            }
        }
    }
}

@Composable
private fun HoldKey(pad: BrowserGamePad, label: String, code: Int, color: Color, modifier: Modifier, fontSize: Float = 20f) {
    GamePadButton(label, color, modifier.fillMaxHeight(), fontSize = fontSize, onRelease = { pad.key(code, false) }) { pad.key(code, true) }
}

// ------------------------------------------------------------------ Pezzi comuni

@Composable
private fun PadFrame(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxSize()
            .clip(shape)
            .background(PadBg)
            .border(1.dp, Color(0xFF2E3138), shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

private val CUSTOM_COLORS = listOf(
    Color(0xFF1DD1A1), Color(0xFF54A0FF), Color(0xFFFECA57), Color(0xFFFF6B6B),
    Color(0xFFB388FF), Color(0xFF48DBFB), Color(0xFFFF9F43), Color(0xFF8A8F99),
)

/** Griglia di tasti personalizzabili (due per riga). */
@Composable
private fun CustomGrid(pad: BrowserGamePad, s: SitePad, editing: Boolean, edit: (PadSlot) -> Unit, indices: IntRange, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        indices.chunked(2).forEach { row ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { i ->
                    PadKey(pad, null, s.custom[i], CUSTOM_COLORS[i % CUSTOM_COLORS.size], Modifier.weight(1f).fillMaxHeight(), editing, 18f) {
                        edit(PadSlot.Custom(i))
                    }
                }
            }
        }
    }
}

/**
 * Pulsante con un'azione assegnata. In modalità ✎ un tocco apre la scelta del tasto invece di premerlo.
 * [name] = nome del pulsante (es. "A"), mostrato sopra il tasto assegnato.
 */
@Composable
private fun PadKey(
    pad: BrowserGamePad,
    name: String?,
    code: Int,
    color: Color,
    modifier: Modifier,
    editing: Boolean,
    fontSize: Float,
    onEdit: () -> Unit,
) {
    val label = if (name == null) PadAction.label(code) else "$name\n" + PadAction.label(code)
    if (editing) {
        val shape = RoundedCornerShape(18.dp)
        Box(
            modifier
                .clip(shape)
                .background(color.copy(alpha = 0.12f))
                .border(2.dp, Color(0xFFFFD54F), shape)
                .clickable(onClick = onEdit),
            contentAlignment = Alignment.Center,
        ) {
            Text("✎ $label", color = Color.White, fontSize = (fontSize * 0.75f).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }
    } else {
        GamePadButton(label, color, modifier, fontSize = if (name != null) fontSize * 0.8f else fontSize, onRelease = { pad.action(code, false) }) {
            pad.action(code, true)
        }
    }
}

/** Scelta del formato (e, per il formato Xbox, levetta sinistra su frecce o WASD). */
@Composable
private fun LayoutMenu(pad: BrowserGamePad, s: SitePad, onDone: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC000000))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDone),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 360.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1C1E24))
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Formato del pad (per questo sito)", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            PadLayout.entries.forEach { l ->
                MenuChoice(l.label + layoutHint(l), s.layout == l) {
                    pad.updateSettings { it.copy(layout = l) }
                    onDone()
                }
            }
            if (s.layout == PadLayout.XBOX) {
                Text("Il sito riceve", color = Gray, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PadOutput.entries.forEach { o ->
                        MenuChoice(o.label, s.output == o, Modifier.weight(1f)) {
                            pad.releaseAll()
                            pad.updateSettings { it.copy(output = o) }
                        }
                    }
                }
                Text(
                    "Automatico: controller se il gioco ne cerca uno, altrimenti tastiera e mouse. Vale anche per il controller vero.",
                    color = Gray,
                    fontSize = 11.sp,
                )
                Text("Levetta sinistra (modalità tastiera)", color = Gray, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MenuChoice("Frecce", !s.leftStickWasd, Modifier.weight(1f)) { pad.updateSettings { it.copy(leftStickWasd = false) } }
                    MenuChoice("WASD", s.leftStickWasd, Modifier.weight(1f)) { pad.updateSettings { it.copy(leftStickWasd = true) } }
                }
            }
            val usesWasd = s.layout == PadLayout.WASD || s.layout == PadLayout.MOUSE || (s.layout == PadLayout.XBOX && s.leftStickWasd)
            if (usesWasd) {
                Text("Movimento WASD", color = Gray, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                WasdMode.entries.forEach { m ->
                    MenuChoice(m.label + wasdHint(m), s.wasdMode == m) {
                        pad.releaseAll()
                        pad.updateSettings { it.copy(wasdMode = m) }
                    }
                }
            }
            Text(
                "✎ Tasti: tocca un pulsante per scegliere cosa fa. Le scelte del formato Xbox valgono anche per il controller vero.",
                color = Gray,
                fontSize = 11.sp,
            )
        }
    }
}

private fun wasdHint(m: WasdMode) = when (m) {
    WasdMode.ANALOG -> "  · sterza di più o di meno con l'angolo"
    WasdMode.SIMPLE -> "  · tasti premuti o no"
    WasdMode.CROSS -> "  · croce fissa, anche in diagonale"
}

/** Comando del movimento WASD scelto per il sito: joystick (graduato o semplice) o croce coi tasti. */
@Composable
private fun WasdControl(pad: BrowserGamePad, s: SitePad, modifier: Modifier) {
    if (s.wasdMode == WasdMode.CROSS) {
        WasdCross(pad, modifier)
    } else {
        val label = if (s.wasdMode == WasdMode.ANALOG) "WASD graduato" else "WASD"
        GameJoystick(pad to s.wasdMode, Color(0xFF6EA8FE), label, modifier) { pad.touchWasd = it }
    }
}

/**
 * Croce fissa coi tasti W A S D: il tasto (o i due tasti in diagonale) sotto il dito resta premuto,
 * e facendo scivolare il dito si passa da uno all'altro senza staccarlo.
 */
@Composable
private fun WasdCross(pad: BrowserGamePad, modifier: Modifier) {
    var dir by remember { mutableStateOf(Offset.Zero) }
    val shape = RoundedCornerShape(16.dp)
    DisposableEffect(pad) { onDispose { pad.touchWasd = Offset.Zero } }
    Box(
        modifier
            .clip(shape)
            .background(Color(0xFF12151E))
            .border(1.dp, Color(0xFF2E3138), shape)
            .pointerInput(pad) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val id = down.id
                    fun update(p: Offset) {
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val d = p - c
                        val r = minOf(size.width, size.height) / 2f
                        // Al centro nessun tasto; fuori: direzione del dito, a 8 settori.
                        dir = if (d.getDistance() < r * 0.22f) Offset.Zero else d / d.getDistance()
                        pad.touchWasd = dir
                    }
                    update(down.position)
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == id } ?: break
                        if (!ch.pressed) break
                        update(ch.position)
                        ch.consume()
                    }
                    dir = Offset.Zero
                    pad.touchWasd = Offset.Zero
                }
            },
    ) {
        val on = Color(0xFF6EA8FE)
        val off = Color(0xFF2B2E38)
        @Composable
        fun cell(label: String, active: Boolean, align: Alignment) {
            Box(
                Modifier
                    .align(align)
                    .fillMaxWidth(0.3f)
                    .fillMaxHeight(0.3f)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (active) on else off),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
        // Stesse soglie dei tasti inviati (BrowserGamePad.dirs): 8 settori.
        cell("W", dir.y < -0.5f, Alignment.TopCenter)
        cell("S", dir.y > 0.5f, Alignment.BottomCenter)
        cell("A", dir.x < -0.5f, Alignment.CenterStart)
        cell("D", dir.x > 0.5f, Alignment.CenterEnd)
    }
}

private fun layoutHint(l: PadLayout) = when (l) {
    PadLayout.XBOX -> "  · orizzontale, tutti i tasti"
    PadLayout.WASD -> "  · 8 tasti tuoi"
    PadLayout.MOUSE -> "  · WASD + touchpad"
    PadLayout.CLASSIC -> "  · frecce e Z X C"
}

@Composable
private fun MenuChoice(label: String, selected: Boolean, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    Text(
        label,
        color = Color.White,
        fontSize = 14.sp,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Color(0xFF3D7BE0) else Color(0xFF2B2E38))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

/** Scelta del tasto per un pulsante. [onPick] null = annullato. */
@Composable
private fun KeyPicker(title: String, selected: Int, onPick: (Int?) -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC000000))
            .clickable(remember { MutableInteractionSource() }, indication = null) { onPick(null) },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF1C1E24))
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("$title: scegli il tasto", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PadAction.CHOICES.forEach { code ->
                    Text(
                        PadAction.label(code),
                        color = Color.White,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .widthIn(min = 44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (code == selected) Color(0xFF3D7BE0) else Color(0xFF2B2E38))
                            .clickable { onPick(code) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
            Text("Annulla", color = Gray, fontSize = 13.sp, modifier = Modifier.clickable { onPick(null) }.padding(4.dp).width(80.dp))
        }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
