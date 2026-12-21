package it.brm4t.desktopmode.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.concurrent.Executors

/**
 * Suggerimenti di parole della tastiera PC: carica i dizionari (asset `words_it.txt`,
 * `words_en.txt`) e le parole imparate (file `suggest_user.tsv`), e ricorda la lingua scelta.
 * Tutto si usa dal thread principale; caricamento e salvataggio avvengono in un thread a parte.
 */
internal object WordSuggestions {
    private const val PREFS = "word_suggestions"
    private const val KEY_LANG = "lang"
    private const val USER_FILE = "suggest_user.tsv"

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    /** Lingua dei suggerimenti (IT, EN o entrambe). */
    var lang by mutableStateOf(SuggestLang.BOTH)
        private set

    /** Motore pronto (dizionari caricati): cambia una volta sola, per ricalcolare i suggerimenti. */
    var engine by mutableStateOf<WordEngine?>(null)
        private set

    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        lang = prefs.getString(KEY_LANG, null)?.let { runCatching { SuggestLang.valueOf(it) }.getOrNull() } ?: SuggestLang.BOTH
        io.execute {
            fun dict(name: String) = runCatching {
                app.assets.open(name).bufferedReader().use { WordDictionary.parse(it) }
            }.getOrNull()
            val italian = dict("words_it.txt")
            val english = dict("words_en.txt")
            val user = UserWords()
            runCatching {
                val f = File(app.filesDir, USER_FILE)
                if (f.exists()) f.bufferedReader().use { r -> user.load(r) }
            }
            val e = WordEngine(italian, english, user)
            main.post { engine = e }
        }
    }

    /** Lingua successiva ([step] = +1) o precedente (−1): IT → EN → IT+EN. */
    fun cycleLang(step: Int) {
        val all = SuggestLang.entries
        chooseLang(all[(lang.ordinal + step).mod(all.size)])
    }

    fun chooseLang(value: SuggestLang) {
        lang = value
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putString(KEY_LANG, lang.name)?.apply()
    }

    fun suggest(before: String, knownStart: Boolean): List<String> {
        val e = engine ?: return emptyList()
        return e.suggest(WordContext.parse(before, knownStart), lang)
    }

    /** Parola finita (spazio, punteggiatura, Invio o suggerimento scelto): si impara. */
    fun learn(word: String, prev: String?, sentenceStart: Boolean) {
        val e = engine ?: return
        e.user.learn(word, prev, sentenceStart)
        main.removeCallbacks(saveLater)
        main.postDelayed(saveLater, 4000)
    }

    /** Cambia a ogni parola aggiunta o tolta a mano (per ridisegnare l'elenco). */
    var userVersion by mutableStateOf(0)
        private set

    /** Parole imparate che non sono nei dizionari (nomi, gergo, aggiunte a mano), le più usate prima. */
    fun newWords(): List<Pair<String, Int>> {
        val e = engine ?: return emptyList()
        return e.user.words.entries
            .filter { !e.inDictionary(it.key) }
            .map { (w, en) -> (if (en.caps * 2 > en.count) w.replaceFirstChar { it.uppercaseChar() } else w) to en.count }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
    }

    fun addWord(word: String) {
        val e = engine ?: return
        e.user.add(word)
        userVersion++
        flushSoon()
    }

    fun removeWord(word: String) {
        val e = engine ?: return
        e.user.remove(word)
        userVersion++
        flushSoon()
    }

    private fun flushSoon() {
        main.removeCallbacks(saveLater)
        main.postDelayed(saveLater, 1000)
    }

    /** Salva subito le parole imparate (tastiera chiusa). */
    fun flush() {
        main.removeCallbacks(saveLater)
        saveLater.run()
    }

    private val saveLater = Runnable {
        val e = engine ?: return@Runnable
        val dir = appContext?.filesDir ?: return@Runnable
        if (!e.user.changed) return@Runnable
        // Copia del testo sul thread principale (dove cambiano le parole), scrittura su disco a parte.
        val text = java.io.StringWriter().also { e.user.save(it) }.toString()
        io.execute {
            runCatching {
                val tmp = File(dir, "$USER_FILE.tmp")
                tmp.writeText(text)
                tmp.renameTo(File(dir, USER_FILE))
            }
        }
    }

    /**
     * Tipo di campo Android adatto ai suggerimenti e alle parole imparate: niente password, email,
     * indirizzi web e numeri (non devono finire in `suggest_user.tsv`).
     * [unknownAllowed]: il tipo 0 (sconosciuto) va bene. Sì per i campi delle app lette con
     * l'accessibilità (molte non lo dichiarano e le password si riconoscono a parte), no per le
     * pagine web, dove 0 vuol dire che Gecko non ha detto che campo è.
     */
    fun inputTypeAllows(inputType: Int, unknownAllowed: Boolean = false): Boolean {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        if (cls != InputType.TYPE_CLASS_TEXT) return unknownAllowed && inputType == InputType.TYPE_NULL
        return when (inputType and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI,
            -> false
            else -> true
        }
    }
}
