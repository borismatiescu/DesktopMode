package it.brm4t.desktopmode.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import it.brm4t.desktopmode.ui.hoverClickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.brm4t.desktopmode.desktop.TextTarget
import it.brm4t.desktopmode.shizuku.ShizukuShell
import it.brm4t.desktopmode.ui.formatEditableText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Stato del Terminale: righe stampate, riga in scrittura, cartella corrente e cronologia.
 * Con Shizuku i comandi girano con i permessi di `adb shell`; senza, con quelli dell'app.
 */
class TerminalState {
    enum class Kind { COMMAND, OUTPUT, ERROR, INFO }
    data class Line(val text: String, val kind: Kind)

    val lines = mutableStateListOf<Line>()
    var input by mutableStateOf("")
    var selection by mutableStateOf<Pair<Int, Int>?>(null)
    var cwd by mutableStateOf("/sdcard")
    var busy by mutableStateOf(false)
    private val history = mutableListOf<String>()
    private var historyPos = 0

    init {
        print(
            "Terminale: scrivi un comando come in \"adb shell\" (il prefisso \"adb shell\" si può omettere).\n" +
                "Senza Shizuku i comandi hanno solo i permessi dell'app. \"clear\" pulisce lo schermo.",
            Kind.INFO,
        )
    }

    fun print(text: String, kind: Kind) {
        text.trimEnd('\n').split('\n').forEach { lines.add(Line(it, kind)) }
        // Teniamo le ultime righe: un comando lungo (es. logcat) non riempie la memoria.
        if (lines.size > MAX_LINES) lines.removeRange(0, lines.size - MAX_LINES)
    }

    fun historyStep(back: Boolean) {
        if (history.isEmpty()) return
        historyPos = (historyPos + if (back) -1 else 1).coerceIn(0, history.size)
        input = history.getOrNull(historyPos) ?: ""
    }

    /** Esegue la riga scritta. */
    fun submit(scope: CoroutineScope) {
        val raw = input.trim()
        if (busy) return
        input = ""
        if (raw.isEmpty()) return
        if (history.lastOrNull() != raw) history.add(raw)
        historyPos = history.size
        val prompt = promptText()
        print("$prompt $raw", Kind.COMMAND)
        val cmd = stripAdb(raw) ?: return
        when {
            cmd == "clear" || cmd == "cls" -> {
                lines.clear()
                return
            }
            cmd == "cd" || cmd.startsWith("cd ") -> {
                val target = cmd.removePrefix("cd").trim().ifEmpty { "/sdcard" }
                busy = true
                scope.launch {
                    val r = run("cd ${ShizukuShell.quote(cwd)} && cd $target && pwd")
                    if (r.code == 0) cwd = r.output.trim().lineSequence().lastOrNull() ?: cwd
                    else print(r.output.ifBlank { "cd: $target: cartella non trovata" }, Kind.ERROR)
                    busy = false
                }
                return
            }
        }
        busy = true
        scope.launch {
            val r = run("cd ${ShizukuShell.quote(cwd)} 2>/dev/null; $cmd")
            if (r.output.isNotEmpty()) print(r.output, if (r.code == 0) Kind.OUTPUT else Kind.ERROR)
            when (r.code) {
                0 -> Unit
                TIMEOUT -> print("(fermato dopo ${TIMEOUT_MS / 1000} s: i comandi che non finiscono da soli, come logcat senza -d, non sono supportati)", Kind.INFO)
                else -> print("(codice di uscita ${r.code})", Kind.INFO)
            }
            busy = false
        }
    }

    fun promptText(): String = (if (ShizukuShell.ready) "shell" else "app") + ":" + cwd + " $"

    /** "adb shell X" → "X"; gli altri comandi adb (install, push…) qui non hanno senso. */
    private fun stripAdb(cmd: String): String? {
        if (!cmd.startsWith("adb ") && cmd != "adb") return cmd
        val rest = cmd.removePrefix("adb").trim()
        if (rest.startsWith("shell")) return rest.removePrefix("shell").trim().ifEmpty {
            print("Sei già nella shell: scrivi direttamente il comando.", Kind.INFO)
            null
        }
        print(
            "\"adb $rest\" si usa dal PC. Qui scrivi i comandi della shell " +
                "(per installare: pm install /sdcard/Download/app.apk).",
            Kind.INFO,
        )
        return null
    }

    private data class Result(val code: Int, val output: String)

    private suspend fun run(command: String): Result {
        ShizukuShell.exec(command, TIMEOUT_MS)?.let { return Result(if (it.code == -1) TIMEOUT else it.code, it.output) }
        // Senza Shizuku: shell con i permessi dell'app.
        return withContext(Dispatchers.IO) {
            runCatching {
                val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
                val out = StringBuilder()
                val reader = Thread {
                    runCatching { p.inputStream.bufferedReader().forEachLine { if (out.length < MAX_OUTPUT) out.append(it).append('\n') } }
                }.apply { start() }
                val done = p.waitFor(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                if (!done) p.destroyForcibly()
                reader.join(1_000)
                Result(if (done) p.exitValue() else TIMEOUT, out.toString())
            }.getOrElse { Result(1, it.message ?: "Errore") }
        }
    }

    private companion object {
        const val MAX_LINES = 3_000
        const val MAX_OUTPUT = 512 * 1024
        const val TIMEOUT_MS = 30_000L
        const val TIMEOUT = -999
    }
}

/** Scrittura dal telefono nella riga del terminale; Invio esegue e la tastiera resta aperta. */
private class TerminalTextTarget(
    private val state: TerminalState,
    private val scope: CoroutineScope,
) : TextTarget {
    override val fullEditor: Boolean get() = true
    override val wordSuggestions: Boolean get() = false
    override val text: String get() = state.input
    override fun setText(text: String): Boolean {
        state.input = text
        return true
    }
    override fun setSelection(start: Int, end: Int) {
        state.selection = start to end
    }
    override fun onKeyboardClosed() {
        state.selection = null
    }
    override fun submit(): Boolean {
        state.submit(scope)
        return true
    }
}

private val TermBg = Color(0xFF0F1014)
private val TermText = Color(0xFFD7DAE0)

@Composable
fun TerminalApp(window: InternalWindow, controller: PresentationController) {
    val state = window.state as? TerminalState ?: return
    SideEffect { window.title = "Terminale" + if (ShizukuShell.ready) " (adb shell)" else " (permessi app)" }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    fun keyboard() = controller.requestKeyboard(TerminalTextTarget(state, scope))
    // Sempre in fondo: nuove righe e riga in scrittura.
    LaunchedEffect(state.lines.size) {
        listState.scrollToItem(state.lines.size)
    }

    Column(Modifier.fillMaxSize().background(TermBg)) {
        // Barra: cronologia, pulisci e qualche comando pronto.
        // Barra comune delle app (stessa altezza e pulsanti); il terminale resta più scuro.
        AppToolbar(Modifier.background(it.brm4t.desktopmode.ui.theme.Fdc.Bg).horizontalScroll(rememberScrollState())) {
            ToolButton(it.brm4t.desktopmode.ui.FdcIcons.Keyboard, "Scrivi") { keyboard() }
            ToolButton(it.brm4t.desktopmode.ui.FdcIcons.ChevronUp, "Prec.") { state.historyStep(back = true) }
            ToolButton(it.brm4t.desktopmode.ui.FdcIcons.ChevronDown, "Succ.") { state.historyStep(back = false) }
            ToolButton(it.brm4t.desktopmode.ui.FdcIcons.Trash, "Pulisci") { state.lines.clear() }
            Spacer(Modifier.width(8.dp))
            listOf(
                "ls -la",
                "pm list packages -3",
                "dumpsys battery",
                "getprop ro.product.model",
                "df -h",
            ).forEach { preset ->
                TermButton(preset) {
                    state.input = preset
                    state.submit(scope)
                }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().clickable { keyboard() }.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            itemsIndexed(state.lines) { _, line ->
                Text(
                    line.text,
                    color = when (line.kind) {
                        TerminalState.Kind.COMMAND -> Color(0xFF7EE787)
                        TerminalState.Kind.OUTPUT -> TermText
                        TerminalState.Kind.ERROR -> Color(0xFFFF7B72)
                        TerminalState.Kind.INFO -> Color(0xFF8B949E)
                    },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                )
            }
            item {
                Row {
                    Text(state.promptText() + " ", color = Color(0xFF7EE787), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    if (state.busy) {
                        Text("in esecuzione…", color = Color(0xFF8B949E), fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    } else {
                        Text(
                            formatEditableText(
                                state.input,
                                state.selection,
                                cursorColor = Color(0xFF7EE787),
                                selectionColor = Color(0xFF264F78),
                            ),
                            color = TermText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}

/** Comando pronto: in monospace come nel terminale, su un velo (si distingue dai pulsanti). */
@Composable
private fun TermButton(label: String, onClick: () -> Unit) {
    Text(
        label,
        color = it.brm4t.desktopmode.ui.theme.Fdc.Text,
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .hoverClickable(rest = it.brm4t.desktopmode.ui.theme.Fdc.Raised, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
