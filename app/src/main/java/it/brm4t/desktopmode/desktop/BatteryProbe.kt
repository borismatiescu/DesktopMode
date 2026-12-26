package it.brm4t.desktopmode.desktop

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.OutcomeReceiver
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.health.ProcessHealthStats
import android.os.health.SystemHealthManager
import android.os.health.UidHealthStats
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors

/**
 * SONDA TEMPORANEA (passo 0 delle statistiche consumi): scrive nel log `FDC-Batt` cosa il telefono
 * permette di leggere e quanto costa ogni lettura, per decidere come fare il registratore vero.
 * Da togliere prima del commit finale del passo 1.
 */
object BatteryProbe {
    private const val TAG = "FDC-Batt"
    private var started = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val executor by lazy { Executors.newSingleThreadExecutor() }

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            once(app)
            var tick = 0
            while (true) {
                battery(app)
                // Le letture più pesanti ogni 2 minuti, per vedere come cambiano.
                if (tick % 4 == 0) heavy(app)
                tick++
                delay(30_000)
            }
        }
    }

    private inline fun <T> timed(label: String, block: () -> T): T {
        val t0 = SystemClock.elapsedRealtimeNanos()
        val r = block()
        Log.d(TAG, "costo $label: ${(SystemClock.elapsedRealtimeNanos() - t0) / 1000} µs")
        return r
    }

    /** Batteria grezza: unità e segno veri di questo telefono, senza conversioni. */
    private fun battery(app: Context) {
        val bm = app.getSystemService(BatteryManager::class.java)
        val now = timed("CURRENT_NOW") { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }
        val avg = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        val counter = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val energy = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
        val sticky = timed("BATTERY_CHANGED") {
            app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }
        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)
        val mv = sticky?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
        val temp = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val pm = app.getSystemService(PowerManager::class.java)
        val headroom = if (Build.VERSION.SDK_INT >= 30) pm.getThermalHeadroom(10) else Float.NaN
        Log.d(
            TAG,
            "batt now=$now avg=$avg counter=$counter energy=$energy status=$status plugged=$plugged " +
                "mV=$mv temp=$temp level=$level thermal=${pm.currentThermalStatus} headroom=$headroom " +
                "rx=${TrafficStats.getUidRxBytes(Process.myUid())} tx=${TrafficStats.getUidTxBytes(Process.myUid())}",
        )
    }

    /** Una volta sola: cosa esiste su questo telefono. */
    private fun once(app: Context) {
        Log.d(TAG, "sonda avviata: sdk=${Build.VERSION.SDK_INT} ${Build.MANUFACTURER} ${Build.MODEL} uid=${Process.myUid()}")
        if (Build.VERSION.SDK_INT >= 35) powerMonitors(app)
    }

    private fun heavy(app: Context) {
        Log.d(TAG, "cpu processo=${Process.getElapsedCpuTime()} ms")
        procs()
        threads()
        healthStats(app)
    }

    /** Processi visibili in /proc (con hidepid si vedono solo quelli del nostro uid): c'è anche Gecko? */
    private fun procs() = timed("scan /proc") {
        File("/proc").listFiles()?.filter { it.name.all(Char::isDigit) }?.forEach { dir ->
            val cmd = runCatching { File(dir, "cmdline").readText().replace('\u0000', ' ').trim() }.getOrNull()
            val cpu = runCatching { cpuTicks(File(dir, "stat").readText()) }.getOrNull()
            val uid = runCatching {
                File(dir, "status").readLines().firstOrNull { it.startsWith("Uid:") }?.split(Regex("\\s+"))?.getOrNull(1)
            }.getOrNull()
            if (cmd != null && cmd.isNotEmpty()) Log.d(TAG, "proc ${dir.name} uid=$uid cpuTicks=$cpu $cmd")
        }
    }

    /** Thread del processo principale: quanti sono, quanto costa leggerli, nomi dei più attivi. */
    private fun threads() {
        val list = timed("thread /proc/self/task") {
            File("/proc/self/task").listFiles()?.mapNotNull { dir ->
                runCatching {
                    val stat = File(dir, "stat").readText()
                    stat.substring(stat.indexOf('(') + 1, stat.lastIndexOf(')')) to cpuTicks(stat)
                }.getOrNull()
            }.orEmpty()
        }
        val top = list.sortedByDescending { it.second }.take(12).joinToString { "${it.first}=${it.second}" }
        Log.d(TAG, "thread n=${list.size} top: $top")
    }

    /** utime + stime (campi 14 e 15, in tick da 10 ms); il nome tra parentesi può contenere spazi. */
    private fun cpuTicks(stat: String): Long {
        val f = stat.substring(stat.lastIndexOf(')') + 2).split(' ')
        return f[11].toLong() + f[12].toLong()
    }

    /** Stime del sistema per il nostro uid (CPU in mA·ms, rete, processi). */
    private fun healthStats(app: Context) {
        val shm = app.getSystemService(SystemHealthManager::class.java) ?: run { Log.d(TAG, "health: assente"); return }
        val s = runCatching { timed("takeMyUidSnapshot") { shm.takeMyUidSnapshot() } }
            .onFailure { Log.d(TAG, "health: errore $it") }.getOrNull() ?: return
        fun m(key: Int) = if (s.hasMeasurement(key)) s.getMeasurement(key).toString() else "-"
        Log.d(
            TAG,
            "health cpuPowerMams=${m(UidHealthStats.MEASUREMENT_CPU_POWER_MAMS)} " +
                "userMs=${m(UidHealthStats.MEASUREMENT_USER_CPU_TIME_MS)} sysMs=${m(UidHealthStats.MEASUREMENT_SYSTEM_CPU_TIME_MS)} " +
                "wifiRx=${m(UidHealthStats.MEASUREMENT_WIFI_RX_BYTES)} wifiPowerMams=${m(UidHealthStats.MEASUREMENT_WIFI_POWER_MAMS)} " +
                "mobileRx=${m(UidHealthStats.MEASUREMENT_MOBILE_RX_BYTES)}",
        )
        if (s.hasStats(UidHealthStats.STATS_PROCESSES)) {
            s.getStats(UidHealthStats.STATS_PROCESSES).forEach { (name, p) ->
                val u = if (p.hasMeasurement(ProcessHealthStats.MEASUREMENT_USER_TIME_MS)) p.getMeasurement(ProcessHealthStats.MEASUREMENT_USER_TIME_MS) else -1
                val k = if (p.hasMeasurement(ProcessHealthStats.MEASUREMENT_SYSTEM_TIME_MS)) p.getMeasurement(ProcessHealthStats.MEASUREMENT_SYSTEM_TIME_MS) else -1
                Log.d(TAG, "health proc $name userMs=$u sysMs=$k")
            }
        } else {
            Log.d(TAG, "health: niente statistiche per processo")
        }
    }

    /** Android 15+: misure di energia per componente (CPU, GPU, display, modem…), se il telefono le ha. */
    @RequiresApi(35)
    private fun powerMonitors(app: Context) {
        val shm = app.getSystemService(SystemHealthManager::class.java) ?: return
        runCatching {
            shm.getSupportedPowerMonitors(executor) { monitors ->
                Log.d(TAG, "power monitor: ${monitors.size} ${monitors.joinToString { "${it.name}/${it.type}" }}")
                if (monitors.isEmpty()) return@getSupportedPowerMonitors
                shm.getPowerMonitorReadings(
                    monitors, executor,
                    object : OutcomeReceiver<android.os.PowerMonitorReadings, RuntimeException> {
                        override fun onResult(r: android.os.PowerMonitorReadings) {
                            monitors.forEach { Log.d(TAG, "power ${it.name} = ${r.getConsumedEnergy(it)} µWs") }
                        }

                        override fun onError(e: RuntimeException) {
                            Log.d(TAG, "power monitor errore: $e")
                        }
                    },
                )
            }
        }.onFailure { Log.d(TAG, "power monitor non disponibili: $it") }
    }
}
