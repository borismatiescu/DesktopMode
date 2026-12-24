package it.brm4t.desktopmode.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import it.brm4t.desktopmode.kde.KdeConnect
import it.brm4t.desktopmode.web.H264Stream
import it.brm4t.desktopmode.web.WebFps
import it.brm4t.desktopmode.web.WebQuality
import it.brm4t.desktopmode.web.WebRes
import it.brm4t.desktopmode.web.WebShare
import it.brm4t.desktopmode.web.WebShareAuth

private val DialogBg = Color(0xFF1B1D22)
private val RowBg = Color(0xFF24262D)
private val Dim = Color(0xFF9AA0AA)
private val Danger = Color(0xFFFF8A80)
private val Link: Color get() = it.brm4t.desktopmode.ui.theme.Fdc.accent

/**
 * Tasto Trasmetti: scelta fra schermo wireless (pannello Trasmetti di Android) e browser web.
 * "Browser web" apre prima le scelte del video ([WebShareDialog]), poi si preme Avvia.
 */
@Composable
fun CastChoiceDialog(open: Boolean, onDismiss: () -> Unit, onWireless: () -> Unit) {
    val context = LocalContext.current
    if (!open) return
    Dialog(onDismissRequest = onDismiss) {
        // Col vetro: la schermata dietro si sfoca (Android 12+) e il dialogo è un velo scuro.
        DialogGlass()
        Column(
            Modifier
                .fillMaxWidth()
                .phoneDialogSurface(RoundedCornerShape(18.dp), DialogBg)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Trasmetti", color = Color.White, fontSize = 17.sp)
            ChoiceRow(FdcIcons.Cast, "Schermo wireless", "TV o monitor Miracast / Chromecast") {
                onDismiss()
                onWireless()
            }
            ChoiceRow(FdcIcons.Globe, "Browser web", "PC, tablet o telefono sulla stessa rete Wi‑Fi") {
                onDismiss()
                WebShare.openSetup(context)
            }
        }
    }
}

@Composable
private fun ChoiceRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    // Riga di vetro (velo e bordo chiaro come le altre superfici del telefono) con l'icona in un
    // riquadro d'accento; prima emoji 📺 🌐 su un grigio pieno.
    Row(
        Modifier
            .fillMaxWidth()
            .phoneSurface(RoundedCornerShape(12.dp), RowBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(it.brm4t.desktopmode.ui.theme.Fdc.accentFill.copy(alpha = 0.35f)),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Box(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 15.sp)
            Text(subtitle, color = Dim, fontSize = 12.sp)
        }
        androidx.compose.material3.Icon(FdcIcons.Forward, contentDescription = null, tint = Dim, modifier = Modifier.size(16.dp))
    }
}

/**
 * Finestra della condivisione nel browser. Prima dell'avvio: scelte del video e dell'audio, Avvia.
 * Durante: indirizzo, codice, QR, le stesse scelte (si applicano subito), browser ricordati, Ferma.
 * Si apre da Trasmetti → "Browser web", dall'icona Trasmetti del trackpad e dalla notifica; si
 * chiude da sola quando un browser si collega.
 * Il lanciatore del permesso sta fuori dalla finestra: chiudendola non si perde la risposta.
 */
@Composable
fun WebShareDialog() {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Anche se rifiutato proviamo: su alcuni telefoni la rete locale funziona lo stesso.
        WebShare.start(context)
    }
    if (!WebShare.dialogOpen) return
    LaunchedEffect(Unit) { WebShare.refreshAddress() }
    Dialog(onDismissRequest = { WebShare.dialogOpen = false }) {
        DialogGlass()
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .phoneDialogSurface(RoundedCornerShape(18.dp), DialogBg)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Desktop nel browser", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
                Action("Chiudi") { WebShare.dialogOpen = false }
            }
            if (WebShare.active) ActivePanel() else {
                VideoSettings()
                AudioRow()
                WebShare.message?.let { Text(it, color = Danger, fontSize = 13.sp) }
                StartButton {
                    if (KdeConnect.needsLocalNetworkPermission(context)) {
                        launcher.launch(KdeConnect.LOCAL_NETWORK_PERMISSION)
                    } else {
                        WebShare.start(context)
                    }
                }
            }
            BrowsersList()
        }
    }
}

@Composable
private fun ActivePanel() {
    val address = WebShare.address
    if (address == null) {
        Text(
            "Il telefono non è collegato a una rete Wi‑Fi: collegalo, oppure attiva l'hotspot e collega lì l'altro dispositivo.",
            color = Danger,
            fontSize = 13.sp,
        )
        Action("Riprova") { WebShare.refreshAddress() }
    } else {
        Text("Apri il browser sull'altro dispositivo (stessa Wi‑Fi) e scrivi:", color = Dim, fontSize = 13.sp)
        BigBox("$address/${WebShare.code}", 20.sp)
        Text("oppure scrivi solo l'indirizzo e poi il codice:", color = Dim, fontSize = 12.sp)
        BigBox(WebShare.code, 32.sp, letterSpacing = true)
        WebShare.qrUrl?.let { url ->
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                QrCode(url, Modifier.size(180.dp))
            }
            Text(
                "Da un telefono o tablet: inquadra il codice QR",
                color = Dim,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    Text(
        when (val n = WebShare.viewers) {
            0 -> "In attesa di un browser…"
            1 -> "1 browser collegato"
            else -> "$n browser collegati"
        },
        color = if (WebShare.viewers > 0) Color(0xFF8BD17C) else Dim,
        fontSize = 13.sp,
    )
    VideoSettings()
    AudioRow()
    WebShare.message?.let { Text(it, color = Danger, fontSize = 13.sp) }
    Action("Ferma la condivisione", color = Danger) { WebShare.stop() }
}

private val Experimental = Color(0xFFFFC46B)

/**
 * Scelte del video: risoluzione massima, fps e qualità. Le voci sperimentali (4K, 120 fps) sono
 * solo per prove; quelle che l'encoder del telefono dichiara di non reggere restano grigie.
 * Durante la condivisione si applicano subito (nuovo encoder, al massimo un attimo di nero).
 */
@Composable
private fun VideoSettings() {
    val v = WebShare.video
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(phoneColor(RowBg))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Video nel browser", color = Color.White, fontSize = 14.sp)
        OptionLine(
            title = "Risoluzione max",
            options = WebRes.entries.map { r ->
                Opt(r.label, r.experimental, H264Stream.supports(r.longSide, r.shortSide, 30))
            },
            selected = v.res.ordinal,
        ) { WebShare.changeVideo(v.copy(res = WebRes.entries[it])) }
        OptionLine(
            title = "Fotogrammi al secondo",
            options = WebFps.entries.map { f ->
                Opt("${f.fps}", f.experimental, H264Stream.supports(v.res.longSide, v.res.shortSide, f.fps))
            },
            selected = v.fps.ordinal,
        ) { WebShare.changeVideo(v.copy(fps = WebFps.entries[it])) }
        OptionLine(
            title = "Qualità",
            options = WebQuality.entries.map { Opt(it.label, false, true) },
            selected = v.quality.ordinal,
        ) { WebShare.changeVideo(v.copy(quality = WebQuality.entries[it])) }
        // Spiegazioni sotto, solo quando servono.
        if (v.res.experimental || v.fps.experimental) {
            Text(
                "Sperimentale: solo per prove (scalda e consuma molto, non tutti i browser lo reggono)",
                color = Experimental,
                fontSize = 11.sp,
            )
        }
        if (!H264Stream.supports(v.res.longSide, v.res.shortSide, v.fps.fps)) {
            Text(
                "Il telefono dichiara di non reggere ${v.res.label} a ${v.fps.fps} fps: si proverà lo stesso, al massimo scende a 30",
                color = Danger,
                fontSize = 11.sp,
            )
        }
        if (WebShare.active && WebShare.displayRefresh in 1 until v.fps.fps) {
            Text(
                "Lo schermo del browser è nato a ${WebShare.displayRefresh} Hz: i ${v.fps.fps} fps valgono dal prossimo avvio",
                color = Dim,
                fontSize = 11.sp,
            )
        }
        Text(
            WebShare.streamInfo?.let { "Ora: $it" }
                ?: "La risoluzione segue la finestra del browser, senza superare quella scelta",
            color = if (WebShare.streamInfo != null) Color(0xFF8BD17C) else Dim,
            fontSize = 11.sp,
        )
    }
}

private class Opt(val label: String, val experimental: Boolean, val supported: Boolean)

/** Una riga di scelte a pillole (titolo sopra). */
@Composable
private fun OptionLine(title: String, options: List<Opt>, selected: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = Dim, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEachIndexed { i, o ->
                val on = i == selected
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (on) it.brm4t.desktopmode.ui.theme.Fdc.accentFill.copy(alpha = 0.55f)
                            else Color.White.copy(alpha = 0.06f),
                        )
                        .clickable { onSelect(i) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            o.label,
                            color = when {
                                !o.supported -> Dim.copy(alpha = 0.6f)
                                on -> Color.White
                                else -> Color(0xFFD5D8DE)
                            },
                            fontSize = 14.sp,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        )
                        if (o.experimental) Text("sperimentale", color = Experimental, fontSize = 9.sp)
                    }
                }
            }
        }
    }
}

/** Tasto grande per partire (le scelte sono sopra). */
@Composable
private fun StartButton(onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(it.brm4t.desktopmode.ui.theme.Fdc.accentFill)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("Avvia la condivisione", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

/** Interruttore "Audio nel browser": acceso chiede il consenso di Android (a ogni avvio). */
@Composable
private fun AudioRow() {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(phoneColor(RowBg))
            .clickable { WebShare.setAudio(!WebShare.audioWanted) }
            .padding(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Audio nel browser", color = Color.White, fontSize = 14.sp)
            Text(
                when {
                    WebShare.audioActive -> "Attivo: si sente dopo il primo clic nella pagina"
                    WebShare.audioWanted -> "In attesa del consenso di Android"
                    else -> "Chiede il consenso a ogni avvio"
                },
                color = if (WebShare.audioActive) Color(0xFF8BD17C) else Dim,
                fontSize = 11.sp,
            )
        }
        Switch(checked = WebShare.audioWanted, onCheckedChange = { WebShare.setAudio(it) })
    }
}

/**
 * Permesso del microfono (Android lo richiede per catturare l'audio riprodotto) e finestra di
 * consenso "registrazione dello schermo". Sempre presente in MainActivity: parte quando
 * [WebShare.needsAudioConsent] diventa vero.
 */
@Composable
fun WebShareAudioConsent() {
    val context = LocalContext.current
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        WebShare.onAudioConsent(context, r.resultCode, r.data)
    }
    val captureIntent = {
        val mpm = context.getSystemService(MediaProjectionManager::class.java)
        // Android 14+: solo lo schermo intero (con "una sola app" si catturerebbe l'audio di quella app).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            runCatching { capture.launch(captureIntent()) }
                .onFailure { WebShare.onAudioDenied("Finestra di consenso non disponibile") }
        } else {
            WebShare.onAudioDenied("Senza il permesso del microfono Android non lascia catturare l'audio")
        }
    }
    val needed = WebShare.needsAudioConsent
    LaunchedEffect(needed) {
        if (!needed) return@LaunchedEffect
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            runCatching { capture.launch(captureIntent()) }
                .onFailure { WebShare.onAudioDenied("Finestra di consenso non disponibile") }
        } else {
            mic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

@Composable
private fun BrowsersList() {
    val list = WebShareAuth.browsers
    if (list.isEmpty()) return
    Text("Browser ricordati (entrano senza codice)", color = Dim, fontSize = 13.sp)
    list.forEach { b ->
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(phoneColor(RowBg))
                .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(b.name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "Ultimo accesso " + DateUtils.getRelativeTimeSpanString(b.lastSeen),
                    color = Dim,
                    fontSize = 11.sp,
                )
            }
            Action("Togli", color = Danger) { WebShareAuth.revoke(b.hash) }
        }
    }
}

@Composable
private fun BigBox(text: String, size: androidx.compose.ui.unit.TextUnit, letterSpacing: Boolean = false) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(phoneColor(RowBg)).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = Color.White,
            fontSize = size,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            letterSpacing = if (letterSpacing) 8.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Action(label: String, color: Color = Link, onClick: () -> Unit) {
    Text(
        label,
        color = color,
        fontSize = 14.sp,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(8.dp),
    )
}
