package it.brm4t.desktopmode.shizuku

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
    ) {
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

    /** Utenti attivi del polling (taskbar su più monitor + app Schermi): uno solo legge davvero. */
    private var users = 0

    suspend fun refresh(context: Context) {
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

        var next = Snapshot(
            batteryTemp = if (tempTenths != Int.MIN_VALUE) tempTenths / 10f else null,
            currentMa = currentMa,
            voltageMv = voltage,
            thermalStatus = pm?.currentThermalStatus ?: 0,
        )
        ShizukuShell.exec("dumpsys thermalservice", 5_000)?.takeIf { it.ok }?.let { r ->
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

    /** Aggiorna [snapshot] ogni [periodMs] finché il composable è visibile. */
    @Composable
    fun Poll(periodMs: Long = 10_000) {
        val context = LocalContext.current
        LaunchedEffect(Unit) {
            users++
            try {
                // Il primo utente fa il lavoro; gli altri leggono soltanto lo stato condiviso.
                while (true) {
                    if (users > 0) refresh(context)
                    delay(periodMs * users.coerceAtLeast(1))
                }
            } finally {
                users--
            }
        }
    }

    private val TEMP_REGEX = Regex("""Temperature\{mValue=([-\d.]+), mType=(\d+), mName=([^,]+),""")
    private const val TYPE_CPU = 0
    private const val TYPE_GPU = 1
    private const val TYPE_SKIN = 3
}
