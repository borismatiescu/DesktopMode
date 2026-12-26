package it.brm4t.desktopmode.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import it.brm4t.desktopmode.kde.KdeConnect
import it.brm4t.desktopmode.kde.KdePairState
import it.brm4t.desktopmode.kde.KdePc

private val DialogBg = Color(0xFF1B1D22)
private val RowBg = Color(0xFF24262D)
private val Accent: Color get() = it.brm4t.desktopmode.ui.theme.Fdc.accentFill
private val Dim = Color(0xFF9AA0AA)

/**
 * Azione del tasto KDE: chiede prima il permesso per la rete locale (Android 17 e successivi),
 * poi apre la ricerca dei PC (o la finestra del PC già collegato).
 */
@Composable
fun rememberKdeOpener(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Anche se rifiutato proviamo: su alcuni telefoni la rete locale funziona lo stesso.
        KdeConnect.open()
    }
    return {
        if (KdeConnect.needsLocalNetworkPermission(context)) {
            launcher.launch(KdeConnect.LOCAL_NETWORK_PERMISSION)
        } else {
            KdeConnect.open()
        }
    }
}

/** Tre dita sul touchpad del PC: ↑ cambia finestra (Alt+Tab), ↓ menu Start (Win), ← Indietro (Alt+←). */
internal fun kdeSwipe(dir: ThreeFingerSwipe) {
    when (dir) {
        ThreeFingerSwipe.UP -> KdeConnect.windows()
        ThreeFingerSwipe.DOWN -> KdeConnect.home()
        ThreeFingerSwipe.LEFT -> KdeConnect.back()
        ThreeFingerSwipe.RIGHT -> Unit
    }
}

/** Tasto KDE accanto a Trasmetti (pagina iniziale): azzurro quando un PC è collegato. */
@Composable
fun KdeButton(modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 48.dp) {
    val open = rememberKdeOpener()
    val on = KdeConnect.connected != null
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(if (on) Accent else phoneColor(Color(0xFF1C1E24)))
            .border(1.dp, if (on) Accent else phoneColor(Color(0xFF2E3138), PhoneGlassEdge), RoundedCornerShape(height / 2))
            .clickable(onClick = open)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("KDE", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * Finestra di KDE Connect: ricerca dei PC, scelta (se più di uno), associazione con il codice
 * da confrontare sul PC, oppure lo stato del PC collegato con Scollega / Dimentica.
 */
@Composable
fun KdeConnectDialog() {
    if (!KdeConnect.dialogOpen) return
    Dialog(onDismissRequest = KdeConnect::closeDialog) {
        // Col vetro: la schermata dietro si sfoca (Android 12+) e il dialogo è un velo scuro.
        DialogGlass()
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .phoneDialogSurface(RoundedCornerShape(18.dp), DialogBg)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("KDE Connect", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
                SmallAction("Chiudi", onClick = KdeConnect::closeDialog)
            }
            val connected = KdeConnect.connected
            if (connected != null) ConnectedPanel(connected) else SearchPanel()
        }
    }
}

@Composable
private fun SearchPanel() {
    val pcs = KdeConnect.pcs
    val pairing = pcs.firstOrNull { it.id == KdeConnect.chosenId && it.pairState == KdePairState.REQUESTED }
    val fromPc = pcs.firstOrNull { it.pairState == KdePairState.REQUESTED_BY_PEER }
    when {
        pairing != null -> PairingPanel(pairing)
        fromPc != null -> IncomingPanel(fromPc)
        else -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (KdeConnect.searching) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Accent, strokeWidth = 2.dp)
                }
                Text(
                    when {
                        KdeConnect.searching -> "Cerco i PC…"
                        pcs.isEmpty() -> "Nessun PC trovato"
                        pcs.size == 1 -> "PC trovato:"
                        else -> "Scegli il PC da comandare:"
                    },
                    color = Dim,
                    fontSize = 13.sp,
                )
            }
            pcs.forEach { pc -> PcRow(pc) { KdeConnect.choose(pc.id) } }
            if (!KdeConnect.searching) {
                SmallAction("Cerca ancora", onClick = KdeConnect::search)
            }
        }
    }
    KdeConnect.message?.let { Text(it, color = Color(0xFFFFB4A9), fontSize = 13.sp) }
    Text("KDE Connect aperto sul PC, stessa Wi‑Fi", color = Color(0xFF6B7180), fontSize = 11.sp)
}

@Composable
private fun ConnectedPanel(pc: KdePc) {
    Text("Collegato a", color = Dim, fontSize = 13.sp)
    PcRow(pc, onClick = null)
    Text(
        if (KdeConnect.tvConnected) "Scegli KDE nel selettore per comandarlo" else "Touchpad e tastiera comandano il PC",
        color = Dim,
        fontSize = 12.sp,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SmallAction("Scollega", onClick = KdeConnect::disconnect)
        SmallAction("Dimentica il PC", color = Color(0xFFFF8A80), onClick = KdeConnect::forget)
    }
}

@Composable
private fun PairingPanel(pc: KdePc) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp), color = Accent, strokeWidth = 2.dp)
        Text("Accetta la richiesta su ${pc.name}", color = Color.White, fontSize = 14.sp)
    }
    pc.code?.let { CodeBox(it) }
    Text("Stesso codice sul PC", color = Dim, fontSize = 12.sp)
    SmallAction("Annulla", onClick = KdeConnect::closeDialog)
}

@Composable
private fun IncomingPanel(pc: KdePc) {
    Text("${pc.name} chiede di associarsi", color = Color.White, fontSize = 14.sp)
    pc.code?.let { CodeBox(it) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SmallAction("Accetta", color = it.brm4t.desktopmode.ui.theme.Fdc.accent) { KdeConnect.acceptFromPc(pc.id) }
        SmallAction("Rifiuta", color = Color(0xFFFF8A80), onClick = KdeConnect::closeDialog)
    }
}

@Composable
private fun CodeBox(code: String) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(phoneColor(RowBg)).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(code, color = Color.White, fontSize = 24.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PcRow(pc: KdePc, onClick: (() -> Unit)?) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(phoneColor(RowBg))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Icone disegnate (FdcIcons) al posto delle emoji, come nel resto dell'interfaccia.
        Icon(
            when (pc.type) {
                "laptop" -> FdcIcons.Laptop
                "phone", "tablet" -> FdcIcons.Phone
                "tv" -> FdcIcons.Tv
                else -> FdcIcons.Monitor
            },
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(24.dp),
        )
        Box(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(pc.name, color = Color.White, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (pc.paired) "Associato" else "Da associare",
                color = if (pc.paired) Color(0xFF8BD17C) else Dim,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun SmallAction(label: String, color: Color = it.brm4t.desktopmode.ui.theme.Fdc.accent, onClick: () -> Unit) {
    Text(
        label,
        color = color,
        fontSize = 14.sp,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(8.dp),
    )
}
