package it.brm4t.desktopmode.presentation

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Mini-app party: permessi dichiarati, eventi in coda, comandi del pad, pagina e file del pad. */
class MiniAppPartyTest {

    // ------------------------------------------------------------------ Permessi

    @Test
    fun permessi_party_riconosciuto() {
        val html = """<html><head><meta name="fdc-permissions" content="files, party"></head></html>"""
        assertEquals(listOf("files", "party"), MiniAppMeta.declared(html))
    }

    @Test
    fun permessi_maiuscole_separatori_doppioni_e_sconosciuti() {
        val html = """<META content='PARTY;apps  party camera' NAME="fdc-permissions">"""
        assertEquals(listOf("party", "apps"), MiniAppMeta.declared(html))
    }

    @Test
    fun permessi_assenti() {
        assertTrue(MiniAppMeta.declared("<html><head><title>x</title></head></html>").isEmpty())
        assertTrue(MiniAppMeta.declared("""<meta name="description" content="party">""").isEmpty())
    }

    // ------------------------------------------------------------------ Coda degli eventi

    @Test
    fun coda_input_dello_stesso_posto_si_fondono_e_vanno_in_fondo() {
        val q = PartyEventQueue()
        q.input(1, "i1a")
        q.add("m1")
        q.input(2, "i2a")
        q.input(1, "i1b")
        assertEquals(listOf("m1", "i2a", "i1b"), q.take(0))
        assertEquals(emptyList<String>(), q.take(0))
    }

    @Test
    fun coda_i_messaggi_non_si_fondono() {
        val q = PartyEventQueue()
        q.add("a")
        q.add("a")
        q.input(1, "x")
        assertEquals(listOf("a", "a", "x"), q.take(0))
    }

    @Test
    fun coda_piena_butta_i_piu_vecchi() {
        val q = PartyEventQueue(max = 3)
        listOf("1", "2", "3", "4", "5").forEach(q::add)
        assertEquals(listOf("3", "4", "5"), q.take(0))
        assertEquals(2, q.dropped)
    }

    @Test
    fun coda_lettore_sostituito_non_prende_nulla() {
        val q = PartyEventQueue()
        q.add("e")
        assertNull(q.take(0) { false })
        assertEquals(1, q.size)
        assertEquals(listOf("e"), q.take(0))
    }

    @Test
    fun coda_attesa_finisce_quando_arriva_un_evento() {
        val q = PartyEventQueue()
        val t = Thread {
            Thread.sleep(50)
            q.add("tardi")
        }
        t.start()
        val start = System.currentTimeMillis()
        assertEquals(listOf("tardi"), q.take(5_000))
        assertTrue(System.currentTimeMillis() - start < 4_000)
        t.join()
    }

    @Test
    fun coda_attesa_vuota_scade() {
        assertEquals(emptyList<String>(), PartyEventQueue().take(20))
    }

    // ------------------------------------------------------------------ Comandi del pad

    @Test
    fun pad_decodifica_assi_con_segno_e_pulsanti() {
        val s = PadInput.decode(byteArrayOf(2, 127, -127, (PadInput.A or PadInput.START).toByte()))!!
        assertEquals(1f, s.x, 0f)
        assertEquals(-1f, s.y, 0f)
        assertEquals(PadInput.A or PadInput.START, s.buttons)
        // -128 vale come -127; i bit sconosciuti si ignorano.
        val t = PadInput.decode(byteArrayOf(2, -128, 0, 0xFF.toByte()))!!
        assertEquals(-1f, t.x, 0f)
        assertEquals(31, t.buttons)
    }

    @Test
    fun pad_formati_sbagliati() {
        assertNull(PadInput.decode(byteArrayOf(2, 0, 0)))
        // Il formato di Curva (primo byte 1) non è un comando delle mini-app.
        assertNull(PadInput.decode(byteArrayOf(1, 0, 0, 0)))
    }

    @Test
    fun pad_andata_e_ritorno() {
        val b = PadInput.encode(0.5f, -2f, PadInput.B or PadInput.D)
        val s = PadInput.decode(b)!!
        assertEquals(64 / 127f, s.x, 1e-6f)
        assertEquals(-1f, s.y, 0f)
        assertEquals(PadInput.B or PadInput.D, s.buttons)
    }

    @Test
    fun evento_input_in_json() {
        val s = PadInput.State(-0.5f, 0f, PadInput.A or PadInput.C)
        val o = JSONObject(PartyEvents.input(3, s))
        assertEquals("input", o.getString("type"))
        assertEquals(3, o.getInt("seat"))
        assertEquals(-0.5, o.getDouble("x"), 1e-9)
        assertEquals(0.0, o.getDouble("y"), 1e-9)
        assertTrue(o.getBoolean("a"))
        assertFalse(o.getBoolean("b"))
        assertTrue(o.getBoolean("c"))
        assertFalse(o.getBoolean("d"))
        assertFalse(o.getBoolean("start"))
        // Niente "-0" né virgole decimali alla tedesca.
        assertFalse(PartyEvents.input(1, PadInput.State(-0.0001f, 1f / 3f, 0)).contains("-0,"))
        assertTrue(o.isNull("tilt"))
    }

    @Test
    fun inclinazione_nei_6_byte() {
        // Senza inclinazione restano 4 byte (i pad vecchi e quelli senza sensori).
        assertEquals(4, PadInput.encode(0f, 0f, 0).size)
        val b = PadInput.encode(1f, 0f, PadInput.A, tiltX = -0.5f, tiltY = 2f)
        assertEquals(6, b.size)
        val s = PadInput.decode(b)!!
        // Math.round(-63.5) = -63 (arrotonda verso l'alto).
        assertEquals(-63 / 127f, s.tiltX!!, 1e-6f)
        assertEquals(1f, s.tiltY!!, 0f)
        val o = JSONObject(PartyEvents.input(2, s)).getJSONObject("tilt")
        assertEquals(-0.496, o.getDouble("x"), 1e-9)
        assertEquals(1.0, o.getDouble("y"), 1e-9)
        // 5 byte: l'inclinazione non c'è.
        assertNull(PadInput.decode(byteArrayOf(2, 0, 0, 0, 9))!!.tiltX)
    }

    // ------------------------------------------------------------------ Instradamento dei messaggi

    @Test
    fun messaggi_dal_pad_solo_tipo_m() {
        val o = JSONObject(PartyEvents.fromPad(2, JSONObject("""{"t":"m","d":{"tasto":"su"}}"""))!!)
        assertEquals("message", o.getString("type"))
        assertEquals(2, o.getInt("seat"))
        assertEquals("su", o.getJSONObject("data").getString("tasto"))
        // Tipi della festa o sconosciuti: non arrivano alla mini-app.
        assertNull(PartyEvents.fromPad(2, JSONObject("""{"t":"hud"}""")))
        assertNull(PartyEvents.fromPad(2, JSONObject("""{"t":"ping","id":1}""")))
        // Senza dati: null esplicito.
        assertTrue(JSONObject(PartyEvents.fromPad(1, JSONObject("""{"t":"m"}"""))!!).isNull("data"))
    }

    @Test
    fun messaggi_verso_il_pad() {
        val o = JSONObject(PartyEvents.toPad(JSONArray("[1,2]")))
        assertEquals("m", o.getString("t"))
        assertEquals(2, o.getJSONArray("d").length())
        assertTrue(JSONObject(PartyEvents.toPad(null)).isNull("d"))
        assertEquals("ciao", JSONObject(PartyEvents.toPad("ciao")).getString("d"))
    }

    @Test
    fun eventi_join_leave_player() {
        val j = JSONObject(PartyEvents.join(1, "Anna \"A\"", "#ff0000"))
        assertEquals("join", j.getString("type"))
        assertEquals("Anna \"A\"", j.getString("name"))
        assertEquals("#ff0000", j.getString("color"))
        assertEquals(4, JSONObject(PartyEvents.leave(4)).getInt("seat"))
        assertFalse(JSONObject(PartyEvents.player(2, "Bo", false)).getBoolean("connected"))
        assertFalse(j.getBoolean("phone"))
        assertTrue(JSONObject(PartyEvents.join(3, "Tu (telefono)", "#00ff00", phone = true)).getBoolean("phone"))
    }

    @Test
    fun evento_host_col_pad() {
        val on = JSONObject(PartyEvents.host(3))
        assertEquals("host", on.getString("type"))
        assertEquals(3, on.getInt("pad"))
        assertTrue(JSONObject(PartyEvents.host(null)).isNull("pad"))
    }

    // ------------------------------------------------------------------ Pagina e file del pad

    @Test
    fun pad_dal_template() {
        val html = """<html><body><h1>Gioco</h1>
            <template id="fdc-pad"><!doctype html><html><head><title>Pad</title></head><body><script>fdc.pad.send(1)</script></body></html></template>
            </body></html>"""
        val pad = PadPage.fromTemplate(html)!!
        assertTrue(pad.startsWith("<!doctype html>"))
        assertTrue(pad.endsWith("</html>"))
        val page = PadPage.inject(pad)
        assertTrue(page.contains("<head>" + PadPage.SCRIPTS + "<title>"))
        assertNull(PadPage.fromTemplate("<template id='altro'>x</template>"))
        assertNull(PadPage.fromTemplate("""<template id="fdc-pad">   </template>"""))
    }

    @Test
    fun pad_template_citato_in_un_commento_non_conta() {
        val html = """<!-- il pad è nel <template id="fdc-pad"> qui sotto --><p>gioco</p>
            <template id="fdc-pad"><b>vero</b><!-- nota --></template>"""
        assertEquals("<b>vero</b>", PadPage.fromTemplate(html))
        assertNull(PadPage.fromTemplate("<!-- <template id=\"fdc-pad\">finto</template> -->"))
    }

    @Test
    fun pad_senza_head_script_davanti() {
        assertEquals(PadPage.SCRIPTS + "<button>A</button>", PadPage.inject("<button>A</button>"))
    }

    @Test
    fun file_del_pad_solo_nomi_semplici_nella_cartella() {
        val root = Files.createTempDirectory("fdcpad").toFile()
        val sub = File(root, "sotto").apply { mkdirs() }
        File(root, "suono.mp3").writeText("x")
        File(root, "index.html").writeText("<html>")
        File(root, ".segreto.png").writeText("x")
        File(sub, "img.png").writeText("x")
        File(root.parentFile, "fuori-fdcpad.png").writeText("x")
        try {
            assertNotNull(PadPage.extraFile(root, "suono.mp3"))
            assertNull(PadPage.extraFile(root, "index.html"))
            assertNull(PadPage.extraFile(root, ".segreto.png"))
            assertNull(PadPage.extraFile(root, "sotto/img.png"))
            assertNull(PadPage.extraFile(root, "sotto\\img.png"))
            assertNull(PadPage.extraFile(root, "../fuori-fdcpad.png"))
            assertNull(PadPage.extraFile(root, "..%2Ffuori-fdcpad.png"))
            assertNull(PadPage.extraFile(root, ".."))
            assertNull(PadPage.extraFile(root, "manca.png"))
            assertNull(PadPage.extraFile(root, ""))
        } finally {
            root.deleteRecursively()
            File(root.parentFile, "fuori-fdcpad.png").delete()
        }
    }
}
