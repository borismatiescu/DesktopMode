package it.brm4t.desktopmode.presentation

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Chiede sul TELEFONO i permessi Android che servono a un sito di FireBrowser
 * (fotocamera, microfono, posizione). Trasparente: si vede solo la finestra di sistema.
 */
class PermissionRequestActivity : ComponentActivity() {

    private var requestId = 0
    private var delivered = false

    private val launcher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        deliver(result.isNotEmpty() && result.values.all { it })
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestId = intent.getIntExtra(EXTRA_ID, 0)
        val permissions: Array<String> = intent.getStringArrayExtra(EXTRA_PERMISSIONS)?.map { it }?.toTypedArray() ?: emptyArray()
        if (permissions.isEmpty() || requestId !in pending) {
            deliver(false)
            finish()
            return
        }
        if (savedInstanceState == null) launcher.launch(permissions)
    }

    override fun onDestroy() {
        // Chiusa senza risposta (es. tasto Indietro): il sito non ottiene il permesso.
        if (isFinishing) deliver(false)
        super.onDestroy()
    }

    private fun deliver(granted: Boolean) {
        if (delivered) return
        delivered = true
        pending.remove(requestId)?.invoke(granted)
    }

    companion object {
        private const val EXTRA_ID = "id"
        private const val EXTRA_PERMISSIONS = "permissions"
        private val pending = HashMap<Int, (Boolean) -> Unit>()
        private var nextId = 1

        /** [onResult] true se tutti i [permissions] sono concessi (chiede solo quelli che mancano). */
        fun request(context: Context, permissions: List<String>, onResult: (Boolean) -> Unit) {
            val missing = permissions.filter {
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isEmpty()) {
                onResult(true)
                return
            }
            val id = nextId++
            pending[id] = onResult
            val intent = Intent(context, PermissionRequestActivity::class.java)
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_PERMISSIONS, missing.toTypedArray())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
            runCatching {
                context.startActivity(intent, options)
                Toast.makeText(context, "Rispondi alla richiesta di permesso sul telefono", Toast.LENGTH_LONG).show()
            }.onFailure {
                pending.remove(id)
                onResult(false)
            }
        }
    }
}
