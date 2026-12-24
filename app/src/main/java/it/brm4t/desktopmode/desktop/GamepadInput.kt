package it.brm4t.desktopmode.desktop

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.ui.geometry.Offset
import it.brm4t.desktopmode.presentation.BrowserGamePad
import it.brm4t.desktopmode.presentation.GameButton
import it.brm4t.desktopmode.presentation.InternalGame
import it.brm4t.desktopmode.presentation.PresentationController
import kotlin.math.abs
import kotlin.math.max

/** Velocità massima del cursore con la levetta tutta piegata (pixel del telefono al secondo). */
private const val STICK_MAX_SPEED = 900f
/** Zona morta minima della levetta (le levette usurate "derivano"). */
private const val STICK_DEADZONE = 0.15f
/** Zona morta delle levette del pad sul telefono (il joystick touch non ha rumore). */
private const val VIRTUAL_DEADZONE = 0.08f
private const val TICK_MS = 16L
/** Grilletto: premuto oltre PRESS, rilasciato sotto RELEASE (isteresi, niente doppi clic). */
private const val TRIGGER_PRESS = 0.5f
private const val TRIGGER_RELEASE = 0.3f
/** Frecce tenute premute: prima ripetizione dopo REPEAT_DELAY, poi ogni REPEAT_MS. */
private const val REPEAT_DELAY_MS = 400L
private const val REPEAT_MS = 80L
/** Levetta sinistra tutta piegata: scorrimento in pixel al secondo. */
private const val SCROLL_MAX_SPEED = 2200f
/** Oltre questo percorso chiudiamo il gesto di scorrimento e ne apriamo un altro (non arriva al bordo). */
private const val SCROLL_GESTURE_MAX = 400f
/** Frecce fuori dal browser: scorrimento di tanti pixel per pressione. */
private const val ARROW_SCROLL = 120f
/** Movimento minimo (pixel) col grilletto premuto per trasformare il clic in trascinamento. */
private const val DRAG_SLOP = 6f
/** Browser in modalità gioco: Select tenuto premuto per tanti ms = esci dalla modalità gioco. */
private const val SELECT_HOLD_MS = 900L

/**
 * Controller in modalità Internal Apps (Presentazione):
 * - levetta destra = muove il cursore (sinistra come riserva se il controller non ha la destra)
 * - levetta sinistra = scorre
 * - croce direzionale = frecce (al browser; altrove scorre)
 * - A / RT = clic sinistro (tenuto + levetta = trascina), RB = clic destro
 * - X = play/pausa, Y = tastiera, B = Indietro
 * - Start = menu app, Select = mostra il desktop
 * - LB = sposta la finestra in primo piano sull'altro monitor (solo con due monitor)
 *
 * Gli eventi arrivano alla finestra con il focus (focus sink del trackpad o pannello tastiera).
 *
 * Con un gioco interno in primo piano (Tondino, Curva) i comandi vanno al gioco ([InternalGame]):
 * levette e croce come movimento, A/X/Y/LB/RB/LT/RT come pulsanti del gioco, Start = pausa,
 * B = Indietro (il gioco decide: pausa, chiude un menu… poi riduce), Select = desktop.
 *
 * Con FireBrowser in "modalità gioco" ([BrowserGamePad]): se la pagina usa il controller
 * (Gamepad API) gli eventi passano a Gecko così come sono; altrimenti diventano tasti
 * (frecce, Spazio, X, Z, C, Shift, Ctrl, Invio, Esc), con levetta destra + RT/LT come mouse.
 */
class GamepadInput(
    private val cursor: CursorController,
    /** Plancia che riceve i comandi (null = controller ignorato). Di serie: quella dei monitor in Presentazione. */
    private val hostOf: () -> PresentationHost? = {
        DesktopSession.presentationHost?.takeIf { DesktopSession.effectiveMode == CastMode.PRESENTATION }
    },
    /** B = Indietro. Di serie: come il tasto Indietro del telefono col monitor. */
    private val back: () -> Unit = { DesktopSession.backFromPhone() },
) {

    private val handler = Handler(Looper.getMainLooper())

    private var stickX = 0f
    private var stickY = 0f
    private var scrollX = 0f
    private var scrollY = 0f
    private var scrolling = false
    private var scrollTravel = 0f
    private var lastTick = 0L
    private var ticking = false

    private var leftDown = false
    private var dragging = false
    private var pressTravel = 0f

    /** Freccia tenuta premuta (dalla croce come tasto o come "hat"), per la ripetizione. */
    private var heldArrow = 0
    private var heldDownTime = 0L
    private var hatX = 0
    private var hatY = 0

    private val host: PresentationHost?
        get() = hostOf()

    /** Tasto dal controller. true = consumato. */
    fun onKey(e: KeyEvent): Boolean {
        if (!isGamepad(e.source, e.device, e.keyCode) || host == null) return false
        activeGame()?.let { g -> return if (g is BrowserGamePad) browserKey(g, e) else gameKey(g, e) }
        val down = e.action == KeyEvent.ACTION_DOWN
        val up = e.action == KeyEvent.ACTION_UP
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                // La ripetizione la facciamo noi (alcuni controller non la mandano).
                if (down && e.repeatCount == 0) pressArrow(e.keyCode)
                if (up && heldArrow == e.keyCode) releaseArrow()
            }
            KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_A -> {
                if (down && e.repeatCount == 0) primary(true, fromAxis = false)
                if (up) primary(false)
            }
            KeyEvent.KEYCODE_BUTTON_R1 -> if (up) cursor.secondaryClick()
            // Due monitor: LB sposta la finestra in primo piano sull'altro schermo.
            KeyEvent.KEYCODE_BUTTON_L1 -> {
                if ((host?.screenCount ?: 1) < 2) return false
                if (up) host?.moveWindowToOtherScreen()
            }
            KeyEvent.KEYCODE_BUTTON_X -> if (up) host?.playPause()
            KeyEvent.KEYCODE_BUTTON_Y -> if (up) host?.openKeyboard()
            KeyEvent.KEYCODE_BUTTON_B -> if (up) back()
            KeyEvent.KEYCODE_BUTTON_START -> if (up) host?.toggleWindows()
            KeyEvent.KEYCODE_BUTTON_SELECT -> if (up) host?.home()
            // Croce/stick premuti e altri tasti "centrali" del pad: non devono fare altro.
            KeyEvent.KEYCODE_DPAD_CENTER -> Unit
            else -> return false
        }
        return true
    }

    /** Levette, grilletti e croce "hat". true = consumato. */
    fun onMotion(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_MOVE) return false
        if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || host == null) return false
        activeGame()?.let { g ->
            if (g is BrowserGamePad) browserMotion(g, e) else gameMotion(g, e)
            return true
        }
        val dev = e.device

        // Levetta destra (Z/RZ è lo standard Android); se manca usiamo la sinistra.
        val hasRight = dev?.getMotionRange(MotionEvent.AXIS_RZ, e.source) != null
        stickX = axis(e, if (hasRight) MotionEvent.AXIS_Z else MotionEvent.AXIS_X)
        stickY = axis(e, if (hasRight) MotionEvent.AXIS_RZ else MotionEvent.AXIS_Y)
        // Levetta sinistra = scorrimento (solo se la destra muove il cursore).
        scrollX = if (hasRight) axis(e, MotionEvent.AXIS_X) else 0f
        scrollY = if (hasRight) axis(e, MotionEvent.AXIS_Y) else 0f
        if (scrollX == 0f && scrollY == 0f) stopScroll()
        if ((stickX != 0f || stickY != 0f || scrollX != 0f || scrollY != 0f) && !ticking) {
            ticking = true
            lastTick = SystemClock.uptimeMillis()
            handler.postDelayed(tick, TICK_MS)
        }

        // Grilletto destro analogico (RTRIGGER o GAS a seconda del controller).
        val rt = max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
        if (!leftDown && rt > TRIGGER_PRESS) primary(true, fromAxis = true)
        else if (leftDown && rt < TRIGGER_RELEASE && rtFromAxis) primary(false)

        // Croce come "hat" (molti controller la mandano così invece che come tasti).
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X).let { if (it > 0.5f) 1 else if (it < -0.5f) -1 else 0 }
        val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y).let { if (it > 0.5f) 1 else if (it < -0.5f) -1 else 0 }
        if (hx != hatX || hy != hatY) {
            hatX = hx
            hatY = hy
            val code = when {
                hy < 0 -> KeyEvent.KEYCODE_DPAD_UP
                hy > 0 -> KeyEvent.KEYCODE_DPAD_DOWN
                hx < 0 -> KeyEvent.KEYCODE_DPAD_LEFT
                hx > 0 -> KeyEvent.KEYCODE_DPAD_RIGHT
                else -> 0
            }
            if (code != heldArrow) {
                releaseArrow()
                if (code != 0) pressArrow(code)
            }
        }
        return true
    }

    // --- Pad del telefono usato come controller (navigazione del desktop) ---

    /** Tasto del pad sul telefono: passa per la stessa logica del controller vero. */
    fun virtualKey(code: Int, down: Boolean) {
        val now = SystemClock.uptimeMillis()
        val ev = KeyEvent(
            now, now, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code, 0, 0,
            android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_GAMEPAD,
        )
        onKey(ev)
    }

    /** Levette del pad sul telefono (-1..1): destra = cursore, sinistra = scorrimento, come il controller vero. */
    fun virtualSticks(left: Offset, right: Offset) {
        if (host == null) return
        fun curve(v: Float): Float {
            if (abs(v) < VIRTUAL_DEADZONE) return 0f
            val n = (abs(v) - VIRTUAL_DEADZONE) / (1f - VIRTUAL_DEADZONE)
            return Math.copySign(n * n, v)
        }
        stickX = curve(right.x)
        stickY = curve(right.y)
        scrollX = curve(left.x)
        scrollY = curve(left.y)
        if (scrollX == 0f && scrollY == 0f) stopScroll()
        if ((stickX != 0f || stickY != 0f || scrollX != 0f || scrollY != 0f) && !ticking) {
            ticking = true
            lastTick = SystemClock.uptimeMillis()
            handler.postDelayed(tick, TICK_MS)
        }
    }

    /** Esc: all'app in primo piano (pagina web, gioco); se nessuna lo usa, Indietro. */
    fun escape() {
        val h = host ?: return
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0)
        if (h.arrowKey(down)) {
            h.arrowKey(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0))
        } else {
            h.back()
        }
    }

    /** true se il grilletto è stato premuto dall'asse (così il rilascio lo decide l'asse). */
    private var rtFromAxis = false

    private fun axis(e: MotionEvent, axis: Int): Float {
        val v = e.getAxisValue(axis)
        val flat = e.device?.getMotionRange(axis, e.source)?.flat ?: 0f
        val dead = max(flat, STICK_DEADZONE)
        if (abs(v) < dead) return 0f
        // Riportiamo 0..1 fuori dalla zona morta, poi curva al quadrato: precisi da vicino, veloci a fondo.
        val n = (abs(v) - dead) / (1f - dead)
        return Math.copySign(n * n, v)
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastTick).coerceIn(1, 50) / 1000f
            lastTick = now
            val moving = stickX != 0f || stickY != 0f
            val scrollingNow = (scrollX != 0f || scrollY != 0f) && !leftDown
            if (!moving && !scrollingNow || host == null) {
                stopScroll()
                ticking = false
                return
            }
            handler.postDelayed(this, TICK_MS)
            if (scrollingNow) scrollStep(dt)
            if (!moving) return
            val delta = Offset(stickX, stickY) * (STICK_MAX_SPEED * dt)
            if (leftDown) {
                if (!dragging) {
                    pressTravel += abs(delta.x) + abs(delta.y)
                    if (pressTravel >= DRAG_SLOP) {
                        dragging = true
                        cursor.beginDrag()
                    }
                }
                if (dragging) cursor.dragBy(delta) else cursor.moveBy(delta)
            } else {
                cursor.moveBy(delta)
            }
        }
    }

    /** Levetta giù = pagina giù = come trascinare il dito verso l'alto. */
    private fun scrollStep(dt: Float) {
        val d = Offset(-scrollX, -scrollY) * (SCROLL_MAX_SPEED * dt)
        if (!scrolling) {
            scrolling = true
            scrollTravel = 0f
            cursor.beginScroll()
        }
        cursor.scrollBy(d)
        scrollTravel += abs(d.x) + abs(d.y)
        if (scrollTravel > SCROLL_GESTURE_MAX) {
            cursor.endScroll()
            cursor.beginScroll()
            scrollTravel = 0f
        }
    }

    private fun stopScroll() {
        if (!scrolling) return
        scrolling = false
        cursor.endScroll()
    }

    private fun primary(press: Boolean, fromAxis: Boolean = false) {
        if (press) {
            if (leftDown) return
            stopScroll()
            leftDown = true
            dragging = false
            pressTravel = 0f
            rtFromAxis = fromAxis
        } else {
            if (!leftDown) return
            leftDown = false
            if (dragging) cursor.endDrag() else cursor.click()
            dragging = false
        }
    }

    // --- Frecce ---

    private fun pressArrow(code: Int) {
        releaseArrow()
        heldArrow = code
        heldDownTime = SystemClock.uptimeMillis()
        sendArrow(code, KeyEvent.ACTION_DOWN, 0)
        handler.postDelayed(repeat, REPEAT_DELAY_MS)
    }

    private fun releaseArrow() {
        val code = heldArrow
        if (code == 0) return
        heldArrow = 0
        handler.removeCallbacks(repeat)
        sendArrow(code, KeyEvent.ACTION_UP, 0)
    }

    private var repeatCount = 0

    private val repeat: Runnable = object : Runnable {
        override fun run() {
            val code = heldArrow
            if (code == 0 || host == null) return
            sendArrow(code, KeyEvent.ACTION_DOWN, ++repeatCount)
            handler.postDelayed(this, REPEAT_MS)
        }
    }

    private fun sendArrow(code: Int, action: Int, repeat: Int) {
        if (action == KeyEvent.ACTION_DOWN && repeat == 0) repeatCount = 0
        val ev = KeyEvent(heldDownTime, SystemClock.uptimeMillis(), action, code, repeat)
        if (host?.arrowKey(ev) == true) return
        // Nessuna app che usa le frecce: scorriamo sotto al cursore.
        if (action != KeyEvent.ACTION_DOWN) return
        val d = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> Offset(0f, ARROW_SCROLL)
            KeyEvent.KEYCODE_DPAD_DOWN -> Offset(0f, -ARROW_SCROLL)
            KeyEvent.KEYCODE_DPAD_LEFT -> Offset(ARROW_SCROLL, 0f)
            else -> Offset(-ARROW_SCROLL, 0f)
        }
        cursor.beginScroll()
        cursor.scrollBy(d)
        cursor.endScroll()
    }

    // --- Gioco in primo piano ---

    private var gameMode = false
    private var gameRt = false
    private var gameLt = false
    private var lastGame: InternalGame? = null

    /** Gioco che riceve i comandi; al passaggio cursore↔gioco rilascia quello che era premuto. */
    private fun activeGame(): InternalGame? {
        val g = (host as? PresentationController)?.activeGame
        // Uscendo dalla modalità gioco del browser: nessun tasto deve restare premuto nella pagina.
        if (g !== lastGame) {
            (lastGame as? BrowserGamePad)?.releaseAll()
            cancelSelect()
            lastGame = g
        }
        if (g != null && !gameMode) {
            gameMode = true
            gameRt = false
            gameLt = false
            releaseCursorInputs()
        } else if (g == null && gameMode) {
            gameMode = false
            hatX = 0
            hatY = 0
        }
        return g
    }

    private fun releaseCursorInputs() {
        stickX = 0f
        stickY = 0f
        scrollX = 0f
        scrollY = 0f
        stopScroll()
        releaseArrow()
        hatX = 0
        hatY = 0
        if (leftDown) {
            leftDown = false
            if (dragging) cursor.endDrag()
            dragging = false
        }
    }

    private fun gameKey(g: InternalGame, e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val first = down && e.repeatCount == 0
        val up = e.action == KeyEvent.ACTION_UP
        val button = when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> GameButton.A
            KeyEvent.KEYCODE_BUTTON_X -> GameButton.X
            KeyEvent.KEYCODE_BUTTON_Y -> GameButton.Y
            KeyEvent.KEYCODE_BUTTON_L1 -> GameButton.L1
            KeyEvent.KEYCODE_BUTTON_R1 -> GameButton.R1
            KeyEvent.KEYCODE_BUTTON_L2 -> GameButton.L2
            KeyEvent.KEYCODE_BUTTON_R2 -> GameButton.R2
            else -> null
        }
        if (button != null) {
            // Solo pressione (non le ripetizioni automatiche) e rilascio.
            if (first) g.onButton(button, true) else if (up) g.onButton(button, false)
            return true
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> g.keyUp = down
            KeyEvent.KEYCODE_DPAD_DOWN -> g.keyDown = down
            KeyEvent.KEYCODE_DPAD_LEFT -> g.keyLeft = down
            KeyEvent.KEYCODE_DPAD_RIGHT -> g.keyRight = down
            KeyEvent.KEYCODE_BUTTON_START -> if (first) g.togglePause()
            KeyEvent.KEYCODE_BUTTON_B -> if (up) back()
            KeyEvent.KEYCODE_BUTTON_SELECT -> if (up) host?.home()
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR -> Unit
            else -> return false
        }
        return true
    }

    private fun gameMotion(g: InternalGame, e: MotionEvent) {
        val hasRight = e.device?.getMotionRange(MotionEvent.AXIS_RZ, e.source) != null
        g.padMove = Offset(gameAxis(e, MotionEvent.AXIS_X), gameAxis(e, MotionEvent.AXIS_Y))
        g.padAim = if (hasRight) Offset(gameAxis(e, MotionEvent.AXIS_Z), gameAxis(e, MotionEvent.AXIS_RZ)) else Offset.Zero

        // Grilletti analogici come pulsanti RT/LT (con isteresi: niente doppie pressioni).
        val rt = max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
        if (!gameRt && rt > TRIGGER_PRESS) {
            gameRt = true
            g.onButton(GameButton.R2, true)
        } else if (gameRt && rt < TRIGGER_RELEASE) {
            gameRt = false
            g.onButton(GameButton.R2, false)
        }
        val lt = max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE))
        if (!gameLt && lt > TRIGGER_PRESS) {
            gameLt = true
            g.onButton(GameButton.L2, true)
        } else if (gameLt && lt < TRIGGER_RELEASE) {
            gameLt = false
            g.onButton(GameButton.L2, false)
        }

        // Croce come "hat": aggiorniamo solo quando cambia (altri controller la mandano come tasti).
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X).let { if (it > 0.5f) 1 else if (it < -0.5f) -1 else 0 }
        val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y).let { if (it > 0.5f) 1 else if (it < -0.5f) -1 else 0 }
        if (hx != hatX || hy != hatY) {
            hatX = hx
            hatY = hy
            g.keyLeft = hx < 0
            g.keyRight = hx > 0
            g.keyUp = hy < 0
            g.keyDown = hy > 0
        }
    }

    // --- FireBrowser in modalità gioco ---

    /** Select tenuto premuto: esce dalla modalità gioco (se si rilascia prima è un Esc). */
    private var selectHold: Runnable? = null

    private fun cancelSelect() {
        selectHold?.let { handler.removeCallbacks(it) }
        selectHold = null
    }

    /**
     * La pagina usa il controller vero (Gamepad API)? Allora l'evento va a Gecko così com'è.
     * Gecko accetta gli eventi solo mentre una pagina sta leggendo i controller.
     */
    private fun nativeKey(e: KeyEvent): Boolean =
        runCatching { org.mozilla.gecko.AndroidGamepadManager.handleKeyEvent(e) }.getOrDefault(false)

    private fun nativeMotion(e: MotionEvent): Boolean =
        runCatching { org.mozilla.gecko.AndroidGamepadManager.handleMotionEvent(e) }.getOrDefault(false)

    private fun browserKey(g: BrowserGamePad, e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val first = down && e.repeatCount == 0
        val up = e.action == KeyEvent.ACTION_UP
        // Il sito riceve un controller: ogni tasto va al pulsante corrispondente del controller virtuale.
        if (g.gamepadMode) {
            val index = when (e.keyCode) {
                KeyEvent.KEYCODE_BUTTON_A -> 0
                KeyEvent.KEYCODE_BUTTON_B -> 1
                KeyEvent.KEYCODE_BUTTON_X -> 2
                KeyEvent.KEYCODE_BUTTON_Y -> 3
                KeyEvent.KEYCODE_BUTTON_L1 -> 4
                KeyEvent.KEYCODE_BUTTON_R1 -> 5
                KeyEvent.KEYCODE_BUTTON_L2 -> 6
                KeyEvent.KEYCODE_BUTTON_R2 -> 7
                KeyEvent.KEYCODE_BUTTON_SELECT -> 8
                KeyEvent.KEYCODE_BUTTON_START -> 9
                KeyEvent.KEYCODE_BUTTON_THUMBL -> 10
                KeyEvent.KEYCODE_BUTTON_THUMBR -> 11
                KeyEvent.KEYCODE_DPAD_UP -> 12
                KeyEvent.KEYCODE_DPAD_DOWN -> 13
                KeyEvent.KEYCODE_DPAD_LEFT -> 14
                KeyEvent.KEYCODE_DPAD_RIGHT -> 15
                KeyEvent.KEYCODE_BUTTON_MODE -> 16
                else -> -1
            }
            if (index < 0) return false
            // Select tenuto premuto esce comunque dalla modalità gioco.
            if (e.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) {
                if (first) {
                    cancelSelect()
                    val r = Runnable {
                        selectHold = null
                        g.exit()
                    }
                    selectHold = r
                    handler.postDelayed(r, SELECT_HOLD_MS)
                } else if (up) {
                    cancelSelect()
                }
            }
            if (first || up) g.setVButton(index, if (down) 1f else 0f)
            return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT) {
            if (first) {
                cancelSelect()
                val r = Runnable {
                    selectHold = null
                    g.exit()
                }
                selectHold = r
                handler.postDelayed(r, SELECT_HOLD_MS)
            } else if (up && selectHold != null) {
                cancelSelect()
                g.tap(KeyEvent.KEYCODE_ESCAPE)
            }
            return true
        }
        if (nativeKey(e)) return true
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> g.keyUp = down
            KeyEvent.KEYCODE_DPAD_DOWN -> g.keyDown = down
            KeyEvent.KEYCODE_DPAD_LEFT -> g.keyLeft = down
            KeyEvent.KEYCODE_DPAD_RIGHT -> g.keyRight = down
            KeyEvent.KEYCODE_BUTTON_A -> if (first || up) g.onButton(GameButton.A, down)
            KeyEvent.KEYCODE_BUTTON_X -> if (first || up) g.onButton(GameButton.X, down)
            KeyEvent.KEYCODE_BUTTON_Y -> if (first || up) g.onButton(GameButton.Y, down)
            KeyEvent.KEYCODE_BUTTON_L1 -> if (first || up) g.onButton(GameButton.L1, down)
            KeyEvent.KEYCODE_BUTTON_R1 -> if (first || up) g.onButton(GameButton.R1, down)
            KeyEvent.KEYCODE_BUTTON_B -> if (first || up) g.buttonB(down)
            KeyEvent.KEYCODE_BUTTON_START -> if (first || up) g.start(down)
            // RT = clic del mouse nel punto del cursore (tenuto + levetta destra = trascina), LT = clic destro.
            KeyEvent.KEYCODE_BUTTON_R2 -> {
                if (first) primary(true, fromAxis = false)
                if (up) primary(false)
            }
            KeyEvent.KEYCODE_BUTTON_L2 -> if (up) cursor.secondaryClick()
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR -> Unit
            else -> return false
        }
        return true
    }

    private fun browserMotion(g: BrowserGamePad, e: MotionEvent) {
        // Il sito riceve un controller: levette, grilletti e croce vanno al controller virtuale.
        if (g.gamepadMode) {
            g.setVAxes(0, Offset(gameAxis(e, MotionEvent.AXIS_X), gameAxis(e, MotionEvent.AXIS_Y)))
            val hasRight = e.device?.getMotionRange(MotionEvent.AXIS_RZ, e.source) != null
            if (hasRight) g.setVAxes(2, Offset(gameAxis(e, MotionEvent.AXIS_Z), gameAxis(e, MotionEvent.AXIS_RZ)))
            val lt = max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE))
            val rt = max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
            g.setVButton(6, lt.coerceIn(0f, 1f))
            g.setVButton(7, rt.coerceIn(0f, 1f))
            val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
            g.setVButton(12, if (hy < -0.5f) 1f else 0f)
            g.setVButton(13, if (hy > 0.5f) 1f else 0f)
            g.setVButton(14, if (hx < -0.5f) 1f else 0f)
            g.setVButton(15, if (hx > 0.5f) 1f else 0f)
            return
        }
        if (nativeMotion(e)) return
        // Levetta sinistra = frecce.
        g.padMove = Offset(gameAxis(e, MotionEvent.AXIS_X), gameAxis(e, MotionEvent.AXIS_Y))
        // Levetta destra = cursore (mouse), come fuori dalla modalità gioco.
        val hasRight = e.device?.getMotionRange(MotionEvent.AXIS_RZ, e.source) != null
        stickX = if (hasRight) axis(e, MotionEvent.AXIS_Z) else 0f
        stickY = if (hasRight) axis(e, MotionEvent.AXIS_RZ) else 0f
        scrollX = 0f
        scrollY = 0f
        if ((stickX != 0f || stickY != 0f) && !ticking) {
            ticking = true
            lastTick = SystemClock.uptimeMillis()
            handler.postDelayed(tick, TICK_MS)
        }
        // RT analogico = clic (tenuto = trascina), LT = clic destro.
        val rt = max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS))
        if (!leftDown && rt > TRIGGER_PRESS) primary(true, fromAxis = true)
        else if (leftDown && rt < TRIGGER_RELEASE && rtFromAxis) primary(false)
        val lt = max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE))
        if (!gameLt && lt > TRIGGER_PRESS) {
            gameLt = true
            cursor.secondaryClick()
        } else if (gameLt && lt < TRIGGER_RELEASE) {
            gameLt = false
        }
        // Croce come "hat" = frecce.
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X).let { if (it > 0.5f) 1 else if (it < -0.5f) -1 else 0 }
        val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y).let { if (it > 0.5f) 1 else if (it < -0.5f) -1 else 0 }
        if (hx != hatX || hy != hatY) {
            hatX = hx
            hatY = hy
            g.keyLeft = hx < 0
            g.keyRight = hx > 0
            g.keyUp = hy < 0
            g.keyDown = hy > 0
        }
    }

    /** Levetta per il gioco: lineare fuori dalla zona morta (-1..1). */
    private fun gameAxis(e: MotionEvent, axis: Int): Float {
        val v = e.getAxisValue(axis)
        val flat = e.device?.getMotionRange(axis, e.source)?.flat ?: 0f
        val dead = max(flat, STICK_DEADZONE)
        if (abs(v) < dead) return 0f
        return Math.copySign(((abs(v) - dead) / (1f - dead)).coerceAtMost(1f), v)
    }

    private fun isGamepad(source: Int, device: InputDevice?, keyCode: Int = 0): Boolean {
        // Alcune tastiere Bluetooth vere si dichiarano anche DPAD/JOYSTICK: se il dispositivo fisico ha i
        // tasti alfabetici è una tastiera (frecce, Invio, Esc vanno all'app), salvo i pulsanti da gamepad veri.
        if (device != null && !device.isVirtual &&
            device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC &&
            !KeyEvent.isGamepadButton(keyCode)
        ) return false
        val s = source or (device?.sources ?: 0)
        return s and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            s and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK
    }
}
