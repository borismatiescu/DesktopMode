package it.brm4t.desktopmode.presentation

import android.content.Context
import java.io.File

/** Una pista dell'elenco: [id] = nome del file senza estensione ("anello" = quella nell'APK). */
class KartTrackInfo(val id: String, val name: String, val builtIn: Boolean)

/**
 * Piste di Curva: una nell'APK (assets/kart) e quelle aggiunte da file `.pista` (aperte dal gestore
 * file o scaricate col browser), copiate nella cartella privata dell'app dopo averle controllate.
 * Così le piste in più non pesano sull'APK e un file rovinato non entra nel gioco.
 */
object KartTracks {
    const val BUILT_IN = "anello"
    private const val DIR = "curva_piste"

    private fun dir(context: Context) = File(context.filesDir, DIR)

    /** Elenco: prima quella dell'APK, poi le altre per nome. I file illeggibili si saltano. */
    fun list(context: Context): List<KartTrackInfo> {
        val builtIn = runCatching { KartTrackInfo(BUILT_IN, load(context, BUILT_IN).name, true) }
            .getOrDefault(KartTrackInfo(BUILT_IN, "Anello del parco", true))
        val extra = dir(context).listFiles { f -> f.isFile && f.name.endsWith(".pista") }.orEmpty()
            .mapNotNull { f ->
                runCatching { KartTrackInfo(f.nameWithoutExtension, KartTrackDef.parse(f.readText()).name, false) }.getOrNull()
            }
            .sortedBy { it.name.lowercase() }
        return listOf(builtIn) + extra
    }

    /** Legge una pista; IllegalArgumentException con il motivo se il file non va. */
    fun load(context: Context, id: String): KartTrackDef {
        val text = if (id == BUILT_IN) {
            context.assets.open("kart/$BUILT_IN.pista").use { it.readBytes().toString(Charsets.UTF_8) }
        } else {
            val f = File(dir(context), "${safeId(id)}.pista")
            require(f.isFile) { "Pista non trovata" }
            require(f.length() <= KartTrackDef.MAX_BYTES) { "File troppo grande per una pista" }
            f.readText()
        }
        return KartTrackDef.parse(text)
    }

    /**
     * Aggiunge la pista del file [file] (controllata: formato, misure, tratti che non si toccano).
     * Restituisce l'id della pista o il motivo per cui non va.
     */
    fun install(context: Context, file: File): Result<String> = runCatching {
        require(file.length() <= KartTrackDef.MAX_BYTES) { "File troppo grande per una pista" }
        val text = file.readText()
        val def = KartTrackDef.parse(text)
        KartTrack(def).problem()?.let { throw IllegalArgumentException(it) }
        var id = safeId(file.nameWithoutExtension)
        if (id == BUILT_IN) id = "${BUILT_IN}_2"
        val d = dir(context).apply { mkdirs() }
        File(d, "$id.pista").writeText(text)
        id
    }

    fun remove(context: Context, id: String) {
        if (id == BUILT_IN) return
        File(dir(context), "${safeId(id)}.pista").delete()
    }

    /** Nome del file ridotto a lettere, cifre, - e _ (niente percorsi strani). */
    internal fun safeId(name: String): String =
        name.lowercase().map { if (it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '_') it else '_' }
            .joinToString("").trim('_').take(40).ifEmpty { "pista" }
}
