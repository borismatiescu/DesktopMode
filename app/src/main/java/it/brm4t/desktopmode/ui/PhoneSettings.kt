package it.brm4t.desktopmode.ui

import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import it.brm4t.desktopmode.car.CarLauncher
import it.brm4t.desktopmode.desktop.DesktopSession
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.desktop.PadDevices
import it.brm4t.desktopmode.desktop.PadMapping
import it.brm4t.desktopmode.desktop.PhoneTouchpad
import it.brm4t.desktopmode.desktop.SimulatedDisplay
import kotlinx.coroutines.launch
import it.brm4t.desktopmode.RestartActivity
import it.brm4t.desktopmode.desktop.DesktopBackup
import it.brm4t.desktopmode.presentation.formatFileSize
import it.brm4t.desktopmode.presentation.hasFilesAccess
import it.brm4t.desktopmode.presentation.requestFilesAccess
import kotlin.math.roundToInt
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.drawBehind
import it.brm4t.desktopmode.presentation.DesktopWallpaper
import it.brm4t.desktopmode.ui.theme.Accent

private val Bg = Color(0xFF1B1D22)
private val Cell = Color(0xFF24262D)
private val On = Color(0xFF26446E)
private val Dim = Color(0xFF9AA0AA)

/** Orientamenti del telefono che si possono scegliere (pressione lunga sul tasto della rotazione). */
internal val orientations = listOf(
    "Automatico" to ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
    "Orizzontale" to ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
    "Verticale 0°" to ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
    "Orizzontale 90°" to ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
    "Capovolto 180°" to ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
    "Orizzontale 270°" to ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
)

/**
 * Pressione lunga sul tasto della rotazione (accanto a ⚙): tutte le scelte, compresi gli
 * orientamenti bloccati a 0°, 90°, 180° e 270°.
 */
@Composable
internal fun OrientationDialog(current: Int, onChoose: (Int) -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        DialogGlass()
        Column(
            Modifier.fillMaxWidth().phoneDialogSurface(RoundedCornerShape(18.dp), Bg).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Rotazione del telefono", color = Color.White, fontSize = 17.sp)
            Grid(orientations.map { it.first }, selected = orientations.indexOfFirst { it.second == current }) { i ->
                onChoose(orientations[i].second)
                onDismiss()
            }
            Text("Un tocco sul tasto passa da Automatico a Orizzontale.", color = Dim, fontSize = 11.sp)
        }
    }
}

/**
 * Impostazioni del tasto ⚙ accanto alle modalità: schermo simulato,
 * touchpad sopra le altre app, Android Auto e (in fondo) il backup della plancia.
 */
@Composable
internal fun PhoneSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val simulated = SimulatedDisplay.rememberCurrent()
    Dialog(onDismissRequest = onDismiss) {
        // Col vetro: la schermata dietro si sfoca (Android 12+) e il dialogo è un velo scuro.
        DialogGlass()
        Column(
            Modifier.fillMaxWidth().heightIn(max = 640.dp)
                .phoneDialogSurface(RoundedCornerShape(18.dp), Bg)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Impostazioni", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
                Text(
                    "Fatto",
                    color = it.brm4t.desktopmode.ui.theme.Fdc.accent,
                    fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onDismiss).padding(8.dp),
                )
            }

            // La rotazione ha un tasto suo accanto a ⚙ (tocco = Automatico/Orizzontale, lungo = scelte).
            Section("Effetto vetro sul desktop")
            Grid(listOf("Vetro smerigliato", "Tinta unita"), selected = if (DisplaySettings.desktopGlass) 0 else 1) { i ->
                DisplaySettings.chooseDesktopGlass(i == 0)
            }
            Text("Taskbar e menu trasparenti e sfocati. Tinta unita se il monitor rallenta.", color = Dim, fontSize = 11.sp)
            if (DisplaySettings.glassOnDesktop) {
                Text("Barre del titolo delle finestre", color = Dim, fontSize = 12.sp)
                Grid(listOf("Sfondo sfocato", "Tinta unita"), selected = if (DisplaySettings.micaOn) 0 else 1) { i ->
                    DisplaySettings.chooseMicaOn(i == 0)
                }
            }

            Section("Colore d'accento")
            AccentPicker()

            Section("Sfondo del desktop")
            WallpaperPicker()
            Text(
                if (DesktopWallpaper.image != null) "Ora c'è una foto: sceglierne uno qui la toglie. Una foto si sceglie da Foto → Usa come sfondo."
                else "Una foto si sceglie da Foto → Usa come sfondo.",
                color = Dim,
                fontSize = 11.sp,
            )

            Section("Icone del desktop")
            val iconStyles = DisplaySettings.IconStyle.entries
            Grid(iconStyles.map { it.label }, selected = iconStyles.indexOf(DisplaySettings.iconStyle)) { i ->
                DisplaySettings.chooseIconStyle(iconStyles[i])
            }
            Text(
                "Le prime tre sono di vetro: lasciano vedere lo sfondo sfocato. Semplice consuma meno se il monitor rallenta.",
                color = Dim,
                fontSize = 11.sp,
            )

            Section("Taskbar del desktop")
            Grid(listOf("Icone a sinistra", "Icone al centro"), selected = if (DisplaySettings.taskbarCentered) 1 else 0) { i ->
                DisplaySettings.chooseTaskbarCentered(i == 1)
            }

            Section("Animazioni sul desktop")
            Grid(listOf("Sì", "No"), selected = if (DisplaySettings.animations) 0 else 1) { i ->
                DisplaySettings.chooseAnimations(i == 0)
            }
            Text("Finestre e menu che si aprono e chiudono con un breve movimento.", color = Dim, fontSize = 11.sp)

            Section("Animazioni sul telefono")
            val motions = DisplaySettings.PhoneMotion.entries
            Grid(motions.map { it.label }, selected = motions.indexOf(DisplaySettings.phoneMotion), columns = 3) { i ->
                DisplaySettings.choosePhoneMotion(motions[i])
            }
            if (DisplaySettings.phoneMotion != DisplaySettings.PhoneMotion.OFF) {
                val speeds = DisplaySettings.MotionSpeed.entries
                Grid(speeds.map { it.label }, selected = speeds.indexOf(DisplaySettings.motionSpeed), columns = 3) { i ->
                    DisplaySettings.chooseMotionSpeed(speeds[i])
                }
            }
            Text(
                "Tasti che entrano a cascata, barra multimediale, rotazione. Semplici: più leggere sui telefoni lenti.",
                color = Dim,
                fontSize = 11.sp,
            )

            Section("Effetto vetro sul telefono")
            val phoneGlass = DisplaySettings.PhoneGlass.entries
            Grid(phoneGlass.map { it.label }, selected = phoneGlass.indexOf(DisplaySettings.phoneGlass), columns = 3) { i ->
                DisplaySettings.choosePhoneGlass(phoneGlass[i])
            }
            Text("Vetro su nero: fondo nero pieno, consuma meno sugli schermi OLED.", color = Dim, fontSize = 11.sp)

            Section("Schermo simulato")
            val presets = SimulatedDisplay.presets
            val labels = presets.map { it.label } + "Spento"
            val sel = if (simulated == null) presets.size else presets.indexOfFirst { it.value == simulated }
            Grid(labels, selected = sel) { i ->
                scope.launch { SimulatedDisplay.apply(context, presets.getOrNull(i)?.value) }
            }

            // Sensibilità separate: ognuna vale solo per la sua cosa.
            Section("Sensibilità sulla TV")
            // Il puntatore è lo stesso valore di Schermi → Puntatore (trackpad, mouse, controller).
            var speed by remember { mutableFloatStateOf(DisplaySettings.pointerSpeed) }
            val speeds = DisplaySettings.POINTER_SPEEDS
            LabeledSlider(
                "Puntatore",
                "${(speed * 100).roundToInt()}%",
                value = speed,
                range = speeds.first()..speeds.last(),
                onChange = { speed = it },
                onDone = {
                    // A passi di 5%, così torna a coincidere con le scelte di Schermi.
                    speed = (speed * 20).roundToInt() / 20f
                    DisplaySettings.setPointer(speed = speed)
                },
            )
            SpeedSlider("Scorrimento", DisplaySettings.scrollSpeed) { DisplaySettings.setSensitivity(scroll = it) }

            Section("Sensibilità sul PC (KDE)")
            SpeedSlider("Puntatore", DisplaySettings.kdePointerSpeed) { DisplaySettings.setSensitivity(kdePointer = it) }
            SpeedSlider("Scorrimento", DisplaySettings.kdeScrollSpeed) { DisplaySettings.setSensitivity(kdeScroll = it) }

            // Vale per tutti i touchpad del telefono (TV, PC, plancia, sopra le altre app).
            Section("Scorrimento dal bordo del touchpad")
            Text(
                "Un dito appoggiato sul bordo destro scorre su e giù, sul bordo in basso a destra e sinistra",
                color = Dim,
                fontSize = 11.sp,
            )
            var edge by remember { mutableFloatStateOf(DisplaySettings.edgeScroll) }
            LabeledSlider(
                "Larghezza del bordo",
                if ((edge * 100).roundToInt() == 0) "Spento" else "${(edge * 100).roundToInt()}%",
                value = edge,
                range = 0f..DisplaySettings.MAX_EDGE_SCROLL,
                onChange = { edge = it },
                onDone = {
                    // A passi di 1%; a 0 il gesto è spento.
                    edge = (edge * 100).roundToInt() / 100f
                    DisplaySettings.chooseEdgeScroll(edge)
                },
            )
            SpeedSlider("Sensibilità dello scorrimento", DisplaySettings.edgeScrollSpeed) {
                DisplaySettings.chooseEdgeScrollSpeed(it)
            }

            Section("Touchpad sopra le altre app")
            Text(
                "2 tocchi: doppio clic · 2 dita: destro · 3 tocchi: sposta · 5 tocchi: spegni",
                color = Dim,
                fontSize = 11.sp,
            )
            Grid(listOf("Sì", "No"), selected = if (PhoneTouchpad.enabled) 0 else 1) { i ->
                PhoneTouchpad.chooseEnabled(i == 0)
            }
            if (PhoneTouchpad.enabled) {
                // Il valore si salva quando si lascia il cursore (ridisegnare a ogni passo farebbe lampeggiare).
                var size by remember { mutableFloatStateOf(PhoneTouchpad.sizeDp.toFloat()) }
                LabeledSlider(
                    "Dimensione",
                    "${size.roundToInt()} dp",
                    value = size,
                    range = PhoneTouchpad.MIN_SIZE_DP.toFloat()..PhoneTouchpad.MAX_SIZE_DP.toFloat(),
                    onChange = { size = it },
                    onDone = { PhoneTouchpad.chooseSize(size.roundToInt()) },
                )
                var sens by remember { mutableFloatStateOf(PhoneTouchpad.sensitivity) }
                LabeledSlider(
                    "Sensibilità",
                    "×" + "%.1f".format(sens),
                    value = sens,
                    range = PhoneTouchpad.MIN_SENSITIVITY..PhoneTouchpad.MAX_SENSITIVITY,
                    onChange = { sens = it },
                    onDone = { PhoneTouchpad.chooseSensitivity(sens) },
                )
                var opacity by remember { mutableFloatStateOf(PhoneTouchpad.opacity) }
                LabeledSlider(
                    "Trasparenza",
                    "${((1f - opacity) * 100).roundToInt()}%",
                    value = 1f - opacity,
                    range = 0f..(1f - PhoneTouchpad.MIN_OPACITY),
                    onChange = { opacity = 1f - it },
                    onDone = { PhoneTouchpad.chooseOpacity(opacity) },
                )
            }

            Section("Orologio")
            Text(
                "Puntatore col giroscopio: quanto si muove il cursore ruotando il polso",
                color = Dim,
                fontSize = 11.sp,
            )
            SpeedSlider("Sensibilità giroscopio", DisplaySettings.wearGyroSpeed) {
                DisplaySettings.chooseWearGyroSpeed(it)
            }

            // Lo stesso puntatore dell'orologio, col telefono tenuto come un telecomando.
            Section("Telefono come puntatore")
            val gyroAvailable = remember { it.brm4t.desktopmode.desktop.PhonePointer.available(context) }
            Text(
                if (gyroAvailable) {
                    "Come l'orologio: punta il telefono verso il monitor e giralo per muovere il cursore; " +
                        "ruotalo di scatto (come una chiave) = click, due volte = tasto destro. " +
                        "Si accende dall'icona in alto a destra del touchpad."
                } else {
                    "Questo telefono non ha il giroscopio."
                },
                color = Dim,
                fontSize = 11.sp,
            )
            if (gyroAvailable) {
                Grid(listOf("Abilitato", "Disabilitato"), selected = if (DisplaySettings.phonePointerEnabled) 0 else 1) { i ->
                    DisplaySettings.choosePhonePointerEnabled(i == 0)
                }
                if (DisplaySettings.phonePointerEnabled) {
                    SpeedSlider("Sensibilità giroscopio", DisplaySettings.phoneGyroSpeed) {
                        DisplaySettings.choosePhoneGyroSpeed(it)
                    }
                }
            }

            NameSection()

            ControllersSection()

            // In fondo: si usa di rado. Icona "Desktop Auto" (serve ad Android Auto per mostrare
            // l'app nell'auto; sul telefono apre le impostazioni di Android Auto).
            Section("Android Auto")
            Text(
                "Aggiunge l'icona \"Desktop Auto\". Nell'auto (con le Origini sconosciute attive in " +
                    "Android Auto) apre il desktop sullo schermo dell'auto, a macchina ferma; dopo " +
                    "averla accesa scollega e ricollega l'auto. Sul telefono apre le impostazioni di " +
                    "Android Auto.",
                color = Dim,
                fontSize = 11.sp,
            )
            var carOn by remember { mutableStateOf(CarLauncher.isEnabled(context)) }
            Grid(listOf("Abilitato", "Disabilitato"), selected = if (carOn) 0 else 1) { i ->
                carOn = i == 0
                CarLauncher.setEnabled(context, carOn)
            }

            // Proprio in fondo: facile da trovare scorrendo fino alla fine.
            BackupSection()
        }
    }
}

/**
 * Il tuo nome nei giochi: posto 0 delle feste delle mini-app, pad del telefono («Gioca col pad»),
 * il tuo kart in Curva e la lista dei giocatori che vedono gli amici. Vuoto = "Tu".
 */
@Composable
private fun NameSection() {
    var text by remember { mutableStateOf(DesktopSession.partyName) }
    Section("Il tuo nome nei giochi")
    androidx.compose.foundation.text.BasicTextField(
        value = text,
        onValueChange = { v ->
            // Al massimo 12 caratteri, come gli amici; si salva mentre si scrive (gli spazi in fondo restano nel campo).
            text = v.take(it.brm4t.desktopmode.web.PartySeats.MAX_NAME + 4)
            DesktopSession.choosePartyName(text)
        },
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 15.sp),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
        modifier = Modifier.fillMaxWidth().phoneSurface(RoundedCornerShape(10.dp), Cell).padding(horizontal = 12.dp, vertical = 12.dp),
        decorationBox = { inner ->
            Box {
                if (text.isEmpty()) Text("Tu", color = Dim, fontSize = 15.sp)
                inner()
            }
        },
    )
    Text("Lo vedono gli amici nelle feste e in Curva. Vuoto = «Tu».", color = Dim, fontSize = 11.sp)
}

/**
 * Controller collegati: per ognuno si sceglie "Interno" (muove il desktop, è il tuo controller nei
 * giochi, come sempre) o "Esterno" (un giocatore in più nelle pagine, vedi PadDevices).
 * "Quale controller è?" apre il riconoscimento: si preme un tasto sul controller e la sua riga si
 * illumina. Mentre è aperto i tasti dei controller servono solo a questo (li prende il dialogo).
 */
@Composable
private fun ControllersSection() {
    var devices by remember { mutableStateOf(PadDevices.connected()) }
    var identifying by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf<String?>(null) }
    remember { DesktopSession.loadExternalPads() }
    val external = DesktopSession.externalPads
    // Controller che si collegano o si scollegano mentre il dialogo è aperto.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1500)
            devices = PadDevices.connected()
        }
    }
    Section("Controller")
    Text(
        "Interno: muove il desktop ed è il tuo controller nei giochi. Esterno: un giocatore in più nelle " +
            "pagine e nelle mini-app (per esempio Scia e Quiz), senza toccare il desktop. Curva per ora " +
            "prende i giocatori in più solo dal browser degli amici.",
        color = Dim,
        fontSize = 11.sp,
    )
    if (devices.isEmpty()) Text("Nessun controller collegato.", color = Color.White, fontSize = 13.sp)
    val externalIds = devices.filter { it.descriptor in external }.map { it.id }
    devices.forEach { d ->
        val ext = d.descriptor in external
        val slot = if (ext) PadMapping.slot(externalIds, d.id) else 0
        val lit = pressed == d.descriptor
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .border(if (lit) 2.dp else 0.dp, if (lit) it.brm4t.desktopmode.ui.theme.Fdc.accent else Color.Transparent, RoundedCornerShape(12.dp))
                .padding(if (lit) 6.dp else 0.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(d.name + if (lit) "  ← questo" else "", color = Color.White, fontSize = 13.sp)
            Grid(
                listOf("Interno", if (slot > 0) "Esterno · giocatore +$slot" else if (ext) "Esterno (oltre il 3°: ignorato)" else "Esterno"),
                selected = if (ext) 1 else 0,
            ) { i -> PadDevices.setExternal(d.descriptor, i == 1) }
        }
    }
    if (!identifying) {
        if (devices.isNotEmpty()) {
            Grid(listOf("Quale controller è?"), selected = -1, columns = 1) {
                pressed = null
                identifying = true
            }
        }
    } else {
        val focus = remember { androidx.compose.ui.focus.FocusRequester() }
        androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Box(
            Modifier.fillMaxWidth()
                .phoneSurface(RoundedCornerShape(10.dp), Cell)
                .focusRequester(focus)
                .onPreviewKeyEvent { ev ->
                    val dev = ev.nativeKeyEvent.device
                    if (dev != null && PadDevices.isController(dev)) {
                        pressed = dev.descriptor
                        true
                    } else {
                        false
                    }
                }
                .focusable()
                .padding(12.dp),
        ) {
            Text(
                if (pressed == null) "Premi un tasto sul controller che vuoi riconoscere…"
                else "Ecco quale è: la sua riga è evidenziata. Puoi premere un tasto su un altro.",
                color = Color.White,
                fontSize = 13.sp,
            )
        }
        Grid(listOf("Fine"), selected = -1, columns = 1) {
            identifying = false
            pressed = null
        }
    }
}

/** Slider di una sensibilità (moltiplicatore, a passi di 5%): si salva quando si lascia il cursore. */
@Composable
private fun SpeedSlider(title: String, initial: Float, onDone: (Float) -> Unit) {
    var v by remember { mutableFloatStateOf(initial) }
    LabeledSlider(
        title,
        "${(v * 100).roundToInt()}%",
        value = v,
        range = DisplaySettings.MIN_SPEED..DisplaySettings.MAX_SPEED,
        onChange = { v = it },
        onDone = {
            v = (v * 20).roundToInt() / 20f
            onDone(v)
        },
    )
}

@Composable
private fun Section(title: String) {
    Text(title, color = Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
}

/**
 * Backup della plancia: esporta in Download e importa da lì (es. dal telefono al tablet).
 * Qui nel ⚙ del telefono e non nelle Impostazioni della plancia: si usa anche senza monitor.
 * L'importazione sostituisce tutto e riavvia l'app, quindi chiede conferma.
 */
@Composable
private fun BackupSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var backups by remember { mutableStateOf<List<java.io.File>?>(null) }
    var pending by remember { mutableStateOf<java.io.File?>(null) }

    Section("Backup della plancia")
    Grid(listOf("Esporta in Download", "Importa…"), selected = if (backups != null) 1 else -1) { i ->
        if (busy) return@Grid
        pending = null
        if (i == 0) {
            busy = true
            status = "Esportazione…"
            // Stato di adesso su disco prima di copiarlo.
            DesktopSession.savePresentation(sync = true)
            scope.launch {
                status = DesktopBackup.export(context).fold(
                    { name -> "Salvato in Download: $name" },
                    { e -> "Esportazione non riuscita: ${e.message}" },
                )
                busy = false
            }
        } else if (!hasFilesAccess(context)) {
            status = "Serve l'accesso a tutti i file: concedilo e riprova"
            requestFilesAccess(context)
        } else {
            val found = DesktopBackup.findBackups()
            backups = found
            status = if (found.isEmpty()) "Nessun backup in Download (${DesktopBackup.FILE_PREFIX}….zip)" else null
        }
    }
    val list = backups
    if (!list.isNullOrEmpty() && pending == null) {
        Text("Scegli il backup da importare", color = Dim, fontSize = 11.sp)
        val shown = list.take(6)
        Grid(shown.map { it.name.removeSuffix(".zip").removePrefix(DesktopBackup.FILE_PREFIX) + "\n" + formatFileSize(it.length()) }, selected = -1, columns = 1) { i ->
            pending = shown[i]
        }
    }
    pending?.let { f ->
        Text(
            "Importando ${f.name} plancia, finestre, web app, mini-app, segnalibri e impostazioni di " +
                "questo dispositivo vengono sostituiti, poi l'app si riavvia. Accessi ai siti e dati " +
                "del browser non sono nel backup.",
            color = Dim,
            fontSize = 11.sp,
        )
        Grid(listOf("Importa e riavvia", "Annulla"), selected = 0) { i ->
            if (busy) return@Grid
            if (i == 1) {
                pending = null
                return@Grid
            }
            busy = true
            status = "Importazione…"
            scope.launch {
                DesktopBackup.import(context, f).fold(
                    { RestartActivity.restart(context, save = false) },
                    { e ->
                        status = "Importazione non riuscita: ${e.message}"
                        busy = false
                    },
                )
            }
        }
    }
    status?.let { Text(it, color = Dim, fontSize = 11.sp) }
}

/** Pallini dei colori d'accento: quello scelto ha un anello bianco. */
@Composable
private fun AccentPicker() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        Accent.entries.forEach { a ->
            val on = DisplaySettings.accentChoice == a
            Box(
                Modifier
                    .size(40.dp)
                    .border(2.dp, if (on) Color.White else Color.Transparent, CircleShape)
                    .padding(5.dp)
                    .clip(CircleShape)
                    .background(a.light)
                    .clickable { DisplaySettings.chooseAccent(a) },
            )
        }
    }
}

/** Anteprime degli sfondi predefiniti (disegnati come sul monitor). */
@Composable
private fun WallpaperPicker() {
    val context = LocalContext.current
    val photo = DesktopWallpaper.image != null
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        WallpaperPreset.entries.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { p ->
                    val on = !photo && DisplaySettings.wallpaperPreset == p
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 10f)
                                .clip(RoundedCornerShape(8.dp))
                                .drawBehind { drawWallpaperPreset(p, size) }
                                .border(
                                    if (on) 2.dp else 1.dp,
                                    if (on) it.brm4t.desktopmode.ui.theme.Fdc.accent else Color(0x26FFFFFF),
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable {
                                    // Una foto coprirebbe lo sfondo scelto: la si toglie.
                                    if (photo) DesktopWallpaper.clear(context)
                                    DisplaySettings.chooseWallpaperPreset(p)
                                },
                        )
                        Text(p.label, color = if (on) Color.White else Dim, fontSize = 11.sp, maxLines = 1)
                    }
                }
                repeat(4 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

/** Scelte a griglia (una sola selezionata). */
@Composable
private fun Grid(labels: List<String>, selected: Int, columns: Int = 2, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.indices.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { i ->
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .background(if (i == selected) phoneColor(On, PhoneGlassAccent) else phoneColor(Cell))
                            .clickable { onPick(i) }
                            .padding(vertical = 11.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(labels[i], color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2)
                    }
                }
                // Riga incompleta: celle vuote per tenere la stessa larghezza.
                repeat(columns - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
) {
    // Superficie di vetro come le scelte a griglia (prima era un grigio pieno anche col vetro acceso).
    Column(
        Modifier.fillMaxWidth().phoneSurface(RoundedCornerShape(10.dp), Cell).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row {
            Text(title, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(valueLabel, color = Dim, fontSize = 13.sp)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onDone,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = it.brm4t.desktopmode.ui.theme.Fdc.accent,
                activeTrackColor = it.brm4t.desktopmode.ui.theme.Fdc.accentFill,
                inactiveTrackColor = Color(0x33FFFFFF),
            ),
        )
    }
}
