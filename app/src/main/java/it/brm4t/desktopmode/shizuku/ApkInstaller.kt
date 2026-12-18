package it.brm4t.desktopmode.shizuku

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.graphics.drawable.Drawable
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Installazione di APK dal gestore file (punto 8 del piano).
 * Con Shizuku: `pm install` diretto, senza finestre sul telefono.
 * Senza: l'installer di Android, che si apre sul telefono.
 */
object ApkInstaller {

    data class Info(val label: String, val packageName: String, val versionName: String?, val icon: Drawable?, val installedVersion: String?)

    /** Legge nome, pacchetto e versione dall'APK. null se il file non è un APK valido. */
    suspend fun inspect(context: Context, file: File): Info? = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val info: PackageInfo = pm.getPackageArchiveInfo(file.absolutePath, 0) ?: return@withContext null
        val app = info.applicationInfo ?: return@withContext null
        app.sourceDir = file.absolutePath
        app.publicSourceDir = file.absolutePath
        val installed = runCatching { pm.getPackageInfo(info.packageName, 0).versionName }.getOrNull()
        Info(
            label = runCatching { app.loadLabel(pm).toString() }.getOrDefault(file.nameWithoutExtension),
            packageName = info.packageName,
            versionName = info.versionName,
            icon = runCatching { app.loadIcon(pm) }.getOrNull(),
            installedVersion = installed,
        )
    }

    sealed interface Outcome {
        data object Installed : Outcome
        /** Installer di Android aperto sul telefono: l'esito lo vede l'utente lì. */
        data object SystemInstaller : Outcome
        data class Failed(val reason: String) : Outcome
    }

    suspend fun install(context: Context, file: File): Outcome {
        ShizukuShell.installApk(file)?.let { out ->
            return if (out.contains("Success")) Outcome.Installed else Outcome.Failed(readable(out))
        }
        return if (openSystemInstaller(context, file)) Outcome.SystemInstaller
        else Outcome.Failed("Impossibile aprire l'installer di Android")
    }

    private fun openSystemInstaller(context: Context, file: File): Boolean {
        val uri = runCatching { FileProvider.getUriForFile(context, "${context.packageName}.files", file) }.getOrNull()
            ?: return false
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return openOnPhone(context, intent)
    }

    /** Messaggio comprensibile dagli errori di pm (es. "Failure INSTALL_FAILED_..." tra parentesi quadre). */
    private fun readable(out: String): String {
        val code = Regex("""\[(\w+)""").find(out)?.groupValues?.get(1) ?: return out.ifBlank { "Errore sconosciuto" }
        return when (code) {
            "INSTALL_FAILED_UPDATE_INCOMPATIBLE" -> "È già installata una versione con firma diversa: disinstallala prima"
            "INSTALL_FAILED_VERSION_DOWNGRADE" -> "È già installata una versione più recente"
            "INSTALL_FAILED_INSUFFICIENT_STORAGE" -> "Spazio insufficiente"
            "INSTALL_PARSE_FAILED_NOT_APK", "INSTALL_PARSE_FAILED_NO_CERTIFICATES" -> "File APK non valido o non firmato"
            "INSTALL_FAILED_OLDER_SDK" -> "L'app richiede una versione di Android più recente"
            "INSTALL_FAILED_NO_MATCHING_ABIS" -> "L'app non è compatibile con questo processore"
            "INSTALL_FAILED_USER_RESTRICTED" -> "Installazione bloccata (su Xiaomi: attiva \"Installa via USB\" nelle opzioni sviluppatore)"
            else -> code
        }
    }
}
