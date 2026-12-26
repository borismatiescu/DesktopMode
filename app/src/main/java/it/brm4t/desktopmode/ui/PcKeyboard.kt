package it.brm4t.desktopmode.ui

import it.brm4t.desktopmode.kde.KdeConnect
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.ui.theme.Fdc
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import it.brm4t.desktopmode.desktop.PresentationHost
import it.brm4t.desktopmode.desktop.TextTarget
import it.brm4t.desktopmode.desktop.ZoomShortcuts
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Tasti che restano "premuti" per il tasto successivo (un tocco) o finché li si ritocca (due tocchi). */
private enum class Mod(val label: String, val keyCode: Int, val meta: Int) {
    SHIFT("⇧", KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON),
    CTRL("Ctrl", KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON),
    ALT("Alt", KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON),
    META("Win", KeyEvent.KEYCODE_META_LEFT, KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON),
}

private enum class Latch { OFF, ONCE, LOCK }

/**
 * Un tasto. [text]/[shifted] = carattere scritto (layout italiano); [code] = tasto speciale;
 * [mod] = modificatore; [fn] = cambia pagina (F1–F12, simboli, Home/Fine…).
 */
private class PcKey(
    val label: String,
    val text: String? = null,
    val shifted: String? = null,
    val code: Int = 0,
    val mod: Mod? = null,
    val fn: Boolean = false,
    val weight: Float = 1f,
    val repeat: Boolean = false,
)

private fun ch(normal: String, shifted: String = normal.uppercase(), weight: Float = 1f) =
    PcKey(normal, text = normal, shifted = shifted, weight = weight, repeat = true)

private fun code(label: String, code: Int, weight: Float = 1f, repeat: Boolean = false) =
    PcKey(label, code = code, weight = weight, repeat = repeat)

private val BACKSPACE = code("⌫", KeyEvent.KEYCODE_DEL, 1.5f, repeat = true)
private val ESC = code("Esc", KeyEvent.KEYCODE_ESCAPE)
private val TAB = code("Tab", KeyEvent.KEYCODE_TAB, 1.5f)
private val ENTER = code("↵", KeyEvent.KEYCODE_ENTER, 1.5f)
private val FN = PcKey("Fn", fn = true, weight = 1.5f)

private val BOTTOM_ROWS = listOf(
    listOf(
        PcKey(Mod.SHIFT.label, mod = Mod.SHIFT, weight = 1.5f),
        ch("<", ">"), ch("z"), ch("x"), ch("c"), ch("v"), ch("b"), ch("n"), ch("m"),
        // ↑ sopra ↓ (penultima colonna), come sulle tastiere dei portatili.
        ch(",", ";"), ch(".", ":"),
        code("↑", KeyEvent.KEYCODE_DPAD_UP, repeat = true),
        ch("-", "_"),
    ),
    listOf(
        PcKey(Mod.CTRL.label, mod = Mod.CTRL, weight = 1.3f),
        PcKey(Mod.META.label, mod = Mod.META, weight = 1.2f),
        PcKey(Mod.ALT.label, mod = Mod.ALT, weight = 1.2f),
        PcKey("", text = " ", shifted = " ", weight = 6.3f, repeat = true),
        code("←", KeyEvent.KEYCODE_DPAD_LEFT, repeat = true),
        code("↓", KeyEvent.KEYCODE_DPAD_DOWN, repeat = true),
        code("→", KeyEvent.KEYCODE_DPAD_RIGHT, repeat = true),
    ),
)

/** Pagina normale: tastiera italiana. */
private val MAIN_ROWS = listOf(
    listOf(
        ESC, ch("1", "!"), ch("2", "\""), ch("3", "£"), ch("4", "$"), ch("5", "%"), ch("6", "&"),
        ch("7", "/"), ch("8", "("), ch("9", ")"), ch("0", "="), ch("'", "?"), BACKSPACE,
    ),
    listOf(
        TAB, ch("q"), ch("w"), ch("e"), ch("r"), ch("t"), ch("y"), ch("u"), ch("i"), ch("o"), ch("p"),
        ch("è", "é"), ch("+", "*"),
    ),
    listOf(FN, ch("a"), ch("s"), ch("d"), ch("f"), ch("g"), ch("h"), ch("j"), ch("k"), ch("l"), ch("ò", "ç"), ch("à", "°"), ENTER),
) + BOTTOM_ROWS

/** Pagina Fn: tasti funzione, simboli e tasti di spostamento. */
private val FN_ROWS = listOf(
    listOf(ESC) + (1..12).map { n -> code("F$n", KeyEvent.KEYCODE_F1 + n - 1) } + BACKSPACE,
    listOf(
        TAB, ch("\\", "|"), ch("@", "@"), ch("#", "#"), ch("[", "{"), ch("]", "}"), ch("~", "~"), ch("`", "`"),
        ch("€", "€"), ch("ì", "^"), ch("ù", "§"), ch("|", "|"), ch("^", "^"),
    ),
    listOf(
        FN,
        code("Ins", KeyEvent.KEYCODE_INSERT),
        code("Home", KeyEvent.KEYCODE_MOVE_HOME),
        code("PgSu", KeyEvent.KEYCODE_PAGE_UP, repeat = true),
        code("Canc", KeyEvent.KEYCODE_FORWARD_DEL, repeat = true),
        code("Fine", KeyEvent.KEYCODE_MOVE_END),
        code("PgGiù", KeyEvent.KEYCODE_PAGE_DOWN, repeat = true),
        code("Stamp", KeyEvent.KEYCODE_SYSRQ),
        code("Menu", KeyEvent.KEYCODE_MENU),
        ENTER,
    ),
) + BOTTOM_ROWS

/**
 * Spazio per la tastiera "a sinistra del touchpad" (impostazioni della tastiera, in orizzontale):
 * i tasti si allungano per riempire l'altezza disponibile.
 */
@Composable
internal fun SideKeyboardBox(modifier: Modifier, content: @Composable (Dp) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        // Riga dei suggerimenti (~30 dp) + margini, poi le righe dei tasti con 4 dp fra l'una e l'altra.
        val rows = MAIN_ROWS.size
        val key = ((maxHeight - 46.dp) / rows - 4.dp).coerceIn(30.dp, 72.dp)
        content(key)
    }
}

/** Tasto da tastiera "americana" per lettere, cifre e spazio (scorciatoie e giochi nel browser). */
private fun keyCodeFor(text: String): Int {
    if (text.length != 1) return 0
    val c = text[0].lowercaseChar()
    return when (c) {
        in 'a'..'z' -> KeyEvent.KEYCODE_A + (c - 'a')
        in '0'..'9' -> KeyEvent.KEYCODE_0 + (c - '0')
        ' ' -> KeyEvent.KEYCODE_SPACE
        else -> 0
    }
}

private fun keyEvent(action: Int, code: Int, meta: Int, downTime: Long, repeat: Int = 0) = KeyEvent(
    downTime, SystemClock.uptimeMillis(), action, code, repeat, meta,
    KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
    KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
    InputDevice.SOURCE_KEYBOARD,
)

/**
 * Tastiera PC sul telefono, al posto di quella di Android: Esc, Tab, Ctrl, Alt, Win, frecce,
 * F1–F12, Home/Fine… I tasti seguono la stessa strada di una tastiera fisica:
 * scorciatoie delle finestre (Alt+Tab, Win+frecce), zoom (Ctrl +/−), campo di testo attivo
 * ([target]) e, senza campo, la finestra in primo piano (pagina del browser, giochi web).
 */
@Composable
fun PcKeyboard(
    target: TextTarget?,
    presentation: PresentationHost?,
    keyHeight: Dp,
    /** Il campo ha finito (Invio inviato, Esc): la tastiera resta aperta per la finestra. */
    onTargetDone: () -> Unit,
    onSwitchToSystem: () -> Unit,
    onClose: () -> Unit,
) {
    val view = LocalView.current
    var input by remember { mutableStateOf<DirectInputView?>(null) }
    val latches = remember { mutableStateMapOf<Mod, Latch>() }
    var fnLatch by remember { mutableStateOf(Latch.OFF) }
    val scope = rememberCoroutineScope()
    val currentTarget by rememberUpdatedState(target)
    val currentPresentation by rememberUpdatedState(presentation)
    val context = LocalContext.current

    // --- Suggerimenti di parole ---
    LaunchedEffect(Unit) {
        WordSuggestions.init(context)
        PcKeyboardPrefs.init(context)
    }
    var settings by remember { mutableStateOf(false) }
    if (settings) PcKeyboardSettingsDialog(onDismiss = { settings = false }, onChooseKeyboard = onSwitchToSystem)
    var dictation by remember { mutableStateOf(false) }
    /** Lettere scritte da qui nei campi che non ci danno il loro testo (pagine web). */
    val typed = remember { StringBuilder() }
    /**
     * Cursore del campo ([TextTarget.caret]) quando [typed] era vuoto: le lettere ricordate valgono
     * solo se il cursore è ancora a typedAnchor + typed.length (niente clic, frecce, incolla o
     * completamenti della pagina nel frattempo). -1 = non noto.
     */
    var typedAnchor by remember { mutableIntStateOf(-1) }
    var typedAt by remember { mutableLongStateOf(0L) }
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    /** Spazio aggiunto da un suggerimento: la punteggiatura subito dopo lo sostituisce. */
    var autoSpace by remember { mutableStateOf(false) }

    fun suggestOn(): Boolean = currentTarget?.wordSuggestions == true

    fun typedReset() {
        typed.setLength(0)
        typedAnchor = -1
    }

    /**
     * Le lettere ricordate sono ancora quelle subito prima del cursore?
     * Se il campo non dice dov'è il cursore (-1) ci fidiamo; con una selezione no.
     */
    fun typedValid(): Boolean {
        if (typed.isEmpty()) return true
        val caret = currentTarget?.caret ?: return true
        if (caret == -1) return true
        return caret >= 0 && typedAnchor >= 0 && caret == typedAnchor + typed.length
    }

    /** Testo prima del cursore e se il suo inizio è davvero l'inizio del campo. */
    fun before(): Pair<String, Boolean>? {
        if (!suggestOn()) return null
        input?.textBeforeCursor()?.let { return it to (it.length < 64) }
        return typed.toString() to false
    }

    fun refresh() {
        suggestions = before()?.let { (b, start) -> WordSuggestions.suggest(b, start) } ?: emptyList()
    }

    /** La parola appena prima del cursore è finita: si impara. */
    fun learnCurrent() {
        val (b, start) = before() ?: return
        val ctx = WordContext.parse(b, start)
        if (ctx.prefix.length >= 2) WordSuggestions.learn(ctx.prefix, ctx.prev, ctx.sentenceStart)
    }

    fun typedAppend(s: String) {
        if (typed.isEmpty()) typedAnchor = currentTarget?.caret?.takeIf { it >= 0 } ?: -1
        typed.append(s)
        typedAt = SystemClock.uptimeMillis()
        if (typed.length > 64) {
            val cut = typed.length - 64
            typed.delete(0, cut)
            if (typedAnchor >= 0) typedAnchor += cut
        }
    }

    /** Suggerimento toccato: completa la parola e aggiunge lo spazio. */
    fun accept(word: String) {
        // Il cursore non è più dopo le lettere ricordate: sostituendo si cancellerebbe altro testo.
        if (!typedValid()) {
            typedReset()
            refresh()
            return
        }
        val (b, start) = before() ?: return
        val ctx = WordContext.parse(b, start)
        if (input?.replaceBeforeCursor(ctx.prefix.length, "$word ") != true) return
        typed.setLength((typed.length - ctx.prefix.length).coerceAtLeast(0))
        typedAppend("$word ")
        WordSuggestions.learn(word, ctx.prev, ctx.sentenceStart)
        autoSpace = true
        refresh()
    }

    /**
     * Prima di scrivere [text]: a fine parola (spazio, punteggiatura) la parola si impara;
     * dopo un suggerimento, la punteggiatura prende il posto dello spazio automatico.
     * true = ha già scritto lui.
     */
    fun beforeText(text: String): Boolean {
        val wasAuto = autoSpace
        autoSpace = false
        val c = text.firstOrNull() ?: return false
        if (WordContext.isWordChar(c) || !suggestOn()) return false
        if (c != '\'') learnCurrent()
        if (wasAuto && text.length == 1 && c in ".,;:!?" && typedValid() &&
            input?.replaceBeforeCursor(1, "$text ") == true
        ) {
            typed.setLength((typed.length - 1).coerceAtLeast(0))
            typedAppend("$text ")
            return true
        }
        return false
    }

    // Campo nuovo: si riparte da zero; lingua cambiata o dizionari pronti: si ricalcola.
    LaunchedEffect(target) {
        typedReset()
        autoSpace = false
    }
    // Il cursore del campo si è mosso: se non torna con le lettere ricordate (clic, incolla,
    // completamento della pagina) si riparte da zero. Si controlla a cursore fermo, perché la
    // posizione arriva da Gecko con un attimo di ritardo rispetto a quello che scriviamo.
    val caretNow = target?.caret
    LaunchedEffect(target, caretNow) {
        delay(CARET_SETTLE_MS)
        if (SystemClock.uptimeMillis() - typedAt < CARET_SETTLE_MS) return@LaunchedEffect
        if (!typedValid()) {
            typedReset()
            autoSpace = false
            refresh()
        }
    }
    LaunchedEffect(target, WordSuggestions.engine, WordSuggestions.lang) { refresh() }
    DisposableEffect(Unit) { onDispose { WordSuggestions.flush() } }

    fun meta(): Int = latches.entries.filter { it.value != Latch.OFF }.fold(0) { acc, e -> acc or e.key.meta }

    /** Un tasto lungo la strada della tastiera fisica. */
    fun send(event: KeyEvent) {
        val host = currentPresentation
        if (host?.windowKey(event) == true) return
        if (ZoomShortcuts.onKey(event)) return
        if (currentTarget != null && input?.virtualKey(event) == true) return
        host?.arrowKey(event)
    }

    fun setLatch(mod: Mod, value: Latch) {
        val was = latches[mod] ?: Latch.OFF
        if (was == value) return
        latches[mod] = value
        val now = SystemClock.uptimeMillis()
        if (was == Latch.OFF) send(keyEvent(KeyEvent.ACTION_DOWN, mod.keyCode, meta(), now))
        if (value == Latch.OFF) {
            val up = keyEvent(KeyEvent.ACTION_UP, mod.keyCode, meta(), now)
            // Win sbloccato (dopo una combinazione o chiudendo la tastiera): non deve aprire il menu
            // Start come un Win premuto da solo. Il menu lo apre il tocco breve (tapWin).
            send(if (mod == Mod.META) KeyEvent.changeFlags(up, up.flags or KeyEvent.FLAG_CANCELED) else up)
        }
    }

    /** Tocco breve su Win: menu Start (col PC scelto in KDE il menu del PC), come il tasto vero da solo. */
    fun tapWin() {
        if (KdeConnect.inputActive) {
            KdeConnect.home()
            return
        }
        val now = SystemClock.uptimeMillis()
        send(keyEvent(KeyEvent.ACTION_DOWN, Mod.META.keyCode, Mod.META.meta, now))
        send(keyEvent(KeyEvent.ACTION_UP, Mod.META.keyCode, 0, now))
    }

    /**
     * Win della tastiera PC: tocco breve = menu Start; tocco lungo = resta premuto per le combinazioni
     * (Win + frecce); un tocco con Win premuto lo rilascia.
     */
    fun winDown(): (() -> Unit)? {
        if ((latches[Mod.META] ?: Latch.OFF) != Latch.OFF) {
            setLatch(Mod.META, Latch.OFF)
            return null
        }
        var locked = false
        val hold = scope.launch {
            delay(LONG_PRESS_MS)
            locked = true
            setLatch(Mod.META, Latch.LOCK)
            view.lightTick()
        }
        return {
            hold.cancel()
            if (!locked) tapWin()
        }
    }

    /** Dopo un tasto normale i modificatori "per un tasto" si rilasciano. */
    fun releaseOnce() {
        Mod.entries.forEach { if (latches[it] == Latch.ONCE) setLatch(it, Latch.OFF) }
        if (fnLatch == Latch.ONCE) fnLatch = Latch.OFF
    }

    /**
     * Pressione di Shift/Ctrl/Alt/Win/Fn. Interruttore ([PcKeyboardPrefs.modsToggle]): un tocco blocca,
     * un altro rilascia. Altrimenti: un tocco vale per il tasto successivo, il tocco lungo blocca,
     * e un tocco su un tasto già attivo lo rilascia. Restituisce cosa fare al rilascio del dito.
     */
    fun modifierDown(get: () -> Latch, set: (Latch) -> Unit): (() -> Unit)? {
        val cur = get()
        if (PcKeyboardPrefs.modsToggle) {
            set(if (cur == Latch.OFF) Latch.LOCK else Latch.OFF)
            return null
        }
        if (cur != Latch.OFF) {
            set(Latch.OFF)
            return null
        }
        set(Latch.ONCE)
        val hold = scope.launch {
            delay(LONG_PRESS_MS)
            if (get() == Latch.ONCE) {
                set(Latch.LOCK)
                view.lightTick()
            }
        }
        return { hold.cancel() }
    }

    /**
     * Testo dettato (Invio nella pagina della dettatura): va dove andrebbero i tasti. Al PC con
     * KDE Connect, al campo attivo tutto in una volta, senza campo alla finestra in primo piano
     * lettera per lettera (solo i caratteri che hanno un tasto: gli altri si saltano, ma il testo
     * resta negli ultimi dettati da copiare).
     */
    fun sendDictated(text: String) {
        if (KdeConnect.inputActive) {
            KdeConnect.sendKey(text, 0, ctrl = false, alt = false, shift = false, meta = false)
            return
        }
        val t = currentTarget
        if (t != null) {
            if (input?.virtualText(text) != true) t.paste(text)
            typedReset()
            autoSpace = false
            refresh()
            return
        }
        val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        var skipped = false
        text.forEach { c ->
            val events = map.getEvents(charArrayOf(c))
            if (events == null) skipped = true else events.forEach { send(it) }
        }
        if (skipped) {
            android.widget.Toast.makeText(
                context,
                "Nessun campo selezionato: alcune lettere non sono arrivate. Il testo è negli ultimi dettati",
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }
    if (dictation) VoiceDictationDialog(onSend = { sendDictated(it) }, onDismiss = { dictation = false })

    // Tastiera chiusa: niente modificatori rimasti premuti.
    DisposableEffect(Unit) {
        onDispose { Mod.entries.forEach { if ((latches[it] ?: Latch.OFF) != Latch.OFF) setLatch(it, Latch.OFF) } }
    }

    /**
     * Pressione di un tasto: restituisce cosa fare al rilascio e a ogni ripetizione (tasto tenuto).
     */
    fun press(key: PcKey): Pair<() -> Unit, () -> Unit> {
        val shift = (latches[Mod.SHIFT] ?: Latch.OFF) != Latch.OFF
        val combo = listOf(Mod.CTRL, Mod.ALT, Mod.META).any { (latches[it] ?: Latch.OFF) != Latch.OFF }
        val m = meta()
        val downTime = SystemClock.uptimeMillis()
        var repeats = 0
        val text = key.text?.let { if (shift) key.shifted ?: it else it }
        // PC collegato con KDE Connect e scelto: tutti i tasti vanno al PC.
        if (KdeConnect.inputActive) {
            fun held(mod: Mod) = (latches[mod] ?: Latch.OFF) != Latch.OFF
            val ctrl = held(Mod.CTRL)
            val alt = held(Mod.ALT)
            val win = held(Mod.META)
            val toPc: () -> Unit = { KdeConnect.sendKey(text, key.code, ctrl, alt, shift, win) }
            toPc()
            releaseOnce()
            return {} to toPc
        }
        // Carattere senza Ctrl/Alt/Win con un campo attivo: si scrive com'è (anche è, à, €).
        if (text != null && !combo && currentTarget != null) {
            val write = {
                val ok = input?.virtualText(text) ?: false
                if (ok) typedAppend(text)
                ok
            }
            if (!beforeText(text) && !write()) send(keyEvent(KeyEvent.ACTION_DOWN, keyCodeFor(text), m, downTime))
            releaseOnce()
            val again: () -> Unit = { write() }
            return {} to again
        }
        val code = if (text != null) keyCodeFor(text) else key.code
        // Parola in corso nei campi delle pagine web: Canc indietro toglie una lettera, Invio la
        // chiude (e la impara), gli altri tasti (frecce, Tab, scorciatoie) ricominciano da capo.
        autoSpace = false
        val trackBack = {
            if (typed.isNotEmpty()) {
                typed.setLength(typed.length - 1)
                typedAt = SystemClock.uptimeMillis()
                if (typed.isEmpty()) typedAnchor = -1
            }
        }
        when {
            code == KeyEvent.KEYCODE_DEL && !combo -> trackBack()
            code == KeyEvent.KEYCODE_ENTER && !combo -> {
                if (typedValid()) learnCurrent()
                typedReset()
            }
            else -> typedReset()
        }
        if (code == 0) {
            // Simbolo senza un tasto "americano" e senza campo: lo proviamo come sequenza di tasti.
            text?.let { s ->
                KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(s.toCharArray())?.forEach { send(it) }
            }
            releaseOnce()
            return {} to {}
        }
        send(keyEvent(KeyEvent.ACTION_DOWN, code, m, downTime))
        return {
            send(keyEvent(KeyEvent.ACTION_UP, code, m, downTime))
            releaseOnce()
        } to {
            send(keyEvent(KeyEvent.ACTION_DOWN, code, m, downTime, ++repeats))
            if (code == KeyEvent.KEYCODE_DEL && !combo) trackBack()
        }
    }

    Column(
        Modifier
            // Aprendola sale dal basso (animazioni del telefono, vedi FdcMotion).
            .riseIn()
            .fillMaxWidth()
            // Col vetro: velo leggero e bordo chiaro come il resto del telefono (prima restava grigia).
            .phoneSurface(
                RoundedCornerShape(14.dp),
                Color(0xFF101114),
                if (DisplaySettings.phoneGlass == DisplaySettings.PhoneGlass.OLED) Color.Transparent else Color(0x08FFFFFF),
            )
            .then(if (DisplaySettings.glassOnPhone) Modifier else Modifier.border(1.dp, Color(0xFF26282E), RoundedCornerShape(14.dp)))
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(30.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (suggestions.isNotEmpty() && target != null) {
                // Fino a 3 parole suggerite: un tocco completa la parola.
                Row(Modifier.weight(1f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    suggestions.forEach { word ->
                        SuggestionChip(word, Modifier.weight(1f).fillMaxHeight()) {
                            view.lightTick()
                            accept(word)
                        }
                    }
                    repeat(3 - suggestions.size) { Box(Modifier.weight(1f)) }
                }
            } else {
                Icon(FdcIcons.Keyboard, contentDescription = null, tint = Color(0xFFA3A8B3), modifier = Modifier.size(15.dp))
                Text(
                    when {
                        KdeConnect.inputActive -> "Tasti al PC (KDE Connect)"
                        target != null -> "Scrive nel campo"
                        // Pagina iniziale senza monitor né PC: la tastiera si apre lo stesso.
                        presentation == null && !KdeConnect.tvConnected -> "Niente di collegato: i tasti non vanno da nessuna parte"
                        else -> "Tasti alla finestra in primo piano"
                    },
                    color = Color(0xFFA3A8B3),
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
            // Vista invisibile che collega i tasti al campo (stessa logica della tastiera di Android).
            AndroidView(
                factory = { ctx -> DirectInputView(ctx).also { input = it } },
                update = { v -> if (target != null) v.bindVirtual(target, onTargetDone) else if (v.hasTarget) v.unbind() },
                onRelease = { it.unbind() },
                modifier = Modifier.size(1.dp),
            )
            HeaderChip(FdcIcons.Mic, "Dettatura") { dictation = true }
            HeaderChip(FdcIcons.Settings, "Impostazioni della tastiera") { settings = true }
            HeaderChip(FdcIcons.Close, "Chiudi la tastiera", onClose)
        }
        val langSwipe: (Int) -> Unit = { step ->
            view.lightTick()
            WordSuggestions.cycleLang(step)
        }
        val rows = if (fnLatch != Latch.OFF) FN_ROWS else MAIN_ROWS
        val shift = (latches[Mod.SHIFT] ?: Latch.OFF) != Latch.OFF
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth().height(keyHeight), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                row.forEach { key ->
                    val latch = when {
                        key.mod != null -> latches[key.mod] ?: Latch.OFF
                        key.fn -> fnLatch
                        else -> Latch.OFF
                    }
                    val isSpace = key.text == " "
                    val label = when {
                        isSpace -> if (target?.wordSuggestions == true) "spazio · ${WordSuggestions.lang.label}" else "spazio"
                        key.text != null && shift -> key.shifted ?: key.label
                        else -> key.label
                    }
                    KeyCap(
                        label = label,
                        latch = latch,
                        special = key.text == null,
                        modifier = Modifier.weight(key.weight).fillMaxHeight(),
                        // Barra spaziatrice: scorrendo il dito si cambia la lingua dei suggerimenti.
                        onSwipe = if (isSpace) langSwipe else null,
                        onDown = {
                            view.lightTick()
                            when {
                                key.mod == Mod.META -> winDown()
                                key.mod != null -> modifierDown(
                                    get = { latches[key.mod] ?: Latch.OFF },
                                    set = { setLatch(key.mod, it) },
                                )
                                key.fn -> modifierDown(get = { fnLatch }, set = { fnLatch = it })
                                else -> press(key).let { (up, again) ->
                                    refresh()
                                    val job: Job? = if (key.repeat) {
                                        scope.launch {
                                            delay(REPEAT_DELAY_MS)
                                            while (true) {
                                                again()
                                                refresh()
                                                delay(REPEAT_INTERVAL_MS)
                                            }
                                        }
                                    } else {
                                        null
                                    }
                                    {
                                        job?.cancel()
                                        up()
                                        // Gia' ricalcolati alla pressione: di nuovo solo per i tasti ripetuti.
                                        if (job != null) refresh()
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * Scelta della tastiera (pressione lunga sul tasto Tastiera del trackpad): tastiera PC integrata,
 * tastiera di Android, oppure un'altra tastiera di Android installata (selettore di sistema).
 */
@Composable
internal fun KeyboardChooserDialog(
    pcSelected: Boolean,
    onDismiss: () -> Unit,
    onPc: () -> Unit,
    onSystem: () -> Unit,
    onPickSystem: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        DialogGlass()
        Column(
            Modifier
                .fillMaxWidth()
                .phoneDialogSurface(RoundedCornerShape(18.dp), Color(0xFF1B1D22))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Tastiera", color = Color.White, fontSize = 17.sp)
            ChooserOption(
                title = "Tastiera PC",
                detail = "Integrata: Esc, Tab, Ctrl, Alt, Win, frecce, F1–F12, Home/Fine. Funziona anche senza un campo di testo (giochi, scorciatoie, Alt+Tab).",
                selected = pcSelected,
                onClick = onPc,
            )
            ChooserOption(
                title = "Tastiera di Android",
                detail = "Quella del telefono, con suggerimenti e correzione.",
                selected = !pcSelected,
                onClick = onSystem,
            )
            ChooserOption(
                title = "Altra tastiera di Android…",
                detail = "Selettore di sistema. Per una tastiera già pronta con Esc/Tab/Ctrl installa per esempio " +
                    "Unexpected Keyboard o Hacker's Keyboard, poi sceglila qui.",
                selected = false,
                onClick = onPickSystem,
            )
        }
    }
}

@Composable
private fun ChooserOption(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) phoneColor(Color(0xFF26446E), PhoneGlassAccent) else phoneColor(Color(0xFF24262D)))
            .clickable(onClick = onClick)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RadioDot(selected)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp)
            Text(detail, color = Color(0xFF9AA0AA), fontSize = 11.sp)
        }
    }
}

/** Pallino di una scelta singola (prima i caratteri ◉ ○, diversi da telefono a telefono). */
@Composable
internal fun RadioDot(selected: Boolean) {
    Box(
        Modifier
            .padding(top = 1.dp)
            .size(18.dp)
            .border(2.dp, if (selected) Color.White else Color(0xFF8B909A), androidx.compose.foundation.shape.CircleShape)
            .padding(4.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(if (selected) Color.White else Color.Transparent),
    )
}

private const val REPEAT_DELAY_MS = 420L

/** Attesa a cursore fermo prima di confrontarlo con le lettere ricordate (campi delle pagine web). */
private const val CARET_SETTLE_MS = 300L
private const val REPEAT_INTERVAL_MS = 55L

/** Tasto dell'intestazione: icona in un riquadro abbastanza grande da toccare (prima testo a 11 sp). */
@Composable
private fun HeaderChip(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(width = 38.dp, height = 28.dp)
            .phoneSurface(RoundedCornerShape(8.dp), Color(0xFF1C1E24))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = Color(0xFFD5D8DE), modifier = Modifier.size(16.dp))
    }
}

/** Tasti con un simbolo: icona vettoriale (le frecce e ⇧ ⌫ ↵ cambiavano col font del telefono). */
private fun keyIcon(label: String): androidx.compose.ui.graphics.vector.ImageVector? = when (label) {
    "⇧" -> FdcIcons.Shift
    "⌫" -> FdcIcons.Backspace
    "↵" -> FdcIcons.Enter
    "↑" -> FdcIcons.Up
    "↓" -> FdcIcons.Down
    "←" -> FdcIcons.ArrowLeft
    "→" -> FdcIcons.ArrowRight
    "Win" -> FdcIcons.Windows
    else -> null
}

/**
 * Un tasto: [onDown] alla pressione restituisce cosa fare al rilascio (null = niente).
 * Niente ripple: il tasto si illumina mentre è premuto.
 */
@Composable
private fun KeyCap(
    label: String,
    latch: Latch,
    special: Boolean,
    modifier: Modifier,
    /** Se c'è: il tasto scrive al rilascio, e scorrendo il dito chiama [onSwipe] (+1 destra, −1 sinistra). */
    onSwipe: ((Int) -> Unit)? = null,
    onDown: () -> (() -> Unit)?,
) {
    var pressed by remember { mutableStateOf(false) }
    val down by rememberUpdatedState(onDown)
    val swipe by rememberUpdatedState(onSwipe)
    // Col vetro: tasti velati (le lettere un po' più chiare dei tasti speciali), come le altre
    // superfici del telefono; senza vetro i grigi pieni di prima. Premuto/bloccato = accento.
    val glass = DisplaySettings.glassOnPhone
    // "Vetro su nero" (OLED): veli ancora più leggeri, la tastiera resta quasi nera.
    val oled = DisplaySettings.phoneGlass == DisplaySettings.PhoneGlass.OLED
    val accent = Fdc.accentFill
    val bg = when {
        pressed -> accent
        latch == Latch.LOCK -> accent.copy(alpha = if (glass) 0.75f else 1f)
        latch == Latch.ONCE -> accent.copy(alpha = 0.45f)
        special -> if (oled) Color(0x06FFFFFF) else if (glass) Color(0x0BFFFFFF) else Color(0xFF1A1C21)
        else -> if (oled) Color(0x0DFFFFFF) else if (glass) Color(0x17FFFFFF) else Color(0xFF24262D)
    }
    Box(
        modifier
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    first.consume()
                    pressed = true
                    if (swipe != null) {
                        val threshold = SWIPE_DP.dp.toPx()
                        var swiped = false
                        var lifted = false
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                                change.consume()
                                if (!change.pressed) {
                                    lifted = true
                                    break
                                }
                                val dx = change.position.x - first.position.x
                                if (!swiped && abs(dx) > threshold) {
                                    swiped = true
                                    swipe?.invoke(if (dx > 0) 1 else -1)
                                }
                            }
                        } finally {
                            pressed = false
                        }
                        // Tocco senza scorrere: è un tasto normale.
                        if (lifted && !swiped) down()?.invoke()
                        return@awaitEachGesture
                    }
                    val release = down()
                    try {
                        waitForUpOrCancellation()?.consume()
                    } finally {
                        pressed = false
                        release?.invoke()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val icon = keyIcon(label)
        if (icon != null) {
            Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(18.dp))
        } else {
            // Una misura sola per i tasti speciali (prima Esc/Tab a 12 e Ctrl/Home/PgGiù a 10 nella stessa riga).
            Text(
                label,
                color = if (special) Color(0xFFD5D8DE) else Color.White,
                fontSize = if (special) 11.sp else 17.sp,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Tocco lungo su Shift/Ctrl/Alt/Win/Fn: restano premuti. */
private const val LONG_PRESS_MS = 450L

/** Quanto far scorrere il dito sulla barra spaziatrice per cambiare lingua dei suggerimenti. */
private const val SWIPE_DP = 28

/** Una parola suggerita sopra i tasti. */
@Composable
private fun SuggestionChip(word: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                phoneColor(
                    Color(0xFF24262D),
                    if (DisplaySettings.phoneGlass == DisplaySettings.PhoneGlass.OLED) Color(0x0AFFFFFF) else Color(0x12FFFFFF),
                ),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(word, color = Color.White, fontSize = 14.sp, maxLines = 1, textAlign = TextAlign.Center)
    }
}
