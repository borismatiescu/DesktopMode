package it.brm4t.desktopmode.ui

import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Vibrazione più leggera possibile (lo "scatto" di una rotella): clic del trackpad e cambio modalità.
 * Rispetta l'impostazione di sistema "Feedback aptico" e non richiede il permesso VIBRATE.
 */
fun View.lightTick() {
    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
}
