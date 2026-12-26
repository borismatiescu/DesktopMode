package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.desktop.EnergyRecorder
import it.brm4t.desktopmode.desktop.EnergyRow
import it.brm4t.desktopmode.desktop.EnergyStats
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val EMuted = Color(0xFFB0B4BC)
private val EText = Color(0xFFE6E8EC)
private val ECard = it.brm4t.desktopmode.ui.theme.Fdc.Surface

/** Periodi della schermata: oggi, ieri, ultimi 7 e 30 giorni. */
private val PERIODS = listOf("Oggi", "Ieri", "7 giorni", "30 giorni")

/** Etichette tecniche, utili nei conti ma non nella descrizione di una sessione. */
private val QUIET_TAGS = setOf("phone", "phone:locked", "phone:off", "ai:loaded", "monitor2")

private fun startOfDay(daysAgo: Int): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    add(Calendar.DAY_OF_YEAR, -daysAgo)
}.timeInMillis

private fun span(sec: Double): String {
    val min = (sec / 60).roundToInt()
    return when {
        min < 1 -> "${sec.roundToInt()} s"
        min < 60 -> "$min min"
        else -> "${min / 60} h ${min % 60} min"
    }
}

/** Percentuale di batteria con due decimali ("3,47%"). */
private fun pct(value: Double): String = String.format(Locale.ITALY, "%.2f%%", value)

private fun cpu(ms: Double): String = if (ms < 60_000) "${(ms / 1000).roundToInt()} s" else "%.1f min".format(ms / 60_000)

/**
 * Sezione "Consumi" dell'app Attività: interruttore, totali del periodo, consumo per funzione,
 * costo aggiuntivo stimato, sessioni recenti, esporta/cancella. Dati da [EnergyRecorder].
 * [compact] = finestra stretta (telefono in verticale): pulsanti a capo e tabella con meno colonne.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EnergyPanel(controller: PresentationController, compact: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { DesktopSession.loadEnergyLog() }
    val on = DesktopSession.energyLog
    var rows by remember { mutableStateOf<List<EnergyRow>?>(null) }
    var period by remember { mutableIntStateOf(0) }
    var allSessions by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val revision = EnergyRecorder.revision
    var updatedAt by remember { mutableStateOf(0L) }
    /** Capacità della batteria (mAh): 0 = non si sa, si mostrano solo i mAh. */
    var capacity by remember { mutableStateOf(0.0) }
    LaunchedEffect(revision, on) {
        capacity = EnergyRecorder.batteryCapacityMah(context)
        rows = EnergyRecorder.load(context)
        updatedAt = System.currentTimeMillis()
    }
    val label: (String) -> String = { EnergyStats.label(it, controller::appLabel) }
    // Batteria usata in % (con i mAh accanto) e consumo in % all'ora; senza capacità solo mAh e mA.
    val used: (Double) -> String = { mah ->
        if (capacity > 0) "${pct(mah / capacity * 100)} (${mah.roundToInt()} mAh)" else "${mah.roundToInt()} mAh"
    }
    val perHour: (Double) -> String = { ma ->
        if (capacity > 0) "${pct(ma / capacity * 100)}/ora (${ma.roundToInt()} mA)" else "${ma.roundToInt()} mA"
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ECard).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val updated: @Composable () -> Unit = {
            if (on && updatedAt > 0) {
                Text(
                    "aggiornato alle " + SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(Date(updatedAt)),
                    color = EMuted, fontSize = 11.sp, modifier = Modifier.padding(end = 8.dp),
                )
            }
        }
        val chips: @Composable () -> Unit = {
            // Dati fino a adesso (altrimenti arrivano ogni 5 minuti).
            if (on) EnergyChip("Aggiorna", selected = false) { EnergyRecorder.refreshNow() }
            EnergyChip(if (on) "Registrazione accesa" else "Registrazione spenta", selected = on) {
                EnergyRecorder.setEnabled(!on)
            }
        }
        if (compact) {
            // Stretta: titolo e ora sopra, pulsanti sotto (in riga non ci stanno).
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Consumi", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                updated()
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { chips() }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Consumi", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                updated()
                chips()
            }
        }
        if (!on) {
            Text(
                "Accesa, ogni minuto l'app annota quanto scende la batteria e cosa è attivo (monitor e tipo di " +
                    "collegamento, app in primo piano, desktop nel browser, KDE, AI). Pesa pochissimo e i dati " +
                    "restano sul telefono per ${EnergyRecorder.KEEP_DAYS} giorni.",
                color = EMuted, fontSize = 12.sp,
            )
        }
        val all = rows
        if (all == null) {
            Text("Lettura…", color = EMuted, fontSize = 12.sp)
            return@Column
        }
        if (all.isEmpty()) {
            if (on) Text("Ancora nessun dato: si comincia a vedere qualcosa dopo pochi minuti d'uso.", color = EMuted, fontSize = 12.sp)
            return@Column
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PERIODS.forEachIndexed { i, name -> EnergyChip(name, selected = period == i) { period = i } }
        }
        val inPeriod = remember(all, period) {
            val (from, to) = when (period) {
                0 -> startOfDay(0) to Long.MAX_VALUE
                1 -> startOfDay(1) to startOfDay(0)
                2 -> startOfDay(6) to Long.MAX_VALUE
                else -> startOfDay(29) to Long.MAX_VALUE
            }
            all.filter { it.startMs in from until to }
        }
        val summary = remember(inPeriod) { EnergyStats.summarize(inPeriod) }
        if (inPeriod.isEmpty()) {
            Text("Nessun dato in questo periodo.", color = EMuted, fontSize = 12.sp)
        } else {
            val head = buildList {
                add("Registrato ${span(summary.seconds.toDouble())}")
                if (summary.batterySeconds < summary.seconds) add("a batteria ${span(summary.batterySeconds.toDouble())}")
            }
            Text(head.joinToString("  ·  "), color = EText, fontSize = 13.sp)
            val power = buildList {
                if (summary.batterySeconds >= 60) add("batteria usata ${used(summary.usedMah)}")
                summary.avgMilliAmps?.let { add("media ${perHour(it)}") }
                summary.maxTempTenths?.takeIf { it > 0 }?.let { add("batteria fino a ${it / 10} °C") }
            }
            if (power.isNotEmpty()) Text(power.joinToString("  ·  "), color = EText, fontSize = 13.sp)
            Text(
                "CPU: app ${cpu(summary.cpuAppMs.toDouble())}, browser ${cpu(summary.cpuWebMs.toDouble())}  ·  " +
                    "rete ${(summary.rxBytes + summary.txBytes) / 1_048_576} MB",
                color = EMuted, fontSize = 12.sp,
            )

            // Per funzione.
            Text("Per funzione", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            val pcts = capacity > 0
            EnergyTableRow("Funzione", "Tempo", if (pcts) "% usata" else "mAh", if (pcts) "% all'ora" else "–", "mA medi", "CPU", header = true, compact = compact)
            summary.tags.take(15).forEach { t ->
                val ok = t.batterySeconds >= 60
                EnergyTableRow(
                    label(t.tag),
                    span(t.seconds),
                    when {
                        !ok -> "–"
                        pcts -> pct(t.usedMah / capacity * 100)
                        else -> t.usedMah.roundToInt().toString()
                    },
                    t.avgMilliAmps?.takeIf { pcts }?.let { pct(it / capacity * 100) } ?: "–",
                    t.avgMilliAmps?.roundToInt()?.toString() ?: "–",
                    cpu(t.cpuMs),
                    compact = compact,
                )
            }
            if (pcts) {
                Text(
                    "Percentuali su una batteria di circa ${capacity.roundToInt()} mAh (stimata dal telefono). " +
                        // In finestra stretta la colonna "% all'ora" (e la CPU) non c'è: la si vede allargandola.
                        if (compact) "Allargando la finestra compaiono anche % all'ora e CPU."
                        else "\"% all'ora\" = quanto scenderebbe la batteria in un'ora con quella funzione attiva.",
                    color = EMuted, fontSize = 11.sp,
                )
            }
            Text(
                "I consumi sono del telefono intero mentre la funzione era attiva, e contano solo i minuti a " +
                    "batteria: in carica (es. hub alimentato) il consumo non si può misurare. Le funzioni attive " +
                    "insieme si dividono lo stesso minuto, quindi i totali non si sommano.",
                color = EMuted, fontSize = 11.sp,
            )
        }

        // Costo aggiuntivo: su tutti i dati, più ce ne sono più è affidabile.
        val extra = remember(all) { EnergyStats.extraCosts(all) }
        Text("Quanto aggiunge ogni funzione (stima)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        if (extra.isEmpty()) {
            Text(
                "Servono almeno ${EnergyStats.MIN_MINUTES_FOR_EXTRA.roundToInt()} minuti a batteria con e senza la " +
                    "funzione: la stima compare da sola dopo qualche giorno d'uso.",
                color = EMuted, fontSize = 12.sp,
            )
        } else {
            extra.entries.sortedByDescending { it.value }.forEach { (tag, ma) ->
                Row {
                    Text(label(tag), color = EText, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text((if (ma >= 0) "+" else "−") + perHour(kotlin.math.abs(ma)), color = EText, fontSize = 12.sp)
                }
            }
            Text(
                "Confronta i minuti a batteria con e senza ogni funzione, a parità delle altre (ultimi " +
                    "${EnergyRecorder.KEEP_DAYS} giorni). Le app sono confrontate con il desktop senza finestre.",
                color = EMuted, fontSize = 11.sp,
            )
        }

        // Sessioni recenti.
        val sessions = remember(all) { EnergyStats.sessions(all).takeLast(30).reversed() }
        Text("Sessioni recenti", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        val day = remember { SimpleDateFormat("dd/MM HH:mm", Locale.ITALY) }
        val hour = remember { SimpleDateFormat("HH:mm", Locale.ITALY) }
        (if (allSessions) sessions else sessions.take(6)).forEach { s ->
            val sum = remember(s) { EnergyStats.summarize(s) }
            val what = sum.tags.asSequence().filter { it.tag !in QUIET_TAGS }.sortedByDescending { it.seconds }
                .take(3).joinToString(", ") { label(it.tag) }.ifEmpty { "Telefono" }
            val use = when {
                sum.avgMilliAmps != null -> "${used(sum.usedMah)}, ${perHour(sum.avgMilliAmps!!)}"
                else -> "in carica"
            }
            val temp = sum.maxTempTenths?.takeIf { it > 0 }?.let { "  ·  max ${it / 10} °C" }.orEmpty()
            Column {
                Text(
                    "${day.format(Date(s.first().startMs))}–${hour.format(Date(s.last().endMs))}  ·  ${span(sum.seconds.toDouble())}  ·  $use$temp",
                    color = EText, fontSize = 12.sp,
                )
                Text(what, color = EMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (sessions.size > 6) {
            EnergyChip(if (allSessions) "Mostra meno" else "Mostra tutte (${sessions.size})", selected = false) { allSessions = !allSessions }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(top = 4.dp),
        ) {
            EnergyChip("Esporta CSV", selected = false) {
                scope.launch {
                    message = EnergyRecorder.exportCsv(context, label).fold(
                        { "Salvato in Download: $it" },
                        { "Esportazione non riuscita: ${it.message}" },
                    )
                }
            }
            EnergyChip(if (confirmClear) "Conferma: cancella tutto" else "Cancella dati", selected = confirmClear) {
                if (!confirmClear) {
                    confirmClear = true
                } else {
                    confirmClear = false
                    scope.launch {
                        EnergyRecorder.clear(context)
                        message = "Dati dei consumi cancellati."
                    }
                }
            }
        }
        message?.let { Text(it, color = EText, fontSize = 12.sp) }
    }
}

/** Riga della tabella "Per funzione"; [compact] tiene solo nome, tempo, % usata e mA (ci stanno in 360 dp). */
@Composable
private fun EnergyTableRow(
    name: String, time: String, used: String, hour: String, ma: String, cpu: String,
    header: Boolean = false, compact: Boolean = false,
) {
    val color = if (header) EMuted else EText
    val size = if (header) 11.sp else 12.sp
    if (compact) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = color, fontSize = size, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(time, color = color, fontSize = size, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(72.dp))
            Text(used, color = color, fontSize = size, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(60.dp))
            Text(ma, color = color, fontSize = size, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(56.dp))
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = color, fontSize = size, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(time, color = color, fontSize = size, textAlign = TextAlign.End, modifier = Modifier.width(84.dp))
        Text(used, color = color, fontSize = size, textAlign = TextAlign.End, modifier = Modifier.width(70.dp))
        Text(hour, color = color, fontSize = size, textAlign = TextAlign.End, modifier = Modifier.width(76.dp))
        Text(ma, color = color, fontSize = size, textAlign = TextAlign.End, modifier = Modifier.width(64.dp))
        Text(cpu, color = color, fontSize = size, textAlign = TextAlign.End, modifier = Modifier.width(64.dp))
    }
}

@Composable
private fun EnergyChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = Color.White,
        fontSize = 12.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) it.brm4t.desktopmode.ui.theme.Fdc.accentFill else Color(0xFF2E3138))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
