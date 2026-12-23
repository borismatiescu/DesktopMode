package it.brm4t.desktopmode.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

/** Impostazioni della tastiera PC (salvate sul telefono). */
internal object PcKeyboardPrefs {
    private const val PREFS = "pc_keyboard"
    private const val KEY_TOGGLE = "mods_toggle"
    private const val KEY_SIDE = "side_left"
    private var appContext: Context? = null

    /**
     * true = Shift, Ctrl, Alt, Win e Fn sono interruttori: un tocco li blocca, un altro li sblocca.
     * false = un tocco vale per il tasto successivo, un tocco lungo li blocca.
     */
    var modsToggle by mutableStateOf(false)
        private set

    /**
     * In orizzontale: true = tastiera alta a sinistra del touchpad (poco più di metà schermo),
     * false = sotto il touchpad, come su un portatile.
     */
    var sideLeft by mutableStateOf(false)
        private set

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        modsToggle = prefs()?.getBoolean(KEY_TOGGLE, false) ?: false
        sideLeft = prefs()?.getBoolean(KEY_SIDE, false) ?: false
    }

    fun chooseSideLeft(value: Boolean) {
        sideLeft = value
        prefs()?.edit()?.putBoolean(KEY_SIDE, value)?.apply()
    }

    fun chooseModsToggle(value: Boolean) {
        modsToggle = value
        prefs()?.edit()?.putBoolean(KEY_TOGGLE, value)?.apply()
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

private val DialogBg = Color(0xFF1B1D22)
private val RowBg = Color(0xFF24262D)
private val Muted = Color(0xFF9AA0AA)

/** Impostazioni (tasto ⚙ della tastiera PC). */
@Composable
internal fun PcKeyboardSettingsDialog(onDismiss: () -> Unit, onChooseKeyboard: () -> Unit) {
    var words by remember { mutableStateOf(false) }
    if (words) {
        LearnedWordsDialog(onDismiss = { words = false })
        return
    }
    Dialog(onDismissRequest = onDismiss) {
        DialogGlass()
        Column(
            Modifier.fillMaxWidth().phoneDialogSurface(RoundedCornerShape(18.dp), DialogBg)
                .verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Impostazioni tastiera", color = Color.White, fontSize = 17.sp)
            SettingRow("Scegli la tastiera", "PC, Android o un'altra") {
                onDismiss()
                onChooseKeyboard()
            }
            val n = remember(WordSuggestions.userVersion, WordSuggestions.engine) { WordSuggestions.newWords().size }
            SettingRow("Parole imparate ($n)", "Aggiungi o elimina") {
                words = true
            }
            Text("Lingua dei suggerimenti", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SuggestLang.entries.forEach { l ->
                    val on = WordSuggestions.lang == l
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .background(if (on) phoneColor(Color(0xFF26446E), PhoneGlassAccent) else phoneColor(RowBg))
                            .clickable { WordSuggestions.chooseLang(l) }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(l.label, color = Color.White, fontSize = 14.sp) }
                }
            }
            Text("Shift, Ctrl, Alt, Win e Fn", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            ChoiceRow(
                "Un tocco per un tasto",
                "Tocco lungo: restano premuti",
                selected = !PcKeyboardPrefs.modsToggle,
            ) { PcKeyboardPrefs.chooseModsToggle(false) }
            ChoiceRow(
                "Interruttore",
                "Tocca per premere e rilasciare",
                selected = PcKeyboardPrefs.modsToggle,
            ) { PcKeyboardPrefs.chooseModsToggle(true) }
            Text("Posizione col telefono in orizzontale", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            ChoiceRow(
                "Sotto il touchpad",
                "Come su un portatile",
                selected = !PcKeyboardPrefs.sideLeft,
            ) { PcKeyboardPrefs.chooseSideLeft(false) }
            ChoiceRow(
                "A sinistra del touchpad",
                "Touchpad a destra",
                selected = PcKeyboardPrefs.sideLeft,
            ) { PcKeyboardPrefs.chooseSideLeft(true) }
            // Licenza delle liste di parole (CC BY-SA): l'attribuzione va mostrata nell'app.
            Text(
                "Dizionari: liste di frequenza da OpenSubtitles (hermitdave/FrequencyWords), CC BY-SA 4.0",
                color = Muted,
                fontSize = 10.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** Elenco delle parole nuove imparate, con aggiunta ed eliminazione. */
@Composable
private fun LearnedWordsDialog(onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf("") }
    val list = remember(WordSuggestions.userVersion, WordSuggestions.engine) { WordSuggestions.newWords() }
    fun add() {
        val w = draft.trim()
        if (w.length >= 2 && w.all { it.isLetter() }) {
            WordSuggestions.addWord(w)
            draft = ""
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        DialogGlass()
        Column(
            Modifier.fillMaxWidth().phoneDialogSurface(RoundedCornerShape(18.dp), DialogBg).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Parole imparate", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
                Text(
                    "Fatto",
                    color = it.brm4t.desktopmode.ui.theme.Fdc.accent,
                    fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onDismiss).padding(8.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it.filter { c -> c.isLetter() }.take(32) },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
                    cursorBrush = SolidColor(it.brm4t.desktopmode.ui.theme.Fdc.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(phoneColor(RowBg))
                        .border(1.dp, phoneColor(Color(0xFF33363E), PhoneGlassEdge), RoundedCornerShape(10.dp)).padding(12.dp),
                    decorationBox = { inner ->
                        Box {
                            if (draft.isEmpty()) Text("Nuova parola", color = Muted, fontSize = 16.sp)
                            inner()
                        }
                    },
                )
                Text(
                    "Aggiungi",
                    color = Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(phoneAccent())
                        .clickable { add() }.padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
            if (list.isEmpty()) {
                Text(
                    "Nessuna parola. Si imparano scrivendole due volte.",
                    color = Muted,
                    fontSize = 13.sp,
                )
            } else {
                LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(list, key = { it.first.lowercase() }) { (w, count) ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(phoneColor(RowBg))
                                .padding(start = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(w, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Text(if (count == 1) "1 volta" else "$count volte", color = Muted, fontSize = 12.sp)
                            androidx.compose.material3.Icon(
                                FdcIcons.Trash,
                                contentDescription = "Togli la parola",
                                tint = Color(0xFFFF8A80),
                                modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                    .clickable { WordSuggestions.removeWord(w) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingRow(title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(phoneColor(RowBg)).clickable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp)
            Text(detail, color = Muted, fontSize = 11.sp)
        }
        androidx.compose.material3.Icon(FdcIcons.Forward, contentDescription = null, tint = Muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ChoiceRow(title: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) phoneColor(Color(0xFF26446E), PhoneGlassAccent) else phoneColor(RowBg))
            .clickable(onClick = onClick).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RadioDot(selected)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = Color.White, fontSize = 14.sp)
            Text(detail, color = Muted, fontSize = 11.sp)
        }
    }
}
