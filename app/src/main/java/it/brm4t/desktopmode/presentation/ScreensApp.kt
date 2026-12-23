package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.hardware.display.DisplayManager
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.translate
import it.brm4t.desktopmode.desktop.DisplaySettings
import it.brm4t.desktopmode.desktop.PointerShapes
import it.brm4t.desktopmode.ui.drawPointerShape
import it.brm4t.desktopmode.desktop.ScreenChoice
import kotlin.math.roundToInt
import it.brm4t.desktopmode.desktop.ScreenLayout
import it.brm4t.desktopmode.desktop.ScreenSide
import it.brm4t.desktopmode.shizuku.ResolutionControl
import it.brm4t.desktopmode.shizuku.ShizukuShell
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import it.brm4t.desktopmode.RestartActivity
import it.brm4t.desktopmode.desktop.DesktopBackup
import it.brm4t.desktopmode.desktop.DesktopSession

private val Accent = Color(0xFF6A55C8)
private val ChipOff = Color(0xFF2E3138)
private val Muted = Color(0xFFB0B4BC)

/**
 * App "Impostazioni": disposizione dei due monitor (quale è l'1, dove sta il 2),
 * dove si aprono le app, dove stanno icone, widget e taskbar, puntatore e funzioni avanzate.
 */
@Composable
fun ScreensApp(window: InternalWindow, controller: PresentationController) {
    SideEffect { window.title = "Impostazioni" }
    val first = controller.primaryScreen
    val second = controller.secondaryScreen
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF17191E))
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (second == null) {
            Text(
                "Un solo monitor collegato.",
                color = Muted,
                fontSize = 14.sp,
            )
        }

        // Mini mappa: il 2 attaccato al lato scelto dell'1.
        if (first != null) {
            Box(Modifier.fillMaxWidth().height(170.dp), contentAlignment = Alignment.Center) {
                val side = ScreenLayout.secondSide
                val one: @Composable () -> Unit = { MonitorBox(1, first.size.width, first.size.height, active = true) }
                val two: @Composable () -> Unit = {
                    if (second != null) MonitorBox(2, second.size.width, second.size.height, active = false)
                }
                when (side) {
                    ScreenSide.LEFT -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { two(); one() }
                    ScreenSide.RIGHT -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { one(); two() }
                    ScreenSide.TOP -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { two(); one() }
                    ScreenSide.BOTTOM -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { one(); two() }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Identifica schermi", selected = false) { controller.identifyScreens() }
            if (second != null) {
                Chip("Scambia 1 e 2", selected = false) {
                    ScreenLayout.setPrimary(second.key)
                    controller.identifyScreens()
                }
            }
        }

        Section("Lo schermo 2 si trova") {
            Chip("A sinistra", ScreenLayout.secondSide == ScreenSide.LEFT) { ScreenLayout.updateSecondSide(ScreenSide.LEFT) }
            Chip("A destra", ScreenLayout.secondSide == ScreenSide.RIGHT) { ScreenLayout.updateSecondSide(ScreenSide.RIGHT) }
            Chip("Sopra", ScreenLayout.secondSide == ScreenSide.TOP) { ScreenLayout.updateSecondSide(ScreenSide.TOP) }
            Chip("Sotto", ScreenLayout.secondSide == ScreenSide.BOTTOM) { ScreenLayout.updateSecondSide(ScreenSide.BOTTOM) }
        }

        Section("Le app nuove si aprono") {
            Chip("Dove c'è il cursore", ScreenLayout.openOnCursor) { ScreenLayout.updateOpenOnCursor(true) }
            Chip("Sempre sull'1", !ScreenLayout.openOnCursor) { ScreenLayout.updateOpenOnCursor(false) }
        }

        Section("Icone del desktop") {
            Chip("Schermo 1", ScreenLayout.iconsOn == ScreenChoice.FIRST) { ScreenLayout.updateIconsOn(ScreenChoice.FIRST) }
            Chip("Schermo 2", ScreenLayout.iconsOn == ScreenChoice.SECOND) { ScreenLayout.updateIconsOn(ScreenChoice.SECOND) }
            Chip("Entrambi", ScreenLayout.iconsOn == ScreenChoice.BOTH) { ScreenLayout.updateIconsOn(ScreenChoice.BOTH) }
        }

        // Lo sfondo si sceglie aprendo una foto (File → Foto → "Usa come sfondo").
        Section(if (DesktopWallpaper.image == null) "Sfondo (scegli una foto in File → Foto)" else "Sfondo") {
            if (DesktopWallpaper.image != null) {
                val context = LocalContext.current
                if (second != null) {
                    Chip("Schermo 1", ScreenLayout.wallpaperOn == ScreenChoice.FIRST) { ScreenLayout.updateWallpaperOn(ScreenChoice.FIRST) }
                    Chip("Schermo 2", ScreenLayout.wallpaperOn == ScreenChoice.SECOND) { ScreenLayout.updateWallpaperOn(ScreenChoice.SECOND) }
                    Chip("Entrambi", ScreenLayout.wallpaperOn == ScreenChoice.BOTH) { ScreenLayout.updateWallpaperOn(ScreenChoice.BOTH) }
                }
                Chip("Rimuovi (nero)", selected = false) { DesktopWallpaper.clear(context) }
            } else {
                Chip("Apri le foto", selected = false) {
                    val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES)
                    controller.open(APP_FILES, FilesState().apply { if (dir.isDirectory) this.dir = dir })
                }
            }
        }

        if (ScreenLayout.iconOrder.isNotEmpty()) {
            Section("Ordine delle icone (tasto destro su un'icona per spostarla)") {
                Chip("Ripristina ordine", selected = false) { ScreenLayout.updateIconOrder(emptyList()) }
            }
        }

        // Popup delle notifiche in arrivo e notifica di prova (pulsanti + risposta rapida).
        Section("Notifiche") {
            val context = LocalContext.current
            Chip("Popup per 3 s", ScreenLayout.notificationPopups) { ScreenLayout.updateNotificationPopups(true) }
            Chip("Non disturbare", !ScreenLayout.notificationPopups) { ScreenLayout.updateNotificationPopups(false) }
            Chip("Invia notifica di prova", selected = false) { TestNotification.send(context) }
        }

        Section("Widget") {
            Chip("Schermo 1", ScreenLayout.widgetsOn == ScreenChoice.FIRST) { ScreenLayout.updateWidgetsOn(ScreenChoice.FIRST) }
            Chip("Schermo 2", ScreenLayout.widgetsOn == ScreenChoice.SECOND) { ScreenLayout.updateWidgetsOn(ScreenChoice.SECOND) }
        }

        Section("Barra delle applicazioni") {
            Chip("Su entrambi", ScreenLayout.taskbarOnBoth) { ScreenLayout.updateTaskbarOnBoth(true) }
            Chip("Solo sull'1", !ScreenLayout.taskbarOnBoth) { ScreenLayout.updateTaskbarOnBoth(false) }
        }

        Section("Barra in basso") {
            Chip("Si nasconde", !ScreenLayout.taskbarLocked) { ScreenLayout.updateTaskbarLocked(false) }
            Chip("Sempre visibile", ScreenLayout.taskbarLocked) { ScreenLayout.updateTaskbarLocked(true) }
        }

        // Risoluzione e dimensione dell'interfaccia di ogni monitor.
        listOfNotNull(first, second).forEach { screen ->
            MonitorSettings(screen, controller.screenNumber(screen.key), showNumber = second != null)
        }

        PointerSettings()

        BackupSettings()

        AdvancedSettings()

        // Versione e numero di build (stesso numero dell'artifact su GitHub): per capire quale APK è installato.
        val appContext = LocalContext.current
        val build = remember {
            runCatching {
                val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
                "DesktopMode ${info.versionName} · build ${info.longVersionCode}"
            }.getOrDefault("DesktopMode")
        }
        Text(build, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)

    }
}

/**
 * Risoluzione dell'interfaccia (solo con Shizuku) e dimensione dell'interfaccia di un monitor.
 * La frequenza non si sceglie: HyperOS non applica cambi di modalità sui monitor esterni.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonitorSettings(screen: DesktopScreen, number: Int, showNumber: Boolean) {
    val context = LocalContext.current
    // Letto per ricomporre quando la risoluzione cambia davvero.
    val size = screen.size
    val display = remember(screen.displayId, size) {
        context.getSystemService(DisplayManager::class.java)?.getDisplay(screen.displayId)
    } ?: return
    val key = screen.key
    val choice = DisplaySettings.mode(key)
    val current = remember(size) { display.mode }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1F2228))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            (if (showNumber) "Schermo $number — " else "Schermo — ") + display.name,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        // Segnale verso il monitor e, se diversa, la dimensione a cui disegniamo (wm size).
        val rendering = if (size.width != current.physicalWidth || size.height != current.physicalHeight)
            " — interfaccia a ${size.width}×${size.height}" else ""
        Text(
            "Monitor: ${current.physicalWidth}×${current.physicalHeight}, ${current.refreshRate.roundToInt()} Hz$rendering",
            color = Muted,
            fontSize = 12.sp,
        )
        // Risoluzione dell'interfaccia: con Shizuku (wm size), pochi valori con le proporzioni del monitor.
        val scope = rememberCoroutineScope()
        val presets = remember(display) { ResolutionControl.presets(display) }
        if (presets.size > 1) {
            val shizuku = ShizukuShell.ready
            FlowSection(if (shizuku) "Risoluzione" else "Risoluzione (richiede Shizuku)") {
                presets.forEachIndexed { i, p ->
                    val selected = if (i == 0) choice.width == 0 || (choice.width == p.width && choice.height == p.height)
                    else choice.width == p.width && choice.height == p.height
                    Chip(p.label, selected, enabled = shizuku) {
                        DisplaySettings.setMode(key, if (i == 0) DisplaySettings.ModeChoice() else DisplaySettings.ModeChoice(p.width, p.height))
                        scope.launch { ResolutionControl.apply(display) }
                    }
                }
            }
        }
        FlowSection("Dimensione dell'interfaccia") {
            val scale = DisplaySettings.uiScale(key)
            DisplaySettings.UI_SCALES.forEach { (value, label) ->
                Chip(label, scale == value) { DisplaySettings.setUiScale(key, value) }
            }
        }
    }
}

/** Dimensione, colore e velocità del puntatore (valgono ovunque: App interne ed esterne). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PointerSettings() {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1F2228))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Puntatore", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        FlowSection("Stile") {
            DisplaySettings.PointerStyle.entries.forEach { style ->
                PointerStyleOption(style, DisplaySettings.pointerStyle == style) { DisplaySettings.setPointer(style = style) }
            }
        }
        FlowSection("Dimensione") {
            DisplaySettings.POINTER_SIZES.forEach { (value, label) ->
                Chip(label, DisplaySettings.pointerSize == value) { DisplaySettings.setPointer(size = value) }
            }
        }
        FlowSection("Colore") {
            DisplaySettings.POINTER_COLORS.forEach { argb ->
                val selected = DisplaySettings.pointerColor == argb
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(if (selected) 3.dp else 1.dp, if (selected) Color(0xFF9E8CFF) else Color(0xFF55595F), CircleShape)
                        .clickable { DisplaySettings.setPointer(color = argb) },
                )
            }
        }
        FlowSection("Velocità") {
            // La sensibilità si può scegliere anche col cursore nelle impostazioni ⚙ del telefono:
            // si evidenzia la scelta più vicina.
            val nearest = DisplaySettings.POINTER_SPEEDS.minByOrNull { kotlin.math.abs(it - DisplaySettings.pointerSpeed) }
            DisplaySettings.POINTER_SPEEDS.forEach { value ->
                Chip("${(value * 100).roundToInt()}%", nearest == value) {
                    DisplaySettings.setPointer(speed = value)
                }
            }
        }
        Text("Scorrimento e PC (KDE): ⚙ sul telefono", color = Muted, fontSize = 11.sp)
    }
}

/** Anteprima di uno stile del puntatore, col colore scelto. */
@Composable
private fun PointerStyleOption(style: DisplaySettings.PointerStyle, selected: Boolean, onClick: () -> Unit) {
    val shape = remember(style) { PointerShapes.path(style).asComposePath() }
    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Accent else ChipOff)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        androidx.compose.foundation.Canvas(Modifier.size(40.dp)) {
            val unit = size.minDimension / 24f
            // Le frecce partono dall'alto a sinistra, il pallino sta al centro.
            val at = if (style == DisplaySettings.PointerStyle.DOT) center else androidx.compose.ui.geometry.Offset(unit * 6f, unit * 2f)
            translate(at.x, at.y) {
                drawPointerShape(
                    shape,
                    style,
                    Color(DisplaySettings.pointerColor),
                    Color(DisplaySettings.pointerOutline),
                    unit,
                )
            }
        }
        Text(style.label, color = Color.White, fontSize = 12.sp)
    }
}

/**
 * Backup della plancia: esporta in Download e importa da lì (es. dal telefono al tablet).
 * L'importazione sostituisce tutto e riavvia l'app, quindi chiede conferma.
 */
@Composable
private fun BackupSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { androidx.compose.runtime.mutableStateOf(false) }
    var backups by remember { mutableStateOf<List<java.io.File>?>(null) }
    var pending by remember { mutableStateOf<java.io.File?>(null) }

    Section("Backup della plancia") {
        Chip("Esporta in Download", selected = false, enabled = !busy) {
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
        }
        Chip("Importa…", selected = backups != null, enabled = !busy) {
            pending = null
            if (!hasFilesAccess(context)) {
                status = "Serve l'accesso ai file: concedilo sul telefono e riprova"
                requestFilesAccess(context)
            } else {
                backups = DesktopBackup.findBackups()
                status = if (backups.isNullOrEmpty()) {
                    "Nessun backup in Download (file ${DesktopBackup.FILE_PREFIX}….zip)"
                } else {
                    null
                }
            }
        }
    }
    val list = backups
    if (!list.isNullOrEmpty() && pending == null) {
        FlowSection("Scegli il backup da importare") {
            list.take(6).forEach { f ->
                Chip(f.name.removeSuffix(".zip") + " · " + formatFileSize(f.length()), selected = false) { pending = f }
            }
        }
    }
    pending?.let { f ->
        Text(
            "Importando ${f.name} plancia, finestre, web app, mini-app, segnalibri e impostazioni di " +
                "questo dispositivo vengono sostituiti, poi l'app si riavvia. Accessi ai siti e dati " +
                "del browser non sono nel backup.",
            color = Muted,
            fontSize = 12.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Importa e riavvia", selected = true, enabled = !busy) {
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
            Chip("Annulla", selected = false, enabled = !busy) { pending = null }
        }
    }
    status?.let { Text(it, color = Muted, fontSize = 12.sp) }
}

/** Come [Section] ma le voci vanno a capo se non ci stanno. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowSection(title: String, chips: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Color(0xFFD5D8DE), fontSize = 13.sp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { chips() }
    }
}

/** Monitor nella mini mappa, proporzionato alla risoluzione. */
@Composable
private fun MonitorBox(number: Int, width: Int, height: Int, active: Boolean) {
    val h = 110f
    val w = if (height > 0) (h * width / height).coerceIn(80f, 260f) else 196f
    Box(
        Modifier
            .size(w.dp, h.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) Accent else Color(0xFF3B3F48))
            .border(2.dp, Color(0x55FFFFFF), RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(number.toString(), color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
            if (width > 0) Text("$width×$height", color = Color(0xCCFFFFFF), fontSize = 11.sp)
        }
    }
}

@Composable
private fun Section(title: String, chips: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        label,
        color = if (enabled) Color.White else Color(0xFF7A7F88),
        fontSize = 13.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected && enabled) Accent else ChipOff)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
