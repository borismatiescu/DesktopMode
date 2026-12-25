package it.brm4t.desktopmode.festa

import it.brm4t.desktopmode.presentation.MiniAppMeta
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTableTest {

    private fun ops(vararg o: JSONObject) = JSONArray().apply { o.forEach { put(it) } }
    private fun op(type: String) = JSONObject().put("o", type)

    @Test
    fun statoAdAmiciEInCache() {
        val c = PhoneTableCache()
        val r = c.apply(ops(op("state").put("d", JSONObject().put("fase", "domanda"))))
        assertEquals(1, r.out.size)
        assertNull(r.out[0].seat)
        val m = JSONObject(r.out[0].text)
        assertEquals("state", m.getString("t"))
        assertEquals("domanda", m.getJSONObject("d").getString("fase"))
        // Chi entra dopo riceve l'ultimo stato.
        val s = JSONObject(c.sync(3))
        assertEquals("sync", s.getString("t"))
        assertEquals("domanda", s.getJSONObject("state").getString("fase"))
        assertTrue(s.isNull("private"))
        assertTrue(c.hasState)
    }

    @Test
    fun vinceLUltimoStatoDelLotto() {
        val c = PhoneTableCache()
        c.apply(ops(op("state").put("d", 1), op("state").put("d", 2)))
        assertEquals(2, JSONObject(c.sync(1)).getInt("state"))
    }

    @Test
    fun privatoSoloAlSuoPosto() {
        val c = PhoneTableCache()
        val r = c.apply(ops(op("private").put("seat", 2).put("d", JSONObject().put("carta", "asso"))))
        assertEquals(listOf(2), r.out.map { it.seat })
        assertEquals("private", JSONObject(r.out[0].text).getString("t"))
        assertEquals("asso", JSONObject(c.sync(2)).getJSONObject("private").getString("carta"))
        assertTrue(JSONObject(c.sync(1)).isNull("private"))
    }

    @Test
    fun privatoDellHostNonVaInRete() {
        val c = PhoneTableCache()
        val r = c.apply(ops(op("private").put("seat", 0).put("d", "segreto")))
        assertTrue(r.out.isEmpty())
        val h = JSONObject(c.hello(TableSeat(0, "Boris", "#60A5FA", true), emptyList(), "Quiz"))
        assertEquals("segreto", h.getString("private"))
    }

    @Test
    fun postoLiberatoPerdeIDatiSegreti() {
        val c = PhoneTableCache()
        c.apply(ops(op("private").put("seat", 4).put("d", "x")))
        c.clearSeat(4)
        assertTrue(JSONObject(c.sync(4)).isNull("private"))
    }

    @Test
    fun postoNonValidoEOperazioneSconosciuta() {
        val c = PhoneTableCache(maxSeat = 7)
        val r = c.apply(ops(op("private").put("seat", 8).put("d", 1), op("boh"), op("private").put("seat", -1)))
        assertTrue(r.out.isEmpty())
        assertEquals(3, r.errors.size)
    }

    @Test
    fun statoTroppoGrandeScartato() {
        val c = PhoneTableCache()
        val big = "x".repeat(PhoneTableCache.MAX_DATA_CHARS + 1)
        val r = c.apply(ops(op("state").put("d", big)))
        assertTrue(r.out.isEmpty())
        assertEquals(1, r.errors.size)
        assertFalse(c.hasState)
    }

    @Test
    fun eventoNonResta() {
        val c = PhoneTableCache()
        val r = c.apply(ops(op("event").put("d", JSONObject().put("suono", "ding"))))
        assertEquals("event", JSONObject(r.out[0].text).getString("t"))
        assertTrue(JSONObject(c.sync(1)).isNull("state"))
    }

    @Test
    fun salvataggioDellHostTornaAlRientro() {
        val c = PhoneTableCache()
        val r = c.apply(ops(op("save").put("d", JSONObject().put("vera", 2))))
        assertTrue(r.out.isEmpty())
        val h = JSONObject(c.hello(TableSeat(0, "Boris", "#60A5FA", true), emptyList(), "Bugiardo"))
        assertEquals(2, h.getJSONObject("saved").getInt("vera"))
        assertEquals("Bugiardo", h.getString("game"))
        c.clear()
        assertTrue(JSONObject(c.hello(TableSeat(0, "Boris", "#60A5FA", true), emptyList(), "")).isNull("saved"))
    }

    @Test
    fun statoNullCancella() {
        val c = PhoneTableCache()
        c.apply(ops(op("state").put("d", 5)))
        c.apply(ops(op("state")))
        assertFalse(c.hasState)
    }

    @Test
    fun menuPulitoEInvariatoSeNonMandato() {
        val c = PhoneTableCache()
        val items = JSONArray()
            .put(JSONObject().put("id", "salta").put("label", "Salta la domanda"))
            .put(JSONObject().put("id", "salta").put("label", "Doppione"))
            .put(JSONObject().put("id", "").put("label", "Senza id"))
            .put(JSONObject().put("id", "x").put("label", " "))
        val r = c.apply(ops(op("menu").put("items", items)))
        assertEquals(listOf(TableMenuItem("salta", "Salta la domanda")), r.menu)
        assertNull(c.apply(ops(op("state").put("d", 1))).menu)
        val many = JSONArray().apply { repeat(20) { put(JSONObject().put("id", "v$it").put("label", "Voce $it")) } }
        assertEquals(PhoneTableCache.MAX_MENU, PhoneTableCache.menuItems(many).size)
    }

    @Test
    fun azioneDegliAmici() {
        val a = PhoneTableCache.action(3, JSONObject().put("t", "act").put("d", JSONObject().put("voto", 1)))
        val j = JSONObject(a!!)
        assertEquals("action", j.getString("type"))
        assertEquals(3, j.getInt("seat"))
        assertEquals(1, j.getJSONObject("data").getInt("voto"))
        assertNull(PhoneTableCache.action(3, JSONObject().put("t", "ping")))
    }

    @Test
    fun giocatoriInOrdineConHost() {
        val e = JSONObject(
            PhoneTableCache.playersEvent(
                listOf(TableSeat(2, "Giulia", "#FB923C", false), TableSeat(0, "Boris", "#60A5FA", true)),
            ),
        )
        val p = e.getJSONArray("players")
        assertEquals(0, p.getJSONObject(0).getInt("seat"))
        assertTrue(p.getJSONObject(0).getBoolean("host"))
        assertFalse(p.getJSONObject(1).getBoolean("connected"))
        assertFalse(p.getJSONObject(1).getBoolean("host"))
    }

    @Test
    fun paginaDegliAmiciConLoScript() {
        val p = PhoneTableCache.friendPage("<!doctype html><html><head><title>X</title></head><body></body></html>", 4)
        assertTrue(p.contains("<head><script src=\"/fdc-table.js?p=4\"></script><title>"))
        assertTrue(PhoneTableCache.friendPage("<p>ciao</p>", 1).startsWith(PhoneTableCache.friendScript(1)))
    }

    @Test
    fun versioneDelloStato() {
        val c = PhoneTableCache()
        assertEquals(0, JSONObject(c.sync(1)).getInt("v"))
        val r = c.apply(ops(op("state").put("d", 1), op("event").put("d", 2), op("state").put("d", 3)))
        assertEquals(listOf(1, 2), r.out.filter { JSONObject(it.text).getString("t") == "state" }.map { JSONObject(it.text).getInt("v") })
        assertEquals(2, JSONObject(c.sync(1)).getInt("v"))
    }

    @Test
    fun numeroDellaPaginaNelSync() {
        val c = PhoneTableCache()
        assertEquals(7, JSONObject(c.sync(1, 7)).getInt("page"))
        assertEquals(0, JSONObject(c.sync(1)).getInt("page"))
    }

    @Test
    fun segnoDelGiocoDaTelefono() {
        assertTrue(MiniAppMeta.phoneParty("""<head><meta name="fdc-party" content="telefono"></head>"""))
        assertTrue(MiniAppMeta.phoneParty("""<meta content="Telefono" name='fdc-party'>"""))
        assertFalse(MiniAppMeta.phoneParty("""<meta name="fdc-party" content="monitor">"""))
        assertFalse(MiniAppMeta.phoneParty("""<meta name="fdc-permissions" content="party">"""))
    }
}
