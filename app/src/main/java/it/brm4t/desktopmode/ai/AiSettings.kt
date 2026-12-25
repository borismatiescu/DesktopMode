package it.brm4t.desktopmode.ai

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Impostazioni dell'Assistente (salvate con quelle del desktop) e l'ultima chat, che si ritrova
 * riaprendo l'app. Lette come stato Compose: chi le mostra si aggiorna da solo.
 */
object AiSettings {
    /** Stile delle risposte: temperatura e topK del campionamento. */
    enum class Style(val label: String, val temperature: Double, val topK: Int) {
        PRECISE("Precise", 0.2, 20),
        BALANCED("Equilibrate", 0.7, 40),
        CREATIVE("Fantasiose", 1.0, 64),
    }

    /** Minuti senza domande prima di togliere il modello dalla memoria (0 = mai). */
    val UNLOAD_CHOICES = listOf(1 to "1 minuto", 5 to "5 minuti", 15 to "15 minuti", 0 to "Mai")

    private var prefs: SharedPreferences? = null

    /** true = prova la GPU (se non va usa la CPU); false = sempre CPU. */
    var useGpu by mutableStateOf(true)
        private set
    var unloadMinutes by mutableIntStateOf(5)
        private set
    var style by mutableStateOf(Style.BALANCED)
        private set
    /** Istruzioni dell'utente aggiunte a quelle di base (vuote = nessuna). */
    var instructions by mutableStateOf("")
        private set

    fun init(p: SharedPreferences) {
        if (prefs != null) return
        prefs = p
        useGpu = p.getBoolean(KEY_GPU, true)
        unloadMinutes = p.getInt(KEY_UNLOAD, 5)
        style = Style.entries.getOrNull(p.getInt(KEY_STYLE, Style.BALANCED.ordinal)) ?: Style.BALANCED
        instructions = p.getString(KEY_INSTRUCTIONS, "").orEmpty()
    }

    fun chooseGpu(value: Boolean) {
        if (value == useGpu) return
        useGpu = value
        prefs?.edit()?.putBoolean(KEY_GPU, value)?.apply()
        // Si ricarica sull'altro motore alla domanda successiva.
        AiEngine.unload()
    }

    fun chooseUnload(minutes: Int) {
        unloadMinutes = minutes
        prefs?.edit()?.putInt(KEY_UNLOAD, minutes)?.apply()
        AiEngine.rescheduleUnload()
    }

    fun chooseStyle(value: Style) {
        if (value == style) return
        style = value
        prefs?.edit()?.putInt(KEY_STYLE, value.ordinal)?.apply()
        AiEngine.configChanged()
    }

    fun chooseInstructions(text: String) {
        instructions = text.take(MAX_INSTRUCTIONS)
        prefs?.edit()?.putString(KEY_INSTRUCTIONS, instructions)?.apply()
        AiEngine.configChanged()
    }

    // --- La chat aperta (le chat stanno in AiChats) ---

    /** Id della chat aperta nell'Assistente (0 = nessuna, se ne comincia una nuova). */
    var currentChat: Long
        get() = prefs?.getLong(KEY_CURRENT, 0L) ?: 0L
        set(value) { prefs?.edit()?.putLong(KEY_CURRENT, value)?.apply() }

    /**
     * La chat unica della build 271 (salvata nelle preferenze), da spostare fra le chat: la
     * restituisce una volta sola e la toglie dalle preferenze.
     */
    fun takeLegacyChat(): List<ChatTurn> {
        val p = prefs ?: return emptyList()
        val json = p.getString(KEY_CHAT, null) ?: return emptyList()
        p.edit().remove(KEY_CHAT).apply()
        return ChatTurns.decode(json)
    }

    private const val KEY_GPU = "ai_gpu"
    private const val KEY_UNLOAD = "ai_unload_minutes"
    private const val KEY_STYLE = "ai_style"
    private const val KEY_INSTRUCTIONS = "ai_instructions"
    private const val KEY_CHAT = "ai_chat"
    private const val KEY_CURRENT = "ai_chat_current"
    const val MAX_INSTRUCTIONS = 600
}

/** Un messaggio della chat: dell'utente o del modello. */
data class ChatTurn(val user: Boolean, val text: String)

/** Chat ↔ JSON e taglio della cronologia per il modello (logica pura, testata sul PC). */
internal object ChatTurns {
    /** Messaggi salvati al massimo (i più vecchi si perdono). */
    const val MAX_SAVED = 60

    /**
     * Caratteri di cronologia ridati al modello quando la conversazione va ricreata (riavvio,
     * Rigenera, impostazioni cambiate): ~2.500 token, metà della memoria di contesto, così resta
     * posto per la domanda e la risposta.
     */
    const val MAX_CONTEXT_CHARS = 8_000

    fun encode(turns: List<ChatTurn>): String = JSONArray().apply {
        turns.takeLast(MAX_SAVED).forEach { put(JSONObject().put("u", it.user).put("t", it.text)) }
    }.toString()

    fun decode(json: String?): List<ChatTurn> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val a = JSONArray(json)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val t = o.optString("t")
                if (t.isEmpty()) null else ChatTurn(o.optBoolean("u"), t)
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Gli ultimi messaggi che stanno in [maxChars], cominciando sempre da una domanda
     * dell'utente (il modello si confonde se la cronologia parte da una sua risposta).
     */
    fun forContext(turns: List<ChatTurn>, maxChars: Int = MAX_CONTEXT_CHARS): List<ChatTurn> {
        var used = 0
        var start = turns.size
        for (i in turns.indices.reversed()) {
            used += turns[i].text.length
            if (used > maxChars) break
            start = i
        }
        while (start < turns.size && !turns[start].user) start++
        return turns.subList(start, turns.size)
    }
}
