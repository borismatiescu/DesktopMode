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
     * Parole la cui chiave, o un suo inizio, dista da [p] al massimo [maxCost] (errori di battitura,
     * vedi [Typos]). Si scorre l'elenco ordinato come un albero di lettere: un ramo si
     * abbandona appena tutte le sue strade superano [maxCost], quindi si guarda poco del dizionario.
     */
    fun forEachFuzzy(p: String, maxCost: Int, action: (word: String, score: Int, cost: Int) -> Unit) {
        val row = IntArray(p.length + 1) { it * Typos.INDEL }
        walk(0, keys.size, 0, row, null, ' ', row[p.length], p, maxCost, action)
    }

    private fun walk(
        lo: Int, hi: Int, depth: Int, row: IntArray, prevRow: IntArray?, prevCh: Char, best: Int,
        p: String, max: Int, action: (String, Int, Int) -> Unit,
    ) {
        val n = p.length
        var i = lo
        // Parole che finiscono qui.
        while (i < hi && keys[i].length == depth) {
            if (best <= max) action(words[i], scores[i].toInt(), best)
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
            // La prima lettera di solito è giusta: si prova solo lei, i tasti vicini e la seconda
            // lettera (prima mancante o scambiata). Così si guarda molto meno del dizionario.
            if (depth == 0 && n > 1 && Typos.subCost(p[0], c) > 1 && c != p[1]) {
                i = end
                continue
            }
            val next = IntArray(n + 1)
            next[0] = row[0] + Typos.INDEL
            var rowMin = next[0]
            for (j in 1..n) {
                val pc = p[j - 1]
                var v = minOf(row[j] + Typos.INDEL, next[j - 1] + Typos.INDEL, row[j - 1] + Typos.subCost(pc, c))
                if (prevRow != null && j > 1 && pc == prevCh && p[j - 2] == c) v = minOf(v, prevRow[j - 2] + Typos.SWAP)
                next[j] = v
                if (v < rowMin) rowMin = v
            }
            val nb = minOf(best, next[n])
            if (rowMin <= max) {
                walk(i, end, depth + 1, next, row, c, nb, p, max, action)
            } else if (nb <= max) {
                for (k in i until end) action(words[k], scores[k].toInt(), nb)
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
 * Errori di battitura: costo di una lettera sbagliata (meno se il tasto è vicino sulla tastiera),
 * in più, in meno o scambiata con quella accanto.
 */
internal object Typos {
    const val INDEL = 2
    const val SWAP = 2
    private const val NEAR = 1
    private const val FAR = 2

    private val ROWS = listOf("qwertyuiop" to 0.0, "asdfghjkl" to 0.25, "zxcvbnm" to 0.75)
    private val pos = HashMap<Char, Pair<Double, Double>>().apply {
        ROWS.forEachIndexed { r, (keys, shift) -> keys.forEachIndexed { i, ch -> put(ch, (i + shift) to r.toDouble()) } }
    }

    fun subCost(a: Char, b: Char): Int {
        if (a == b) return 0
        val pa = pos[a] ?: return FAR
        val pb = pos[b] ?: return FAR
        val dx = pa.first - pb.first
        val dy = pa.second - pb.second
        return if (dx * dx + dy * dy <= 1.6) NEAR else FAR
    }

    /** Errori ammessi: nessuno sotto 4 lettere, uno fino a 5, due da 6 lettere in su. */
    fun maxCost(len: Int): Int = when {
        len < 4 -> 0
        len < 6 -> FAR
        else -> 2 * FAR
    }

    /** Distanza tra [p] e l'inizio più somigliante di [key] (stessi costi della ricerca nel dizionario). */
    fun prefixCost(p: String, key: String, max: Int): Int {
        val n = p.length
        var prev2: IntArray? = null
        var prev = IntArray(n + 1) { it * INDEL }
        var best = prev[n]
        for (d in key.indices) {
            val c = key[d]
            val cur = IntArray(n + 1)
            cur[0] = prev[0] + INDEL
            var rowMin = cur[0]
            for (j in 1..n) {
                val pc = p[j - 1]
                var v = minOf(prev[j] + INDEL, cur[j - 1] + INDEL, prev[j - 1] + subCost(pc, c))
                if (prev2 != null && j > 1 && pc == key[d - 1] && p[j - 2] == c) v = minOf(v, prev2[j - 2] + SWAP)
                cur[j] = v
                if (v < rowMin) rowMin = v
            }
            best = minOf(best, cur[n])
            if (rowMin > max) break
            prev2 = prev
            prev = cur
        }
        return best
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
            while (i > 0 && before[i - 1].isLetter()) i--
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
    }
}

/** Parole e coppie di parole usate dall'utente, con quante volte e quando (contatore di parole). */
internal class UserWords {
    class Entry(var count: Int, var last: Long, var caps: Int = 0)

    /** Parola in minuscolo → uso. [Entry.caps] = volte scritta con l'iniziale maiuscola a metà frase. */
    val words = HashMap<String, Entry>()

    /** Parola precedente (minuscolo) → parola successiva (minuscolo) → uso. */
    val pairs = HashMap<String, HashMap<String, Entry>>()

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
            val pe = p.getOrPut(key) { Entry(0, tick) }
            pe.count = (pe.count + 1).coerceAtMost(MAX_COUNT)
            pe.last = tick
        }
        changed = true
        if (words.size > MAX_WORDS) prune()
    }

    /** Troppe parole: via quelle che pesano meno (una volta sola e vecchie). */
    private fun prune() {
        fun weight(e: Entry) = e.count * freshness(e)
        words.entries.sortedBy { weight(it.value) }.take(words.size - MAX_WORDS * 4 / 5).forEach { words.remove(it.key) }
        val all = pairs.flatMap { (p, m) -> m.map { Triple(p, it.key, it.value) } }
        if (all.size > MAX_PAIRS) {
            all.sortedBy { weight(it.third) }.take(all.size - MAX_PAIRS * 4 / 5).forEach { (p, w, _) ->
                pairs[p]?.let { m ->
                    m.remove(w)
                    if (m.isEmpty()) pairs.remove(p)
                }
            }
        }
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

    private fun baseScore(word: String, lang: SuggestLang): Int = dicts(lang).maxOfOrNull { it.scoreOf(word) } ?: 0

    /** Fino a [limit] parole per [ctx], già con maiuscole giuste. */
    fun suggest(ctx: WordContext, lang: SuggestLang, limit: Int = 3): List<String> {
        val prefix = ctx.prefix
        val prevKey = ctx.prev?.lowercase()
        val pairMap = prevKey?.let { user.pairs[it] }
        val best = HashMap<String, Double>() // parola (minuscolo, con accenti) → punteggio

        fun userBonus(lower: String): Double {
            var b = 0.0
            user.words[lower]?.let { b += 2.5 * ln(1.0 + it.count) * user.freshness(it) }
            pairMap?.get(lower)?.let { b += 3.0 * ln(1.0 + it.count) * user.freshness(it) }
            return b
        }

        fun offer(word: String, score: Double) {
            val lower = word.lowercase()
            if (lower == prefix.lowercase()) return
            val old = best[lower]
            if (old == null || score > old) best[lower] = score
        }

        if (prefix.isEmpty()) {
            // Dopo lo spazio: parole che l'utente scrive spesso dopo quella precedente.
            pairMap ?: return emptyList()
            for ((w, e) in pairMap) {
                if (e.count < 2 && pairMap.size > limit) continue
                offer(w, 3.0 * ln(1.0 + e.count) * user.freshness(e) + baseScore(w, lang) / 30.0)
            }
        } else {
            val pk = foldKey(prefix)
            // Dal dizionario bastano le più frequenti (con 1 lettera sono migliaia): le parole
            // dell'utente arrivano comunque dal giro sotto, con il loro bonus.
            val top = ArrayList<Pair<String, Int>>(TOP + 1)
            for (d in dicts(lang)) {
                d.forEachWithPrefix(pk) { w, s ->
                    if (top.size < TOP || s > top[top.size - 1].second) {
                        var i = top.size
                        while (i > 0 && top[i - 1].second < s) i--
                        top.add(i, w to s)
                        if (top.size > TOP) top.removeAt(top.size - 1)
                    }
                }
            }
            for ((w, s) in top) offer(w, s / 10.0 + userBonus(w))
            // Errori di battitura ("pervhe" → perché): parole vicine, con un po' di penalità
            // (di più se quello scritto è già una parola vera, così "casa" non diventa "cosa").
            val maxCost = Typos.maxCost(pk.length)
            val typedScore = baseScore(prefix, lang)
            val typedKnown = typedScore > 0 || user.words.containsKey(prefix.lowercase())
            val typoPenalty = { cost: Int -> TYPO_PENALTY * cost + if (typedKnown) KNOWN_PENALTY else 0.0 }
            // Parola comune scritta giusta ("domani"): niente correzioni.
            if (maxCost > 0 && typedScore < COMMON_WORD) {
                val near = ArrayList<Pair<String, Double>>(TOP + 1)
                for (d in dicts(lang)) {
                    d.forEachFuzzy(pk, maxCost) { w, s, cost ->
                        if (cost == 0) return@forEachFuzzy
                        val v = s / 10.0 - typoPenalty(cost)
                        if (near.size < TOP || v > near[near.size - 1].second) {
                            var i = near.size
                            while (i > 0 && near[i - 1].second < v) i--
                            near.add(i, w to v)
                            if (near.size > TOP) near.removeAt(near.size - 1)
                        }
                    }
                }
                for ((w, v) in near) offer(w, v + userBonus(w))
            }
            // Parole dell'utente fuori dal dizionario (nomi, gergo): dopo 2 volte.
            for ((w, e) in user.words) {
                if (best.containsKey(w)) continue
                val wk = foldKey(w)
                val cost = if (wk.startsWith(pk)) 0 else if (maxCost > 0) Typos.prefixCost(pk, wk, maxCost) else Int.MAX_VALUE
                if (cost > maxCost) continue
                val base = baseScore(w, lang)
                if (base == 0 && e.count < 2) continue
                offer(w, base / 10.0 + userBonus(w) - if (cost > 0) typoPenalty(cost) else 0.0)
            }
        }
        return best.entries.sortedByDescending { it.value }.take(limit).map { (w, _) ->
            applyCase(w, prefix, ctx.sentenceStart, (user.words[w]?.let { it.caps * 2 > it.count }) == true)
        }
    }

    companion object {
        /** Quante parole del dizionario tenere per prefisso prima di aggiungere il peso dell'utente. */
        private const val TOP = 12

        /** Penalità per ogni punto di errore di battitura (tasto vicino = 1, altro errore = 2). */
        private const val TYPO_PENALTY = 1.5
        private const val KNOWN_PENALTY = 2.0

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
