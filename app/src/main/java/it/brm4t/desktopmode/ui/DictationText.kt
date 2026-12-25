package it.brm4t.desktopmode.ui

/**
 * Parte pura della dettatura vocale (testabile sul PC): come si attaccano i pezzi riconosciuti
 * e come si tiene l'elenco degli ultimi testi dettati.
 */
internal object DictationText {
    /** Quanti testi dettati si ricordano. */
    const val MAX_HISTORY = 10

    /**
     * Attacca il pezzo appena riconosciuto [piece] al testo già scritto [done].
     * Il riconoscitore riparte a ogni pausa e ogni pezzo arriva da solo: serve lo spazio in mezzo,
     * e la maiuscola a inizio testo o dopo un punto (Google la mette solo al primo pezzo).
     */
    fun join(done: String, piece: String): String {
        val p = piece.trim()
        if (p.isEmpty()) return done
        val d = done.trimEnd()
        if (d.isEmpty()) return capitalize(p)
        val sentenceEnd = d.last() in ".!?\n"
        val head = if (sentenceEnd) capitalize(p) else p
        // Niente spazio prima della punteggiatura che Google a volte manda da sola (", ").
        val sep = if (head.first() in ".,;:!?") "" else " "
        return d + sep + head
    }

    private fun capitalize(s: String): String = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

    /**
     * Elenco aggiornato (il più recente per primo): toglie [old] (la versione precedente dello stesso
     * testo, es. prima di correggerlo nella casella) e i doppioni, mette [text] in cima e taglia a [max].
     * Un testo vuoto non si salva (ma [old] si toglie lo stesso, se è stato cancellato tutto).
     */
    fun remember(history: List<String>, text: String, old: String? = null, max: Int = MAX_HISTORY): List<String> {
        val t = text.trim()
        val rest = history.toMutableList()
        if (old != null) rest.remove(old.trim())
        rest.removeAll { it == t }
        if (t.isNotEmpty()) rest.add(0, t)
        return rest.take(max)
    }
}
