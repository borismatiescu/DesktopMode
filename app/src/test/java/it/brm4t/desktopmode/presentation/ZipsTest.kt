package it.brm4t.desktopmode.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Archivi .zip dell'app Archivio: comprimi, elenca, estrai, e niente "../" fuori dalla cartella. */
class ZipsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun zipWith(vararg entries: Pair<String, String>): File {
        val f = tmp.newFile("test-${entries.size}-${System.nanoTime()}.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            entries.forEach { (name, text) ->
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return f
    }

    @Test
    fun comprimiEdEstrai_stessoContenuto() {
        val src = tmp.newFolder("foto")
        File(src, "a.txt").writeText("uno")
        File(src, "sotto").mkdirs()
        File(src, "sotto/b.txt").writeText("due")
        File(src, "vuota").mkdirs()

        val zip = File(tmp.root, "foto.zip")
        Zips.compress(src, zip)

        val paths = Zips.list(zip).map { it.path }.toSet()
        assertEquals(setOf("foto", "foto/a.txt", "foto/sotto", "foto/sotto/b.txt", "foto/vuota"), paths)

        val dest = tmp.newFolder("estratto")
        Zips.extractAll(zip, dest)
        assertEquals("uno", File(dest, "foto/a.txt").readText())
        assertEquals("due", File(dest, "foto/sotto/b.txt").readText())
        assertTrue(File(dest, "foto/vuota").isDirectory)
    }

    @Test
    fun elenco_aggiungeLeCartelleIntermedie() {
        val list = Zips.list(zipWith("x/y/z.txt" to "ciao"))
        val dirs = list.filter { it.isDirectory }.map { it.path }
        assertEquals(listOf("x", "x/y"), dirs)
        assertEquals("z.txt", list.last().name)
        assertEquals(4L, list.last().size)
    }

    @Test
    fun estrai_rifiutaIPercorsiCheEsconoDallaCartella() {
        val zip = zipWith("../fuori.txt" to "cattivo")
        val dest = tmp.newFolder("dest")
        try {
            Zips.extractAll(zip, dest)
            fail("Doveva rifiutare ../")
        } catch (_: IOException) {
        }
        assertFalse(File(tmp.root, "fuori.txt").exists())
    }

    @Test
    fun estraiUno() {
        val zip = zipWith("doc/nota.txt" to "testo")
        val out = Zips.extractOne(zip, "doc/nota.txt", tmp.newFolder("uno"))
        assertEquals("nota.txt", out.name)
        assertEquals("testo", out.readText())
    }

    @Test
    fun nomeUnico() {
        val dir = tmp.newFolder("nomi")
        assertEquals("foto.zip", Zips.uniqueFile(dir, "foto.zip").name)
        File(dir, "foto.zip").writeText("")
        assertEquals("foto (1).zip", Zips.uniqueFile(dir, "foto.zip").name)
        File(dir, "foto (1).zip").writeText("")
        assertEquals("foto (2).zip", Zips.uniqueFile(dir, "foto.zip").name)
    }

    @Test
    fun dimensioneDeiFile() {
        val old = Locale.getDefault()
        Locale.setDefault(Locale.ITALY)
        try {
            assertEquals("512 B", formatFileSize(512))
            assertEquals("2 KB", formatFileSize(2048))
            assertEquals("1,5 MB", formatFileSize(1_572_864))
            assertEquals("2,0 GB", formatFileSize(2L * 1024 * 1024 * 1024))
        } finally {
            Locale.setDefault(old)
        }
    }
}
