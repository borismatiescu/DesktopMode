package it.brm4t.desktopmode.ui

import java.io.BufferedReader
import java.io.Writer
import kotlin.math.ln
import kotlin.math.pow

/**
 * Motore dei suggerimenti di parole della tastiera PC (niente Android qui dentro: solo testo).
 *
 * - Dizionari di base ([WordDictionary]): parole più usate di una lingua con la loro frequenza,
 *   ordinate per "chiave" (minuscolo senza accenti) così la ricerca per prefisso è una ricerca binaria.
 * - Parole dell'utente ([UserWords]): ogni parola finita conta +1, e così le coppie
 *   "parola precedente → parola" (per suggerire la parola successiva dopo lo spazio).
 *   Le parole non usate da tempo pesano via via meno.
 */

/** Lingue dei suggerimenti (si cambiano facendo scorrere il dito sulla barra spaziatrice). */
enum class SuggestLang(val label: String) { IT("IT"), EN("EN"), BOTH("IT+EN") }

private const val ACCENTED = "àáâäèéêëìíîïòóôöùúûüç"
private const val PLAIN = "aaaaeeeeiiiioooouuuuc"

/** Chiave di ricerca: minuscolo e senza accenti ("Perché" → "perche"). */
internal fun foldKey(s: String): String {
    val b = StringBuilder(s.length)
    for (c in s) {
        val l = c.lowercaseChar()
        val i = ACCENTED.indexOf(l)
        b.append(if (i >= 0) PLAIN[i] else l)
    }
    return b.toString()
}

/** Parole di una lingua, ordinate per chiave, con un punteggio di frequenza (10·log10 delle occorrenze). */
internal class WordDictionary private constructor(
    private val words: Array<String>,
    private val keys: Array<String>,
    private val scores: ByteArray,
) {
    val size: Int get() = words.size

    /** Primo indice con chiave >= [key]. */
    private fun lowerBound(key: String): Int {
        var lo = 0
        var hi = keys.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (keys[mid] < key) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /** Tutte le parole la cui chiave inizia con [prefixKey]. */
    fun forEachWithPrefix(prefixKey: String, action: (word: String, score: Int) -> Unit) {
        var i = lowerBound(prefixKey)
        while (i < keys.size && keys[i].startsWith(prefixKey)) {
            action(words[i], scores[i].toInt())
            i++
        }
    }

    /**
     * Parole vicine a quanto scritto [p] (errori di battitura, vedi [Typos]) con costo fino a [maxCost].
     * Si scorre l'elenco ordinato come un albero di lettere: un ramo si abbandona appena tutte le
     * sue strade superano [maxCost], quindi si guarda poco del dizionario.
     * [action] riceve il costo (con completamento) e il costo "grezzo" (0 = inizio esatto).
     */
    fun forEachFuzzy(p: String, maxCost: Double, action: (word: String, score: Int, cost: Double, raw: Double) -> Unit) {
        val row = Typos.firstRow(p)
        walk(0, keys.size, 0, row, null, ' ', row[p.length], p, maxCost, action)
    }

    private fun walk(
        lo: Int, hi: Int, depth: Int, row: DoubleArray, prevRow: DoubleArray?, prevCh: Char, best: Double,
        p: String, max: Double, action: (String, Int, Double, Double) -> Unit,
    ) {
        val n = p.length
        var i = lo
        // Parole che finiscono qui: intere (row[n]) oppure inizio già visto + completamento.
        val here = minOf(row[n], best + Typos.COMP)
        while (i < hi && keys[i].length == depth) {
            if (here <= max) action(words[i], scores[i].toInt(), here, minOf(row[n], best))
            i++
        }
        while (i < hi) {
            val c = keys[i][depth]
            // Fine del gruppo di parole con la stessa lettera in questa posizione.
            var a = i + 1
            var b = hi
            while (a < b) {
                val m = (a + b) ushr 1
                if (keys[m][depth] <= c) a = m + 1 else b = m
            }
            val end = a
            // Prima lettera: giusta, un tasto accanto, oppure la seconda (prima saltata o scambiata).
            if (depth == 0 && n > 1 && !Typos.near(p[0], c) && c != p[1]) {
                i = end
                continue
            }
            val next = Typos.step(p, row, prevRow, c, prevCh)
            val nb = minOf(best, next[n])
            if (next[n + 1] <= max) {
                walk(i, end, depth + 1, next, row, c, nb, p, max, action)
            } else if (nb + Typos.COMP <= max) {
                for (k in i until end) action(words[k], scores[k].toInt(), nb + Typos.COMP, nb)
            }
            i = end
        }
    }

    /** Punteggio della parola esatta (accenti compresi), 0 se non c'è. */
    fun scoreOf(word: String): Int {
        val key = foldKey(word)
        var i = lowerBound(key)
        while (i < keys.size && keys[i] == key) {
            if (words[i].equals(word, ignoreCase = true)) return scores[i].toInt()
            i++
        }
        return 0
    }

    companion object {
        /** Righe "parola punteggio" (già ordinate per chiave); le righe con # sono commenti. */
        fun parse(reader: BufferedReader): WordDictionary {
            val w = ArrayList<String>(45_000)
            val s = ArrayList<Byte>(45_000)
            reader.forEachLine { line ->
                if (line.isEmpty() || line[0] == '#') return@forEachLine
                val sp = line.indexOf(' ')
                if (sp <= 0) return@forEachLine
                w += line.substring(0, sp)
                s += (line.substring(sp + 1).toIntOrNull() ?: 1).coerceIn(1, 127).toByte()
            }
            val keys = Array(w.size) { foldKey(w[it]) }
            // Di solito il file è già in ordine: riordiniamo solo se serve.
            val sorted = (1 until keys.size).all { keys[it - 1] <= keys[it] }
            if (sorted) return WordDictionary(w.toTypedArray(), keys, s.toByteArray())
            val order = keys.indices.sortedBy { keys[it] }
            return WordDictionary(
                Array(order.size) { w[order[it]] },
                Array(order.size) { keys[order[it]] },
                ByteArray(order.size) { s[order[it]] },
            )
        }
    }
}

/**
 * Modello della tastiera (come le tastiere touch, "canale rumoroso"): quanto è probabile aver
 * battuto certe lettere volendo scrivere una parola. Costi in "nat" (−log della probabilità):
 * un tasto accanto costa poco, uno lontano moltissimo (gaussiana attorno al centro del tasto);
 * lettere in più, mancanti, doppie o scambiate hanno il loro costo.
 */
internal object Typos {
    private const val SIG2 = 2 * 0.5 * 0.5
    private const val SUB0 = 0.5
    private const val INS = 4.0
    private const val INS_NEAR = 3.0
    private const val INS_DOUBLE = 1.5
    private const val DEL = 3.5
    private const val DEL_DOUBLE = 1.5
    private const val SWAP = 2.5

    /** Parola più lunga di quanto scritto (completamento di una parola sbagliata): un po' meno probabile. */
    const val COMP = 1.5

    /** La prima lettera raramente è in più o mancante: costa un po' di più. */
    private const val LEAD = 1.5

    /**
     * Posizione dei tasti come nella tastiera PC dell'app (colonne in larghezze di tasto):
     * anche cifre e simboli, così "c8ao" → ciao (l'8 sta sopra u/i).
     */
    private val ROWS = listOf("1234567890'" to -0.5, "qwertyuiop+" to 0.0, "asdfghjkl" to 0.0, "<zxcvbnm,." to 0.0)
    private val pos = HashMap<Char, Pair<Double, Double>>().apply {
        ROWS.forEachIndexed { r, (keys, shift) -> keys.forEachIndexed { i, ch -> put(ch, (i + shift) to r.toDouble()) } }
        put('-', 11.0 to 3.0)
    }

    private fun dist2(a: Char, b: Char): Double {
        val pa = pos[a] ?: return 99.0
        val pb = pos[b] ?: return 99.0
        val dx = pa.first - pb.first
        val dy = pa.second - pb.second
        return dx * dx + dy * dy
    }

    /** Tasti uguali o vicini. */
    fun near(a: Char, b: Char) = a == b || dist2(a, b) <= 1.3

    /** Costo di aver battuto [t] volendo [i]. */
    private fun subCost(t: Char, i: Char) = if (t == i) 0.0 else SUB0 + dist2(t, i) / SIG2

    /** Lettera battuta in più: meno cara se è un doppio tocco o un tasto accanto alla lettera prima. */
    private fun insCost(p: String, k: Int) = when {
        k > 0 && p[k] == p[k - 1] -> INS_DOUBLE
        k > 0 && dist2(p[k], p[k - 1]) <= 1.3 -> INS_NEAR
        else -> INS
    }

    /** Lettera saltata: meno cara se era una doppia ("tuto" per "tutto"). */
    private fun delCost(c: Char, prev: Char) = if (c == prev) DEL_DOUBLE else DEL

    /** Quanto errore si accetta: niente sotto 3 lettere, poi cresce con la lunghezza. */
    fun maxCost(len: Int): Double = when {
        len < 3 -> 0.0
        len == 3 -> 4.5
        len < 6 -> 6.0
        else -> 8.5
    }

    fun firstRow(p: String): DoubleArray {
        val r = DoubleArray(p.length + 2)
        for (j in 1..p.length) r[j] = r[j - 1] + insCost(p, j - 1) + if (j == 1) LEAD else 0.0
        return r
    }

    /**
     * Riga successiva della tabella di allineamento (lettere battute [p] contro la parola fino a [c]).
     * L'ultima cella ([p].length + 1) è il minimo della riga.
     */
    fun step(p: String, row: DoubleArray, prevRow: DoubleArray?, c: Char, prevCh: Char): DoubleArray {
        val n = p.length
        val next = DoubleArray(n + 2)
        val dc = delCost(c, prevCh)
        next[0] = row[0] + dc + if (prevCh == ' ') LEAD else 0.0
        var rowMin = next[0]
        for (j in 1..n) {
            val pc = p[j - 1]
            var v = minOf(row[j] + dc, next[j - 1] + insCost(p, j - 1), row[j - 1] + subCost(pc, c))
            if (prevRow != null && j > 1 && pc == prevCh && p[j - 2] == c && c != prevCh) v = minOf(v, prevRow[j - 2] + SWAP)
            next[j] = v
            if (v < rowMin) rowMin = v
        }
        next[n + 1] = rowMin
        return next
    }

    /** Costo di [p] per la parola intera [key]: tutta, o un suo inizio più il completamento. */
    fun prefixCost(p: String, key: String, max: Double): Double {
        val n = p.length
        var prev2: DoubleArray? = null
        var prev = firstRow(p)
        var best = prev[n]
        var full = Double.MAX_VALUE
        for (d in key.indices) {
            val cur = step(p, prev, prev2, key[d], if (d > 0) key[d - 1] else ' ')
            if (d == key.length - 1) full = cur[n]
            if (cur[n + 1] > max) break
            best = minOf(best, cur[n])
            prev2 = prev
            prev = cur
        }
        return minOf(full, best + COMP)
    }
}

/** Parola in scrittura: [prefix] = lettere prima del cursore, [prev] = parola prima dello spazio. */
internal class WordContext(val prefix: String, val prev: String?, val sentenceStart: Boolean) {
    companion object {
        /**
         * [before] = testo prima del cursore. [knownStart] = l'inizio di [before] è davvero
         * l'inizio del campo (altrimenti non sappiamo se siamo a inizio frase).
         */
        fun parse(before: String, knownStart: Boolean): WordContext {
            var i = before.length
            while (i > 0 && isWordChar(before[i - 1])) i--
            // Cifre e simboli vicini alle lettere contano come errori di battitura ("c8ao"),
            // ma da soli (un numero) non sono una parola.
            if (before.substring(i).none { it.isLetter() }) i = before.length
            val prefix = before.substring(i)
            var j = i
            while (j > 0 && before[j - 1] == ' ') j--
            var prev: String? = null
            if (j < i) {
                var k = j
                while (k > 0 && before[k - 1].isLetter()) k--
                if (k < j && (k == 0 || !before[k - 1].isLetterOrDigit())) prev = before.substring(k, j)
            }
            var m = i
            while (m > 0 && before[m - 1].isWhitespace() && before[m - 1] != '\n') m--
            val sentenceStart = if (m == 0) knownStart else before[m - 1] in ".!?\n"
            return WordContext(prefix, prev, sentenceStart)
        }

        /** Carattere che può stare in una parola scritta (anche per sbaglio, es. un tasto vicino). */
        fun isWordChar(c: Char) = c.isLetter() || c.isDigit() || c == '+' || c == '<'
    }
}

/** Parole e coppie di parole usate dall'utente, con quante volte e quando (contatore di parole). */
internal class UserWords {
    class Entry(var count: Int, var last: Long, var caps: Int = 0)

    /** Parola in minuscolo → uso. [Entry.caps] = volte scritta con l'iniziale maiuscola a metà frase. */
    val words = HashMap<String, Entry>()

    /** Parola precedente (minuscolo) → parola successiva (minuscolo) → uso. */
    val pairs = HashMap<String, HashMap<String, Entry>>()

    /** Coppie in tutto (per potarle anche quando le parole restano poche). */
    private var pairCount = 0

    /** Parole finite in tutto: serve a far pesare meno quelle non usate da tempo. */
    var tick = 0L
        private set

    var changed = false
        private set

    /** Peso che cala con il tempo: metà ogni [HALF_LIFE] parole scritte. */
    fun freshness(e: Entry): Double = 0.5.pow((tick - e.last).coerceAtLeast(0) / HALF_LIFE).coerceAtLeast(0.25)

    fun learn(word: String, prev: String?, sentenceStart: Boolean) {
        if (word.length !in 2..32 || !word.all { it.isLetter() }) return
        tick++
        val key = word.lowercase()
        val e = words.getOrPut(key) { Entry(0, tick) }
        e.count = (e.count + 1).coerceAtMost(MAX_COUNT)
        e.last = tick
        if (!sentenceStart && word[0].isUpperCase()) e.caps = (e.caps + 1).coerceAtMost(MAX_COUNT) else if (e.caps > 0 && !sentenceStart) e.caps--
        if (prev != null && prev.length in 1..32) {
            val p = pairs.getOrPut(prev.lowercase()) { HashMap() }
            val pe = p.getOrPut(key) { pairCount++; Entry(0, tick) }
            pe.count = (pe.count + 1).coerceAtMost(MAX_COUNT)
            pe.last = tick
        }
        changed = true
        if (words.size > MAX_WORDS) pruneWords()
        if (pairCount > MAX_PAIRS) prunePairs()
    }

    /** Parola aggiunta a mano: conta come usata 2 volte, così si suggerisce subito. */
    fun add(word: String) {
        val w = word.trim()
        if (w.length !in 2..32 || !w.all { it.isLetter() }) return
        tick++
        val e = words.getOrPut(w.lowercase()) { Entry(0, tick) }
        e.count = maxOf(e.count, 2)
        e.last = tick
        if (w[0].isUpperCase()) e.caps = e.count
        changed = true
    }

    /** Dimentica una parola (e le coppie in cui compare). */
    fun remove(word: String) {
        val k = word.lowercase()
        words.remove(k)
        pairs.remove(k)
        pairs.values.forEach { it.remove(k) }
        pairs.entries.removeAll { it.value.isEmpty() }
        pairCount = pairs.values.sumOf { it.size }
        changed = true
    }

    private fun weight(e: Entry) = e.count * freshness(e)

    /** Troppe parole: via quelle che pesano meno (una volta sola e vecchie). */
    private fun pruneWords() {
        words.entries.sortedBy { weight(it.value) }.take(words.size - MAX_WORDS * 4 / 5).forEach { words.remove(it.key) }
    }

    /** Troppe coppie: via quelle che pesano meno (indipendente dal numero di parole). */
    private fun prunePairs() {
        val all = pairs.flatMap { (p, m) -> m.map { Triple(p, it.key, it.value) } }
        if (all.size > MAX_PAIRS) {
            all.sortedBy { weight(it.third) }.take(all.size - MAX_PAIRS * 4 / 5).forEach { (p, w, _) ->
                pairs[p]?.let { m ->
                    m.remove(w)
                    if (m.isEmpty()) pairs.remove(p)
                }
            }
        }
        pairCount = pairs.values.sumOf { it.size }
    }

    fun save(out: Writer) {
        out.write("t\t$tick\n")
        for ((w, e) in words) out.write("u\t$w\t${e.count}\t${e.last}\t${e.caps}\n")
        for ((p, m) in pairs) for ((w, e) in m) out.write("b\t$p\t$w\t${e.count}\t${e.last}\n")
        changed = false
    }

    fun load(reader: BufferedReader) {
        reader.forEachLine { line ->
            val f = line.split('\t')
            when (f[0]) {
                "t" -> tick = f.getOrNull(1)?.toLongOrNull() ?: 0L
                "u" -> if (f.size >= 5) {
                    words[f[1]] = Entry(f[2].toIntOrNull() ?: 1, f[3].toLongOrNull() ?: 0L, f[4].toIntOrNull() ?: 0)
                }
                "b" -> if (f.size >= 5) {
                    pairs.getOrPut(f[1]) { HashMap() }[f[2]] = Entry(f[3].toIntOrNull() ?: 1, f[4].toLongOrNull() ?: 0L)
                }
            }
        }
        pairCount = pairs.values.sumOf { it.size }
        // File già cresciuto oltre il limite (versioni precedenti): si pota subito.
        if (pairCount > MAX_PAIRS) prunePairs()
        changed = false
    }

    companion object {
        const val HALF_LIFE = 4000.0
        const val MAX_COUNT = 10_000
        const val MAX_WORDS = 6000
        const val MAX_PAIRS = 15_000
    }
}

/** Cerca i suggerimenti mettendo insieme dizionari e parole dell'utente. */
internal class WordEngine(
    private val italian: WordDictionary?,
    private val english: WordDictionary?,
    val user: UserWords,
) {
    private fun dicts(lang: SuggestLang) = when (lang) {
        SuggestLang.IT -> listOfNotNull(italian)
        SuggestLang.EN -> listOfNotNull(english)
        SuggestLang.BOTH -> listOfNotNull(italian, english)
    }

    /** La parola è in uno dei dizionari (IT o EN). */
    fun inDictionary(word: String): Boolean =
        (italian?.scoreOf(word) ?: 0) > 0 || (english?.scoreOf(word) ?: 0) > 0

    private fun baseScore(word: String, lang: SuggestLang): Int = dicts(lang).maxOfOrNull { it.scoreOf(word) } ?: 0

    /**
     * Fino a [limit] parole per [ctx], già con maiuscole giuste. Punteggio = log-probabilità della
     * parola (frequenza + uso personale) − costo degli errori di battitura ([Typos]).
     */
    fun suggest(ctx: WordContext, lang: SuggestLang, limit: Int = 3): List<String> {
        val prefix = ctx.prefix
        val prevKey = ctx.prev?.lowercase()
        val pairMap = prevKey?.let { user.pairs[it] }
        val best = HashMap<String, Double>() // parola (minuscolo, con accenti) → punteggio

        fun userBonus(lower: String): Double {
            var b = 0.0
            user.words[lower]?.let { b += 8.0 * ln(1.0 + it.count) * user.freshness(it) }
            pairMap?.get(lower)?.let { b += 7.0 * ln(1.0 + it.count) * user.freshness(it) }
            return b
        }

        fun offer(word: String, score: Double) {
            val lower = word.lowercase()
            if (lower == prefix.lowercase()) return
            val old = best[lower]
            if (old == null || score > old) best[lower] = score
        }

        fun pushTop(top: ArrayList<Pair<String, Double>>, w: String, v: Double) {
            if (top.size < TOP || v > top[top.size - 1].second) {
                var i = top.size
                while (i > 0 && top[i - 1].second < v) i--
                top.add(i, w to v)
                if (top.size > TOP) top.removeAt(top.size - 1)
            }
        }

        if (prefix.isEmpty()) {
            // Dopo lo spazio: parole che l'utente scrive spesso dopo quella precedente.
            pairMap ?: return emptyList()
            for ((w, e) in pairMap) {
                if (e.count < 2 && pairMap.size > limit) continue
                offer(w, 7.0 * ln(1.0 + e.count) * user.freshness(e) + LM * baseScore(w, lang) / 3)
            }
        } else {
            val pk = foldKey(prefix)
            // Dal dizionario bastano le più frequenti (con 1 lettera sono migliaia).
            val top = ArrayList<Pair<String, Double>>(TOP + 1)
            for (d in dicts(lang)) d.forEachWithPrefix(pk) { w, s -> pushTop(top, w, LM * s) }
            for ((w, v) in top) offer(w, v + userBonus(w))
            // Errori di battitura ("xaza" → casa). Se quello scritto è già una parola vera costa di
            // più, e una parola comune scritta giusta ("domani") non si corregge.
            val maxCost = Typos.maxCost(pk.length)
            val typedScore = baseScore(prefix, lang)
            val typedKnown = typedScore > 0 || user.words.containsKey(prefix.lowercase())
            fun penalty(cost: Double) = cost + if (typedKnown) KNOWN_PENALTY else 0.0
            if (maxCost > 0 && typedScore < COMMON_WORD) {
                val near = ArrayList<Pair<String, Double>>(TOP + 1)
                for (d in dicts(lang)) {
                    d.forEachFuzzy(pk, maxCost) { w, s, cost, raw -> if (raw > 0) pushTop(near, w, LM * s - penalty(cost)) }
                }
                for ((w, v) in near) offer(w, v + userBonus(w))
            }
            // Parole dell'utente fuori dal dizionario (nomi, gergo): dopo 2 volte.
            for ((w, e) in user.words) {
                if (best.containsKey(w)) continue
                val wk = foldKey(w)
                val cost = when {
                    wk.startsWith(pk) -> 0.0
                    maxCost > 0 -> Typos.prefixCost(pk, wk, maxCost)
                    else -> Double.MAX_VALUE
                }
                if (cost > maxCost) continue
                val base = baseScore(w, lang)
                if (base == 0 && e.count < 2) continue
                offer(w, LM * base + userBonus(w) - if (cost > 0) penalty(cost) else 0.0)
            }
        }
        return best.entries.sortedByDescending { it.value }.take(limit).map { (w, _) ->
            applyCase(w, prefix, ctx.sentenceStart, (user.words[w]?.let { it.caps * 2 > it.count }) == true)
        }
    }

    companion object {
        /** Quante parole tenere per tipo di ricerca prima di aggiungere il peso dell'utente. */
        private const val TOP = 16

        /** Punteggio del dizionario (10·log10 delle occorrenze) → logaritmo naturale. */
        private val LM = ln(10.0) / 10

        /** Costo in più per correggere una parola che esiste già. */
        private const val KNOWN_PENALTY = 4.0

        /** Da qui in su (circa 1000 volte nei testi) una parola scritta giusta non si corregge. */
        private const val COMMON_WORD = 30

        fun applyCase(word: String, prefix: String, sentenceStart: Boolean, capsPreferred: Boolean): String = when {
            prefix.length >= 2 && prefix.all { it.isUpperCase() } -> word.uppercase()
            prefix.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar { it.uppercaseChar() }
            prefix.isEmpty() && sentenceStart -> word.replaceFirstChar { it.uppercaseChar() }
            capsPreferred -> word.replaceFirstChar { it.uppercaseChar() }
            else -> word
        }
    }
}
