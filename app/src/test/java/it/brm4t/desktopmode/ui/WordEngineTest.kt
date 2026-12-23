package it.brm4t.desktopmode.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.StringReader
import java.io.StringWriter

/** Suggerimenti di parole della tastiera PC: dizionario, errori di battitura, parole dell'utente. */
class WordEngineTest {

    // Volutamente NON in ordine (cane prima di casa): parse deve riordinare da solo.
    private val italian = dict(
        """
        # commento
        casa 50
        cane 40
        casco 30
        perché 45
        domani 60
        """,
    )

    private fun dict(text: String) = WordDictionary.parse(BufferedReader(StringReader(text.trimIndent())))

    private fun engine(user: UserWords = UserWords()) = WordEngine(italian, null, user)

    private fun suggest(before: String, user: UserWords = UserWords(), knownStart: Boolean = false) =
        engine(user).suggest(WordContext.parse(before, knownStart), SuggestLang.IT)

    // ------------------------------------------------------------------ Chiavi e dizionario

    @Test
    fun foldKey_togliAccentiEMaiuscole() {
        assertEquals("perche", foldKey("Perché"))
        assertEquals("citta", foldKey("CITTÀ"))
        assertEquals("ciao", foldKey("ciao"))
    }

    @Test
    fun dizionario_ricercaPerPrefisso() {
        val found = mutableListOf<String>()
        italian.forEachWithPrefix("ca") { w, _ -> found += w }
        assertEquals(setOf("casa", "cane", "casco"), found.toSet())
        assertEquals(5, italian.size)
    }

    @Test
    fun dizionario_scoreOfConAccentiGiusti() {
        assertEquals(45, italian.scoreOf("perché"))
        assertEquals(45, italian.scoreOf("Perché"))
        // Stessa chiave ma parola diversa: non è nel dizionario.
        assertEquals(0, italian.scoreOf("perche"))
        assertEquals(0, italian.scoreOf("gatto"))
    }

    // ------------------------------------------------------------------ Contesto

    @Test
    fun contesto_parolaInScritturaEPrecedente() {
        val c = WordContext.parse("ciao com", knownStart = true)
        assertEquals("com", c.prefix)
        assertEquals("ciao", c.prev)
        assertFalse(c.sentenceStart)
    }

    @Test
    fun contesto_inizioFrase() {
        assertTrue(WordContext.parse("", knownStart = true).sentenceStart)
        assertFalse(WordContext.parse("", knownStart = false).sentenceStart)
        val afterDot = WordContext.parse("Fine. ", knownStart = false)
        assertEquals("", afterDot.prefix)
        assertNull(afterDot.prev)
        assertTrue(afterDot.sentenceStart)
    }

    @Test
    fun contesto_unNumeroNonEUnaParola() {
        assertEquals("", WordContext.parse("123", knownStart = true).prefix)
        // Cifra in mezzo alle lettere: errore di battitura, resta nella parola.
        assertEquals("c8ao", WordContext.parse("c8ao", knownStart = true).prefix)
    }

    // ------------------------------------------------------------------ Suggerimenti

    @Test
    fun suggerimenti_perFrequenza() {
        assertEquals(listOf("casa", "cane", "casco"), suggest("ca"))
    }

    @Test
    fun suggerimenti_maiuscoleComeQuelloScritto() {
        assertEquals("Casa", suggest("Ca").first())
        assertEquals("CASA", suggest("CA").first())
    }

    @Test
    fun suggerimenti_correggonoUnTastoVicino() {
        // x sta accanto a c sulla tastiera.
        assertTrue(suggest("xasa").contains("casa"))
    }

    @Test
    fun suggerimenti_nonPropongonoLaParolaGiaScritta() {
        assertFalse(suggest("casa").contains("casa"))
    }

    @Test
    fun applyCase() {
        assertEquals("CASA", WordEngine.applyCase("casa", "CA", sentenceStart = false, capsPreferred = false))
        assertEquals("Casa", WordEngine.applyCase("casa", "Ca", sentenceStart = false, capsPreferred = false))
        assertEquals("Casa", WordEngine.applyCase("casa", "", sentenceStart = true, capsPreferred = false))
        assertEquals("Roma", WordEngine.applyCase("roma", "ro", sentenceStart = false, capsPreferred = true))
        assertEquals("casa", WordEngine.applyCase("casa", "ca", sentenceStart = false, capsPreferred = false))
    }

    // ------------------------------------------------------------------ Parole dell'utente

    @Test
    fun utente_parolaSuccessivaDopoLoSpazio() {
        val user = UserWords()
        repeat(2) { user.learn("mondo", prev = "ciao", sentenceStart = false) }
        assertEquals(listOf("mondo"), suggest("ciao ", user))
    }

    @Test
    fun utente_parolaFuoriDizionarioDopoDueVolte() {
        val user = UserWords()
        user.learn("brm4t", prev = null, sentenceStart = false) // con cifre: ignorata
        user.learn("zorro", prev = null, sentenceStart = false)
        assertFalse(suggest("zor", user).contains("zorro"))
        user.learn("zorro", prev = null, sentenceStart = false)
        assertTrue(suggest("zor", user).contains("zorro"))
        assertFalse(user.words.containsKey("brm4t"))
    }

    @Test
    fun utente_ignoraParoleTroppoCorte() {
        val user = UserWords()
        user.learn("a", prev = null, sentenceStart = false)
        assertTrue(user.words.isEmpty())
    }

    @Test
    fun utente_salvaERicarica() {
        val user = UserWords()
        repeat(3) { user.learn("Roma", prev = "vado", sentenceStart = false) }
        val out = StringWriter()
        user.save(out)

        val loaded = UserWords()
        loaded.load(BufferedReader(StringReader(out.toString())))
        assertEquals(3, loaded.words["roma"]?.count)
        assertEquals(3, loaded.words["roma"]?.caps)
        assertEquals(3, loaded.pairs["vado"]?.get("roma")?.count)
        assertEquals(user.tick, loaded.tick)
        assertFalse(loaded.changed)
    }

    @Test
    fun utente_dimenticaUnaParola() {
        val user = UserWords()
        user.learn("mondo", prev = "ciao", sentenceStart = false)
        user.remove("mondo")
        assertFalse(user.words.containsKey("mondo"))
        assertNull(user.pairs["ciao"])
    }
}
