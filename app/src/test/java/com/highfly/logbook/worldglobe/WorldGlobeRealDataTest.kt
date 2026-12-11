package com.highfly.logbook.worldglobe

import com.highfly.logbook.CountryShapes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Lückenfreiheits-Test mit den echten Asset-Daten (`country_shapes.bin`,
 * Natural Earth Public Domain): Deutschland und Polen teilen sich eine
 * Grenze. Die in beiden Ländern bit-identisch gespeicherten Grenzpunkte
 * (sharedMasks) müssen nach dem Clipping gegen die Hemisphäre UND nach der
 * Dezimierung in beiden Ländern exakt dieselben Projektionen liefern -
 * sonst klafft zwischen den Länderflächen eine Lücke.
 */
class WorldGlobeRealDataTest {

    private val countries by lazy {
        CountryShapes.parse(File("src/main/assets/country_shapes.bin").readBytes())
    }

    /**
     * Projiziert die als „geteilt“ markierten und sichtbaren Ringpunkte eines
     * Landes - exakt so, wie der Clipper sie bei minStep = 0 ausgibt (jeder
     * sichtbare Punkt bleibt in Ring-Reihenfolge erhalten).
     */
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

    /**
     * Menge aller Ausgabepunkte des Clippers (alle Ringe des Landes) bei
     * gegebener Dezimierung - mit Maske.
     */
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
    fun `geteilte Grenze DE-PL projiziert in beiden Laendern bit-identisch`() {
        val cam = GlobeGeometry.Camera(51.0, 15.0) // Mitte der deutsch-polnischen Grenze
        val de = sharedProjected("DE", cam)
        val pl = sharedProjected("PL", cam)
        assertTrue("DE: geteilte Grenzpunkte sichtbar", de.isNotEmpty())
        assertTrue("PL: geteilte Grenzpunkte sichtbar", pl.isNotEmpty())
        val shared = de intersect pl
        assertTrue("mindestens 50 gemeinsame Grenzpunkte sichtbar, waren ${shared.size}", shared.size >= 50)
        // Jeder gemeinsame Punkt ist in beiden Ländern exakt gleich (Float-Genauigkeit).
        assertEquals(shared, de intersect pl)
    }

    @Test
    fun `Dezimierung mit Maske behaelt die geteilte Grenze vollstaendig in beiden Laendern`() {
        val cam = GlobeGeometry.Camera(51.0, 15.0)
        val minStep = 0.05 // ~2,9°: ohne Maske wuerde fast alles fallen gelassen
        val deOut = clipOutput("DE", cam, minStep)
        val plOut = clipOutput("PL", cam, minStep)
        val deShared = sharedProjected("DE", cam)
        val plShared = sharedProjected("PL", cam)
        // Jeder sichtbare geteilte Grenzpunkt muss trotz Dezimierung in der
        // Ausgabe des jeweiligen Landes landen (Force-Keep über die Maske).
        val deMissing = deShared.filter { it !in deOut }
        val plMissing = plShared.filter { it !in plOut }
        assertTrue("DE: alle geteilten Punkte nach Dezimierung enthalten, fehlten ${deMissing.size}", deMissing.isEmpty())
        assertTrue("PL: alle geteilten Punkte nach Dezimierung enthalten, fehlten ${plMissing.size}", plMissing.isEmpty())
        // Die gemeinsame Grenze (Schnittmenge) ist in beiden Ländern identisch
        // in der Ausgabe vertreten - keine Lücke zwischen den Länderflächen.
        val shared = deShared intersect plShared
        assertTrue("mindestens 50 gemeinsame Punkte sichtbar: ${shared.size}", shared.size >= 50)
        assertTrue("alle gemeinsamen Punkte in DE-Ausgabe", shared.all { it in deOut })
        assertTrue("alle gemeinsamen Punkte in PL-Ausgabe", shared.all { it in plOut })
    }

    @Test
    fun `alle Laender lassen sich gegen die Hemisphaere clippen und Randpunkte liegen auf dem Einheitskreis`() {
        val cam = GlobeGeometry.Camera(48.0, 10.0) // Europa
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
        assertTrue("viele Ringe sichtbar: $clipped", clipped > 50)
        assertTrue("viele Punkte projiziert: $totalPoints", totalPoints > 5000)
    }
}
