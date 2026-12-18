package it.brm4t.desktopmode.shizuku

import android.Manifest
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import it.brm4t.desktopmode.desktop.CursorAccessibilityService
import it.brm4t.desktopmode.desktop.DesktopNotificationListener
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.desktop.ScreenLayout
import kotlin.math.roundToInt

/** Apre un'Activity di sistema sul telefono (non sul monitor, dove Xiaomi la bloccherebbe). */
fun openOnPhone(context: Context, intent: Intent): Boolean {
    val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
    return runCatching {
        context.applicationContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options.toBundle())
    }.isSuccess
}

// ---------------------------------------------------------------------------------------------
// Punto 3: risoluzione dei monitor
// ---------------------------------------------------------------------------------------------

/**
 * Risoluzione dei monitor con Shizuku: dimensione di rendering (`wm size WxH -d id`).
 *
 * Il cambio della modalità fisica (`cmd display set-user-preferred-display-mode`) su HyperOS viene
 * accettato da Android ma non arriva mai a SurfaceFlinger (verificato 2026-12-17): il segnale resta
 * quello nativo. La dimensione di rendering invece funziona: la plancia viene disegnata alla
 * risoluzione scelta e il monitor la scala.
 * Senza Shizuku si sceglie solo la dimensione dell'interfaccia.
 */
object ResolutionControl {

    data class Preset(val label: String, val width: Int, val height: Int)

    /**
     * Poche risoluzioni da proporre: la nativa e fino a tre più basse con le stesse proporzioni
     * del monitor (così l'immagine non si deforma).
     */
    fun presets(display: Display): List<Preset> {
        val (nw, nh) = nativeSize(display)
        val lower = listOf(1440, 1080, 900, 720)
            .filter { it < nh }
            .take(3)
            .map { h -> Preset("", (h * nw / nh.toFloat()).roundToInt() / 2 * 2, h) }
        val labels = listOf("Alta", "Media", "Leggera").takeLast(lower.size)
        return listOf(Preset("Nativa ${nw}×$nh", nw, nh)) +
            lower.mapIndexed { i, p -> p.copy(label = "${labels[i]} ${p.width}×${p.height}") }
    }

    /**
     * Applica la scelta salvata in [DisplaySettings] per [display]: dimensione di rendering scelta,
     * oppure quella nativa. Ritorna false se Shizuku non è disponibile o il comando fallisce.
     */
    suspend fun apply(display: Display): Boolean {
        if (!ShizukuShell.ready) return false
        val choice = DisplaySettings.mode(ScreenLayout.keyOf(display))
        val id = display.displayId
        // Toglie eventuali preferenze di modalità fisica lasciate da versioni precedenti (ignorate da HyperOS).
        ShizukuShell.exec("cmd display clear-user-preferred-display-mode $id")
        val (nw, nh) = nativeSize(display)
        val isNative = choice.width <= 0 || choice.height <= 0 || (choice.width == nw && choice.height == nh)
        // Niente "wm size reset": su HyperOS mette sul monitor la risoluzione del telefono (verificato).
        // Chiedere la nativa toglie l'override.
        val w = if (isNative) nw else choice.width
        val h = if (isNative) nh else choice.height
        val cmd = "wm size ${w}x$h -d $id"
        val r = ShizukuShell.exec(cmd)
        if (r?.ok != true) Log.w("ResolutionControl", "$cmd: ${r?.output}")
        return r?.ok == true
    }

    /** Riapplica le risoluzioni scelte ai monitor collegati (es. quando Shizuku diventa pronto). */
    suspend fun applyAll(context: Context) {
        val dm = context.getSystemService(DisplayManager::class.java) ?: return
        dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).forEach { d ->
            if (DisplaySettings.mode(ScreenLayout.keyOf(d)).width > 0) apply(d)
        }
    }

    /**
     * Risoluzione del segnale verso il monitor. È la modalità fisica in uso: HyperOS non la cambia
     * mai (e la modalità "con più pixel" può essere un 4K a 30 Hz che il monitor non usa).
     */
    private fun nativeSize(display: Display): Pair<Int, Int> =
        display.mode.physicalWidth to display.mode.physicalHeight
}

// ---------------------------------------------------------------------------------------------
// Punto 4: anti-kill (MIUI/HyperOS chiude le app in background)
// ---------------------------------------------------------------------------------------------

object AntiKill {

    /** true se l'app è già esclusa dall'ottimizzazione batteria (vale con o senza Shizuku). */
    fun batteryExempt(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /** Con Shizuku: whitelist di Doze + permesso di girare in background. */
    suspend fun enableWithShizuku(context: Context): Boolean {
        val pkg = context.packageName
        val cmds = listOf(
            "cmd deviceidle whitelist +$pkg",
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow",
            "cmd appops set $pkg RUN_IN_BACKGROUND allow",
            "cmd appops set $pkg WAKE_LOCK allow",
            // Bucket di standby "attivo": nessun limite a job e allarmi.
            "am set-standby-bucket $pkg active",
        )
        var ok = true
        cmds.forEach { c -> if (ShizukuShell.exec(c)?.ok != true) ok = false }
        return ok && batteryExempt(context)
    }

    /** Senza Shizuku: finestra di Android "Consenti di ignorare l'ottimizzazione della batteria". */
    fun requestBatteryExemption(context: Context): Boolean {
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        return openOnPhone(context, direct) || openOnPhone(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    /** Pagina "Avvio automatico" della Sicurezza Xiaomi (non esiste su altri telefoni). */
    fun openXiaomiAutostart(context: Context): Boolean {
        val intent = Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        )
        return openOnPhone(context, intent) || openAppDetails(context)
    }

    fun openAppDetails(context: Context): Boolean =
        openOnPhone(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))

    val isXiaomi: Boolean
        get() = android.os.Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) ||
            android.os.Build.BRAND.equals("Redmi", ignoreCase = true) ||
            android.os.Build.BRAND.equals("POCO", ignoreCase = true)
}

// ---------------------------------------------------------------------------------------------
// Punto 7: permessi concessi da soli
// ---------------------------------------------------------------------------------------------

object AutoPermissions {

    fun accessibilityComponent(context: Context) =
        ComponentName(context, CursorAccessibilityService::class.java).flattenToString()

    fun listenerComponent(context: Context) =
        ComponentName(context, DesktopNotificationListener::class.java).flattenToString()

    /** Comando da dare dal PC (senza Shizuku) per concedere una volta sola WRITE_SECURE_SETTINGS. */
    fun adbCommand(context: Context) =
        "adb shell pm grant ${context.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}"

    fun hasSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun accessibilityEnabled(context: Context): Boolean {
        val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val me = accessibilityComponent(context)
        return list.split(':').any { it.equals(me, ignoreCase = true) }
    }

    fun notificationAccess(context: Context): Boolean {
        val list = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        return list.split(':').any { it.equals(listenerComponent(context), ignoreCase = true) }
    }

    fun allFilesAccess(): Boolean = android.os.Environment.isExternalStorageManager()

    /**
     * Con Shizuku: concede WRITE_SECURE_SETTINGS (resta anche senza Shizuku), accesso a tutti i file,
     * accesso alle notifiche, sblocca le "impostazioni con restrizioni" e attiva l'accessibilità.
     * Ritorna l'elenco di ciò che non è riuscito (vuoto = tutto fatto).
     */
    suspend fun grantAllWithShizuku(context: Context): List<String> {
        val pkg = context.packageName
        val failed = mutableListOf<String>()
        suspend fun run(label: String, cmd: String) {
            if (ShizukuShell.exec(cmd)?.ok != true) failed += label
        }
        run("Impostazioni sicure", "pm grant $pkg ${Manifest.permission.WRITE_SECURE_SETTINGS}")
        run("Impostazioni con restrizioni", "cmd appops set $pkg ACCESS_RESTRICTED_SETTINGS allow")
        run("Accesso a tutti i file", "cmd appops set $pkg MANAGE_EXTERNAL_STORAGE allow")
        run("Accesso alle notifiche", "cmd notification allow_listener ${listenerComponent(context)}")
        if (!enableAccessibility(context)) failed += "Accessibilità"
        return failed
    }

    /**
     * Attiva il servizio di accessibilità scrivendo le impostazioni sicure: direttamente se abbiamo
     * WRITE_SECURE_SETTINGS (concesso una volta via Shizuku o adb), altrimenti tramite Shizuku.
     */
    suspend fun enableAccessibility(context: Context): Boolean {
        if (accessibilityEnabled(context)) return true
        val me = accessibilityComponent(context)
        val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').filter { it.isNotBlank() && !it.equals(me, ignoreCase = true) }
        val value = (current + me).joinToString(":")
        if (hasSecureSettings(context)) {
            val ok = runCatching {
                Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, value)
                Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }.isSuccess
            if (ok) return true
        }
        if (!ShizukuShell.ready) return false
        val a = ShizukuShell.exec("settings put secure enabled_accessibility_services ${ShizukuShell.quote(value)}")
        val b = ShizukuShell.exec("settings put secure accessibility_enabled 1")
        return a?.ok == true && b?.ok == true
    }

    /**
     * All'avvio: se l'accessibilità è stata spenta (MIUI la spegne quando chiude l'app) e possiamo
     * riattivarla senza chiedere nulla, lo facciamo.
     */
    suspend fun restoreAccessibilityIfPossible(context: Context) {
        if (!accessibilityEnabled(context) && (hasSecureSettings(context) || ShizukuShell.ready)) {
            enableAccessibility(context)
        }
    }
}
