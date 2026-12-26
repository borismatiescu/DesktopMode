package it.brm4t.desktopmode.desktop

import android.content.Context
import android.os.PowerManager
import android.util.Log
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Lucchetto del telefono (schermo nero mentre il monitor o il browser web lavorano).
 *
 * Sull'OLED il nero ha i pixel spenti, ma il pannello acceso consuma lo stesso: scansione a
 * 90–120 Hz, touch, sistema che non dorme. Il blocco vero di HyperOS non va bene (sullo schermo
 * del browser compare la sua schermata con l'ora), quindi a lucchetto chiuso:
 * - frequenza minima del pannello ([lowRefreshModeId]);
 * - luminosità minima quando tasti e slider sono spariti (lo decide MainActivity con [controlsVisible]);
 * - telefono a faccia in giù / in tasca: il sensore di prossimità spegne il pannello senza
 *   addormentare il telefono ([setProximity]), così condivisione e desktop continuano.
 */
object PhoneScreenLock {
    /** Lucchetto chiuso (letto anche da EnergyRecorder per l'etichetta di Consumi). */
    @Volatile var locked = false

    /** Tasti ♪ e slider visibili nel lucchetto; dopo qualche secondo senza tocchi spariscono. */
    var controlsVisible by mutableStateOf(true)

    private var proximity: PowerManager.WakeLock? = null

    /** Prossimità: col sensore coperto il pannello si spegne, scoperto si riaccende (nessun blocco di sistema). */
    fun setProximity(ctx: Context, on: Boolean) {
        if (on) {
            if (proximity?.isHeld == true) return
            val pm = ctx.getSystemService(PowerManager::class.java) ?: return
            if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                Log.i(TAG, "Prossimità non disponibile per le app")
                return
            }
            proximity = runCatching {
                pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "DesktopMode:lucchetto").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.onFailure { Log.w(TAG, "Prossimità non attivata", it) }.getOrNull()
        } else {
            // RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY: se il telefono è ancora girato, il pannello si
            // riaccende solo quando lo si gira (non subito al buio contro il tavolo).
            proximity?.let { wl -> runCatching { if (wl.isHeld) wl.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) } }
            proximity = null
        }
    }

    /**
     * Modo del pannello per il lucchetto: stessa risoluzione e frequenza più bassa (≥ 59 Hz se
     * [atLeast60], perché lo slider resti fluido); 0 = nessuna preferenza. Va in
     * `preferredDisplayModeId` della finestra: è una richiesta della singola finestra, diversa dal
     * cambio di Hz di sistema (che HyperOS blocca).
     */
    fun lowRefreshModeId(display: Display, atLeast60: Boolean): Int {
        val cur = display.mode
        val modes = display.supportedModes.filter {
            it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight
        }
        val pool = if (atLeast60) modes.filter { it.refreshRate >= 59f } else modes
        return pool.minByOrNull { it.refreshRate }?.modeId ?: 0
    }

    private const val TAG = "PhoneScreenLock"
}
