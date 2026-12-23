package it.brm4t.desktopmode.desktop

import android.content.SharedPreferences
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Backup della plancia: valori con il loro tipo e percorsi ammessi nello zip. */
class DesktopBackupTest {

    /** Editor finto: raccoglie i valori in una mappa (SharedPreferences vere servono solo sul telefono). */
    private class MapEditor : SharedPreferences.Editor {
        val values = HashMap<String, Any?>()
        override fun putString(key: String, value: String?) = apply { values[key] = value }
        override fun putStringSet(key: String, value: MutableSet<String>?) = apply { values[key] = value }
        override fun putInt(key: String, value: Int) = apply { values[key] = value }
        override fun putLong(key: String, value: Long) = apply { values[key] = value }
        override fun putFloat(key: String, value: Float) = apply { values[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { values[key] = value }
        override fun remove(key: String) = apply { values.remove(key) }
        override fun clear() = apply { values.clear() }
        override fun commit() = true
        override fun apply() = Unit
    }

    @Test
    fun valori_tornanoUgualiConLoStessoTipo() {
        val original = mapOf(
            "acceso" to true,
            "zoom" to 125,
            "salvato" to 1_734_900_000_000L,
            "velocita" to 1.75f,
            "nome" to "Plancia città",
            "schede" to setOf("https://a.it", "https://b.it"),
        )
        // Come nel file: JSON in testo e di nuovo in oggetto.
        val json = JSONObject(DesktopBackup.prefsToJson(original).toString())

        val editor = MapEditor()
        json.keys().forEach { key -> DesktopBackup.putTyped(editor, key, json.getJSONObject(key)) }

        assertEquals(original, editor.values)
        // Un Int non deve diventare Long (getInt su un Long lancia ClassCastException).
        assertTrue(editor.values["zoom"] is Int)
        assertTrue(editor.values["salvato"] is Long)
        assertTrue(editor.values["velocita"] is Float)
    }

    @Test
    fun valori_tipiSconosciutiIgnorati() {
        val json = DesktopBackup.prefsToJson(mapOf("strano" to Any(), "nullo" to null, "ok" to 1))
        assertEquals(setOf("ok"), json.keys().asSequence().toSet())
    }

    @Test
    fun percorsi_soloLeCartellePreviste() {
        assertTrue(DesktopBackup.isAllowedFile("webapps/abc/icon.png"))
        assertTrue(DesktopBackup.isAllowedFile("miniapps/gioco/index.html"))
        assertTrue(DesktopBackup.isAllowedFile("wallpaper.jpg"))
        assertTrue(DesktopBackup.isAllowedFile("suggest_user.tsv"))
        assertFalse(DesktopBackup.isAllowedFile("shared_prefs/desktop.xml"))
        assertFalse(DesktopBackup.isAllowedFile("altro.jpg"))
    }

    @Test
    fun percorsi_niente_uscireDallaCartella() {
        assertFalse(DesktopBackup.isAllowedFile("../evil"))
        assertFalse(DesktopBackup.isAllowedFile("webapps/../../shared_prefs/x.xml"))
        assertFalse(DesktopBackup.isAllowedFile("webapps//x"))
        assertFalse(DesktopBackup.isAllowedFile(""))
    }
}
