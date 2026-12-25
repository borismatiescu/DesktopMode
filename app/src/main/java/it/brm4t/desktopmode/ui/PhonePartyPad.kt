package it.brm4t.desktopmode.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.presentation.MiniAppParty
import it.brm4t.desktopmode.web.Party

/**
 * «Gioca col pad» (feste delle mini-app): chi ha il telefono usa lo stesso pad degli amici, sul
 * telefono, al posto del touchpad. Serve quando il pad ha comandi che tastiera e controller non
 * hanno (disegnare, scrivere, scegliere in segreto…).
 *
 * È la stessa pagina che vedono gli amici, aperta in un WebView su 127.0.0.1 col codice della festa:
 * prende un posto come un amico, segnato come "telefono" (la mini-app lo sa: evento `host`,
 * `players()[0].pad`). Da 127.0.0.1 la pagina è sicura per il browser: l'inclinazione va senza https.
 */
object PhonePartyPad {
    /** Festa per cui il pad è aperto (mini-app + gioco che tiene la festa); null = chiuso. */
    private var openFor by mutableStateOf<String?>(null)

    private fun partyKey(): String? =
        MiniAppParty.appId?.let { id -> "$id:${System.identityHashCode(Party.owner)}" }

    /**
     * Pad aperto sul telefono, solo per la festa in cui lo si è aperto: se la festa finisce mentre il
     * touchpad non è a schermo (monitor staccato) non si riapre da solo alla festa dopo.
     */
    var open: Boolean
        get() = openFor != null && openFor == partyKey()
        set(v) {
            openFor = if (v) partyKey() else null
        }

    /** C'è una festa di una mini-app a cui unirsi col pad. */
    val available: Boolean get() = MiniAppParty.appId != null && Party.active && Party.localUrl != null
}

@Composable
private fun PadPill(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = Color.White,
        fontSize = 12.sp,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0x99000000))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun PhonePartyPadScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val url = remember { Party.localUrl }
    // La festa finisce (o passa a Curva): si torna al touchpad.
    LaunchedEffect(PhonePartyPad.available) { if (!PhonePartyPad.available) onClose() }
    BackHandler(onBack = onClose)
    // I pad si usano in orizzontale: finché è aperto il telefono gira da solo. Come il pad del browser
    // (BrowserPadUi) lo dice anche alla sessione, se no MainActivity rimette l'orientamento salvato.
    // Barre di sistema nascoste mentre il pad è aperto (come il pad del browser): il pad è già a tutto schermo.
    DisposableEffect(Unit) {
        val activity = context as? Activity
        DesktopSession.padOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val insets = activity?.let { androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView) }
        insets?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        onDispose {
            DesktopSession.padOrientation = null
            activity?.requestedOrientation =
                if (DesktopSession.mirroring) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else DesktopSession.orientation
            insets?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF07080B))) {
        if (url != null) {
            AndroidView(
                factory = { ctx ->
                    // Contenitore: «Schermo intero» della pagina (requestFullscreen) nel WebView funziona solo se
                    // l'app mostra la vista che il WebView le passa (onShowCustomView); prima il tasto ⛶ non faceva niente.
                    val frame = android.widget.FrameLayout(ctx)
                    val web = WebView(ctx)
                    frame.addView(web, android.view.ViewGroup.LayoutParams(-1, -1))
                    web.apply {
                        // Tutto lo spazio: senza, il WebView prendeva l'altezza minima e la pagina era tagliata.
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        // Le pagine dei pad sono disegnate in px: la dimensione dei caratteri di Android non le deve ingrandire.
                        settings.textZoom = 100
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        webViewClient = WebViewClient()
                        webChromeClient = object : WebChromeClient() {
                            private var full: android.view.View? = null
                            private var callback: CustomViewCallback? = null
                            override fun onShowCustomView(view: android.view.View, cb: CustomViewCallback) {
                                full?.let { frame.removeView(it) }
                                full = view
                                callback = cb
                                frame.addView(view, android.view.ViewGroup.LayoutParams(-1, -1))
                            }
                            override fun onHideCustomView() {
                                full?.let { frame.removeView(it) }
                                full = null
                                callback?.onCustomViewHidden()
                                callback = null
                            }
                        }
                        setBackgroundColor(android.graphics.Color.rgb(7, 8, 11))
                        loadUrl(url)
                    }
                    frame
                },
                onRelease = { frame -> (frame.getChildAt(0) as? WebView)?.destroy() },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // In alto al centro, piccoli: le pagine dei pad hanno i loro pulsanti ai lati.
        // Touchpad = resti in gioco col pad (il posto resta tuo, «Torna al pad» lo riapre);
        // Esci dal pad = lasci il posto e tornano tastiera e controller (posto 0).
        androidx.compose.foundation.layout.Row(
            Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 2.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
            PadPill("✕ Touchpad", onClose)
            PadPill("Esci dal pad") {
                Party.releasePhone()
                onClose()
            }
        }
    }
}
