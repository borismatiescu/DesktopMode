package it.brm4t.desktopmode.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import it.brm4t.desktopmode.R
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.desktop.PhonePointer

/*
 * Telefono come puntatore col giroscopio: le parti comuni alla pagina col monitor (TrackpadScreen)
 * e a quella col solo PC KDE (HomeTouchpad), così il puntatore funziona in tutte e due come
 * quello dell'orologio.
 */

/**
 * Accende il giroscopio quando l'opzione è abilitata, l'icona è accesa e c'è qualcosa da muovere
 * ([connected]: monitor o PC KDE). Acceso con la pagina in primo piano, anche con lo schermo
 * bloccato nero; in background si spegne (batteria), ma non se ci va perché si è spento lo schermo.
 */
@Composable
internal fun PhonePointerEffect(connected: Boolean) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val active = connected && DisplaySettings.phonePointerEnabled && DisplaySettings.phonePointerOn
    @Suppress("DEPRECATION")
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(active, lifecycle) {
        val pointer = PhonePointer
        if (!active) return@DisposableEffect onDispose {}
        pointer.onClickFeedback = { hostView.lightTick() }
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> pointer.start(context)
                Lifecycle.Event.ON_STOP -> if (power?.isInteractive != false) pointer.stop()
                else -> Unit
            }
        }
        // Con l'Activity già avviata arriva subito ON_START: il sensore parte.
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            pointer.stop()
            pointer.onClickFeedback = null
        }
    }
}

/**
 * Dito appoggiato sul touchpad: il puntatore col giroscopio si ferma (come sull'orologio), così il
 * tocco è preciso. Solo osservazione (passaggio Initial, niente consumato): i gesti sotto non cambiano.
 */
internal fun Modifier.phonePointerTouchWatch(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        PhonePointer.touching = true
        try {
            do {
                val e = awaitPointerEvent(PointerEventPass.Initial)
            } while (e.changes.any { c -> c.pressed })
        } finally {
            PhonePointer.touching = false
        }
    }
}

/** Icona in alto a destra del touchpad (se abilitata nelle Impostazioni): acceso = blu, come ♪. */
@Composable
internal fun PhonePointerButton(modifier: Modifier = Modifier) {
    if (!DisplaySettings.phonePointerEnabled) return
    val on = DisplaySettings.phonePointerOn
    Box(
        modifier
            .padding(8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (on) phoneAccent() else phoneColor(Color(0xFF1C1E24)))
            .clickable { DisplaySettings.choosePhonePointerOn(!on) }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_phone_pointer),
            contentDescription = "Telefono come puntatore",
            tint = if (on) Color.White else Color(0xFFB0B4BC),
            modifier = Modifier.size(20.dp),
        )
    }
}
