package it.brm4t.desktopmode.presentation

import it.brm4t.desktopmode.presentation.MiniAppMeta.PageIcon
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** Icona dichiarata dalla pagina di una mini-app ([MiniAppMeta.icon]). */
class MiniAppIconTest {
    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3)
    private val b64 = Base64.getEncoder().encodeToString(png)

    @Test
    fun pngInBase64() {
        val icon = MiniAppMeta.icon("""<head><link rel="icon" type="image/png" href="data:image/png;base64,$b64"></head>""")
        assertTrue(icon is PageIcon.Raster)
        assertArrayEquals(png, (icon as PageIcon.Raster).bytes)
    }

    @Test
    fun appleTouchIconVinceSuIcon() {
        val other = Base64.getEncoder().encodeToString(byteArrayOf(9, 9))
        val html = """<link rel='icon' href='data:image/png;base64,$other'>
            <link href="data:image/png;base64,$b64" rel="apple-touch-icon">"""
        assertArrayEquals(png, (MiniAppMeta.icon(html) as PageIcon.Raster).bytes)
    }

    @Test
    fun emojiSvgConColoreDelTema() {
        val html = """<meta name="theme-color" content="#2a9">
            <link rel="shortcut icon" href="data:image/svg+xml,<svg xmlns=%22http://www.w3.org/2000/svg%22 viewBox=%220 0 100 100%22><text y=%22.9em%22 font-size=%2290%22>🐍</text></svg>">"""
        assertEquals(PageIcon.Emoji("🐍", 0xFF22AA99.toInt()), MiniAppMeta.icon(html))
    }

    @Test
    fun emojiSvgInBase64ConEntita() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg"><text y="1em">&#x1F3AF;</text></svg>"""
        val html = """<link rel="icon" href="data:image/svg+xml;base64,${Base64.getEncoder().encodeToString(svg.toByteArray())}">"""
        assertEquals(PageIcon.Emoji("🎯", null), MiniAppMeta.icon(html))
    }

    @Test
    fun ignorateIconeNonUsabili() {
        // Indirizzo esterno (la mini-app è un file solo), SVG disegnato, testo lungo, rel diverso.
        assertNull(MiniAppMeta.icon("""<link rel="icon" href="favicon.png">"""))
        assertNull(MiniAppMeta.icon("""<link rel="icon" href="data:image/svg+xml,<svg><circle r='5'/></svg>">"""))
        assertNull(MiniAppMeta.icon("""<link rel="icon" href="data:image/svg+xml,<svg><text>Scia gioco</text></svg>">"""))
        assertNull(MiniAppMeta.icon("""<link rel="stylesheet" href="data:image/png;base64,$b64">"""))
        assertNull(MiniAppMeta.icon("""<link rel="icon" href="data:image/png,nonbase64">"""))
        assertNull(MiniAppMeta.icon("<html><head></head></html>"))
    }

    @Test
    fun iconaSaltataPassaAllaSuccessiva() {
        val html = """<link rel="apple-touch-icon" href="data:image/svg+xml,<svg/>">
            <link rel="icon" href="data:image/png;base64,$b64">"""
        assertTrue(MiniAppMeta.icon(html) is PageIcon.Raster)
    }

    @Test
    fun esempioSciaHaLaSuaIcona() {
        // I test girano dalla cartella del modulo app.
        val html = java.io.File("../miniapp-esempi/scia.html").readText()
        val icon = MiniAppMeta.icon(html) as PageIcon.Raster
        // Firma dei PNG.
        assertEquals(0x89.toByte(), icon.bytes[0])
        assertEquals('P'.code.toByte(), icon.bytes[1])
    }

    @Test
    fun ogniEsempioHaIconaDescrizioneEPermessi() {
        // Gli esempi finiscono nell'app "Mini-app": tutti devono avere icona e descrizione. Quelli del
        // monitor hanno il permesso party e il pad; quelli della Festa sul telefono il segno fdc-party.
        val files = java.io.File("../miniapp-esempi").listFiles { f -> f.extension == "html" }!!.sortedBy { it.name }
        assertTrue(files.map { it.name }.containsAll(listOf("disegna.html", "quiz.html", "scia.html", "bugiardo.html")))
        files.forEach { f ->
            val html = f.readText()
            assertTrue(f.name, MiniAppMeta.icon(html) != null)
            assertTrue(f.name, MiniAppMeta.description(html) != null)
            if (MiniAppMeta.phoneParty(html)) {
                assertTrue(f.name, MiniAppMeta.PERM_PARTY !in MiniAppMeta.declared(html))
            } else {
                assertTrue(f.name, MiniAppMeta.PERM_PARTY in MiniAppMeta.declared(html))
                assertTrue(f.name, PadPage.fromTemplate(html) != null)
            }
        }
        // Quiz: l'icona è un'emoji sul colore del tema.
        assertEquals(
            PageIcon.Emoji("❓", 0xFF7C3AED.toInt()),
            MiniAppMeta.icon(java.io.File("../miniapp-esempi/quiz.html").readText()),
        )
    }

    @Test
    fun descrizione() {
        assertEquals("Gioco \"bello\" & veloce", MiniAppMeta.description("""<meta name="description" content="Gioco &quot;bello&quot; &amp; veloce">"""))
        assertEquals("l'altro", MiniAppMeta.description("""<meta content="l'altro" name='description'>"""))
        assertNull(MiniAppMeta.description("""<meta name="description" content="  ">"""))
        assertTrue(MiniAppMeta.description(java.io.File("../miniapp-esempi/scia.html").readText())!!.startsWith("Scie"))
    }

    @Test
    fun coloreDelTema() {
        assertEquals(0xFF07080B.toInt(), MiniAppMeta.themeColor("""<meta name="theme-color" content="#07080b">"""))
        assertNull(MiniAppMeta.themeColor("""<meta name="theme-color" content="red">"""))
        assertNull(MiniAppMeta.themeColor("<head></head>"))
    }
}
