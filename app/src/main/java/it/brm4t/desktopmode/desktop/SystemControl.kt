package it.brm4t.desktopmode.desktop

/** Una finestra di app aperta sullo schermo esterno. */
data class OpenWindow(val title: String, val packageName: String)

/** Campo di testo (di un'altra app) sul monitor in cui scrivere dal telefono. */
interface TextTarget {
    val text: String
    fun setText(text: String): Boolean
    /** Equivale al tasto Invio della tastiera. */
    fun submit(): Boolean
    /** Se true il pannello tastiera del telefono si chiude dopo Invio. */
    val closeOnSubmit: Boolean get() = false
    /** Testo su più righe (Invio = a capo, niente "invia"). */
    val multiline: Boolean get() = false
    /**
     * La tastiera PC può suggerire parole e imparare quelle scritte qui.
     * false per password e terminale.
     */
    val wordSuggestions: Boolean get() = true

    /**
     * Per i campi che non danno il loro testo (pagine web): posizione del cursore secondo il campo,
     * letta da uno stato Compose (chi la legge si aggiorna quando cambia).
     * -1 = non nota, -2 = c'è una selezione. Serve a capire se le lettere ricordate dalla
     * tastiera PC sono ancora quelle subito prima del cursore.
     */
    val caret: Int get() = -1

    // --- Tastiera diretta: i tasti del telefono arrivano uno per uno nel campo sulla TV ---

    /** Scrive [s] alla posizione del cursore (di serie: in fondo al testo). */
    fun typeText(s: String) {
        setText(text + s)
    }

    /** Cancella un carattere prima del cursore. */
    fun backspace() {
        val t = text
        if (t.isNotEmpty()) setText(t.substring(0, t.offsetByCodePoints(t.length, -1)))
    }

    /** La tastiera del telefono è stata chiusa (es. per annullare una modifica in corso). */
    fun onKeyboardClosed() {}

    /** Tasto Invio: a capo nei testi su più righe, altrimenti invia. true = chiudere la tastiera. */
    fun enter(): Boolean = if (multiline) {
        typeText("\n")
        false
    } else {
        submit() && closeOnSubmit
    }

    /** true se il campo può chiudere da solo la tastiera quando perde il focus (pagine web). */
    val closedByField: Boolean get() = false

    /**
     * Campo "vero" (testo dentro l'app: indirizzo, note, ricerca): la tastiera del telefono vede
     * testo, cursore e selezione, quindi ha suggerimenti, correzione e copia/incolla.
     * Il testo completo arriva con [setText], il cursore con [setSelection].
     */
    val fullEditor: Boolean get() = false

    /** Cursore (start == end) o selezione scelti sul telefono, da mostrare sulla TV. */
    fun setSelection(start: Int, end: Int) {}

    // --- Copia / incolla (barra della tastiera diretta) ---

    /** true = il campo ha un cursore vero (frecce e "seleziona tutto" hanno senso). */
    val hasCursor: Boolean get() = false

    /**
     * Copia (o taglia) la selezione. Ritorna il testo da mettere negli appunti, oppure null
     * se ci ha già pensato il campo. Di serie: tutto il testo del campo.
     */
    fun copy(cut: Boolean): String? {
        val t = text
        if (cut) setText("")
        return t
    }

    /** Incolla [s] alla posizione del cursore. */
    fun paste(s: String) = typeText(s)

    /** Cancella tutto il testo del campo. */
    fun clearAll() {
        setText("")
    }

    fun selectAll() {}

    /** Sposta il cursore di un carattere (frecce). */
    fun moveCursor(forward: Boolean) {}

    /**
     * Tasto di una tastiera fisica (es. Bluetooth) che la tastiera di Android non ha gestito
     * (Invio, frecce, Tab, scorciatoie Ctrl...). true = consegnato così com'è al campo,
     * con i suoi modificatori; false = lo traduce la tastiera diretta.
     */
    fun hardwareKey(event: android.view.KeyEvent): Boolean = false
}

/** Azioni di sistema disponibili quando il servizio di accessibilità è attivo. */
interface SystemControl {
    /** Indietro nell'app in primo piano sullo schermo esterno. */
    fun back()
    /** Gesto/tasto Indietro del telefono mentre si usa il trackpad: va all'app sulla TV. */
    fun backFromPhone()
    /** Mostra il desktop sullo schermo esterno. */
    fun home()
    /** Riporta il focus di input sullo schermo esterno (es. dopo aver scritto sul telefono). */
    fun focusExternalDisplay()
    /** Sposta sul telefono tutte le app aperte sullo schermo esterno. */
    fun moveAppsToPhone()
    fun systemRecents()
    fun openWindows(): List<OpenWindow>
    fun focusedTextField(): TextTarget?
}
