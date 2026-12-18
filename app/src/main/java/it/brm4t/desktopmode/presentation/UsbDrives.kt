package it.brm4t.desktopmode.presentation

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import it.brm4t.desktopmode.shizuku.ShizukuShell
import it.brm4t.desktopmode.shizuku.openOnPhone
import java.io.File

/** Chiavette e dischi USB (o schede SD) collegati al telefono, per il gestore file. */
object UsbDrives {

    data class Drive(val label: String, val dir: File, val uuid: String?)

    /** Unità rimovibili montate. Serve Android 11+ (prima il percorso non è disponibile). */
    fun list(context: Context): List<Drive> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val sm = context.getSystemService(StorageManager::class.java) ?: return emptyList()
        return sm.storageVolumes
            .filter { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }
            .mapNotNull { v ->
                val dir = v.directory ?: return@mapNotNull null
                Drive(v.getDescription(context).ifBlank { "USB" }, dir, v.uuid)
            }
    }

    /** Unità a cui appartiene [dir], se è su una chiavetta/disco. */
    fun driveOf(drives: List<Drive>, dir: File): Drive? =
        drives.firstOrNull { dir.absolutePath == it.dir.absolutePath || dir.absolutePath.startsWith(it.dir.absolutePath + "/") }

    /**
     * Rimozione sicura. Con Shizuku: `sm unmount` (nessuna finestra). Senza: impostazioni
     * Memoria sul telefono, dove c'è "Espelli". Ritorna il messaggio da mostrare.
     */
    suspend fun eject(context: Context, drive: Drive): String {
        if (ShizukuShell.ready && drive.uuid != null) {
            // Righe tipo: "public:8,1 mounted 1234-ABCD"
            val id = ShizukuShell.exec("sm list-volumes public")?.output?.lineSequence()
                ?.firstOrNull { it.contains(drive.uuid, ignoreCase = true) }
                ?.substringBefore(' ')
            if (id != null && ShizukuShell.exec("sm unmount ${ShizukuShell.quote(id)}")?.ok == true) {
                return "${drive.label} rimossa: puoi scollegarla."
            }
        }
        openOnPhone(context, Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
        return "Espelli ${drive.label} dalle impostazioni Memoria aperte sul telefono."
    }
}

/** Unità USB montate, aggiornate quando se ne collega o scollega una. */
@Composable
fun rememberUsbDrives(): List<UsbDrives.Drive> {
    val context = LocalContext.current
    var drives by remember { mutableStateOf(UsbDrives.list(context)) }
    DisposableEffect(context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@DisposableEffect onDispose { }
        val sm = context.getSystemService(StorageManager::class.java)
        val callback = object : StorageManager.StorageVolumeCallback() {
            override fun onStateChanged(volume: StorageVolume) {
                drives = UsbDrives.list(context)
            }
        }
        sm?.registerStorageVolumeCallback(context.mainExecutor, callback)
        drives = UsbDrives.list(context)
        onDispose { sm?.unregisterStorageVolumeCallback(callback) }
    }
    return drives
}
