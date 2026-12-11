package com.highfly.logbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * Prüft die reine Geometrie der WorldWind-Detailkugel ([GlobeCountryGeometry]):
 * Datumslinien-Split, Segment-Cap, Ring-Orientierung und Enklaven-Gruppierung
 * (1:1 portiert aus den früheren GeoJSON-Generatoren), plus einen Abgleich mit
 * dem echten Asset `country_shapes.bin`.
 */
class GlobeCountryGeometryTest {

    private fun ring(vararg pts: Pair<Double, Double>): FloatArray {
        val out = FloatArray(pts.size * 2)
        pts.forEachIndexed { i, (lon, lat) ->
            out[i * 2] = lon.toFloat()
            out[i * 2 + 1] = lat.toFloat()
        }
        return out
    }

    @Test
    fun `shoelace CCW positiv CW negativ`() {
        val ccw = listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 10.0, 0.0 to 10.0)
        assertTrue(GlobeCountryGeometry.shoelace(ccw) > 0)
        assertTrue(GlobeCountryGeometry.shoelace(ccw.asReversed()) < 0)
    }

    @Test
    fun `pointInRing innen und aussen`() {
        val square = listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 10.0, 0.0 to 10.0, 0.0 to 0.0)
        assertTrue(GlobeCountryGeometry.pointInRing(5.0 to 5.0, square))
        assertTrue(!GlobeCountryGeometry.pointInRing(15.0 to 5.0, square))
    }

    @Test
    fun `splitAtAntimeridian teilt Ring mit Datumslinien-Kreuzung`() {
        // Fidschi-artiger geschlossener Ring: springt von +179 auf -179.
        val r = listOf(179.0 to -17.0, -179.0 to -17.0, -179.5 to -16.0, 179.5 to -16.5, 179.0 to -17.0)
        val pieces = GlobeCountryGeometry.splitAtAntimeridian(r)
        assertTrue("Ring sollte geteilt werden", pieces.size >= 2)
        for (p in pieces) {
            assertTrue(p.size >= 2)
            for ((lon, _) in p) assertTrue("lon außerhalb [-180,180]: $lon", lon >= -180.0 && lon <= 180.0)
        }
        // Schnittpunkt an der Datumslinie vorhanden
        assertTrue(pieces.flatten().any { abs(abs(it.first) - 180.0) < 1e-9 })
    }

    @Test
    fun `splitAtAntimeridian laesst normalen Ring ganz`() {
        val r = listOf(10.0 to 10.0, 20.0 to 10.0, 20.0 to 20.0, 10.0 to 20.0)
        val pieces = GlobeCountryGeometry.splitAtAntimeridian(r)
        assertEquals(1, pieces.size)
        assertEquals(4, pieces[0].size)
    }

    @Test
    fun `splitRingClosed schliesst Stuecke und haelt Meridian ein`() {
        val r = listOf(
            179.0 to -60.0, -179.0 to -60.0, -175.0 to -65.0, -170.0 to -70.0,
            170.0 to -70.0, 175.0 to -65.0, 179.0 to -62.0, 179.0 to -60.0
        )
        val rings = GlobeCountryGeometry.splitRingClosed(r)
        assertTrue(rings.isNotEmpty())
        for (ring in rings) {
            assertTrue("Ring nicht geschlossen", ring.first() == ring.last())
            for ((lon, _) in ring) assertTrue(lon >= -180.0 && lon <= 180.0)
        }
        // mindestens ein verwertbares Stueck (mindestens 3 Eckpunkte + Schluss)
        assertTrue(rings.any { it.size >= 4 })
    }

    @Test
    fun `capSegments unterteilt lange Segmente`() {
        // ~5.5 Grad Aequator ≈ 610 km -> bei 100 km mindestens 7 Punkte
        val seg = listOf(0.0 to 0.0, 5.5 to 0.0)
        val capped = GlobeCountryGeometry.capSegments(seg, 100.0)
        assertTrue(capped.size >= 7)
        for (i in 1 until capped.size) {
            val dKm = abs(capped[i].first - capped[i - 1].first) * 111.32
            assertTrue("Segment zu lang: $dKm km", dKm <= 100.0 + 1e-6)
        }
        // kurzer Ring bleibt unveraendert
        assertEquals(2, GlobeCountryGeometry.capSegments(listOf(0.0 to 0.0, 0.5 to 0.0)).size)
    }

    @Test
    fun `buildPolygons gruppiert Enklave als Interior-Ring und normalisiert Orientierungen`() {
        // Aussenring CW (wie in country_shapes.bin), Loch CCW - beides wird umgedreht.
        val outerCw = ring(
            0.0 to 0.0, 0.0 to 10.0, 10.0 to 10.0, 10.0 to 0.0
        )
        val holeCcw = ring(
            4.0 to 4.0, 6.0 to 4.0, 6.0 to 6.0, 4.0 to 6.0
        )
        val polys = GlobeCountryGeometry.buildPolygons(listOf(outerCw, holeCcw))
        assertEquals(1, polys.size)
        val poly = polys[0]
        assertEquals(2, poly.size) // Aussenring + Loch
        val outer = poly[0]
        val hole = poly[1]
        assertTrue("Aussenring muss CCW sein", GlobeCountryGeometry.shoelace(outer) > 0)
        assertTrue("Loch muss CW sein", GlobeCountryGeometry.shoelace(hole) < 0)
        assertTrue("Ringe muessen geschlossen sein", outer.first() == outer.last() && hole.first() == hole.last())
        assertTrue("Loch muss im Aussenring liegen", GlobeCountryGeometry.pointInRing(hole[0], outer))
    }

    @Test
    fun `borderLines splittet und kappt`() {
        val r = ring(179.0 to -17.0, -179.0 to -17.0, -178.0 to -16.0, 178.0 to -16.0, 179.0 to -17.0)
        val lines = GlobeCountryGeometry.borderLines(listOf(r))
        assertTrue(lines.size >= 2)
        for (line in lines) for ((lon, _) in line) assertTrue(lon in -180.0..180.0)
    }

    @Test
    fun `echtes Asset country_shapes bin liefert konsistente Geometrie`() {
        val asset = File("src/main/assets/country_shapes.bin")
        assertTrue("country_shapes.bin fehlt", asset.exists())
        val countries = CountryShapes.parse(asset.readBytes())
        assertTrue(countries.size >= 200)

        var lineCount = 0
        var polyCount = 0
        var pointCount = 0
        for (country in countries) {
            for (line in GlobeCountryGeometry.borderLines(country.rings)) {
                lineCount++
                pointCount += line.size
                assertTrue(line.size >= 2)
                for ((lon, lat) in line) {
                    assertTrue("lon außerhalb: $lon", lon in -180.0..180.0)
                    assertTrue("lat außerhalb: $lat", lat in -90.0..90.0)
                }
            }
            for (poly in GlobeCountryGeometry.buildPolygons(country.rings)) {
                polyCount++
                assertTrue(poly.isNotEmpty())
                assertTrue("Aussenring nicht CCW", GlobeCountryGeometry.shoelace(poly[0]) > 0)
                for (ring in poly) {
                    assertTrue("Ring nicht geschlossen", ring.first() == ring.last())
                    assertTrue(ring.size >= 4)
                }
                for (hole in poly.drop(1)) {
                    assertTrue("Loch nicht CW", GlobeCountryGeometry.shoelace(hole) < 0)
                }
            }
        }
        // Eckdaten wie im frueheren GeoJSON (238 Laender, 4258 Grenzlinien, 3864 Polygone;
        // Grenzlinien-Punkte inkl. Segment-Cap etwas mehr als die 235.783 im Asset)
        assertTrue("zu wenige Grenzlinien: $lineCount", lineCount >= 4000)
        assertTrue("zu wenige Polygone: $polyCount", polyCount >= 3800)
        assertTrue("zu wenige Punkte: $pointCount", pointCount >= 250_000)
    }
}
