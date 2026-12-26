package it.brm4t.desktopmode.desktop

import kotlin.math.abs
import kotlin.math.max

/*
 * Logica pura delle statistiche dei consumi (niente classi Android: si prova sul PC, vedi EnergyStatsTest).
 *
 * Android non dice quanta batteria consuma ogni parte di un'app: EnergyRecorder annota ogni minuto quanto
 * scende il contatore di carica del telefono e quali funzioni ("etichette") erano attive e per quanti secondi.
 * Da qui si ricavano i totali per funzione, per giorno e per sessione, e una stima di quanto AGGIUNGE
 * ogni funzione (confrontando i minuti con e senza, a parità del resto).
 */

/** Un minuto registrato (a volte qualche secondo in più o in meno). */
internal data class EnergyRow(
    /** Inizio, in ms dall'epoca (ora del telefono). */
    val startMs: Long,
    val durSec: Int,
    /** µAh scesi nel contatore di carica (negativo = è salito: si stava caricando). */
    val usedUah: Long,
    /** In carica (anche solo all'inizio o alla fine del minuto): il consumo non si può misurare. */
    val charging: Boolean,
    /** Livello della batteria (%) alla fine del minuto. */
    val level: Int,
    /** Temperatura della batteria alla fine, in decimi di °C. */
    val tempTenths: Int,
    /** CPU del processo principale (plancia, app interne, giochi) nel minuto. */
    val cpuAppMs: Long,
    /** CPU dei processi di GeckoView (schede, GPU, video) nel minuto. */
    val cpuWebMs: Long,
    val rxBytes: Long,
    val txBytes: Long,
    /** Etichetta → secondi in cui era attiva nel minuto (al massimo [durSec]). */
    val tags: Map<String, Int>,
) {
    val endMs: Long get() = startMs + durSec * 1000L

    /** Quota del minuto in cui [tag] era attiva (0..1). */
    fun share(tag: String): Double =
        if (durSec <= 0) 0.0 else ((tags[tag] ?: 0).toDouble() / durSec).coerceIn(0.0, 1.0)

    /** Corrente media del telefono nel minuto (mA); ha senso solo se non era in carica. */
    val milliAmps: Double get() = if (durSec <= 0) 0.0 else usedUah / 1000.0 * 3600.0 / durSec

    /** Una riga del file del giorno: `inizio;durata;µAh;carica;livello;temp;cpuApp;cpuWeb;rx;tx;tag=s|tag=s`. */
    fun encode(): String = buildString {
        append(startMs).append(';').append(durSec).append(';').append(usedUah).append(';')
        append(if (charging) 1 else 0).append(';').append(level).append(';').append(tempTenths).append(';')
        append(cpuAppMs).append(';').append(cpuWebMs).append(';').append(rxBytes).append(';').append(txBytes).append(';')
        tags.entries.joinTo(this, "|") { "${it.key}=${it.value}" }
    }

    companion object {
        /** null se la riga è rovinata (es. scrittura interrotta): si salta. */
        fun decode(line: String): EnergyRow? = runCatching {
            val f = line.split(';')
            if (f.size < 11) return null
            val tags = if (f[10].isEmpty()) emptyMap() else f[10].split('|').associate { kv ->
                val i = kv.lastIndexOf('=')
                kv.substring(0, i) to kv.substring(i + 1).toInt()
            }
            EnergyRow(
                startMs = f[0].toLong(), durSec = f[1].toInt(), usedUah = f[2].toLong(), charging = f[3] == "1",
                level = f[4].toInt(), tempTenths = f[5].toInt(), cpuAppMs = f[6].toLong(), cpuWebMs = f[7].toLong(),
                rxBytes = f[8].toLong(), txBytes = f[9].toLong(), tags = tags,
            ).takeIf { it.durSec > 0 }
        }.getOrNull()

        /** I nomi delle etichette finiscono nel file: niente separatori. */
        fun cleanTag(s: String): String = s.replace(';', '_').replace('|', '_').replace('=', '_')
    }
}

/** Totali di una funzione in un periodo. */
internal data class EnergyTagStat(
    val tag: String,
    /** Secondi in cui era attiva (anche in carica). */
    val seconds: Double,
    /** Secondi attiva a batteria: solo questi contano per i mA. */
    val batterySeconds: Double,
    /** mAh del telefono nei minuti a batteria in cui era attiva (in proporzione al tempo). */
    val usedMah: Double,
    /** CPU della nostra app (tutti i processi) mentre era attiva, in proporzione. */
    val cpuMs: Double,
) {
    /** Corrente media del telefono mentre era attiva (mA); null se troppo poco tempo a batteria. */
    val avgMilliAmps: Double? get() = if (batterySeconds >= 60) usedMah / (batterySeconds / 3600.0) else null
}

internal data class EnergySummary(
    val seconds: Long,
    val batterySeconds: Long,
    val usedMah: Double,
    val cpuAppMs: Long,
    val cpuWebMs: Long,
    val rxBytes: Long,
    val txBytes: Long,
    /** Temperatura massima della batteria (decimi di °C); null senza righe. */
    val maxTempTenths: Int?,
    /** Funzioni dalla più "costosa" (mAh) alla meno; a parità, la più usata. */
    val tags: List<EnergyTagStat>,
) {
    val avgMilliAmps: Double? get() = if (batterySeconds >= 60) usedMah / (batterySeconds / 3600.0) else null
}

internal object EnergyStats {
    /** Tra due righe più di così = sessioni diverse. */
    const val SESSION_GAP_MS = 3 * 60_000L

    /** Minuti minimi con E senza una funzione (a batteria) per stimarne il costo aggiuntivo. */
    const val MIN_MINUTES_FOR_EXTRA = 30.0

    /** Etichetta di riferimento delle app in primo piano: le altre app si confrontano con il desktop vuoto. */
    const val REFERENCE_TAG = "app:desktop"

    fun summarize(rows: List<EnergyRow>): EnergySummary {
        var seconds = 0L
        var batterySeconds = 0L
        var usedMah = 0.0
        var cpuApp = 0L
        var cpuWeb = 0L
        var rx = 0L
        var tx = 0L
        var maxTemp: Int? = null
        class Acc { var s = 0.0; var bs = 0.0; var mah = 0.0; var cpu = 0.0 }
        val acc = HashMap<String, Acc>()
        for (r in rows) {
            seconds += r.durSec
            cpuApp += r.cpuAppMs
            cpuWeb += r.cpuWebMs
            rx += r.rxBytes
            tx += r.txBytes
            maxTemp = max(maxTemp ?: Int.MIN_VALUE, r.tempTenths)
            if (!r.charging) {
                batterySeconds += r.durSec
                usedMah += r.usedUah / 1000.0
            }
            for ((tag, sec) in r.tags) {
                val share = r.share(tag)
                val a = acc.getOrPut(tag) { Acc() }
                a.s += sec.coerceAtMost(r.durSec)
                a.cpu += share * (r.cpuAppMs + r.cpuWebMs)
                if (!r.charging) {
                    a.bs += share * r.durSec
                    a.mah += share * r.usedUah / 1000.0
                }
            }
        }
        val tags = acc.map { (t, a) -> EnergyTagStat(t, a.s, a.bs, a.mah, a.cpu) }
            .sortedWith(compareByDescending<EnergyTagStat> { it.usedMah }.thenByDescending { it.seconds })
        return EnergySummary(seconds, batterySeconds, usedMah, cpuApp, cpuWeb, rx, tx, maxTemp, tags)
    }

    /** Righe consecutive (pause fino a [SESSION_GAP_MS]) = una sessione. In ordine di tempo. */
    fun sessions(rows: List<EnergyRow>): List<List<EnergyRow>> {
        val out = mutableListOf<MutableList<EnergyRow>>()
        for (r in rows.sortedBy { it.startMs }) {
            val last = out.lastOrNull()?.last()
            if (last == null || r.startMs - last.endMs > SESSION_GAP_MS) out += mutableListOf(r) else out.last() += r
        }
        return out
    }

    /**
     * Quanto aggiunge ogni funzione alla corrente del telefono (mA), a parità delle altre:
     * regressione lineare pesata sui minuti a batteria, mA = base + Σ costo × quota attiva.
     * Entrano solo le funzioni con almeno [minMinutes] a batteria sia attive sia spente (le altre restano
     * nella "base"). Le app in primo piano sono confrontate con [REFERENCE_TAG] (il desktop vuoto),
     * che resta fuori: le quote delle app sommano a 1 e altrimenti non si distinguerebbero dalla base.
     * Vuota se i dati non bastano.
     */
    fun extraCosts(rows: List<EnergyRow>, minMinutes: Double = MIN_MINUTES_FOR_EXTRA): Map<String, Double> {
        val usable = rows.filter { !it.charging && it.durSec >= 30 }
        if (usable.size < 2 * minMinutes) return emptyMap()
        val on = HashMap<String, Double>()
        for (r in usable) for (t in r.tags.keys) on[t] = (on[t] ?: 0.0) + r.share(t) * r.durSec / 60.0
        val totalMin = usable.sumOf { it.durSec } / 60.0
        val tags = on.filter { (t, m) -> t != REFERENCE_TAG && m >= minMinutes && totalMin - m >= minMinutes }
            .keys.sorted()
        if (tags.isEmpty()) return emptyMap()
        val p = tags.size + 1
        // Equazioni normali (XᵀWX) b = XᵀWy, con un filo di "ridge" sulle funzioni per non bloccarsi
        // se due funzioni sono sempre accese insieme.
        val a = Array(p) { DoubleArray(p) }
        val y = DoubleArray(p)
        var wSum = 0.0
        val x = DoubleArray(p)
        for (r in usable) {
            val w = r.durSec.toDouble()
            wSum += w
            x[0] = 1.0
            tags.forEachIndexed { i, t -> x[i + 1] = r.share(t) }
            val ma = r.milliAmps
            for (i in 0 until p) {
                y[i] += w * x[i] * ma
                for (j in 0 until p) a[i][j] += w * x[i] * x[j]
            }
        }
        for (i in 1 until p) a[i][i] += 1e-3 * wSum
        val b = solve(a, y) ?: return emptyMap()
        return tags.withIndex().associate { (i, t) -> t to b[i + 1] }
    }

    /** Eliminazione di Gauss con pivot parziale; null se il sistema è singolare. */
    private fun solve(a: Array<DoubleArray>, y: DoubleArray): DoubleArray? {
        val n = y.size
        for (c in 0 until n) {
            val piv = (c until n).maxBy { abs(a[it][c]) }
            if (abs(a[piv][c]) < 1e-9) return null
            if (piv != c) {
                val t = a[piv]; a[piv] = a[c]; a[c] = t
                val ty = y[piv]; y[piv] = y[c]; y[c] = ty
            }
            for (r in c + 1 until n) {
                val f = a[r][c] / a[c][c]
                if (f == 0.0) continue
                for (k in c until n) a[r][k] -= f * a[c][k]
                y[r] -= f * y[c]
            }
        }
        val out = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var s = y[r]
            for (k in r + 1 until n) s -= a[r][k] * out[k]
            out[r] = s / a[r][r]
        }
        return out
    }

    /** Nome leggibile di un'etichetta; [appLabel] traduce gli id delle app interne. */
    fun label(tag: String, appLabel: (String) -> String): String = when {
        tag == "cast:cavo" -> "Monitor via cavo/hub"
        tag == "cast:miracast" -> "Miracast"
        tag == "cast:googlecast" -> "Google Cast"
        tag == "cast:auto" -> "Android Auto"
        tag == "cast:altro" -> "Schermo esterno"
        tag == "monitor2" -> "Due monitor"
        tag == "web" -> "Desktop nel browser"
        tag == "phone" -> "Schermo del telefono acceso"
        tag == "phone:locked" -> "Telefono col lucchetto (nero)"
        tag == "phone:off" -> "Telefono girato (schermo spento)"
        tag == "kde" -> "KDE Connect collegato"
        tag == "ai:busy" -> "AI locale al lavoro"
        tag == "ai:loaded" -> "AI locale in memoria"
        tag == "party" -> "Gioco di gruppo (Festa)"
        tag == REFERENCE_TAG -> "Desktop senza finestre"
        tag.startsWith("app:") -> appLabel(tag.removePrefix("app:"))
        else -> tag
    }

    /** CSV per l'esportazione (separatore ";" come vuole Excel in italiano). [time] formatta l'ora. */
    fun toCsv(rows: List<EnergyRow>, time: (Long) -> String, label: (String) -> String): String = buildString {
        appendLine("inizio;durata_s;mAh;in_carica;batteria_%;temperatura_C;cpu_app_ms;cpu_browser_ms;ricevuti_byte;inviati_byte;funzioni")
        for (r in rows.sortedBy { it.startMs }) {
            append(time(r.startMs)).append(';').append(r.durSec).append(';')
            append("%.3f".format(java.util.Locale.ITALY, r.usedUah / 1000.0)).append(';')
            append(if (r.charging) "sì" else "no").append(';').append(r.level).append(';')
            append("%.1f".format(java.util.Locale.ITALY, r.tempTenths / 10.0)).append(';')
            append(r.cpuAppMs).append(';').append(r.cpuWebMs).append(';').append(r.rxBytes).append(';').append(r.txBytes).append(';')
            r.tags.entries.sortedByDescending { it.value }.joinTo(this, ", ") { "${label(it.key).replace(';', ',')} ${it.value}s" }
            appendLine()
        }
    }
}
