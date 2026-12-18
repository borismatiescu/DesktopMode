package it.brm4t.desktopmode.presentation

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.sin

// ---------------------------------------------------------------- Mondo di Tondino

/** Campo di gioco in unità logiche (16:9): la grafica si adatta alla risoluzione della TV. */
internal const val TW = 1600f
internal const val TH = 900f
/** Fascia in alto con bisogni, ora e soldi; sotto c'è la mappa (tutta visibile, niente scorrimento). */
internal const val MAP_Y = 100f
internal const val TILE = 40f
internal const val COLS = 40
internal const val ROWS = 20

// Caselle
internal const val T_GRASS = 0
internal const val T_WALL = 1
internal const val T_FLOOR = 2
internal const val T_BATH = 3
internal const val T_SHOP = 4
internal const val T_OFFICE = 5
internal const val T_PATH = 6
internal const val T_WATER = 7
internal const val T_TREE = 8
internal const val T_DOOR = 9
internal const val T_FLOWER = 10
internal const val T_KITCHEN = 11

/** Azioni dell'omino. [TALK] non compare nel menu (si fa avvicinandosi al vicino). */
enum class TondinoAction(val label: String) {
    EAT("Mangia a tavola"),
    SHOP("Fai la spesa"),
    SHOWER("Doccia"),
    SLEEP("Dormi"),
    WORK("Lavora"),
    LUNCH("Mensa (gratis)"),
    SOFA("Divano e TV"),
    PARK("Parco"),
    TALK("Parla"),
}

/** Azioni del menu rapido (X), nell'ordine mostrato. */
internal val MENU_ACTIONS = listOf(
    TondinoAction.EAT, TondinoAction.SHOP, TondinoAction.SHOWER, TondinoAction.SLEEP,
    TondinoAction.WORK, TondinoAction.LUNCH, TondinoAction.SOFA, TondinoAction.PARK,
)

/** Tipo di oggetto: [action] = cosa si fa usandolo, [blocks] = non ci si cammina sopra. */
internal enum class Kind(val action: TondinoAction?, val blocks: Boolean = true) {
    FRIDGE(null), TABLE(TondinoAction.EAT), BED(TondinoAction.SLEEP), SHOWER(TondinoAction.SHOWER),
    SOFA(TondinoAction.SOFA), TV(null), COUNTER(TondinoAction.SHOP), DESK(TondinoAction.WORK),
    MENSA(TondinoAction.LUNCH), BENCH(TondinoAction.PARK), BENCH2(null),
    SINK(null), TOILET(null), BATHTUB(null), STOVE(null), WARDROBE(null), NIGHTSTAND(null),
    BOOKSHELF(null), SHELF(null), DESK_OFF(null), DESK_NPC(null), MENSA_TABLE(null), PLANT(null),
    NPC_BED(null), RUG(null, blocks = false), MAT(null, blocks = false), CHAIR(null, blocks = false);

    /** Si può usare con A (il frigo non ha un'azione sua: prende il cibo e porta a tavola). */
    val usable: Boolean get() = action != null || this == FRIDGE
}

/** Oggetto sulla mappa (in caselle). [useX]/[useY] = casella da cui si usa (-1 = solo arredo). */
internal class Thing(val kind: Kind, val x: Int, val y: Int, val w: Int, val h: Int, val useX: Int = -1, val useY: Int = -1) {
    val left get() = x * TILE
    val top get() = MAP_Y + y * TILE
    val right get() = (x + w) * TILE
    val bottom get() = MAP_Y + (y + h) * TILE
    val cx get() = (left + right) / 2
    val cy get() = (top + bottom) / 2
    val useTile get() = useY * COLS + useX
}

/**
 * Mappa 40×20:
 * - casa (in alto a sinistra): bagno, camera, cucina con tavolo, soggiorno con divano e TV, porte larghe 2 caselle;
 * - negozio (in alto al centro) e casa del vicino (in alto a destra);
 * - ufficio con mensa (in basso a destra), parco con laghetto (in basso a sinistra).
 */
private fun buildTiles(): IntArray {
    val m = IntArray(COLS * ROWS) { T_GRASS }
    fun set(x: Int, y: Int, t: Int) {
        m[y * COLS + x] = t
    }
    fun rect(x0: Int, y0: Int, x1: Int, y1: Int, t: Int) {
        for (y in y0..y1) for (x in x0..x1) set(x, y, t)
    }
    fun room(x0: Int, y0: Int, x1: Int, y1: Int, floor: Int) {
        rect(x0, y0, x1, y1, T_WALL)
        rect(x0 + 1, y0 + 1, x1 - 1, y1 - 1, floor)
    }
    // Strada principale e vialetti.
    rect(20, 0, 21, ROWS - 1, T_PATH)
    rect(18, 8, 19, 9, T_PATH)
    rect(22, 3, 22, 4, T_PATH)
    rect(22, 12, 22, 13, T_PATH)
    rect(22, 8, 37, 8, T_PATH)
    rect(7, 15, 19, 15, T_PATH)

    // Casa.
    room(1, 1, 17, 11, T_FLOOR)
    rect(2, 2, 6, 5, T_BATH)
    rect(2, 7, 8, 10, T_KITCHEN)
    rect(2, 6, 16, 6, T_WALL)
    rect(7, 2, 7, 5, T_WALL)
    for (x in listOf(3, 4, 10, 11)) set(x, 6, T_DOOR)
    set(17, 8, T_DOOR)
    set(17, 9, T_DOOR)

    // Negozio.
    room(23, 1, 32, 6, T_SHOP)
    set(23, 3, T_DOOR)
    set(23, 4, T_DOOR)

    // Casa del vicino.
    room(34, 1, 39, 7, T_FLOOR)
    set(36, 7, T_DOOR)
    set(37, 7, T_DOOR)

    // Ufficio con mensa.
    room(23, 9, 38, 17, T_OFFICE)
    set(23, 12, T_DOOR)
    set(23, 13, T_DOOR)

    // Parco.
    rect(2, 15, 5, 17, T_WATER)
    for ((x, y) in listOf(1 to 13, 17 to 13, 0 to 19, 12 to 19, 18 to 18, 7 to 13, 6 to 18, 0 to 12, 39 to 19, 39 to 9)) set(x, y, T_TREE)
    for ((x, y) in listOf(3 to 13, 11 to 17, 8 to 18, 16 to 17, 13 to 13, 25 to 7, 30 to 7, 28 to 18, 33 to 18, 19 to 12, 15 to 12, 9 to 12)) set(x, y, T_FLOWER)
    return m
}

private fun buildThings() = listOf(
    // Bagno.
    Thing(Kind.SHOWER, 2, 2, 1, 1, 2, 3),
    Thing(Kind.SINK, 4, 2, 1, 1),
    Thing(Kind.TOILET, 6, 2, 1, 1),
    Thing(Kind.BATHTUB, 5, 4, 2, 2),
    Thing(Kind.MAT, 3, 3, 1, 1),
    // Camera.
    Thing(Kind.BED, 14, 2, 2, 2, 14, 4),
    Thing(Kind.NIGHTSTAND, 16, 2, 1, 1),
    Thing(Kind.WARDROBE, 8, 2, 2, 1),
    Thing(Kind.BOOKSHELF, 11, 2, 2, 1),
    Thing(Kind.RUG, 9, 4, 4, 1),
    // Cucina: frigo, fornelli e lavello, tavolo con due sedie (si mangia sulla sedia di sinistra).
    Thing(Kind.FRIDGE, 2, 7, 1, 1, 2, 8),
    Thing(Kind.STOVE, 5, 7, 3, 1),
    Thing(Kind.TABLE, 4, 9, 2, 1, 3, 9),
    Thing(Kind.CHAIR, 3, 9, 1, 1),
    Thing(Kind.CHAIR, 6, 9, 1, 1),
    // Soggiorno: TV di fronte al divano, tappeto in mezzo.
    Thing(Kind.TV, 12, 7, 3, 1),
    Thing(Kind.SOFA, 12, 10, 3, 1, 15, 10),
    Thing(Kind.RUG, 12, 8, 3, 2),
    Thing(Kind.PLANT, 16, 7, 1, 1),
    Thing(Kind.PLANT, 9, 10, 1, 1),
    // Negozio.
    Thing(Kind.COUNTER, 28, 4, 2, 1, 27, 4),
    Thing(Kind.SHELF, 25, 2, 3, 1),
    Thing(Kind.SHELF, 29, 2, 3, 1),
    Thing(Kind.SHELF, 31, 4, 1, 2),
    // Casa del vicino.
    Thing(Kind.NPC_BED, 35, 2, 2, 2, 35, 4),
    Thing(Kind.PLANT, 38, 2, 1, 1),
    Thing(Kind.RUG, 36, 5, 2, 1),
    // Ufficio: scrivania nostra, del vicino e di un collega, mensa in fondo.
    Thing(Kind.DESK, 26, 11, 2, 1, 26, 12),
    Thing(Kind.DESK_NPC, 30, 11, 2, 1, 30, 12),
    Thing(Kind.DESK_OFF, 34, 11, 2, 1),
    Thing(Kind.PLANT, 24, 10, 1, 1),
    Thing(Kind.PLANT, 37, 10, 1, 1),
    Thing(Kind.MENSA, 33, 16, 3, 1, 34, 15),
    Thing(Kind.MENSA_TABLE, 26, 15, 2, 1, 26, 16),
    Thing(Kind.MENSA_TABLE, 29, 15, 2, 1, 29, 16),
    // Parco.
    Thing(Kind.BENCH, 9, 14, 2, 1, 9, 15),
    Thing(Kind.BENCH2, 14, 16, 2, 1, 14, 15),
)

internal val TILES = buildTiles()
internal val THINGS = buildThings()
internal val BLOCKED = BooleanArray(COLS * ROWS).also { b ->
    for (i in TILES.indices) b[i] = TILES[i] == T_WALL || TILES[i] == T_WATER || TILES[i] == T_TREE
    for (t in THINGS) if (t.kind.blocks) for (yy in t.y until t.y + t.h) for (xx in t.x until t.x + t.w) b[yy * COLS + xx] = true
}
private val DX = intArrayOf(1, -1, 0, 0)
private val DY = intArrayOf(0, 0, 1, -1)

internal fun tileCx(i: Int) = (i % COLS + 0.5f) * TILE
internal fun tileCy(i: Int) = MAP_Y + (i / COLS + 0.5f) * TILE
internal fun tileOf(x: Float, y: Float): Int {
    val tx = (x / TILE).toInt().coerceIn(0, COLS - 1)
    val ty = ((y - MAP_Y) / TILE).toInt().coerceIn(0, ROWS - 1)
    return ty * COLS + tx
}
internal fun thing(kind: Kind) = THINGS.first { it.kind == kind }
internal fun thingFor(a: TondinoAction) = THINGS.first { it.kind.action == a }

/** Casella di partenza (soggiorno, davanti al divano). */
internal val HOME_TILE = 8 * COLS + 13

/** Ricerca in ampiezza sulle caselle libere (4 direzioni). Il primo elemento è la partenza. */
internal fun findPath(start: Int, goal: Int): ArrayDeque<Int>? {
    val out = ArrayDeque<Int>()
    out.add(start)
    if (start == goal) return out
    val prev = IntArray(COLS * ROWS) { -1 }
    prev[start] = start
    val q = ArrayDeque<Int>()
    q.add(start)
    while (q.isNotEmpty()) {
        val c = q.removeFirst()
        if (c == goal) break
        val cx = c % COLS
        val cy = c / COLS
        for (d in 0 until 4) {
            val nx = cx + DX[d]
            val ny = cy + DY[d]
            if (nx < 0 || ny < 0 || nx >= COLS || ny >= ROWS) continue
            val n = ny * COLS + nx
            if (prev[n] != -1 || BLOCKED[n]) continue
            prev[n] = c
            q.add(n)
        }
    }
    if (prev[goal] == -1) return null
    var c = goal
    val tail = ArrayDeque<Int>()
    while (c != start) {
        tail.addFirst(c)
        c = prev[c]
    }
    out.addAll(tail)
    return out
}

// ---------------------------------------------------------------- Disegno del mondo

internal val Grass = Color(0xFF5DA25A)
/** Colori che si alternano sullo schermo della TV accesa (cambi di scena). */
private val TV_COLORS = listOf(
    Color(0xFF7FD4FF), Color(0xFFFFD27A), Color(0xFF9BF6A3), Color(0xFFFF9EC7), Color(0xFFB8A6FF), Color(0xFFEFF6FF),
)

internal fun DrawScope.drawTiles(time: Float) {
    drawRect(Grass, Offset(0f, MAP_Y), Size(TW, TH - MAP_Y))
    val t = TILE
    for (i in 0 until COLS * ROWS) {
        val x = (i % COLS) * t
        val y = MAP_Y + (i / COLS) * t
        val o = Offset(x, y)
        val sz = Size(t, t)
        val checker = (i % COLS + i / COLS) % 2 == 0
        when (TILES[i]) {
            T_GRASS -> if (checker) drawRect(Color(0xFF59A057), o, sz)
            T_FLOWER -> {
                if (checker) drawRect(Color(0xFF59A057), o, sz)
                drawCircle(Color(0xFFFFE066), 3.5f, Offset(x + 11f, y + 13f))
                drawCircle(Color(0xFFFF8FB1), 3.5f, Offset(x + 27f, y + 18f))
                drawCircle(Color.White, 3.5f, Offset(x + 18f, y + 29f))
            }
            T_PATH -> {
                drawRect(Color(0xFFD9C7A0), o, sz)
                if (checker) drawCircle(Color(0x22000000), 2.5f, Offset(x + 12f, y + 26f))
            }
            T_FLOOR, T_DOOR -> {
                drawRect(Color(0xFFC99A6B), o, sz)
                drawLine(Color(0x22000000), Offset(x, y + t / 2), Offset(x + t, y + t / 2), 1.5f)
                drawLine(Color(0x18000000), Offset(x + (if (checker) 12f else 28f), y), Offset(x + (if (checker) 12f else 28f), y + t / 2), 1.5f)
                if (TILES[i] == T_DOOR) drawRect(Color(0xFF8A5A33), Offset(x + 3f, y + 15f), Size(t - 6f, 10f))
            }
            T_KITCHEN -> drawRect(if (checker) Color(0xFFF2EEE6) else Color(0xFFCFD8DC), o, sz)
            T_BATH -> {
                drawRect(Color(0xFFBFE3E8), o, sz)
                drawRect(Color(0x40FFFFFF), o, sz, style = Stroke(1.5f))
            }
            T_SHOP -> drawRect(if (checker) Color(0xFFEFE2BF) else Color(0xFFE3D3A8), o, sz)
            T_OFFICE -> {
                drawRect(Color(0xFFAFB8C8), o, sz)
                drawRect(Color(0x14000000), o, sz, style = Stroke(1f))
            }
            T_WATER -> {
                drawRect(Color(0xFF4FA3D9), o, sz)
                val w = sin(time * 2f + i) * 4f
                drawLine(Color(0x66FFFFFF), Offset(x + 8f + w, y + 14f), Offset(x + 21f + w, y + 14f), 2.5f, StrokeCap.Round)
                drawLine(Color(0x44FFFFFF), Offset(x + 18f - w, y + 27f), Offset(x + 31f - w, y + 27f), 2.5f, StrokeCap.Round)
            }
            T_TREE -> {
                drawOval(Color(0x33000000), Offset(x + 5f, y + 27f), Size(30f, 10f))
                drawRect(Color(0xFF7A4E2D), Offset(x + 17f, y + 19f), Size(6f, 15f))
                drawCircle(Color(0xFF2F7D3A), 16f, Offset(x + 20f, y + 16f))
                drawCircle(Color(0xFF3E9A48), 10f, Offset(x + 15f, y + 11f))
            }
            T_WALL -> {
                drawRect(Color(0xFF5B4A48), o, sz)
                drawRect(Color(0xFF75605D), o, Size(t, 8f))
            }
        }
    }
}

private fun DrawScope.rr(l: Float, t: Float, w: Float, h: Float, c: Color, r: Float = 6f) =
    drawRoundRect(c, Offset(l, t), Size(w, h), CornerRadius(r, r))

/**
 * Disegna un oggetto. [meals] = pasti in frigo, [tvOn]/[deskOn]/[npcDeskOn] = schermi accesi,
 * [showerOn] = doccia aperta.
 */
internal fun DrawScope.drawThing(
    t: Thing, time: Float, meals: Int, tvOn: Boolean, deskOn: Boolean, npcDeskOn: Boolean, showerOn: Boolean, bedBlanket: Color,
) {
    val l = t.left
    val tp = t.top
    val w = t.right - t.left
    val h = t.bottom - t.top
    when (t.kind) {
        Kind.FRIDGE -> {
            rr(l + 5f, tp + 2f, w - 10f, h - 4f, Color(0xFFE9EEF2))
            drawLine(Color(0xFFB8C2CC), Offset(l + 5f, tp + 15f), Offset(l + w - 5f, tp + 15f), 1.5f)
            drawRect(Color(0xFF8C98A4), Offset(l + w - 12f, tp + 6f), Size(2.5f, 6f))
            drawRect(Color(0xFF8C98A4), Offset(l + w - 12f, tp + 19f), Size(2.5f, 10f))
            // Pallini = pasti in frigo.
            for (k in 0 until meals) drawCircle(Color(0xFFFF6B6B), 2.5f, Offset(l + 10f + (k % 3) * 6f, tp + 22f + (k / 3) * 6f))
        }
        Kind.STOVE -> {
            rr(l + 2f, tp + 4f, w - 4f, h - 8f, Color(0xFF9AA5B1), 4f)
            rr(l + 2f, tp + 4f, w - 4f, 6f, Color(0xFFB9C3CC), 3f)
            // Fornelli a sinistra, lavello a destra.
            for (k in 0 until 2) drawCircle(Color(0xFF2E3440), 6f, Offset(l + 16f + k * 18f, tp + h / 2 + 2f), style = Stroke(2.5f))
            rr(l + w - 40f, tp + 12f, 30f, 18f, Color(0xFF7FB6C9), 5f)
            drawCircle(Color(0xFF5C6B78), 2f, Offset(l + w - 25f, tp + 14f))
        }
        Kind.TABLE -> {
            rr(l + 3f, tp + 6f, w - 6f, h - 12f, Color(0xFFA87445), 8f)
            rr(l + 6f, tp + 9f, w - 12f, h - 18f, Color(0xFFB98552), 6f)
            drawCircle(Color.White, 6f, Offset(l + 14f, t.cy))
            drawCircle(Color(0xFFFFE08A), 4f, Offset(l + w - 16f, t.cy))
        }
        Kind.CHAIR -> {
            rr(l + 10f, tp + 10f, w - 20f, h - 20f, Color(0xFF8A5A33), 4f)
            drawRect(Color(0xFF6E4627), Offset(l + 10f, tp + 8f), Size(w - 20f, 4f))
        }
        Kind.BED, Kind.NPC_BED -> {
            rr(l + 3f, tp + 3f, w - 6f, h - 6f, Color(0xFF7A4E2D))
            rr(l + 8f, tp + 8f, w - 16f, 18f, Color(0xFFF4F1EA), 5f)
            rr(l + 6f, tp + 30f, w - 12f, h - 36f, if (t.kind == Kind.BED) bedBlanket else Color(0xFF9B7BFF), 5f)
            drawLine(Color(0x33000000), Offset(l + 6f, tp + 38f), Offset(l + w - 6f, tp + 38f), 1.5f)
        }
        Kind.NIGHTSTAND -> {
            rr(l + 6f, tp + 8f, w - 12f, h - 14f, Color(0xFF8A5A33), 4f)
            drawCircle(Color(0xFFFFE08A), 7f, Offset(t.cx, tp + 17f))
            drawCircle(Color(0xFFFFF4CC), 3f, Offset(t.cx, tp + 17f))
        }
        Kind.WARDROBE -> {
            rr(l + 2f, tp + 2f, w - 4f, h - 6f, Color(0xFF9C6B43), 4f)
            drawLine(Color(0xFF6E4627), Offset(t.cx, tp + 4f), Offset(t.cx, tp + h - 6f), 2f)
            drawCircle(Color(0xFFE8C07A), 2.5f, Offset(t.cx - 6f, t.cy))
            drawCircle(Color(0xFFE8C07A), 2.5f, Offset(t.cx + 6f, t.cy))
        }
        Kind.BOOKSHELF -> {
            rr(l + 2f, tp + 3f, w - 4f, h - 8f, Color(0xFF7A4E2D), 3f)
            val cols = listOf(Color(0xFFFF6B6B), Color(0xFFFECA57), Color(0xFF1DD1A1), Color(0xFF54A0FF), Color(0xFF9B7BFF))
            var xx = l + 6f
            var k = 0
            while (xx < l + w - 8f) {
                drawRect(cols[k++ % cols.size], Offset(xx, tp + 8f + (k % 2) * 2f), Size(5f, h - 20f))
                xx += 7f
            }
        }
        Kind.RUG -> {
            rr(l + 4f, tp + 4f, w - 8f, h - 8f, Color(0x55C0504D), 10f)
            drawRoundRect(Color(0x88FFFFFF), Offset(l + 9f, tp + 9f), Size(w - 18f, h - 18f), CornerRadius(8f, 8f), style = Stroke(1.5f))
        }
        Kind.MAT -> rr(l + 6f, tp + 10f, w - 12f, h - 20f, Color(0x88FF9EC7), 6f)
        Kind.SHOWER -> {
            rr(l + 2f, tp + 2f, w - 4f, h - 4f, Color(0xFF9ED6E0))
            drawRoundRect(Color(0xFF6FB7C6), Offset(l + 2f, tp + 2f), Size(w - 4f, h - 4f), CornerRadius(6f, 6f), style = Stroke(2.5f))
            drawCircle(Color(0xFF6FA0AA), 3f, Offset(t.cx, t.cy + 5f))
            drawCircle(Color(0xFF9AA7B0), 5f, Offset(l + 10f, tp + 10f))
            if (showerOn) for (k in 0 until 5) {
                val yy = tp + 12f + ((time * 90f + k * 7f) % (h - 16f))
                drawLine(Color(0xAAFFFFFF), Offset(l + 10f + k * 5f, yy), Offset(l + 10f + k * 5f, yy + 5f), 1.5f)
            }
        }
        Kind.SINK -> {
            rr(l + 6f, tp + 4f, w - 12f, h - 12f, Color(0xFFF4F7F9), 8f)
            drawOval(Color(0xFF9ED6E0), Offset(l + 11f, tp + 10f), Size(w - 22f, h - 24f))
            drawRect(Color(0xFF9AA7B0), Offset(t.cx - 1.5f, tp + 3f), Size(3f, 7f))
        }
        Kind.TOILET -> {
            rr(l + 11f, tp + 3f, w - 22f, 10f, Color(0xFFF4F7F9), 3f)
            drawOval(Color(0xFFF4F7F9), Offset(l + 9f, tp + 12f), Size(w - 18f, h - 16f))
            drawOval(Color(0xFFBFD3DA), Offset(l + 13f, tp + 16f), Size(w - 26f, h - 24f))
        }
        Kind.BATHTUB -> {
            rr(l + 3f, tp + 3f, w - 6f, h - 6f, Color(0xFFF4F7F9), 16f)
            rr(l + 9f, tp + 9f, w - 18f, h - 18f, Color(0xFF8FD0E6), 12f)
            drawCircle(Color(0xCCFFFFFF), 5f, Offset(l + 26f, tp + 30f))
            drawCircle(Color(0xCCFFFFFF), 3.5f, Offset(l + 34f, tp + 24f))
            drawCircle(Color(0xFFFECA57), 4f, Offset(l + w - 24f, tp + h - 26f))
        }
        Kind.SOFA -> {
            rr(l + 3f, tp + 5f, w - 6f, h - 8f, Color(0xFFC0504D), 8f)
            rr(l + 3f, tp + h - 12f, w - 6f, 9f, Color(0xFF9A3B39), 5f)
            rr(l + 3f, tp + 5f, 8f, h - 8f, Color(0xFF9A3B39), 4f)
            rr(l + w - 11f, tp + 5f, 8f, h - 8f, Color(0xFF9A3B39), 4f)
            drawLine(Color(0x33000000), Offset(l + w / 3, tp + 8f), Offset(l + w / 3, tp + h - 12f), 1.5f)
            drawLine(Color(0x33000000), Offset(l + 2 * w / 3, tp + 8f), Offset(l + 2 * w / 3, tp + h - 12f), 1.5f)
        }
        Kind.TV -> {
            // Mobile basso con lo schermo piatto rivolto verso il divano (in basso).
            rr(l + 4f, tp + 4f, w - 8f, 17f, Color(0xFF6B4A33), 4f)
            drawRect(Color(0xFF4E3524), Offset(l + 10f, tp + 9f), Size(w - 20f, 2.5f))
            val screen = if (tvOn) TV_COLORS[(time * 2.5f).toInt() % TV_COLORS.size] else Color(0xFF20242C)
            rr(l + 8f, tp + 22f, w - 16f, 10f, Color(0xFF111318), 3f)
            drawRect(screen, Offset(l + 11f, tp + 24.5f), Size(w - 22f, 5f))
            if (tvOn) {
                val p = Path().apply {
                    moveTo(l + 12f, tp + 32f)
                    lineTo(l + w - 12f, tp + 32f)
                    lineTo(l + w + 6f, tp + h + 2 * TILE + 10f)
                    lineTo(l - 6f, tp + h + 2 * TILE + 10f)
                    close()
                }
                drawPath(p, screen.copy(alpha = 0.15f + 0.05f * sin(time * 9f)))
            }
        }
        Kind.COUNTER -> {
            rr(l + 2f, tp + 5f, w - 4f, h - 8f, Color(0xFF6D8A96), 5f)
            rr(l + 2f, tp + 5f, w - 4f, 6f, Color(0xFF8FB0BC), 3f)
            rr(l + w - 24f, tp + 11f, 18f, 16f, Color(0xFF2E3440), 3f)
            drawRect(Color(0xFF7CFFB2), Offset(l + w - 21f, tp + 14f), Size(12f, 5f))
        }
        Kind.SHELF -> {
            rr(l + 2f, tp + 3f, w - 4f, h - 6f, Color(0xFF8B6B4A), 3f)
            val cols = listOf(Color(0xFFFF6B6B), Color(0xFFFECA57), Color(0xFF1DD1A1), Color(0xFF54A0FF))
            var k = 0
            var yy = tp + 7f
            while (yy < tp + h - 11f) {
                var xx = l + 6f
                while (xx < l + w - 11f) {
                    drawRect(cols[k++ % cols.size], Offset(xx, yy), Size(7f, 10f))
                    xx += 10f
                }
                yy += 15f
            }
        }
        Kind.DESK, Kind.DESK_OFF, Kind.DESK_NPC -> {
            rr(l + 2f, tp + 8f, w - 4f, h - 12f, Color(0xFFA07850), 4f)
            val on = (t.kind == Kind.DESK && deskOn) || (t.kind == Kind.DESK_NPC && npcDeskOn)
            rr(t.cx - 13f, tp + 3f, 26f, 16f, Color(0xFF2A3340), 3f)
            drawRect(if (on) Color(0xFF7FD4FF) else Color(0xFF3B4656), Offset(t.cx - 10f, tp + 5.5f), Size(20f, 11f))
            if (on) drawCircle(Color(0x337FD4FF), 24f, Offset(t.cx, tp + 11f))
            rr(t.cx - 8f, tp + 24f, 16f, 5f, Color(0xFF3B4656), 2f)
        }
        Kind.MENSA -> {
            rr(l + 2f, tp + 4f, w - 4f, h - 8f, Color(0xFFB9C3CC), 5f)
            for (k in 0 until 3) {
                val cx = l + 20f + k * 40f
                drawOval(Color(0xFF8C98A4), Offset(cx - 13f, tp + 10f), Size(26f, 18f))
                drawOval(listOf(Color(0xFFFFC94A), Color(0xFF9BF6A3), Color(0xFFFF8A65))[k], Offset(cx - 10f, tp + 13f), Size(20f, 12f))
            }
        }
        Kind.MENSA_TABLE -> {
            rr(l + 3f, tp + 7f, w - 6f, h - 14f, Color(0xFFE8E2D6), 6f)
            drawCircle(Color.White, 5f, Offset(l + 16f, t.cy))
            drawCircle(Color.White, 5f, Offset(l + w - 16f, t.cy))
        }
        Kind.PLANT -> {
            rr(l + 13f, tp + 22f, 14f, 13f, Color(0xFF9C5B3B), 3f)
            drawCircle(Color(0xFF2F8F46), 9f, Offset(t.cx - 5f, tp + 17f))
            drawCircle(Color(0xFF3FAE57), 9f, Offset(t.cx + 5f, tp + 14f))
        }
        Kind.BENCH, Kind.BENCH2 -> {
            drawRect(Color(0xFF5A3A22), Offset(l + 8f, tp + 27f), Size(4f, 10f))
            drawRect(Color(0xFF5A3A22), Offset(l + w - 12f, tp + 27f), Size(4f, 10f))
            for (k in 0 until 3) rr(l + 3f, tp + 8f + k * 7f, w - 6f, 5f, Color(0xFFA0703F), 2f)
        }
    }
}
