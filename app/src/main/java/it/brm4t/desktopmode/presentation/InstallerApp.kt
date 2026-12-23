package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import it.brm4t.desktopmode.shizuku.ApkInstaller
import it.brm4t.desktopmode.shizuku.ShizukuShell
import kotlinx.coroutines.launch
import java.io.File

/** Stato della finestra "Installa app" aperta su un file .apk. */
class InstallerState(val file: File) {
    var info by mutableStateOf<ApkInstaller.Info?>(null)
    var loaded by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var success by mutableStateOf(false)
}

/**
 * Conferma e installazione di un APK (punto 8 del piano Shizuku).
 * Con Shizuku installa subito; senza apre l'installer di Android sul telefono.
 */
@Composable
fun InstallerApp(window: InternalWindow) {
    val state = window.state as? InstallerState ?: return
    SideEffect { window.title = "Installa app" }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.file) {
        if (!state.loaded) {
            state.info = ApkInstaller.inspect(context, state.file)
            state.loaded = true
        }
    }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF17191E)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val info = state.info
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            info?.icon?.let {
                Image(it.toBitmap(96, 96).asImageBitmap(), contentDescription = null, modifier = Modifier.size(56.dp))
            }
            Column {
                Text(info?.label ?: state.file.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                if (info != null) {
                    Text(info.packageName, color = Color(0xFFB0B4BC), fontSize = 12.sp)
                    Text(
                        "Versione ${info.versionName ?: "?"}" +
                            (info.installedVersion?.let { " — installata: $it" } ?: " — nuova app"),
                        color = Color(0xFFB0B4BC),
                        fontSize = 12.sp,
                    )
                }
            }
        }
        if (state.loaded && info == null) {
            Text("Il file non è un APK valido.", color = Color(0xFFFF8A80), fontSize = 13.sp)
            return@Column
        }
        Text(
            if (ShizukuShell.ready) "Installazione diretta con Shizuku: nessuna conferma sul telefono."
            else "Senza Shizuku si apre l'installer di Android sul telefono: conferma lì.",
            color = Color(0xFFB0B4BC),
            fontSize = 12.sp,
        )
        if (!state.success) {
            Text(
                when {
                    state.busy -> "Installazione in corso…"
                    info?.installedVersion != null -> "Aggiorna"
                    else -> "Installa"
                },
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (state.busy || !state.loaded) Color(0xFF2E3138) else it.brm4t.desktopmode.ui.theme.Fdc.accentFill)
                    .clickable(enabled = !state.busy && state.loaded) {
                        state.busy = true
                        state.message = null
                        scope.launch {
                            when (val r = ApkInstaller.install(context, state.file)) {
                                ApkInstaller.Outcome.Installed -> {
                                    state.success = true
                                    state.message = "Installata."
                                }
                                ApkInstaller.Outcome.SystemInstaller -> state.message = "Conferma l'installazione sul telefono."
                                is ApkInstaller.Outcome.Failed -> state.message = "Non installata: ${r.reason}"
                            }
                            state.busy = false
                        }
                    }
                    .padding(horizontal = 18.dp, vertical = 9.dp),
            )
        }
        state.message?.let {
            Text(it, color = if (state.success) Color(0xFF69F0AE) else Color(0xFFE6E8EC), fontSize = 13.sp)
        }
    }
}
