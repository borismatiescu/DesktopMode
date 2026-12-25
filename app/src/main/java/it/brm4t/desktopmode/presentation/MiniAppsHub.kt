package it.brm4t.desktopmode.presentation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import it.brm4t.desktopmode.ui.theme.Fdc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * App "Mini-app" (menu Start): gli esempi pronti da installare e le istruzioni da dare a un'AI per
 * crearne di nuove. Esempi e istruzioni arrivano dagli asset generati dal build (task
 * `miniAppAssets`: copia di `miniapp-esempi/` e sezioni `<!-- ai:… -->` del README).
 */
const val APP_MINIAPPS = "miniapps"

private const val TAG = "MiniAppsHub"
private const val EXAMPLES_DIR = "esempi"
private const val AI_DIR = "ai"

/**
 * Un esempio negli asset: nome del file, titolo, descrizione, icona, se è un gioco party (monitor) o
 * della Festa sul telefono ([phone]: si gioca dall'icona 🎉 del telefono, anche senza installarlo).
 */
private class Example(val file: String, val title: String, val description: String?, val icon: Bitmap?, val party: Boolean, val phone: Boolean)

/** Istruzioni per l'AI: [parts] = sezioni del README (in ordine) da copiare insieme. */
private class AiGuide(val title: String, val text: String, val parts: List<String>)

private val GUIDES = listOf(
    AiGuide("Mini-app", "Una pagina HTML da installare sul desktop: strumenti, giochi, quaderni…", listOf("miniapp")),
    AiGuide("Mini-app party", "Un gioco sul monitor con gli amici che giocano dal browser del telefono", listOf("miniapp", "party")),
    AiGuide("Gioco per la Festa sul telefono", "Un gioco senza monitor: tutti sul proprio telefono, stessa pagina, il tuo fa da arbitro", listOf("festa")),
    AiGuide("Pista per Curva", "Un file .pista con una pista nuova per il gioco di kart", listOf("pista")),
)

private val Muted = Color(0xFFB0B4BC)
private val Card = Fdc.Surface

@Composable
fun MiniAppsHubApp(window: InternalWindow, controller: PresentationController) {
    SideEffect { window.title = "Mini-app" }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var examples by remember { mutableStateOf<List<Example>?>(null) }
    LaunchedEffect(Unit) { examples = loadExamples(context) }

    Column(
        Modifier.fillMaxSize().background(Color(0xFF17191E)).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Section("Esempi da installare") {
            // I giochi della Festa sul telefono non si installano: sono già nell'elenco della Festa
            // (icona 🎉 sul telefono senza monitor). Qui restano solo quelli da monitor.
            val all = examples
            val list = all?.filter { !it.phone }
            when {
                list == null -> Text("Lettura…", color = Muted, fontSize = 13.sp)
                list.isEmpty() -> Text("Nessun esempio in questa versione.", color = Muted, fontSize = 13.sp)
                else -> list.forEach { ex ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            ex.icon?.let { Image(remember(it) { it.asImageBitmap() }, contentDescription = null, modifier = Modifier.size(44.dp)) }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                ex.title + if (ex.party) "  · gioco con gli amici" else "",
                                color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                            )
                            ex.description?.let { Text(it, color = Muted, fontSize = 12.sp) }
                        }
                        // Passa dal solito installatore: permessi, Internet e "Aggiorna" se c'è già.
                        HubButton(if (WebApps.list.any { it.local && it.source.equals(ex.file, true) }) "Aggiorna…" else "Installa…", primary = true) {
                            scope.launch {
                                val f = copyExample(context, ex.file)
                                if (f == null) {
                                    Toast.makeText(context, "Esempio non leggibile", Toast.LENGTH_SHORT).show()
                                } else {
                                    controller.open(APP_MINIAPP, MiniAppInstallState(f))
                                }
                            }
                        }
                    }
                }
            }
            val phoneGames = all?.filter { it.phone }.orEmpty()
            if (phoneGames.isNotEmpty()) {
                Text(
                    "Giochi della Festa sul telefono (${phoneGames.joinToString { it.title }}): sono già pronti, " +
                        "si giocano dall'icona 🎉 del telefono senza monitor, senza installarli.",
                    color = Muted, fontSize = 12.sp,
                )
            }
            Text(
                "Gli stessi file si scaricano da GitHub, cartella miniapp-esempi: si possono mandare agli amici.",
                color = Muted, fontSize = 11.sp,
            )
        }

        Section("Creane una con un'AI") {
            Text(
                "Copia le istruzioni, incollale nella chat di un'AI (Claude, ChatGPT, Gemini…) e scrivi sotto cosa vuoi. " +
                    "Salva il file che ti dà e aprilo dal gestore File per installarlo.",
                color = Muted, fontSize = 12.sp,
            )
            GUIDES.forEach { g ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(g.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(g.text, color = Muted, fontSize = 12.sp)
                    }
                    HubButton("Copia", primary = true) {
                        scope.launch {
                            val text = guideText(context, g) ?: return@launch
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Istruzioni per l'AI", text))
                            Toast.makeText(context, "Istruzioni \"${g.title}\" copiate", Toast.LENGTH_SHORT).show()
                        }
                    }
                    HubButton("Condividi", primary = false) {
                        scope.launch {
                            val text = guideText(context, g) ?: return@launch
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                            // Il selettore delle app compare sul telefono.
                            runCatching {
                                context.startActivity(
                                    Intent.createChooser(send, "Istruzioni per l'AI").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                                Toast.makeText(context, "Scegli l'app sul telefono", Toast.LENGTH_SHORT).show()
                            }.onFailure { Log.w(TAG, "Condivisione non riuscita", it) }
                        }
                    }
                }
            }
        }
    }
}

/** Testo da incollare: le sezioni del README e, in fondo, il posto dove scrivere cosa si vuole. */
private suspend fun guideText(context: Context, g: AiGuide): String? = withContext(Dispatchers.IO) {
    runCatching {
        val body = g.parts.joinToString("\n\n---\n\n") { p ->
            context.assets.open("$AI_DIR/$p.md").use { it.readBytes().toString(Charsets.UTF_8) }.trim()
        }
        "Istruzioni per creare: ${g.title} (DesktopMode)\n\n$body\n\n---\n\nCosa voglio:\n"
    }.onFailure { Log.w(TAG, "Istruzioni non lette", it) }.getOrNull()
}

private suspend fun loadExamples(context: Context): List<Example> = withContext(Dispatchers.IO) {
    val names = runCatching { context.assets.list(EXAMPLES_DIR)?.toList() }.getOrNull().orEmpty()
        .filter { it.endsWith(".html", ignoreCase = true) }.sorted()
    names.mapNotNull { name ->
        runCatching {
            val html = context.assets.open("$EXAMPLES_DIR/$name").use { it.readBytes().toString(Charsets.UTF_8) }
            Example(
                file = name,
                title = MiniApps.title(html) ?: name.substringBeforeLast('.'),
                description = MiniAppMeta.description(html),
                icon = MiniAppMeta.icon(html)?.let(WebAppIcons::fromPage),
                party = MiniAppMeta.PERM_PARTY in MiniAppMeta.declared(html),
                phone = MiniAppMeta.phoneParty(html),
            )
        }.onFailure { Log.w(TAG, "Esempio $name non letto", it) }.getOrNull()
    }
}

/** Copia l'esempio in una cartella temporanea con lo stesso nome (l'installatore riconosce gli aggiornamenti dal nome). */
private suspend fun copyExample(context: Context, name: String): File? = withContext(Dispatchers.IO) {
    runCatching {
        val dir = File(context.cacheDir, "miniapp-esempi").apply { mkdirs() }
        File(dir, name).also { f -> context.assets.open("$EXAMPLES_DIR/$name").use { i -> f.outputStream().use { i.copyTo(it) } } }
    }.onFailure { Log.w(TAG, "Esempio $name non copiato", it) }.getOrNull()
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun HubButton(label: String, primary: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = Color.White,
        fontSize = 13.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (primary) Fdc.accentFill else Color(0xFF2E3138))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    )
}
