package it.brm4t.desktopmode.presentation

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.TextTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields

// ------------------------------------------------------------------ Modelli

/** Una finestra di dialogo di FireBrowser sopra la pagina (in attesa di una risposta). */
abstract class FireDialog {
    /** Chiamato una volta sola quando la finestra si chiude (risposta data o annullata). */
    var onFinished: () -> Unit = {}
    private var finished = false

    protected fun finish() {
        if (finished) return
        finished = true
        onFinished()
    }

    /** Chiude senza scegliere (Annulla, Esc, scheda chiusa). */
    abstract fun cancel()
}

/** Richiesta di Gecko: si risponde una volta sola con [respond]. */
abstract class PromptDialog(
    private val result: GeckoResult<PromptDelegate.PromptResponse>,
    private val prompt: PromptDelegate.BasePrompt,
) : FireDialog() {
    private var answered = false
    val title: String? get() = prompt.title?.takeIf { it.isNotBlank() }

    protected fun respond(response: PromptDelegate.PromptResponse) {
        if (answered) return
        answered = true
        runCatching { result.complete(response) }
        finish()
    }

    override fun cancel() = respond(prompt.dismiss())
}

/** Menu a tendina (`<select>`), anche a scelta multipla. */
class ChoiceDialog(
    val prompt: PromptDelegate.ChoicePrompt,
    result: GeckoResult<PromptDelegate.PromptResponse>,
) : PromptDialog(result, prompt) {
    val multiple = prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE

    /** Voci in fila: i gruppi (`<optgroup>`) diventano un'intestazione seguita dalle loro voci. */
    val rows: List<Pair<PromptDelegate.ChoicePrompt.Choice, Boolean>> = buildList {
        fun add(list: Array<PromptDelegate.ChoicePrompt.Choice>?) {
            list?.forEach { c ->
                if (c.items != null) {
                    add(c to true)
                    add(c.items)
                } else if (!c.separator) {
                    add(c to false)
                }
            }
        }
        add(prompt.choices)
    }

    val selected = mutableStateListOf<String>().apply {
        rows.filter { !it.second && it.first.selected }.forEach { add(it.first.id) }
    }

    fun pick(choice: PromptDelegate.ChoicePrompt.Choice) {
        if (choice.disabled) return
        if (multiple) {
            if (choice.id in selected) selected.remove(choice.id) else selected.add(choice.id)
        } else {
            respond(prompt.confirm(choice))
        }
    }

    fun confirmMultiple() = respond(prompt.confirm(selected.toTypedArray()))
}

/** `alert()`. */
class AlertDialog(
    val prompt: PromptDelegate.AlertPrompt,
    result: GeckoResult<PromptDelegate.PromptResponse>,
) : PromptDialog(result, prompt) {
    fun ok() = cancel()
}

/** `confirm()`. */
class ConfirmDialog(
    val prompt: PromptDelegate.ButtonPrompt,
    result: GeckoResult<PromptDelegate.PromptResponse>,
) : PromptDialog(result, prompt) {
    fun answer(yes: Boolean) = respond(
        prompt.confirm(if (yes) PromptDelegate.ButtonPrompt.Type.POSITIVE else PromptDelegate.ButtonPrompt.Type.NEGATIVE),
    )
}

/** `prompt()`: una riga di testo scritta dal telefono. */
class TextDialog(
    val prompt: PromptDelegate.TextPrompt,
    result: GeckoResult<PromptDelegate.PromptResponse>,
) : PromptDialog(result, prompt) {
    var value by mutableStateOf(prompt.defaultValue.orEmpty())
    fun ok() = respond(prompt.confirm(value))
}

/** Nome utente e password chiesti dal server (autenticazione HTTP). */
class AuthDialog(
    val prompt: PromptDelegate.AuthPrompt,
    result: GeckoResult<PromptDelegate.PromptResponse>,
) : PromptDialog(result, prompt) {
    val onlyPassword = prompt.authOptions.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD != 0
    val previousFailed = prompt.authOptions.flags and PromptDelegate.AuthPrompt.AuthOptions.Flags.PREVIOUS_FAILED != 0
    var user by mutableStateOf(prompt.authOptions.username.orEmpty())
    var password by mutableStateOf(prompt.authOptions.password.orEmpty())
    fun ok() = respond(if (onlyPassword) prompt.confirm(password) else prompt.confirm(user, password))
}

/** Caricamento di file (`<input type=file>`): si sceglie dalla memoria del telefono, sulla TV. */
class FileDialog(
    private val context: Context,
    val prompt: PromptDelegate.FilePrompt,
    result: GeckoResult<PromptDelegate.PromptResponse>,
) : PromptDialog(result, prompt) {
    val root: File = Environment.getExternalStorageDirectory()
    var dir by mutableStateOf(File(root, Environment.DIRECTORY_DOWNLOADS).takeIf { it.isDirectory } ?: root)
    val multiple = prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE
    val chosen = mutableStateListOf<File>()

    /** true se il file va bene per il campo (attributo accept: tipi MIME o estensioni). */
    fun accepts(file: File): Boolean {
        val types = prompt.mimeTypes?.filter { it.isNotBlank() }.orEmpty()
        if (types.isEmpty()) return true
        val ext = file.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext).orEmpty()
        return types.any { t ->
            val type = t.trim().lowercase()
            when {
                type.startsWith(".") -> type.removePrefix(".") == ext
                type.endsWith("/*") -> mime.startsWith(type.removeSuffix("*"))
                else -> type == mime
            }
        }
    }

    fun pick(file: File) {
        if (multiple) {
            if (file in chosen) chosen.remove(file) else chosen.add(file)
        } else {
            respond(prompt.confirm(context, Uri.fromFile(file)))
        }
    }

    fun confirmMultiple() {
        if (chosen.isEmpty()) return
        respond(prompt.confirm(context, chosen.map { Uri.fromFile(it) }.toTypedArray()))
    }
}

/** Data, ora, mese o settimana (`<input type=date|time|…>`): si regola con i tasti − e +. */
class DateTimeDialog(
    val prompt: PromptDelegate.DateTimePrompt,
    result: GeckoResult<PromptDelegate.PromptResponse>,
) : PromptDialog(result, prompt) {
    val type = prompt.type
    var value by mutableStateOf(parse(prompt.defaultValue))

    private fun parse(s: String?): LocalDateTime {
        val now = LocalDateTime.now().withSecond(0).withNano(0)
        if (s.isNullOrBlank()) return now
        return runCatching {
            when (type) {
                PromptDelegate.DateTimePrompt.Type.DATE -> LocalDate.parse(s).atTime(0, 0)
                PromptDelegate.DateTimePrompt.Type.MONTH -> YearMonth.parse(s).atDay(1).atTime(0, 0)
                PromptDelegate.DateTimePrompt.Type.WEEK -> {
                    val (y, w) = s.split("-W")
                    LocalDate.of(y.toInt(), 6, 1)
                        .with(IsoFields.WEEK_OF_WEEK_BASED_YEAR, w.toLong())
                        .with(java.time.DayOfWeek.MONDAY).atTime(0, 0)
                }
                PromptDelegate.DateTimePrompt.Type.TIME -> LocalTime.parse(s).atDate(LocalDate.now())
                else -> LocalDateTime.parse(s)
            }
        }.getOrDefault(now)
    }

    /** Il valore nel formato che vuole la pagina. */
    fun formatted(): String = when (type) {
        PromptDelegate.DateTimePrompt.Type.DATE -> value.toLocalDate().toString()
        PromptDelegate.DateTimePrompt.Type.MONTH -> YearMonth.from(value).toString()
        PromptDelegate.DateTimePrompt.Type.WEEK ->
            "%d-W%02d".format(value.get(IsoFields.WEEK_BASED_YEAR), value.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
        PromptDelegate.DateTimePrompt.Type.TIME -> value.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))
        else -> value.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
    }

    fun ok() = respond(prompt.confirm(formatted()))
    fun clear() = respond(prompt.confirm(""))
}

/** Scelta di un colore (`<input type=color>`). */
class ColorDialog(
    val prompt: PromptDelegate.ColorPrompt,
    result: GeckoResult<PromptDelegate.PromptResponse>,
) : PromptDialog(result, prompt) {
    var value by mutableStateOf(prompt.defaultValue?.lowercase() ?: "#000000")
    val palette: List<String> = (prompt.predefinedValues?.toList().orEmpty() + DEFAULT_PALETTE).map { it.lowercase() }.distinct()
    fun ok() = respond(prompt.confirm(value))

    private companion object {
        val DEFAULT_PALETTE = listOf(
            "#000000", "#434343", "#999999", "#cccccc", "#ffffff", "#980000", "#ff0000", "#ff9900",
            "#ffff00", "#00ff00", "#00ffff", "#4a86e8", "#0000ff", "#9900ff", "#ff00ff", "#e6b8af",
            "#f4cccc", "#fce5cd", "#fff2cc", "#d9ead3", "#d0e0e3", "#c9daf8", "#cfe2f3", "#d9d2e9",
        )
    }
}

/** Domanda della pagina con due risposte (lasciare la pagina, reinviare un modulo). */
class PageQuestionDialog(
    val heading: String,
    val message: String,
    val yesLabel: String,
    val noLabel: String,
    prompt: PromptDelegate.BasePrompt,
    result: GeckoResult<PromptDelegate.PromptResponse>,
    private val answer: (Boolean) -> PromptDelegate.PromptResponse,
) : PromptDialog(result, prompt) {
    fun reply(yes: Boolean) = respond(answer(yes))
}

/** Permesso chiesto da un sito: Consenti / Blocca. */
class PermissionDialog(
    val heading: String,
    val message: String,
    private val onAnswer: (Boolean) -> Unit,
) : FireDialog() {
    private var answered = false

    fun reply(allow: Boolean) {
        if (answered) return
        answered = true
        onAnswer(allow)
        finish()
    }

    override fun cancel() = reply(false)
}

/** Campo di una finestra di dialogo, scritto con la tastiera del telefono. */
internal class DialogFieldTarget(
    private val get: () -> String,
    private val set: (String) -> Unit,
    private val onSubmit: () -> Unit,
    /** Campo password: niente suggerimenti di parole. */
    private val secret: Boolean = false,
) : TextTarget {
    override val fullEditor: Boolean get() = true
    override val wordSuggestions: Boolean get() = !secret
    override val text: String get() = get()
    override fun setText(text: String): Boolean {
        set(text)
        return true
    }

    override fun submit(): Boolean {
        onSubmit()
        return true
    }

    override val closeOnSubmit: Boolean get() = true
}

/** Barra "Cerca nella pagina": ogni lettera cerca subito, Invio = occorrenza successiva. */
internal class FindTarget(private val state: FireState, private val tab: FireTab) : TextTarget {
    override val fullEditor: Boolean get() = true
    override val text: String get() = state.findQuery
    override fun setText(text: String): Boolean {
        if (state.active === tab) state.find(text)
        return true
    }

    override fun submit(): Boolean {
        if (state.active === tab) state.find(null)
        return true
    }
}

// ------------------------------------------------------------------ Interfaccia

private val Panel = Color(0xF52A2D36)
private val Muted = Color(0xFF8A8F99)
private val Accent: Color get() = it.brm4t.desktopmode.ui.theme.Fdc.accentFill

/** La finestra di dialogo della scheda, centrata sopra la pagina (che resta oscurata dietro). */
@Composable
fun FireDialogHost(dialog: FireDialog, controller: PresentationController) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            // I clic fuori dalla finestra non arrivano alla pagina; sui menu a tendina chiudono.
            .clickable(remember { MutableInteractionSource() }, indication = null) {
                if (dialog is ChoiceDialog && !dialog.multiple) dialog.cancel()
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(min = 320.dp, max = 560.dp)
                .heightIn(max = 560.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Panel)
                .border(1.dp, Color(0xFF3A3D46), RoundedCornerShape(14.dp))
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (dialog) {
                is ChoiceDialog -> ChoiceContent(dialog)
                is AlertDialog -> {
                    Heading(dialog.title ?: "Messaggio della pagina")
                    Message(dialog.prompt.message)
                    Buttons { DialogButton("OK", primary = true) { dialog.ok() } }
                }
                is ConfirmDialog -> {
                    Heading(dialog.title ?: "Conferma")
                    Message(dialog.prompt.message)
                    Buttons {
                        DialogButton("Annulla") { dialog.answer(false) }
                        DialogButton("OK", primary = true) { dialog.answer(true) }
                    }
                }
                is TextDialog -> {
                    Heading(dialog.title ?: "La pagina chiede un testo")
                    Message(dialog.prompt.message)
                    val target = remember(dialog) {
                        DialogFieldTarget({ dialog.value }, { dialog.value = it }, { dialog.ok() })
                    }
                    // La tastiera del telefono si apre subito: c'è un solo campo.
                    LaunchedEffect(dialog) { controller.requestKeyboard(target) }
                    DialogField(dialog.value, placeholder = "Scrivi dal telefono") { controller.requestKeyboard(target) }
                    Buttons {
                        DialogButton("Annulla") { dialog.cancel() }
                        DialogButton("OK", primary = true) { dialog.ok() }
                    }
                }
                is AuthDialog -> AuthContent(dialog, controller)
                is FileDialog -> FileContent(dialog)
                is DateTimeDialog -> DateTimeContent(dialog)
                is ColorDialog -> ColorContent(dialog)
                is PageQuestionDialog -> {
                    Heading(dialog.heading)
                    Message(dialog.message)
                    Buttons {
                        DialogButton(dialog.noLabel) { dialog.reply(false) }
                        DialogButton(dialog.yesLabel, primary = true) { dialog.reply(true) }
                    }
                }
                is PermissionDialog -> {
                    Heading(dialog.heading)
                    Message(dialog.message)
                    Buttons {
                        DialogButton("Blocca") { dialog.reply(false) }
                        DialogButton("Consenti", primary = true) { dialog.reply(true) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChoiceContent(dialog: ChoiceDialog) {
    dialog.title?.let { Heading(it) }
    dialog.prompt.message?.takeIf { it.isNotBlank() }?.let { Message(it) }
    LazyColumn(Modifier.heightIn(max = 420.dp)) {
        items(dialog.rows) { (choice, isGroup) ->
            if (isGroup) {
                Text(
                    choice.label.orEmpty().uppercase(),
                    color = Muted,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 2.dp),
                )
            } else {
                val on = choice.id in dialog.selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (on && !dialog.multiple) Accent.copy(alpha = 0.2f) else Color.Transparent)
                        .clickable(enabled = !choice.disabled) { dialog.pick(choice) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        when {
                            dialog.multiple -> if (on) "☑" else "☐"
                            on -> "●"
                            else -> "○"
                        },
                        color = if (on) it.brm4t.desktopmode.ui.theme.Fdc.accent else Muted,
                        fontSize = 14.sp,
                        modifier = Modifier.width(26.dp),
                    )
                    Text(
                        choice.label.orEmpty(),
                        color = if (choice.disabled) Color(0xFF5A5E66) else Color.White,
                        fontSize = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    Buttons {
        DialogButton("Annulla") { dialog.cancel() }
        if (dialog.multiple) DialogButton("OK", primary = true) { dialog.confirmMultiple() }
    }
}

@Composable
private fun AuthContent(dialog: AuthDialog, controller: PresentationController) {
    Heading(dialog.title ?: "Accesso richiesto")
    Message(dialog.prompt.message)
    if (dialog.previousFailed) Text("Nome utente o password errati, riprova.", color = Color(0xFFFF8A80), fontSize = 12.sp)
    val passTarget = remember(dialog) { DialogFieldTarget({ dialog.password }, { dialog.password = it }, { dialog.ok() }, secret = true) }
    if (!dialog.onlyPassword) {
        val userTarget = remember(dialog) {
            DialogFieldTarget({ dialog.user }, { dialog.user = it }, { controller.requestKeyboard(passTarget) })
        }
        Text("Nome utente", color = Muted, fontSize = 11.sp)
        DialogField(dialog.user, placeholder = "Clicca per scrivere") { controller.requestKeyboard(userTarget) }
    }
    Text("Password", color = Muted, fontSize = 11.sp)
    DialogField("•".repeat(dialog.password.length), placeholder = "Clicca per scrivere") { controller.requestKeyboard(passTarget) }
    Buttons {
        DialogButton("Annulla") { dialog.cancel() }
        DialogButton("Accedi", primary = true) { dialog.ok() }
    }
}

@Composable
private fun FileContent(dialog: FileDialog) {
    Heading(dialog.title ?: if (dialog.multiple) "Scegli i file da caricare" else "Scegli un file da caricare")
    if (!hasFilesAccess(androidx.compose.ui.platform.LocalContext.current)) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Message("Per scegliere un file serve il permesso \"Accesso a tutti i file\".")
        Buttons {
            DialogButton("Annulla") { dialog.cancel() }
            DialogButton("Concedi (sul telefono)", primary = true) { requestFilesAccess(ctx) }
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ToolButton(it.brm4t.desktopmode.ui.FdcIcons.Up, enabled = dialog.dir != dialog.root, description = "Su di un livello") {
            dialog.dir.parentFile?.let { dialog.dir = it }
        }
        Text(
            "Memoria" + dialog.dir.absolutePath.removePrefix(dialog.root.absolutePath),
            color = Color(0xFFE6E8EC),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    var entries by remember(dialog.dir) { mutableStateOf<List<File>?>(null) }
    LaunchedEffect(dialog.dir) {
        entries = withContext(Dispatchers.IO) {
            dialog.dir.listFiles()
                ?.filter { !it.isHidden && (it.isDirectory || dialog.accepts(it)) }
                ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
                .orEmpty()
        }
    }
    val list = entries
    Box(Modifier.fillMaxWidth().height(320.dp)) {
        when {
            list == null -> Text("Caricamento…", color = Muted, fontSize = 12.sp)
            list.isEmpty() -> Text("Nessun file adatto in questa cartella", color = Muted, fontSize = 12.sp)
            else -> LazyColumn {
                items(list, key = { it.absolutePath }) { f ->
                    val on = f in dialog.chosen
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (on) Accent.copy(alpha = 0.2f) else Color.Transparent)
                            .clickable { if (f.isDirectory) dialog.dir = f else dialog.pick(f) }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (f.isDirectory) "📁" else if (on) "☑" else "📄", fontSize = 15.sp, modifier = Modifier.width(28.dp))
                        Text(f.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    Buttons {
        DialogButton("Annulla") { dialog.cancel() }
        if (dialog.multiple) DialogButton("Carica (${dialog.chosen.size})", primary = true) { dialog.confirmMultiple() }
    }
}

@Composable
private fun DateTimeContent(dialog: DateTimeDialog) {
    val t = dialog.type
    Heading(
        dialog.title ?: when (t) {
            PromptDelegate.DateTimePrompt.Type.TIME -> "Scegli l'ora"
            PromptDelegate.DateTimePrompt.Type.MONTH -> "Scegli il mese"
            PromptDelegate.DateTimePrompt.Type.WEEK -> "Scegli la settimana"
            else -> "Scegli la data"
        },
    )
    val v = dialog.value
    val hasDate = t != PromptDelegate.DateTimePrompt.Type.TIME
    val hasTime = t == PromptDelegate.DateTimePrompt.Type.TIME || t == PromptDelegate.DateTimePrompt.Type.DATETIME_LOCAL
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (t == PromptDelegate.DateTimePrompt.Type.WEEK) {
            Stepper("Settimana", "%02d".format(v.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))) { dialog.value = v.plusWeeks(it.toLong()) }
            Stepper("Anno", v.year.toString()) { dialog.value = v.plusYears(it.toLong()) }
        } else if (hasDate) {
            if (t != PromptDelegate.DateTimePrompt.Type.MONTH) {
                Stepper("Giorno", "%02d".format(v.dayOfMonth)) { dialog.value = v.plusDays(it.toLong()) }
            }
            Stepper("Mese", "%02d".format(v.monthValue)) { dialog.value = v.plusMonths(it.toLong()) }
            Stepper("Anno", v.year.toString()) { dialog.value = v.plusYears(it.toLong()) }
        }
        if (hasTime) {
            Stepper("Ore", "%02d".format(v.hour)) { dialog.value = v.plusHours(it.toLong()) }
            Stepper("Minuti", "%02d".format(v.minute)) { dialog.value = v.plusMinutes(it.toLong()) }
        }
    }
    Text(dialog.formatted(), color = Muted, fontSize = 12.sp)
    Buttons {
        DialogButton("Annulla") { dialog.cancel() }
        DialogButton("Svuota") { dialog.clear() }
        DialogButton("OK", primary = true) { dialog.ok() }
    }
}

/** Valore con − e + (un clic = un passo). */
@Composable
private fun Stepper(label: String, value: String, onStep: (Int) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Muted, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        StepButton("+") { onStep(1) }
        Text(value, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 4.dp))
        StepButton("−") { onStep(-1) }
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(width = 56.dp, height = 30.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF3A3D46)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, fontSize = 16.sp) }
}

@Composable
private fun ColorContent(dialog: ColorDialog) {
    Heading(dialog.title ?: "Scegli un colore")
    val cols = 8
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        dialog.palette.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { hex ->
                    val color = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Black)
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(color)
                            .border(if (hex == dialog.value) 3.dp else 1.dp, if (hex == dialog.value) it.brm4t.desktopmode.ui.theme.Fdc.accent else Color(0xFF55595F), CircleShape)
                            .clickable { dialog.value = hex },
                    )
                }
            }
        }
    }
    Text(dialog.value, color = Muted, fontSize = 12.sp)
    Buttons {
        DialogButton("Annulla") { dialog.cancel() }
        DialogButton("OK", primary = true) { dialog.ok() }
    }
}

// --- Pezzi comuni ---

@Composable
internal fun Heading(text: String) {
    Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Message(text: String?) {
    if (text.isNullOrBlank()) return
    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
        Text(text, color = Color(0xFFD5D8DE), fontSize = 13.sp)
    }
}

@Composable
internal fun Buttons(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) { content() }
}

@Composable
internal fun DialogButton(label: String, primary: Boolean = false, onClick: () -> Unit) {
    Text(
        label,
        color = Color.White,
        fontSize = 13.sp,
        fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (primary) Accent else Color(0xFF3A3D46))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

/** Campo di testo "finto": mostra il valore, un clic apre la tastiera del telefono. */
@Composable
internal fun DialogField(value: String, placeholder: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF1B1D22))
            .border(1.dp, Color(0xFF4A4E58), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            value.ifEmpty { placeholder },
            color = if (value.isEmpty()) Muted else Color.White,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

