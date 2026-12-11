package com.highfly.logbook.worldglobe

import com.highfly.logbook.CountryShapes
import com.highfly.logbook.LogbookEntry
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

/**
 * Repro: Detail-Kugel zeigt "alles voller Striche" - hier wird die Segment-
 * Erzeugung (Clip + Dezimierung + Grenz-/Routensegmente) mit echten
 * Asset-Daten nachgebaut und nach Segmenten gesucht, die laenger als der
 * Kugeldurchmesser sind (solche ziehen Striche quer ueber den Bildschirm).
 */
class FrameReproTest {

    private val countries by lazy {
        CountryShapes.parse(File("src/main/assets/country_shapes.bin").readBytes())
    }

    private fun maxSegmentLen(segs: FloatArray): Float {
        var max = 0f
        for (i in 0 until segs.size step 4) {
            val dx = segs[i + 2] - segs[i]
            val dy = segs[i + 3] - segs[i + 1]
            val l = sqrt(dx * dx + dy * dy)
            if (l > max) max = l
        }
        return max
    }

    @Test
    fun `Grenzsegmente aus dem echten Asset bleiben innerhalb des Kugeldurchmessers`() {
        val w = 1080f
        val h = 1920f
        val zoom = 1f
        val cam = GlobeGeometry.Camera(45.0, 15.0)
        val r = kotlin.math.min(w, h) * 0.46f * zoom
        val cx = w / 2f
        val cy = h / 2f
        val minStepUnit = (2f / r).toDouble()
        val limbStep = (2.5f / r).coerceIn(0.01f, 0.15f).toDouble()
        val clipper = GlobeGeometry.DiscClipper()
        val segs = ArrayList<Float>()
        var rings = 0
        for (country in countries) {
            for (ri in country.unitRings.indices) {
                val mask = if (ri < country.sharedMasks.size) country.sharedMasks[ri] else null
                if (!clipper.clip(country.unitRings[ri], cam, limbStep, mask, minStepUnit)) continue
                rings++
                val out = clipper.out
                var prevBorder = false
                var px0 = 0f
                var py0 = 0f
                for (k in 0 until out.count) {
                    val px = cx + out.x(k) * r
                    val py = cy - out.y(k) * r
                    val isBorder = out.kind(k) != GlobeGeometry.KIND_LIMB
                    if (isBorder && prevBorder) {
                        segs.add(px0); segs.add(py0); segs.add(px); segs.add(py)
                    }
                    prevBorder = isBorder
                    px0 = px
                    py0 = py
                }
            }
        }
        val arr = segs.toFloatArray()
        val max = maxSegmentLen(arr)
        println("Ringe geclippt: $rings, Segmente: ${arr.size / 4}, max Segmentlaenge: $max (Durchmesser ${2 * r})")
        assertTrue("max Segment $max > Durchmesser ${2 * r}", max <= 2.05f * r)
    }

    @Test
    fun `Routensegmente bleiben innerhalb des Kugeldurchmessers`() {
        val locations = mapOf(
            "FRA" to Coord(50.0333, 8.5706),
            "JFK" to Coord(40.6413, -73.7781),
            "LHR" to Coord(51.47, -0.4543),
            "SIN" to Coord(1.3644, 103.9915),
            "SYD" to Coord(-33.9, 151.2),
            "NRT" to Coord(35.77, 140.39)
        )
        val entries = listOf(
            LogbookEntry(date = java.time.LocalDate.of(2026, 1, 1), fromAirport = "FRA", toAirport = "JFK"),
            LogbookEntry(date = java.time.LocalDate.of(2026, 2, 1), fromAirport = "FRA", toAirport = "SIN"),
            LogbookEntry(date = java.time.LocalDate.of(2026, 3, 1), fromAirport = "LHR", toAirport = "JFK"),
            LogbookEntry(date = java.time.LocalDate.of(2026, 4, 1), fromAirport = "SIN", toAirport = "SYD"),
            LogbookEntry(date = java.time.LocalDate.of(2026, 5, 1), fromAirport = "FRA", toAirport = "NRT")
        )
        val scene = RouteBuilder.build(entries) { locations[it] }
        val w = 1080f
        val h = 1920f
        val cam = GlobeGeometry.Camera(45.0, 15.0)
        val r = kotlin.math.min(w, h) * 0.46f
        val cx = w / 2f
        val cy = h / 2f
        val minRouteStep2 = ((2f / r) * (2f / r)).toDouble()
        val segs = ArrayList<Float>()
        for (arc in scene.arcs) {
            if (cam.depth(arc.mid, 0) < -arc.sinHalf) continue
            val pts = arc.points
            val n = pts.size / 3
            var pen = false
            var lx = 0f
            var ly = 0f
            for (i in 0 until n) {
                // Camera erwartet den flachen Element-Index (i·3), nicht den Punktindex.
                val d = cam.depth(pts, i * 3)
                if (d < -0.02f) { pen = false; continue }
                val len = RouteBuilder.pointLength(pts, i)
                val t = (d / 0.6f).coerceIn(0f, 1f)
                val taper = t * (2f - t)
                val eff = 1f + (len - 1f) * taper
                val px = cx + cam.sx(pts, i * 3) * r * eff
                val py = cy - cam.sy(pts, i * 3) * r * eff
                if (!pen) { pen = true; lx = px; ly = py } else {
                    val dx = px - lx
                    val dy = py - ly
                    if (dx * dx + dy * dy >= minRouteStep2 || i == n - 1) {
                        segs.add(lx); segs.add(ly); segs.add(px); segs.add(py)
                        lx = px; ly = py
                    }
                }
            }
        }
        val arr = segs.toFloatArray()
        val max = maxSegmentLen(arr)
        println("Routen-Segmente: ${arr.size / 4}, max Laenge: $max (Durchmesser ${2 * r})")
        // Regression: Punktindex statt Elementindex (i statt i·3) ergab wilde
        // Sehnen quer ueber die Kugel (bis ~Durchmesser). Echte Boegen bleiben
        // wenige Grad pro Segment - hier max. 25 % des Durchmessers.
        assertTrue("max Routensegment $max > 0.25·Durchmesser ${2 * r}", max <= 0.5f * r)
    }
}
