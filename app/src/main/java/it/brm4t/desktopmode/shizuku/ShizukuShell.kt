package it.brm4t.desktopmode.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.File

/**
 * Strato unico verso Shizuku (opzionale).
 *
 * Shizuku è un'app che esegue codice con i permessi della shell adb. Se è installata, avviata e
 * ci ha dato il permesso, avviamo [ShellService] nel suo contesto e lo chiamiamo da qui.
 * Ogni funzione avanzata controlla [ready]: senza Shizuku usa il suo comportamento di riserva.
 */
object ShizukuShell {

    enum class Status(val label: String) {
        /** Shizuku non installato o non avviato (nessun collegamento ricevuto). */
        NOT_RUNNING("Shizuku non attivo"),
        /** Versione troppo vecchia (servizi utente da v11). */
        TOO_OLD("Shizuku troppo vecchio: aggiornalo"),
        /** Avviato ma non ci ha ancora dato il permesso. */
        NO_PERMISSION("Permesso Shizuku non concesso"),
        /** Permesso negato per sempre dall'utente (va concesso dall'app Shizuku). */
        DENIED("Permesso negato: concedilo dall'app Shizuku"),
        /** Permesso concesso, servizio in avvio. */
        CONNECTING("Collegamento a Shizuku…"),
        READY("Shizuku attivo"),
    }

    var status by mutableStateOf(Status.NOT_RUNNING)
        private set

    /** true = le funzioni avanzate sono disponibili adesso. */
    val ready: Boolean get() = status == Status.READY && service != null

    @Volatile
    private var service: IShellService? = null
    private var initialized = false
    private val main = Handler(Looper.getMainLooper())

    /** Chiamati ogni volta che il servizio diventa pronto (es. per riapplicare la risoluzione scelta). */
    private val onReady = mutableListOf<() -> Unit>()

    /** Registra [action] per ogni collegamento a Shizuku (e la esegue subito se già pronto). */
    fun onEachReady(action: () -> Unit) {
        onReady += action
        if (ready) action()
    }

    private var packageName = ""
    private var debuggable = false

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(packageName, ShellService::class.java.name))
            .daemon(false)
            .processNameSuffix("shell")
            .debuggable(debuggable)
            // Cambia quando cambia ShellService: Shizuku riavvia il servizio con il codice nuovo.
            .version(SERVICE_VERSION)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) return
            service = IShellService.Stub.asInterface(binder)
            status = Status.READY
            killStaleServices()
            onReady.toList().forEach { runCatching(it) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            refresh()
        }
    }

    private val binderReceived = Shizuku.OnBinderReceivedListener { main.post { refresh() } }
    private val binderDead = Shizuku.OnBinderDeadListener {
        main.post {
            service = null
            status = Status.NOT_RUNNING
        }
    }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { code, result ->
        if (code == REQUEST_CODE) main.post {
            if (result == PackageManager.PERMISSION_GRANTED) refresh()
            else status = Status.DENIED
        }
    }

    /** Da chiamare all'avvio (più volte non fa danni). */
    fun init(context: Context) {
        if (initialized) return
        initialized = true
        packageName = context.packageName
        debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        // "Sticky": se Shizuku è già collegato il listener viene chiamato subito.
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
    }

    /** Ricalcola lo stato e, se possibile, avvia il servizio. */
    fun refresh() {
        if (!Shizuku.pingBinder()) {
            service = null
            status = Status.NOT_RUNNING
            return
        }
        if (Shizuku.isPreV11() || Shizuku.getVersion() < 11) {
            status = Status.TOO_OLD
            return
        }
        when {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> {
                if (service == null) {
                    status = Status.CONNECTING
                    runCatching { Shizuku.bindUserService(userServiceArgs, connection) }
                        .onFailure {
                            Log.w(TAG, "bindUserService", it)
                            status = Status.NOT_RUNNING
                        }
                } else {
                    status = Status.READY
                }
            }
            Shizuku.shouldShowRequestPermissionRationale() -> status = Status.DENIED
            else -> status = Status.NO_PERMISSION
        }
    }

    /** Chiede il permesso (finestra di Shizuku sul telefono). */
    fun requestPermission() {
        if (!Shizuku.pingBinder()) return
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            refresh()
            return
        }
        runCatching { Shizuku.requestPermission(REQUEST_CODE) }
    }

    // --- Operazioni ---

    data class Result(val code: Int, val output: String) {
        val ok: Boolean get() = code == 0
    }

    /** Esegue un comando shell. null = Shizuku non disponibile (usare il comportamento di riserva). */
    suspend fun exec(command: String, timeoutMs: Long = 15_000): Result? = withContext(Dispatchers.IO) {
        val s = service ?: return@withContext null
        try {
            val raw = s.exec(command, timeoutMs)
            val nl = raw.indexOf('\n')
            val code = raw.substring(0, if (nl < 0) raw.length else nl).trim().toIntOrNull() ?: -1
            Result(code, if (nl < 0) "" else raw.substring(nl + 1))
        } catch (e: Exception) {
            Log.w(TAG, "exec $command", e)
            onRemoteError()
            null
        }
    }

    /** Installa un APK. Ritorna l'uscita di pm ("Success" se è andata), null senza Shizuku. */
    suspend fun installApk(file: File): String? = withContext(Dispatchers.IO) {
        val s = service ?: return@withContext null
        try {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            s.installApk(pfd, file.length())
        } catch (e: Exception) {
            Log.w(TAG, "installApk", e)
            onRemoteError()
            null
        }
    }

    /** Evento mouse iniettato (chiamata veloce, senza coroutine). false = non riuscito/non disponibile. */
    fun injectMouse(
        displayId: Int, action: Int, x: Float, y: Float,
        buttons: Int = 0, actionButton: Int = 0, vScroll: Float = 0f, hScroll: Float = 0f,
    ): Boolean {
        val s = service ?: return false
        return try {
            s.injectMouse(displayId, action, x, y, buttons, actionButton, vScroll, hScroll)
        } catch (e: Exception) {
            onRemoteError()
            false
        }
    }

    private fun onRemoteError() {
        main.post {
            if (service?.asBinder()?.pingBinder() != true) {
                service = null
                refresh()
            }
        }
    }

    /**
     * Servizi shell rimasti dalle esecuzioni precedenti dell'app (processo "<pacchetto>:shell"):
     * quando l'app viene chiusa di forza o reinstallata Shizuku non sempre li ferma, e se ne
     * accumula uno a ogni avvio (memoria e batteria). Il comando gira nel servizio attuale:
     * \$PPID di sh è il suo processo, che resta; gli altri con lo stesso nome si chiudono.
     */
    private fun killStaleServices() {
        val name = "$packageName:shell"
        val cmd = "me=\$PPID; for p in \$(pidof ${quote(name)}); do [ \"\$p\" != \"\$me\" ] && kill \$p && echo \$p; done; true"
        MainScope().launch {
            val killed = exec(cmd, 5_000)?.output?.trim().orEmpty()
            if (killed.isNotEmpty()) Log.i(TAG, "Servizi shell vecchi chiusi: ${killed.replace('\n', ' ')}")
        }
    }

    /** Racchiude un argomento per sh -c (apici singoli). */
    fun quote(arg: String): String = "'" + arg.replace("'", "'\\''") + "'"

    private const val TAG = "ShizukuShell"
    private const val REQUEST_CODE = 7301
    private const val SERVICE_VERSION = 4
}
