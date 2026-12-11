package com.highfly.logbook.worldglobe

import com.highfly.logbook.CountryShapes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * derselbe Lückenfreiheits-Test wie [WorldGlobeRealDataTest], aber mit der
 * groben 110m-Variante (`country_shapes_110m.bin`), die die interaktive
 * Weltkugel nutzt: ~10k Punkte statt ~260k. Die sharedMasks müssen auch hier
 * dafür sorgen, dass DE/PL an der gemeinsamen Grenze bit-identisch projizieren.
 */
class WorldGlobeRealData110mTest {

    private val countries by lazy {
        CountryShapes.parse(File("src/main/assets/country_shapes_110m.bin").readBytes())
    }

    private fun sharedProjected(iso2: String, cam: GlobeGeometry.Camera): Set<Pair<Float, Float>> {
        val country = countries.single { it.iso2 == iso2 }
        val result = mutableSetOf<Pair<Float, Float>>()
        for (ri in country.unitRings.indices) {
            val mask = if (ri < country.sharedMasks.size) country.sharedMasks[ri] else null ?: continue
            val ring = country.unitRings[ri]
            val n = ring.size / 3
            for (i in 0 until n) {
                if (!mask[i]) continue
                if (cam.depth(ring, i * 3) < 0.0) continue
                result.add(cam.sx(ring, i * 3).toFloat() to cam.sy(ring, i * 3).toFloat())
            }
        }
        return result
    }

    private fun clipOutput(iso2: String, cam: GlobeGeometry.Camera, minStep: Double): Set<Pair<Float, Float>> {
        val country = countries.single { it.iso2 == iso2 }
        val clipper = GlobeGeometry.DiscClipper()
        val out = mutableSetOf<Pair<Float, Float>>()
        for (ri in country.unitRings.indices) {
            val mask = if (ri < country.sharedMasks.size) country.sharedMasks[ri] else null
            if (!clipper.clip(country.unitRings[ri], cam, maxStepRad = 0.02, keepMask = mask, minStep = minStep)) continue
            for (k in 0 until clipper.out.count) {
                out.add(clipper.out.x(k) to clipper.out.y(k))
            }
        }
        return out
    }

    @Test
    fun `110m Asset ist deutlich kleiner und DE-PL teilen sich Grenzpunkte`() {
        var totalPoints = 0
        for (c in countries) for (r in c.unitRings) totalPoints += r.size / 3
        println("110m Punkte gesamt: $totalPoints, Laender: ${countries.size}")
        assertTrue("110m deutlich weniger Punkte als 10m (~260k): $totalPoints", totalPoints in 5_000..30_000)
        val cam = GlobeGeometry.Camera(51.0, 15.0)
        val shared = sharedProjected("DE", cam) intersect sharedProjected("PL", cam)
        assertTrue("gemeinsame DE/PL-Grenzpunkte sichtbar: ${shared.size}", shared.size >= 5)
    }

    @Test
    fun `110m Dezimierung mit Maske behaelt die geteilte Grenze in beiden Laendern`() {
        val cam = GlobeGeometry.Camera(51.0, 15.0)
        val minStep = 0.05 // grob: ohne Maske wuerde fast alles fallen gelassen
        val deOut = clipOutput("DE", cam, minStep)
        val plOut = clipOutput("PL", cam, minStep)
        val shared = sharedProjected("DE", cam) intersect sharedProjected("PL", cam)
        assertTrue("gemeinsame Punkte sichtbar: ${shared.size}", shared.size >= 5)
        assertTrue("alle gemeinsamen Punkte in DE-Ausgabe", shared.all { it in deOut })
        assertTrue("alle gemeinsamen Punkte in PL-Ausgabe", shared.all { it in plOut })
        assertEquals(shared, sharedProjected("DE", cam) intersect sharedProjected("PL", cam))
    }

    @Test
    fun `110m alle Ringe clippen gegen die Hemisphaere Randpunkte auf dem Einheitskreis`() {
        val cam = GlobeGeometry.Camera(48.0, 10.0)
        val clipper = GlobeGeometry.DiscClipper()
        var clipped = 0
        var totalPoints = 0
        for (country in countries) {
            for (ri in country.unitRings.indices) {
                if (clipper.clip(country.unitRings[ri], cam, 0.05, minStep = 0.002)) {
                    clipped++
                    totalPoints += clipper.out.count
                    for (k in 0 until clipper.out.count) {
                        if (clipper.out.kind(k) != GlobeGeometry.KIND_INTERIOR) {
                            val x = clipper.out.x(k)
                            val y = clipper.out.y(k)
                            assertEquals(1.0, kotlin.math.sqrt((x * x + y * y).toDouble()), 1e-3)
                        }
                    }
                }
            }
        }
        assertTrue("viele Ringe sichtbar: $clipped", clipped > 20)
        assertTrue("genug Punkte projiziert: $totalPoints", totalPoints > 1000)
    }
}
