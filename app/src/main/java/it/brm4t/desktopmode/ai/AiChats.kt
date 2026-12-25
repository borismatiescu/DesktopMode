package it.brm4t.desktopmode.ai

import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Le chat dell'Assistente, una per file in `filesDir/ai_chats/<id>.json` (fuori dalle preferenze:
 * 30 chat lunghe le appesantirebbero, e le preferenze si riscrivono tutte a ogni modifica).
 * [list] è lo stato per l'elenco «Chat»: la più recente in cima. Le scritture vanno su un thread
 * loro, in ordine; le letture (piccole) si fanno subito.
 */
object AiChats {
    private const val TAG = "Assistente"
    private const val DIR = "ai_chats"

    /** Elenco delle chat salvate (senza i messaggi), dalla più recente. */
    val list = mutableStateListOf<ChatInfo>()

    private var dir: File? = null
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "fdc-ai-chats").apply { isDaemon = true } }

    fun init(context: Context) {
        if (dir != null) return
        val d = File(context.applicationContext.filesDir, DIR).apply { mkdirs() }
        dir = d
        val infos = d.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { f ->
            runCatching { ChatFiles.decode(f.readText())?.info }.getOrNull()
        }
        list.clear()
        list.addAll(infos.sortedByDescending { it.updated })
    }

    fun load(id: Long): List<ChatTurn> {
        val f = file(id) ?: return emptyList()
        return runCatching { ChatFiles.decode(f.readText())?.turns }.getOrNull().orEmpty()
    }

    /** Salva la chat [id] (vuota = la toglie). Tiene al massimo [ChatFiles.MAX_CHATS] chat. */
    fun save(id: Long, turns: List<ChatTurn>) {
        if (turns.isEmpty()) {
            delete(id)
            return
        }
        val chat = SavedChat(ChatInfo(id, ChatFiles.title(turns), System.currentTimeMillis(), turns.size), turns.takeLast(ChatTurns.MAX_SAVED))
        list.removeAll { it.id == id }
        list.add(0, chat.info)
        val extra = if (list.size > ChatFiles.MAX_CHATS) list.subList(ChatFiles.MAX_CHATS, list.size).map { it.id } else emptyList()
        extra.forEach { old -> list.removeAll { it.id == old } }
        val json = ChatFiles.encode(chat)
        io.execute {
            runCatching {
                val f = file(id) ?: return@runCatching
                // Prima in un file a parte, poi rinominato: un'interruzione non lascia mezza chat.
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(json)
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                extra.forEach { file(it)?.delete() }
            }.onFailure { Log.w(TAG, "Chat non salvata", it) }
        }
    }

    fun delete(id: Long) {
        list.removeAll { it.id == id }
        io.execute { file(id)?.delete() }
    }

    fun deleteAll() {
        val ids = list.map { it.id }
        list.clear()
        io.execute { ids.forEach { file(it)?.delete() } }
    }

    private fun file(id: Long): File? = dir?.let { File(it, "$id.json") }
}

/** Dati di una chat per l'elenco. */
data class ChatInfo(val id: Long, val title: String, val updated: Long, val count: Int)

class SavedChat(val info: ChatInfo, val turns: List<ChatTurn>)

/** File di una chat ↔ JSON e titolo (logica pura, testata sul PC). */
internal object ChatFiles {
    const val MAX_CHATS = 30
    private const val TITLE_LEN = 60

    /** Titolo = la prima domanda, su una riga, accorciata. */
    fun title(turns: List<ChatTurn>): String {
        val first = turns.firstOrNull { it.user }?.text ?: turns.firstOrNull()?.text ?: ""
        val line = first.replace(Regex("\\s+"), " ").trim()
        return if (line.length <= TITLE_LEN) line.ifEmpty { "Chat" } else line.take(TITLE_LEN - 1).trimEnd() + "…"
    }

    fun encode(chat: SavedChat): String = JSONObject()
        .put("id", chat.info.id)
        .put("title", chat.info.title)
        .put("updated", chat.info.updated)
        .put("turns", JSONArray(ChatTurns.encode(chat.turns)))
        .toString()

    fun decode(json: String): SavedChat? = runCatching {
        val o = JSONObject(json)
        val turns = ChatTurns.decode(o.optJSONArray("turns")?.toString())
        val id = o.getLong("id")
        SavedChat(ChatInfo(id, o.optString("title").ifEmpty { title(turns) }, o.optLong("updated", id), turns.size), turns)
    }.getOrNull()
}
