package com.highfly.logbook.worldglobe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Tests für die reine Geometrie der neuen Weltkugel ([GlobeGeometry]):
 * Einheitsvektoren, Großkreisbögen, Kamera-Projektion und das Clipping der
 * Landringe gegen die sichtbare Hemisphäre - inklusive Lückenfreiheit an
 * gemeinsamen Grenzen.
 */
class GlobeGeometryTest {

    private fun len(u: DoubleArray) = sqrt(u[0] * u[0] + u[1] * u[1] + u[2] * u[2])

    @Test
    fun `unitFromLatLon und latLonOf sind rund-reise-stabil`() {
        for ((lat, lon) in listOf(0.0 to 0.0, 45.0 to 15.0, -33.9 to 151.2, 90.0 to 0.0, -90.0 to 12.0, 12.3 to -179.9)) {
            val u = GlobeGeometry.unitFromLatLon(lat, lon)
            assertEquals(1.0, len(u), 1e-12)
            val (lat2, lon2) = GlobeGeometry.latLonOf(u)
            assertEquals(lat, lat2, 1e-9)
            assertEquals(lon, lon2, 1e-9)
        }
    }

    @Test
    fun `centralAngle misst bekannte Winkel`() {
        val a = GlobeGeometry.unitFromLatLon(0.0, 0.0)
        val b = GlobeGeometry.unitFromLatLon(0.0, 90.0)
        assertEquals(PI / 2, GlobeGeometry.centralAngle(a, b), 1e-12)
        assertEquals(0.0, GlobeGeometry.centralAngle(a, a), 1e-12)
        val anti = GlobeGeometry.unitFromLatLon(0.0, 180.0)
        assertEquals(PI, GlobeGeometry.centralAngle(a, anti), 1e-12)
    }

    @Test
    fun `greatCircleArc startet und endet an den Endpunkten und hebt die Mitte an`() {
        val a = GlobeGeometry.unitFromLatLon(50.0, 8.7)   // FRA
        val b = GlobeGeometry.unitFromLatLon(40.6, -73.8) // JFK
        val arc = GlobeGeometry.greatCircleArc(a, b, stepDeg = 2.0, maxLiftFrac = 0.05)
        val n = arc.size / 3
        assertTrue(n >= 2)
        // Endpunkte: Richtung gleich, Länge 1 (keine Anhebung an den Enden).
        val first = doubleArrayOf(arc[0].toDouble(), arc[1].toDouble(), arc[2].toDouble())
        val last = doubleArrayOf(arc[(n - 1) * 3].toDouble(), arc[(n - 1) * 3 + 1].toDouble(), arc[(n - 1) * 3 + 2].toDouble())
        assertEquals(0.0, GlobeGeometry.centralAngle(a, first), 1e-4)
        assertEquals(0.0, GlobeGeometry.centralAngle(b, last), 1e-4)
        // Mitte ist angehoben (Länge > 1), alle Punkte mindestens auf der Kugel.
        val mid = doubleArrayOf(arc[(n / 2) * 3].toDouble(), arc[(n / 2) * 3 + 1].toDouble(), arc[(n / 2) * 3 + 2].toDouble())
        assertTrue(len(mid) > 1.0)
        for (i in 0 until n) {
            val p = doubleArrayOf(arc[i * 3].toDouble(), arc[i * 3 + 1].toDouble(), arc[i * 3 + 2].toDouble())
            assertTrue(len(p) >= 1.0 - 1e-6)
        }
    }

    @Test
    fun `greatCircleArc bleibt bei gegenueberliegenden Punkten NaN-frei`() {
        val a = GlobeGeometry.unitFromLatLon(10.0, 20.0)
        val b = GlobeGeometry.unitFromLatLon(-10.0, -160.0) // gegenüber
        val arc = GlobeGeometry.greatCircleArc(a, b)
        for (v in arc) assertFalse(v.isNaN())
        assertTrue(arc.isNotEmpty())
    }

    @Test
    fun `Camera projiziert das Zentrum auf die Bildmitte mit Tiefe 1`() {
        val cam = GlobeGeometry.Camera(30.0, 40.0)
        val c = GlobeGeometry.unitFromLatLon(30.0, 40.0)
        assertEquals(0.0, cam.sx(c, 0), 1e-12)
        assertEquals(0.0, cam.sy(c, 0), 1e-12)
        assertEquals(1.0, cam.depth(c, 0), 1e-12)
        // Gegenpunkt hinten.
        val anti = GlobeGeometry.unitFromLatLon(-30.0, -140.0)
        assertEquals(-1.0, cam.depth(anti, 0), 1e-9)
        // Kamera am Äquator: 90° östlich liegt auf dem Horizont (Tiefe 0) rechts (sx > 0).
        val cam0 = GlobeGeometry.Camera(0.0, 0.0)
        val east = GlobeGeometry.unitFromLatLon(0.0, 90.0)
        assertEquals(0.0, cam0.depth(east, 0), 1e-9)
        assertTrue(cam0.sx(east, 0) > 0.99)
        assertEquals(0.0, cam0.sy(east, 0), 1e-9)
        // Nordpol: sy = 1 (oben), Tiefe 0.
        val north = GlobeGeometry.unitFromLatLon(90.0, 0.0)
        assertEquals(1.0, cam0.sy(north, 0), 1e-9)
        assertEquals(0.0, cam0.depth(north, 0), 1e-9)
    }

    @Test
    fun `DiscClipper laesst einen voll sichtbaren Ring unveraendert`() {
        val cam = GlobeGeometry.Camera(0.0, 0.0)
        // Kleiner Ring um den Kameramittelpunkt (alles vorne, max. 5° entfernt).
        val ring = DoubleArray(8 * 3)
        for (i in 0 until 8) {
            val angle = Math.toRadians(i * 45.0)
            val u = GlobeGeometry.unitFromLatLon(5.0 * sin(angle), 5.0 * cos(angle))
            ring[i * 3] = u[0]
            ring[i * 3 + 1] = u[1]
            ring[i * 3 + 2] = u[2]
        }
        val clipper = GlobeGeometry.DiscClipper()
        assertTrue(clipper.clip(ring, cam, maxStepRad = 0.05, minStep = 0.0))
        assertEquals(8, clipper.out.count)
        for (k in 0 until clipper.out.count) {
            assertEquals(GlobeGeometry.KIND_INTERIOR, clipper.out.kind(k))
        }
    }

    @Test
    fun `DiscClipper verwirft einen Ring ganz hinten`() {
        val cam = GlobeGeometry.Camera(0.0, 0.0)
        // Ring um den Gegenpunkt (alles hinten).
        val ring = DoubleArray(4 * 3)
        val pts = listOf(-10.0 to 170.0, -10.0 to -170.0, 10.0 to -170.0, 10.0 to 170.0)
        for ((i, p) in pts.withIndex()) {
            val u = GlobeGeometry.unitFromLatLon(p.first, p.second)
            ring[i * 3] = u[0]
            ring[i * 3 + 1] = u[1]
            ring[i * 3 + 2] = u[2]
        }
        val clipper = GlobeGeometry.DiscClipper()
        assertFalse(clipper.clip(ring, cam, maxStepRad = 0.05, minStep = 0.0))
    }

    @Test
    fun `DiscClipper ersetzt verborgene Strecken durch Horizontbogen auf dem Einheitskreis`() {
        val cam = GlobeGeometry.Camera(0.0, 0.0) // Tiefe = cos(lon) bei lat 0
        // Ring quer über den Horizont bei lon = 90°.
        val pts = listOf(0.0 to 60.0, 0.0 to 90.0, 0.0 to 120.0, 20.0 to 120.0, 20.0 to 60.0)
        val ring = DoubleArray(pts.size * 3)
        for ((i, p) in pts.withIndex()) {
            val u = GlobeGeometry.unitFromLatLon(p.first, p.second)
            ring[i * 3] = u[0]
            ring[i * 3 + 1] = u[1]
            ring[i * 3 + 2] = u[2]
        }
        val clipper = GlobeGeometry.DiscClipper()
        assertTrue(clipper.clip(ring, cam, maxStepRad = 0.05, minStep = 0.0))
        val out = clipper.out
        var crossings = 0
        var limbs = 0
        for (k in 0 until out.count) {
            when (out.kind(k)) {
                GlobeGeometry.KIND_CROSSING -> {
                    crossings++
                    // Schnittpunkt liegt exakt auf dem Einheitskreis.
                    assertEquals(1.0, sqrt(out.x(k) * out.x(k) + out.y(k) * out.y(k)).toDouble(), 1e-4)
                }
                GlobeGeometry.KIND_LIMB -> {
                    limbs++
                    assertEquals(1.0, sqrt(out.x(k) * out.x(k) + out.y(k) * out.y(k)).toDouble(), 1e-4)
                }
            }
        }
        assertEquals(2, crossings) // Ein- und Austritt am Horizont
        assertTrue(limbs > 0) // der Bogen dazwischen läuft über den Kugelrand
    }

    @Test
    fun `geteilte Grenze bleibt in beiden Laendern bit-identisch - keine Luecke`() {
        // Zwei Ringe teilen sich die Kante P1 - M - P2 (dieselben Vertices, in
        // beiden Ringen mit keepMask = true markiert, wie sharedMasks im Asset).
        val cam = GlobeGeometry.Camera(0.0, 0.0)
        val p1 = GlobeGeometry.unitFromLatLon(0.0, 5.0)
        val m = GlobeGeometry.unitFromLatLon(0.0, 10.0)
        val p2 = GlobeGeometry.unitFromLatLon(0.0, 15.0)
        val qa = GlobeGeometry.unitFromLatLon(10.0, 10.0)
        val qb = GlobeGeometry.unitFromLatLon(-10.0, 10.0)
        fun ringOf(q: DoubleArray) = doubleArrayOf(
            p1[0], p1[1], p1[2],
            m[0], m[1], m[2],
            p2[0], p2[1], p2[2],
            q[0], q[1], q[2]
        )
        val ringA = ringOf(qa)
        val ringB = ringOf(qb)
        val mask = booleanArrayOf(true, true, true, false)
        // Großer minStep: ohne Maske würden M und P2 fallen gelassen.
        val clipper = GlobeGeometry.DiscClipper()
        assertTrue(clipper.clip(ringA, cam, 0.05, mask, minStep = 0.5))
        val outA = (0 until clipper.out.count).map { k -> clipper.out.x(k) to clipper.out.y(k) }
        assertTrue(clipper.clip(ringB, cam, 0.05, mask, minStep = 0.5))
        val outB = (0 until clipper.out.count).map { k -> clipper.out.x(k) to clipper.out.y(k) }
        // Die geteilte Kante (erste drei Punkte) ist in beiden Ringen identisch.
        val sharedA = outA.take(3)
        val sharedB = outB.take(3)
        assertEquals(sharedA, sharedB)
        // Ohne Maske fällt der mittlere Punkt weg - die Maske ist also wirksam.
        assertTrue(clipper.clip(ringA, cam, 0.05, null, minStep = 0.5))
        assertTrue(clipper.out.count < outA.size)
    }

    @Test
    fun `Maßstab der orthografischen Kugel - Meter pro Pixel am Scheibenmittelpunkt`() {
        // 1 px = 1/radiusPx rad Bogenlänge -> Meter pro Pixel = Erdradius / radiusPx
        val mpp300 = GlobeGeometry.metersPerPixel(300f)
        assertEquals(GlobeGeometry.EARTH_RADIUS_M / 300.0, mpp300, 0.001)
        // doppelte Radius -> halber Maßstab
        assertEquals(mpp300 / 2.0, GlobeGeometry.metersPerPixel(600f), 0.001)
        // sinnvolle Größenordnung: ganze Kugel (Radius ~300px) ca. 21 km/px
        assertTrue(mpp300 in 20_000.0..23_000.0)
        // Radius 0 -> 0 (kein Maßstab)
        assertEquals(0.0, GlobeGeometry.metersPerPixel(0f), 0.0)
    }

    // ------------------------------------------------------------ Tag/Nacht

    private fun utc(year: Int, month: Int, day: Int, hour: Int): Long {
        val cal = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(year, month - 1, day, hour, 0, 0)
        return cal.timeInMillis
    }

    @Test
    fun `Sonnenstand - Deklination an Äquinoktium und Sonnenwenden`() {
        // Sommersonnenwende 2025 (21.6.): Breite ca. +23,44°, 12:00 UTC -> Länge 0
        val summer = GlobeGeometry.latLonOf(GlobeGeometry.sunUnitVector(utc(2025, 6, 21, 12)))
        assertEquals(23.44, summer.first, 0.6)
        assertEquals(0.0, summer.second, 1.0)
        // Wintersonnenwende 2025 (21.12.): Breite ca. -23,44°
        val winter = GlobeGeometry.latLonOf(GlobeGeometry.sunUnitVector(utc(2025, 12, 21, 12)))
        assertEquals(-23.44, winter.first, 0.6)
        // Äquinoktium 2025 (20.3.): Breite ca. 0°
        val equinox = GlobeGeometry.latLonOf(GlobeGeometry.sunUnitVector(utc(2025, 3, 20, 12)))
        assertEquals(0.0, equinox.first, 1.5)
        // 18:00 UTC -> subsolare Länge -90° (15° pro Stunde)
        val lon18 = GlobeGeometry.latLonOf(GlobeGeometry.sunUnitVector(utc(2025, 6, 21, 18)))
        assertEquals(-90.0, lon18.second, 1.0)
    }

    // ------------------------------------------------------------ Nacht-Polygon

    private fun shoelaceArea(pts: List<Pair<Double, Double>>): Double {
        var area = 0.0
        for (i in pts.indices) {
            val (x1, y1) = pts[i]
            val (x2, y2) = pts[(i + 1) % pts.size]
            area += x1 * y2 - x2 * y1
        }
        return kotlin.math.abs(area) / 2.0
    }

    private fun insidePolygon(pts: List<Pair<Double, Double>>, x: Double, y: Double): Boolean {
        var inside = false
        var j = pts.size - 1
        for (i in pts.indices) {
            val (xi, yi) = pts[i]
            val (xj, yj) = pts[j]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    @Test
    fun `Nacht-Polygon - Sonne im Zentrum heißt ganz Tag, hinten ganz Nacht`() {
        val sunFront = GlobeGeometry.unitFromLatLon(0.0, 0.0)
        // Sonne im Blickzentrum: Kappe (subtrahiert) deckt ganze Scheibe -> Nacht-Fläche ~ 0
        val day = GlobeGeometry.nightShape(sunFront, GlobeGeometry.Camera(0.0, 0.0), 256)
        assertTrue("Zentrum Tag -> Kappe wird abgezogen", day.subtractFromDisc)
        assertTrue("Nacht-Fläche ~ 0 (Kappe ~ volle Scheibe): ${shoelaceArea(day.points)}",
            shoelaceArea(day.points) > 3.0)
        // Sonne genau hinten: ganze Scheibe Nacht
        val night = GlobeGeometry.nightShape(sunFront, GlobeGeometry.Camera(0.0, 180.0), 256)
        assertFalse("Zentrum Nacht -> Polygon ist die Nacht direkt", night.subtractFromDisc)
        assertTrue("Nacht-Fläche ~ volle Scheibe: ${shoelaceArea(night.points)}",
            shoelaceArea(night.points) > 3.0)
    }

    @Test
    fun `Nacht-Polygon - Sonne seitlich heißt halbe Scheibe`() {
        val sun = GlobeGeometry.unitFromLatLon(0.0, 90.0) // b = 0: Terminator durchs Zentrum
        val cam = GlobeGeometry.Camera(0.0, 0.0)
        val shape = GlobeGeometry.nightShape(sun, cam, 256)
        // Kappe (Tag) = halbe Scheibe
        assertTrue("Fläche der Kappe ~ pi/2: ${shoelaceArea(shape.points)}",
            kotlin.math.abs(shoelaceArea(shape.points) - Math.PI / 2) < 0.1)
    }

    @Test
    fun `Nacht-Polygon - Kappe enthält das Zentrum, nächtlicher Randpunkt liegt draußen`() {
        // Sonne bei 45° Ost: bei Kamera (0,0) ist das Zentrum Tag (b>0), die Kappe
        // ist die Tag-Fläche, die Nacht der äußere Randbogen bei θ=180°
        val sun = GlobeGeometry.unitFromLatLon(0.0, 45.0)
        val cam = GlobeGeometry.Camera(0.0, 0.0)
        val shape = GlobeGeometry.nightShape(sun, cam, 256)
        assertTrue("b>0 -> Kappe wird abgezogen", shape.subtractFromDisc)
        for ((x, y) in shape.points) {
            assertTrue("Punkt im Einheitskreis", x * x + y * y <= 1.0 + 1e-9)
        }
        assertTrue("Zentrum liegt in der Tag-Kappe", insidePolygon(shape.points, 0.0, 0.0))
        assertFalse("nächtlicher Limbus-Punkt (-1,0) liegt nicht in der Tag-Kappe",
            insidePolygon(shape.points, -0.999, 0.0))
        assertTrue("Kappezenter (0.5,0) Tag-Seite liegt in der Kappe",
            insidePolygon(shape.points, 0.5, 0.0))
    }
}
