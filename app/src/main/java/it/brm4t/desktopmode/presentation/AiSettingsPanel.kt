package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.ai.AiDownloader
import it.brm4t.desktopmode.ai.AiEngine
import it.brm4t.desktopmode.ai.AiModel
import it.brm4t.desktopmode.ai.AiSettings
import it.brm4t.desktopmode.desktop.TextTarget
import it.brm4t.desktopmode.ui.FdcIcons
import it.brm4t.desktopmode.ui.formatEditableText
import it.brm4t.desktopmode.ui.hoverClickable
import it.brm4t.desktopmode.ui.theme.Fdc
import java.util.Locale

/**
 * Impostazioni dell'Assistente: modello (togli dalla memoria, elimina), GPU o CPU, quando
 * liberare la memoria, stile delle risposte, istruzioni personali e le ultime misure.
 * Lo stesso pannello sta nella finestra dell'Assistente e in Impostazioni.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiSettingsPanel(controller: PresentationController, modifier: Modifier = Modifier, scroll: Boolean = true) {
    val context = LocalContext.current
    val ready = AiDownloader.isReady(context)
    var confirmDelete by remember { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxWidth()
            .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Group("Modello") {
            Row(
                Modifier.fillMaxWidth().clip(Fdc.R10).background(Fdc.Raised).border(1.dp, Fdc.Line, Fdc.R10).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFFC4A1FF), Color(0xFF5B5BF0)))),
                    contentAlignment = Alignment.Center,
                ) { Icon(FdcIcons.Spark, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(AiModel.NAME, color = Fdc.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    val where = when {
                        !ready -> "non scaricato"
                        AiEngine.loaded -> "in memoria ora (${AiEngine.backendName})"
                        AiEngine.status == AiEngine.Status.LOADING -> "caricamento…"
                        else -> "scaricato, non in memoria"
                    }
                    Text(String.format(Locale.ITALY, "%.1f GB · %s", AiModel.SIZE / 1e9, where), color = Fdc.Text3, fontSize = 12.sp)
                }
                if (AiEngine.loaded) ToolButton(null, "Togli dalla memoria") { AiEngine.unload() }
                if (ready) {
                    if (confirmDelete) {
                        ToolButton(null, "Annulla") { confirmDelete = false }
                        ToolButton(FdcIcons.Trash, "Elimina davvero", primary = true) {
                            confirmDelete = false
                            AiDownloader.delete(context)
                            AiEngine.modelChanged()
                        }
                    } else {
                        ToolButton(FdcIcons.Trash, "Elimina") { confirmDelete = true }
                    }
                }
            }
            if (confirmDelete) Text("Si liberano ${String.format(Locale.ITALY, "%.1f", AiModel.SIZE / 1e9)} GB; per riusare l'Assistente va riscaricato.", color = Fdc.Warning, fontSize = 12.sp)
        }

        Group("Esegui su", "La GPU è più veloce; la CPU va bene se un gioco o un video stanno usando la grafica.") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppChip("GPU (consigliato)", AiSettings.useGpu) { AiSettings.chooseGpu(true) }
                AppChip("CPU", !AiSettings.useGpu) { AiSettings.chooseGpu(false) }
            }
        }

        Group("Togli il modello dalla memoria dopo", "Senza domande per questo tempo, per lasciare spazio a video e giochi. Si ricarica da solo alla domanda dopo.") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AiSettings.UNLOAD_CHOICES.forEach { (minutes, label) ->
                    AppChip(label, AiSettings.unloadMinutes == minutes) { AiSettings.chooseUnload(minutes) }
                }
            }
        }

        Group("Risposte") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AiSettings.Style.entries.forEach { s ->
                    AppChip(s.label, AiSettings.style == s) { AiSettings.chooseStyle(s) }
                }
            }
        }

        Group("Istruzioni per l'assistente", "Valgono per ogni chat, dalla prossima domanda. Esempio: «Rispondi breve, dammi del tu, mi chiamo Boris».") {
            var editing by remember { mutableStateOf<Pair<Int, Int>?>(null) }
            val target = remember {
                object : TextTarget {
                    override val fullEditor: Boolean get() = true
                    override val multiline: Boolean get() = true
                    override val text: String get() = AiSettings.instructions
                    override fun setText(text: String): Boolean {
                        AiSettings.chooseInstructions(text)
                        return true
                    }
                    override fun setSelection(start: Int, end: Int) {
                        editing = start to end
                    }
                    override fun onKeyboardClosed() {
                        editing = null
                    }
                    override fun submit(): Boolean = true
                }
            }
            Box(
                Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .hoverClickable(shape = Fdc.R10, rest = Fdc.Bar) { controller.requestKeyboard(target) }
                    .border(1.dp, if (editing != null) Fdc.accent.copy(alpha = 0.55f) else Fdc.Line, Fdc.R10)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (AiSettings.instructions.isEmpty() && editing == null) {
                    Text("Nessuna (clicca per scriverle)", color = Fdc.Text3, fontSize = 13.sp)
                } else {
                    Text(formatEditableText(AiSettings.instructions, editing), color = Fdc.Text, fontSize = 13.sp, lineHeight = 19.sp)
                }
            }
            if (AiSettings.instructions.isNotEmpty()) {
                Row { AppChip("Cancella", selected = false, icon = FdcIcons.Trash) { AiSettings.chooseInstructions("") } }
            }
        }

        // Mini-app col permesso «ai» (concesso all'installazione): da qui si può togliere.
        val aiApps = WebApps.list.filter { it.local && MiniAppMeta.PERM_AI in it.permissions }
        Group("Mini-app che possono usare l'AI", "Si concede all'installazione (permesso «AI»); per ridarlo dopo averlo tolto, reinstalla la mini-app.") {
            if (aiApps.isEmpty()) {
                Text("Nessuna.", color = Fdc.Text3, fontSize = 12.sp)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    aiApps.forEach { app ->
                        AppChip("${app.name}  ✕", selected = true) {
                            MiniAppAi.revoke(app.id)
                            WebApps.put(app.copy(permissions = app.permissions - MiniAppMeta.PERM_AI))
                        }
                    }
                }
            }
        }

        // Le ultime misure: utili per capire se GPU/CPU e scarico della memoria vanno bene.
        val stats = buildList {
            if (AiEngine.lastLoadMs > 0) add(String.format(Locale.ITALY, "Caricamento %.1f s", AiEngine.lastLoadMs / 1000.0))
            if (AiEngine.lastFirstMs > 0) add(String.format(Locale.ITALY, "Primo pezzo dopo %.1f s", AiEngine.lastFirstMs / 1000.0))
            if (AiEngine.lastWordsPerSecond > 0) add(String.format(Locale.ITALY, "Ultima risposta %.0f parole/s", AiEngine.lastWordsPerSecond))
        }
        if (stats.isNotEmpty()) Text(stats.joinToString("  ·  "), color = Fdc.Text3, fontSize = 12.sp)
    }
}

@Composable
private fun Group(title: String, detail: String? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(title, color = Fdc.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (detail != null) Text(detail, color = Fdc.Text3, fontSize = 12.sp)
        content()
    }
}
