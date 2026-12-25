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
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
 * [onFinish] = chiude la schermata (dopo «Chiudi la festa»); [onBackground] = la manda dietro senza
 * chiuderla («Lasciala aperta»): il gioco sul WebView continua e la notifica riporta qui.
 */
@Composable
fun PhonePartyScreen(onFinish: () -> Unit, onBackground: () -> Unit) {
    var askClose by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().phoneBackdrop()) {
        val g = PhoneParty.game
        if (g == null) {
            BackHandler { askClose = true }
            PartyLobby(onClose = { askClose = true })
        } else {
            PartyGameHost(g, onClose = { askClose = true })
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
                    onFinish()
                }) { Text("Chiudi la festa", color = Danger) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        askClose = false
                        onBackground()
                    }) { Text("Lasciala aperta") }
                    TextButton(onClick = { askClose = false }) { Text("Annulla") }
                }
            },
        )
    }
}

/**
 * Il gioco sul telefono di chi ospita: la stessa pagina degli amici in un WebView a schermo intero
 * (barre di sistema nascoste) e, in più, solo il pulsante ☰ in alto a destra col menu della festa.
 * Indietro apre e chiude il menu (non esce dal gioco per sbaglio).
 */
@Composable
private fun PartyGameHost(g: PhoneGame, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var invite by remember { mutableStateOf(false) }
    var people by remember { mutableStateOf(false) }
    var askRestart by remember { mutableStateOf(false) }
    BackHandler {
        when {
            invite -> invite = false
            people -> people = false
            else -> menu = !menu
        }
    }
    // Schermo intero finché si gioca: le barre tornano con uno scorrimento dal bordo.
    androidx.compose.runtime.DisposableEffect(Unit) {
        val activity = context as? android.app.Activity
        val insets = activity?.let { androidx.core.view.WindowCompat.getInsetsController(it.window, it.window.decorView) }
        insets?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        onDispose { insets?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF0E0F14))) {
        PartyWebView(Modifier.fillMaxSize().displayCutoutPadding())
        // ☰: piccolo e semitrasparente, nell'angolo che i giochi lasciano libero (regola del README).
        Box(
            Modifier.align(Alignment.TopEnd).displayCutoutPadding().padding(6.dp).size(36.dp).clip(CircleShape)
                .background(Color(0x99000000)).clickable { menu = true },
            contentAlignment = Alignment.Center,
        ) { Text("☰", color = Color.White, fontSize = 17.sp) }

        if (menu) {
            Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable { menu = false })
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(CardBg)
                    .navigationBarsPadding().padding(horizontal = 8.dp, vertical = 10.dp),
            ) {
                Text(
                    "${g.title} · codice ${Party.code}", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
                MenuRow("📷  Invita", "QR grande") {
                    menu = false
                    invite = true
                }
                MenuRow("👥  Giocatori", "${1 + Party.players.size}") {
                    menu = false
                    people = true
                }
                PhoneParty.menuItems.forEach { item ->
                    MenuRow(item.label, "gioco") {
                        menu = false
                        PhoneParty.menuClick(item.id)
                    }
                }
                MenuRow("↺  Ricomincia", null) {
                    menu = false
                    askRestart = true
                }
                MenuRow("🎲  Cambia gioco", null) {
                    menu = false
                    scope.launch { PhoneParty.selectGame(context, null) }
                }
                MenuRow("✕  Chiudi la festa", null, danger = true) {
                    menu = false
                    onClose()
                }
            }
        }
        if (invite) {
            Column(
                Modifier.fillMaxSize().background(Color(0xFF0E0F14)).clickable { invite = false }.safeDrawingPadding().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                Text("Inquadra per entrare", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                PartyInvite(qrSize = 240.dp, vertical = true)
                Text("Tocca per tornare al gioco", color = Muted, fontSize = 12.sp)
            }
        }
        if (people) {
            Column(
                Modifier.fillMaxSize().background(Color(0xFF0E0F14)).safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Giocatori", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    PartyButton("Torna al gioco") { people = false }
                }
                PartyCard { PartyPlayers() }
            }
        }
    }
    if (askRestart) {
        AlertDialog(
            onDismissRequest = { askRestart = false },
            title = { Text("Ricominciare?") },
            text = { Text("«${g.title}» riparte da capo su tutti i telefoni.") },
            confirmButton = {
                TextButton(onClick = {
                    askRestart = false
                    PhoneParty.restart()
                }) { Text("Ricomincia") }
            },
            dismissButton = { TextButton(onClick = { askRestart = false }) { Text("Annulla") } },
        )
    }
}

@Composable
private fun MenuRow(label: String, note: String?, danger: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = if (danger) Danger else Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (note != null) Text(note, color = Muted, fontSize = 12.sp)
    }
}

/**
 * WebView della pagina del gioco (127.0.0.1, porta della festa). Si ricarica quando cambia
 * [PhoneParty.hostReload] («Ricomincia», gioco nuovo). Solo pagine della festa: altri indirizzi no.
 */
@android.annotation.SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PartyWebView(modifier: Modifier) {
    val reload = PhoneParty.hostReload
    val url = "http://127.0.0.1:${PhoneParty.TABLE_PORT}/"
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.webkit.WebView(ctx).apply {
                // Le pagine dei giochi sono disegnate per il browser: la dimensione dei caratteri di Android non le ingrandisce.
                settings.textZoom = 100
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                setBackgroundColor(android.graphics.Color.rgb(14, 15, 20))
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): Boolean {
                        val u = request.url
                        return !(u.host == "127.0.0.1" && u.port == PhoneParty.TABLE_PORT)
                    }
                }
                webChromeClient = object : android.webkit.WebChromeClient() {
                    // Errori della pagina nel log (tag FestaGioco): servono a chi scrive un gioco.
                    override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                        if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR ||
                            m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.WARNING
                        ) {
                            android.util.Log.w("FestaGioco", "${m.message()} (riga ${m.lineNumber()})")
                        }
                        return true
                    }
                }
                tag = reload
                loadUrl(url)
            }
        },
        update = { web ->
            if (web.tag != reload) {
                web.tag = reload
                web.loadUrl(url)
            }
        },
        onRelease = { it.destroy() },
        modifier = modifier,
    )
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
                        .clickable(enabled = PhoneParty.active && !PhoneParty.loading) { scope.launch { PhoneParty.selectGame(context, g) } }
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
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { PhoneParty.kick(p.seat) }.padding(horizontal = 6.dp, vertical = 2.dp),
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
