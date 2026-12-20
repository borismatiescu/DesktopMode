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
        )
        return
    }
    // Lista delle app: Indietro torna alla pagina iniziale.
    BackHandler(enabled = showApps && mirroringDisplayName == null) { showApps = false }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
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
                    TextButton(onClick = { showApps = false }) { Text("◀  Indietro") }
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
private fun HomeIcon(icon: Int, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1C1E24))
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
) {
    val context = LocalContext.current
    var mediaKeysOpen by rememberSaveable { mutableStateOf(false) }
    // PC collegato con KDE Connect: il riquadro diventa il suo touchpad e la barra in basso si accende.
    val kdePc = KdeConnect.connected
    var pcKeyboardOpen by rememberSaveable { mutableStateOf(false) }
    if (kdePc == null) pcKeyboardOpen = false
    val hostView = androidx.compose.ui.platform.LocalView.current
    Column(
        Modifier
            .fillMaxSize()
            // Nero pieno: sugli schermi OLED i pixel neri sono spenti (meno consumo).
            .background(Color.Black)
            .safeDrawingPadding()
            .padding(16.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val landscape = maxWidth > maxHeight
            val header: @Composable () -> Unit = {
                if (kdePc != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Collegato a: ${kdePc.name} (KDE Connect)",
                            color = Color(0xFFB0B4BC),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.material3.IconButton(onClick = KdeConnect::disconnect) {
                            androidx.compose.material3.Icon(
                                androidx.compose.ui.res.painterResource(it.brm4t.desktopmode.R.drawable.ic_exit),
                                contentDescription = "Scollega il PC",
                                tint = Color(0xFFFF8A80),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                } else {
                    Text("Nessun dispositivo collegato", color = Color(0xFFB0B4BC), fontSize = 14.sp)
                }
            }
            val start: @Composable () -> Unit = {
                // "Lancia su telefono" è il terzo pulsante del selettore qui sotto.
                // KDE (a sinistra di Trasmetti): cerca i PC con KDE Connect e ci si collega.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KdeButton()
                    Button(onClick = onCast, modifier = Modifier.weight(1f).height(48.dp)) { Text("Trasmetti") }
                    // Schermo simulato (1080p) per provare il desktop senza TV.
                    SimulateBall(size = 44.dp)
                }
            }
            // Modalità per la prossima connessione e blocco in orizzontale: funzionano già senza TV.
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
                )
            }
            val apps: @Composable () -> Unit = {
                OutlinedButton(onClick = onShowApps, modifier = Modifier.fillMaxWidth().height(44.dp)) {
                    Text("App del telefono")
                }
            }
            val center: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Tasti multimediali: controllano la musica e il volume del telefono anche senza TV.
                    if (mediaKeysOpen) MediaKeysBar(onAction = { MediaKeys.send(context, it) }, dim = false)
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (kdePc != null) Color.Black else Color(0xFF07080B))
                            .border(1.dp, HomeBorder, RoundedCornerShape(20.dp))
                            .then(
                                if (kdePc != null) {
                                    // Touchpad del PC: stessi gesti di quello della TV (il cursore li manda al PC).
                                    Modifier.trackpadGestures(
                                        it.brm4t.desktopmode.desktop.DesktopSession.cursor,
                                        onThreeFingerSwipe = { dir -> kdeSwipe(dir) },
                                        onClickFeedback = { hostView.lightTick() },
                                    )
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (kdePc == null) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                            Text("Touchpad", color = Color(0xFF6B7180), fontSize = 18.sp)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Si attiva da solo quando colleghi un dispositivo.",
                                color = Color(0xFF4F5560),
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Text(
                            "♪",
                            color = if (mediaKeysOpen) Color.White else Color(0xFFB0B4BC),
                            fontSize = 16.sp,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(8.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (mediaKeysOpen) Color(0xFF3D7BE0) else Color(0xFF1C1E24))
                                .clickable { mediaKeysOpen = !mediaKeysOpen }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            // Barra in basso: spenta senza TV, accesa con un PC collegato (tasti mandati al PC).
            val nav: @Composable (Boolean) -> Unit = { vertical ->
                NavigationBar(
                    vertical = vertical,
                    enabled = kdePc != null,
                    lockEnabled = false,
                    onLock = {},
                    onKeyboard = { pcKeyboardOpen = !pcKeyboardOpen },
                    onBack = { KdeConnect.back() },
                    onHome = { KdeConnect.home() },
                    onWindows = { KdeConnect.windows() },
                )
            }
            // Tastiera PC per il PC collegato (i tasti vanno al PC, non a un campo del telefono).
            val pcKeyboard: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { keyHeight ->
                if (pcKeyboardOpen && kdePc != null) {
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
            if (landscape) {
                // Orizzontale: tutti i comandi in una riga in alto (icone piccole), sotto il riquadro grande.
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.weight(0.8f)) { header() }
                        KdeButton(height = 40.dp)
                        HomeIcon(it.brm4t.desktopmode.R.drawable.ic_cast, "Trasmetti", onCast)
                        SimulateBall(size = 40.dp)
                        Box(Modifier.weight(1.1f)) { modeRow() }
                        HomeIcon(it.brm4t.desktopmode.R.drawable.ic_apps, "App del telefono", onShowApps)
                        Box(Modifier.weight(1.1f)) { nav(false) }
                    }
                    if (pcKeyboardOpen && kdePc != null && PcKeyboardPrefs.sideLeft) {
                        // Tastiera alta a sinistra (impostazioni della tastiera), touchpad a destra.
                        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SideKeyboardBox(Modifier.fillMaxWidth(0.55f).fillMaxHeight()) { keyHeight -> pcKeyboard(keyHeight) }
                            center(Modifier.weight(1f).fillMaxHeight())
                        }
                    } else {
                        center(Modifier.weight(1f).fillMaxWidth())
                        pcKeyboard(32.dp)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    header()
                    start()
                    modeRow()
                    center(Modifier.weight(1f).fillMaxWidth())
                    if (!pcKeyboardOpen) apps()
                    nav(false)
                    pcKeyboard(44.dp)
                }
            }
        }
    }
}
