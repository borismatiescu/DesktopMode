package it.brm4t.desktopmode.presentation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Mappa di Tondino: se si sposta un mobile o un muro, ogni oggetto usabile deve restare
 * raggiungibile da casa (altrimenti l'omino si blocca senza poter fare l'azione).
 */
class TondinoWorldTest {

    @Test
    fun partenzaLibera() {
        assertFalse(BLOCKED[HOME_TILE])
    }

    @Test
    fun ogniOggettoUsabileERaggiungibile() {
        THINGS.filter { it.useX >= 0 }.forEach { t ->
            assertFalse("${t.kind}: casella d'uso occupata", BLOCKED[t.useTile])
            val path = findPath(HOME_TILE, t.useTile)
            assertNotNull("${t.kind} (${t.useX},${t.useY}) non raggiungibile da casa", path)
        }
    }

    @Test
    fun ogniAzioneDelMenuHaIlSuoOggetto() {
        MENU_ACTIONS.forEach { a ->
            val t = thingFor(a)
            assertTrue("$a senza casella d'uso", t.useX >= 0)
        }
    }

    @Test
    fun percorso_passiAdiacentiESenzaOstacoli() {
        val goal = thingFor(TondinoAction.WORK).useTile
        val path = findPath(HOME_TILE, goal)!!.toList()
        assertEquals(HOME_TILE, path.first())
        assertEquals(goal, path.last())
        path.zipWithNext().forEach { (a, b) ->
            val dist = abs(a % COLS - b % COLS) + abs(a / COLS - b / COLS)
            assertEquals("passo non adiacente $a → $b", 1, dist)
            assertFalse(BLOCKED[b])
        }
    }

    @Test
    fun percorso_versoSeStesso() {
        assertEquals(listOf(HOME_TILE), findPath(HOME_TILE, HOME_TILE)!!.toList())
    }

    @Test
    fun tileOf_inversoDelCentro() {
        val i = 5 * COLS + 7
        assertEquals(i, tileOf(tileCx(i), tileCy(i)))
    }
}
