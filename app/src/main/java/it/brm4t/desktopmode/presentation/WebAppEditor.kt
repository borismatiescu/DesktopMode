package it.brm4t.desktopmode.presentation

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.TextTarget
import it.brm4t.desktopmode.ui.formatEditableText

/** Finestra "Nuova web app" / "Modifica web app". */
const val APP_WEBAPP_EDIT = "webappedit"

/**
 * Bozza di una web app: nome e icona scelti nella finestra di creazione/modifica.
 * Icona: [SITE] = quella del manifest del sito, [CURRENT] = quella che ha già, altrimenti una della lista.
 */
class WebAppDraft(
    /** null = nuova web app. */
    val existing: WebApp?,
    val startUrl: String,
    val scopeHost: String,
    initialName: String,
    /** Icona del manifest (url, maskable), se il sito ne ha una. */
    val manifestIcon: Pair<String, Boolean>?,
) {
    var name by mutableStateOf(initialName)
    var nameSelection by mutableStateOf<Pair<Int, Int>?>(null)
    var siteIcon by mutableStateOf<Bitmap?>(null)
    var siteIconState by mutableStateOf(if (manifestIcon != null) LOADING else NONE)
    var choice by mutableStateOf(
        when {
            existing != null -> CURRENT
            manifestIcon != null -> SITE
            else -> WebAppIcons.DEFAULT
        },
    )

    companion object {
        const val SITE = "_site"
        const val CURRENT = "_current"
        const val NONE = 0
        const val LOADING = 1
        const val READY = 2
        const val FAILED = 3

        /** Dalla scheda aperta: nome e indirizzo di partenza dal manifest se c'è, altrimenti dalla pagina. */
        fun fromTab(tab: FireTab): WebAppDraft {
            val m = tab.manifest
            val host = tab.host.orEmpty()
            val name = m?.optString("short_name")?.takeIf { it.isNotBlank() }
                ?: m?.optString("name")?.takeIf { it.isNotBlank() }
                ?: tab.title.takeIf { it.isNotBlank() }
                ?: host.removePrefix("www.")
            // Partenza: la "home" dell'app indicata dal sito (se è sullo stesso sito), altrimenti la pagina aperta.
            val start = m?.optString("start_url")?.takeIf { it.isNotBlank() }
                ?.let { s -> runCatching { java.net.URI(tab.url).resolve(s).toString() }.getOrNull() }
                ?.takeIf { it.startsWith("http") && Uri.parse(it).host?.endsWith(host.removePrefix("www.")) == true }
                ?: tab.url
            return WebAppDraft(null, WebApps.cleanStartUrl(start), host, name.take(40), WebAppIcons.manifestIconUrl(m, tab.url))
        }

        fun forEdit(app: WebApp) = WebAppDraft(app, app.startUrl, app.scopeHost, app.name, null)
    }
}

private class WebAppNameTarget(private val draft: WebAppDraft) : TextTarget {
    override val fullEditor: Boolean get() = true
    override val text: String get() = draft.name
    override fun setText(text: String): Boolean {
        draft.name = text.take(40)
        return true
    }
    override fun setSelection(start: Int, end: Int) {
        draft.nameSelection = start to end
    }
    override fun onKeyboardClosed() {
        draft.nameSelection = null
    }
    override fun submit(): Boolean = true
    override val closeOnSubmit: Boolean get() = true
}

private val Muted = Color(0xFFB0B4BC)
private val Accent: Color get() = it.brm4t.desktopmode.ui.theme.Fdc.accentFill

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebAppEditorApp(window: InternalWindow, controller: PresentationController) {
    val draft = window.state as? WebAppDraft ?: return
    val context = LocalContext.current
    SideEffect { window.title = if (draft.existing == null) "Nuova web app" else "Modifica web app" }
    // Icona del sito: la scarichiamo una volta.
    LaunchedEffect(draft.manifestIcon) {
        val m = draft.manifestIcon ?: return@LaunchedEffect
        if (draft.siteIconState != WebAppDraft.LOADING) return@LaunchedEffect
        val bmp = WebAppIcons.downloadSiteIcon(context, m.first, m.second, private = false)
        draft.siteIcon = bmp
        draft.siteIconState = if (bmp != null) WebAppDraft.READY else WebAppDraft.FAILED
        // Icona del sito non scaricabile: si passa alla lista.
        if (bmp == null && draft.choice == WebAppDraft.SITE) draft.choice = WebAppIcons.DEFAULT
    }
    // Mini-app: l'icona dichiarata dalla sua pagina si offre come "Della pagina" (si può tornare a quella
    // anche dopo averne scelta un'altra, o dopo un aggiornamento che l'ha cambiata).
    LaunchedEffect(draft.existing) {
        val app = draft.existing?.takeIf { it.local } ?: return@LaunchedEffect
        if (draft.siteIconState != WebAppDraft.NONE) return@LaunchedEffect
        draft.siteIconState = WebAppDraft.LOADING
        val bmp = MiniApps.pageIcon(context, app)
        draft.siteIcon = bmp
        draft.siteIconState = if (bmp != null) WebAppDraft.READY else WebAppDraft.NONE
    }
    val local = draft.existing?.local == true
    val presetIcons = remember { WebAppIcons.PRESETS.associate { it.key to WebAppIcons.render(it.key).asImageBitmap() } }
    val currentIcon = remember(draft.existing) { draft.existing?.let { WebApps.icon(it) } }
    val siteImage = remember(draft.siteIcon) { draft.siteIcon?.asImageBitmap() }
    val preview: ImageBitmap? = when (draft.choice) {
        WebAppDraft.SITE -> siteImage
        WebAppDraft.CURRENT -> currentIcon
        else -> presetIcons[draft.choice]
    }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF17191E)).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Anteprima + nome.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                preview?.let { Image(it, contentDescription = null, modifier = Modifier.size(64.dp)) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Nome", color = Muted, fontSize = 12.sp)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF2B2E38))
                        .then(if (draft.nameSelection != null) Modifier.border(1.dp, it.brm4t.desktopmode.ui.theme.Fdc.accent, RoundedCornerShape(10.dp)) else Modifier)
                        .clickable { controller.requestKeyboard(WebAppNameTarget(draft)) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (draft.name.isEmpty() && draft.nameSelection == null) {
                        Text("Clicca e scrivi dal telefono", color = Color(0xFF8A8F99), fontSize = 14.sp)
                    } else {
                        Text(formatEditableText(draft.name, draft.nameSelection), color = Color.White, fontSize = 14.sp, maxLines = 1)
                    }
                }
                Text(draft.startUrl, color = Color(0xFF8A8F99), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Text("Icona", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Icona attuale (modifica) e icona del sito (dal manifest).
            currentIcon?.let { IconOption(it, "Attuale", draft.choice == WebAppDraft.CURRENT) { draft.choice = WebAppDraft.CURRENT } }
            when (draft.siteIconState) {
                WebAppDraft.READY -> siteImage?.let {
                    IconOption(it, if (local) "Della pagina" else "Del sito", draft.choice == WebAppDraft.SITE) { draft.choice = WebAppDraft.SITE }
                }
                WebAppDraft.LOADING -> Text(if (local) "Icona della pagina…" else "Icona del sito…", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 18.dp))
                else -> Unit
            }
            WebAppIcons.PRESETS.forEach { p ->
                IconOption(presetIcons.getValue(p.key), null, draft.choice == p.key) { draft.choice = p.key }
            }
        }
        if (draft.existing == null && draft.manifestIcon == null) {
            Text("Questo sito non ha un'icona da app: scegline una dalla lista.", color = Muted, fontSize = 12.sp)
        } else if (draft.siteIconState == WebAppDraft.FAILED) {
            Text("L'icona del sito non si è scaricata: scegline una dalla lista.", color = Muted, fontSize = 12.sp)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val canSave = draft.name.isNotBlank() && preview != null
            EditorButton(if (draft.existing == null) "Crea" else "Salva", primary = true, enabled = canSave) {
                val name = draft.name.trim()
                val preset = draft.choice.takeIf { it != WebAppDraft.SITE && it != WebAppDraft.CURRENT }
                val site = if (draft.choice == WebAppDraft.SITE) draft.siteIcon else null
                val existing = draft.existing
                if (existing == null) {
                    WebApps.add(name, draft.startUrl, draft.scopeHost, preset, site)
                    android.widget.Toast.makeText(context, "\"$name\" aggiunta al desktop e al menu", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    WebApps.update(existing, name, preset, site)
                }
                controller.close(window)
            }
            EditorButton("Annulla", primary = false) { controller.close(window) }
        }
    }
}

@Composable
private fun IconOption(image: ImageBitmap, label: String?, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(54.dp)
                .clip(CircleShape)
                .border(if (selected) 3.dp else 0.dp, if (selected) it.brm4t.desktopmode.ui.theme.Fdc.accent else Color.Transparent, CircleShape)
                .clickable(onClick = onClick)
                .padding(4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Image(image, contentDescription = label, modifier = Modifier.size(46.dp))
        }
        label?.let { Text(it, color = Muted, fontSize = 10.sp) }
    }
}

@Composable
private fun EditorButton(label: String, primary: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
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
