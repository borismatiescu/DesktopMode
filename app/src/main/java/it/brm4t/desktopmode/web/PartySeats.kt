package it.brm4t.desktopmode.web

/** Un posto occupato da un amico (browser). [seat] parte da 1: lo 0 è sempre chi gioca col telefono. */
class PartySeat(val seat: Int, val hash: String, var name: String) {
    var connected = true
    /** Quando si è scollegato (per tenergli il posto un po'). */
    var lostAt = 0L
    /** Ultimo tempo di andata e ritorno misurato dalla pagina (ms, -1 = non ancora). */
    var rtt = -1
    /** Il pad aperto sul telefono stesso («Gioca col pad»): è chi ha il telefono, non un amico. */
    var phone = false
}

/**
 * Posti della festa: chi entra prende il primo libero; chi cade (Wi‑Fi, schermo spento) ritrova il
 * suo posto se rientra col cookie entro [graceMs]; a posti pieni si aspetta in fila.
 *
 * Kotlin puro (i tempi arrivano da fuori): si prova con i test. Non è thread-safe: lo protegge il server.
 */
class PartySeats(val count: Int, private val graceMs: Long = 60_000) {
    private val seats = arrayOfNulls<PartySeat>(count)
    /** Impronte di chi aspetta un posto, in ordine di arrivo. */
    private val waiting = ArrayList<String>()

    fun all(): List<PartySeat> = seats.filterNotNull()

    fun get(seat: Int): PartySeat? = seats.getOrNull(seat - 1)

    fun of(hash: String): PartySeat? = seats.firstOrNull { it?.hash == hash }

    /**
     * [hash] chiede di entrare. Restituisce il posto (il suo se l'aveva già) o null se è pieno:
     * in quel caso resta in fila ([waitingPosition]).
     */
    fun join(hash: String, name: String): PartySeat? {
        of(hash)?.let { s ->
            s.connected = true
            s.lostAt = 0
            if (name.isNotEmpty()) s.name = name
            waiting.remove(hash)
            return s
        }
        val free = seats.indexOfFirst { it == null }
        if (free < 0) {
            if (hash !in waiting) waiting += hash
            return null
        }
        waiting.remove(hash)
        val s = PartySeat(free + 1, hash, name.ifEmpty { "Amico ${free + 1}" })
        seats[free] = s
        return s
    }

    /** 1 = il prossimo; 0 = non è in fila. */
    fun waitingPosition(hash: String): Int = waiting.indexOf(hash) + 1

    /** La connessione di [hash] si è chiusa: il posto resta suo per un po'. */
    fun lost(hash: String, now: Long) {
        waiting.remove(hash)
        val s = of(hash) ?: return
        s.connected = false
        s.lostAt = now
    }

    /** Toglie il posto subito (l'amico è stato mandato via o ha detto "esco"). */
    fun free(hash: String): PartySeat? {
        waiting.remove(hash)
        val i = seats.indexOfFirst { it?.hash == hash }
        if (i < 0) return null
        return seats[i].also { seats[i] = null }
    }

    /** Libera i posti di chi è sparito da più di [graceMs]. Restituisce quelli liberati. */
    fun expire(now: Long): List<PartySeat> {
        val gone = seats.filterNotNull().filter { !it.connected && now - it.lostAt > graceMs }
        gone.forEach { free(it.hash) }
        return gone
    }

    /** Il primo in fila, se c'è un posto libero (chi lo usa poi chiama [join]). */
    fun nextWaiting(): String? = if (seats.any { it == null }) waiting.firstOrNull() else null

    fun clear() {
        seats.fill(null)
        waiting.clear()
    }

    companion object {
        const val MAX_NAME = 12

        /** Nome scritto dall'amico: niente caratteri di controllo, al massimo [MAX_NAME] caratteri. */
        fun cleanName(raw: String?): String {
            val s = raw.orEmpty()
                .filter { !it.isISOControl() && it != '‮' && it != '‭' }
                .replace(Regex("\\s+"), " ")
                .trim()
            // Per punti di codice: un'emoji non va tagliata a metà.
            val cps = s.codePoints().limit(MAX_NAME.toLong()).toArray()
            return String(cps, 0, cps.size).trim()
        }
    }
}
