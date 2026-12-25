package it.brm4t.desktopmode.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import it.brm4t.desktopmode.ui.theme.Fdc
import org.json.JSONArray

/**
 * Ultimi testi dettati, salvati sul telefono: se il testo è finito nel campo sbagliato (o in nessuno)
 * si riapre la dettatura e lo si copia da qui. Si salva il testo, mai l'audio.
 */
internal object DictationHistory {
    private const val PREFS = "voice_dictation"
    private const val KEY = "history"
    private var appContext: Context? = null

    var items by mutableStateOf(emptyList<String>())
        private set

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        items = runCatching {
            val a = JSONArray(prefs()?.getString(KEY, null) ?: "[]")
            List(a.length()) { a.getString(it) }
        }.getOrDefault(emptyList())
    }

    /** Salva [text] in cima; [old] = versione precedente dello stesso testo, da sostituire. */
    fun put(text: String, old: String? = null) {
        val next = DictationText.remember(items, text, old)
        if (next == items) return
        items = next
        save()
    }

    fun remove(text: String) {
        items = items - text
        save()
    }

    private fun save() {
        prefs()?.edit()?.putString(KEY, JSONArray(items).toString())?.apply()
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Riconoscimento vocale di sistema (sul telefono di prova è quello di Google). Il riconoscitore si
 * ferma da solo a ogni pausa: qui riparte finché non si ritocca il microfono, così si può parlare
 * a lungo. I pezzi riconosciuti arrivano a [onPiece]; [onFinished] quando l'ascolto è finito davvero.
 */
private class DictationRecognizer(private val context: Context) {
    /** Ascolto in corso (anche negli attimi in cui il riconoscitore riparte o chiude l'ultimo pezzo). */
    var listening by mutableStateOf(false)
        private set
    /** Volume della voce 0–1, per l'anello attorno al microfono. */
    var level by mutableFloatStateOf(0f)
        private set
    /** Pezzo in corso, non ancora definitivo (si vede in grigio nella casella). */
    var partial by mutableStateOf("")
        private set
    var error by mutableStateOf<String?>(null)
        private set

    var onPiece: (String) -> Unit = {}
    var onFinished: () -> Unit = {}
    var language: String? = null

    /** L'utente vuole ancora ascoltare (false dopo il secondo tocco). */
    private var want = false
    /** Errori di fila mentre ripartiamo: oltre un certo numero ci si ferma invece di girare a vuoto. */
    private var failures = 0
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val restart = Runnable { if (want) begin() }
    // Dopo lo stop il riconoscitore manda l'ultimo pezzo; se non arriva non si resta appesi.
    private val finishTimeout = Runnable { finish() }

    fun start() {
        error = null
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            error = "Riconoscimento vocale non disponibile: installa o attiva «Servizi di riconoscimento vocale di Google»"
            return
        }
        want = true
        failures = 0
        listening = true
        begin()
    }

    fun stop() {
        if (!listening) return
        want = false
        handler.removeCallbacks(restart)
        runCatching { recognizer?.stopListening() }
        handler.postDelayed(finishTimeout, FINISH_TIMEOUT_MS)
    }

    fun release() {
        want = false
        handler.removeCallbacksAndMessages(null)
        runCatching { recognizer?.destroy() }
        recognizer = null
        listening = false
        level = 0f
    }

    private fun begin() {
        val r = recognizer ?: runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
            ?.also {
                it.setRecognitionListener(listener)
                recognizer = it
            }
        if (r == null) {
            error = "Riconoscimento vocale non disponibile"
            finish()
            return
        }
        runCatching { r.startListening(intent()) }.onFailure {
            error = "Il microfono non è partito"
            finish()
        }
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        language?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
        // Pause più lunghe prima di chiudere il pezzo (non tutti i riconoscitori le rispettano:
        // ripartiamo comunque da soli).
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
    }

    /** Il pezzo in corso diventa definitivo (fine ascolto senza risultato finale). */
    private fun keepPartial() {
        if (partial.isNotBlank()) onPiece(partial)
        partial = ""
    }

    private fun finish() {
        handler.removeCallbacks(finishTimeout)
        handler.removeCallbacks(restart)
        keepPartial()
        want = false
        level = 0f
        if (listening) {
            listening = false
            onFinished()
        }
    }

    private fun again() {
        level = 0f
        handler.postDelayed(restart, RESTART_DELAY_MS)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onRmsChanged(rmsdB: Float) {
            // rmsdB va più o meno da -2 (silenzio) a 10 (voce forte).
            level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val t = best(partialResults) ?: return
            if (t.isNotBlank()) partial = t
        }

        override fun onResults(results: Bundle?) {
            failures = 0
            val t = best(results)
            partial = ""
            if (!t.isNullOrBlank()) onPiece(t)
            if (want) again() else finish()
        }

        override fun onError(code: Int) {
            if (!want) {
                finish()
                return
            }
            when (code) {
                // Pausa lunga senza parole: si riascolta.
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    keepPartial()
                    again()
                }
                // Il riconoscitore non ha ancora chiuso il giro precedente: si riprova tra poco.
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                    if (++failures > MAX_FAILURES) {
                        error = "Il riconoscimento vocale non risponde"
                        finish()
                    } else {
                        keepPartial()
                        handler.postDelayed(restart, BUSY_DELAY_MS)
                    }
                }
                else -> {
                    error = message(code)
                    finish()
                }
            }
        }
    }

    private fun best(b: Bundle?): String? = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private fun message(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Serve il permesso del microfono"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
            "Rete assente o lenta: senza rete serve la lingua scaricata nei servizi vocali di Google"
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "Troppe richieste: riprova tra poco"
        SpeechRecognizer.ERROR_AUDIO -> "Il microfono è occupato da un'altra app"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "Lingua non disponibile nel riconoscimento vocale"
        else -> "Errore del riconoscimento vocale ($code)"
    }

    private companion object {
        const val SILENCE_MS = 4000L
        const val RESTART_DELAY_MS = 60L
        const val BUSY_DELAY_MS = 350L
        const val FINISH_TIMEOUT_MS = 2500L
        const val MAX_FAILURES = 4
    }
}

private val DialogBg = Color(0xFF1B1D22)
private val RowBg = Color(0xFF24262D)
private val Muted = Color(0xFF9AA0AA)

/** Lingua da chiedere al riconoscitore: quella dei suggerimenti della tastiera (IT+EN = del telefono). */
private fun dictationLanguage(): String? = when (WordSuggestions.lang) {
    SuggestLang.IT -> "it-IT"
    SuggestLang.EN -> "en-US"
    SuggestLang.BOTH -> null
}

private fun copyText(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Testo dettato", text))
    // Da Android 13 il sistema mostra già la conferma degli appunti.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Copiato", Toast.LENGTH_SHORT).show()
}

/**
 * Dettatura (tasto microfono della tastiera PC): un tocco sul microfono ascolta, un altro smette;
 * il testo compare nella casella, si corregge e con Invio va al campo selezionato ([onSend]).
 * Sotto, gli ultimi testi dettati da copiare.
 */
@Composable
internal fun VoiceDictationDialog(onSend: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { DictationHistory.init(context) }
    val rec = remember { DictationRecognizer(context.applicationContext) }
    var text by remember { mutableStateOf("") }
    /** Come è stato salvato nell'elenco il testo di questa volta (per sostituirlo se lo si corregge). */
    var saved by remember { mutableStateOf<String?>(null) }

    fun save() {
        if (text.isBlank() && saved == null) return
        DictationHistory.put(text, saved)
        saved = text.trim().ifEmpty { null }
    }

    rec.onPiece = { piece -> text = DictationText.join(text, piece) }
    // Appena finito di ascoltare il testo si salva: anche se poi non va da nessuna parte, resta qui.
    rec.onFinished = { save() }
    val currentDismiss by rememberUpdatedState(onDismiss)
    DisposableEffect(Unit) { onDispose { rec.release() } }

    fun close() {
        // Chiusa mentre ascolta: il pezzo in corso si tiene, finisce negli ultimi dettati.
        if (rec.listening) text = DictationText.join(text, rec.partial)
        rec.release()
        save()
        currentDismiss()
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            rec.language = dictationLanguage()
            rec.start()
        } else {
            Toast.makeText(context, "Senza il permesso del microfono non si può dettare", Toast.LENGTH_SHORT).show()
        }
    }

    fun toggleMic() {
        if (rec.listening) {
            rec.stop()
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            rec.language = dictationLanguage()
            rec.start()
        } else {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun send() {
        // Invio mentre ascolta: vale anche il pezzo ancora in corso.
        val out = DictationText.join(text, if (rec.listening) rec.partial else "").trim()
        rec.release()
        if (out.isEmpty()) return
        text = out
        save()
        onSend(out)
        currentDismiss()
    }

    Dialog(onDismissRequest = { close() }) {
        DialogGlass()
        Column(
            Modifier.fillMaxWidth().phoneDialogSurface(RoundedCornerShape(18.dp), DialogBg)
                .verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Dettatura", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
                Text(
                    "Chiudi",
                    color = Fdc.accent,
                    fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { close() }.padding(8.dp),
                )
            }

            // Microfono: l'anello si allarga col volume della voce.
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
                    if (rec.listening) {
                        Box(
                            Modifier.size(104.dp).scale(0.72f + 0.28f * rec.level)
                                .clip(CircleShape).background(Fdc.accent.copy(alpha = 0.22f)),
                        )
                    }
                    Box(
                        Modifier.size(72.dp).clip(CircleShape)
                            .background(if (rec.listening) Color(0xFFE5484D) else phoneAccent())
                            .clickable { toggleMic() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (rec.listening) FdcIcons.Stop else FdcIcons.Mic,
                            contentDescription = if (rec.listening) "Smetti di ascoltare" else "Parla",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
                Text(
                    rec.error ?: if (rec.listening) "Ascolto… tocca per smettere" else "Tocca il microfono e parla",
                    color = if (rec.error != null) Color(0xFFFF8A80) else Muted,
                    fontSize = 13.sp,
                )
            }

            // Anteprima modificabile: mentre ascolta mostra anche il pezzo in corso, e non si tocca.
            val shown = if (rec.listening) DictationText.join(text, rec.partial) else text
            BasicTextField(
                value = shown,
                onValueChange = { if (!rec.listening) text = it },
                readOnly = rec.listening,
                textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
                cursorBrush = SolidColor(Fdc.accent),
                modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 220.dp)
                    .clip(RoundedCornerShape(12.dp)).background(phoneColor(RowBg))
                    .border(1.dp, phoneColor(Color(0xFF33363E), PhoneGlassEdge), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                decorationBox = { inner ->
                    Box {
                        if (shown.isEmpty()) Text("Qui compare quello che dici: puoi correggerlo", color = Muted, fontSize = 16.sp)
                        inner()
                    }
                },
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                DictationButton(FdcIcons.Trash, "Svuota", enabled = shown.isNotEmpty() && !rec.listening) {
                    text = ""
                }
                DictationButton(FdcIcons.Copy, "Copia", enabled = shown.isNotBlank()) { copyText(context, shown.trim()) }
                Box(Modifier.weight(1f))
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp))
                        .background(if (shown.isNotBlank()) phoneAccent() else phoneColor(RowBg))
                        .clickable(enabled = shown.isNotBlank()) { send() }
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(FdcIcons.Enter, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Text("Invio", color = Color.White, fontSize = 14.sp)
                }
            }

            // Ultimi testi dettati: si copiano per incollarli dove servono, o si rimettono nella casella.
            val history = DictationHistory.items
            if (history.isNotEmpty()) {
                Text("Ultimi testi dettati", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                history.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(phoneColor(RowBg))
                            .clickable(enabled = !rec.listening) {
                                text = item
                                saved = item
                            }
                            .padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            item,
                            color = Color.White,
                            fontSize = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                        )
                        Icon(
                            FdcIcons.Copy,
                            contentDescription = "Copia il testo",
                            tint = Color(0xFFD5D8DE),
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .clickable { copyText(context, item) }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .size(20.dp),
                        )
                        Icon(
                            FdcIcons.Trash,
                            contentDescription = "Togli dall'elenco",
                            tint = Color(0xFFFF8A80),
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    DictationHistory.remove(item)
                                    if (saved == item) saved = null
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DictationButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(phoneColor(RowBg))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val tint = if (enabled) Color(0xFFD5D8DE) else Color(0xFF5C616B)
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Text(label, color = tint, fontSize = 13.sp)
    }
}
