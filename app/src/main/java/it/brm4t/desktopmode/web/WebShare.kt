package it.brm4t.desktopmode.web

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.content.SharedPreferences
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.hardware.display.VirtualDisplayConfig
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.brm4t.desktopmode.desktop.DesktopKeepAliveService

/**
 * Trasmetti → "Browser web": il desktop si vede nel browser di un altro dispositivo della stessa rete.
 *
 * Lo schermo è uno schermo virtuale privato dell'app, di tipo "presentazione": per il resto
 * dell'app è un monitor come gli altri (MainActivity ci apre la plancia, il telefono fa da
 * trackpad). Quello che vi si disegna entra direttamente nell'encoder H.264 hardware
 * ([H264Stream]) e va ai browser via WebSocket ([WebShareServer]).
 *
 * Lo schermo nasce quando il primo browser autorizzato si collega, con le proporzioni della sua
 * finestra (al massimo la risoluzione scelta in [video], con fps e qualità scelti lì). Senza nessun browser collegato l'encoder si ferma (niente consumo)
 * ma lo schermo, con le finestre aperte, resta finché non si preme Ferma.
 */
object WebShare {
    private const val TAG = "FDC-Web"
    const val DISPLAY_NAME = "Browser web"
    private const val PREFS = "web_share"
    private const val KEY_AUDIO = "audio"
    private const val KEY_RES = "video_res"
    private const val KEY_FPS = "video_fps"
    private const val KEY_QUALITY = "video_quality"

    /** Il browser cambia misura (finestra trascinata): aspettiamo che si fermi prima di rifare lo schermo. */
    private const val RESIZE_DELAY_MS = 800L

    var active by mutableStateOf(false)
        private set
    var code by mutableStateOf("")
        private set

    /** Indirizzo da scrivere nel browser, senza "http://" (es. 192.168.1.37:8080). */
    var address by mutableStateOf<String?>(null)
        private set
    var viewers by mutableIntStateOf(0)
        private set

    /** Finestra con codice, indirizzo e QR sul telefono. */
    var dialogOpen by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)

    /** Risoluzione massima, fps e qualità (ricordati; si cambiano anche durante la condivisione). */
    var video by mutableStateOf(WebVideoSettings())
        private set

    /** Quello che sta andando davvero ai browser (es. "1920×1080 · 30 fps · 6,2 Mbit/s"), null se fermo. */
    var streamInfo by mutableStateOf<String?>(null)
        private set

    /**
     * Frequenza chiesta per lo schermo virtuale quando è nato: non si cambia dopo, quindi
     * passando a 120 fps durante la condivisione vale dal prossimo avvio.
     */
    var displayRefresh by mutableIntStateOf(0)
        private set

    // --- Audio (facoltativo): serve il consenso "registrazione dello schermo" a ogni avvio ---

    /** Interruttore "Audio nel browser" (ricordato). */
    var audioWanted by mutableStateOf(false)
        private set

    /** L'audio sta andando ai browser. */
    var audioActive by mutableStateOf(false)
        private set

    /** Da chiedere: permesso del microfono e consenso di Android (li lancia WebShareAudioConsent). */
    var needsAudioConsent by mutableStateOf(false)
        private set

    /** Consenso dato, in attesa che il servizio sia in primo piano col tipo "mediaProjection". */
    private var pendingGrant: Pair<Int, Intent>? = null
    private var projection: MediaProjection? = null
    private var aac: AacStream? = null

    /** Il servizio in primo piano deve avere anche il tipo "mediaProjection". */
    val projectionInUse: Boolean get() = pendingGrant != null || projection != null

    private var appContext: Context? = null
    private var server: WebShareServer? = null
    private var virtualDisplay: VirtualDisplay? = null
    @Volatile private var stream: H264Stream? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val main = Handler(Looper.getMainLooper())

    private var curW = 0
    private var curH = 0
    private var curDpi = 0
    private var pendingResize: Runnable? = null

    /**
     * Cambio di misura dello schermo del browser (es. schermo intero). Android chiude da solo la
     * plancia di uno schermo che cambia misura, e MainActivity lo tratterebbe come un monitor
     * scollegato (finestre spostate altrove, desktop senza plancia): prima la toglie lei,
     * come per il cambio di densità, e dopo la riapre con le finestre al loro posto.
     */
    interface ResizeHooks {
        fun beforeResize(displayId: Int)
        fun afterResize(displayId: Int)
    }

    var resizeHooks: ResizeHooks? = null

    val displayId: Int? get() = virtualDisplay?.display?.displayId

    fun isWebDisplay(d: Display?): Boolean = d != null && virtualDisplay != null && d.displayId == displayId

    /** Indirizzo completo col codice (per il QR): chi lo inquadra entra senza scrivere nulla. */
    val qrUrl: String? get() = address?.let { "http://$it/$code" }

    fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun prefs(): SharedPreferences? =
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Tasto Trasmetti → "Browser web": la finestra con le scelte (risoluzione, fps, qualità, audio)
     * e il tasto Avvia; se la condivisione è già attiva mostra codice e scelte.
     */
    fun openSetup(context: Context) {
        loadPrefs(context)
        if (active) refreshAddress() else message = null
        dialogOpen = true
    }

    private fun loadPrefs(context: Context) {
        val app = context.applicationContext
        appContext = app
        WebShareAuth.init(app)
        val p = prefs() ?: return
        // Audio acceso di default: chi non lo vuole spegne l'interruttore (e resta spento).
        audioWanted = p.getBoolean(KEY_AUDIO, true)
        val d = WebVideoSettings()
        video = WebVideoSettings(
            res = WebRes.entries.firstOrNull { it.name == p.getString(KEY_RES, null) } ?: d.res,
            fps = WebFps.entries.firstOrNull { it.name == p.getString(KEY_FPS, null) } ?: d.fps,
            quality = WebQuality.entries.firstOrNull { it.name == p.getString(KEY_QUALITY, null) } ?: d.quality,
        )
    }

    /** Nuove scelte del video: salvate e, se si sta trasmettendo, applicate subito. */
    fun changeVideo(settings: WebVideoSettings) {
        if (settings == video) return
        video = settings
        prefs()?.edit()
            ?.putString(KEY_RES, settings.res.name)
            ?.putString(KEY_FPS, settings.fps.name)
            ?.putString(KEY_QUALITY, settings.quality.name)
            ?.apply()
        if (!active || virtualDisplay == null) return
        val mainViewer = server?.mainViewer() ?: return
        val size = WebShareVideo.sizeFor(mainViewer.width, mainViewer.height, mainViewer.cssWidth, settings.res)
        if (size.w != curW || size.h != curH || size.dpi != curDpi) {
            // Cambia la misura: nuovo encoder insieme al ridimensionamento (che usa già le scelte nuove).
            scheduleResize(size.w, size.h, size.dpi)
        } else if (stream != null) {
            // Stessa misura, altri fps o qualità: basta cambiare encoder, lo schermo resta com'è.
            val old = stream
            val st = newStream(curW, curH) ?: return
            virtualDisplay?.surface = st.surface
            stream = st
            old?.release()
        }
    }

    fun start(context: Context) {
        val app = context.applicationContext
        loadPrefs(app)
        if (active) {
            refreshAddress()
            dialogOpen = true
            return
        }
        val s = WebShareServer.start(app)
        if (s == null) {
            message = "Non riesco ad aprire il collegamento: rete non disponibile"
            dialogOpen = true
            return
        }
        server = s
        code = WebShareAuth.newCode()
        refreshAddress()
        // Wi‑Fi senza risparmio energetico mentre si trasmette: altrimenti il video va a scatti.
        wifiLock = LanNet.lowLatencyLock(app, "fdc:webshare")
        message = null
        active = true
        dialogOpen = true
        DesktopKeepAliveService.update(app, true)
        if (audioWanted) needsAudioConsent = true
    }

    /** Ferma tutto: i browser vedono "condivisione terminata", lo schermo virtuale sparisce. */
    fun stop(reason: String? = null) {
        if (!active) return
        stopAudio()
        needsAudioConsent = false
        active = false
        viewers = 0
        pendingResize?.let { main.removeCallbacks(it) }
        pendingResize = null
        server?.stop()
        server = null
        stream?.release()
        stream = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { wifiLock?.release() }
        wifiLock = null
        code = ""
        streamInfo = null
        displayRefresh = 0
        message = reason
        if (reason == null) dialogOpen = false
        appContext?.let { DesktopKeepAliveService.update(it, false) }
    }

    // ------------------------------------------------------------------ Audio

    /** Interruttore della finestra: acceso con la condivisione attiva chiede subito il consenso. */
    fun setAudio(on: Boolean) {
        audioWanted = on
        prefs()?.edit()?.putBoolean(KEY_AUDIO, on)?.apply()
        if (on) {
            if (active && !projectionInUse) needsAudioConsent = true
        } else {
            needsAudioConsent = false
            stopAudio()
        }
    }

    /** Permesso del microfono rifiutato: Android non lascia catturare l'audio senza. */
    fun onAudioDenied(reason: String) {
        needsAudioConsent = false
        // Interruttore spento solo per ora: la scelta salvata resta, al prossimo avvio si richiede.
        audioWanted = false
        message = reason
    }

    /** Risposta alla finestra di consenso di Android. */
    fun onAudioConsent(context: Context, resultCode: Int, data: Intent?) {
        needsAudioConsent = false
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            audioWanted = false
            message = "Audio non consentito: il browser riceve solo l'immagine"
            return
        }
        if (!active) return
        message = null
        pendingGrant = resultCode to data
        // Il servizio si ripubblica col tipo "mediaProjection" e poi chiama onProjectionForeground.
        DesktopKeepAliveService.update(context, true)
    }

    /**
     * Chiamato dal servizio appena è in primo piano col tipo "mediaProjection": solo da qui
     * Android concede la cattura (altrimenti SecurityException).
     */
    fun onProjectionForeground(service: Context) {
        val (code, data) = pendingGrant ?: return
        pendingGrant = null
        if (!active) return
        val mpm = service.getSystemService(MediaProjectionManager::class.java)
        val p = runCatching { mpm.getMediaProjection(code, data) }
            .onFailure { Log.w(TAG, "Cattura non concessa", it) }
            .getOrNull()
        if (p == null) {
            message = "Android non ha concesso la cattura dell'audio"
            appContext?.let { DesktopKeepAliveService.update(it, true) }
            return
        }
        // Fermata da fuori (chip "Interrompi condivisione" di Android): l'audio si spegne, l'immagine resta.
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = onMain { if (projection === p) stopAudio() }
        }, main)
        projection = p
        val stream = AacStream(
            p,
            onConfig = { asc ->
                // [3][AudioSpecificConfig]
                val msg = ByteArray(1 + asc.size)
                msg[0] = 3
                System.arraycopy(asc, 0, msg, 1, asc.size)
                server?.broadcastAudioConfig(msg)
            },
            onFrame = { data, ptsUs ->
                // [4][tempo in µs, 8 byte][pacchetto AAC]
                val msg = ByteArray(9 + data.size)
                msg[0] = 4
                for (i in 0 until 8) msg[1 + i] = (ptsUs shr (8 * (7 - i))).toByte()
                System.arraycopy(data, 0, msg, 9, data.size)
                server?.broadcastAudio(msg)
            },
        )
        aac = stream
        stream.start()
        audioActive = true
    }

    /** Il servizio non è riuscito a mettersi in primo piano col tipo "mediaProjection". */
    fun onProjectionForegroundFailed() {
        pendingGrant = null
        message = "Android non ha concesso la cattura dell'audio"
    }

    private fun stopAudio() {
        aac?.release()
        aac = null
        val p = projection
        projection = null
        pendingGrant = null
        runCatching { p?.stop() }
        if (audioActive) {
            audioActive = false
            server?.audioOff()
        }
        // Il servizio torna senza il tipo "mediaProjection" (via l'icona di cattura).
        if (active) appContext?.let { DesktopKeepAliveService.update(it, true) }
    }

    fun refreshAddress() {
        val port = server?.port ?: return
        address = LanNet.address(port)
    }

    fun requestKeyFrame() {
        stream?.requestKeyFrame()
    }

    /** Un browser revocato dalla lista: se sta guardando viene scollegato. */
    fun disconnectRevoked() {
        server?.disconnectWhere { !WebShareAuth.isKnownHash(it.tokenHash) }
    }

    /** Un browser si è collegato, scollegato o ha cambiato misura (dai thread del server). */
    fun onViewersChanged(s: WebShareServer) = onMain {
        if (s !== server || !active) return@onMain
        viewers = s.viewerCount()
        if (viewers == 0) {
            pauseEncoder()
            return@onMain
        }
        val mainViewer = s.mainViewer() ?: return@onMain
        val (w, h, dpi) = WebShareVideo.sizeFor(mainViewer.width, mainViewer.height, mainViewer.cssWidth, video.res)
        when {
            virtualDisplay == null -> createDisplay(w, h, dpi)
            stream == null -> resumeEncoder()
        }
        if (virtualDisplay != null && (w != curW || h != curH || dpi != curDpi)) scheduleResize(w, h, dpi)
    }

    // ------------------------------------------------------------------ Schermo ed encoder

    private fun createDisplay(w: Int, h: Int, dpi: Int) {
        val app = appContext ?: return
        val st = newStream(w, h) ?: run {
            message = "Il telefono non riesce a comprimere il video a ${w}×$h"
            return
        }
        val dm = app.getSystemService(DisplayManager::class.java)
        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        // Frequenza dello schermo: di serie 60; per i 120 fps (sperimentali) va chiesta alla
        // nascita (Android 14+), dopo non si cambia più.
        val refresh = maxOf(60, video.fps.fps)
        val vd = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && refresh > 60) {
                val config = VirtualDisplayConfig.Builder(DISPLAY_NAME, w, h, dpi)
                    .setFlags(flags)
                    .setSurface(st.surface)
                    .setRequestedRefreshRate(refresh.toFloat())
                    .build()
                dm.createVirtualDisplay(config, null, null)
            } else {
                dm.createVirtualDisplay(DISPLAY_NAME, w, h, dpi, st.surface, flags)
            }
        }
            .onFailure { Log.w(TAG, "Schermo virtuale non creato", it) }
            .getOrNull()
        if (vd == null) {
            st.release()
            message = "Non riesco a creare lo schermo per il browser"
            return
        }
        virtualDisplay = vd
        displayRefresh = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) refresh else 60
        stream = st
        curW = w
        curH = h
        curDpi = dpi
        // Il collegamento ora c'è: la finestra col codice non serve più (resta nella notifica).
        dialogOpen = false
    }

    private fun scheduleResize(w: Int, h: Int, dpi: Int) {
        pendingResize?.let { main.removeCallbacks(it) }
        val r = Runnable {
            pendingResize = null
            val vd = virtualDisplay ?: return@Runnable
            val old = stream
            val st = newStream(w, h) ?: return@Runnable
            val id = displayId
            id?.let { resizeHooks?.beforeResize(it) }
            vd.resize(w, h, dpi)
            vd.surface = st.surface
            id?.let { resizeHooks?.afterResize(it) }
            stream = st
            old?.release()
            curW = w
            curH = h
            curDpi = dpi
        }
        pendingResize = r
        main.postDelayed(r, RESIZE_DELAY_MS)
    }

    /** Nessun browser collegato: l'encoder si ferma, lo schermo (con le finestre) resta. */
    private fun pauseEncoder() {
        val vd = virtualDisplay ?: return
        vd.surface = null
        stream?.release()
        stream = null
        streamInfo = null
    }

    private fun resumeEncoder() {
        val vd = virtualDisplay ?: return
        val st = newStream(curW, curH) ?: return
        vd.surface = st.surface
        stream = st
    }

    /**
     * Encoder per [w]×[h] con gli fps e la qualità scelti. Se il telefono non ce la fa a quegli fps
     * si riprova a 30 (con un avviso): meglio un'immagine più lenta che nessuna immagine.
     */
    private fun newStream(w: Int, h: Int): H264Stream? {
        val wanted = video.fps.fps
        val st = encoder(w, h, wanted) ?: if (wanted > 30) encoder(w, h, 30) else null
        if (st == null) {
            streamInfo = null
            return null
        }
        if (st.fps < wanted) message = "Il telefono non regge $wanted fps a ${w}×$h: uso 30 fps"
        else if (message?.contains(" fps a ") == true) message = null
        WebShareServer.maxQueueBytes = WebShareVideo.maxQueueBytes(st.bitRate)
        streamInfo = WebShareVideo.describe(w, h, st.fps, st.bitRate)
        Log.i(TAG, "Encoder ${streamInfo}")
        return st
    }

    private fun encoder(w: Int, h: Int, fps: Int): H264Stream? = H264Stream.create(
        w,
        h,
        fps,
        H264Stream.clampBitRate(WebShareVideo.bitRate(w, h, fps, video.quality)),
        onConfig = { st, csd ->
            // [1][larghezza 2][altezza 2][SPS/PPS in formato Annex-B]
            val msg = ByteArray(5 + csd.size)
            msg[0] = 1
            msg[1] = (st.width shr 8).toByte()
            msg[2] = st.width.toByte()
            msg[3] = (st.height shr 8).toByte()
            msg[4] = st.height.toByte()
            System.arraycopy(csd, 0, msg, 5, csd.size)
            server?.broadcastConfig(msg)
        },
        onFrame = { data, ptsUs, key ->
            // [2][1 = fotogramma completo][tempo in µs, 8 byte][fotogramma in formato Annex-B]
            val msg = ByteArray(10 + data.size)
            msg[0] = 2
            msg[1] = if (key) 1 else 0
            for (i in 0 until 8) msg[2 + i] = (ptsUs shr (8 * (7 - i))).toByte()
            System.arraycopy(data, 0, msg, 10, data.size)
            server?.broadcastFrame(msg, key)
        },
    )

}

/** Tasto "Ferma" della notifica. */
class WebShareStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WebShare.stop()
    }
}
