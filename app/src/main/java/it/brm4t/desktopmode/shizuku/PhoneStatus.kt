package it.brm4t.desktopmode.shizuku

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Stato del telefono per taskbar e app Schermi (punto 10 del piano).
 * - Sempre: batteria, temperatura batteria, corrente/consumo, stato termico di Android.
 * - Con Shizuku: temperatura della scocca (skin), CPU e GPU lette da `dumpsys thermalservice`.
 */
object PhoneStatus {

    data class Snapshot(
        val batteryTemp: Float? = null,
        /** Corrente in mA: positiva = in carica, negativa = in scarica. */
        val currentMa: Int? = null,
        val voltageMv: Int? = null,
        /** PowerManager.THERMAL_STATUS_* (0 = nessun problema). */
        val thermalStatus: Int = 0,
        val skinTemp: Float? = null,
        val cpuTemp: Float? = null,
        val gpuTemp: Float? = null,
        /** Livello in %. */
        val level: Int? = null,
        /** BatteryManager.BATTERY_STATUS_* (in carica, in scarica, carica completa…). */
        val status: Int = BatteryManager.BATTERY_STATUS_UNKNOWN,
        /** BatteryManager.BATTERY_PLUGGED_* (0 = a batteria). */
        val plugged: Int = 0,
        /** BatteryManager.BATTERY_HEALTH_*. */
        val health: Int = BatteryManager.BATTERY_HEALTH_UNKNOWN,
        /** Cicli di carica (Android 14+, se il telefono lo dice). */
        val cycles: Int? = null,
        /** Carica rimasta in mAh. */
        val chargeMah: Int? = null,
        /** Tempo stimato alla carica completa (ms), solo in carica. */
        val toFullMs: Long? = null,
        /** Potenza massima dichiarata dal caricatore (W), se il telefono la espone. */
        val chargerMaxW: Float? = null,
    ) {
        /** Collegato a un caricatore. */
        val isPlugged: Boolean get() = plugged != 0

        /** In carica davvero (collegato e non ancora pieno). */
        val isCharging: Boolean
            get() = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                (isPlugged && status != BatteryManager.BATTERY_STATUS_FULL && status != BatteryManager.BATTERY_STATUS_NOT_CHARGING)

        val pluggedLabel: String?
            get() = when (plugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> "caricatore"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
                BatteryManager.BATTERY_PLUGGED_DOCK -> "dock"
                0 -> null
                else -> "alimentazione"
            }

        val statusLabel: String
            get() = when {
                status == BatteryManager.BATTERY_STATUS_FULL -> "Carica completa"
                isCharging -> "In carica" + (pluggedLabel?.let { " ($it)" } ?: "")
                isPlugged -> "Collegato, non in carica" + (pluggedLabel?.let { " ($it)" } ?: "")
                else -> "A batteria"
            }

        val healthLabel: String?
            get() = when (health) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "buona"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "surriscaldata"
                BatteryManager.BATTERY_HEALTH_DEAD -> "esaurita"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "tensione troppo alta"
                BatteryManager.BATTERY_HEALTH_COLD -> "troppo fredda"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "guasto"
                else -> null
            }

        /** Tempo stimato alla fine della batteria (ms), solo a batteria: carica rimasta / corrente. */
        val toEmptyMs: Long?
            get() {
                val mah = chargeMah ?: return null
                val ma = currentMa?.let { abs(it) } ?: return null
                if (isPlugged || ma < 20) return null
                return (mah.toDouble() / ma * 3_600_000).toLong()
            }

        /** Consumo in watt (valore assoluto). */
        val powerW: Float?
            get() = if (currentMa != null && voltageMv != null) abs(currentMa * voltageMv) / 1_000_000f else null

        /** La temperatura più significativa da mostrare in taskbar: scocca, altrimenti batteria. */
        val shownTemp: Float? get() = skinTemp ?: batteryTemp

        val thermalLabel: String
            get() = when (thermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Normale"
                PowerManager.THERMAL_STATUS_LIGHT -> "Tiepido"
                PowerManager.THERMAL_STATUS_MODERATE -> "Caldo (prestazioni ridotte)"
                PowerManager.THERMAL_STATUS_SEVERE -> "Molto caldo"
                else -> "Critico"
            }
    }

    var snapshot by mutableStateOf(Snapshot())
        private set

    /**
     * Intervalli chiesti dagli utenti attivi del polling (taskbar su più monitor, app Attività):
     * c'è un solo lettore condiviso, che usa il più breve e si ferma quando non resta nessuno.
     */
    private val periods = mutableListOf<Long>()
    private var reader: kotlinx.coroutines.Job? = null
    private val scope = kotlinx.coroutines.MainScope()
    /** Ultima lettura con Shizuku (dumpsys thermalservice: costosa, si fa di rado). */
    private var lastThermalRead = 0L

    /** [forceThermal] = rilegge subito anche le temperature con Shizuku (tasto Aggiorna di Attività). */
    suspend fun refresh(context: Context, forceThermal: Boolean = false) {
        val app = context.applicationContext
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val bm = app.getSystemService(BatteryManager::class.java)
        val pm = app.getSystemService(PowerManager::class.java)
        val tempTenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val voltage = battery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }
        val rawCurrent = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            ?.takeIf { it != Int.MIN_VALUE && it != 0 }
        // Di norma in µA; alcuni produttori (anche Xiaomi) danno già mA.
        val currentMa = rawCurrent?.let { if (abs(it) > 20_000) it / 1000 else it }

        val rawLevel = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.takeIf { it > 0 } ?: 100
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
            ?: BatteryManager.BATTERY_STATUS_UNKNOWN
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val cycles = if (android.os.Build.VERSION.SDK_INT >= 34) {
            battery?.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1)?.takeIf { it >= 0 }
        } else {
            null
        }
        // µAh: alcuni telefoni non lo danno (0 o MIN_VALUE).
        val chargeMah = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            ?.takeIf { it > 0 && it != Int.MIN_VALUE }?.let { if (it > 100_000) it / 1000 else it }
        val toFull = bm?.computeChargeTimeRemaining()?.takeIf { it > 0 }
        // Extra non ufficiali ma presenti su molti telefoni: corrente (µA) e tensione (µV) massime del caricatore.
        val maxCurrent = battery?.getIntExtra("max_charging_current", -1)?.takeIf { it > 0 }
        val maxVoltage = battery?.getIntExtra("max_charging_voltage", -1)?.takeIf { it > 0 }
        val chargerW = if (maxCurrent != null && maxVoltage != null && plugged != 0) {
            (maxCurrent.toDouble() / 1_000_000 * maxVoltage.toDouble() / 1_000_000).toFloat().takeIf { it in 0.5f..300f }
        } else {
            null
        }

        var next = Snapshot(
            batteryTemp = if (tempTenths != Int.MIN_VALUE) tempTenths / 10f else null,
            currentMa = currentMa,
            voltageMv = voltage,
            thermalStatus = pm?.currentThermalStatus ?: 0,
            level = if (rawLevel >= 0) rawLevel * 100 / scale else null,
            status = status,
            plugged = plugged,
            health = battery?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)
                ?: BatteryManager.BATTERY_HEALTH_UNKNOWN,
            cycles = cycles,
            chargeMah = chargeMah,
            toFullMs = toFull,
            chargerMaxW = chargerW,
        )
        // Temperature di scocca/CPU/GPU: un processo dumpsys ogni volta, quindi al massimo ogni
        // minuto, o a ogni giro se il telefono è caldo. In mezzo restano le ultime lette.
        val nowMs = android.os.SystemClock.elapsedRealtime()
        val thermalDue = forceThermal || next.thermalStatus > 0 || nowMs - lastThermalRead >= THERMAL_EVERY_MS
        if (!thermalDue) {
            val old = snapshot
            next = next.copy(skinTemp = old.skinTemp, cpuTemp = old.cpuTemp, gpuTemp = old.gpuTemp)
        }
        if (thermalDue) ShizukuShell.exec("dumpsys thermalservice", 5_000)?.takeIf { it.ok }?.let { r ->
            lastThermalRead = nowMs
            // Ultimo valore per nome (la sezione "Current temperatures from HAL" viene dopo la cache).
            val byName = LinkedHashMap<String, Pair<Int, Float>>()
            TEMP_REGEX.findAll(r.output).forEach { m ->
                val value = m.groupValues[1].toFloatOrNull() ?: return@forEach
                val type = m.groupValues[2].toIntOrNull() ?: return@forEach
                byName[m.groupValues[3]] = type to value
            }
            val values = byName.values.filter { it.second > -50f && it.second < 200f }
            next = next.copy(
                skinTemp = values.filter { it.first == TYPE_SKIN }.maxOfOrNull { it.second },
                cpuTemp = values.filter { it.first == TYPE_CPU }.maxOfOrNull { it.second },
                gpuTemp = values.filter { it.first == TYPE_GPU }.maxOfOrNull { it.second },
            )
        }
        snapshot = next
    }

    /** Aggiorna [snapshot] ogni [periodMs] finché il composable è visibile (lettore condiviso). */
    @Composable
    fun Poll(periodMs: Long = 15_000) {
        val context = LocalContext.current
        androidx.compose.runtime.DisposableEffect(periodMs) {
            periods.add(periodMs)
            if (reader == null) {
                val app = context.applicationContext
                reader = scope.launch {
                    while (periods.isNotEmpty()) {
                        runCatching { refresh(app) }
                        delay(periods.minOrNull() ?: break)
                    }
                }
            }
            onDispose {
                periods.remove(periodMs)
                if (periods.isEmpty()) {
                    reader?.cancel()
                    reader = null
                }
            }
        }
    }

    private val TEMP_REGEX = Regex("""Temperature\{mValue=([-\d.]+), mType=(\d+), mName=([^,]+),""")
    private const val TYPE_CPU = 0
    private const val TYPE_GPU = 1
    private const val TYPE_SKIN = 3
    private const val THERMAL_EVERY_MS = 60_000L
}
