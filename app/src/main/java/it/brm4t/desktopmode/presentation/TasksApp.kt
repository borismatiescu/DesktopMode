package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.shizuku.PhoneStatus
import it.brm4t.desktopmode.shizuku.RunningApps
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import it.brm4t.desktopmode.shizuku.ShizukuShell
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Muted = Color(0xFFB0B4BC)
private val Card = it.brm4t.desktopmode.ui.theme.Fdc.Surface

/** Schede dell'app Attività, come in Gestione attività di Windows (lì a lato, qui in alto). */
private val TABS = listOf("Processi", "Prestazioni", "Consumi")

/**
 * App "Attività" (punto 6 del piano Shizuku), in tre schede: Processi (finestre della plancia e,
 * con Shizuku, app Android in esecuzione con la chiusura forzata), Prestazioni (memoria, batteria,
 * temperature) e Consumi. Si adatta anche alla finestra stretta della plancia sul telefono in verticale.
 */
@Composable
fun TasksApp(window: InternalWindow, controller: PresentationController) {
    SideEffect { window.title = "Attività" }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var procs by remember { mutableStateOf<List<RunningApps.Proc>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val ready = ShizukuShell.ready
    // dumpsys meminfo è pesante (circa 3 s di lavoro): lo rileggiamo ogni 20 s, la memoria ogni 5 s.
    LaunchedEffect(ready) {
        var n = 0
        while (true) {
            if (n % 4 == 0) procs = if (ready) RunningApps.list() else null
            n++
            tick++
            delay(5_000)
        }
    }
    PhoneStatus.Poll()
    val memory = remember(tick) { RunningApps.systemMemory(context) }
    // RAM della nostra app (anche senza Shizuku): quella di dumpsys se c'è, altrimenti l'API pubblica.
    var ownKb by remember { mutableStateOf(0L) }
    LaunchedEffect(tick) {
        ownKb = procs?.firstOrNull { it.packageName == context.packageName }?.memoryKb
            ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { RunningApps.ownMemoryKb(context) }
    }

    // Scheda scelta: resta finché la finestra è aperta (la lettura dei dati continua in tutte).
    var tab by remember { mutableIntStateOf(0) }
    // Tasto Aggiorna di Processi e Prestazioni: rilegge subito invece di aspettare il giro (5-20 s).
    var refreshing by remember { mutableStateOf(false) }
    val refreshNow: () -> Unit = {
        if (!refreshing) scope.launch {
            refreshing = true
            if (tab == 0) {
                if (ready) procs = RunningApps.list()
            } else {
                runCatching { PhoneStatus.refresh(context, forceThermal = true) }
            }
            tick++
            refreshing = false
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(it.brm4t.desktopmode.ui.theme.Fdc.Bg)) {
        // Finestra stretta (telefono in verticale, finestra affiancata): margini e tabelle più compatti.
        val compact = maxWidth < 560.dp
        Column(Modifier.fillMaxSize()) {
            TabBar(tab, compact) { tab = it }
            // Ogni scheda ha il suo scorrimento: cambiando scheda si riparte dall'alto.
            key(tab) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(if (compact) 10.dp else 20.dp),
                    verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
                ) {
                    if (tab != 2) RefreshRow(refreshing, refreshNow)
                    when (tab) {
                        0 -> ProcessesTab(window, controller, procs, ready, ownKb) { pkg, name ->
                            scope.launch {
                                val done = RunningApps.forceStop(pkg)
                                message = if (done) "$name chiusa." else "Impossibile chiudere $name."
                                procs = RunningApps.list()
                            }
                        }
                        1 -> PerformanceTab(memory, ready)
                        else -> EnergyPanel(controller, compact)
                    }
                    if (tab == 0) message?.let { Text(it, color = Color(0xFFE6E8EC), fontSize = 12.sp) }
                }
            }
        }
    }
}

/** Riga in cima a Processi e Prestazioni con il tasto Aggiorna a destra. */
@Composable
private fun RefreshRow(busy: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        SmallButton(if (busy) "Aggiorno…" else "Aggiorna", onClick)
    }
}

/** Barra delle schede in alto: la scelta ha la sottolineatura nel colore d'accento. */
@Composable
private fun TabBar(selected: Int, compact: Boolean, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().background(Card)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = if (compact) 4.dp else 12.dp),
        ) {
            TABS.forEachIndexed { i, name ->
                val on = i == selected
                Column(
                    Modifier.clickable { onSelect(i) }.padding(horizontal = if (compact) 12.dp else 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        name,
                        color = if (on) Color.White else Muted,
                        fontSize = 13.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
                    )
                    Box(
                        Modifier.width(28.dp).height(3.dp).clip(RoundedCornerShape(2.dp))
                            .background(if (on) it.brm4t.desktopmode.ui.theme.Fdc.accent else Color.Transparent),
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF2E3138)))
    }
}

/** Scheda Prestazioni: memoria e stato del telefono (temperature, batteria). */
@Composable
private fun PerformanceTab(memory: RunningApps.Memory, ready: Boolean) {
        // Memoria del telefono.
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val used = (memory.totalMb - memory.availableMb).coerceAtLeast(0)
            Text("Memoria", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "In uso: ${"%.1f".format(used / 1024f)} GB di ${"%.1f".format(memory.totalMb / 1024f)} GB" +
                    if (memory.low) " — memoria quasi esaurita" else "",
                color = if (memory.low) Color(0xFFFF8A80) else Color(0xFFE6E8EC),
                fontSize = 13.sp,
            )
            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF2E3138))) {
                val f = if (memory.totalMb > 0) used.toFloat() / memory.totalMb else 0f
                Box(
                    Modifier.fillMaxWidth(f.coerceIn(0f, 1f)).height(8.dp)
                        .background(if (f > 0.85f) Color(0xFFFF8A80) else it.brm4t.desktopmode.ui.theme.Fdc.accentFill),
                )
            }
        }

        // Stato del telefono (punto 10): temperature e consumi.
        Section("Telefono") {
            val s = PhoneStatus.snapshot
            val temps = buildList {
                s.skinTemp?.let { add("Scocca ${it.roundToInt()} °C") }
                s.batteryTemp?.let { add("Batteria ${it.roundToInt()} °C") }
                s.cpuTemp?.let { add("CPU ${it.roundToInt()} °C") }
                s.gpuTemp?.let { add("GPU ${it.roundToInt()} °C") }
            }
            if (temps.isNotEmpty()) Text(temps.joinToString("  ·  "), color = Color(0xFFE6E8EC), fontSize = 13.sp)
            // Batteria: lo stato viene da Android (il segno della corrente cambia da telefono a telefono).
            val head = buildList {
                s.level?.let { add("$it%") }
                add(s.statusLabel)
            }
            Text(head.joinToString("  ·  "), color = Color(0xFFE6E8EC), fontSize = 13.sp)
            val power = buildList {
                s.powerW?.let { w ->
                    add((if (s.isCharging) "Si carica a " else "Usa ") + "%.1f W".format(w))
                }
                s.currentMa?.let { add("${kotlin.math.abs(it)} mA") }
                s.voltageMv?.let { add("%.2f V".format(it / 1000f)) }
            }
            if (power.isNotEmpty()) Text(power.joinToString("  ·  "), color = Color(0xFFE6E8EC), fontSize = 13.sp)
            fun duration(ms: Long): String {
                val min = ms / 60_000
                return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
            }
            val more = buildList {
                if (s.isCharging) s.chargerMaxW?.let { add("Caricatore fino a %.0f W".format(it)) }
                if (s.isCharging) s.toFullMs?.let { add("Piena tra ${duration(it)}") }
                s.toEmptyMs?.let { add("Autonomia circa ${duration(it)}") }
                s.chargeMah?.let { add("$it mAh rimasti") }
            }
            if (more.isNotEmpty()) Text(more.joinToString("  ·  "), color = Muted, fontSize = 12.sp)
            val health = buildList {
                s.healthLabel?.let { add("Salute $it") }
                s.cycles?.let { add("$it cicli di carica") }
            }
            if (health.isNotEmpty()) Text(health.joinToString("  ·  "), color = Muted, fontSize = 12.sp)
            Text(
                "Stato termico: ${s.thermalLabel}",
                color = if (s.thermalStatus >= android.os.PowerManager.THERMAL_STATUS_MODERATE) Color(0xFFFFB74D) else Muted,
                fontSize = 12.sp,
            )
            if (!ready) Text("Con Shizuku anche le temperature di scocca, CPU e GPU.", color = Muted, fontSize = 11.sp)
        }
}

/**
 * Scheda Processi: finestre della plancia e app Android in esecuzione.
 * [onForceStop] riceve (pacchetto, nome) dell'app da chiudere.
 */
@Composable
private fun ProcessesTab(
    window: InternalWindow,
    controller: PresentationController,
    procs: List<RunningApps.Proc>?,
    ready: Boolean,
    ownKb: Long,
    onForceStop: (String, String) -> Unit,
) {
        val context = LocalContext.current
        // Finestre della plancia (sempre disponibili).
        Section("Finestre aperte sulla plancia") {
            val open = controller.windows.filter { it !== window }
            if (open.isEmpty()) Text("Nessun'altra finestra aperta.", color = Muted, fontSize = 12.sp)
            open.forEach { w ->
                val app = controller.taskbarApps.firstOrNull { it.packageName == INTERNAL_PREFIX + w.appId }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    app?.let { Image(it.icon, contentDescription = null, modifier = Modifier.size(22.dp)) }
                    Text(
                        w.title.ifBlank { app?.label ?: w.appId } + if (w.minimized) " (ridotta)" else "",
                        color = Color(0xFFE6E8EC),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    SmallButton("Mostra") { controller.focus(w) }
                    SmallButton("Chiudi") { controller.close(w) }
                }
            }
        }

        // App Android in esecuzione (Shizuku).
        Section("App Android in esecuzione") {
            val list = procs
            // Prima la nostra app: si vede quanta RAM usa, ma non si può chiudere da qui.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val icon = remember {
                    runCatching {
                        context.packageManager.getApplicationIcon(context.packageName)
                            .toBitmap(48, 48).asImageBitmap()
                    }.getOrNull()
                }
                icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(22.dp)) }
                Text(
                    "Forced Desktop Caster (questa app)",
                    color = Color(0xFFE6E8EC),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(if (ownKb > 0) "${ownKb / 1024} MB" else "…", color = Muted, fontSize = 12.sp)
            }
            if (!ready) {
                Text(
                    "App in esecuzione: richiede Shizuku",
                    color = Muted,
                    fontSize = 12.sp,
                )
            } else if (list == null) {
                Text("Lettura in corso…", color = Muted, fontSize = 12.sp)
            } else {
                // Solo app con icona (quelle che si aprono dal menu); niente servizi di sistema.
                val apps = DesktopSession.apps.associateBy { it.packageName }
                val shown = list.filter { it.packageName in apps && it.packageName != context.packageName }
                if (shown.isEmpty()) Text("Nessuna app aperta.", color = Muted, fontSize = 12.sp)
                shown.forEach { p ->
                    val app = apps[p.packageName]
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        app?.let { Image(it.icon, contentDescription = null, modifier = Modifier.size(22.dp)) }
                        Text(
                            app?.label ?: p.packageName,
                            color = Color(0xFFE6E8EC),
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("${p.memoryKb / 1024} MB", color = Muted, fontSize = 12.sp)
                        SmallButton("Chiudi") { onForceStop(p.packageName, app?.label ?: p.packageName) }
                    }
                }
            }
        }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun SmallButton(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = Color.White,
        fontSize = 12.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF2E3138))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
