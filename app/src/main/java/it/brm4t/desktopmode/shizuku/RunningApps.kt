package it.brm4t.desktopmode.shizuku

import android.app.ActivityManager
import android.content.Context

/**
 * App Android in esecuzione e memoria (punto 6 del piano).
 * Con Shizuku: elenco da `dumpsys meminfo` e chiusura forzata (`am force-stop`).
 * Senza: solo la memoria del sistema (API pubblica).
 */
object RunningApps {

    data class Proc(val packageName: String, val memoryKb: Long)

    data class Memory(val totalMb: Long, val availableMb: Long, val low: Boolean)

    fun systemMemory(context: Context): Memory {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        return Memory(info.totalMem / 1_048_576, info.availMem / 1_048_576, info.lowMemory)
    }

    /** App in esecuzione (memoria sommata per pacchetto), dalla più pesante. null senza Shizuku. */
    suspend fun list(): List<Proc>? {
        val r = ShizukuShell.exec("dumpsys meminfo", 20_000) ?: return null
        if (!r.ok) return null
        // Solo la prima sezione per processo (PSS, se c'è; altrimenti RSS).
        val section = r.output.substringAfter("Total PSS by process:", r.output.substringAfter("Total RSS by process:", ""))
            .substringBefore("\n\n")
        val seenPids = HashSet<String>()
        val byPackage = LinkedHashMap<String, Long>()
        LINE.findAll(section).forEach { m ->
            val pid = m.groupValues[3]
            if (!seenPids.add(pid)) return@forEach
            val kb = m.groupValues[1].replace(",", "").replace(".", "").toLongOrNull() ?: return@forEach
            val pkg = m.groupValues[2].substringBefore(':')
            byPackage[pkg] = (byPackage[pkg] ?: 0L) + kb
        }
        return byPackage.map { Proc(it.key, it.value) }.sortedByDescending { it.memoryKb }
    }

    /**
     * Memoria usata dalla nostra app in KB (processo principale + processi del browser Gecko),
     * con l'API pubblica: funziona anche senza Shizuku.
     */
    fun ownMemoryKb(context: Context): Long {
        val am = context.getSystemService(ActivityManager::class.java) ?: return 0
        val pids = am.runningAppProcesses.orEmpty()
            .filter { it.processName == context.packageName || it.processName.startsWith(context.packageName + ":") }
            .map { it.pid }
            .toIntArray()
        if (pids.isEmpty()) return 0
        return am.getProcessMemoryInfo(pids).sumOf { it.totalPss.toLong() }
    }

    suspend fun forceStop(packageName: String): Boolean =
        ShizukuShell.exec("am force-stop ${ShizukuShell.quote(packageName)}")?.ok == true

    private val LINE = Regex("""^\s*([\d.,]+)K: (\S+) \(pid (\d+)""", RegexOption.MULTILINE)
}
