package it.brm4t.desktopmode.desktop

import android.os.Handler
import android.os.Looper
import android.view.ViewConfiguration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import java.util.concurrent.CopyOnWriteArraySet

/** Chi esegue davvero click/trascinamenti. Coordinate in pixel del display esterno. */
interface InputBackend {
    fun tap(p: Offset)
    fun longPress(p: Offset)
    fun beginDrag(p: Offset)
    fun dragTo(p: Offset)
    fun endDrag()
    fun hover(p: Offset) {}
    /** Il cursore lascia questo schermo (passa all'altro monitor). */
    fun hoverExit() {}

    /** true se sa scorrere con una rotella vera ([wheel]) invece di trascinare il contenuto. */
    val supportsWheel: Boolean get() = false

    /** Scorrimento con la rotella nel punto [p]; [delta] nel verso del trascinamento. true = fatto. */
    fun wheel(p: Offset, delta: Offset): Boolean = false

    /**
     * Pinch con due dita simulate, orizzontali, centrate in [center] e distanti [span] pixel.
     * true se l'ha iniziato: poi [pinchTo] cambia la distanza e [endPinch] alza le dita.
     */
    fun beginPinch(center: Offset, span: Float): Boolean = false
    fun pinchTo(span: Float) {}
    fun endPinch() {}
}

/**
 * Schermi accanto (Internal Apps con due monitor): il cursore li raggiunge spingendo
 * oltre il bordo, e una finestra trascinata dalla barra del titolo lo segue.
 */
interface ScreenLinks {
    /** Display (id e dimensione in pixel) attaccato al lato [side] di [displayId], o null. */
    fun neighbor(displayId: Int, side: ScreenSide): Pair<Int, IntSize>?

    /**
     * Trascinamento oltre il bordo da [from] (schermo [fromDisplay]) a [to] (schermo [toDisplay]).
     * true se una finestra passa sull'altro schermo: da lì in poi segue il cursore ([carryBy]).
     */
    fun carryAcross(fromDisplay: Int, from: Offset, toDisplay: Int, to: Offset): Boolean = false
    fun carryBy(delta: Offset) {}
    fun endCarry() {}
}

/**
 * Puntatore di un altro computer (PC collegato con KDE Connect): quando c'è, il trackpad
 * del telefono (anche quello sopra le altre app) comanda lui invece dello schermo esterno.
 * Spostamenti in pixel già moltiplicati per la velocità.
 */
interface RemotePointer {
    fun move(dx: Float, dy: Float)
    fun click()
    fun rightClick()
    /** Tasto sinistro premuto / rilasciato (trascinamento). */
    fun press()
    fun release()
    /** Rotella: dy < 0 = verso il basso (il contenuto sale), come trascinando col dito. */
    fun scroll(dx: Float, dy: Float)
}

/**
 * Pagina del browser che ha "bloccato" il mouse (Pointer Lock dei giochi: visuale in prima persona…).
 * Finché c'è, il cursore sparisce e gli spostamenti (mouse, touchpad, levetta) vanno alla pagina
 * come movimenti relativi, i tasti del mouse come pressione e rilascio separati.
 */
interface PointerLockTarget : RemotePointer {
    /** Tasto del mouse premuto/rilasciato (0 sinistro, 1 centrale, 2 destro, come in JavaScript). */
    fun button(button: Int, down: Boolean)
}

/** Chi fornisce il puntatore remoto attivo (null = niente, si comanda lo schermo esterno). */
object RemotePointers {
    @Volatile
    var current: () -> RemotePointer? = { null }
}

/**
 * Stato del cursore virtuale sullo schermo esterno.
 * Il trackpad (telefono) lo muove; le azioni vanno a:
 * - [gestureBackend]: servizio di accessibilità → funziona su TUTTE le finestre
 * - [viewBackend]: fallback, solo sulla UI del nostro desktop
 */
class CursorController(
    /** true solo per il cursore della TV: può passare al PC collegato con KDE Connect. */
    private val acceptsRemote: Boolean = false,
) {

    interface Listener {
        fun onCursorMoved(position: Offset) {}
        fun onPressedChanged(pressed: Boolean) {}
        fun onDisplayChanged(displayId: Int?) {}
    }

    var position by mutableStateOf(Offset.Zero)
        private set
    var isPressed by mutableStateOf(false)
        private set
    var displayId by mutableStateOf<Int?>(null)
        private set
    var displaySize = IntSize.Zero
        private set

    /** Impostato dal servizio di accessibilità quando è attivo. */
    var gestureBackend by mutableStateOf<InputBackend?>(null)
    /** true se il servizio disegna il cursore sopra tutte le finestre. */
    var systemCursorVisible by mutableStateOf(false)
    /** Impostato dalla DesktopActivity. */
    var viewBackend: InputBackend? = null

    /** Altri schermi raggiungibili dal bordo (null = uno solo, come sempre). */
    var links: ScreenLinks? = null

    /** Plance della Presentazione, una per display (Internal Apps con più monitor). */
    private val displayBackends = HashMap<Int, InputBackend>()

    /** true mentre una finestra trascinata è passata sull'altro schermo e segue il cursore. */
    private var carrying = false

    var pointerSpeed = BASE_POINTER_SPEED
    var scrollSpeed = BASE_SCROLL_SPEED

    private val listeners = CopyOnWriteArraySet<Listener>()
    private val handler = Handler(Looper.getMainLooper())
    private var scrollPos = Offset.Zero

    private val backend: InputBackend?
        get() = gestureBackend ?: displayId?.let { displayBackends[it] } ?: viewBackend

    fun addListener(l: Listener) = listeners.add(l)
    fun removeListener(l: Listener) = listeners.remove(l)

    fun registerBackend(displayId: Int, b: InputBackend) {
        displayBackends[displayId] = b
    }

    fun unregisterBackend(displayId: Int, b: InputBackend) {
        if (displayBackends[displayId] === b) displayBackends.remove(displayId)
    }

    fun setDisplay(id: Int?, size: IntSize) {
        if (id == displayId && size == displaySize) return
        val changed = id != displayId
        displayId = id
        displaySize = size
        applySpeed(size)
        val newPos = if (changed) Offset(size.width / 2f, size.height / 2f) else clamp(position)
        if (changed) {
            carrying = false
            listeners.forEach { it.onDisplayChanged(id) }
        }
        updatePosition(newPos)
    }

    /** Porta il cursore su un altro schermo, nel punto [p] (es. pulsante "altro schermo" del telefono). */
    fun jumpTo(id: Int, size: IntSize, p: Offset) {
        if (size == IntSize.Zero) return
        backend?.hoverExit()
        val changed = id != displayId
        displayId = id
        displaySize = size
        applySpeed(size)
        if (changed) listeners.forEach { it.onDisplayChanged(id) }
        updatePosition(clamp(p))
        backend?.hover(position)
    }

    /**
     * Tocco diretto sullo schermo [id] (auto): il cursore salta nel punto toccato, così menu del
     * tasto destro, finestra attiva e trackpad del telefono ripartono da lì. Niente "hover" sotto
     * il dito: i tocchi che seguono arrivano alla plancia come quelli veri.
     */
    fun touchAt(id: Int, size: IntSize, p: Offset) {
        jumpTo(id, size, p)
        displayBackends[id]?.hoverExit()
    }

    private fun applySpeed(size: IntSize) {
        // Velocità tarata su Full HD: su schermi più grandi (es. 4K) il cursore va più veloce.
        val scale = (size.width / 1920f).coerceAtLeast(1f)
        pointerSpeed = BASE_POINTER_SPEED * scale
        scrollSpeed = BASE_SCROLL_SPEED * scale
    }

    /**
     * Schermo accanto raggiunto spingendo oltre il bordo: (display, dimensione, punto d'arrivo).
     * Si passa solo se il cursore era GIÀ sul bordo (così la taskbar in basso resta raggiungibile).
     * Il punto d'arrivo è in proporzione lungo il bordo comune: va bene anche con risoluzioni diverse.
     */
    private fun edgeCross(raw: Offset): Triple<Int, IntSize, Offset>? {
        val id = displayId ?: return null
        val l = links ?: return null
        val maxX = (displaySize.width - 1).coerceAtLeast(1).toFloat()
        val maxY = (displaySize.height - 1).coerceAtLeast(1).toFloat()
        val side = when {
            raw.x < 0f && position.x <= 0f -> ScreenSide.LEFT
            raw.x > maxX && position.x >= maxX -> ScreenSide.RIGHT
            raw.y < 0f && position.y <= 0f -> ScreenSide.TOP
            raw.y > maxY && position.y >= maxY -> ScreenSide.BOTTOM
            else -> return null
        }
        val (nid, size) = l.neighbor(id, side) ?: return null
        if (size == IntSize.Zero) return null
        val fx = (position.x / maxX).coerceIn(0f, 1f) * (size.width - 1)
        val fy = (position.y / maxY).coerceIn(0f, 1f) * (size.height - 1)
        val p = when (side) {
            ScreenSide.LEFT -> Offset(size.width - 2f, fy)
            ScreenSide.RIGHT -> Offset(1f, fy)
            ScreenSide.TOP -> Offset(fx, size.height - 2f)
            ScreenSide.BOTTOM -> Offset(fx, 1f)
        }
        return Triple(nid, size, p)
    }

    /** Velocità effettiva: quella di base (per la risoluzione) × quella scelta dall'utente. */
    private val speed: Float get() = pointerSpeed * DisplaySettings.pointerSpeed

    /** Pagina del browser con il mouse bloccato (impostato da FireBrowser), null = nessuna. */
    var pointerLock by mutableStateOf<PointerLockTarget?>(null)

    /** Blocco del mouse in vigore (col PC scelto in KDE il mouse va al PC, non alla pagina). */
    val activeLock: PointerLockTarget?
        get() = if (acceptsRemote && RemotePointers.current() == null) pointerLock else null

    /** Puntatore remoto attivo (PC con KDE Connect o pagina col mouse bloccato), null = schermo esterno. */
    private val remote: RemotePointer?
        get() = if (acceptsRemote) RemotePointers.current() ?: pointerLock else null

    /** Spostamento per il puntatore remoto: la pagina bloccata usa la velocità del trackpad, il PC quella di KDE. */
    private fun remoteDelta(r: RemotePointer, delta: Offset, userSpeed: Float?): Offset =
        if (r === pointerLock) delta * (if (userSpeed != null) pointerSpeed * userSpeed else speed)
        else delta * BASE_POINTER_SPEED * (userSpeed ?: DisplaySettings.kdePointerSpeed)

    /** Rotella accumulata per il PC: si manda a scatti, non a ogni movimento del dito. */
    private var remoteScroll = Offset.Zero

    /**
     * Sposta il cursore. [userSpeed] = sensibilità da usare al posto di quella scelta per il
     * trackpad (il touchpad sopra le altre app ha la sua e non deve sommarsi a questa).
     */
    fun moveBy(delta: Offset, userSpeed: Float? = null) {
        remote?.let {
            val d = remoteDelta(it, delta, userSpeed)
            it.move(d.x, d.y)
            return
        }
        if (displaySize == IntSize.Zero) return
        val raw = position + delta * (if (userSpeed != null) pointerSpeed * userSpeed else speed)
        val cross = edgeCross(raw)
        if (cross != null) {
            jumpTo(cross.first, cross.second, cross.third)
            return
        }
        updatePosition(clamp(raw))
        backend?.hover(position)
    }

    fun click() {
        remote?.let { it.click(); return }
        backend?.tap(position)
        updatePressed(true)
        handler.postDelayed({ updatePressed(false) }, 120)
    }

    /** "Tasto destro": simulato come pressione prolungata. */
    fun secondaryClick() {
        remote?.let { it.rightClick(); return }
        backend?.longPress(position)
        updatePressed(true)
        handler.postDelayed({ updatePressed(false) }, ViewConfiguration.getLongPressTimeout() + 150L)
    }

    /** Trascinamento (es. spostare una finestra dalla barra del titolo). */
    fun beginDrag() {
        remote?.let { it.press(); return }
        updatePressed(true)
        backend?.beginDrag(position)
    }

    fun dragBy(delta: Offset) {
        remote?.let {
            val d = remoteDelta(it, delta, null)
            it.move(d.x, d.y)
            return
        }
        val d = delta * speed
        if (carrying) {
            // La finestra è già sull'altro schermo: la muoviamo noi insieme al cursore.
            val before = position
            updatePosition(clamp(position + d))
            links?.carryBy(position - before)
            return
        }
        val raw = position + d
        val cross = edgeCross(raw)
        val from = displayId
        if (cross != null && from != null &&
            links?.carryAcross(from, position, cross.first, cross.third) == true
        ) {
            // Il trascinamento sullo schermo di partenza finisce qui; la finestra segue il cursore.
            backend?.endDrag()
            carrying = true
            jumpTo(cross.first, cross.second, cross.third)
            return
        }
        updatePosition(clamp(raw))
        backend?.dragTo(position)
    }

    fun endDrag() {
        remote?.let { it.release(); return }
        if (carrying) {
            carrying = false
            links?.endCarry()
        } else {
            backend?.endDrag()
        }
        updatePressed(false)
    }

    /** true durante uno scorrimento fatto con la rotella vera (Shizuku) invece che trascinando. */
    private var wheelScroll = false

    fun beginScroll() {
        remoteScroll = Offset.Zero
        if (remote != null) return
        scrollPos = position
        wheelScroll = backend?.supportsWheel == true
        if (!wheelScroll) backend?.beginDrag(scrollPos)
    }

    fun scrollBy(delta: Offset) {
        remote?.let {
            remoteScroll += delta * BASE_SCROLL_SPEED * DisplaySettings.kdeScrollSpeed
            // Uno scatto di rotella ogni ~20 px di dito (su X11 conta solo la direzione).
            if (kotlin.math.abs(remoteScroll.y) >= REMOTE_SCROLL_STEP || kotlin.math.abs(remoteScroll.x) >= REMOTE_SCROLL_STEP) {
                it.scroll(remoteScroll.x, remoteScroll.y)
                remoteScroll = Offset.Zero
            }
            return
        }
        val s = scrollSpeed * DisplaySettings.scrollSpeed
        if (wheelScroll && backend?.wheel(position, delta * s) == true) return
        scrollPos = clamp(scrollPos + delta * s)
        backend?.dragTo(scrollPos)
    }

    fun endScroll() {
        if (remote != null) {
            remoteScroll = Offset.Zero
            return
        }
        if (wheelScroll) wheelScroll = false else backend?.endDrag()
    }

    /** Plancia che sta ricevendo il pinch in corso (sempre quella del monitor, mai l'accessibilità). */
    private var pinchBackend: InputBackend? = null

    /** Pinch continuo (pagina del browser): due dita simulate attorno a [center]. */
    fun beginPinch(center: Offset, span: Float): Boolean {
        endPinch()
        if (remote != null) return false
        val b = displayId?.let { displayBackends[it] } ?: viewBackend ?: return false
        if (!b.beginPinch(center, span)) return false
        pinchBackend = b
        return true
    }

    fun pinchTo(span: Float) {
        pinchBackend?.pinchTo(span)
    }

    fun endPinch() {
        pinchBackend?.endPinch()
        pinchBackend = null
    }

    private fun updatePosition(p: Offset) {
        position = p
        listeners.forEach { it.onCursorMoved(p) }
    }

    private fun updatePressed(pressed: Boolean) {
        isPressed = pressed
        listeners.forEach { it.onPressedChanged(pressed) }
    }

    private companion object {
        const val BASE_POINTER_SPEED = 1.8f
        const val BASE_SCROLL_SPEED = 1.5f
        const val REMOTE_SCROLL_STEP = 20f
    }

    private fun clamp(p: Offset) = Offset(
        p.x.coerceIn(0f, (displaySize.width - 1).coerceAtLeast(0).toFloat()),
        p.y.coerceIn(0f, (displaySize.height - 1).coerceAtLeast(0).toFloat()),
    )
}
