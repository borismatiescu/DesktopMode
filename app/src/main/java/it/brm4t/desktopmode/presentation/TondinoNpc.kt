package it.brm4t.desktopmode.presentation

import org.json.JSONObject
import kotlin.math.hypot

/** Cosa sta facendo il vicino. */
internal enum class NState(val label: String) {
    SLEEP("dorme"), HOME("è a casa"), WORK("lavora"), LUNCH("è in mensa"), PARK("è al parco"), WALK("cammina"), TALK("chiacchiera")
}

/**
 * Il vicino: un tondino con una giornata fissa e prevedibile (così si sa dove trovarlo).
 * - notte: dorme a casa sua; mattina: a casa;
 * - 9–13 e 14–18: lavora in ufficio alla scrivania accanto alla nostra; 13–14: mensa;
 * - sera: al parco sulla seconda panchina, poi torna a casa.
 * Si sposta con la stessa ricerca di percorso dell'omino; l'amicizia sale chiacchierando.
 */
internal class TondinoNpc(var look: TondinoLook) {
    var px = tileCx(thing(Kind.NPC_BED).useTile)
    var py = tileCy(thing(Kind.NPC_BED).useTile)
    var lookX = 0f
    var lookY = 1f
    var walkPhase = 0f
    var moving = false
    var state = NState.SLEEP
    /** Amicizia 0..100 (cuoricini). */
    var friendship = 10f
    /** Giorno dell'ultimo saluto al parco (uno al giorno). */
    var greetedDay = 0
    /** Ore di gioco totali all'ultima chiacchierata (le chiacchierate ravvicinate contano meno). */
    var lastTalk = -100f
    var talking = false
    private var path: ArrayDeque<Int>? = null
    private var goal = -1
    private var goalState = NState.SLEEP

    private fun plan(hour: Float): Pair<Int, NState> = when {
        hour < 7f || hour >= 22.5f -> thing(Kind.NPC_BED).useTile to NState.SLEEP
        hour < 8.5f || hour >= 21.5f -> (4 * COLS + 37) to NState.HOME
        hour < 13f -> thing(Kind.DESK_NPC).useTile to NState.WORK
        hour < 14f -> THINGS.last { it.kind == Kind.MENSA_TABLE }.useTile to NState.LUNCH
        hour < 18f -> thing(Kind.DESK_NPC).useTile to NState.WORK
        else -> thing(Kind.BENCH2).useTile to NState.PARK
    }

    /** Mette subito il vicino dove dovrebbe essere a quest'ora (inizio partita o caricamento). */
    fun placeFor(hour: Float) {
        val (tile, st) = plan(hour)
        px = tileCx(tile)
        py = tileCy(tile)
        goal = tile
        goalState = st
        state = st
        path = null
    }

    fun update(simDt: Float, hour: Float) {
        moving = false
        if (talking) {
            state = NState.TALK
            return
        }
        val (tile, st) = plan(hour)
        if (tile != goal) {
            goal = tile
            goalState = st
            path = findPath(tileOf(px, py), tile)
        }
        val p = path
        if (p == null) {
            state = goalState
            return
        }
        var step = 150f * simDt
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
        if (moving) walkPhase += simDt * 11f
        state = if (p.isEmpty()) {
            path = null
            goalState
        } else {
            NState.WALK
        }
    }

    /** Sta davvero lavorando (in orario e alla scrivania). */
    fun working(hour: Float) = state == NState.WORK && hour >= 9f

    /** Dove si disegna: dentro il letto, sulla panchina, alla scrivania. */
    fun drawX(): Float = when (state) {
        NState.SLEEP -> thing(Kind.NPC_BED).cx
        NState.PARK -> thing(Kind.BENCH2).cx
        else -> px
    }

    fun drawY(): Float = when (state) {
        NState.SLEEP -> thing(Kind.NPC_BED).top + 24f
        NState.PARK -> thing(Kind.BENCH2).cy - 4f
        else -> py
    }

    fun toJson(): JSONObject = JSONObject()
        .put("look", look.encode())
        .put("x", px.toDouble())
        .put("y", py.toDouble())
        .put("friend", friendship.toDouble())
        .put("greeted", greetedDay)
        .put("lastTalk", lastTalk.toDouble())

    fun restore(o: JSONObject, hour: Float) {
        TondinoLook.decode(o.optString("look"))?.let { look = it }
        friendship = o.optDouble("friend", 10.0).toFloat().coerceIn(0f, 100f)
        greetedDay = o.optInt("greeted", 0)
        lastTalk = o.optDouble("lastTalk", -100.0).toFloat()
        placeFor(hour)
    }
}
