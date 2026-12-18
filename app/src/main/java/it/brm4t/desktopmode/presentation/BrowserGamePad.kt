package it.brm4t.desktopmode.presentation

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import it.brm4t.desktopmode.desktop.DesktopSession

/**
 * "Modalità gioco" di FireBrowser: il controller e il pad del telefono diventano tastiera e mouse per la pagina.
 *
 * Il pad del telefono ha più formati ([PadLayout], ricordati per sito): Controller Xbox (orizzontale,
 * tutti i tasti), WASD + tasti personalizzabili, Tastiera e mouse, Classico.
 * Le assegnazioni del formato Xbox valgono anche per il controller vero collegato al telefono.
 *
 * Se la pagina usa il controller vero (Gamepad API), GamepadInput passa gli eventi direttamente
 * a Gecko e questa mappatura non interviene.
 *
 * I tasti arrivano alla scheda con lo stesso canale delle frecce del controller
 * (GeckoSession.textInput), quindi funzionano anche senza un campo di testo selezionato.
 */
class BrowserGamePad(internal val tab: FireTab) : InternalGame {
    // Frecce: premute se lo chiede almeno una fonte (croce, levetta, joystick del telefono).
    private val dpad = BooleanArray(4)
    private val stick = BooleanArray(4)
    private val touch = BooleanArray(4)
    private val sent = BooleanArray(4)
    // WASD dal joystick del telefono (formati WASD, Tastiera e mouse, Xbox con levetta su WASD).
    private val wasdTouch = BooleanArray(4)
    private val wasdSent = BooleanArray(4)
    /** Tasti attualmente premuti nella pagina (per rilasciarli tutti uscendo). */
    private val held = HashMap<Int, Long>()
    /** Clic sinistro del mouse tenuto premuto (RT, pulsante Clic): la levetta destra trascina. */
    internal var mouseHeld = false
        private set

    /** Impostazioni del pad per il sito della scheda. */
    val settings: SitePad get() = PadSettings.forHost(tab.host)

    fun updateSettings(change: (SitePad) -> SitePad) = PadSettings.update(tab.host, change)

    /** Il formato Xbox occupa tutto lo schermo del telefono, in orizzontale. */
    override val fullScreenControls: Boolean get() = settings.layout == PadLayout.XBOX

    override var padMove: Offset = Offset.Zero
        set(value) {
            field = value
            dirs(value, stick)
            refreshArrows()
        }

    /** La levetta destra muove il cursore: la gestisce GamepadInput. */
    override var padAim: Offset = Offset.Zero

    override var touchMove: Offset = Offset.Zero
        set(value) {
            field = value
            dirs(value, touch)
            refreshArrows()
        }

    /**
     * Joystick del telefono su WASD. Col joystick graduato i tasti di un asse inclinato poco vengono
     * premuti a impulsi (più lunghi più è inclinato): si sterza di più o di meno in base all'angolo.
     */
    var touchWasd: Offset = Offset.Zero
        set(value) {
            field = value
            if (settings.wasdMode == WasdMode.ANALOG) {
                updateDuty()
                if (value != Offset.Zero && !pwmTicking) {
                    pwmTicking = true
                    handler.postDelayed(pwmTick, PWM_TICK_MS)
                }
            } else {
                dirs(value, wasdTouch)
                refreshWasd()
            }
        }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pwmTicking = false
    private val pwmTick = object : Runnable {
        override fun run() {
            if (touchWasd == Offset.Zero || settings.wasdMode != WasdMode.ANALOG) {
                pwmTicking = false
                return
            }
            stepPwm()
            handler.postDelayed(this, PWM_TICK_MS)
        }
    }

    /** Percentuale di pressione dei due assi (0 = mai, 1 = tenuto) e accumulatori della modulazione. */
    private var dutyX = 0f
    private var dutyY = 0f
    private var accX = 0f
    private var accY = 0f

    /**
     * "Percentuale di pressione" di ogni asse da angolo E distanza del joystick:
     * - angolo: 0 quasi dritto, 1 da [PWM_FULL_DEG] in su (tasto tenuto);
     * - distanza: spinto poco = intensità bassa, spinto fino a [PWM_FULL_PUSH] = piena.
     * Così si dosano sia la sterzata (angolo) sia l'intensità (quanto si spinge), su molti livelli.
     * I casi netti (fermo, tenuto) si applicano subito; quelli intermedi li distribuisce [stepPwm].
     */
    private fun updateDuty() {
        val v = touchWasd
        val len = v.getDistance()
        if (len < PWM_DEADZONE) {
            dutyX = 0f
            dutyY = 0f
        } else {
            // Angolo dalla verticale (0° = dritto avanti/indietro, 90° = tutto di lato).
            val fromVertical = Math.toDegrees(kotlin.math.atan2(kotlin.math.abs(v.x), kotlin.math.abs(v.y)).toDouble()).toFloat()
            val push = ((len - PWM_DEADZONE) / (PWM_FULL_PUSH - PWM_DEADZONE)).coerceIn(0f, 1f)
            dutyX = ((fromVertical - PWM_MIN_DEG) / (PWM_FULL_DEG - PWM_MIN_DEG)).coerceIn(0f, 1f) * push
            dutyY = ((90f - fromVertical - PWM_MIN_DEG) / (PWM_FULL_DEG - PWM_MIN_DEG)).coerceIn(0f, 1f) * push
        }
        if (dutyX <= PWM_OFF) accX = 0f
        if (dutyY <= PWM_OFF) accY = 0f
        applyAxes(
            x = if (dutyX >= PWM_ON) true else if (dutyX <= PWM_OFF) false else null,
            y = if (dutyY >= PWM_ON) true else if (dutyY <= PWM_OFF) false else null,
        )
    }

    /**
     * Un passo della modulazione (ogni [PWM_TICK_MS], cioè 2 fotogrammi): l'accumulatore aggiunge la
     * percentuale e quando arriva a 1 il tasto viene premuto per quel passo. Le pressioni risultano
     * distribuite in modo uniforme e la sterzata ha livelli praticamente continui (non pochi gradini).
     */
    private fun stepPwm() {
        fun step(duty: Float, acc: Float): Pair<Boolean, Float> = when {
            duty >= PWM_ON -> true to 0f
            duty <= PWM_OFF -> false to 0f
            else -> {
                val a = acc + duty
                if (a >= 1f) true to (a - 1f) else false to a
            }
        }
        val (onX, ax) = step(dutyX, accX)
        val (onY, ay) = step(dutyY, accY)
        accX = ax
        accY = ay
        applyAxes(onX, onY)
    }

    /** Preme/rilascia i tasti dei due assi nel verso del joystick (null = lascia com'è). */
    private fun applyAxes(x: Boolean?, y: Boolean?) {
        val v = touchWasd
        if (y != null) {
            wasdTouch[UP] = y && v.y < 0
            wasdTouch[DOWN] = y && v.y > 0
        }
        if (x != null) {
            wasdTouch[LEFT] = x && v.x < 0
            wasdTouch[RIGHT] = x && v.x > 0
        }
        refreshWasd()
    }

    override var keyUp: Boolean
        get() = dpad[UP]
        set(value) = setDpad(UP, value)
    override var keyDown: Boolean
        get() = dpad[DOWN]
        set(value) = setDpad(DOWN, value)
    override var keyLeft: Boolean
        get() = dpad[LEFT]
        set(value) = setDpad(LEFT, value)
    override var keyRight: Boolean
        get() = dpad[RIGHT]
        set(value) = setDpad(RIGHT, value)

    private fun setDpad(i: Int, v: Boolean) {
        dpad[i] = v
        refreshArrows()
    }

    private fun dirs(v: Offset, out: BooleanArray) {
        out[UP] = v.y < -0.5f
        out[DOWN] = v.y > 0.5f
        out[LEFT] = v.x < -0.5f
        out[RIGHT] = v.x > 0.5f
    }

    private fun refreshArrows() {
        for (i in 0 until 4) {
            val want = dpad[i] || stick[i] || touch[i]
            if (want != sent[i]) {
                sent[i] = want
                key(ARROWS[i], want)
            }
        }
    }

    private fun refreshWasd() {
        for (i in 0 until 4) {
            if (wasdTouch[i] != wasdSent[i]) {
                wasdSent[i] = wasdTouch[i]
                key(WASD[i], wasdTouch[i])
            }
        }
    }

    /** Preme o rilascia un tasto nella pagina. */
    fun key(code: Int, down: Boolean) {
        val now = SystemClock.uptimeMillis()
        val input = tab.session.textInput
        if (down) {
            if (held.containsKey(code)) return
            held[code] = now
            val ev = KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0)
            runCatching { input.onKeyDown(code, ev) }
        } else {
            val downTime = held.remove(code) ?: return
            val ev = KeyEvent(downTime, now, KeyEvent.ACTION_UP, code, 0)
            runCatching { input.onKeyUp(code, ev) }
        }
    }

    fun tap(code: Int) {
        key(code, true)
        key(code, false)
    }

    // --- Controller virtuale (Gamepad API) ---

    /** Pulsanti (17, controller "standard": 0 A … 12-15 croce, 16 guida) e assi (LX, LY, RX, RY). */
    private val vButtons = FloatArray(17)
    private val vAxes = FloatArray(4)
    private var vSent = false

    /** true = il sito riceve un controller (Gamepad API) invece di tastiera e mouse. */
    val gamepadMode: Boolean
        get() = when (settings.output) {
            PadOutput.AUTO -> tab.pagePollsGamepad
            PadOutput.GAMEPAD -> true
            PadOutput.KEYBOARD -> false
        }

    fun setVButton(index: Int, value: Float) {
        if (vButtons[index] == value) return
        vButtons[index] = value
        sendGamepad()
    }

    fun setVAxes(first: Int, v: Offset) {
        if (vAxes[first] == v.x && vAxes[first + 1] == v.y) return
        vAxes[first] = v.x
        vAxes[first + 1] = v.y
        sendGamepad()
    }

    /** Manda alla pagina (e ai suoi riquadri) lo stato del controller virtuale. */
    fun sendGamepad() {
        if (!gamepadMode) return
        val gp = org.json.JSONObject()
            .put("b", org.json.JSONArray(vButtons.map { it.toDouble() }))
            .put("a", org.json.JSONArray(vAxes.map { it.toDouble() }))
        val msg = org.json.JSONObject().put("gp", gp)
        tab.zoomPorts.toList().forEach { runCatching { it.postMessage(msg) } }
        vSent = true
    }

    /** Scollega il controller virtuale (la pagina torna a vedere i controller veri). */
    private fun disconnectGamepad() {
        vButtons.fill(0f)
        vAxes.fill(0f)
        if (!vSent) return
        vSent = false
        val msg = org.json.JSONObject().put("gp", org.json.JSONObject.NULL)
        tab.zoomPorts.toList().forEach { runCatching { it.postMessage(msg) } }
    }

    /** Pulsante del formato Xbox o del controller vero: controller virtuale o tasto/clic assegnato. */
    fun xbox(b: XboxButton, down: Boolean) {
        if (gamepadMode) setVButton(b.index, if (down) 1f else 0f) else action(settings.xboxKey(b), down)
    }

    /** Croce (0 su, 1 giù, 2 sinistra, 3 destra): pulsanti 12-15 del controller o frecce. */
    fun dpad(dir: Int, down: Boolean) {
        if (gamepadMode) {
            setVButton(12 + dir, if (down) 1f else 0f)
        } else {
            when (dir) {
                UP -> keyUp = down
                DOWN -> keyDown = down
                LEFT -> keyLeft = down
                else -> keyRight = down
            }
        }
    }

    /** Esegue un'azione assegnata a un pulsante: tasto della tastiera o clic del mouse nel punto del cursore. */
    fun action(code: Int, down: Boolean) {
        val cursor = DesktopSession.cursor
        when (code) {
            PadAction.NONE -> Unit
            PadAction.MOUSE_LEFT -> if (down && !mouseHeld) {
                mouseHeld = true
                cursor.beginDrag()
            } else if (!down && mouseHeld) {
                mouseHeld = false
                cursor.endDrag()
            }
            PadAction.MOUSE_RIGHT -> if (down) cursor.secondaryClick()
            else -> key(code, down)
        }
    }

    /** Muove il cursore (levetta destra, zona mouse); col clic tenuto trascina. */
    fun moveCursor(delta: Offset) {
        if (mouseHeld) DesktopSession.cursor.dragBy(delta) else DesktopSession.cursor.moveBy(delta)
    }

    /** Pulsante del controller vero: usa le assegnazioni del formato Xbox del sito. */
    override fun onButton(button: GameButton, pressed: Boolean): Boolean {
        val b = when (button) {
            GameButton.A -> XboxButton.A
            GameButton.X -> XboxButton.X
            GameButton.Y -> XboxButton.Y
            GameButton.L1 -> XboxButton.LB
            GameButton.R1 -> XboxButton.RB
            // RT/LT sono clic del mouse (GamepadInput).
            GameButton.L2, GameButton.R2 -> return false
        }
        xbox(b, pressed)
        return true
    }

    /** Pulsante B del controller vero. */
    fun buttonB(pressed: Boolean) = xbox(XboxButton.B, pressed)

    /** Start (Menu) del controller vero. */
    fun start(pressed: Boolean) = xbox(XboxButton.MENU, pressed)

    /** Pulsante Pausa del telefono: Esc, il tasto "pausa" della maggior parte dei giochi da browser. */
    override fun togglePause() = tap(KeyEvent.KEYCODE_ESCAPE)

    override fun pause() = releaseAll()

    override fun handleBack(): Boolean = false

    /** Esce dalla modalità gioco (ricordato per il sito). */
    fun exit() = tab.setGameMode(false)

    fun releaseAll() {
        for (i in 0 until 4) {
            dpad[i] = false
            stick[i] = false
            touch[i] = false
            wasdTouch[i] = false
        }
        refreshArrows()
        refreshWasd()
        if (mouseHeld) action(PadAction.MOUSE_LEFT, false)
        held.keys.toList().forEach { key(it, false) }
        disconnectGamepad()
    }

    @Composable
    override fun PhoneControls(modifier: Modifier, onTouchpad: () -> Unit) {
        BrowserPadControls(this, modifier, onTouchpad)
    }

    internal companion object {
        const val UP = 0
        const val DOWN = 1
        const val LEFT = 2
        const val RIGHT = 3
        val ARROWS = intArrayOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        )
        val WASD = intArrayOf(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D)
        /**
         * Joystick graduato: passo della modulazione (2 fotogrammi: una pressione più corta i giochi
         * potrebbero non vederla), zona morta, angolo sotto cui non si sterza e da cui il tasto è tenuto,
         * soglie per "mai" e "sempre".
         */
        const val PWM_TICK_MS = 33L
        const val PWM_DEADZONE = 0.15f
        /** Distanza del joystick (0..1) da cui l'intensità è piena. */
        const val PWM_FULL_PUSH = 0.8f
        const val PWM_MIN_DEG = 4f
        const val PWM_FULL_DEG = 50f
        const val PWM_OFF = 0.03f
        const val PWM_ON = 0.97f
    }
}
