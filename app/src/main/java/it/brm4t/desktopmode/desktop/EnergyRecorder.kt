package it.brm4t.desktopmode.desktop

import android.app.Activity
import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.health.ProcessHealthStats
import android.os.health.SystemHealthManager
import android.os.health.UidHealthStats
import android.provider.MediaStore
import android.util.Log
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import it.brm4t.desktopmode.presentation.PresentationController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Registra i consumi per funzione (app Attività → Consumi), solo con l'interruttore acceso.
 *
 * Pensato per non pesare: niente wakelock, allarmi o servizi. Ogni [TICK_MS] guarda in memoria quali
 * funzioni sono attive (monitor e tipo di collegamento, app in primo piano, desktop nel browser, KDE, AI…);
 * ogni minuto legge il contatore di carica della batteria (una sola chiamata: sul telefono di prova
 * CURRENT_NOW costa 3–10 ms ed è molto ballerina, il contatore invece è preciso a 1 mAh), la CPU dei nostri
 * processi e i byte di rete, e scrive una riga ([EnergyRow]). Le righe vanno su file ogni 5 minuti.
 * Quando l'app non è in uso (né monitor né app aperta sul telefono) non registra nulla.
 */
object EnergyRecorder {
    private const val TAG = "EnergyRecorder"
    private const val TICK_MS = 10_000L
    private const val MINUTE_MS = 60_000L
    /** Due giri saltati = il telefono si è addormentato: il minuto in corso non vale. */
    private const val MAX_GAP_MS = 3 * TICK_MS
    private const val FLUSH_ROWS = 5
    /** Con "Aggiorna" il minuto in corso si chiude solo se è lungo almeno tanto (righe troppo corte = rumore). */
    private const val MIN_REFRESH_SEC = 15
    const val KEEP_DAYS = 30
    private const val DIR = "energy"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var app: Context? = null
    private var job: Job? = null

    /** Activity nostre in primo piano sul telefono. */
    private var resumed = 0

    /** Cambia quando ci sono righe nuove sul file: la schermata Consumi si rilegge. */
    var revision by mutableIntStateOf(0)
        private set

    // --- Minuto in corso ---
    private var base: Counters? = null
    private var minuteStartWall = 0L
    private var minuteStartElapsed = 0L
    private var lastTick = 0L
    private val tagSec = HashMap<String, Int>()
    /** Righe non ancora scritte (le tocca solo il thread principale). */
    private val pending = mutableListOf<EnergyRow>()

    /** Da MainActivity.onCreate: avvia (o no) secondo l'interruttore. Si può chiamare più volte. */
    fun start(context: Context) {
        if (app == null) {
            val a = context.applicationContext as Application
            app = a
            a.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) { resumed++ }
                override fun onActivityPaused(activity: Activity) { resumed = (resumed - 1).coerceAtLeast(0) }
                // L'app esce dal primo piano: quello che c'è va su file (il processo potrebbe essere chiuso).
                override fun onActivityStopped(activity: Activity) = flush()
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            })
            // Chiamata da onCreate: la onResume di MainActivity arriva subito dopo e viene contata.
        }
        sync()
    }

    /** Interruttore della schermata Consumi. */
    fun setEnabled(on: Boolean) {
        DesktopSession.saveEnergyLog(on)
        sync()
    }

    private fun sync() {
        val on = DesktopSession.loadEnergyLog()
        if (on && job == null) {
            job = scope.launch { loop() }
        } else if (!on && job != null) {
            job?.cancel()
            job = null
            resetMinute()
            flush()
        }
    }

    private suspend fun loop() {
        val ctx = app ?: return
        withContext(Dispatchers.IO) { cleanup(ctx) }
        lastTick = SystemClock.elapsedRealtime()
        while (true) {
            delay(TICK_MS)
            tick(ctx)
        }
    }

    private suspend fun tick(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        val gap = now - lastTick
        lastTick = now
        val tags = if (inUse(ctx)) currentTags(ctx) else null
        if (tags == null || gap > MAX_GAP_MS) {
            // Fermi, o il telefono ha dormito: il minuto a metà non si sa a chi dare.
            resetMinute()
            if (tags == null) return
        }
        if (base == null) {
            base = withContext(Dispatchers.IO) { readCounters(ctx) }
            minuteStartWall = System.currentTimeMillis()
            minuteStartElapsed = now
            return
        }
        // Il tratto dall'ultimo giro va alle funzioni attive adesso (si sbaglia al massimo di 10 s).
        val sec = (gap / 1000).toInt()
        tags.forEach { tagSec[it] = (tagSec[it] ?: 0) + sec }
        if (now - minuteStartElapsed >= MINUTE_MS) closeMinute(ctx, now)
    }

    private suspend fun closeMinute(ctx: Context, now: Long) {
        val b = base ?: return
        val c = withContext(Dispatchers.IO) { readCounters(ctx) }
        val dur = ((now - minuteStartElapsed) / 1000).toInt()
        val row = EnergyRow(
            startMs = minuteStartWall,
            durSec = dur,
            usedUah = if (b.chargeUah > 0 && c.chargeUah > 0) b.chargeUah - c.chargeUah else 0,
            // Senza contatore il consumo non si sa: la riga vale come "in carica" (conta solo il tempo).
            charging = b.charging || c.charging || b.chargeUah <= 0 || c.chargeUah <= 0,
            level = c.level,
            tempTenths = c.tempTenths,
            cpuAppMs = (c.cpuAppMs - b.cpuAppMs).coerceAtLeast(0),
            cpuWebMs = c.web.entries.sumOf { (name, ms) ->
                // Un processo di Gecko ripartito ricomincia da zero.
                val d = ms - (b.web[name] ?: 0)
                if (d < 0) ms else d
            },
            rxBytes = (c.rx - b.rx).coerceAtLeast(0),
            txBytes = (c.tx - b.tx).coerceAtLeast(0),
            tags = tagSec.mapValues { it.value.coerceAtMost(dur) },
        )
        pending += row
        base = c
        minuteStartWall = System.currentTimeMillis()
        minuteStartElapsed = now
        tagSec.clear()
        if (pending.size >= FLUSH_ROWS) flush()
    }

    private fun resetMinute() {
        base = null
        tagSec.clear()
    }

    /**
     * Tasto "Aggiorna" dei Consumi: chiude subito il minuto in corso (se è lungo almeno [MIN_REFRESH_SEC])
     * così la schermata mostra i dati fino a adesso, e la fa rileggere. Il minuto successivo riparte dallo
     * stesso contatore, quindi nessun mAh va perso o contato due volte.
     */
    fun refreshNow() {
        val ctx = app ?: return
        scope.launch {
            if (job != null && base != null) {
                val now = SystemClock.elapsedRealtime()
                val gap = now - lastTick
                val tags = if (gap <= MAX_GAP_MS && inUse(ctx)) currentTags(ctx) else null
                if (tags != null) {
                    lastTick = now
                    val sec = (gap / 1000).toInt()
                    tags.forEach { tagSec[it] = (tagSec[it] ?: 0) + sec }
                    if (now - minuteStartElapsed >= MIN_REFRESH_SEC * 1000L) closeMinute(ctx, now)
                }
            }
            revision++
        }
    }

    /**
     * Capacità della batteria in mAh, per mostrare i consumi in percentuale: contatore di carica diviso il
     * livello. Il livello è intero, quindi la stima si salva solo sopra il 50% (errore sotto il 2%); più in
     * basso si usa l'ultima salvata. 0 = non si sa.
     */
    suspend fun batteryCapacityMah(context: Context): Double = withContext(Dispatchers.IO) {
        val c = readBattery(context.applicationContext)
        if (c.first > 0 && c.second >= 50) {
            val mah = c.first / 1000.0 / (c.second / 100.0)
            DesktopSession.saveBatteryCapacityMah(mah.toFloat())
            mah
        } else {
            DesktopSession.loadBatteryCapacityMah().toDouble()
        }
    }

    /** Contatore di carica (µAh) e livello (%) adesso. */
    private fun readBattery(ctx: Context): Pair<Long, Int> {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val sticky = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return normalizeCharge(bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: 0) to levelOf(sticky)
    }

    // µAh; alcuni telefoni danno mAh (stessa regola di PhoneStatus).
    private fun normalizeCharge(raw: Int): Long = when {
        raw <= 0 -> 0L
        raw > 100_000 -> raw.toLong()
        else -> raw * 1000L
    }

    private fun levelOf(sticky: Intent?): Int = sticky?.let {
        val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val s = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100).takeIf { v -> v > 0 } ?: 100
        if (l >= 0) l * 100 / s else -1
    } ?: -1

    // ------------------------------------------------------------------ Cosa è attivo

    private fun controller(): PresentationController? = DesktopSession.presentationHost as? PresentationController

    /** L'app è in uso: un monitor (o l'auto, o il browser web) oppure una nostra schermata accesa sul telefono. */
    private fun inUse(ctx: Context): Boolean {
        val pc = controller()
        return pc?.screens?.isNotEmpty() == true || it.brm4t.desktopmode.car.CarDisplay.active ||
            it.brm4t.desktopmode.web.WebShare.active || partyActive() ||
            (resumed > 0 && phoneScreenOn(ctx))
    }

    private fun partyActive() = it.brm4t.desktopmode.web.Party.active || it.brm4t.desktopmode.festa.PhoneParty.active

    private fun phoneScreenOn(ctx: Context) = ctx.getSystemService(PowerManager::class.java)?.isInteractive == true

    private fun currentTags(ctx: Context): Set<String> {
        val tags = HashSet<String>()
        val pc = controller()
        val dm = ctx.getSystemService(DisplayManager::class.java)
        val screens = pc?.screens?.toList().orEmpty()
        screens.forEach { s -> dm?.getDisplay(s.displayId)?.let { d -> castTag(d)?.let(tags::add) } }
        if (screens.size >= 2) tags += "monitor2"
        val web = it.brm4t.desktopmode.web.WebShare.active
        if (web) tags += "web"
        if (pc != null) {
            // App in primo piano su ogni monitor (con due monitor contano tutte e due); senza monitor
            // solo se la plancia si vede da qualche parte (browser web o plancia sul telefono).
            val keys: List<String?> = screens.map { it.key }.ifEmpty { if (web || resumed > 0) listOf(null) else emptyList() }
            keys.forEach { k ->
                tags += "app:" + EnergyRow.cleanTag(pc.topWindowOn(k)?.appId ?: "desktop")
            }
        }
        if (resumed > 0 && phoneScreenOn(ctx)) {
            // Tre casi separati, per sapere quanto costa davvero il lucchetto: pannello spento dal
            // sensore di prossimità (telefono girato: il sistema resta sveglio ma lo schermo è OFF),
            // lucchetto nero, schermo normale.
            val panelOff = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_OFF
            tags += when {
                PhoneScreenLock.locked && panelOff -> "phone:off"
                PhoneScreenLock.locked -> "phone:locked"
                else -> "phone"
            }
        }
        if (it.brm4t.desktopmode.kde.KdeConnect.connected != null) tags += "kde"
        val ai = it.brm4t.desktopmode.ai.AiEngine
        if (ai.busy) tags += "ai:busy" else if (ai.loaded) tags += "ai:loaded"
        if (partyActive()) tags += "party"
        return tags
    }

    /** Tipo di collegamento del monitor: dall'uniqueId ("local:" cavo, "wifi:" Miracast), se no dal tipo. */
    private fun castTag(d: Display): String? {
        if (it.brm4t.desktopmode.car.CarDisplay.isCarDisplay(d)) return "cast:auto"
        if (CastViewport.isGoogleCast(d)) return "cast:googlecast"
        val id = ScreenLayout.uniqueId(d).orEmpty()
        // Display.toString contiene "type EXTERNAL / WIFI / VIRTUAL" (API nascosta: solo come ripiego).
        val desc = runCatching { d.toString() }.getOrDefault("")
        return when {
            id.startsWith("wifi:") || "type WIFI" in desc -> "cast:miracast"
            id.startsWith("local:") || "type EXTERNAL" in desc -> "cast:cavo"
            // Schermi virtuali nostri (desktop nel browser): c'è già l'etichetta "web".
            id.startsWith("virtual:") || "type VIRTUAL" in desc -> if (it.brm4t.desktopmode.web.WebShare.active) null else "cast:altro"
            else -> "cast:altro"
        }
    }

    // ------------------------------------------------------------------ Contatori

    private class Counters(
        val chargeUah: Long,
        val charging: Boolean,
        val level: Int,
        val tempTenths: Int,
        val cpuAppMs: Long,
        /** CPU (user + system) dei processi di GeckoView per nome. */
        val web: Map<String, Long>,
        val rx: Long,
        val tx: Long,
    )

    private fun readCounters(ctx: Context): Counters {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val charge = normalizeCharge(bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: 0)
        val sticky = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val level = levelOf(sticky)
        val uid = Process.myUid()
        return Counters(
            chargeUah = charge,
            charging = plugged != 0 || status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL,
            level = level,
            tempTenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1,
            // Il processo principale si legge esatto e gratis; quelli di Gecko (isolati, invisibili in /proc)
            // solo dalle statistiche del sistema.
            cpuAppMs = Process.getElapsedCpuTime(),
            web = geckoCpu(ctx),
            rx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0),
            tx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0),
        )
    }

    /** Processi `<pacchetto>:qualcosa` di GeckoView (schede, gpu, media, utility). */
    private fun geckoCpu(ctx: Context): Map<String, Long> = runCatching {
        val shm = ctx.getSystemService(SystemHealthManager::class.java) ?: return emptyMap()
        val s = shm.takeMyUidSnapshot()
        if (!s.hasStats(UidHealthStats.STATS_PROCESSES)) return emptyMap()
        val main = ctx.packageName
        s.getStats(UidHealthStats.STATS_PROCESSES)
            .filterKeys { it != main && it != "$main:restart" }
            .mapValues { (_, p) ->
                fun m(k: Int) = if (p.hasMeasurement(k)) p.getMeasurement(k) else 0L
                m(ProcessHealthStats.MEASUREMENT_USER_TIME_MS) + m(ProcessHealthStats.MEASUREMENT_SYSTEM_TIME_MS)
            }
    }.getOrElse { emptyMap() }

    // ------------------------------------------------------------------ File

    private fun dir(ctx: Context) = File(ctx.filesDir, DIR)

    private fun dayName(ms: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(ms)) + ".csv"

    /** Scrive le righe in sospeso (un file per giorno, in coda). */
    private fun flush() {
        val ctx = app ?: return
        if (pending.isEmpty()) return
        val rows = pending.toList()
        pending.clear()
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val d = dir(ctx).apply { mkdirs() }
                    rows.groupBy { dayName(it.startMs) }.forEach { (name, list) ->
                        File(d, name).appendText(list.joinToString("") { it.encode() + "\n" })
                    }
                }.onFailure { Log.w(TAG, "Scrittura non riuscita", it) }
            }
            revision++
        }
    }

    /** Toglie i giorni più vecchi di [KEEP_DAYS]. */
    private fun cleanup(ctx: Context) {
        val oldest = dayName(System.currentTimeMillis() - KEEP_DAYS * 24L * 3600_000L)
        dir(ctx).listFiles()?.filter { it.name < oldest }?.forEach { it.delete() }
    }

    /** Tutte le righe salvate (ultimi [KEEP_DAYS] giorni) più quelle ancora in memoria. */
    internal suspend fun load(context: Context): List<EnergyRow> {
        val inMemory = withContext(Dispatchers.Main) { pending.toList() }
        return withContext(Dispatchers.IO) {
            val saved = dir(context.applicationContext).listFiles()?.sortedBy { it.name }?.flatMap { f ->
                runCatching { f.readLines().mapNotNull(EnergyRow::decode) }.getOrDefault(emptyList())
            }.orEmpty()
            (saved + inMemory).sortedBy { it.startMs }
        }
    }

    /** Cancella tutto (anche il minuto in corso). */
    suspend fun clear(context: Context) {
        withContext(Dispatchers.Main) {
            pending.clear()
            resetMinute()
        }
        withContext(Dispatchers.IO) { dir(context.applicationContext).deleteRecursively() }
        revision++
    }

    /** Esporta tutte le righe in Download come CSV (MediaStore: nessun permesso). Ritorna il nome del file. */
    suspend fun exportCsv(context: Context, label: (String) -> String): Result<String> {
        val rows = load(context)
        return withContext(Dispatchers.IO) {
            runCatching {
                if (rows.isEmpty()) error("Nessun dato da esportare")
                val time = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.ITALY)
                val csv = EnergyStats.toCsv(rows, { time.format(Date(it)) }, label)
                val name = "consumi-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date()) + ".csv"
                val resolver = context.applicationContext.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("File non creato in Download")
                try {
                    // BOM: così Excel apre bene le lettere accentate.
                    resolver.openOutputStream(uri)?.use {
                        it.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                        it.write(csv.toByteArray())
                    } ?: error("File non scrivibile")
                    resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                } catch (e: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
                name
            }.onFailure { Log.w(TAG, "Esportazione non riuscita", it) }
        }
    }
}
