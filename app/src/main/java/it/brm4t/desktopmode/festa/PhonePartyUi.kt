package it.brm4t.desktopmode.festa

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.ui.QrCode
import it.brm4t.desktopmode.ui.phoneBackdrop
import it.brm4t.desktopmode.ui.theme.Fdc
import it.brm4t.desktopmode.web.Party
import kotlinx.coroutines.launch

private val CardBg = Color(0xFF17191E)
private val Muted = Color(0xFF9AA0AA)
private val Danger = Color(0xFFFFB4AB)

/**
 * Schermata della festa: sala d'attesa (QR, giocatori, elenco dei giochi) o gioco a schermo intero.
 * [onLeave] = esce dalla schermata (la festa resta aperta finché non si preme «Chiudi la festa»).
 */
@Composable
fun PhonePartyScreen(onLeave: () -> Unit) {
    var askClose by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().phoneBackdrop()) {
        val g = PhoneParty.game
        if (g == null) {
            BackHandler { askClose = true }
            PartyLobby(onClose = { askClose = true })
        } else {
            PartyGamePlaceholder(g)
        }
    }
    if (askClose) {
        AlertDialog(
            onDismissRequest = { askClose = false },
            title = { Text("Chiudere la festa?") },
            text = { Text("Gli amici vedranno «La festa è finita». Se la lasci aperta resta accesa anche uscendo da qui (notifica «Festa sul telefono»).") },
            confirmButton = {
                TextButton(onClick = {
                    askClose = false
                    PhoneParty.close()
                    onLeave()
                }) { Text("Chiudi la festa", color = Danger) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        askClose = false
                        onLeave()
                    }) { Text("Lasciala aperta") }
                    TextButton(onClick = { askClose = false }) { Text("Annulla") }
                }
            },
        )
    }
}

/** Passo provvisorio: il WebView del gioco arriva col passo 4. */
@Composable
private fun PartyGamePlaceholder(g: PhoneGame) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BackHandler { scope.launch { PhoneParty.selectGame(context, null) } }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(g.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text("Gli amici vedono già il gioco.", color = Muted, fontSize = 14.sp)
        PartyButton("Cambia gioco") { scope.launch { PhoneParty.selectGame(context, null) } }
    }
}

@Composable
private fun PartyLobby(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var games by remember { mutableStateOf<List<PhoneGame>?>(null) }
    LaunchedEffect(Unit) { games = PhoneParty.loadGames(context) }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🎉 Festa", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            PartyButton("Chiudi", danger = true, onClick = onClose)
        }
        PhoneParty.error?.let { err ->
            PartyCard {
                Text(err, color = Fdc.Warning, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!PhoneParty.active) PartyButton("Riprova") { PhoneParty.open(context) }
                    PartyButton("OK", primary = false) { PhoneParty.clearError() }
                }
            }
        }
        if (PhoneParty.active) {
            PartyCard { PartyInvite(qrSize = 132.dp) }
            PartyCard { PartyPlayers() }
        }
        Text("Scegli un gioco", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        val list = games
        when {
            list == null -> Text("Lettura…", color = Muted, fontSize = 13.sp)
            list.isEmpty() -> Text("Nessun gioco da telefono: installane uno dall'app Mini-app.", color = Muted, fontSize = 13.sp)
            else -> list.forEach { g ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1E24))
                        .clickable(enabled = PhoneParty.active) { scope.launch { PhoneParty.selectGame(context, g) } }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(Color(0xFF2A2D34)), contentAlignment = Alignment.Center) {
                        g.icon?.let { Image(remember(it) { it.asImageBitmap() }, contentDescription = null, modifier = Modifier.size(44.dp)) }
                            ?: Text("🎲", fontSize = 20.sp)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(g.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        val extra = listOfNotNull(g.description, if (g.appId != null) "mini-app installata" else null).joinToString(" · ")
                        if (extra.isNotEmpty()) Text(extra, color = Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Text(
            "Gli amici devono essere sulla stessa rete Wi‑Fi del telefono. Senza Wi‑Fi accendi l'hotspot del telefono e falli collegare lì.",
            color = Muted, fontSize = 12.sp,
        )
    }
}

/** QR + indirizzo + codice + «Copia link» (sala d'attesa e «Invita» del menu). */
@Composable
internal fun PartyInvite(qrSize: Dp, vertical: Boolean = false) {
    val context = LocalContext.current
    val url = Party.qrUrl
    if (url == null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Nessuna rete", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Collega il telefono al Wi‑Fi, oppure accendi l'hotspot: gli amici si collegano all'hotspot e poi inquadrano il QR.",
                color = Muted, fontSize = 13.sp,
            )
            PartyButton("Apri hotspot") { openHotspotSettings(context) }
        }
        return
    }
    val text: @Composable () -> Unit = {
        Column(
            verticalArrangement = Arrangement.spacedBy(3.dp),
            horizontalAlignment = if (vertical) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Text("Inquadra il QR, oppure apri", color = Muted, fontSize = 12.sp)
            Text(Party.shortUrl.orEmpty(), color = Color.White, fontSize = 15.sp, fontFamily = FontFamily.Monospace)
            Text("e scrivi il codice", color = Muted, fontSize = 12.sp)
            Text(
                Party.code, color = Color.White, fontSize = if (vertical) 40.sp else 28.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace, letterSpacing = 6.sp,
            )
            PartyButton("📋 Copia link", primary = false) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Festa", url))
                Toast.makeText(context, "Link copiato: incollalo in una chat", Toast.LENGTH_SHORT).show()
            }
        }
    }
    if (vertical) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            QrCode(url, Modifier.size(qrSize))
            text()
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            QrCode(url, Modifier.size(qrSize))
            text()
        }
    }
}

/** Chi c'è: tu (col nome da cambiare) e gli amici, con «Togli». */
@Composable
internal fun PartyPlayers() {
    var rename by remember { mutableStateOf(false) }
    val players = Party.players
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Giocatori ${1 + players.size}/${1 + PhoneParty.seats}", color = Muted, fontSize = 12.sp)
        PlayerRow(PhoneParty.seatColor(0), PhoneParty.myName + " (tu)", true, null) {
            Text(
                "✎ Nome", color = Fdc.Text2, fontSize = 12.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { rename = true }.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        players.forEach { p ->
            PlayerRow(PhoneParty.seatColor(p.seat), p.name, p.connected, if (!p.connected) "scollegato" else null) {
                Text(
                    "Togli", color = Danger, fontSize = 12.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { Party.kick(p.seat) }.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        if (players.isEmpty()) Text("Nessun amico ancora: fai inquadrare il QR.", color = Muted, fontSize = 13.sp)
        if (Party.waiting > 0) Text("${Party.waiting} in attesa di un posto", color = Muted, fontSize = 12.sp)
    }
    if (rename) {
        var name by remember { mutableStateOf(DesktopSession.partyName) }
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text("Il tuo nome nei giochi") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it.take(12) }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    DesktopSession.choosePartyName(name)
                    rename = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { rename = false }) { Text("Annulla") } },
        )
    }
}

@Composable
private fun PlayerRow(color: String, name: String, connected: Boolean, note: String?, trailing: @Composable () -> Unit) {
    val c = runCatching { Color(android.graphics.Color.parseColor(color)) }.getOrDefault(Color.Gray)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(c.copy(alpha = if (connected) 1f else 0.35f)))
        Spacer(Modifier.width(8.dp))
        Text(name, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (note != null) Text(note, color = Fdc.Warning, fontSize = 12.sp, modifier = Modifier.padding(end = 6.dp))
        trailing()
    }
}

@Composable
internal fun PartyCard(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
internal fun PartyButton(label: String, primary: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        color = if (danger) Danger else Color.White,
        fontSize = 14.sp,
        modifier = Modifier.clip(RoundedCornerShape(12.dp))
            .background(
                when {
                    danger -> Color(0xFF4A2222)
                    primary -> Fdc.accentFill
                    else -> Color(0xFF2E3138)
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** Impostazioni dell'hotspot (quelle del tethering se il telefono le ha, se no le reti). */
private fun openHotspotSettings(context: Context) {
    val tether = Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings"))
    for (intent in listOf(tether, Intent(Settings.ACTION_WIRELESS_SETTINGS))) {
        val ok = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (ok) return
    }
}
