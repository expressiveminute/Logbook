package com.highfly.logbook.worldglobe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Tests für das Mesh der Preview-Kugel ([WorldGlobeMesh]) und die
 * Textur-Ausrichtung: Overlay-Geometrie (Routen, Flughäfen) muss
 * deckungsgleich auf der equirektangularen Textur liegen.
 */
class WorldGlobeMeshTest {

    @Test
    fun `sphere hat die erwartete Zellzahl und einen Naht-Vertex mit u=1`() {
        val mesh = WorldGlobeMesh.sphere(lonSteps = 72, latSteps = 36)
        assertEquals((72 + 1) * (36 + 1), mesh.vertexCount)
        assertEquals(72 * 36 * 6, mesh.indexCount)
        // Indizes bleiben im gültigen Bereich.
        for (idx in mesh.indices) {
            assertTrue(idx >= 0 && idx < mesh.vertexCount)
        }
        // Zeile 0 = Südpol (lat −90): v = 1 (unten in der Bitmap), z = −1.
        // Letzte Zeile = Nordpol: v = 0 (oben in der Bitmap), z = +1.
        val cols = 72 + 1
        for (col in 0..72) {
            assertEquals(1f, mesh.uvs[col * 2 + 1], 1e-6f)
            assertEquals(-1f, mesh.positions[col * 3 + 2], 1e-6f)
            val topRow = 36 * cols + col
            assertEquals(0f, mesh.uvs[topRow * 2 + 1], 1e-6f)
            assertEquals(1f, mesh.positions[topRow * 3 + 2], 1e-6f)
        }
        // Naht: letzte Spalte u = 1, erste u = 0.
        assertEquals(0f, mesh.uvs[0], 1e-6f)
        assertEquals(1f, mesh.uvs[72 * 2], 1e-6f)
    }

    @Test
    fun `sphere lehnt zu kleine Zellen ab`() {
        try {
            WorldGlobeMesh.sphere(lonSteps = 2, latSteps = 36)
            assertTrue("require erwartet", false)
        } catch (e: IllegalArgumentException) {
            // erwartet
        }
    }

    @Test
    fun `overlayUnit liegt um 180 Grad versetzt zur geografischen Einheit`() {
        val (lat, lon) = 48.1 to 11.6 // München
        val geo = GlobeGeometry.unitFromLatLon(lat, lon)
        val overlay = WorldGlobeMesh.overlayUnit(lat, lon)
        // Drehung um 180° um die Polachse: x und y negiert, z gleich.
        assertEquals(-geo[0], overlay[0], 1e-12)
        assertEquals(-geo[1], overlay[1], 1e-12)
        assertEquals(geo[2], overlay[2], 1e-12)
        // Und entspricht unitFromLatLon(lat, lon + 180).
        val shifted = GlobeGeometry.unitFromLatLon(lat, lon + 180.0)
        assertEquals(shifted[0], overlay[0], 1e-12)
        assertEquals(shifted[1], overlay[1], 1e-12)
        assertEquals(shifted[2], overlay[2], 1e-12)
    }

    @Test
    fun `Mesh-Punkt mit u-Koordinate landet auf dem richtigen geografischen Laengengrad`() {
        // Mesh-Spalte col hat u = col/lonSteps und Drehwinkel theta = u*360;
        // der geografische Längengrad des Textur-Pixels u ist u*360 - 180.
        val lonSteps = 72
        val col = 54 // u = 0.75 -> theta = 270° -> geoLon = 90°
        val mesh = WorldGlobeMesh.sphere(lonSteps = lonSteps, latSteps = 36)
        val cols = lonSteps + 1
        val row = 18 // lat = 0
        val px = mesh.positions[(row * cols + col) * 3]
        val py = mesh.positions[(row * cols + col) * 3 + 1]
        var theta = Math.toDegrees(kotlin.math.atan2(py.toDouble(), px.toDouble()))
        if (theta < 0) theta += 360.0
        assertEquals(270.0, theta, 1e-4)
        var geoLon = theta - 180.0
        if (geoLon < -180.0) geoLon += 360.0
        assertEquals(90.0, geoLon, 1e-4)
        // Textur-u des Pixels: u = col/lonSteps -> u*360-180 = 90. Stimmig.
        assertEquals(90.0, mesh.uvs[(row * cols + col) * 2] * 360.0 - 180.0, 1e-4)
        // Polachse z bei lat 0 = 0.
        assertEquals(0f, mesh.positions[(row * cols + col) * 3 + 2], 1e-6f)
    }
}
