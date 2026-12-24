package it.brm4t.desktopmode.presentation

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.io.File

/** Finestra aperta su un file .html: installarlo come mini-app, aprirlo una volta o leggerlo. */
const val APP_MINIAPP = "miniapp"

class MiniAppInstallState(val file: File) {
    var info by mutableStateOf<MiniApps.Info?>(null)
    var loaded by mutableStateOf(false)
    /** Internet consentito alla pagina (di serie sì solo se la pagina usa risorse esterne). */
    var allowNet by mutableStateOf(false)
    /** Permessi del ponte `window.fdc` concessi (di serie tutti quelli dichiarati dalla pagina). */
    var permissions by mutableStateOf<Set<String>>(emptySet())
    var busy by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
}

private val Muted = Color(0xFFB0B4BC)
private val Accent: Color get() = it.brm4t.desktopmode.ui.theme.Fdc.accentFill
private val Warn = Color(0xFFFFCC80)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MiniAppInstallerApp(window: InternalWindow, controller: PresentationController) {
    val state = window.state as? MiniAppInstallState ?: return
    // ("Mini-app" è l'app con esempi e istruzioni: questa è l'installazione di un file.)
    SideEffect { window.title = "Installa mini-app" }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.file) {
        if (!state.loaded) {
            val info = MiniApps.inspect(state.file)
            state.info = info
            state.allowNet = info?.hosts?.isNotEmpty() == true
            state.permissions = info?.permissions?.toSet().orEmpty()
            state.loaded = true
        }
    }
    val info = state.info
    val existing = remember(info) { info?.let { MiniApps.findInstalled(state.file, it.title) } }
    val name = info?.title ?: state.file.nameWithoutExtension

    fun action(block: suspend () -> Unit) {
        if (state.busy) return
        state.busy = true
        state.message = null
        scope.launch {
            block()
            state.busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF17191E)).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Icona della pagina (se ne dichiara una) accanto al nome: sarà quella della mini-app.
        val pageIcon = remember(info) { info?.icon?.asImageBitmap() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            pageIcon?.let { Image(it, contentDescription = null, modifier = Modifier.size(48.dp)) }
            Column {
                Text(name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    state.file.name + (info?.let { " — " + formatSize(it.size) } ?: ""),
                    color = Muted,
                    fontSize = 12.sp,
                )
                info?.description?.let { Text(it, color = Color(0xFFD0D3D9), fontSize = 13.sp) }
            }
        }
        if (!state.loaded) {
            Text("Lettura del file…", color = Muted, fontSize = 13.sp)
            return@Column
        }
        if (info == null) {
            Text("Il file non si può leggere o è troppo grande.", color = Color(0xFFFF8A80), fontSize = 13.sp)
            return@Column
        }
        existing?.let {
            Text("Già installata come \"${it.name}\": puoi aggiornarla (i suoi dati restano).", color = Warn, fontSize = 13.sp)
        }

        // Internet: la pagina usa siti esterni? Si sceglie se lasciarla collegare.
        if (info.hosts.isEmpty()) {
            Text("La pagina non usa risorse da Internet.", color = Muted, fontSize = 12.sp)
        } else {
            Text(
                "La pagina rimanda a: " + info.hosts.take(6).joinToString(", ") +
                    if (info.hosts.size > 6) " e altri ${info.hosts.size - 6}" else "",
                color = Muted,
                fontSize = 12.sp,
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF22252C))
                .clickable(enabled = !state.busy) { state.allowNet = !state.allowNet }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (state.allowNet) "☑" else "☐", color = Color.White, fontSize = 18.sp)
            Column {
                Text("Consenti Internet", color = Color.White, fontSize = 14.sp)
                Text(
                    if (state.allowNet) "La pagina può caricare librerie e inviare dati a qualsiasi sito."
                    else "Bloccato: la pagina usa solo sé stessa e non può inviare dati fuori.",
                    color = Muted,
                    fontSize = 11.sp,
                )
            }
        }
        // Funzioni dell'app chieste dalla pagina (<meta name="fdc-permissions">): si concedono una per una.
        if (info.permissions.isNotEmpty()) {
            Text("La pagina chiede di usare:", color = Color.White, fontSize = 13.sp)
            info.permissions.forEach { perm ->
                val on = perm in state.permissions
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF22252C))
                        .clickable(enabled = !state.busy) {
                            state.permissions = if (on) state.permissions - perm else state.permissions + perm
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(if (on) "☑" else "☐", color = Color.White, fontSize = 18.sp)
                    Text(MiniAppBridge.describe(perm), color = Color.White, fontSize = 13.sp)
                }
            }
            Text(
                "Le funzioni non concesse restano bloccate (\"Apri una volta\" non ne concede nessuna).",
                color = Muted,
                fontSize = 11.sp,
            )
        }
        Text(
            if (state.permissions.isEmpty() || info.permissions.isEmpty()) {
                "La mini-app gira isolata nel browser: non vede i tuoi file né le funzioni dell'app. "
            } else {
                "La mini-app gira isolata nel browser e usa solo le funzioni spuntate sopra. "
            } + "Installala solo se ti fidi di chi l'ha creata.",
            color = Muted,
            fontSize = 11.sp,
        )

        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (existing != null) {
                ActionButton("Aggiorna", primary = true, enabled = !state.busy) {
                    action {
                        val app = MiniApps.update(context, existing, state.file, state.allowNet, state.permissions)
                        if (app == null) {
                            state.message = "Aggiornamento non riuscito."
                        } else {
                            controller.reloadWebApp(app)
                            Toast.makeText(context, "\"${app.name}\" aggiornata", Toast.LENGTH_SHORT).show()
                            controller.close(window)
                        }
                    }
                }
            }
            ActionButton(if (existing == null) "Installa sul desktop" else "Installa come nuova", primary = existing == null, enabled = !state.busy) {
                action {
                    val app = MiniApps.install(context, state.file, name, state.allowNet, state.permissions, info.icon)
                    if (app == null) {
                        state.message = "Installazione non riuscita."
                    } else {
                        Toast.makeText(context, "\"${app.name}\" aggiunta al desktop e al menu", Toast.LENGTH_SHORT).show()
                        controller.close(window)
                        // Nome e icona si scelgono subito, con la finestra delle web app.
                        controller.open(APP_WEBAPP_EDIT, WebAppDraft.forEdit(app))
                    }
                }
            }
            ActionButton("Apri una volta", primary = false, enabled = !state.busy) {
                action {
                    val url = MiniApps.openOnce(context, state.file, state.allowNet)
                    if (url == null) {
                        state.message = "Apertura non riuscita."
                    } else {
                        controller.close(window)
                        controller.openInBrowser(url)
                    }
                }
            }
            ActionButton("Apri come testo", primary = false, enabled = !state.busy) {
                controller.close(window)
                controller.open(APP_NOTES, NotesState(state.file))
            }
        }
        state.message?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 13.sp) }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format(java.util.Locale.ITALY, "%.1f MB", bytes / (1024.0 * 1024.0))
}

@Composable
private fun ActionButton(label: String, primary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (enabled) Color.White else Color(0xFF7A7F88),
        fontSize = 14.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (primary && enabled) Accent else Color(0xFF2E3138))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp),
    )
}
