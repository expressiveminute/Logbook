package com.highfly.logbook.worldglobe

import com.highfly.logbook.LogbookEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Tests für den Routen-Builder der neuen Weltkugel ([RouteBuilder]):
 * Room-Einträge → Flughäfen, gerichtete Großkreisbögen und Vernetzungsgrad.
 */
class RouteBuilderTest {

    private val locations = mapOf(
        "FRA" to Coord(50.0333, 8.5706),
        "JFK" to Coord(40.6413, -73.7781),
        "LHR" to Coord(51.47, -0.4543),
        "SIN" to Coord(1.3644, 103.9915)
    )

    private fun entry(from: String, to: String) = LogbookEntry(
        date = LocalDate.of(2026, 3, 12),
        fromAirport = from,
        toAirport = to
    )

    private fun build(entries: List<LogbookEntry>) =
        RouteBuilder.build(entries) { locations[it.uppercase()] }

    @Test
    fun `build gruppiert Verbindungen richtungsabhaengig und zaehlt`() {
        val scene = build(listOf(entry("FRA", "JFK"), entry("FRA", "JFK"), entry("JFK", "FRA")))
        assertEquals(2, scene.arcs.size)
        val fraJfk = scene.arcs.single { it.from == "FRA" && it.to == "JFK" }
        assertEquals(2, fraJfk.count)
        val jfkFra = scene.arcs.single { it.from == "JFK" && it.to == "FRA" }
        assertEquals(1, jfkFra.count)
        assertEquals(setOf("FRA", "JFK"), scene.airports.map { it.code }.toSet())
        assertEquals(1, scene.connections["FRA"])
        assertEquals(1, scene.connections["JFK"])
        // Flugzaehler pro Flughafen: FRA 3, JFK 3.
        assertEquals(3, scene.airports.single { it.code == "FRA" }.flights)
    }

    @Test
    fun `build ignoriert unbekannte Codes und Leerfluge`() {
        val scene = build(listOf(entry("FRA", "XXX"), entry("FRA", "FRA"), entry("", "JFK"), entry("FRA", "JFK")))
        assertEquals(1, scene.arcs.size)
        assertEquals(2, scene.airports.size)
    }

    @Test
    fun `build leeres Logbuch ergibt leere Szene ohne Fokus`() {
        val scene = build(emptyList())
        assertTrue(scene.arcs.isEmpty())
        assertTrue(scene.airports.isEmpty())
        assertNull(scene.focus)
    }

    @Test
    fun `Boegen haben Culling-Daten und gehobene Punkte`() {
        val scene = build(listOf(entry("FRA", "SIN")))
        val arc = scene.arcs.single()
        // mid ist ein Einheitsvektor, sinHalf positiv und <= 1.
        val m = arc.mid
        assertEquals(1.0, sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]), 1e-9)
        assertTrue(arc.sinHalf > 0.0 && arc.sinHalf <= 1.0 + 1e-9)
        // Punkte: mindestens zwei, Mitte angehoben.
        val n = arc.points.size / 3
        assertTrue(n >= 2)
        val midLen = RouteBuilder.pointLength(arc.points, n / 2)
        assertTrue(midLen > 1.0f)
        val endLen = RouteBuilder.pointLength(arc.points, 0)
        assertEquals(1.0f, endLen, 1e-4f)
    }

    @Test
    fun `Fokus liegt in der Mitte der Flughäfen`() {
        val scene = build(listOf(entry("FRA", "JFK")))
        val focus = scene.focus
        assertNotNull(focus)
        // FRA und JFK: der Mittelpunkt liegt irgendwo im Nordatlantik.
        assertTrue(focus!!.lat > 30.0 && focus.lat < 60.0)
        assertTrue(abs(focus.lon) < 60.0 || abs(focus.lon) > 120.0)
        assertTrue(focus.lon < PI * 180 / 180) // Grad, kein Radiant
    }

    @Test
    fun `Bogen verlaeuft als Grosskreis - Punkt in der Mitte liegt zwischen den Endpunkten`() {
        val scene = build(listOf(entry("FRA", "JFK")))
        val arc = scene.arcs.single()
        val n = arc.points.size / 3
        val mid = doubleArrayOf(
            arc.points[(n / 2) * 3].toDouble(),
            arc.points[(n / 2) * 3 + 1].toDouble(),
            arc.points[(n / 2) * 3 + 2].toDouble()
        )
        // Mitte normalisieren und gegen beide Endpunkte messen: Winkelsumme ≈ Gesamtwinkel.
        val ml = sqrt(mid[0] * mid[0] + mid[1] * mid[1] + mid[2] * mid[2])
        val midU = doubleArrayOf(mid[0] / ml, mid[1] / ml, mid[2] / ml)
        val a = GlobeGeometry.unitFromLatLon(locations.getValue("FRA").lat, locations.getValue("FRA").lon)
        val b = GlobeGeometry.unitFromLatLon(locations.getValue("JFK").lat, locations.getValue("JFK").lon)
        val sum = GlobeGeometry.centralAngle(a, midU) + GlobeGeometry.centralAngle(midU, b)
        assertEquals(GlobeGeometry.centralAngle(a, b), sum, 1e-6)
    }

    @Test
    fun `Routen-Deckkraft faellt mit Bogenanzahl und bleibt geklemmt`() {
        // Referenz: volle Deckkraft bis 60 Boegen.
        assertEquals(0.85f, GlobeScene.routeAlpha(1), 1e-6f)
        assertEquals(0.85f, GlobeScene.routeAlpha(60), 1e-6f)
        // 400 Boegen (Demo-Datenbank): deutlich transparenter, aber ueber dem Minimum.
        val a400 = GlobeScene.routeAlpha(400)
        assertTrue(a400 < 0.45f)
        assertTrue(a400 >= 0.18f)
        // Monoton fallend.
        var prev = 1f
        for (n in listOf(1, 10, 60, 100, 400, 5000)) {
            val a = GlobeScene.routeAlpha(n)
            assertTrue(a <= prev)
            prev = a
        }
        // Nie staerker als Referenz, nie unter 0.18.
        assertEquals(0.18f, GlobeScene.routeAlpha(100000), 1e-6f)
    }

    @Test
    fun `Routen-Breite und Dezimierung skalieren mit Bogenanzahl`() {
        assertEquals(1.0f, GlobeScene.routeWidthScale(60), 1e-6f)
        assertTrue(GlobeScene.routeWidthScale(400) < 0.7f)
        assertTrue(GlobeScene.routeWidthScale(400) >= 0.6f)
        assertEquals(1.0f, GlobeScene.routeStepFactor(60), 1e-6f)
        // Mehr Boegen -> groebere Dezimierung, gedeckelt bei 2.5.
        assertTrue(GlobeScene.routeStepFactor(400) > 2.0f)
        assertEquals(2.5f, GlobeScene.routeStepFactor(100000), 1e-6f)
    }
}
