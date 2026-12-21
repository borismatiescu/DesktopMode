package it.brm4t.desktopmode.desktop

import android.view.KeyEvent

/** Come usare lo schermo esterno. */
enum class CastMode {
    /** "External Apps": le app vere del telefono si aprono sulla TV (solo schermi compatibili). */
    APPS,

    /** "Internal Apps": plancia disegnata da noi + app interne (browser…): funziona su tutti gli schermi. */
    PRESENTATION,
}

/** Tasti multimediali del trackpad (anche a schermo bloccato). */
enum class MediaAction { PREVIOUS, PLAY_PAUSE, NEXT, MUTE, VOLUME_DOWN, VOLUME_UP }

/**
 * Zoom dalla tastiera fisica, come sul PC: Ctrl + / Ctrl − / Ctrl 0, e Ctrl + rotella
 * (mouse esterno o scorrimento a due dita sul touchpad tenendo premuto Ctrl).
 */
object ZoomShortcuts {
    /** Ctrl della tastiera fisica tenuto premuto. */
    @Volatile
    var ctrlHeld = false
        private set

    /** Da chiamare con ogni tasto della tastiera fisica. true = usato per lo zoom (non va oltre). */
    fun onKey(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> {
                ctrlHeld = event.action == KeyEvent.ACTION_DOWN
                return false
            }
        }
        if (!event.isCtrlPressed || event.isAltPressed) return false
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> 1
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> -1
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> 0
            else -> return false
        }
        val host = DesktopSession.presentationHost ?: return false
        if (event.action != KeyEvent.ACTION_DOWN) return true
        return host.zoom(direction)
    }

    /** Ctrl + rotella: [steps] scatti (> 0 ingrandisce). true = usata per lo zoom. */
    fun wheel(steps: Int, ctrl: Boolean = ctrlHeld): Boolean {
        if (!ctrl || steps == 0) return false
        val host = DesktopSession.presentationHost ?: return false
        host.zoom(steps)
        return true
    }
}

/** Comandi del trackpad quando sulla TV c'è la Presentazione. */
interface PresentationHost {
    fun back()
    fun home()
    fun toggleWindows()
    fun focusedTextField(): TextTarget?
    /** Tasto Tastiera: trova cosa scrivere (campo della pagina, nota, ricerca) e apre la tastiera. */
    fun openKeyboard()
    /** Tasto freccia (es. dal controller): true se l'app in primo piano l'ha usato. */
    fun arrowKey(event: KeyEvent): Boolean = false
    /** Play/pausa del video in primo piano (browser o Lettore). */
    fun playPause() {}

    /**
     * Tasto multimediale del telefono (play/pausa, ±10 s) per il browser o il Lettore.
     * false se nessuna app interna lo può usare (si passa all'app musicale del telefono).
     */
    fun mediaAction(action: MediaAction): Boolean = false

    /** Video/audio delle app interne (browser o Lettore) per la barra di avanzamento e la notifica. */
    fun media(): MediaEntry? = null

    /**
     * Pinch sul touchpad: uno scatto di zoom ([direction] > 0 ingrandisce, < 0 rimpicciolisce)
     * per la finestra in primo piano (pagina di FireBrowser, Foto). false = niente da ingrandire.
     */
    fun zoom(direction: Int): Boolean = false

    /**
     * Pinch continuo sul touchpad: true se la finestra in primo piano lo usa (pagina del browser, Foto).
     * Poi [pinchUpdate] riceve la scala rispetto all'inizio (1 = dita alla distanza iniziale).
     */
    fun pinchBegin(): Boolean = false
    fun pinchUpdate(scale: Float) {}
    fun pinchEnd() {}

    /**
     * Tastiera PC integrata appena aperta: il campo già attivo sul monitor (null = nessuno,
     * i tasti vanno alla finestra in primo piano). Non entra in modifica della barra indirizzi.
     */
    fun pcKeyboardTarget(): TextTarget? = focusedTextField()

    /** Tastiera fisica: Alt+Tab e Win + frecce per le finestre. true = tasto usato. */
    fun windowKey(event: KeyEvent): Boolean = false

    /**
     * Tastiera fisica a pannello tastiera chiuso, dopo [windowKey]: alla pagina del browser (giochi web,
     * tasti tenuti premuti) o ai giochi interni (WASD, E, Q…). true = tasto usato.
     */
    fun keyboardKey(event: KeyEvent): Boolean = false

    /** Rilascia i tasti fisici rimasti premuti nella pagina o nel gioco e sblocca il mouse. */
    fun releaseHeldKeys() {}

    // --- Due monitor (desktop esteso) ---

    /** Monitor con la plancia (1 = come sempre). */
    val screenCount: Int get() = 1
    /** Schermo dove si trova il cursore: 1 o 2. */
    val activeScreenNumber: Int get() = 1
    /** Porta il cursore sull'altro monitor. */
    fun switchScreen() {}
    /** Sposta la finestra in primo piano sull'altro monitor. */
    fun moveWindowToOtherScreen() {}
}
