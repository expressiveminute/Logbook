package com.highfly.logbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Prüft die reine Breiten-Rechnung der Sankey-Ansicht
 * ([RouteDirectionSankeyView.widths]): die beiden Richtungsbalken teilen die
 * verfügbare Breite proportional zu ihren Flugzahlen auf, damit sie hinten
 * zusammen in den Gesamtbalken passen.
 */
class RouteDirectionSankeyViewTest {

    @Test
    fun widths_gleicheAnzahlenTeilenDieBreiteHalb() {
        val (w1, w2) = RouteDirectionSankeyView.widths(5, 5, 300f)
        assertEquals(150f, w1, 0.001f)
        assertEquals(150f, w2, 0.001f)
    }

    @Test
    fun widths_proportionalZuDenAnzahlen() {
        val (w1, w2) = RouteDirectionSankeyView.widths(3, 1, 200f)
        assertEquals(150f, w1, 0.001f)
        assertEquals(50f, w2, 0.001f)
    }

    @Test
    fun widths_nurEineRichtungFuelltDieGanzeBreite() {
        val (w1, w2) = RouteDirectionSankeyView.widths(0, 4, 100f)
        assertEquals(0f, w1, 0.001f)
        assertEquals(100f, w2, 0.001f)
    }

    @Test
    fun widths_ohneFluegeBeideNull() {
        val (w1, w2) = RouteDirectionSankeyView.widths(0, 0, 200f)
        assertEquals(0f, w1, 0.001f)
        assertEquals(0f, w2, 0.001f)
    }

    @Test
    fun singleRow_nurBeiGenauEinerRichtung() {
        // Demo-Fall FRA – BER: alle Flüge nur BER -> FRA (0 hin, 8 zurück).
        assertTrue(RouteDirectionSankeyView.singleRow(0, 8))
        assertTrue(RouteDirectionSankeyView.singleRow(8, 0))
        // Beide Richtungen geflogen: zwei Zeilen wie gehabt.
        assertFalse(RouteDirectionSankeyView.singleRow(3, 5))
        // Gar keine Flüge: keine Einzelzeile.
        assertFalse(RouteDirectionSankeyView.singleRow(0, 0))
    }

    @Test
    fun summenfeldIstEtwaViertelBreit() {
        assertEquals(0.25f, RouteDirectionSankeyView.TOTAL_BAR_WIDTH_FRACTION, 0.0001f)
    }
}
