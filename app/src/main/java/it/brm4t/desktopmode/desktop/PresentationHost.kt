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

    /**
     * Pinch sul touchpad: uno scatto di zoom ([direction] > 0 ingrandisce, < 0 rimpicciolisce)
     * per la finestra in primo piano (pagina di FireBrowser, Foto). false = niente da ingrandire.
     */
    fun zoom(direction: Int): Boolean = false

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
