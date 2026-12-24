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

    private val appContext: Context = context.applicationContext

    /** Pista in uso (null = file rovinato: lo dice [loadError]). */
    var track by mutableStateOf<KartTrack?>(null)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var trackId by mutableStateOf(KartTracks.BUILT_IN)
        private set
    /** Piste disponibili: quella dell'APK e quelle aggiunte da file. */
    var tracks by mutableStateOf<List<KartTrackInfo>>(emptyList())
        private set

    init {
        tracks = KartTracks.list(appContext)
        loadTrack(DesktopSession.kartTrack)
    }

    /** Carica la pista [id]; se non va si torna a quella dell'APK. */
    private fun loadTrack(id: String): Boolean = try {
        track = KartTrack(KartTracks.load(appContext, id))
        trackId = id
        loadError = null
        DesktopSession.kartTrack = id
        true
    } catch (e: Exception) {
        if (id != KartTracks.BUILT_IN) {
            loadTrack(KartTracks.BUILT_IN)
        } else {
            loadError = e.message ?: "Pista non leggibile"
        }
        false
    }

    /** Cambia pista (dal menu o da un file aperto): si torna al menu con la gara dimostrativa nuova. */
    fun selectTrack(id: String) {
        tracks = KartTracks.list(appContext)
        if (!loadTrack(id)) return
        if (phase == Phase.MENU) startDemo() else toMenu()
    }

    /** Toglie la pista aggiunta da file scelta ora (quella dell'APK resta). */
    fun removeCurrentTrack() {
        if (trackId == KartTracks.BUILT_IN) return
        KartTracks.remove(appContext, trackId)
        selectTrack(KartTracks.BUILT_IN)
    }

    val trackName: String get() = tracks.firstOrNull { it.id == trackId }?.name ?: track?.def?.name ?: "—"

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

    var soundOn by mutableStateOf(DesktopSession.kartSound)
        private set

    /** Suoni (li crea e li rilascia la finestra: KartApp). */
    var audio: KartAudio? = null

    // --- Grafica (pannello "Grafica" del menu) ---
    var gfx by mutableStateOf(KartGfx.decode(DesktopSession.kartGfx))
        private set
    /** Pannello della grafica aperto (sul monitor e sul telefono). */
    var gfxOpen by mutableStateOf(false)
        private set
    /** Riga scelta col controller nel pannello ([KartGfx.ROWS] = Fatto). */
    var gfxRow by mutableIntStateOf(0)
        private set
    /** Particelle, campo visivo e scosse: si aggiornano col motore, si disegnano in ogni riquadro. */
    val fx = KartFx()

    fun changeGfx(row: Int, delta: Int) {
        gfx = gfx.change(row, delta)
        DesktopSession.kartGfx = gfx.encode()
        gfxRow = row
    }

    fun openGfx(open: Boolean) {
        gfxOpen = open
        gfxRow = 0
    }

    /** Stato di un kart al fotogramma prima: i suoni partono sui cambi. */
    private class Heard {
        var lap = 0
        var item = KartItem.NONE
        var boost = false
        var stun = false
        var drift = 0
        var done = false
    }

    private val heard = Array(KartAudio.MAX_KARTS) { Heard() }
    private var sCd = -1
    /** "Ultimo giro!" già annunciato (una volta sola per gara, al primo giocatore che ci arriva). */
    private var sFinalLap = false

    /** Riga scelta col controller: 0 pista, 1 velocità, 2 derapata, 3 giri, 4 robot, 5 schermi, 6 suoni, 7 Inizia. */
    /** Pulsante scelto nel menu pausa con frecce o croce: 0 Riprendi, 1 Ricomincia, 2 Menu, 3 schermo intero. */
    var pauseRow by mutableIntStateOf(0)
        private set

    var menuRow by mutableIntStateOf(START_ROW)
        private set

    // --- Comandi sul telefono (solo su questo telefono) ---
    /** Sterzo sul telefono: [STEER_DRAG] touchpad, [STEER_ARROWS] due frecce, [STEER_JOY] joystick. */
    var steerMode by mutableIntStateOf(DesktopSession.kartSteerMode.coerceIn(0, 2))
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
    private var recordSaved = false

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
        // Con Curva aperta gli amici possono entrare dal QR mostrato nel menu (se una mini-app ha già
        // la festa, il riquadro Amici lo dice e offre "Riprova").
        Party.start(context, this)
    }

    /** "Riprova" del riquadro Amici: la festa era di un altro gioco. */
    fun retryParty() {
        Party.start(appContext, this)
    }

    /** Finestra chiusa: si chiude la festa. */
    fun close() {
        Party.stop(this)
    }

    // ------------------------------------------------------------------ Festa (amici dal browser)

    override val page: String get() = "kart.html"
    override val title: String get() = "Curva"

    override fun seatColor(seat: Int): String {
        val c = kartColors(Fdc.accent).getOrNull(seat) ?: return "#888888"
        return "#%06x".format(c.toArgb() and 0xFFFFFF)
    }

    /** Comandi dell'amico di un posto: li scrivono i thread del server, li legge il motore. */
    private class Remote {
        @Volatile var steer = 0f
        @Volatile var bits = 0
        @Volatile var useCount = -1
        @Volatile var at = 0L
        /** Ultimo "Usa" già eseguito (solo thread principale). */
        var usedCount = -1
    }

    private val remotes = Array(4) { Remote() }

    /** Posti degli amici che corrono la gara in corso (scelti al via: chi entra dopo aspetta la prossima). */
    private var racingSeats = emptySet<Int>()

    /** Kart seguiti dai riquadri dello schermo diviso (prima i giocatori veri). */
    var views: IntArray = intArrayOf(0)
        private set

    private var hudTimer = 0f
    private val lastHud = arrayOfNulls<String>(4)
    private val lastHudAt = LongArray(4)

    /**
     * Comandi dal pad del browser: `[1][sterzo -127..127][bit: 2 derapata, 4 freno, 8 retro][contatore Usa]`.
     * Il contatore cambia a ogni pressione di Usa (un pacchetto perso o doppio non conta due volte).
     */
    override fun onInput(seat: Int, data: ByteArray) {
        if (data.size < 4 || data[0].toInt() != 1) return
        val r = remotes.getOrNull(seat) ?: return
        r.steer = (data[1].toInt() / 127f).coerceIn(-1f, 1f)
        r.bits = data[2].toInt() and 0xFF
        r.useCount = data[3].toInt() and 0xFF
        r.at = System.nanoTime()
    }

    /** L'amico non c'è più (un minuto scollegato o tolto): il suo kart resta al robot fino alla fine. */
    override fun onSeatFreed(seat: Int) {
        racingSeats = racingSeats - seat
        remotes.getOrNull(seat)?.let {
            it.steer = 0f
            it.bits = 0
            it.at = 0L
        }
        lastHud[seat] = null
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
        val r = newRace(humans = 1, lapCount = laps) ?: return
        // Gli amici collegati al via guidano i kart 2–4 al posto dei robot.
        val friends = Party.playersOf(this).filter { it.connected && it.seat in 1 until r.karts.size }
        friends.forEach { p ->
            r.karts[p.seat].bot = false
            r.karts[p.seat].name = p.name
            remotes[p.seat].usedCount = remotes[p.seat].useCount
        }
        racingSeats = friends.map { it.seat }.toSet()
        race = r
        fx.clear()
        gfxOpen = false
        sCd = -1
        sFinalLap = false
        for (i in heard.indices) heard[i] = Heard()
        clearInput()
        finishedAt = -1f
        recordSaved = false
        newRecord = false
        results = emptyList()
        phase = Phase.PLAYING
    }

    fun resume() {
        if (phase == Phase.PAUSED) phase = Phase.PLAYING
    }

    fun toMenu() {
        clearInput()
        audio?.stopLoops()
        racingSeats = emptySet()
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
        if (phase == Phase.PLAYING) {
            phase = Phase.PAUSED
            pauseRow = 0
        }
        clearInput()
        lastNav = 0
        audio?.stopLoops()
        // In pausa il motore si ferma (e con lui gli aggiornamenti): gli amici lo sanno subito.
        race?.let { sendHud(it) }
    }

    /**
     * Indietro: in gara pausa; dai risultati al menu; nel menu e in pausa prima esce dallo schermo
     * intero, poi si può ridurre la finestra.
     */
    override fun handleBack(): Boolean = when {
        gfxOpen -> {
            openGfx(false)
            true
        }
        else -> handleBackPhase()
    }

    private fun handleBackPhase(): Boolean = when (phase) {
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
            Phase.MENU -> if (gfxOpen) {
                // A chiude il pannello (B, cioè indietro, passa da handleBack).
                if (button == GameButton.A) openGfx(false)
            } else if (button == GameButton.A) start()
            Phase.RESULTS -> if (button == GameButton.A) start()
            Phase.PAUSED -> when (button) {
                // A (Invio, Spazio): il pulsante scelto con le frecce.
                GameButton.A -> pressPause(pauseRow)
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
                // Piste in giro (dall'ultima si torna alla prima).
                val list = tracks
                if (list.size > 1) {
                    val i = list.indexOfFirst { it.id == trackId }.coerceAtLeast(0)
                    selectTrack(list[(i + delta + list.size) % list.size].id)
                }
            }
            1 -> {
                speedIdx = (speedIdx + delta).coerceIn(0, KartSettings.SPEEDS.lastIndex)
                DesktopSession.kartSpeed = speedIdx
            }
            2 -> {
                driftIdx = (driftIdx + delta).coerceIn(0, KartSettings.DRIFTS.lastIndex)
                DesktopSession.kartDrift = driftIdx
            }
            3 -> {
                laps = (laps + delta).coerceIn(1, 9)
                DesktopSession.kartLaps = laps
            }
            4 -> {
                botsIdx = (botsIdx + delta).coerceIn(0, KartSettings.BOTS.lastIndex)
                DesktopSession.kartBots = botsIdx
            }
            5 -> {
                screens = (screens + delta).coerceIn(1, 4)
                DesktopSession.kartScreens = screens
            }
            6 -> {
                soundOn = !soundOn
                DesktopSession.kartSound = soundOn
                audio?.enabled = soundOn
            }
        }
        menuRow = row
    }

    fun setPhoneSteerMode(mode: Int) {
        steerMode = mode.coerceIn(0, 2)
        DesktopSession.kartSteerMode = steerMode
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
        if (gfxOpen) {
            if (pressed and 1 != 0) gfxRow = (gfxRow - 1).coerceAtLeast(0)
            if (pressed and 2 != 0) gfxRow = (gfxRow + 1).coerceAtMost(KartGfx.ROWS)
            if (gfxRow < KartGfx.ROWS) {
                if (pressed and 4 != 0) changeGfx(gfxRow, -1)
                if (pressed and 8 != 0) changeGfx(gfxRow, 1)
            }
            return
        }
        if (pressed and 1 != 0) menuRow = (menuRow - 1).coerceAtLeast(0)
        if (pressed and 2 != 0) menuRow = (menuRow + 1).coerceAtMost(START_ROW)
        if (menuRow < START_ROW) {
            if (pressed and 4 != 0) changeSetting(menuRow, -1)
            if (pressed and 8 != 0) changeSetting(menuRow, 1)
        }
    }

    /** Pulsante [row] del menu pausa (anche dal tocco: così la scelta resta evidenziata). */
    fun pressPause(row: Int) {
        pauseRow = row
        when (row) {
            0 -> resume()
            1 -> start()
            2 -> toMenu()
            else -> toggleFullscreen()
        }
    }

    /** Menu pausa: frecce della tastiera e croce/levetta del controller scorrono i pulsanti. */
    private fun pauseNav() {
        val nav = (if (keyUp || keyLeft || padMove.y < -0.6f || padMove.x < -0.6f) 1 else 0) or
            (if (keyDown || keyRight || padMove.y > 0.6f || padMove.x > 0.6f) 2 else 0)
        val pressed = nav and lastNav.inv()
        lastNav = nav
        if (pressed and 1 != 0) pauseRow = (pauseRow - 1 + PAUSE_ROWS) % PAUSE_ROWS
        if (pressed and 2 != 0) pauseRow = (pauseRow + 1) % PAUSE_ROWS
    }

    // ------------------------------------------------------------------ Ciclo

    fun update(dt: Float) {
        val r = race ?: return
        // In pausa si leggono solo le frecce del menu (niente fotogramma nuovo: la scena resta ferma).
        if (phase == Phase.PAUSED) {
            pauseNav()
            return
        }
        when (phase) {
            Phase.MENU -> {
                menuNav()
                r.update(dt)
            }
            Phase.PLAYING -> {
                hostInput(dt, r.inputs[0])
                friendsInput(r)
                r.update(dt)
                val me = r.karts[0]
                if (me.done && !recordSaved) {
                    recordSaved = true
                    saveRecord(me)
                }
                // Fine quando sono arrivati il telefono e tutti gli amici in gara (anche se ora guida il robot).
                if (finishedAt < 0f && me.done && racingSeats.all { r.karts.getOrNull(it)?.done != false }) {
                    finishedAt = r.time
                }
                // Classifica quando sono arrivati tutti, o 6 secondi dopo l'ultimo giocatore vero.
                if (finishedAt >= 0f && (r.finishOrder.size == r.karts.size || r.time - finishedAt > 6f)) {
                    results = buildResults(r)
                    phase = Phase.RESULTS
                }
                updatePhoneInfo(r)
                sounds(r)
            }
            Phase.RESULTS -> {
                r.inputs.forEach { it.clear() }
                r.update(dt)
                sounds(r)
            }
            Phase.PAUSED -> Unit
        }
        views = viewKarts(r)
        if (phase != Phase.PAUSED) fx.update(r, dt, gfx.particles && gfx.level(views.size) >= 1)
        hudTimer += dt
        if (hudTimer >= 0.2f) {
            hudTimer = 0f
            sendHud(r)
        }
        frame++
    }

    /**
     * Suoni di tutti i kart sull'unico altoparlante, come nei giochi a schermo diviso delle console:
     * - conto alla rovescia, via e "Ultimo giro!" una volta sola;
     * - ogni kart seguito da un riquadro è un "ascoltatore": gli altri kart si sentono in base alla
     *   distanza dall'ascoltatore più vicino (i robot lontani tacciono);
     * - il kart del telefono è il più forte, gli altri un po' più bassi, e il mix si abbassa quando
     *   si sentono più motori insieme (non gracchia);
     * - ogni kart ha un motore col suo tono, così quattro motori uguali non fanno "uà-uà";
     * - oggetto preso, scintille e giri solo per i giocatori veri (dei robot non interessano).
     */
    private fun sounds(r: KartRace) {
        val a = audio ?: return
        if (r.phase == KartRace.Phase.COUNTDOWN) {
            val cd = kotlin.math.ceil(-r.time).toInt()
            if (cd != sCd && cd in 1..3) a.play(KartSound.BEEP)
            sCd = cd
        } else if (sCd > 0) {
            a.play(KartSound.GO)
            sCd = 0
        }
        val n = minOf(r.karts.size, KartAudio.MAX_KARTS)
        val ears = views
        // Volume di ogni kart: distanza dall'ascoltatore più vicino × peso (telefono 1, altri meno).
        val gains = FloatArray(n)
        var total = 0f
        for (i in 0 until n) {
            val k = r.karts[i]
            var d = Float.MAX_VALUE
            for (e in ears) {
                if (e == i) { d = 0f; break }
                val o = r.karts.getOrNull(e) ?: continue
                d = minOf(d, kotlin.math.hypot(k.x - o.x, k.y - o.y))
            }
            val near = r.track.width * HEAR_NEAR
            val far = r.track.width * HEAR_FAR
            val fall = (1f - (d - near) / (far - near)).coerceIn(0f, 1f)
            gains[i] = fall * fall * (if (i == 0) 1f else OTHER_GAIN)
            if (!k.done) total += gains[i]
        }
        val mix = 1f / kotlin.math.sqrt(maxOf(1f, total))
        for (i in 0 until n) {
            val k = r.karts[i]
            val h = heard[i]
            val g = gains[i]
            val human = i == 0 || i in racingSeats
            if (human && k.item != KartItem.NONE && h.item == KartItem.NONE) a.play(KartSound.PICKUP, gain = g)
            if (k.item == KartItem.NONE && h.item == KartItem.BALL && !k.done) a.play(KartSound.THROW, gain = g)
            h.item = k.item
            val boost = k.boost > 0f
            if (boost && !h.boost) a.play(KartSound.BOOST, gain = g)
            h.boost = boost
            val stun = k.stun > 0f
            if (stun && !h.stun) a.play(KartSound.HIT, gain = g)
            h.stun = stun
            // Scintille: un "ding" più acuto a ogni livello della derapata.
            val lv = if (k.drifting) KartRace.driftLevel(k.driftT) else 0
            if (human && lv > h.drift) a.play(KartSound.SPARK, 1f + 0.25f * lv, g)
            h.drift = lv
            if (k.maxLap > h.lap) {
                if (human && k.maxLap >= 2 && !k.done) {
                    val last = k.maxLap == r.laps && !sFinalLap
                    if (last) sFinalLap = true
                    a.play(if (last) KartSound.FINAL_LAP else KartSound.LAP, gain = maxOf(g, OTHER_GAIN))
                }
                h.lap = k.maxLap
            }
            if (human && k.done && !h.done) a.play(KartSound.FINISH, gain = maxOf(g, OTHER_GAIN))
            h.done = k.done
            // Motore: dal minimo (fermo) al massimo (turbo), col tono del kart; spento all'arrivo.
            val sp = (abs(k.forward) / r.maxSpeed).coerceIn(0f, 1.5f)
            val rate = if (k.done) 0f else (0.6f + 0.85f * sp) * ENGINE_TUNE[i]
            a.setLoops(i, rate, g * mix, if (k.drifting && !k.done) g * mix else 0f)
        }
    }

    /** Riquadri: uno per giocatore vero (telefono + amici in gara); se "Schermi" è di più, gli altri seguono i robot. */
    private fun viewKarts(r: KartRace): IntArray {
        if (phase == Phase.MENU) return intArrayOf(followed)
        val list = ArrayList<Int>(4)
        list += 0
        racingSeats.sorted().forEach { if (it < r.karts.size) list += it }
        var i = 1
        while (list.size < screens.coerceAtMost(r.karts.size) && i < r.karts.size) {
            if (i !in list) list += i
            i++
        }
        val out = list.take(4).toIntArray()
        return if (out.contentEquals(views)) views else out
    }

    /** Comandi degli amici in gara; chi è scollegato lascia guidare il robot finché non rientra. */
    private fun friendsInput(r: KartRace) {
        if (racingSeats.isEmpty()) return
        val now = System.nanoTime()
        val players = Party.playersOf(this)
        for (seat in racingSeats) {
            val k = r.karts.getOrNull(seat) ?: continue
            val p = players.firstOrNull { it.seat == seat }
            k.bot = p == null || !p.connected
            if (p != null && p.name != k.name) k.name = p.name
            val inp = r.inputs[seat]
            val rm = remotes[seat]
            // Niente comandi da mezzo secondo (Wi‑Fi che si blocca): ruote dritte, pulsanti mollati.
            val fresh = now - rm.at < 500_000_000L
            val bits = if (fresh) rm.bits else 0
            inp.steer = if (fresh) rm.steer else 0f
            inp.drift = bits and 2 != 0
            inp.brake = bits and 4 != 0
            inp.reverse = bits and 8 != 0
            inp.gas = true
            val uc = rm.useCount
            if (uc != rm.usedCount) {
                rm.usedCount = uc
                inp.use = true
            }
        }
    }

    /**
     * Stato per il pad di ogni amico (5 volte al secondo, solo se cambia o ogni 2 secondi):
     * fase, se corre, posizione, giro, oggetto, conto alla rovescia, colpito, risultato.
     */
    private fun sendHud(r: KartRace) {
        if (!Party.isOwner(this)) return
        val players = Party.playersOf(this)
        if (players.isEmpty()) return
        val now = System.currentTimeMillis()
        val ranks = r.ranks()
        for (p in players) {
            if (!p.connected) continue
            val seat = p.seat
            val racing = seat in racingSeats && phase != Phase.MENU
            val o = org.json.JSONObject().put("t", "hud")
            o.put(
                "phase",
                when (phase) {
                    Phase.MENU -> "menu"
                    Phase.PLAYING -> if (r.phase == KartRace.Phase.COUNTDOWN) "countdown" else "playing"
                    Phase.PAUSED -> "paused"
                    Phase.RESULTS -> "results"
                },
            )
            o.put("racing", racing)
            if (racing) {
                val k = r.karts[seat]
                o.put("pos", ranks.indexOf(k) + 1).put("n", r.karts.size)
                o.put("lap", k.lap.coerceIn(1, r.laps)).put("laps", r.laps)
                o.put("item", if (k.item == KartItem.NONE) "" else k.item.label)
                o.put("stun", k.stun > 0f)
                o.put("done", k.done)
                if (r.phase == KartRace.Phase.COUNTDOWN) o.put("cd", kotlin.math.ceil(-r.time).toInt())
                if (phase == Phase.RESULTS) {
                    results.firstOrNull { it.kartIndex == seat }?.let { res ->
                        o.put("final", res.pos).put("time", formatTime(res.time))
                    }
                }
            }
            val s = o.toString()
            if (s != lastHud[seat] || now - lastHudAt[seat] > 2000) {
                lastHud[seat] = s
                lastHudAt[seat] = now
                Party.send(seat, s)
            }
        }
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
        val phone = if (steerMode == STEER_ARROWS) arrowSteer else phoneSteer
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
        const val PAUSE_ROWS = 4
        const val STEER_DRAG = 0
        const val STEER_ARROWS = 1
        const val STEER_JOY = 2
        /** Suoni: fino a questa distanza (in larghezze di strada) un kart si sente pieno… */
        const val HEAR_NEAR = 1.5f
        /** …e da qui in poi non si sente più. */
        const val HEAR_FAR = 8f
        /** Volume dei kart che non sono del telefono (amici e robot). */
        const val OTHER_GAIN = 0.7f
        /** Tono di base del motore di ogni kart: diversi, così più motori vicini non battono fra loro. */
        val ENGINE_TUNE = floatArrayOf(1f, 1.1f, 0.91f, 1.2f)
        const val START_ROW = 7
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
