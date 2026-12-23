package it.brm4t.desktopmode

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import it.brm4t.desktopmode.desktop.DesktopSession

/**
 * Riavvio dell'app (come ProcessPhoenix): gira in un processo separato (":restart"), chiude
 * quello principale e riapre MainActivity. Serve quando il motore del browser deve ripartire
 * con un'altra densità (Gecko la fissa all'avvio). Finestre e schede si ripristinano dallo stato salvato.
 */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pid = intent.getIntExtra(EXTRA_PID, -1)
        if (pid > 0) Process.killProcess(pid)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        finish()
        Runtime.getRuntime().exit(0)
    }

    companion object {
        private const val EXTRA_PID = "pid"

        /** [save] = false dopo un'importazione: lo stato in memoria è quello vecchio. */
        fun restart(context: Context, save: Boolean = true) {
            // Finestre e schede salvate su disco subito (commit, non apply): il processo sta per
            // essere chiuso e una scrittura asincrona andrebbe persa.
            if (save) runCatching { DesktopSession.savePresentation(sync = true) }
            context.startActivity(
                Intent(context, RestartActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(EXTRA_PID, Process.myPid()),
            )
        }
    }
}
