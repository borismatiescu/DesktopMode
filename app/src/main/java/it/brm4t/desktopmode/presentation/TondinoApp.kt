package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.DesktopSession
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

// ---------------------------------------------------------------- Costanti

/** Secondi reali per un giorno di gioco (a velocità ×1). */
private const val DAY_SECONDS = 84f
private const val HOURS_PER_SEC = 24f / DAY_SECONDS
private const val WALK_SPEED = 170f
/** Mezzo lato del riquadro di collisione dell'omino. */
private const val BODY = 13f
private const val BODY_R = 16f
private const val MEAL_PRICE = 10
private const val MAX_MEALS = 6
private const val RENT = 20
private const val START_MONEY = 60
private const val WAGE = 14f
const val TONDINO_GOAL_DAYS = 7
const val TONDINO_GOAL_MONEY = 300
/** Senza comandi per tanti secondi l'omino decide da solo (con meno efficienza). */
private const val IDLE_AUTONOMY = 6f
private const val AUTO_EFFICIENCY = 0.8f
/** Velocità del tempo mentre l'omino dorme nel letto. */
private const val SLEEP_SPEED = 4f
/** Ore minime di sonno (se non lo si sveglia a mano). */
private const val MIN_SLEEP_HOURS = 6f
/** Ore di fila a stomaco vuoto prima di perdere. */
private const val STARVE_HOURS = 6f
private const val SLOTS = 3

private val HudBg = Color(0xFF12151E)
private val Dim = Color(0xFFB0B4BC)
private val Gold = Color(0xFFFFC94A)
private val NeedRed = Color(0xFFFF5C5C)
private val Mint = Color(0xFF1DD1A1)
private val SkyBlue = Color(0xFF54A0FF)
private val Orange = Color(0xFFFF9F43)

private val TALK_LINES = listOf(
    "Che bella giornata!", "Oggi in mensa c'è la pasta!", "Il capo oggi è di buon umore.",
    "Al laghetto ci sono le anatre!", "Ci vediamo stasera al parco?", "Hai visto i saldi al negozio?",
    "Stanotte ho sognato di volare.", "Lavorare insieme è più divertente!", "Mi presti la tua ricetta?",
)

private enum class Icon { APPLE, DROP, BOLT, HEART, MOON, COIN, BAG, TREE, NOTE, TV, CLOCK }

private fun iconOf(a: TondinoAction) = when (a) {
    TondinoAction.EAT, TondinoAction.LUNCH -> Icon.APPLE
    TondinoAction.SHOP -> Icon.BAG
    TondinoAction.SHOWER -> Icon.DROP
    TondinoAction.SLEEP -> Icon.MOON
    TondinoAction.WORK -> Icon.COIN
    TondinoAction.SOFA -> Icon.TV
    TondinoAction.PARK -> Icon.NOTE
    TondinoAction.TALK -> Icon.HEART
}

private class Pop(val text: String, val color: Color, var x: Float, var y: Float, var life: Float)
private class Bit(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val max: Float, val color: Color, val size: Float)

/** Voce di un elenco (azioni, pausa, slot). */
class TItem(val label: String, val hint: String? = null, val enabled: Boolean = true)

// ---------------------------------------------------------------- Stato e logica

/**
 * "Tondino": simulazione di vita minimale. Si crea un omino (forma, colori, occhi, disegno,
 * accessorio, taglia, nome a sillabe) che vive su una piccola città: casa arredata, negozio,
 * ufficio con mensa, parco e la casa di un vicino. Fame, igiene, energia e umore calano col tempo;
 * il lavoro dà le monete per la spesa e l'affitto (a mezzanotte). Tre sfide: sopravvivere 7 giorni,
 * raggiungere le monete, oppure modalità infinita.
 *
 * Se non lo si comanda per qualche secondo, l'omino decide da solo con una semplice
 * "IA a utilità": ogni azione riceve un punteggio dalle curve dei bisogni e vince la più alta
 * (idea generale descritta da Dave Mark; nessun codice di terzi). Per spostarsi usa una ricerca
 * in ampiezza sulle caselle (TondinoWorld.kt). Il vicino è in TondinoNpc.kt.
 *
 * La partita in corso viene salvata nello stato della plancia (PresentationController.saveState);
 * in più ci sono 3 slot di salvataggio manuali (menu di pausa).
 */
class TondinoGame : InternalGame {
    enum class Phase { READY, CREATE, PLAYING, PAUSED, OVER }

    enum class Goal(val label: String) {
        SURVIVE("Sopravvivi $TONDINO_GOAL_DAYS giorni"),
        MONEY("Raggiungi $TONDINO_GOAL_MONEY monete"),
        ENDLESS("Infinita: senza fine"),
    }

    /** Elenco aperto (si sceglie con croce/levetta + A, col cursore o toccando sul telefono). */
    enum class TList { NONE, ACTIONS, PAUSE, SAVE, LOAD, TITLE }

    var phase by mutableStateOf(Phase.READY)
        private set
    var look by mutableStateOf(TondinoLook())
        private set
    var goal by mutableStateOf(Goal.SURVIVE)
        private set
    /** Riga selezionata nell'editor (0..EDIT_ROWS-1). */
    var editRow by mutableIntStateOf(0)
        private set
    var list by mutableStateOf(TList.TITLE)
        private set
    var listIndex by mutableIntStateOf(0)
        private set

    val name: String get() = look.name
    val menuOpen: Boolean get() = list == TList.ACTIONS

    var fast by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var won by mutableStateOf(false)
        private set
    var overReason by mutableStateOf("")
        private set
    var finalScore by mutableIntStateOf(0)
        private set
    var newRecord by mutableStateOf(false)
        private set
    var bestScore by mutableIntStateOf(DesktopSession.tondinoBestScore)
        private set
    var bestHours by mutableIntStateOf(DesktopSession.tondinoBestHours)
        private set
    var bestDays by mutableIntStateOf(DesktopSession.tondinoBestDays)
        private set
    var dayShown by mutableIntStateOf(1)
        private set
    var moneyShown by mutableFloatStateOf(0f)
        private set
    /** Suoni e musica (salvato nelle preferenze). */
    var soundOn by mutableStateOf(DesktopSession.tondinoSound)
        private set
    /** Azione in corso: decide anche il suono d'ambiente (russare, doccia, tastiera, TV…). */
    var activity by mutableStateOf<TondinoAction?>(null)
        private set
    /** Etichetta del pulsante A sul telefono (USA, PARLA, SMETTI…). */
    var aLabel by mutableStateOf("USA")
        private set
    /** Cambia quando si salva uno slot: l'elenco degli slot si aggiorna. */
    private var slotsVersion by mutableIntStateOf(0)

    /** Motore audio, collegato dalla finestra finché è aperta sulla TV. */
    var audio: TondinoAudio? = null

    /** Cambia a ogni fotogramma: il Canvas si ridisegna (solo disegno, niente ricomposizione). */
    var frame by mutableLongStateOf(0L)
        private set

    // --- Input ---
    override var padMove = Offset.Zero
    override var padAim = Offset.Zero
    override var touchMove = Offset.Zero
    override var keyUp = false
    override var keyDown = false
    override var keyLeft = false
    override var keyRight = false

    // --- Mondo ---
    private val rnd = Random(System.nanoTime())
    private var px = tileCx(HOME_TILE)
    private var py = tileCy(HOME_TILE)
    private var lookX = 0f
    private var lookY = 1f
    private var walkPhase = 0f
    private var moving = false
    private var fame = 80f
    private var igiene = 85f
    private var energia = 90f
    private var umore = 75f
    private var money = START_MONEY.toFloat()
    private var meals = 2
    private var day = 1
    private var hour = 7f
    private var totalHours = 0f
    private var starve = 0f
    private var saveHours = 0f
    private val warned = IntArray(4)
    private var actAuto = false
    private var actHours = 0f
    private var collapsed = false
    private var shiftEarned = 0f
    private var path: ArrayDeque<Int>? = null
    private var pending: TondinoAction? = null
    private var pendingAuto = false
    /** Il percorso porta al frigo: lì prende il cibo e poi va a tavola. */
    private var pendingFetch = false
    /** Ha il piatto in mano (preso dal frigo, da mangiare a tavola). */
    private var carrying = false
    /** Aspetta davanti al negozio/ufficio che apra. */
    private var waitFor: TondinoAction? = null
    private var waitAuto = false
    /** Giorno dell'ultimo pranzo in mensa (uno al giorno). */
    private var lunchDay = 0
    /** Dopo la pausa pranzo torna al lavoro. */
    private var resumeWork = false
    private var idleT = 0f
    private var near: Thing? = null
    private var nearNpc = false
    private var navDir = 0
    private var navT = 0f
    private var messageT = 0f
    private var time = 0f
    private var fxT = 0f
    private var npcFxT = 0f
    private var blinkT = 3f
    private val pops = ArrayList<Pop>()
    private val bits = ArrayList<Bit>()
    private val npc = TondinoNpc(TondinoLook.random(Random(7)))

    /** Ultima trasformazione del disegno: serve per convertire i clic del cursore in caselle. */
    private var drawScale = 1f
    private var drawOx = 0f
    private var drawOy = 0f

    init {
        // Ripropone l'ultimo omino creato (e l'ultima sfida).
        val saved = DesktopSession.tondinoLook
        TondinoLook.decode(saved?.substringBefore('|'))?.let { look = it }
        saved?.substringAfter('|', "")?.toIntOrNull()?.let { goal = Goal.entries[it.coerceIn(0, Goal.entries.size - 1)] }
    }

    val npcName: String get() = npc.look.name

    // ---------------------------------------------------------------- Comandi

    override fun onButton(button: GameButton, pressed: Boolean): Boolean {
        if (!pressed) return true
        when (button) {
            GameButton.A, GameButton.R2 -> pressA()
            GameButton.X, GameButton.L1, GameButton.L2 -> pressX()
            GameButton.Y, GameButton.R1 -> pressY()
        }
        return true
    }

    /** A: conferma / usa l'oggetto vicino / parla / smette l'azione in corso. */
    fun pressA() {
        if (phase == Phase.CREATE) {
            if (editRow == EDIT_ROWS - 1) startGame() else editRow++
            return
        }
        if (list != TList.NONE) {
            chooseList(listIndex)
            return
        }
        when (phase) {
            Phase.READY, Phase.OVER -> openEditor()
            Phase.PAUSED -> resume()
            Phase.PLAYING -> {
                idleT = 0f
                when {
                    activity != null -> {
                        if (collapsed) say("$name è troppo stanco: lascialo riposare") else stopActivity()
                    }
                    nearNpc -> startTalk()
                    else -> {
                        val t = near ?: nearestThing()
                        if (t != null) useThing(t) else say("Avvicinati a qualcosa da usare o premi X per le azioni")
                    }
                }
            }
            else -> Unit
        }
    }

    /** X: menu rapido delle azioni; in pausa accende/spegne l'audio. */
    fun pressX() {
        when (phase) {
            Phase.PAUSED -> toggleSound()
            Phase.PLAYING -> {
                idleT = 0f
                if (list == TList.ACTIONS) {
                    list = TList.NONE
                } else {
                    openList(TList.ACTIONS)
                    audio?.play(TondinoSound.POP)
                }
            }
            else -> Unit
        }
    }

    /** Y: velocità ×3 in partita, omino a caso nell'editor, nuova partita in pausa. */
    fun pressY() {
        when (phase) {
            Phase.PLAYING -> if (list == TList.NONE) {
                fast = !fast
                idleT = 0f
            }
            Phase.CREATE -> randomize()
            Phase.PAUSED -> openEditor()
            else -> Unit
        }
    }

    override fun togglePause() {
        when (phase) {
            Phase.PLAYING -> pause()
            Phase.PAUSED -> resume()
            Phase.READY, Phase.OVER -> openEditor()
            Phase.CREATE -> startGame()
        }
    }

    override fun pause() {
        if (phase == Phase.PLAYING) {
            phase = Phase.PAUSED
            openList(TList.PAUSE)
            DesktopSession.scheduleSavePresentation()
        }
        clearInput()
    }

    fun resume() {
        if (phase == Phase.PAUSED) {
            phase = Phase.PLAYING
            list = TList.NONE
        }
    }

    override fun handleBack(): Boolean {
        when (phase) {
            Phase.PLAYING -> {
                when {
                    list == TList.ACTIONS -> list = TList.NONE
                    path != null || waitFor != null -> cancelPlans()
                    activity != null && !collapsed -> stopActivity()
                    else -> pause()
                }
                return true
            }
            Phase.PAUSED -> if (list == TList.SAVE) {
                openList(TList.PAUSE, 1)
                return true
            }
            Phase.READY -> if (list == TList.LOAD) {
                openList(TList.TITLE, 1)
                return true
            }
            Phase.CREATE -> {
                phase = Phase.READY
                openList(TList.TITLE)
                return true
            }
            Phase.OVER -> Unit
        }
        return false
    }

    @Composable
    override fun PhoneControls(modifier: Modifier, onTouchpad: () -> Unit) {
        TondinoPhoneControls(this, modifier, onTouchpad)
    }

    fun toggleSound() {
        soundOn = !soundOn
        DesktopSession.tondinoSound = soundOn
    }

    private fun clearInput() {
        padMove = Offset.Zero
        padAim = Offset.Zero
        touchMove = Offset.Zero
        keyUp = false
        keyDown = false
        keyLeft = false
        keyRight = false
    }

    // ---------------------------------------------------------------- Elenchi (azioni, pausa, slot)

    private fun openList(kind: TList, index: Int = 0) {
        list = kind
        listIndex = index
        navDir = currentDir()
    }

    /** true se Indietro chiude l'elenco (azioni, slot); false per pausa e titolo. */
    val listHasBack: Boolean get() = list == TList.ACTIONS || list == TList.SAVE || list == TList.LOAD

    fun listItems(): List<TItem> {
        slotsVersion // lettura: l'elenco degli slot si aggiorna dopo un salvataggio
        return when (list) {
            TList.NONE -> emptyList()
            TList.ACTIONS -> MENU_ACTIONS.map { TItem(it.label, actionHint(it)) }
            TList.PAUSE -> listOf(
                TItem("Riprendi"),
                TItem("Salva partita", "$SLOTS slot"),
                TItem("Audio", if (soundOn) "acceso" else "spento"),
                TItem("Nuova partita", "lascia questa"),
            )
            TList.TITLE -> {
                val any = (0 until SLOTS).any { DesktopSession.tondinoSlot(it) != null }
                listOf(
                    TItem("Nuova partita", "crea il tuo omino"),
                    TItem("Carica partita", if (any) "$SLOTS slot" else "nessun salvataggio", any),
                )
            }
            TList.SAVE, TList.LOAD -> (0 until SLOTS).map { slotItem(it, list == TList.SAVE) } + TItem("Indietro")
        }
    }

    private fun slotItem(i: Int, saving: Boolean): TItem {
        val o = DesktopSession.tondinoSlot(i)?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?: return TItem("Slot ${i + 1} · vuoto", if (saving) "salva qui" else null, saving)
        val l = TondinoLook.decode(o.optString("look"))
        val g = Goal.entries.getOrNull(o.optInt("goal", 0))
        val hint = "giorno ${o.optInt("day", 1)} · ${o.optDouble("money", 0.0).toInt()} monete" + (g?.let { " · " + it.label.substringBefore(':').substringBefore(' ') } ?: "")
        return TItem("Slot ${i + 1} · ${l?.name ?: "?"}", hint)
    }

    fun chooseList(i: Int) {
        val items = listItems()
        if (i !in items.indices || !items[i].enabled) return
        listIndex = i
        when (list) {
            TList.ACTIONS -> {
                list = TList.NONE
                idleT = 0f
                plan(MENU_ACTIONS[i], auto = false)
            }
            TList.PAUSE -> when (i) {
                0 -> resume()
                1 -> openList(TList.SAVE)
                2 -> toggleSound()
                3 -> openEditor()
            }
            TList.TITLE -> when (i) {
                0 -> openEditor()
                1 -> openList(TList.LOAD, (0 until SLOTS).firstOrNull { DesktopSession.tondinoSlot(it) != null } ?: 0)
            }
            TList.SAVE -> if (i < SLOTS) saveSlot(i) else openList(TList.PAUSE, 1)
            TList.LOAD -> if (i < SLOTS) loadSlot(i) else openList(TList.TITLE, 1)
            TList.NONE -> Unit
        }
    }

    private fun saveSlot(i: Int) {
        val json = toJson() ?: return
        DesktopSession.setTondinoSlot(i, json.toString())
        slotsVersion++
        say("Partita salvata nello slot ${i + 1}")
        audio?.play(TondinoSound.COIN)
        openList(TList.PAUSE, 0)
    }

    private fun loadSlot(i: Int) {
        val o = DesktopSession.tondinoSlot(i)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        restore(o)
        phase = Phase.PLAYING
        list = TList.NONE
        say("Caricata la partita dello slot ${i + 1}: bentornato, $name!")
        audio?.play(TondinoSound.COIN)
        DesktopSession.scheduleSavePresentation()
    }

    // ---------------------------------------------------------------- Editor

    private fun openEditor() {
        editRow = EDIT_ROWS - 1
        phase = Phase.CREATE
        list = TList.NONE
        navDir = currentDir()
    }

    /** Clic su una riga dell'editor col cursore: la seleziona e cambia il valore (o inizia). */
    fun clickRow(row: Int) {
        editRow = row
        if (row == EDIT_ROWS - 1) startGame() else change(row, 1)
    }

    fun change(row: Int, d: Int) {
        val n = SYLLABLES.size
        val l = look
        look = when (row) {
            0 -> l.copy(shape = (l.shape + d).mod(SHAPE_NAMES.size))
            1 -> l.copy(color = (l.color + d).mod(BODY_COLORS.size))
            2 -> l.copy(color2 = (l.color2 + d).mod(BODY_COLORS.size))
            3 -> l.copy(eyes = (l.eyes + d).mod(EYE_NAMES.size))
            4 -> l.copy(pattern = (l.pattern + d).mod(PATTERN_NAMES.size))
            5 -> l.copy(accessory = (l.accessory + d).mod(ACCESSORY_NAMES.size))
            6 -> l.copy(size = (l.size + d).mod(SIZE_NAMES.size))
            7 -> l.copy(syl1 = (l.syl1 - 1 + d).mod(n - 1) + 1)
            8 -> l.copy(syl2 = (l.syl2 + d).mod(n))
            9 -> l.copy(syl3 = (l.syl3 + d).mod(n))
            else -> l
        }
        if (row == 10) goal = Goal.entries[(goal.ordinal + d).mod(Goal.entries.size)]
        audio?.play(TondinoSound.BLIP)
    }

    fun randomize() {
        look = TondinoLook.random(rnd)
        audio?.play(TondinoSound.POP)
    }

    fun rowValue(row: Int): String = when (row) {
        0 -> SHAPE_NAMES[look.shape]
        1 -> COLOR_NAMES[look.color]
        2 -> COLOR_NAMES[look.color2]
        3 -> EYE_NAMES[look.eyes]
        4 -> PATTERN_NAMES[look.pattern]
        5 -> ACCESSORY_NAMES[look.accessory]
        6 -> SIZE_NAMES[look.size]
        7 -> SYLLABLES[look.syl1].uppercase()
        8 -> SYLLABLES[look.syl2].uppercase().ifEmpty { "—" }
        9 -> SYLLABLES[look.syl3].uppercase().ifEmpty { "—" }
        10 -> goal.label
        else -> ""
    }

    private fun startGame() {
        DesktopSession.tondinoLook = look.encode() + "|" + goal.ordinal
        fame = 80f
        igiene = 85f
        energia = 90f
        umore = 75f
        money = START_MONEY.toFloat()
        meals = 2
        day = 1
        hour = 7f
        totalHours = 0f
        starve = 0f
        saveHours = 0f
        lunchDay = 0
        px = tileCx(HOME_TILE)
        py = tileCy(HOME_TILE)
        lookX = 0f
        lookY = 1f
        activity = null
        collapsed = false
        carrying = false
        cancelPlans()
        list = TList.NONE
        fast = false
        idleT = 0f
        pops.clear()
        bits.clear()
        newRecord = false
        won = false
        warned.fill(0)
        // Un vicino nuovo a ogni partita, diverso dall'omino.
        var nl = TondinoLook.random(rnd)
        if (nl.name == look.name) nl = nl.copy(syl1 = (nl.syl1 % (SYLLABLES.size - 1)) + 1)
        npc.look = nl
        npc.friendship = 10f
        npc.greetedDay = 0
        npc.lastTalk = -100f
        npc.talking = false
        npc.placeFor(hour)
        syncShown()
        phase = Phase.PLAYING
        say("Giorno 1: buona fortuna, $name! Il tuo vicino si chiama ${npc.look.name}.")
        audio?.play(TondinoSound.COIN)
        DesktopSession.scheduleSavePresentation()
    }

    // ---------------------------------------------------------------- Aggiornamento

    fun update(dt: Float) {
        time += dt
        if (messageT > 0f) {
            messageT -= dt
            if (messageT <= 0f) message = null
        }
        when {
            phase == Phase.CREATE -> navTick(dt)
            list != TList.NONE -> navTick(dt)
            phase == Phase.PLAYING -> simulate(dt)
        }
        if (phase == Phase.PLAYING || phase == Phase.CREATE) {
            updateFx(dt)
            frame++
        }
    }

    private fun say(text: String) {
        message = text
        messageT = 3.2f
    }

    private fun moveInput(): Offset {
        var mx = padMove.x + touchMove.x + (if (keyRight) 1f else 0f) - (if (keyLeft) 1f else 0f)
        var my = padMove.y + touchMove.y + (if (keyDown) 1f else 0f) - (if (keyUp) 1f else 0f)
        val l = hypot(mx, my)
        if (l > 1f) {
            mx /= l
            my /= l
        }
        return Offset(mx, my)
    }

    /** Direzione "a scatti" per i menu: 0 nessuna, 1 su, 2 destra, 3 giù, 4 sinistra. */
    private fun currentDir(): Int {
        val m = moveInput()
        return when {
            abs(m.x) < 0.5f && abs(m.y) < 0.5f -> 0
            abs(m.x) > abs(m.y) -> if (m.x > 0) 2 else 4
            else -> if (m.y > 0) 3 else 1
        }
    }

    /** Menu con levetta/croce/joystick: prima pressione subito, poi ripetizione tenendo premuto. */
    private fun navTick(dt: Float) {
        val dir = currentDir()
        if (dir != navDir) {
            navDir = dir
            if (dir != 0) {
                nav(dir)
                navT = 0.4f
            }
        } else if (dir != 0) {
            navT -= dt
            if (navT <= 0f) {
                nav(dir)
                navT = 0.13f
            }
        }
    }

    private fun nav(dir: Int) {
        if (phase == Phase.CREATE) {
            when (dir) {
                1 -> editRow = (editRow - 1).mod(EDIT_ROWS)
                3 -> editRow = (editRow + 1).mod(EDIT_ROWS)
                2 -> change(editRow, 1)
                4 -> change(editRow, -1)
            }
            if (dir == 1 || dir == 3) audio?.play(TondinoSound.BLIP)
        } else if (list != TList.NONE) {
            val n = listItems().size
            if (n == 0) return
            when (dir) {
                1 -> listIndex = (listIndex - 1).mod(n)
                3 -> listIndex = (listIndex + 1).mod(n)
                else -> return
            }
            audio?.play(TondinoSound.BLIP)
        }
    }

    /** Stato dell'azione per il menu: suggerimento (orari, costi, frigo vuoto…). */
    fun actionHint(a: TondinoAction): String? = when (a) {
        TondinoAction.EAT -> if (carrying) "piatto in mano" else if (meals <= 0) "frigo vuoto" else "$meals pasti"
        TondinoAction.SHOP -> if (!shopOpen()) "chiuso (8–20)" else "$MEAL_PRICE monete a pasto"
        TondinoAction.WORK -> if (!officeOpen()) "chiuso (9–18)" else "${WAGE.toInt()} monete/ora"
        TondinoAction.LUNCH -> when {
            lunchDay == day -> "già pranzato oggi"
            !lunchOpen() -> "12–15"
            else -> "aperta"
        }
        TondinoAction.SLEEP -> if (isNight()) "è notte" else "almeno ${MIN_SLEEP_HOURS.toInt()} ore"
        else -> null
    }

    private fun shopOpen() = hour >= 8f && hour < 20f
    private fun officeOpen() = hour >= 9f && hour < 18f
    private fun lunchOpen() = hour >= 12f && hour < 15f
    private fun isNight() = hour >= 22f || hour < 6f

    /** Velocità del tempo: ×4 da sola mentre dorme nel letto, ×3 a scelta con Y. */
    private fun timeScale() = when {
        activity == TondinoAction.SLEEP && !collapsed -> SLEEP_SPEED
        fast -> 3f
        else -> 1f
    }

    private fun simulate(dt: Float) {
        val simDt = dt * timeScale()
        moving = false
        val m = moveInput()
        val ml = m.getDistance()
        if (ml > 0.3f && !collapsed) {
            // Comando diretto: annulla il percorso e l'azione in corso.
            idleT = 0f
            cancelPlans()
            if (activity != null) stopActivity()
            moveBy(m.x * WALK_SPEED * simDt, m.y * WALK_SPEED * simDt)
            lookX = m.x / ml
            lookY = m.y / ml
            moving = true
        } else {
            followPath(simDt)
        }
        if (moving) walkPhase += simDt * 12f

        val h = simDt * HOURS_PER_SEC
        npc.update(simDt, hour)
        updateNeeds(h)
        if (phase != Phase.PLAYING) return
        advanceClock(h)
        if (phase != Phase.PLAYING) return
        lunchBreak()
        checkActivity()
        checkWaiting()
        autonomy(dt)
        greet()
        val free = activity == null && path == null
        nearNpc = free && npc.state != NState.SLEEP && hypot(px - npc.drawX(), py - npc.drawY()) < 46f
        near = if (free && !nearNpc) nearestThing() else null
        val label = when {
            activity != null -> if (collapsed) "…" else "SMETTI"
            nearNpc -> "PARLA"
            else -> "USA"
        }
        if (label != aLabel) aLabel = label
        syncShown()
    }

    private fun syncShown() {
        if (dayShown != day) dayShown = day
        moneyShown = money
    }

    private fun cancelPlans() {
        path = null
        pending = null
        pendingFetch = false
        waitFor = null
        resumeWork = false
    }

    // --- Movimento e collisioni (riquadro contro caselle, un asse alla volta) ---

    private fun walkableAt(x: Float, y: Float): Boolean {
        if (x < 0f || y < MAP_Y || x >= TW || y >= TH) return false
        val tx = (x / TILE).toInt()
        val ty = ((y - MAP_Y) / TILE).toInt()
        return !BLOCKED[ty * COLS + tx]
    }

    private fun free(x: Float, y: Float) =
        walkableAt(x - BODY, y - BODY) && walkableAt(x + BODY, y - BODY) &&
            walkableAt(x - BODY, y + BODY) && walkableAt(x + BODY, y + BODY)

    /**
     * Sposta l'omino; se sbatte, lo "accompagna" verso il centro della fila/colonna libera,
     * così si infila nelle porte senza dover essere allineati al pixel.
     */
    private fun moveBy(dx: Float, dy: Float) {
        if (dx != 0f) {
            if (free(px + dx, py)) {
                px += dx
            } else {
                val cy = MAP_Y + (((py - MAP_Y) / TILE).toInt() + 0.5f) * TILE
                if (abs(cy - py) > 0.5f && free(px + dx, cy) && abs(dy) < abs(dx)) {
                    val s = min(abs(dx), abs(cy - py))
                    if (free(px, py + Math.copySign(s, cy - py))) py += Math.copySign(s, cy - py)
                }
            }
        }
        if (dy != 0f) {
            if (free(px, py + dy)) {
                py += dy
            } else {
                val cx = ((px / TILE).toInt() + 0.5f) * TILE
                if (abs(cx - px) > 0.5f && free(cx, py + dy) && abs(dx) < abs(dy)) {
                    val s = min(abs(dy), abs(cx - px))
                    if (free(px + Math.copySign(s, cx - px), py)) px += Math.copySign(s, cx - px)
                }
            }
        }
    }

    private fun followPath(simDt: Float) {
        val p = path ?: return
        var step = WALK_SPEED * simDt * (if (pendingAuto) 0.85f else 1f)
        while (step > 0f && p.isNotEmpty()) {
            val tx = tileCx(p.first())
            val ty = tileCy(p.first())
            val dx = tx - px
            val dy = ty - py
            val d = hypot(dx, dy)
            if (d <= step) {
                px = tx
                py = ty
                step -= d
                p.removeFirst()
            } else {
                px += dx / d * step
                py += dy / d * step
                lookX = dx / d
                lookY = dy / d
                step = 0f
            }
            moving = true
        }
        if (p.isEmpty()) {
            path = null
            val a = pending
            pending = null
            if (pendingFetch) {
                pendingFetch = false
                takeFood(pendingAuto)
            } else if (a != null) {
                arrive(a, pendingAuto)
            }
        }
    }

    /** Va verso l'oggetto dell'azione e la inizia all'arrivo. */
    private fun plan(a: TondinoAction, auto: Boolean): Boolean {
        var target = thingFor(a).useTile
        var fetch = false
        when (a) {
            TondinoAction.EAT -> if (!carrying) {
                if (meals <= 0) {
                    if (!auto) say("Frigo vuoto: prima fai la spesa")
                    return false
                }
                target = thing(Kind.FRIDGE).useTile
                fetch = true
            }
            TondinoAction.SHOP -> if (money < MEAL_PRICE) {
                if (!auto) say("Non hai abbastanza monete")
                return false
            } else if (!shopOpen() && auto) {
                return false
            }
            TondinoAction.LUNCH -> {
                if (lunchDay == day) {
                    if (!auto) say("Oggi hai già pranzato in mensa")
                    return false
                }
                if (!lunchOpen()) {
                    if (!auto) say("La mensa è aperta dalle 12 alle 15")
                    return false
                }
            }
            // Ufficio chiuso: ci va lo stesso (lo dirà una volta davanti).
            TondinoAction.WORK -> if (!officeOpen() && auto) return false
            else -> Unit
        }
        if (activity != null) stopActivity()
        val p = findPath(tileOf(px, py), target) ?: return false
        path = p
        pending = a
        pendingAuto = auto
        pendingFetch = fetch
        waitFor = null
        return true
    }

    /** Oggetto utilizzabile a portata (A), il più vicino. */
    private fun nearestThing(): Thing? {
        var best: Thing? = null
        var bestD = 30f
        for (t in THINGS) {
            if (!t.kind.usable) continue
            val cx = px.coerceIn(t.left, t.right)
            val cy = py.coerceIn(t.top, t.bottom)
            val d = hypot(px - cx, py - cy)
            if (d < bestD) {
                bestD = d
                best = t
            }
        }
        return best
    }

    private fun useThing(t: Thing) {
        cancelPlans()
        if (t.kind == Kind.FRIDGE) {
            if (carrying) plan(TondinoAction.EAT, false) else takeFood(false)
            return
        }
        val a = t.kind.action ?: return
        if (a == TondinoAction.EAT) plan(a, false) else arrive(a, false)
    }

    // --- Azioni ---

    /** Arrivato davanti all'oggetto: se è chiuso lo dice (e se apre a breve aspetta lì). */
    private fun arrive(a: TondinoAction, auto: Boolean) {
        when {
            a == TondinoAction.WORK && !officeOpen() -> {
                if (hour >= 5f && hour < 9f) {
                    waitFor = a
                    waitAuto = auto
                    say("L'ufficio è chiuso, apre alle 9: $name aspetta qui")
                } else {
                    say("L'ufficio è chiuso (apre alle 9, chiude alle 18)")
                }
                return
            }
            a == TondinoAction.SHOP && !shopOpen() -> {
                if (hour >= 6f && hour < 8f) {
                    waitFor = a
                    waitAuto = auto
                    say("Il negozio è chiuso, apre alle 8: $name aspetta qui")
                } else {
                    say("Il negozio è chiuso (8–20)")
                }
                return
            }
        }
        startActivity(a, auto)
    }

    private fun checkWaiting() {
        val w = waitFor ?: return
        if (path != null || activity != null) return
        val open = if (w == TondinoAction.WORK) officeOpen() else shopOpen()
        if (open) {
            waitFor = null
            say(if (w == TondinoAction.WORK) "Si apre! Al lavoro." else "Il negozio ha aperto!")
            startActivity(w, waitAuto)
        }
    }

    /** Dal frigo: prende un pasto e lo porta a tavola. */
    private fun takeFood(auto: Boolean) {
        if (meals <= 0) {
            if (!auto) say("Frigo vuoto: prima fai la spesa")
            return
        }
        meals--
        carrying = true
        val f = thing(Kind.FRIDGE)
        pops += Pop("piatto pronto", Color.White, f.cx, f.top - 6f, 1.2f)
        audio?.play(TondinoSound.POP)
        plan(TondinoAction.EAT, auto)
    }

    private fun startActivity(a: TondinoAction, auto: Boolean) {
        when (a) {
            TondinoAction.SHOP -> {
                buy(if (auto) 3 else 1)
                if (auto) idleT = IDLE_AUTONOMY - 1.5f
                return
            }
            TondinoAction.EAT -> {
                if (!carrying) {
                    plan(a, auto)
                    return
                }
                carrying = false
            }
            TondinoAction.WORK -> {
                if (energia < 12f) {
                    if (!auto) say("$name è troppo stanco per lavorare")
                    return
                }
                shiftEarned = 0f
            }
            TondinoAction.LUNCH -> {
                if (lunchDay == day) {
                    if (!auto) say("Oggi hai già pranzato in mensa")
                    return
                }
                if (!lunchOpen()) {
                    if (!auto) say("La mensa è aperta dalle 12 alle 15")
                    return
                }
                lunchDay = day
            }
            TondinoAction.TALK -> return
            else -> Unit
        }
        val t = thingFor(a)
        px = tileCx(t.useTile)
        py = tileCy(t.useTile)
        activity = a
        actAuto = auto
        actHours = 0f
        collapsed = false
        audio?.play(if (a == TondinoAction.EAT || a == TondinoAction.LUNCH) TondinoSound.EAT else TondinoSound.POP)
    }

    private fun startTalk() {
        if (npc.state == NState.SLEEP) {
            say("$npcName dorme: meglio non svegliarlo")
            return
        }
        cancelPlans()
        activity = TondinoAction.TALK
        actAuto = false
        actHours = 0f
        npc.talking = true
        lookX = (npc.drawX() - px).let { if (abs(it) < 1f) 0f else it / abs(it) }
        lookY = 0f
        npc.lookX = -lookX
        npc.lookY = 0f
        val recent = totalHours - npc.lastTalk < 4f
        val gain = when {
            recent -> 2f
            npc.state == NState.PARK -> 12f
            else -> 8f
        }
        npc.friendship = (npc.friendship + gain).coerceAtMost(100f)
        npc.lastTalk = totalHours
        say("$npcName: " + TALK_LINES[rnd.nextInt(TALK_LINES.size)])
        pops += Pop("♥ +${gain.toInt()}", Color(0xFFF78FB3), npc.drawX(), npc.drawY() - 30f, 1.6f)
        audio?.play(TondinoSound.POP)
    }

    private fun stopActivity() {
        val a = activity ?: return
        if (a == TondinoAction.WORK && shiftEarned >= 1f) {
            say("Turno finito: +${shiftEarned.toInt()} monete")
            audio?.play(TondinoSound.COIN)
        }
        if (a == TondinoAction.TALK) npc.talking = false
        activity = null
        collapsed = false
        if (actAuto) idleT = IDLE_AUTONOMY - 2f
    }

    /** Alle 13, se sta lavorando e non ha ancora pranzato, va in mensa e poi torna alla scrivania. */
    private fun lunchBreak() {
        if (activity != TondinoAction.WORK || lunchDay == day || hour < 13f || hour >= 14.5f) return
        val auto = actAuto
        activity = null
        if (plan(TondinoAction.LUNCH, auto)) {
            resumeWork = true
            say("Pausa pranzo: $name va in mensa (gratis)!")
        } else {
            activity = TondinoAction.WORK
        }
    }

    private fun buy(count: Int) {
        var bought = 0
        repeat(count) {
            if (meals >= MAX_MEALS) {
                if (bought == 0) say("Il frigo è pieno ($MAX_MEALS pasti)")
                return@repeat
            }
            if (money < MEAL_PRICE) {
                if (bought == 0) say("Non hai abbastanza monete")
                return@repeat
            }
            money -= MEAL_PRICE
            meals++
            bought++
        }
        if (bought > 0) {
            val t = thingFor(TondinoAction.SHOP)
            pops += Pop("-${bought * MEAL_PRICE}", Gold, t.cx, t.top - 8f, 1.4f)
            audio?.play(TondinoSound.CASH)
            say(if (bought == 1) "Comprato 1 pasto (in frigo: $meals)" else "Comprati $bought pasti (in frigo: $meals)")
        }
    }

    // --- Bisogni (variazioni per ora di gioco) ---

    private fun need(v: Float, exp: Float = 2f) = ((100f - v) / 100f).coerceIn(0f, 1f).pow(exp)

    /**
     * Ogni bisogno cala in modo prevedibile (valori per ora di gioco):
     * fame si svuota in ~22 ore, igiene in ~45, energia in ~33 da sveglio, umore in ~40.
     * Durante un'azione rilassante gli altri bisogni calano a metà velocità; se fame, energia
     * e igiene sono tutte sopra 60 l'umore sale da solo. Il sonno dura almeno 6 ore.
     */
    private fun updateNeeds(h: Float) {
        val eff = if (actAuto) AUTO_EFFICIENCY else 1f
        val act = activity
        val calm = if (act != null && act != TondinoAction.WORK && !collapsed) 0.5f else 1f
        var dFame = -4.5f * calm
        var dIg = -2.2f * calm
        var dEn = -3f * calm
        var dUm = -2.5f * calm
        when (act) {
            TondinoAction.SLEEP -> {
                dEn = if (collapsed) 8f else 12f * eff * (if (isNight()) 1.25f else 1f)
                dFame = -1.8f
                dIg = -0.6f
                dUm = if (collapsed) -2f else 0.6f
            }
            TondinoAction.EAT -> {
                dFame = 90f * eff
                dUm += 3f
            }
            TondinoAction.LUNCH -> {
                dFame = 110f
                dUm += 5f
            }
            TondinoAction.SHOWER -> {
                dIg = 110f * eff
                dUm += 4f
            }
            // Più veloce quando si è molto giù (recupero "a curva"), più lento verso il pieno.
            TondinoAction.SOFA -> dUm = (12f + 14f * need(umore, 1f)) * eff
            TondinoAction.PARK -> {
                dUm = (if (hour in 7f..21f) 16f + 16f * need(umore, 1f) else 8f) * eff
                dIg -= 0.6f
            }
            TondinoAction.TALK -> dUm = 30f
            TondinoAction.WORK -> {
                dEn -= 2f
                dUm -= 1.5f
                dIg -= 1f
                // Paga in base a come sta: stanco, triste o sporco rende meno; col vicino accanto rende di più.
                var perf = 0.35f + 0.65f * ((energia + umore + igiene) / 300f)
                if (igiene < 20f) perf *= 0.6f
                if (npc.working(hour)) perf *= 1.1f + npc.friendship / 100f * 0.2f
                val earn = WAGE * perf * eff * h
                money += earn
                shiftEarned += earn
            }
            TondinoAction.SHOP, null -> if (moving) dIg -= 0.5f
        }
        var low = 0
        if (fame < 25f) low++
        if (energia < 25f) low++
        if (igiene < 25f) low++
        dUm -= 1.2f * low
        if (fame > 60f && energia > 60f && igiene > 60f && act != TondinoAction.WORK) dUm += 1f
        fame = (fame + dFame * h).coerceIn(0f, 100f)
        igiene = (igiene + dIg * h).coerceIn(0f, 100f)
        energia = (energia + dEn * h).coerceIn(0f, 100f)
        umore = (umore + dUm * h).coerceIn(0f, 100f)
        if (activity != null) actHours += h
        alert(0, fame, "$name ha fame", "$name sta morendo di fame: mangia o fai la spesa!")
        alert(1, igiene, "$name avrebbe bisogno di una doccia", "$name è sporchissimo: doccia!")
        alert(2, energia, "$name è stanco", "$name sta per crollare dal sonno!")
        alert(3, umore, "$name è un po' giù", "$name è triste: divano, TV, parco o due chiacchiere!")

        if (fame <= 0f) {
            starve += h
            if (starve >= STARVE_HOURS) {
                if (goal == Goal.ENDLESS) {
                    faint()
                } else {
                    gameOver(false, "$name è svenuto dalla fame.")
                    return
                }
            }
        } else {
            starve = 0f
        }
        if (energia <= 0f && activity != TondinoAction.SLEEP) {
            cancelPlans()
            if (activity == TondinoAction.TALK) npc.talking = false
            activity = TondinoAction.SLEEP
            actAuto = true
            actHours = 0f
            collapsed = true
            umore = max(0f, umore - 10f)
            say("$name crolla dal sonno!")
            audio?.play(TondinoSound.FAINT)
        }
        if (goal == Goal.MONEY && money >= TONDINO_GOAL_MONEY) gameOver(true, "$name ha messo da parte $TONDINO_GOAL_MONEY monete!")
    }

    /** Avviso una volta sola quando il bisogno scende sotto 30 e poi sotto 15 (si riarma sopra 40). */
    private fun alert(i: Int, v: Float, mild: String, urgent: String) {
        when {
            v > 40f -> warned[i] = 0
            v < 15f && warned[i] < 2 -> {
                warned[i] = 2
                say(urgent)
                audio?.play(TondinoSound.ALERT)
            }
            v < 30f && warned[i] < 1 -> {
                warned[i] = 1
                say(mild)
                audio?.play(TondinoSound.ALERT)
            }
        }
    }

    /** Modalità infinita: niente fine partita, ma svenire costa caro. */
    private fun faint() {
        money = max(0f, money - 30f)
        fame = 35f
        umore = max(0f, umore - 20f)
        starve = 0f
        if (activity == TondinoAction.TALK) npc.talking = false
        activity = null
        collapsed = false
        carrying = false
        cancelPlans()
        px = tileCx(HOME_TILE)
        py = tileCy(HOME_TILE)
        say("$name è svenuto dalla fame: l'hanno soccorso e riportato a casa (-30 monete)")
        audio?.play(TondinoSound.FAINT)
    }

    private fun checkActivity() {
        val a = activity ?: return
        val done = when (a) {
            TondinoAction.EAT, TondinoAction.LUNCH -> actHours >= 0.5f || fame >= 99.5f
            TondinoAction.SHOWER -> igiene >= 99.5f
            TondinoAction.SLEEP -> if (collapsed) energia >= 45f else energia >= 99.5f && actHours >= MIN_SLEEP_HOURS
            TondinoAction.SOFA, TondinoAction.PARK -> umore >= 99.5f
            TondinoAction.TALK -> actHours >= 0.6f
            TondinoAction.WORK -> {
                if (!officeOpen()) {
                    true
                } else if (energia <= 8f) {
                    say("$name è sfinito: basta lavoro per oggi")
                    true
                } else {
                    false
                }
            }
            TondinoAction.SHOP -> true
        }
        if (!done) return
        val auto = actAuto
        stopActivity()
        if (a == TondinoAction.LUNCH && resumeWork) {
            resumeWork = false
            if (officeOpen() && plan(TondinoAction.WORK, auto)) say("Pancia piena: si torna alla scrivania")
        }
    }

    private fun advanceClock(h: Float) {
        hour += h
        totalHours += h
        saveHours += h
        if (saveHours >= 4f) {
            saveHours = 0f
            DesktopSession.scheduleSavePresentation()
        }
        if (hour >= 24f) {
            hour -= 24f
            day++
            newDay()
        }
    }

    /** Mezzanotte: affitto, record della modalità infinita, vittoria nella sfida dei giorni. */
    private fun newDay() {
        val home = thingFor(TondinoAction.SLEEP)
        if (money >= RENT) {
            money -= RENT
            pops += Pop("-$RENT affitto", Gold, home.cx, home.top - 8f, 2f)
            say("Giorno $day · pagato l'affitto ($RENT monete)")
            audio?.play(TondinoSound.COIN)
        } else {
            money = 0f
            umore = max(0f, umore - 25f)
            say("Giorno $day · affitto non pagato: $name è giù di morale")
            audio?.play(TondinoSound.ALERT)
        }
        if (goal == Goal.ENDLESS && day - 1 > bestDays) {
            bestDays = day - 1
            DesktopSession.tondinoBestDays = bestDays
        }
        DesktopSession.scheduleSavePresentation()
        if (goal == Goal.SURVIVE && day > TONDINO_GOAL_DAYS) gameOver(true, "$name ha superato $TONDINO_GOAL_DAYS giorni!")
    }

    private fun gameOver(win: Boolean, reason: String) {
        phase = Phase.OVER
        won = win
        overReason = reason
        list = TList.NONE
        if (activity == TondinoAction.TALK) npc.talking = false
        activity = null
        cancelPlans()
        newRecord = false
        if (win) {
            if (goal == Goal.SURVIVE) {
                finalScore = money.toInt() + ((fame + igiene + energia + umore) / 2f).toInt()
                if (finalScore > bestScore) {
                    bestScore = finalScore
                    DesktopSession.tondinoBestScore = finalScore
                    newRecord = true
                }
            } else {
                finalScore = ceil(totalHours).toInt()
                if (bestHours == 0 || finalScore < bestHours) {
                    bestHours = finalScore
                    DesktopSession.tondinoBestHours = finalScore
                    newRecord = true
                }
            }
        } else {
            finalScore = 0
        }
        audio?.play(if (win) TondinoSound.WIN else TondinoSound.LOSE)
        syncShown()
        clearInput()
        // La partita finita non va più ripristinata.
        DesktopSession.scheduleSavePresentation()
    }

    // --- IA a utilità: quando non lo si comanda ---

    private fun autonomy(dt: Float) {
        if (activity != null || path != null || waitFor != null) return
        idleT += dt
        if (idleT < IDLE_AUTONOMY) return
        idleT = IDLE_AUTONOMY - 2.5f
        val a = bestAction() ?: return
        plan(a, auto = true)
    }

    private fun bestAction(): TondinoAction? {
        var best: TondinoAction? = null
        var bestScore = 0.12f
        for (a in MENU_ACTIONS) {
            val score = when (a) {
                TondinoAction.EAT -> if (meals > 0 || carrying) need(fame) * 1.3f else 0f
                TondinoAction.LUNCH -> if (lunchOpen() && lunchDay != day) need(fame, 1.5f) * 1.6f + 0.25f else 0f
                TondinoAction.SHOP -> when {
                    !shopOpen() || money < MEAL_PRICE || meals >= MAX_MEALS -> 0f
                    meals == 0 -> need(fame, 1.5f) * 1.2f + 0.15f
                    meals <= 1 && money >= 3 * MEAL_PRICE -> 0.25f
                    else -> 0f
                }
                TondinoAction.SHOWER -> need(igiene) * 1.1f
                TondinoAction.SLEEP -> need(energia) * (if (isNight()) 1.6f else 0.9f) + (if (isNight() && energia < 80f) 0.3f else 0f)
                TondinoAction.WORK -> if (officeOpen() && energia > 35f && umore > 20f) 0.35f + (if (money < 40f) 0.35f else 0f) else 0f
                TondinoAction.SOFA -> need(umore)
                TondinoAction.PARK -> if (hour in 8f..20f) need(umore) * 1.1f else 0f
                TondinoAction.TALK -> 0f
            } + rnd.nextFloat() * 0.04f
            if (score > bestScore) {
                bestScore = score
                best = a
            }
        }
        return best
    }

    /** Il vicino saluta (una volta al giorno) se ci si incontra al parco. */
    private fun greet() {
        if (npc.state != NState.PARK || npc.greetedDay == day || activity == TondinoAction.SLEEP) return
        if (hypot(px - npc.drawX(), py - npc.drawY()) > 4.5f * TILE) return
        npc.greetedDay = day
        pops += Pop("Ciao!", Color.White, npc.drawX(), npc.drawY() - 34f, 1.8f)
        say("$npcName ti saluta dal parco: avvicinati e premi A per parlare")
        audio?.play(TondinoSound.POP)
    }

    // --- Clic col cursore sulla mappa: va lì, usa l'oggetto cliccato o parla col vicino ---

    fun tap(pos: Offset) {
        if (phase != Phase.PLAYING || list != TList.NONE) return
        val x = (pos.x - drawOx) / drawScale
        val y = (pos.y - drawOy) / drawScale
        if (x < 0f || x >= TW || y < MAP_Y || y >= TH) return
        idleT = 0f
        if (hypot(x - npc.drawX(), y - npc.drawY()) < 24f) {
            if (nearNpc) {
                startTalk()
            } else {
                cancelPlans()
                if (activity != null) stopActivity()
                path = findPath(tileOf(px, py), tileOf(npc.px, npc.py))
            }
            return
        }
        val t = THINGS.firstOrNull { it.kind.usable && x in it.left..it.right && y in it.top..it.bottom }
        if (t != null) {
            cancelPlans()
            if (t.kind == Kind.FRIDGE) plan(TondinoAction.EAT, false) else t.kind.action?.let { plan(it, false) }
            return
        }
        val dest = tileOf(x, y)
        if (BLOCKED[dest] || collapsed) return
        cancelPlans()
        if (activity != null) stopActivity()
        path = findPath(tileOf(px, py), dest)
        pendingAuto = false
    }

    // --- Effetti (particelle e scritte) ---

    private fun updateFx(dt: Float) {
        blinkT -= dt
        if (blinkT < -0.15f) blinkT = 2f + rnd.nextFloat() * 3f
        if (phase == Phase.PLAYING && list == TList.NONE) {
            fxT -= dt
            val (dx, dy) = drawPos()
            when (activity) {
                TondinoAction.SLEEP -> if (fxT <= 0f) {
                    fxT = 0.9f
                    pops += Pop("z", Color(0xFFDDE6FF), dx + 12f, dy - 22f, 1.6f)
                }
                TondinoAction.SHOWER -> bits += Bit(dx + (rnd.nextFloat() - 0.5f) * 30f, dy - 28f, 0f, 140f, 0.3f, 0.3f, Color(0xFFBFEFFF), 2f)
                TondinoAction.SOFA, TondinoAction.PARK -> if (fxT <= 0f) {
                    fxT = 1.1f
                    pops += Pop("♪", Color(0xFFFFE08A), dx + (rnd.nextFloat() - 0.5f) * 24f, dy - 26f, 1.5f)
                }
                TondinoAction.TALK -> if (fxT <= 0f) {
                    fxT = 0.7f
                    pops += Pop(if (rnd.nextBoolean()) "…" else "!", Color.White, (dx + npc.drawX()) / 2f, dy - 34f, 1f)
                }
                TondinoAction.WORK -> if (fxT <= 0f) {
                    fxT = 1.3f
                    val t = thingFor(TondinoAction.WORK)
                    pops += Pop("+", Gold, t.cx + (rnd.nextFloat() - 0.5f) * 24f, t.top, 1.2f)
                }
                TondinoAction.EAT, TondinoAction.LUNCH -> if (rnd.nextFloat() < 0.3f) {
                    bits += Bit(dx, dy - 4f, (rnd.nextFloat() - 0.5f) * 70f, -50f, 0.5f, 0.5f, Color(0xFFE2B36B), 2f)
                }
                else -> Unit
            }
            npcFxT -= dt
            if (npc.state == NState.SLEEP && npcFxT <= 0f) {
                npcFxT = 1.2f
                pops += Pop("z", Color(0xFFDDE6FF), npc.drawX() + 12f, npc.drawY() - 22f, 1.6f)
            }
        }
        val pi = pops.iterator()
        while (pi.hasNext()) {
            val p = pi.next()
            p.life -= dt
            p.y -= 26f * dt
            if (p.life <= 0f) pi.remove()
        }
        val bi = bits.iterator()
        while (bi.hasNext()) {
            val b = bi.next()
            b.life -= dt
            b.x += b.vx * dt
            b.y += b.vy * dt
            b.vy += 180f * dt
            if (b.life <= 0f) bi.remove()
        }
        if (bits.size > 200) bits.subList(0, bits.size - 200).clear()
        if (pops.size > 60) pops.subList(0, pops.size - 60).clear()
    }

    /** Dove si disegna l'omino: dentro il letto/la doccia/sul divano, sulla sedia a tavola. */
    private fun drawPos(): Pair<Float, Float> {
        val a = activity
        if (a == null || collapsed || a == TondinoAction.TALK) return px to py
        val t = thingFor(a)
        return when (a) {
            TondinoAction.SLEEP -> t.cx to t.top + 24f
            TondinoAction.SHOWER, TondinoAction.SOFA, TondinoAction.PARK -> t.cx to t.cy - 4f
            else -> px to py
        }
    }

    // ---------------------------------------------------------------- Salvataggio

    /** Partita in corso in JSON (null se non c'è una partita da riprendere). */
    fun toJson(): JSONObject? {
        if (phase != Phase.PLAYING && phase != Phase.PAUSED) return null
        return JSONObject()
            .put("v", 2)
            .put("look", look.encode())
            .put("goal", goal.ordinal)
            .put("x", px.toDouble())
            .put("y", py.toDouble())
            .put("fame", fame.toDouble())
            .put("igiene", igiene.toDouble())
            .put("energia", energia.toDouble())
            .put("umore", umore.toDouble())
            .put("money", money.toDouble())
            .put("meals", meals)
            .put("carrying", carrying)
            .put("day", day)
            .put("hour", hour.toDouble())
            .put("total", totalHours.toDouble())
            .put("starve", starve.toDouble())
            .put("lunchDay", lunchDay)
            .put("npc", npc.toJson())
    }

    /** Ripristina una partita salvata (anche dei salvataggi della versione precedente): riparte in pausa. */
    fun restore(o: JSONObject) {
        runCatching {
            look = TondinoLook.decode(o.optString("look"))
                ?: TondinoLook(
                    shape = o.optInt("shape", 0), color = o.optInt("color", 0),
                    syl1 = o.optInt("s1", 1), syl2 = o.optInt("s2", 0), syl3 = o.optInt("s3", 0),
                ).fixed()
            goal = Goal.entries[o.optInt("goal", 0).coerceIn(0, Goal.entries.size - 1)]
            fame = o.optDouble("fame", 80.0).toFloat().coerceIn(0f, 100f)
            igiene = o.optDouble("igiene", 80.0).toFloat().coerceIn(0f, 100f)
            energia = o.optDouble("energia", 80.0).toFloat().coerceIn(0f, 100f)
            umore = o.optDouble("umore", 80.0).toFloat().coerceIn(0f, 100f)
            money = o.optDouble("money", START_MONEY.toDouble()).toFloat().coerceAtLeast(0f)
            meals = o.optInt("meals", 0).coerceIn(0, MAX_MEALS)
            carrying = o.optBoolean("carrying", false)
            day = o.optInt("day", 1).coerceAtLeast(1)
            hour = o.optDouble("hour", 7.0).toFloat().coerceIn(0f, 23.99f)
            totalHours = o.optDouble("total", 0.0).toFloat()
            starve = o.optDouble("starve", 0.0).toFloat()
            lunchDay = o.optInt("lunchDay", 0)
            // La mappa della versione precedente era diversa: posizione valida solo dai salvataggi nuovi.
            val x = o.optDouble("x", -1.0).toFloat()
            val y = o.optDouble("y", -1.0).toFloat()
            if (o.optInt("v", 1) >= 2 && free(x, y)) {
                px = x
                py = y
            } else {
                px = tileCx(HOME_TILE)
                py = tileCy(HOME_TILE)
            }
            val n = o.optJSONObject("npc")
            if (n != null) npc.restore(n, hour) else npc.placeFor(hour)
            npc.talking = false
            activity = null
            collapsed = false
            cancelPlans()
            warned.fill(0)
            syncShown()
            phase = Phase.PAUSED
            openList(TList.PAUSE)
        }
    }

    // ---------------------------------------------------------------- Disegno

    private val iconPath = Path()

    /** Disegna mappa e fascia in alto adattate all'area (letterbox 16:9). */
    fun draw(scope: DrawScope, tm: TextMeasurer) = with(scope) {
        val s = min(size.width / TW, size.height / TH)
        val ox = (size.width - TW * s) / 2
        val oy = (size.height - TH * s) / 2
        drawScale = s
        drawOx = ox
        drawOy = oy
        withTransform({
            translate(ox, oy)
            scale(s, s, pivot = Offset.Zero)
        }) {
            drawTiles(time)
            drawLabels(tm)
            val tvOn = activity == TondinoAction.SOFA
            val deskOn = activity == TondinoAction.WORK
            val npcDesk = npc.working(hour)
            val showerOn = activity == TondinoAction.SHOWER
            // Prima tappeti e sedie (ci si cammina sopra), poi il resto.
            THINGS.forEach { if (!it.kind.blocks) drawThing(it, time, meals, tvOn, deskOn, npcDesk, showerOn, look.second) }
            THINGS.forEach { if (it.kind.blocks) drawThing(it, time, meals, tvOn, deskOn, npcDesk, showerOn, look.second) }
            drawTarget()
            // Chi sta più in basso si disegna dopo (sta "davanti").
            val my = drawPos().second
            if (npc.drawY() <= my) {
                drawNpc(tm)
                drawPlayer()
            } else {
                drawPlayer()
                drawNpc(tm)
            }
            bits.forEach {
                drawCircle(it.color.copy(alpha = (it.life / it.max).coerceIn(0f, 1f)), it.size, Offset(it.x, it.y))
            }
            pops.forEach { p ->
                label(tm, p.text, p.x, p.y, 22f, p.color.copy(alpha = p.life.coerceIn(0f, 1f)), bold = true)
            }
            drawNight()
            drawPrompt(tm)
            drawHud(tm)
        }
    }

    // --- Testi in unità logiche (indipendenti dalla densità della TV) ---

    private fun DrawScope.style(sizeU: Float, color: Color, bold: Boolean) = TextStyle(
        color = color,
        fontSize = (sizeU / (density * fontScale)).sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    )

    private fun DrawScope.label(tm: TextMeasurer, text: String, x: Float, y: Float, sizeU: Float, color: Color, bold: Boolean = false) {
        val layout = tm.measure(text, style(sizeU, color, bold))
        drawText(layout, topLeft = Offset(x - layout.size.width / 2f, y - layout.size.height / 2f))
    }

    private fun DrawScope.labelLeft(tm: TextMeasurer, text: String, x: Float, y: Float, sizeU: Float, color: Color, bold: Boolean = false) {
        val layout = tm.measure(text, style(sizeU, color, bold))
        drawText(layout, topLeft = Offset(x, y - layout.size.height / 2f))
    }

    private fun DrawScope.drawLabels(tm: TextMeasurer) {
        val y0 = MAP_Y + 1.5f * TILE
        label(tm, "CASA DI ${name.uppercase()}", 9.5f * TILE, y0, 19f, Color.White, bold = true)
        label(tm, if (shopOpen()) "NEGOZIO · 8–20" else "NEGOZIO · chiuso", 28f * TILE, y0, 19f,
            if (shopOpen()) Color.White else Color(0xFFFFB3B3), bold = true)
        label(tm, npcName.uppercase(), 37f * TILE, y0, 15f, Color.White, bold = true)
        label(tm, (if (officeOpen()) "UFFICIO · 9–18" else "UFFICIO · chiuso") + "  ·  MENSA 12–15", 31f * TILE, MAP_Y + 9.5f * TILE, 18f,
            if (officeOpen()) Color.White else Color(0xFFFFB3B3), bold = true)
        label(tm, "PARCO", 10f * TILE, MAP_Y + 12.6f * TILE, 20f, Color(0xFFEFFFE8), bold = true)
    }

    private fun DrawScope.rr(l: Float, t: Float, w: Float, h: Float, c: Color, r: Float = 6f) =
        drawRoundRect(c, Offset(l, t), Size(w, h), CornerRadius(r, r))

    /** Destinazione del percorso: anello pulsante sulla casella d'arrivo. */
    private fun DrawScope.drawTarget() {
        val p = path ?: return
        val last = p.lastOrNull() ?: return
        val r = 10f + 3f * sin(time * 6f)
        drawCircle(Color.White.copy(alpha = 0.6f), r, Offset(tileCx(last), tileCy(last)), style = Stroke(2.5f))
    }

    private fun exprFor(sleeping: Boolean, happy: Boolean, tired: Boolean) = when {
        sleeping -> TExpr.SLEEP
        blinkT < 0f -> TExpr.BLINK
        happy -> TExpr.HAPPY
        tired -> TExpr.TIRED
        else -> TExpr.NORMAL
    }

    private fun DrawScope.drawPlayer() {
        val (x, y) = drawPos()
        val act = activity
        val sleeping = act == TondinoAction.SLEEP
        val inBed = sleeping && !collapsed
        if (!inBed) drawOval(Color(0x40000000), Offset(x - 15f, y + 12f), Size(30f, 8f))
        val dirt = ((70f - igiene) / 12f).toInt().coerceIn(0, 6)
        val happy = act == TondinoAction.SOFA || act == TondinoAction.PARK || act == TondinoAction.TALK || act == TondinoAction.SHOWER
        drawTondino(
            look, x, y - 4f, BODY_R, lookX, lookY, umore / 100f,
            exprFor(sleeping, happy, energia < 25f), dirt, igiene < 25f, time,
            walk = if (moving) walkPhase else null, lying = inBed,
        )
        if (inBed) {
            // Coperta sopra l'omino a letto.
            val bed = thingFor(TondinoAction.SLEEP)
            rr(bed.left + 6f, bed.top + 30f, bed.right - bed.left - 12f, bed.bottom - bed.top - 36f, look.second, 5f)
        }
        if (carrying) {
            // Piatto in mano.
            drawOval(Color.White, Offset(x + 8f, y - 2f), Size(18f, 8f))
            drawCircle(Color(0xFFFF8A65), 4f, Offset(x + 17f, y - 1f))
        }
        // Fumetto: azione scelta da solo, attesa, oppure il bisogno più urgente.
        val icon: Icon? = when {
            waitFor != null -> Icon.CLOCK
            pendingAuto && pending != null -> iconOf(pending!!)
            act != null && actAuto && !collapsed -> iconOf(act)
            sleeping || act == TondinoAction.TALK -> null
            fame < 30f -> Icon.APPLE
            energia < 25f -> Icon.BOLT
            igiene < 30f -> Icon.DROP
            umore < 30f -> Icon.HEART
            else -> null
        }
        if (icon != null) {
            val bx = x + 20f
            val by = y - 44f + sin(time * 3f) * 2f
            drawCircle(Color.White, 4f, Offset(x + 8f, y - 22f))
            drawCircle(Color.White, 16f, Offset(bx, by))
            drawIcon(icon, bx, by, 21f, Color.White)
        }
    }

    private fun DrawScope.drawNpc(tm: TextMeasurer) {
        val x = npc.drawX()
        val y = npc.drawY()
        val sleeping = npc.state == NState.SLEEP
        if (!sleeping) drawOval(Color(0x40000000), Offset(x - 15f, y + 12f), Size(30f, 8f))
        val happy = npc.state == NState.PARK || npc.state == NState.TALK
        drawTondino(
            npc.look, x, y - 4f, BODY_R, npc.lookX, npc.lookY, 0.4f + npc.friendship / 170f,
            exprFor(sleeping, happy, false), 0, false, time + 1.3f,
            walk = if (npc.moving) npc.walkPhase else null, lying = sleeping,
        )
        if (sleeping) {
            val bed = thing(Kind.NPC_BED)
            rr(bed.left + 6f, bed.top + 30f, bed.right - bed.left - 12f, bed.bottom - bed.top - 36f, Color(0xFF9B7BFF), 5f)
        } else {
            label(tm, npc.look.name, x, y - 34f, 14f, Color.White.copy(alpha = 0.85f), bold = true)
        }
    }

    /** Fascia scura notturna sulla mappa, con le luci accese nelle case. */
    private fun DrawScope.drawNight() {
        val a = when {
            hour < 5f -> 0.5f
            hour < 7f -> 0.5f * (7f - hour) / 2f
            hour < 19f -> 0f
            hour < 21.5f -> 0.5f * (hour - 19f) / 2.5f
            else -> 0.5f
        }
        if (a <= 0f) return
        drawRect(Color(0xFF0B1030).copy(alpha = a), Offset(0f, MAP_Y), Size(TW, TH - MAP_Y))
        val glow = Brush.radialGradient(
            listOf(Color(0xFFFFD27A).copy(alpha = a * 0.5f), Color.Transparent),
            center = Offset(9.5f * TILE, MAP_Y + 6f * TILE),
            radius = 340f,
        )
        drawRect(glow, Offset(TILE, MAP_Y + TILE), Size(17f * TILE, 11f * TILE))
        if (npc.state == NState.HOME || npc.state == NState.SLEEP) {
            val g2 = Brush.radialGradient(
                listOf(Color(0xFFFFD27A).copy(alpha = a * 0.4f), Color.Transparent),
                center = Offset(37f * TILE, MAP_Y + 4.5f * TILE),
                radius = 150f,
            )
            drawRect(g2, Offset(34f * TILE, MAP_Y + TILE), Size(6f * TILE, 7f * TILE))
        }
    }

    /** Suggerimento sopra l'oggetto (o il vicino) a portata: "A · Dormi". */
    private fun DrawScope.drawPrompt(tm: TextMeasurer) {
        val text: String
        val cx: Float
        val top: Float
        if (nearNpc) {
            text = "A · Parla con $npcName  ♥ ${npc.friendship.toInt()}%"
            cx = npc.drawX()
            top = npc.drawY() - 44f
        } else {
            val t = near ?: return
            text = "A · " + when (t.kind) {
                Kind.FRIDGE -> when {
                    carrying -> "Vai a tavola"
                    meals <= 0 -> "Frigo vuoto"
                    else -> "Prendi da mangiare ($meals)"
                }
                Kind.TABLE -> if (carrying) "Mangia" else "Mangia (prende dal frigo)"
                Kind.COUNTER -> if (shopOpen()) "Compra un pasto ($MEAL_PRICE monete)" else "Negozio chiuso"
                Kind.DESK -> if (officeOpen()) "Lavora" else "Lavora (chiuso)"
                Kind.MENSA -> when {
                    lunchDay == day -> "Mensa (già pranzato)"
                    !lunchOpen() -> "Mensa (12–15)"
                    else -> "Mangia in mensa (gratis)"
                }
                else -> t.kind.action?.label ?: return
            }
            cx = t.cx
            top = t.top
        }
        val layout = tm.measure(text, style(18f, Color.White, true))
        val w = layout.size.width + 18f
        val hgt = layout.size.height + 6f
        val x = (cx - w / 2).coerceIn(4f, TW - w - 4f)
        val y = max(MAP_Y + 2f, top - hgt - 5f)
        drawRoundRect(Color(0xCC12151E), Offset(x, y), Size(w, hgt), CornerRadius(hgt / 2, hgt / 2))
        drawText(layout, topLeft = Offset(x + 9f, y + 3f))
    }

    private fun DrawScope.drawHud(tm: TextMeasurer) {
        drawRect(HudBg, size = Size(TW, MAP_Y))
        drawLine(Color(0xFF2E3138), Offset(0f, MAP_Y), Offset(TW, MAP_Y), 2f)
        // Omino e nome.
        drawTondino(look, 50f, 50f, 22f, 0f, 1f, umore / 100f, exprFor(activity == TondinoAction.SLEEP, false, energia < 25f), t = time)
        labelLeft(tm, name, 90f, 32f, 28f, Color.White, bold = true)
        val status = when {
            collapsed -> "crollato dal sonno"
            waitFor != null -> "aspetta l'apertura"
            activity != null -> activity!!.label + if (actAuto) " (da solo)" else ""
            pendingFetch -> "va al frigo" + if (pendingAuto) " (da solo)" else ""
            pending != null -> "va a: ${pending!!.label.lowercase()}" + if (pendingAuto) " (da solo)" else ""
            carrying -> "ha il piatto in mano"
            else -> "libero"
        }
        labelLeft(tm, status, 90f, 70f, 19f, Dim)
        // Bisogni ad anello.
        val needs = listOf(fame to Icon.APPLE, igiene to Icon.DROP, energia to Icon.BOLT, umore to Icon.HEART)
        needs.forEachIndexed { k, (v, ic) ->
            val cx = 400f + k * 100f
            val c = Offset(cx, 50f)
            val col = when {
                v < 25f -> NeedRed
                v < 50f -> Gold
                else -> Mint
            }
            drawCircle(Color(0xFF2A2E38), 30f, c, style = Stroke(8f))
            drawArc(col, -90f, 360f * v / 100f, false, Offset(cx - 30f, 20f), Size(60f, 60f), style = Stroke(8f, cap = StrokeCap.Round))
            if (v < 25f && (time * 3f).toInt() % 2 == 0) drawCircle(NeedRed.copy(alpha = 0.25f), 24f, c)
            drawIcon(ic, cx, 50f, 28f, HudBg)
        }
        // Giorno e ora.
        val dayText = when (goal) {
            Goal.SURVIVE -> "Giorno $day/$TONDINO_GOAL_DAYS"
            Goal.ENDLESS -> "Giorno $day · ∞"
            Goal.MONEY -> "Giorno $day"
        }
        label(tm, dayText, 880f, 30f, 22f, Dim)
        val hh = hour.toInt()
        val mm = ((hour - hh) * 60f).toInt() / 10 * 10
        val clock = (if (hh < 10) "0" else "") + hh + ":" + (if (mm < 10) "0" else "") + mm
        label(tm, clock, 892f, 66f, 32f, Color.White, bold = true)
        val day0 = hour >= 6f && hour < 20f
        drawIcon(if (day0) Icon.COIN else Icon.MOON, 820f, 66f, 24f, HudBg, sun = day0)
        // Monete, pasti, amicizia.
        drawIcon(Icon.COIN, 1000f, 50f, 32f, HudBg)
        val moneyText = if (goal == Goal.MONEY) "${money.toInt()}/$TONDINO_GOAL_MONEY" else "${money.toInt()}"
        labelLeft(tm, moneyText, 1024f, 50f, 30f, Gold, bold = true)
        drawIcon(Icon.APPLE, 1200f, 50f, 30f, HudBg)
        labelLeft(tm, "×$meals" + if (carrying) "+1" else "", 1222f, 50f, 28f, Color.White, bold = true)
        drawIcon(Icon.HEART, 1335f, 50f, 28f, HudBg)
        labelLeft(tm, "${npc.friendship.toInt()}%", 1356f, 50f, 24f, Color(0xFFF78FB3), bold = true)
        // Velocità.
        val ts = timeScale()
        val fc = if (ts > 1f) Gold else Color(0xFF6B7180)
        drawRoundRect(fc.copy(alpha = 0.18f), Offset(1490f, 28f), Size(90f, 44f), CornerRadius(22f, 22f))
        label(tm, if (ts > 1f) "▶▶ ×${ts.toInt()}" else "▶ ×1", 1535f, 50f, 22f, fc, bold = true)
        if (!soundOn) label(tm, "audio off", 1535f, 86f, 16f, Color(0xFF6B7180))
    }

    private fun DrawScope.drawIcon(icon: Icon, cx: Float, cy: Float, s: Float, bg: Color, sun: Boolean = false) {
        val p = iconPath
        when (icon) {
            Icon.APPLE -> {
                drawCircle(Color(0xFFFF5C5C), s * 0.36f, Offset(cx, cy + s * 0.06f))
                drawLine(Color(0xFF7A4E2D), Offset(cx, cy - s * 0.26f), Offset(cx + s * 0.05f, cy - s * 0.44f), s * 0.07f, StrokeCap.Round)
                drawOval(Color(0xFF3FAE57), Offset(cx + s * 0.04f, cy - s * 0.46f), Size(s * 0.26f, s * 0.13f))
            }
            Icon.DROP -> {
                p.reset()
                p.moveTo(cx, cy - s * 0.46f)
                p.lineTo(cx + s * 0.27f, cy + s * 0.02f)
                p.lineTo(cx - s * 0.27f, cy + s * 0.02f)
                p.close()
                drawPath(p, SkyBlue)
                drawCircle(SkyBlue, s * 0.3f, Offset(cx, cy + s * 0.13f))
                drawCircle(Color(0x88FFFFFF), s * 0.08f, Offset(cx - s * 0.1f, cy + s * 0.08f))
            }
            Icon.BOLT -> {
                p.reset()
                p.moveTo(cx + s * 0.12f, cy - s * 0.48f)
                p.lineTo(cx - s * 0.28f, cy + s * 0.06f)
                p.lineTo(cx - s * 0.02f, cy + s * 0.06f)
                p.lineTo(cx - s * 0.12f, cy + s * 0.48f)
                p.lineTo(cx + s * 0.28f, cy - s * 0.08f)
                p.lineTo(cx + s * 0.02f, cy - s * 0.08f)
                p.close()
                drawPath(p, Gold)
            }
            Icon.HEART -> {
                p.reset()
                p.moveTo(cx, cy + s * 0.4f)
                p.cubicTo(cx - s * 0.6f, cy, cx - s * 0.3f, cy - s * 0.5f, cx, cy - s * 0.16f)
                p.cubicTo(cx + s * 0.3f, cy - s * 0.5f, cx + s * 0.6f, cy, cx, cy + s * 0.4f)
                p.close()
                drawPath(p, Color(0xFFF78FB3))
            }
            Icon.MOON -> {
                drawCircle(Color(0xFFFFE08A), s * 0.36f, Offset(cx, cy))
                drawCircle(bg, s * 0.3f, Offset(cx + s * 0.16f, cy - s * 0.1f))
            }
            Icon.COIN -> if (sun) {
                for (k in 0 until 8) {
                    val a = k * 0.785f
                    drawLine(Gold, Offset(cx + cos(a) * s * 0.3f, cy + sin(a) * s * 0.3f), Offset(cx + cos(a) * s * 0.46f, cy + sin(a) * s * 0.46f), s * 0.07f, StrokeCap.Round)
                }
                drawCircle(Gold, s * 0.24f, Offset(cx, cy))
            } else {
                drawCircle(Gold, s * 0.4f, Offset(cx, cy))
                drawCircle(Color(0xFFD9A21F), s * 0.28f, Offset(cx, cy), style = Stroke(s * 0.06f))
                drawRect(Color(0xFFD9A21F), Offset(cx - s * 0.04f, cy - s * 0.15f), Size(s * 0.08f, s * 0.3f))
            }
            Icon.BAG -> {
                drawArc(Color(0xFF7A4E2D), 180f, 180f, false, Offset(cx - s * 0.18f, cy - s * 0.4f), Size(s * 0.36f, s * 0.36f), style = Stroke(s * 0.07f))
                drawRoundRect(Mint, Offset(cx - s * 0.32f, cy - s * 0.2f), Size(s * 0.64f, s * 0.6f), CornerRadius(s * 0.1f, s * 0.1f))
            }
            Icon.TREE -> {
                drawRect(Color(0xFF7A4E2D), Offset(cx - s * 0.06f, cy + s * 0.05f), Size(s * 0.12f, s * 0.38f))
                drawCircle(Color(0xFF3E9A48), s * 0.32f, Offset(cx, cy - s * 0.08f))
            }
            Icon.TV -> {
                drawRoundRect(Color(0xFF2A3340), Offset(cx - s * 0.42f, cy - s * 0.32f), Size(s * 0.84f, s * 0.56f), CornerRadius(s * 0.08f, s * 0.08f))
                drawRect(SkyBlue, Offset(cx - s * 0.34f, cy - s * 0.24f), Size(s * 0.68f, s * 0.4f))
                drawLine(Color(0xFF2A3340), Offset(cx, cy + s * 0.24f), Offset(cx, cy + s * 0.38f), s * 0.07f)
                drawLine(Color(0xFF2A3340), Offset(cx - s * 0.18f, cy + s * 0.4f), Offset(cx + s * 0.18f, cy + s * 0.4f), s * 0.07f, StrokeCap.Round)
            }
            Icon.NOTE -> {
                val c = Color(0xFF9B7BFF)
                drawCircle(c, s * 0.15f, Offset(cx - s * 0.1f, cy + s * 0.26f))
                drawLine(c, Offset(cx + s * 0.04f, cy + s * 0.26f), Offset(cx + s * 0.04f, cy - s * 0.4f), s * 0.08f)
                drawLine(c, Offset(cx + s * 0.04f, cy - s * 0.4f), Offset(cx + s * 0.3f, cy - s * 0.22f), s * 0.08f, StrokeCap.Round)
            }
            Icon.CLOCK -> {
                drawCircle(Color(0xFF2A3340), s * 0.4f, Offset(cx, cy), style = Stroke(s * 0.08f))
                drawLine(Color(0xFF2A3340), Offset(cx, cy), Offset(cx, cy - s * 0.26f), s * 0.08f, StrokeCap.Round)
                drawLine(Color(0xFF2A3340), Offset(cx, cy), Offset(cx + s * 0.18f, cy + s * 0.06f), s * 0.08f, StrokeCap.Round)
            }
        }
    }

    companion object {
        const val EDIT_ROWS = 12
    }
}

// ---------------------------------------------------------------- Finestra sulla TV

@Composable
fun TondinoApp(window: InternalWindow, controller: PresentationController) {
    val game = window.state as TondinoGame
    SideEffect { window.title = "Tondino" }

    // Pausa automatica se la finestra è ridotta, coperta, c'è un pannello sopra
    // o il cursore è sull'altro monitor.
    val visible = controller.isForeground(window)
    LaunchedEffect(visible) { if (!visible) game.pause() }
    // TV scollegata (la Presentazione si chiude): pausa.
    DisposableEffect(game) { onDispose { game.pause() } }

    // Suoni: generati e caricati una volta, rilasciati quando la finestra si chiude (o la TV si scollega).
    val context = LocalContext.current
    val audio = remember(game) { TondinoAudio(context.applicationContext) }
    DisposableEffect(audio) {
        game.audio = audio
        onDispose {
            if (game.audio === audio) game.audio = null
            audio.release()
        }
    }
    LaunchedEffect(audio) { audio.prepare() }
    // Suono d'ambiente secondo l'azione; melodia bassissima mentre si gioca o si crea l'omino.
    val act = game.activity
    LaunchedEffect(audio, act, game.phase, game.list, game.soundOn, visible) {
        audio.enabled = game.soundOn
        val live = visible && game.phase == TondinoGame.Phase.PLAYING && game.list == TondinoGame.TList.NONE
        audio.setLoop(
            if (!live) {
                null
            } else {
                when (act) {
                    TondinoAction.SLEEP -> TondinoSound.SNORE
                    TondinoAction.SHOWER -> TondinoSound.SHOWER
                    TondinoAction.WORK -> TondinoSound.KEYS
                    TondinoAction.SOFA -> TondinoSound.TV
                    TondinoAction.PARK -> TondinoSound.BIRDS
                    else -> null
                }
            },
        )
        audio.setMusic(visible && (game.phase == TondinoGame.Phase.PLAYING || game.phase == TondinoGame.Phase.CREATE))
    }

    // Ciclo: mentre si gioca, si crea l'omino o c'è un elenco da scorrere, e la finestra è visibile.
    val running = game.phase == TondinoGame.Phase.PLAYING || game.phase == TondinoGame.Phase.CREATE ||
        game.list != TondinoGame.TList.NONE
    LaunchedEffect(running, visible) {
        if (!running || !visible) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                game.update(dt)
            }
        }
    }

    val tm = rememberTextMeasurer(cacheSize = 64)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF0B0D14))) {
        val unit = min(maxHeight.value / 9f, maxWidth.value / 16f)
        val fs = (unit / 3.2f).coerceAtLeast(10f)
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(game) { detectTapGestures { game.tap(it) } },
        ) {
            game.frame // lettura: ridisegna a ogni fotogramma
            game.draw(this, tm)
        }

        if (game.phase == TondinoGame.Phase.PLAYING && game.menuOpen) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                ListPanel(game, "Cosa fa ${game.name}?", "A = vai · X / B = chiudi", fs, unit)
            }
        }

        when (game.phase) {
            TondinoGame.Phase.PLAYING -> Unit
            TondinoGame.Phase.CREATE -> Box(
                Modifier.fillMaxSize().background(Color(0xF00B0D14)),
                contentAlignment = Alignment.Center,
            ) { Editor(game, fs, unit) }
            else -> Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .then(if (game.phase == TondinoGame.Phase.OVER) Modifier.clickable { game.pressA() } else Modifier),
                contentAlignment = Alignment.Center,
            ) { TondinoOverlay(game, fs, unit) }
        }

        game.message?.let {
            if (game.phase == TondinoGame.Phase.PLAYING || game.phase == TondinoGame.Phase.PAUSED) {
                Text(
                    it,
                    color = Color.White,
                    fontSize = (fs * 1.0f).sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = (unit * 0.4f).dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xDD12151E))
                        .padding(horizontal = (unit * 0.5f).dp, vertical = (unit * 0.15f).dp),
                )
            }
        }
    }
}

/** Elenco con selezione (azioni, pausa, slot, titolo): croce/levetta + A, oppure clic col cursore. */
@Composable
private fun ListPanel(game: TondinoGame, title: String?, hint: String, fs: Float, unit: Float) {
    val shape = RoundedCornerShape(16.dp)
    val items = game.listItems()
    Column(
        Modifier
            .width((unit * 6.5f).dp)
            .clip(shape)
            .background(Color(0xF0161A24))
            .border(1.dp, Color(0xFF2E3138), shape)
            .padding((fs * 0.7f).dp),
        verticalArrangement = Arrangement.spacedBy((fs * 0.2f).dp),
    ) {
        title?.let { Text(it, color = Color.White, fontSize = (fs * 1.3f).sp, fontWeight = FontWeight.Bold) }
        items.forEachIndexed { i, item ->
            val selected = game.listIndex == i
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) Color(0xFF2B3550) else Color.Transparent)
                    .clickable { game.chooseList(i) }
                    .padding(horizontal = (fs * 0.6f).dp, vertical = (fs * 0.28f).dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val c = when {
                    !item.enabled -> Color(0xFF6B7180)
                    selected -> Orange
                    else -> Color.White
                }
                Text(item.label, color = c, fontSize = fs.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                item.hint?.let { Text(it, color = Dim, fontSize = (fs * 0.78f).sp) }
            }
        }
        Text(hint, color = Color(0xFF6B7180), fontSize = (fs * 0.78f).sp)
    }
}

@Composable
private fun TondinoOverlay(game: TondinoGame, fs: Float, unit: Float) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy((fs * 0.55f).dp)) {
        when (game.phase) {
            TondinoGame.Phase.READY -> {
                Text("TONDINO", color = Orange, fontSize = (fs * 3.2f).sp, fontWeight = FontWeight.Bold)
                Text(
                    "Crea il tuo omino e aiutalo a vivere: mangiare a tavola, lavarsi, dormire, svagarsi.\n" +
                        "Lavora per la spesa e l'affitto, pranza gratis in mensa, fai amicizia col vicino.\n" +
                        "Se non lo comandi per qualche secondo, decide da solo (ma rende meno).",
                    color = Color.White, fontSize = (fs * 0.9f).sp, textAlign = TextAlign.Center,
                )
                Text(
                    "Controller: levetta o croce = cammina · A = usa / parla / smetti · X = azioni\n" +
                        "Y = velocità ×3 · Start = pausa · B = annulla / esci  —  col cursore: clic sulla mappa\n" +
                        "Tastiera: WASD o frecce = cammina · E = usa · Q = azioni · Shift = ×3 · P = pausa · Esc = annulla",
                    color = Dim, fontSize = (fs * 0.75f).sp, textAlign = TextAlign.Center,
                )
                RecordLine(game, fs)
                ListPanel(game, null, "A = scegli", fs, unit)
            }
            TondinoGame.Phase.PAUSED -> {
                Text("Pausa", color = Color.White, fontSize = (fs * 2.4f).sp, fontWeight = FontWeight.Bold)
                Text(
                    "${game.name} · giorno ${game.dayShown} · ${game.moneyShown.toInt()} monete · ${game.goal.label}",
                    color = Orange, fontSize = (fs * 1.05f).sp,
                )
                ListPanel(game, null, "A = scegli · Start = riprendi · B = riduci la finestra", fs, unit)
            }
            TondinoGame.Phase.OVER -> {
                Text(
                    if (game.won) "Sfida superata!" else "Partita finita",
                    color = Color.White, fontSize = (fs * 2.4f).sp, fontWeight = FontWeight.Bold,
                )
                Text(game.overReason, color = Orange, fontSize = (fs * 1.2f).sp, textAlign = TextAlign.Center)
                if (game.won) {
                    Text(
                        if (game.goal == TondinoGame.Goal.SURVIVE) "${game.finalScore} punti (monete + bisogni)"
                        else "in ${game.finalScore} ore di gioco",
                        color = Mint, fontSize = (fs * 1.3f).sp,
                    )
                    if (game.newRecord) Text("Nuovo record!", color = Mint, fontSize = (fs * 1.1f).sp, fontWeight = FontWeight.SemiBold)
                }
                RecordLine(game, fs)
                Text("A = nuova partita · B = esci", color = Dim, fontSize = fs.sp)
            }
            else -> Unit
        }
    }
}

@Composable
private fun RecordLine(game: TondinoGame, fs: Float) {
    val parts = buildList {
        if (game.bestScore > 0) add("Sopravvivenza: ${game.bestScore} punti")
        if (game.bestHours > 0) add("Monete: ${game.bestHours} ore")
        if (game.bestDays > 0) add("Infinita: ${game.bestDays} giorni")
    }
    if (parts.isNotEmpty()) Text("Record · " + parts.joinToString(" · "), color = Dim, fontSize = (fs * 0.85f).sp)
}

/** Editor dell'omino: anteprima animata, aspetto a sinistra, nome e sfida a destra. */
@Composable
private fun Editor(game: TondinoGame, fs: Float, unit: Float) {
    val labels = listOf(
        "Forma", "Colore", "Colore 2", "Occhi", "Disegno", "Accessorio", "Taglia",
        "Sillaba 1", "Sillaba 2", "Sillaba 3", "Sfida", "",
    )
    @Composable
    fun EditRow(row: Int, width: Float) {
        val selected = game.editRow == row
        val shape = RoundedCornerShape(10.dp)
        Row(
            Modifier
                .width((unit * width).dp)
                .clip(shape)
                .background(if (selected) Color(0xFF2B3550) else Color(0xFF161A24))
                .border(if (selected) 2.dp else 0.dp, if (selected) Orange else Color.Transparent, shape)
                .clickable { game.clickRow(row) }
                .padding(horizontal = (fs * 0.6f).dp, vertical = (fs * 0.3f).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (row == TondinoGame.EDIT_ROWS - 1) {
                Text(
                    "Inizia la partita ▶",
                    color = if (selected) Orange else Color.White,
                    fontSize = (fs * 1.05f).sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            } else {
                Text(labels[row], color = Dim, fontSize = (fs * 0.9f).sp, modifier = Modifier.weight(1f))
                if (row == 1 || row == 2) {
                    Box(Modifier.size((fs * 0.9f).dp).clip(RoundedCornerShape(50)).background(if (row == 1) game.look.body else game.look.second))
                    Spacer(Modifier.width((fs * 0.35f).dp))
                }
                Text(
                    (if (selected) "◀ " else "") + game.rowValue(row) + (if (selected) " ▶" else ""),
                    color = Color.White,
                    fontSize = (fs * 0.9f).sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy((fs * 0.45f).dp)) {
        Text("Crea il tuo omino", color = Color.White, fontSize = (fs * 1.7f).sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(Modifier.size((unit * 3.2f).dp)) {
                    val t = game.frame / 60f
                    val r = size.minDimension * 0.24f
                    drawOval(Color(0x40000000), Offset(size.width / 2 - r * 0.9f, size.height / 2 + r * 1.0f), Size(r * 1.8f, r * 0.4f))
                    drawTondino(
                        game.look, size.width / 2, size.height / 2, r,
                        lookX = sin(t * 0.7f) * 0.8f, lookY = 0.3f, mood = 1f,
                        expr = if ((game.frame % 200L) < 8L) TExpr.BLINK else TExpr.NORMAL,
                        t = t, walk = t * 5f,
                    )
                }
                Text(game.name, color = game.look.body, fontSize = (fs * 1.5f).sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width((unit * 0.5f).dp))
            Column(verticalArrangement = Arrangement.spacedBy((fs * 0.22f).dp)) {
                Text("Aspetto", color = Orange, fontSize = (fs * 0.9f).sp, fontWeight = FontWeight.Bold)
                for (row in 0..6) EditRow(row, 5.2f)
            }
            Spacer(Modifier.width((unit * 0.35f).dp))
            Column(verticalArrangement = Arrangement.spacedBy((fs * 0.22f).dp)) {
                Text("Nome e sfida", color = Orange, fontSize = (fs * 0.9f).sp, fontWeight = FontWeight.Bold)
                for (row in 7 until TondinoGame.EDIT_ROWS) EditRow(row, 5.2f)
            }
        }
        Text(
            "↑↓ scegli · ←→ cambia · Y = a caso · A = conferma · B = indietro",
            color = Dim, fontSize = (fs * 0.8f).sp,
        )
    }
}

// ---------------------------------------------------------------- Comandi sul telefono

/**
 * Al posto del touchpad: joystick a sinistra (cammina, o scorre l'editor), USA / AZIONI / VELOCE a destra.
 * Con un elenco aperto (azioni, pausa, slot) l'elenco compare direttamente sul telefono: si tocca la voce.
 * Joystick e pulsanti seguono ognuno il proprio dito (multitouch).
 */
@Composable
private fun TondinoPhoneControls(game: TondinoGame, modifier: Modifier, onTouchpad: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .clip(shape)
            .background(Color(0xFF0B0D14))
            .border(1.dp, Color(0xFF2E3138), shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val phase = game.phase
        Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val pauseLabel = when (phase) {
                TondinoGame.Phase.PLAYING -> "❚❚  Pausa"
                TondinoGame.Phase.PAUSED -> "▶  Riprendi"
                else -> "▶  Gioca"
            }
            // Esc come su PC: chiude menu e annulla, poi pausa; in pausa riprende.
            GameSmallButton("Esc", Modifier.weight(0.6f)) {
                if (!game.handleBack() && phase == TondinoGame.Phase.PAUSED) game.togglePause()
            }
            GameSmallButton(pauseLabel, Modifier.weight(1f)) { game.togglePause() }
            GameSmallButton(if (game.soundOn) "🔊 Audio" else "🔇 Audio", Modifier.weight(0.8f)) { game.toggleSound() }
            GameSmallButton("Touchpad", Modifier.weight(1f), onClick = onTouchpad)
        }
        if (game.list != TondinoGame.TList.NONE && phase != TondinoGame.Phase.CREATE) {
            PhoneList(game, Modifier.weight(1f).fillMaxWidth())
        } else {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val joyLabel = if (phase == TondinoGame.Phase.CREATE) "Scegli" else "Cammina"
                GameJoystick(game, Orange, joyLabel, Modifier.weight(1.2f).fillMaxHeight()) { game.touchMove = it }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val aLabel = when (phase) {
                        TondinoGame.Phase.CREATE -> if (game.editRow == TondinoGame.EDIT_ROWS - 1) "INIZIA" else "OK"
                        TondinoGame.Phase.PAUSED -> "RIPRENDI"
                        TondinoGame.Phase.OVER, TondinoGame.Phase.READY -> "NUOVA"
                        TondinoGame.Phase.PLAYING -> game.aLabel
                    }
                    GamePadButton(aLabel, Mint, Modifier.weight(1.3f).fillMaxWidth()) { game.pressA() }
                    val xLabel = when (phase) {
                        TondinoGame.Phase.PLAYING -> "AZIONI"
                        TondinoGame.Phase.CREATE -> "A CASO"
                        else -> "—"
                    }
                    GamePadButton(xLabel, SkyBlue, Modifier.weight(1f).fillMaxWidth(), fontSize = 18f) {
                        when (phase) {
                            TondinoGame.Phase.PLAYING -> game.pressX()
                            TondinoGame.Phase.CREATE -> game.pressY()
                            else -> Unit
                        }
                    }
                    GamePadButton(
                        if (game.fast) "VELOCE ×3" else "VELOCE ×1",
                        Gold,
                        Modifier.weight(0.8f).fillMaxWidth(),
                        fontSize = 16f,
                    ) { if (phase == TondinoGame.Phase.PLAYING) game.pressY() }
                }
            }
        }
    }
}

/** Elenco sul telefono: una voce = un pulsante grande; scelta fatta, tornano joystick e pulsanti. */
@Composable
private fun PhoneList(game: TondinoGame, modifier: Modifier) {
    val items = game.listItems()
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { i, item ->
            val selected = game.listIndex == i
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(shape)
                    .background(if (selected) Color(0xFF2B3550) else Color(0xFF161A24))
                    .border(1.dp, if (item.enabled) Color(0xFF3A4150) else Color(0xFF22252C), shape)
                    .clickable(enabled = item.enabled) { game.chooseList(i) }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    item.label,
                    color = if (item.enabled) Color.White else Color(0xFF6B7180),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                item.hint?.let { Text(it, color = Dim, fontSize = 13.sp) }
            }
        }
        if (game.listHasBack) {
            GameSmallButton("Indietro", Modifier.fillMaxWidth().height(44.dp)) { game.handleBack() }
        }
    }
}
