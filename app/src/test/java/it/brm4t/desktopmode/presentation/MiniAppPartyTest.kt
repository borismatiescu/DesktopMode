package it.brm4t.desktopmode.presentation

import org.junit.Assert.assertEquals
import org.junit.Test

/** Mini-app party: permessi dichiarati, pad, eventi. */
class MiniAppPartyTest {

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
        assertEquals(emptyList<String>(), MiniAppMeta.declared("<html><head><title>x</title></head></html>"))
        assertEquals(emptyList<String>(), MiniAppMeta.declared("""<meta name="description" content="party">"""))
    }
}
