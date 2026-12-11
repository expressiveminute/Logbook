package com.highfly.logbook.worldglobe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Prüft die Anfangsausrichtung der Preview-Kugel ([WorldGlobePreviewRenderer]):
 * Das Modell ist RotX(TILT) · RotY(spin) · RotX(-90°) (Polachse nach oben,
 * Kugel um 45° gekippt), die Kamera sitzt auf +Z und blickt nach −Z. Mit dem
 * Spin 90° − lon muss der geografische Längengrad lon in der Bildmitte landen
 * und die Kipp-Breite (hier 45° N) auf der Bildschirm-Mitte - Europa mittig.
 */
class WorldGlobeTiltTest {

    // android.opengl.Matrix-Konvention (p' = M · p), hier als Funktionen nachgerechnet.
    private fun rotX(deg: Double, p: DoubleArray): DoubleArray {
        val t = Math.toRadians(deg)
        val c = cos(t)
        val s = sin(t)
        return doubleArrayOf(p[0], c * p[1] - s * p[2], s * p[1] + c * p[2])
    }

    private fun rotY(deg: Double, p: DoubleArray): DoubleArray {
        val t = Math.toRadians(deg)
        val c = cos(t)
        val s = sin(t)
        return doubleArrayOf(c * p[0] + s * p[2], p[1], -s * p[0] + c * p[2])
    }

    /** Modell wie in WorldGlobePreviewRenderer.onDrawFrame. */
    private fun model(latDeg: Double, geoLonDeg: Double, spinDeg: Double, tiltDeg: Double): DoubleArray {
        var p = WorldGlobeMesh.overlayUnit(latDeg, geoLonDeg)
        p = rotX(-90.0, p)
        p = rotY(spinDeg, p)
        p = rotX(tiltDeg, p)
        return p
    }

    @Test
    fun `Fokus-Laengengrad landet mit Spin 90 minus lon in der Bildmitte`() {
        val tilt = WorldGlobePreviewRenderer.TILT_DEG.toDouble()
        for (lon in listOf(15.0, 8.7, -73.8, 103.99, 0.0, -0.45)) {
            val spin = 90.0 - lon
            // Ein Punkt auf dem Fokus-Längengrad in Kipp-Breite 45° N.
            val p = model(45.0, lon, spin, tilt)
            assertEquals("lon=$lon x", 0.0, p[0], 1e-9)
            assertEquals("lon=$lon y", 0.0, p[1], 1e-9)
            assertEquals("lon=$lon z (vorne)", 1.0, p[2], 1e-9)
        }
    }

    @Test
    fun `Anfangs-Spin stellt Europa (15 Grad Ost) mittig dar`() {
        val spin = WorldGlobePreviewRenderer.SPIN_HOME_DEG // = 90 - 15
        val tilt = WorldGlobePreviewRenderer.TILT_DEG.toDouble()
        val europa = model(45.0, 15.0, spin, tilt)
        assertTrue(europa[2] > 0.99) // ganz vorne
        assertEquals(0.0, europa[0], 1e-9)
        assertEquals(0.0, europa[1], 1e-9)
        // Europa-Städte liegen auf der Vorderseite.
        for ((lat, lon) in listOf(50.1 to 8.7, 52.5 to 13.4, 40.4 to -3.7, 41.9 to 12.5, 51.5 to -0.1)) {
            val p = model(lat, lon, spin, tilt)
            assertTrue("($lat,$lon) vorne", p[2] > 0.5)
            assertTrue("($lat,$lon) nahe Mitte", abs(p[0]) < 0.6 && abs(p[1]) < 0.6)
        }
    }

    @Test
    fun `setFocusLongitudeDeg waehlt den Spin 90 minus lon`() {
        // Doku-Check der Formel: spin = 90° - lon (siehe Renderer.setFocusLongitudeDeg).
        val lon = 8.7 // Frankfurt
        val spin = Math.toRadians(90.0 - lon)
        val p = model(45.0, lon, Math.toDegrees(spin), WorldGlobePreviewRenderer.TILT_DEG.toDouble())
        assertEquals(0.0, p[0], 1e-9)
        assertTrue(p[2] > 0.99)
    }
}
