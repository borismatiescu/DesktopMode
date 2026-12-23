package it.brm4t.desktopmode.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import it.brm4t.desktopmode.R
import it.brm4t.desktopmode.desktop.TextTarget

private val PanelColor = Color(0xFF1C1E24)
private val PanelBorder = Color(0xFF2E3138)

/**
 * Formatta un testo mostrando cursore (`▏`) o selezione sulla TV mentre si modifica
 * un campo vero dal telefono. Se [selection] è null ritorna il testo semplice.
 */
fun formatEditableText(
    text: String,
    selection: Pair<Int, Int>?,
    cursorColor: Color = it.brm4t.desktopmode.ui.theme.Fdc.accent,
    selectionColor: Color = it.brm4t.desktopmode.ui.theme.Fdc.accentFill.copy(alpha = 0.5f),
): AnnotatedString = buildAnnotatedString {
    if (selection == null) {
        append(text)
        return@buildAnnotatedString
    }
    val start = minOf(selection.first, selection.second).coerceIn(0, text.length)
    val end = maxOf(selection.first, selection.second).coerceIn(start, text.length)
    append(text.substring(0, start))
    if (start == end) {
        withStyle(SpanStyle(color = cursorColor)) { append("▏") }
    } else {
        withStyle(SpanStyle(background = selectionColor)) {
            append(text.substring(start, end))
        }
    }
    append(text.substring(end))
}

/** Scrive dal telefono nel campo di testo selezionato sul monitor. */
@Composable
fun KeyboardPanel(target: TextTarget, onClose: () -> Unit, showRequest: Int = 0) {
    val context = LocalContext.current
    val clipboard = remember { context.getSystemService(ClipboardManager::class.java) }
    var inputView by remember { mutableStateOf<DirectInputView?>(null) }
    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    fun copy(cut: Boolean) {
        val s = target.copy(cut)
        if (s != null) {
            if (s.isEmpty()) {
                toast("Niente da copiare")
                return
            }
            clipboard.setPrimaryClip(ClipData.newPlainText("testo", s))
        }
        // Da Android 13 il sistema mostra già la conferma degli appunti.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast(if (cut) "Tagliato" else "Copiato")
    }

    fun paste() {
        val s = readClipboard(context, clipboard)
        if (s.isNullOrEmpty()) toast("Gli appunti sono vuoti") else target.paste(s)
    }

    // Tastiera diretta: niente casella di testo sul telefono. Una vista invisibile riceve la
    // tastiera di Android e manda il testo al campo sulla TV, dove si vede.
    Column(
        Modifier
            .fillMaxWidth()
            .phoneSurface(RoundedCornerShape(14.dp), PanelColor)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "⌨ Scrivi sulla TV",
                color = Color(0xFFB0B4BC),
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
            // La vista che riceve i tasti: 1 dp, invisibile, ma con il focus.
            AndroidView(
                factory = { ctx -> DirectInputView(ctx).also { inputView = it } },
                update = { it.bind(target, onClose, showRequest) },
                onRelease = { it.unbind() },
                modifier = Modifier.size(1.dp),
            )
            EditIconButton(R.drawable.ic_edit_close, "Chiudi tastiera", onClick = onClose)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val editor = inputView?.takeIf { target.fullEditor }
            if (editor != null) {
                // Campo vero: i tasti lavorano su cursore e selezione, come quelli della tastiera.
                EditIconButton(R.drawable.ic_edit_left, "Cursore a sinistra") { editor.moveCursor(forward = false) }
                EditIconButton(R.drawable.ic_edit_right, "Cursore a destra") { editor.moveCursor(forward = true) }
                EditIconButton(R.drawable.ic_edit_select_all, "Seleziona tutto") { editor.contextAction(android.R.id.selectAll) }
                EditIconButton(R.drawable.ic_edit_copy, "Copia") { editor.contextAction(android.R.id.copy) }
                EditIconButton(R.drawable.ic_edit_cut, "Taglia") { editor.contextAction(android.R.id.cut) }
                EditIconButton(R.drawable.ic_edit_paste, "Incolla") { editor.contextAction(android.R.id.paste) }
                EditIconButton(R.drawable.ic_edit_clear, "Cancella tutto", tint = Color(0xFFFF8A80)) { editor.clearAll() }
            } else {
                if (target.hasCursor) {
                    EditIconButton(R.drawable.ic_edit_left, "Cursore a sinistra") { target.moveCursor(false) }
                    EditIconButton(R.drawable.ic_edit_right, "Cursore a destra") { target.moveCursor(true) }
                    EditIconButton(R.drawable.ic_edit_select_all, "Seleziona tutto") { target.selectAll() }
                }
                EditIconButton(R.drawable.ic_edit_copy, "Copia") { copy(cut = false) }
                EditIconButton(R.drawable.ic_edit_cut, "Taglia") { copy(cut = true) }
                EditIconButton(R.drawable.ic_edit_paste, "Incolla") { paste() }
                EditIconButton(R.drawable.ic_edit_clear, "Cancella tutto", tint = Color(0xFFFF8A80)) { target.clearAll() }
            }
        }
    }
}

private fun readClipboard(context: Context, clipboard: ClipboardManager): String? {
    val clip = runCatching { clipboard.primaryClip }.getOrNull()
    return clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
}

@Composable
private fun EditIconButton(
    iconRes: Int,
    description: String,
    tint: Color = Color(0xFFD5D8DE),
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .width(38.dp)
            .height(30.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(phoneColor(Color(0xFF15161A), PhoneGlassButton))
            .border(1.dp, phoneColor(PanelBorder, PhoneGlassEdge), RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(iconRes),
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(17.dp),
        )
    }
}

/**
 * Vista senza grafica che riceve la tastiera del telefono.
 * - Campi "veri" ([TextTarget.fullEditor]: indirizzo, note, ricerca): tiene una copia del testo
 *   con cursore e selezione, così la tastiera ha suggerimenti, correzione e copia/incolla;
 *   a ogni modifica manda il testo intero al campo sulla TV.
 * - Altri campi (pagine web, app sulla TV): niente suggerimenti, ogni lettera confermata subito
 *   con [TextTarget.typeText] / [TextTarget.backspace] / [TextTarget.enter], così non se ne perde nessuna.
 */
internal class DirectInputView(context: Context) : View(context) {
    private var target: TextTarget? = null
    private var onClose: () -> Unit = {}
    private val imm = context.getSystemService(InputMethodManager::class.java)
    private val clipboard = context.getSystemService(ClipboardManager::class.java)

    /** Copia del testo del campo vero (con cursore e selezione). */
    private val buffer = SpannableStringBuilder()

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    private var shownRequest = -1
    private var showAt = 0L

    /**
     * false = tastiera PC integrata: niente tastiera di Android, i tasti arrivano da [virtualKey]
     * e [virtualText] (stessa logica dei tasti fisici).
     */
    private var systemIme = true

    /** Collega la tastiera PC integrata al campo [t] (senza la tastiera di Android). */
    fun bindVirtual(t: TextTarget, close: () -> Unit) {
        onClose = close
        val wasSystem = systemIme
        systemIme = false
        if (wasSystem) {
            // Prima c'era la tastiera di Android: non basta nasconderla, Android le lascia collegato
            // questo campo e lei si riapre da sola al primo tasto fisico (SwiftKey lo fa).
            // restartInput fa rileggere onCheckIsTextEditor (ora false): il collegamento cade.
            removeCallbacks(forceShowRunnable)
            imm.hideSoftInputFromWindow(windowToken, 0)
            imm.restartInput(this)
        }
        if (t === target) return
        target = t
        BaseInputConnection.removeComposingSpans(buffer)
        buffer.replace(0, buffer.length, if (t.fullEditor) t.text else "")
        Selection.setSelection(buffer, buffer.length)
        if (t.fullEditor) t.setSelection(buffer.length, buffer.length)
        connection = createConnection(EditorInfo())
        requestFocus()
        it.brm4t.desktopmode.desktop.DesktopSession.mouse.attach(this)
        imm.hideSoftInputFromWindow(windowToken, 0)
    }

    /** C'è un campo collegato. */
    val hasTarget: Boolean get() = target != null

    /** Tasto della tastiera PC (già con i modificatori): true = usato dal campo. */
    fun virtualKey(event: KeyEvent): Boolean = physicalKey(event)

    /** Testo della tastiera PC (lettere accentate comprese): nel campo come dalla tastiera di Android. */
    fun virtualText(s: String): Boolean {
        val ic = connection ?: return false
        val t = target ?: return false
        if (t.fullEditor) {
            // Scriviamo noi nella copia del testo, al cursore (o al posto della selezione).
            // Niente commitText: se una tastiera di Android rimasta collegata ha segnato la
            // parola come "in composizione", commitText la sostituirebbe tutta ("abc" → "c").
            BaseInputConnection.removeComposingSpans(buffer)
            val start = selStart().coerceAtMost(buffer.length)
            val end = selEnd().coerceAtMost(buffer.length)
            buffer.replace(start, end, s)
            Selection.setSelection(buffer, start + s.length)
            sync()
            return true
        }
        ic.commitText(s, 1)
        return true
    }

    /**
     * Testo prima del cursore per i suggerimenti di parole (al massimo [max] caratteri).
     * null se il campo non ci dà il suo testo (pagine web): allora la tastiera ricorda da sé
     * le lettere scritte. Con una selezione: testo vuoto (niente parola in corso).
     */
    fun textBeforeCursor(max: Int = 64): String? {
        val t = target ?: return null
        if (!t.fullEditor) return null
        val start = selStart()
        if (start != selEnd()) return ""
        return buffer.substring(maxOf(0, start - max), start.coerceAtMost(buffer.length))
    }

    /** Suggerimento scelto: cancella [count] caratteri prima del cursore e scrive [text]. */
    fun replaceBeforeCursor(count: Int, text: String): Boolean {
        val ic = connection ?: return false
        if (target == null) return false
        ic.beginBatchEdit()
        if (target?.fullEditor == true) BaseInputConnection.removeComposingSpans(buffer)
        if (count > 0) ic.deleteSurroundingText(count, 0)
        ic.commitText(text, 1)
        ic.endBatchEdit()
        return true
    }

    fun bind(t: TextTarget, close: () -> Unit, showRequest: Int) {
        // Tastiera fisica collegata: niente tastiera di Android (SwiftKey & co. si aprivano al primo
        // tasto e la finestra perdeva la cattura del mouse). I tasti vanno diretti al campo, come
        // con la tastiera PC integrata.
        if (hardwareKeyboardConnected(context)) {
            shownRequest = showRequest
            bindVirtual(t, close)
            return
        }
        onClose = close
        val wasVirtual = !systemIme
        systemIme = true
        val newTarget = t !== target
        // Tastiera fisica appena scollegata: si riparte con la tastiera di Android.
        if (!newTarget && showRequest == shownRequest && !wasVirtual) return
        shownRequest = showRequest
        if (newTarget) {
            target = t
            // Campo vero: si riparte dal suo testo, con il cursore in fondo.
            // (Per le pagine web NON leggiamo il testo: chiederlo a Gecko apre una nuova
            // connessione, Gecko richiede di nuovo la tastiera e si entra in un ciclo infinito.)
            BaseInputConnection.removeComposingSpans(buffer)
            buffer.replace(0, buffer.length, if (t.fullEditor) t.text else "")
            Selection.setSelection(buffer, buffer.length)
            if (t.fullEditor) t.setSelection(buffer.length, buffer.length)
            requestFocus()
            // Mentre si scrive il focus è qui: è questa vista a tenere il mouse esterno.
            it.brm4t.desktopmode.desktop.DesktopSession.mouse.attach(this)
            // Nuovo campo: la tastiera rilegge il tipo di campo.
            imm.restartInput(this)
        } else if (wasVirtual || !hasFocus() || !imm.isActive(this)) {
            requestFocus()
            imm.restartInput(this)
        }
        showIme()
    }

    override fun onDetachedFromWindow() {
        it.brm4t.desktopmode.desktop.DesktopSession.mouse.detach(this)
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (target != null && systemIme) {
            requestFocus()
            imm.restartInput(this)
            post(forceShowRunnable)
        }
    }

    /**
     * Mostra la tastiera di Android. La finestra del trackpad diventa focalizzabile solo ora,
     * quindi riproviamo per un attimo e appena la finestra riceve il focus.
     */
    /** Tentativi di mostrare la tastiera dopo l'ultima richiesta (sicura contro i cicli). */
    private var showAttempts = 0

    private fun showIme() {
        showAt = SystemClock.uptimeMillis()
        showAttempts = 0
        listOf(0L, 150L, 400L).forEach { delay -> postDelayed(forceShowRunnable, delay) }
    }

    private val forceShowRunnable = Runnable { forceShow() }

    private fun forceShow() {
        if (target == null || !systemIme) return
        if (SystemClock.uptimeMillis() - showAt > 1_500 || ++showAttempts > 6) return
        val hadFocus = hasFocus()
        if (!hadFocus) requestFocus()
        // Se la vista non era ancora servita da IMM (es. finestra appena diventata focalizzabile),
        // aspettiamo il frame di focus e riavviamo l'input PRIMA di mostrare la tastiera.
        if (!hadFocus || !imm.isActive(this)) {
            post {
                if (target == null) return@post
                if (!hasFocus()) requestFocus()
                if (!imm.isActive(this)) imm.restartInput(this)
                showSoftInputNow()
            }
        } else {
            showSoftInputNow()
        }
    }

    private fun showSoftInputNow() {
        imm.showSoftInput(this, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && imm.isActive(this)) {
            windowInsetsController?.show(android.view.WindowInsets.Type.ime())
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        // Mentre si scrive il focus è qui: il mouse esterno lo cattura questa vista.
        // (Anche senza campo: con la tastiera PC aperta la finestra ha il focus ma non c'è la focus sink.)
        if (hasWindowFocus) it.brm4t.desktopmode.desktop.DesktopSession.mouse.attach(this)
        if (!hasWindowFocus || target == null) return
        if (SystemClock.uptimeMillis() - showAt < 1_500) post(forceShowRunnable)
    }

    fun unbind() {
        connection = null
        // Il mouse NON si stacca qui: la vista resta nella finestra con il focus (tastiera PC aperta
        // senza campo) e continua a catturarlo. Si stacca in onDetachedFromWindow.
        removeCallbacks(forceShowRunnable)
        imm.hideSoftInputFromWindow(windowToken, 0)
        target = null
    }

    companion object {
        /**
         * C'è una tastiera fisica esterna (Bluetooth/USB) con le lettere. Non contano i tasti del
         * telefono, i controller e le tastiere virtuali.
         */
        fun hardwareKeyboardConnected(context: Context): Boolean {
            val cfg = context.resources.configuration
            if (cfg.keyboard == android.content.res.Configuration.KEYBOARD_QWERTY &&
                cfg.hardKeyboardHidden == android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO
            ) return true
            return android.view.InputDevice.getDeviceIds().any { id ->
                val d = android.view.InputDevice.getDevice(id) ?: return@any false
                !d.isVirtual && d.isExternal &&
                    d.supportsSource(android.view.InputDevice.SOURCE_KEYBOARD) &&
                    d.keyboardType == android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC
            }
        }
    }

    // Con la tastiera PC la vista non è un campo per Android: la tastiera di sistema non si apre.
    override fun onCheckIsTextEditor() = systemIme

    /** Ultima connessione data alla tastiera: i tasti fisici passano dalla sua stessa logica. */
    private var connection: InputConnection? = null

    // --- Tastiera fisica (Bluetooth/USB) ---
    // Le lettere di solito le traduce la tastiera di Android (commitText), ma Invio, frecce,
    // Canc, Tab e le scorciatoie Ctrl arrivano qui alla vista: senza questi metodi andavano persi.

    /**
     * Canc della tastiera fisica: la tastiera di Android (SwiftKey) lo consuma nella sua fase,
     * anche senza campo collegato, e non arrivava mai a onKeyDown. Lo prendiamo prima di lei.
     */
    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
        // PC scelto con KDE: la tastiera fisica va al PC (prima che SwiftKey se la prenda).
        if (it.brm4t.desktopmode.kde.KdeConnect.physicalKey(event)) return true
        // Esc fisico: esce dallo schermo intero; Win da solo: menu Start (altrimenti va avanti come sempre).
        if ((keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_META_LEFT ||
                keyCode == KeyEvent.KEYCODE_META_RIGHT) &&
            it.brm4t.desktopmode.desktop.DesktopSession.presentationHost?.windowKey(event) == true
        ) return true
        if (!systemIme && target != null &&
            (keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_FORWARD_DEL)
        ) {
            return physicalKey(event)
        }
        return super.onKeyPreIme(keyCode, event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        physicalKey(event) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        physicalKey(event) || super.onKeyUp(keyCode, event)

    private fun physicalKey(event: KeyEvent): Boolean {
        val t = target ?: return false
        // Indietro, volume, multimediali e tasti del controller restano al sistema / al pad.
        if (event.isSystem || KeyEvent.isGamepadButton(event.keyCode)) return false
        // Campo della pagina web: il tasto va intero (con i modificatori) al browser.
        if (t.hardwareKey(event)) return true
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when (event.keyCode) {
            // Esc: chiude la tastiera (annulla la modifica in corso, es. barra indirizzi).
            KeyEvent.KEYCODE_ESCAPE -> {
                onClose()
                return true
            }
            // Tab in un campo su una riga non deve diventare un carattere.
            KeyEvent.KEYCODE_TAB -> if (!t.multiline) return true
        }
        val ic = connection ?: return false
        ic.sendKeyEvent(event)
        return true
    }

    /**
     * Android chiede il collegamento a ogni focus, anche se onCheckIsTextEditor è false. Senza
     * tastiera di Android (tastiera PC o tastiera fisica) non gliene diamo: con un campo di testo
     * collegato SwiftKey & co. si aprivano da soli al primo tasto fisico (e la finestra perdeva la
     * cattura del mouse). I tasti arrivano comunque qui (onKeyDown) e usano [connection], creata
     * da [bindVirtual].
     */
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (!systemIme) {
            outAttrs.inputType = InputType.TYPE_NULL
            return null
        }
        return createConnection(outAttrs).also { connection = it }
    }

    private fun createConnection(outAttrs: EditorInfo): InputConnection {
        val t = target
        val multiline = t?.multiline == true
        outAttrs.imeOptions = (if (multiline) EditorInfo.IME_FLAG_NO_ENTER_ACTION else EditorInfo.IME_ACTION_GO) or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        if (t?.fullEditor == true) {
            outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or
                (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else 0)
            outAttrs.initialSelStart = Selection.getSelectionStart(buffer)
            outAttrs.initialSelEnd = Selection.getSelectionEnd(buffer)
            return EditorConnection()
        }
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        return DirectConnection()
    }

    private fun enter() {
        val t = target ?: return
        if (t.fullEditor) {
            val s = buffer.toString()
            if (s != t.text) t.setText(s)
        }
        if (t.enter()) {
            // Inviato: stacchiamo subito il campo. Altrimenti la tastiera, chiudendo il suo gruppo
            // di modifiche subito dopo Invio, ci rimanderebbe il testo e la barra indirizzi
            // tornerebbe "in modifica" (bordo azzurro che resta).
            target = null
            removeCallbacks(batchWatchdog)
            batchDepth = 0
            onClose()
        } else if (t.fullEditor && t.text != buffer.toString()) {
            // Il campo ha cambiato il suo testo dopo Invio (es. il Terminale svuota la riga):
            // la copia della tastiera riparte da lì, altrimenti il comando vecchio tornerebbe indietro.
            removeCallbacks(batchWatchdog)
            batchDepth = 0
            BaseInputConnection.removeComposingSpans(buffer)
            buffer.replace(0, buffer.length, t.text)
            Selection.setSelection(buffer, buffer.length)
            t.setSelection(buffer.length, buffer.length)
            if (systemIme) imm.restartInput(this)
        }
    }

    // --- Campo vero ---

    /**
     * Modifiche "a gruppo" della tastiera (beginBatchEdit/endBatchEdit): finché il gruppo è aperto
     * non aggiorniamo la TV. Se la tastiera non chiude il gruppo (es. SwiftKey che cancella
     * parole tenendo premuto, o connessione riavviata a metà) il contatore resterebbe bloccato
     * e la TV non si aggiornerebbe più: per questo c'è la sicura [batchWatchdog].
     */
    private var batchDepth = 0
    private val batchWatchdog = Runnable {
        if (batchDepth > 0) {
            batchDepth = 0
            sync()
        }
    }

    /** Token della tastiera che segue il testo con getExtractedText (SwiftKey lo usa). */
    private var extractedToken = -1

    /** Manda testo e cursore al campo sulla TV e avvisa la tastiera della nuova posizione. */
    private fun sync() {
        if (batchDepth > 0) return
        val t = target ?: return
        val s = buffer.toString()
        if (s != t.text) t.setText(s)
        val start = Selection.getSelectionStart(buffer).coerceAtLeast(0)
        val end = Selection.getSelectionEnd(buffer).coerceAtLeast(0)
        t.setSelection(minOf(start, end), maxOf(start, end))
        // Tastiera PC: la tastiera di Android non c'entra, non la avvisiamo (altrimenti potrebbe
        // rimettere la parola "in composizione" e farla sostituire alla lettera successiva).
        if (!systemIme) return
        imm.updateSelection(
            this, start, end,
            BaseInputConnection.getComposingSpanStart(buffer),
            BaseInputConnection.getComposingSpanEnd(buffer),
        )
        if (extractedToken >= 0) imm.updateExtractedText(this, extractedToken, extractedText())
    }

    private fun extractedText() = android.view.inputmethod.ExtractedText().apply {
        text = buffer.toString()
        startOffset = 0
        partialStartOffset = -1
        partialEndOffset = -1
        selectionStart = Selection.getSelectionStart(buffer).coerceAtLeast(0)
        selectionEnd = Selection.getSelectionEnd(buffer).coerceAtLeast(0)
        flags = if (target?.multiline == true) 0 else android.view.inputmethod.ExtractedText.FLAG_SINGLE_LINE
    }

    /** Ctrl+Canc indietro: cancella la parola prima del cursore (come sul PC). */
    private fun deleteWordBefore(pos: Int) {
        var i = pos
        while (i > 0 && buffer[i - 1].isWhitespace()) i--
        while (i > 0 && !buffer[i - 1].isWhitespace()) i--
        buffer.delete(i, pos)
    }

    private fun selStart() = minOf(Selection.getSelectionStart(buffer), Selection.getSelectionEnd(buffer)).coerceAtLeast(0)
    private fun selEnd() = maxOf(Selection.getSelectionStart(buffer), Selection.getSelectionEnd(buffer)).coerceAtLeast(0)

    /** Seleziona tutto / copia / taglia / incolla (dai tasti del pannello o dalla tastiera). */
    fun contextAction(id: Int): Boolean {
        val start = selStart()
        val end = selEnd()
        when (id) {
            android.R.id.selectAll -> Selection.setSelection(buffer, 0, buffer.length)
            android.R.id.copy, android.R.id.cut -> {
                if (start == end) {
                    Toast.makeText(context, "Seleziona prima del testo (es. Seleziona tutto)", Toast.LENGTH_SHORT).show()
                    return true
                }
                clipboard.setPrimaryClip(ClipData.newPlainText("testo", buffer.substring(start, end)))
                if (id == android.R.id.cut) buffer.delete(start, end)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, if (id == android.R.id.cut) "Tagliato" else "Copiato", Toast.LENGTH_SHORT).show()
                }
            }
            android.R.id.paste, android.R.id.pasteAsPlainText -> {
                val raw = readClipboard(context, clipboard)
                val s = if (target?.multiline == true) raw else raw?.replace(Regex("[\r\n]+"), " ")
                if (s.isNullOrEmpty()) {
                    Toast.makeText(context, "Gli appunti sono vuoti", Toast.LENGTH_SHORT).show()
                    return true
                }
                buffer.replace(start, end, s)
                Selection.setSelection(buffer, start + s.length)
            }
            else -> return false
        }
        BaseInputConnection.removeComposingSpans(buffer)
        sync()
        return true
    }

    fun moveCursor(forward: Boolean, extend: Boolean = false) {
        val anchor = Selection.getSelectionStart(buffer).coerceAtLeast(0)
        val focus = Selection.getSelectionEnd(buffer).coerceAtLeast(0)
        val next = if (!extend && anchor != focus) {
            // Con una selezione le frecce vanno all'inizio o alla fine della selezione.
            if (forward) maxOf(anchor, focus) else minOf(anchor, focus)
        } else if (forward) {
            if (focus < buffer.length) Character.offsetByCodePoints(buffer, focus, 1) else focus
        } else {
            if (focus > 0) Character.offsetByCodePoints(buffer, focus, -1) else focus
        }
        BaseInputConnection.removeComposingSpans(buffer)
        if (extend) Selection.setSelection(buffer, anchor, next) else Selection.setSelection(buffer, next)
        sync()
    }

    fun clearAll() {
        buffer.clear()
        Selection.setSelection(buffer, 0)
        sync()
    }

    private inner class EditorConnection : BaseInputConnection(this@DirectInputView, true) {
        init {
            // Nuova connessione: un gruppo rimasto aperto da quella vecchia non conta più.
            batchDepth = 0
            extractedToken = -1
        }

        override fun getEditable(): Editable = buffer

        override fun beginBatchEdit(): Boolean {
            batchDepth++
            removeCallbacks(batchWatchdog)
            postDelayed(batchWatchdog, 500)
            return true
        }

        override fun endBatchEdit(): Boolean {
            if (batchDepth > 0) batchDepth--
            if (batchDepth == 0) removeCallbacks(batchWatchdog)
            sync()
            return batchDepth > 0
        }

        override fun closeConnection() {
            removeCallbacks(batchWatchdog)
            batchDepth = 0
            extractedToken = -1
            super.closeConnection()
            sync()
        }

        override fun getExtractedText(
            request: android.view.inputmethod.ExtractedTextRequest?,
            flags: Int,
        ): android.view.inputmethod.ExtractedText {
            if (flags and InputConnection.GET_EXTRACTED_TEXT_MONITOR != 0) extractedToken = request?.token ?: 0
            return extractedText()
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            // Invio da tastiere che lo scrivono come testo: nei campi su una riga è "vai".
            if (target?.multiline != true && text.toString() == "\n") {
                enter()
                return true
            }
            return super.commitText(text, newCursorPosition).also { sync() }
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int) =
            super.setComposingText(text, newCursorPosition).also { sync() }

        // Con la tastiera PC nessuno deve segnare parole "in composizione" (vedi virtualText).
        override fun setComposingRegion(start: Int, end: Int) =
            if (!systemIme) true else super.setComposingRegion(start, end).also { sync() }

        override fun finishComposingText() = super.finishComposingText().also { sync() }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) =
            super.deleteSurroundingText(beforeLength, afterLength).also { sync() }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
            super.deleteSurroundingTextInCodePoints(beforeLength, afterLength).also { sync() }

        override fun setSelection(start: Int, end: Int) = super.setSelection(start, end).also { sync() }

        override fun performContextMenuAction(id: Int): Boolean = contextAction(id)

        override fun performEditorAction(actionCode: Int): Boolean {
            enter()
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            val start = selStart()
            val end = selEnd()
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> {
                    BaseInputConnection.removeComposingSpans(buffer)
                    when {
                        start != end -> buffer.delete(start, end)
                        event.isCtrlPressed || event.isAltPressed -> deleteWordBefore(start)
                        start > 0 -> buffer.delete(Character.offsetByCodePoints(buffer, start, -1), start)
                    }
                    sync()
                }
                KeyEvent.KEYCODE_FORWARD_DEL -> {
                    BaseInputConnection.removeComposingSpans(buffer)
                    when {
                        start != end -> buffer.delete(start, end)
                        end < buffer.length -> buffer.delete(end, Character.offsetByCodePoints(buffer, end, 1))
                    }
                    sync()
                }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    if (target?.multiline == true) commitText("\n", 1) else enter()
                KeyEvent.KEYCODE_DPAD_LEFT -> moveCursor(forward = false, extend = event.isShiftPressed)
                KeyEvent.KEYCODE_DPAD_RIGHT -> moveCursor(forward = true, extend = event.isShiftPressed)
                KeyEvent.KEYCODE_MOVE_HOME -> {
                    Selection.setSelection(buffer, 0)
                    sync()
                }
                KeyEvent.KEYCODE_MOVE_END -> {
                    Selection.setSelection(buffer, buffer.length)
                    sync()
                }
                else -> {
                    if (event.isCtrlPressed) {
                        when (event.keyCode) {
                            KeyEvent.KEYCODE_A -> contextAction(android.R.id.selectAll)
                            KeyEvent.KEYCODE_C -> contextAction(android.R.id.copy)
                            KeyEvent.KEYCODE_X -> contextAction(android.R.id.cut)
                            KeyEvent.KEYCODE_V -> contextAction(android.R.id.paste)
                        }
                        return true
                    }
                    val c = event.unicodeChar
                    if (c != 0) commitText(String(Character.toChars(c)), 1)
                }
            }
            return true
        }
    }

    // --- Campo remoto (pagine web, app sulla TV) ---

    private inner class DirectConnection : BaseInputConnection(this@DirectInputView, false) {
        /** Parola "in composizione" già scritta sulla TV (se la tastiera la usa comunque). */
        private var composing = ""

        /** Porta il testo scritto sulla TV da [composing] a [new] cancellando/scrivendo solo la differenza. */
        private fun replaceComposing(new: String) {
            val t = target ?: return
            val common = composing.commonPrefixWith(new).length
            repeat(composing.codePointCount(common, composing.length)) { t.backspace() }
            val add = new.substring(common)
            if (add.isNotEmpty()) t.typeText(add)
            composing = new
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            val s = text.toString()
            if (s == "\n" && composing.isEmpty()) {
                enter()
                return true
            }
            replaceComposing(s)
            composing = ""
            return true
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            replaceComposing(text.toString())
            return true
        }

        override fun finishComposingText(): Boolean {
            composing = ""
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            if (composing.isNotEmpty()) {
                replaceComposing("")
                return true
            }
            repeat(beforeLength.coerceAtMost(64)) { target?.backspace() }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action != KeyEvent.ACTION_DOWN) return true
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> deleteSurroundingText(1, 0)
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    finishComposingText()
                    enter()
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> target?.moveCursor(false)
                KeyEvent.KEYCODE_DPAD_RIGHT -> target?.moveCursor(true)
                else -> {
                    val c = event.unicodeChar
                    if (c != 0) commitText(String(Character.toChars(c)), 1)
                }
            }
            return true
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            finishComposingText()
            enter()
            return true
        }

        // Il testo vero è sulla TV: alla tastiera diciamo che il campo è vuoto.
        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence = ""
        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence = ""
    }
}
