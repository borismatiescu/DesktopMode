package it.brm4t.desktopmode.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import it.brm4t.desktopmode.data.AppInfo
import it.brm4t.desktopmode.desktop.CastMode
import it.brm4t.desktopmode.desktop.MediaKeys
import it.brm4t.desktopmode.kde.KdeConnect

private val HomeBorder = Color(0xFF2E3138)

/**
 * Pagina del telefono quando non c'è il desktop sulla TV.
 * - Nessuno schermo esterno: pagina iniziale "touchpad" (come quando la TV è collegata) con sopra
 *   Trasmetti alla TV / Lancia su telefono; il touchpad è spento finché non c'è una TV.
 *   Le app del telefono restano raggiungibili dal pulsante "App del telefono" (l'app può essere la Home).
 * - Schermo esterno in mirroring: avviso con Disconnetti / Modalità desktop e lista delle app.
 */
@Composable
fun PhoneLauncherScreen(
    apps: List<AppInfo>,
    /** Nome dello schermo esterno se è collegato ma in mirroring, altrimenti null. */
    mirroringDisplayName: String?,
    /** true se lo schermo ha rifiutato il desktop (accetta solo la duplicazione). */
    mirrorOnly: Boolean,
    onDesktopMode: () -> Unit,
    onCast: () -> Unit,
    /** Chiude la connessione con la TV (visibile quando è in mirroring). */
    onDisconnect: () -> Unit,
    onLaunchOnPhone: () -> Unit,
    onLaunch: (AppInfo) -> Unit,
    /** Modalità scelta per la prossima connessione (External / Internal Apps). */
    mode: CastMode,
    onModeChange: (CastMode) -> Unit,
    onOrientationChanged: () -> Unit,
    /** Schermo nero bloccato (lucchetto, col PC KDE collegato): come nella pagina con la TV. */
    onScreenLockChanged: (Boolean) -> Unit = {},
) {
    var showApps by rememberSaveable { mutableStateOf(false) }
    if (mirroringDisplayName == null && !showApps) {
        HomeTouchpad(
            onCast = onCast,
            onLaunchOnPhone = onLaunchOnPhone,
            onShowApps = { showApps = true },
            mode = mode,
            onModeChange = onModeChange,
            onOrientationChanged = onOrientationChanged,
            onScreenLockChanged = onScreenLockChanged,
        )
        return
    }
    // Lista delle app: Indietro torna alla pagina iniziale.
    BackHandler(enabled = showApps && mirroringDisplayName == null) { showApps = false }
    // Stesso fondo delle altre schermate (sfumato quasi nero col vetro, nero senza): prima seguiva
    // il tema di sistema e col telefono in tema chiaro la lista era chiara e viola.
    Surface(Modifier.fillMaxSize().phoneBackdrop(), color = Color.Transparent) {
        Column(Modifier.safeDrawingPadding()) {
            if (mirroringDisplayName != null) {
                Row(
                    Modifier
                        .padding(12.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (mirrorOnly) {
                            "$mirroringDisplayName accetta solo la duplicazione dello schermo. " +
                                "Attiva la modalità \"schermo esteso\" nelle impostazioni dello schermo esterno, poi riprova."
                        } else {
                            "Mirroring su $mirroringDisplayName"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    androidx.compose.material3.IconButton(onClick = onDisconnect) {
                        androidx.compose.material3.Icon(
                            androidx.compose.ui.res.painterResource(it.brm4t.desktopmode.R.drawable.ic_exit),
                            contentDescription = "Disconnetti",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Button(onClick = onDesktopMode) { Text(if (mirrorOnly) "Riprova" else "Modalità desktop") }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.IconButton(onClick = { showApps = false }) {
                        androidx.compose.material3.Icon(FdcIcons.Back, contentDescription = "Indietro", tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                    Text("App del telefono", style = MaterialTheme.typography.titleMedium)
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(80.dp),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(apps, key = { it.component.flattenToString() }) { app ->
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onLaunch(app) }
                            .padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Image(app.icon, contentDescription = null, modifier = Modifier.size(52.dp))
                        Spacer(Modifier.height(4.dp))
                        Text(
                            app.label,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

/** Pulsante piccolo con icona (riga dei comandi in orizzontale). */
@Composable
private fun HomeIcon(icon: Int, label: String, highlight: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .size(40.dp)
            .then(if (highlight) Modifier.clip(RoundedCornerShape(12.dp)).background(phoneAccent()) else Modifier.phoneSurface(RoundedCornerShape(12.dp), Color(0xFF1C1E24)))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(
            androidx.compose.ui.res.painterResource(icon),
            contentDescription = label,
            tint = Color(0xFFD5D8DE),
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Pagina iniziale senza TV: stessa impostazione della pagina del touchpad (sfondo nero, riquadro grande,
 * selettore External/Internal Apps con ↻, tasti multimediali ♪, barra in basso), con sopra i due modi
 * di partire. Quello che senza TV non può funzionare (touchpad, tastiera, finestre, Home, Indietro,
 * schermo nero) resta visibile ma spento; si attiva da solo quando si collega la TV.
 */
@Composable
private fun HomeTouchpad(
    onCast: () -> Unit,
    onLaunchOnPhone: () -> Unit,
    onShowApps: () -> Unit,
    mode: CastMode,
    onModeChange: (CastMode) -> Unit,
    onOrientationChanged: () -> Unit,
    onScreenLockChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    // Lucchetto come con la TV: schermo nero che ignora i tocchi, si sblocca con lo slider.
    var screenLocked by androidx.compose.runtime.remember { mutableStateOf(false) }
    // Pagina chiusa (es. si collega la TV) col blocco attivo: barre e luminosità tornano normali.
    val lockCallback = androidx.compose.runtime.rememberUpdatedState(onScreenLockChanged)
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { if (screenLocked) lockCallback.value(false) }
    }
    // Aperta o chiusa resta salvata (stessa scelta del trackpad). Aprendola si richiedono i player del PC.
    val mediaKeysOpen = it.brm4t.desktopmode.desktop.DesktopSession.mediaKeysOpen
    androidx.compose.runtime.LaunchedEffect(mediaKeysOpen, KdeConnect.connected?.id) {
        if (mediaKeysOpen) KdeConnect.refreshPcPlayers()
    }
    // PC collegato con KDE Connect: il riquadro diventa il suo touchpad e la barra in basso si accende.
    val kdePc = KdeConnect.connected
    var pcKeyboardOpen by rememberSaveable { mutableStateOf(false) }
    val hostView = androidx.compose.ui.platform.LocalView.current
    // Telefono come puntatore col giroscopio anche verso il PC (come dall'orologio).
    PhonePointerEffect(connected = kdePc != null)
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            // Nero pieno: sugli schermi OLED i pixel neri sono spenti (meno consumo).
            // Col vetro: sfumato quasi nero (quasi tutti i pixel restano spenti lo stesso).
            .phoneBackdrop()
            .safeDrawingPadding()
            .padding(SCREEN_MARGIN),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val landscape = maxWidth > maxHeight
            val header: @Composable () -> Unit = {
                // Altezza fissa (come col monitor collegato): il tasto Esci non sposta l'interfaccia.
                Row(Modifier.fillMaxWidth().height(HEADER_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (kdePc != null) "Collegato a: ${kdePc.name} (KDE Connect)" else "Nessun dispositivo collegato",
                        color = Color(0xFFB0B4BC),
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (kdePc != null) ExitButton("Scollega il PC", onClick = KdeConnect::disconnect)
                }
            }
            // Una sola riga: Simula (schermo simulato per provare il desktop senza TV), Trasmetti,
            // Festa, KDE Connect, Desktop sul telefono e ⚙.
            val modeRow: @Composable () -> Unit = {
                ModeRow(
                    mode = mode,
                    appsUnavailable = false,
                    onOrientationChanged = onOrientationChanged,
                    onModeChange = onModeChange,
                    // Senza niente collegato il terzo pulsante apre la plancia sul telefono.
                    thirdIsPhone = true,
                    onThird = onLaunchOnPhone,
                    showSimulate = false,
                    // KDE sempre presente: cerca i PC con KDE Connect e ci si collega.
                    showKde = true,
                    // Senza monitor (anche col PC collegato) App esterne / App interne non servono:
                    // restano KDE e Desktop sul telefono. Collegato un monitor si va in Presentazione.
                    showAppModes = false,
                    leadingCount = 3,
                    leading = { item ->
                        // Simula sempre a sinistra, come nella pagina con la TV collegata.
                        SimulateBall(size = 40.dp, modifier = item(0))
                        HomeIcon(it.brm4t.desktopmode.R.drawable.ic_cast, "Trasmetti", modifier = item(1), onClick = onCast)
                        // Festa sul telefono: giochi con gli amici dal loro telefono (QR), senza monitor.
                        // Con la festa già aperta lo stesso tasto ci riporta.
                        HomeIcon(
                            it.brm4t.desktopmode.R.drawable.ic_party,
                            if (it.brm4t.desktopmode.festa.PhoneParty.active) "Torna alla festa" else "Festa",
                            highlight = it.brm4t.desktopmode.festa.PhoneParty.active,
                            modifier = item(2),
                        ) { it.brm4t.desktopmode.festa.PhonePartyActivity.open(context) }
                    },
                )
            }
            val center: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Tasti multimediali: controllano la musica e il volume del telefono anche senza TV.
                    AnimatedMediaKeysBar(mediaKeysOpen, onAction = { MediaKeys.send(context, it) })
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (kdePc != null) phoneColor(Color.Black, Color(0x66000000)) else phoneColor(Color(0xFF07080B), Color(0x4D000000)))
                            .border(1.dp, phoneColor(HomeBorder, PhoneGlassEdge), RoundedCornerShape(20.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        // Touchpad del PC: stessi gesti di quello della TV (il cursore li manda al PC).
                        // Riquadro a parte sotto il tasto ♪ (come con la TV): sul contenitore i gesti
                        // vedrebbero anche il tocco sul tasto e cliccherebbero sul PC.
                        if (kdePc != null) Box(
                            Modifier
                                .matchParentSize()
                                .phonePointerTouchWatch()
                                .trackpadGestures(
                                    it.brm4t.desktopmode.desktop.DesktopSession.cursor,
                                    onThreeFingerSwipe = { dir -> kdeSwipe(dir) },
                                    onClickFeedback = { hostView.lightTick() },
                                ),
                        )
                        if (kdePc == null) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                            Text("Touchpad", color = Color(0xFF8B909A), fontSize = 18.sp)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Si attiva da solo quando colleghi un dispositivo.",
                                color = Color(0xFF6F7480),
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Box(
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (mediaKeysOpen) phoneAccent() else phoneColor(Color(0xFF1C1E24)))
                                .clickable { it.brm4t.desktopmode.desktop.DesktopSession.chooseMediaKeysOpen(!mediaKeysOpen) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            androidx.compose.material3.Icon(
                                FdcIcons.Music,
                                contentDescription = "Tasti multimediali",
                                tint = if (mediaKeysOpen) Color.White else Color(0xFFB0B4BC),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        if (kdePc != null) PhonePointerButton(Modifier.align(Alignment.TopEnd))
                    }
                }
            }
            // Barra in basso: spenta senza TV, accesa con un PC collegato (tasti mandati al PC).
            val nav: @Composable (Boolean) -> Unit = { vertical ->
                NavigationBar(
                    vertical = vertical,
                    enabled = kdePc != null,
                    // La tastiera si apre anche senza niente collegato (per provarla: non scrive da nessuna parte).
                    keyboardEnabled = true,
                    onLock = {
                        screenLocked = true
                        onScreenLockChanged(true)
                    },
                    onKeyboard = { pcKeyboardOpen = !pcKeyboardOpen },
                    onBack = { KdeConnect.back() },
                    onHome = { KdeConnect.home() },
                    onWindows = { KdeConnect.windows() },
                )
            }
            // Tastiera PC: col PC collegato i tasti vanno a lui; senza niente si apre lo stesso.
            // (i tasti vanno al PC, non a un campo del telefono).
            // Sotto il touchpad ([wide]) arriva fino ai bordi come con la TV: esce dal margine della
            // schermata (non dalle zone sicure). A sinistra del touchpad resta nel suo spazio.
            // Sale e riscende: kb.shown resta vero finché non è scesa del tutto.
            val kb = rememberRise(pcKeyboardOpen)
            val pcKeyboard: @Composable (androidx.compose.ui.unit.Dp, Boolean) -> Unit = { keyHeight, wide ->
                if (kb.shown) {
                    Box((if (wide) Modifier.fillMaxWidth().bleed(SCREEN_MARGIN) else Modifier).then(kb.layer)) {
                        PcKeyboard(
                            target = null,
                            presentation = null,
                            keyHeight = keyHeight,
                            onTargetDone = {},
                            onSwitchToSystem = {},
                            onClose = { pcKeyboardOpen = false },
                        )
                    }
                }
            }
            if (landscape) {
                // Orizzontale: tutti i comandi in una riga in alto (icone piccole), sotto il riquadro grande.
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Con la tastiera PC sotto il touchpad la riga dei comandi lascia spazio al touchpad
                    // (la tastiera ha ✕); con la tastiera a sinistra lo spazio c'è e la riga resta.
                    val keyboardBelow = kb.shown && !PcKeyboardPrefs.sideLeft
                    if (!keyboardBelow) Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.weight(0.8f)) { header() }
                        Box(Modifier.weight(1.7f)) { modeRow() }
                        Box(Modifier.weight(1.1f)) { nav(false) }
                    }
                    if (kb.shown && PcKeyboardPrefs.sideLeft) {
                        // Tastiera alta a sinistra (impostazioni della tastiera), touchpad a destra.
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SideKeyboardBox(Modifier.fillMaxWidth(0.55f).fillMaxHeight()) { keyHeight -> pcKeyboard(keyHeight, false) }
                            center(Modifier.weight(1f).fillMaxHeight().bleed(0.dp, TOUCHPAD_BLEED))
                        }
                    } else {
                        center(Modifier.weight(1f).fillMaxWidth().bleed(TOUCHPAD_BLEED))
                        pcKeyboard(32.dp, true)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    header()
                    modeRow()
                    center(Modifier.weight(1f).fillMaxWidth().bleed(TOUCHPAD_BLEED))
                    nav(false)
                    pcKeyboard(44.dp, true)
                }
            }
        }
    }
    if (screenLocked) {
        // Tasti multimediali come sopra il touchpad (con KDE vanno anche al PC).
        LockedScreen(
            onUnlock = {
                screenLocked = false
                onScreenLockChanged(false)
            },
            onMedia = { MediaKeys.send(context, it) },
        )
    }
    }
}
