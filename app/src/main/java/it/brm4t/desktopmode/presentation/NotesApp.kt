package it.brm4t.desktopmode.presentation

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import it.brm4t.desktopmode.desktop.TextTarget
import it.brm4t.desktopmode.ui.formatEditableText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_TEXT_BYTES = 2 * 1024 * 1024

/** Stato del blocco note: file (null = nota nuova), testo e modifiche non salvate. */
class NotesState(file: File?) {
    var file by mutableStateOf(file)
    var text by mutableStateOf("")
    var dirty by mutableStateOf(false)
    var loaded by mutableStateOf(file == null)
    var message by mutableStateOf<String?>(null)
    var readOnly by mutableStateOf(false)
    /** Cursore/selezione mentre si scrive dal telefono (null = tastiera chiusa). */
    var selection by mutableStateOf<Pair<Int, Int>?>(null)
}

@Composable
fun NotesApp(window: InternalWindow, controller: PresentationController) {
    val state = window.state as NotesState
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    SideEffect {
        window.title = (state.file?.name ?: "Nuova nota") + (if (state.dirty) " •" else "") + " — Blocco note"
    }

    LaunchedEffect(state.file) {
        val f = state.file ?: return@LaunchedEffect
        if (state.loaded) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) { readText(f) }
        result.onSuccess {
            state.text = it
            state.loaded = true
        }.onFailure {
            state.readOnly = true
            state.loaded = true
            state.message = it.message ?: "Impossibile aprire il file"
        }
    }

    fun save() {
        if (!hasFilesAccess(context)) {
            requestFilesAccess(context)
            state.message = "Concedi \"Accesso a tutti i file\" sul telefono, poi salva di nuovo"
            return
        }
        scope.launch {
            val target = state.file ?: newNoteFile()
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    target.parentFile?.mkdirs()
                    target.writeText(state.text)
                }.isSuccess
            }
            if (ok) {
                state.file = target
                state.dirty = false
                state.message = "Salvato in ${target.absolutePath}"
            } else {
                state.message = "Errore durante il salvataggio"
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFFFDFDFB))) {
        Row(
            Modifier.fillMaxWidth().height(40.dp).background(it.brm4t.desktopmode.ui.theme.Fdc.Bg).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarButton("Salva", enabled = state.dirty && !state.readOnly, onClick = ::save)
            Spacer(Modifier.width(6.dp))
            BarButton("Modifica", enabled = state.loaded && !state.readOnly) {
                controller.requestKeyboard(NoteTextTarget(state))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                state.message ?: "Clicca sul testo per scrivere dal telefono",
                color = Color(0xFF9AA0AA),
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
        val scroll = rememberScrollState()
        var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
        val sel = state.selection
        if (sel != null) {
            val cursorPos = sel.second.coerceIn(0, state.text.length)
            LaunchedEffect(state.text, cursorPos, textLayout) {
                val layout = textLayout ?: return@LaunchedEffect
                val len = layout.layoutInput.text.length
                if (len == 0) return@LaunchedEffect
                val box = layout.getBoundingBox(cursorPos.coerceIn(0, len - 1))
                val y = box.bottom.toInt()
                val max = scroll.maxValue
                if (max > 0 && y > scroll.value + 300) {
                    scroll.scrollTo((y - 200).coerceIn(0, max))
                } else if (box.top.toInt() < scroll.value) {
                    scroll.scrollTo(box.top.toInt().coerceIn(0, max))
                }
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .clickable(enabled = state.loaded && !state.readOnly) {
                    controller.requestKeyboard(NoteTextTarget(state))
                }
                .verticalScroll(scroll)
                .padding(16.dp),
        ) {
            when {
                !state.loaded -> Text("Caricamento…", color = Color(0xFF9AA0AA), fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 20.sp)
                state.text.isEmpty() && sel == null && !state.readOnly -> Text(
                    "Nota vuota: clicca qui per scrivere",
                    color = Color(0xFF9AA0AA),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                else -> Text(
                    formatEditableText(
                        state.text,
                        sel,
                        cursorColor = Color(0xFF2563EB),
                        selectionColor = Color(0xFF93C5FD),
                    ),
                    color = Color(0xFF202124),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    onTextLayout = { textLayout = it },
                )
            }
        }
    }
}

@Composable
private fun BarButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (enabled) Color.White else Color(0xFF6A6E77),
        fontSize = 12.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) it.brm4t.desktopmode.ui.theme.Fdc.accentFill else Color(0xFF33363E))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    )
}

/** Scrittura dal telefono: tutto il testo, su più righe (Invio = a capo). */
internal class NoteTextTarget(private val state: NotesState) : TextTarget {
    override val fullEditor: Boolean get() = true
    override val text: String get() = state.text

    override fun setText(text: String): Boolean {
        if (text != state.text) {
            state.text = text
            state.dirty = true
        }
        return true
    }

    override fun setSelection(start: Int, end: Int) {
        state.selection = start to end
    }

    override fun onKeyboardClosed() {
        state.selection = null
    }

    override fun submit(): Boolean = false
    override val multiline: Boolean get() = true
}

private fun readText(file: File): Result<String> = runCatching {
    require(file.length() <= MAX_TEXT_BYTES) { "File troppo grande per il blocco note" }
    val bytes = file.readBytes()
    // Byte zero nei primi 4 KB = file binario (immagine, archivio…), non testo.
    require(bytes.take(4096).none { it == 0.toByte() }) { "Questo file non è di testo" }
    String(bytes, Charsets.UTF_8)
}

private fun newNoteFile(): File {
    val dir = File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOCUMENTS)
    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.ROOT).format(Date())
    return File(dir, "Nota_$stamp.txt")
}
