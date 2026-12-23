package it.brm4t.desktopmode.presentation

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.ui.theme.Fdc
import it.brm4t.desktopmode.web.Party
import it.brm4t.desktopmode.web.PartyHost
import kotlin.math.abs
import kotlin.math.exp

/** Riga della classifica finale. */
class KartResult(val pos: Int, val name: String, val kartIndex: Int, val time: Float, val bestLap: Float)

/**
 * "Curva": gare di kart viste da dietro (prospettiva). Il giocatore è uno solo: tutto ciò che è
 * collegato al telefono (pad sul telefono, controller, tastiera) guida lo stesso kart; gli altri
 * kart sono robot (più avanti: amici dal browser).
 *
 * Fasi: MENU (dietro gira una gara dimostrativa di soli robot), PLAYING, PAUSED, RESULTS.
 * Il motore gira a ogni fotogramma solo con la finestra visibile e non in pausa (KartApp).
 */
class KartGame(context: Context) : InternalGame, PartyHost {
    enum class Phase { MENU, PLAYING, PAUSED, RESULTS }

    /** Pista caricata dagli asset (null = file rovinato: lo dice [loadError]). */
    val track: KartTrack?
    val loadError: String?
    private val trackId = "anello"

    init {
        var t: KartTrack? = null
        var err: String? = null
        try {
            val text = context.assets.open("kart/$trackId.pista").use { it.readBytes().toString(Charsets.UTF_8) }
            t = KartTrack(KartTrackDef.parse(text))
        } catch (e: Exception) {
            err = e.message ?: "Pista non leggibile"
        }
        track = t
        loadError = err
    }

    var phase by mutableStateOf(Phase.MENU)
        private set

    /** Cambia a ogni fotogramma: il Canvas si ridisegna (solo disegno, niente ricomposizione). */
    var frame by mutableLongStateOf(0L)
        private set

    // --- Impostazioni del gioco (menu) ---
    var speedIdx by mutableIntStateOf(DesktopSession.kartSpeed.coerceIn(0, KartSettings.SPEEDS.lastIndex))
        private set
    var driftIdx by mutableIntStateOf(DesktopSession.kartDrift.coerceIn(0, KartSettings.DRIFTS.lastIndex))
        private set
    var laps by mutableIntStateOf(DesktopSession.kartLaps.coerceIn(1, 9))
        private set
    var botsIdx by mutableIntStateOf(DesktopSession.kartBots.coerceIn(0, KartSettings.BOTS.lastIndex))
        private set
    /** Riquadri dello schermo diviso (1–4); quelli in più seguono i robot. */
    var screens by mutableIntStateOf(DesktopSession.kartScreens.coerceIn(1, 4))
        private set
    /** Schermo intero: la finestra perde la barra del titolo e la barra delle applicazioni si nasconde. */
    var fullscreen by mutableStateOf(DesktopSession.kartFullscreen)
        private set

    fun toggleFullscreen() {
        fullscreen = !fullscreen
        DesktopSession.kartFullscreen = fullscreen
    }

    /** Riga scelta col controller: 0 velocità, 1 derapata, 2 giri, 3 robot, 4 schermi, 5 Inizia. */
    var menuRow by mutableIntStateOf(START_ROW)
        private set

    // --- Comandi sul telefono (solo su questo telefono) ---
    var arrows by mutableStateOf(DesktopSession.kartArrows)
        private set
    var steerSens by mutableFloatStateOf(DesktopSession.kartSteerSens.coerceIn(0.5f, 2f))
        private set

    /** Testo per il telefono (posizione e giro): cambia solo quando cambia, non a ogni fotogramma. */
    var phoneInfo by mutableStateOf("")
        private set
    /** Oggetto in mano al giocatore (per il pulsante Usa del telefono). */
    var heldItem by mutableStateOf(KartItem.NONE)
        private set

    // --- Fine gara ---
    var results by mutableStateOf<List<KartResult>>(emptyList())
        private set
    var newRecord by mutableStateOf(false)
        private set
    var record by mutableFloatStateOf(0f)
        private set

    /** Gara in corso (o dimostrativa nel menu). La legge il disegno a ogni fotogramma. */
    var race: KartRace? = null
        private set
    /** Kart seguito dalla telecamera. */
    val followed: Int
        get() {
            val r = race ?: return 0
            return if (phase == Phase.MENU) r.karts.indexOf(r.ranks().first()) else 0
        }
    private var finishedAt = -1f

    // --- Input (controller, tastiera, telefono: un solo giocatore) ---
    override var padMove = Offset.Zero
    override var padAim = Offset.Zero
    override var touchMove = Offset.Zero
    override var keyUp = false
    override var keyDown = false
    override var keyLeft = false
    override var keyRight = false
    private val held = HashSet<GameButton>()

    /** Sterzo dalla zona da trascinare del telefono (-1..1). */
    var phoneSteer = 0f
    var phoneLeft = false
    var phoneRight = false
    var phoneBrake = false
    var phoneReverse = false
    var phoneDrift = false
    private var keySteer = 0f
    private var arrowSteer = 0f
    /** Usa l'oggetto al prossimo passo (pulsante premuto: telefono, Y del controller, Shift). */
    private var useQueued = false
    private var lastNav = 0

    init {
        startDemo()
        // Con Curva aperta gli amici possono entrare dal QR mostrato nel menu.
        Party.start(context, this)
    }

    /** Finestra chiusa: si chiude la festa. */
    fun close() {
        Party.stop(this)
    }

    // ------------------------------------------------------------------ Festa (amici dal browser)

    override val page: String get() = "test.html"

    override fun seatColor(seat: Int): String {
        val c = kartColors(Fdc.accent).getOrNull(seat) ?: return "#888888"
        return "#%06x".format(c.toArgb() and 0xFFFFFF)
    }

    // ------------------------------------------------------------------ Fasi

    private fun newRace(humans: Int, lapCount: Int): KartRace? {
        val t = track ?: return null
        return KartRace(
            t,
            maxSpeed = KartSettings.SPEEDS[speedIdx].second,
            driftSens = KartSettings.DRIFTS[driftIdx].second,
            laps = lapCount,
            names = NAMES,
            humans = humans,
            bots = KartSettings.BOTS[botsIdx],
        )
    }

    private fun startDemo() {
        race = newRace(humans = 0, lapCount = 99)
    }

    fun start() {
        race = newRace(humans = 1, lapCount = laps) ?: return
        clearInput()
        finishedAt = -1f
        newRecord = false
        results = emptyList()
        phase = Phase.PLAYING
    }

    fun resume() {
        if (phase == Phase.PAUSED) phase = Phase.PLAYING
    }

    fun toMenu() {
        clearInput()
        startDemo()
        phase = Phase.MENU
    }

    override fun togglePause() {
        when (phase) {
            Phase.MENU, Phase.RESULTS -> start()
            Phase.PLAYING -> pause()
            Phase.PAUSED -> resume()
        }
    }

    override fun pause() {
        if (phase == Phase.PLAYING) phase = Phase.PAUSED
        clearInput()
    }

    /**
     * Indietro: in gara pausa; dai risultati al menu; nel menu e in pausa prima esce dallo schermo
     * intero, poi si può ridurre la finestra.
     */
    override fun handleBack(): Boolean = when (phase) {
        Phase.PLAYING -> {
            pause()
            true
        }
        Phase.RESULTS -> {
            toMenu()
            true
        }
        else -> if (fullscreen) {
            toggleFullscreen()
            true
        } else {
            false
        }
    }

    /**
     * Controller e tastiera: A / RB / RT (Spazio) = derapata, Y (Shift) = usa l'oggetto, LT = freno,
     * X / LB (Q) = retro. Nel menu A = inizia; in pausa A riprende, X ricomincia, Y torna al menu.
     */
    override fun onButton(button: GameButton, pressed: Boolean): Boolean {
        if (pressed) held += button else held -= button
        if (!pressed) return true
        when (phase) {
            Phase.MENU -> if (button == GameButton.A) start()
            Phase.RESULTS -> if (button == GameButton.A) start()
            Phase.PAUSED -> when (button) {
                GameButton.A -> resume()
                GameButton.X -> start()
                GameButton.Y -> toMenu()
                else -> Unit
            }
            Phase.PLAYING -> if (button == GameButton.Y) useQueued = true
        }
        return true
    }

    /** Pulsante Usa del telefono. */
    fun phoneUse() {
        if (phase == Phase.PLAYING) useQueued = true
    }

    override val fullScreenControls: Boolean get() = true

    @Composable
    override fun PhoneControls(modifier: Modifier, onTouchpad: () -> Unit) {
        KartPhoneControls(this, onTouchpad)
    }

    private fun clearInput() {
        padMove = Offset.Zero
        padAim = Offset.Zero
        touchMove = Offset.Zero
        keyUp = false
        keyDown = false
        keyLeft = false
        keyRight = false
        held.clear()
        phoneSteer = 0f
        phoneLeft = false
        phoneRight = false
        phoneBrake = false
        phoneReverse = false
        phoneDrift = false
        keySteer = 0f
        arrowSteer = 0f
        useQueued = false
    }

    // ------------------------------------------------------------------ Menu

    fun changeSetting(row: Int, delta: Int) {
        when (row) {
            0 -> {
                speedIdx = (speedIdx + delta).coerceIn(0, KartSettings.SPEEDS.lastIndex)
                DesktopSession.kartSpeed = speedIdx
            }
            1 -> {
                driftIdx = (driftIdx + delta).coerceIn(0, KartSettings.DRIFTS.lastIndex)
                DesktopSession.kartDrift = driftIdx
            }
            2 -> {
                laps = (laps + delta).coerceIn(1, 9)
                DesktopSession.kartLaps = laps
            }
            3 -> {
                botsIdx = (botsIdx + delta).coerceIn(0, KartSettings.BOTS.lastIndex)
                DesktopSession.kartBots = botsIdx
            }
            4 -> {
                screens = (screens + delta).coerceIn(1, 4)
                DesktopSession.kartScreens = screens
            }
        }
        menuRow = row
    }

    fun setPhoneArrows(on: Boolean) {
        arrows = on
        DesktopSession.kartArrows = on
        phoneSteer = 0f
        phoneLeft = false
        phoneRight = false
    }

    fun setPhoneSensitivity(v: Float) {
        steerSens = v.coerceIn(0.5f, 2f)
        DesktopSession.kartSteerSens = steerSens
    }

    /** Croce, levetta e frecce nel menu: si reagisce solo alla pressione (fronte), non tenendo premuto. */
    private fun menuNav() {
        val nav = (if (keyUp || padMove.y < -0.6f) 1 else 0) or
            (if (keyDown || padMove.y > 0.6f) 2 else 0) or
            (if (keyLeft || padMove.x < -0.6f) 4 else 0) or
            (if (keyRight || padMove.x > 0.6f) 8 else 0)
        val pressed = nav and lastNav.inv()
        lastNav = nav
        if (pressed and 1 != 0) menuRow = (menuRow - 1).coerceAtLeast(0)
        if (pressed and 2 != 0) menuRow = (menuRow + 1).coerceAtMost(START_ROW)
        if (menuRow < START_ROW) {
            if (pressed and 4 != 0) changeSetting(menuRow, -1)
            if (pressed and 8 != 0) changeSetting(menuRow, 1)
        }
    }

    // ------------------------------------------------------------------ Ciclo

    fun update(dt: Float) {
        val r = race ?: return
        when (phase) {
            Phase.MENU -> {
                menuNav()
                r.update(dt)
            }
            Phase.PLAYING -> {
                hostInput(dt, r.inputs[0])
                r.update(dt)
                val me = r.karts[0]
                if (me.done && finishedAt < 0f) {
                    finishedAt = r.time
                    saveRecord(me)
                }
                // Classifica quando sono arrivati tutti, o 6 secondi dopo il giocatore.
                if (finishedAt >= 0f && (r.finishOrder.size == r.karts.size || r.time - finishedAt > 6f)) {
                    results = buildResults(r)
                    phase = Phase.RESULTS
                }
                updatePhoneInfo(r)
            }
            Phase.RESULTS -> {
                r.inputs[0].clear()
                r.update(dt)
            }
            Phase.PAUSED -> Unit
        }
        frame++
    }

    /** Un solo giocatore: vince il comando più deciso fra levetta, telefono e tasti. */
    private fun hostInput(dt: Float, inp: KartInput) {
        val want = (if (keyRight) 1 else 0) - (if (keyLeft) 1 else 0)
        keySteer = if (want != 0) (keySteer + want * dt * 5f).coerceIn(-1f, 1f) else keySteer * exp(-dt * 14f)
        val dir = (if (phoneRight) 1 else 0) - (if (phoneLeft) 1 else 0)
        // Frecce del telefono: come i tasti, salgono gradualmente (più in fretta con più sensibilità).
        arrowSteer = if (dir != 0) (arrowSteer + dir * dt * 3.5f * steerSens).coerceIn(-1f, 1f) else arrowSteer * exp(-dt * 14f)
        val sx = padMove.x
        val stick = if (abs(sx) < DEAD) 0f else (sx - DEAD * kotlin.math.sign(sx)) / (1f - DEAD)
        val phone = if (arrows) arrowSteer else phoneSteer
        var steer = stick
        if (abs(phone) > abs(steer)) steer = phone
        if (abs(keySteer) > abs(steer)) steer = keySteer
        inp.steer = steer.coerceIn(-1f, 1f)
        inp.brake = keyDown || GameButton.L2 in held || phoneBrake
        inp.reverse = GameButton.X in held || GameButton.L1 in held || phoneReverse
        inp.drift = GameButton.A in held || GameButton.R1 in held || GameButton.R2 in held || phoneDrift
        inp.gas = true
        if (useQueued) {
            inp.use = true
            useQueued = false
        }
    }

    private fun updatePhoneInfo(r: KartRace) {
        val me = r.karts[0]
        val pos = r.ranks().indexOf(me) + 1
        val s = if (r.phase == KartRace.Phase.COUNTDOWN) "Pronti…" else "$pos° · giro ${me.lap.coerceIn(1, r.laps)}/${r.laps}"
        if (s != phoneInfo) phoneInfo = s
        if (me.item != heldItem) heldItem = me.item
    }

    // "v2": la scala delle velocità è cambiata, i record di prima non si confrontano con quelli nuovi.
    private fun recordKey() = "${trackId}_v2_${speedIdx}_${laps}_$botsIdx"

    private fun saveRecord(me: Kart) {
        val key = recordKey()
        val old = DesktopSession.kartRecord(key)
        record = old
        if (old <= 0f || me.finish < old) {
            DesktopSession.setKartRecord(key, me.finish)
            newRecord = old > 0f
            record = me.finish
        }
    }

    private fun buildResults(r: KartRace): List<KartResult> =
        r.ranks().mapIndexed { i, k ->
            KartResult(i + 1, k.name, r.karts.indexOf(k), if (k.done) k.finish else -1f, k.bestLap)
        }

    /** Record della combinazione scelta nel menu (0 = nessuno). */
    fun menuRecord(): Float = DesktopSession.kartRecord(recordKey())

    companion object {
        val NAMES = listOf("Tu", "Giulia", "Marco", "Sara")
        const val START_ROW = 5
        private const val DEAD = 0.12f

        fun formatTime(t: Float): String {
            if (t < 0f) return "—"
            val m = (t / 60f).toInt()
            val s = t - m * 60
            val ss = String.format(java.util.Locale.ITALY, "%04.1f", s)
            return "$m:$ss"
        }
    }
}
