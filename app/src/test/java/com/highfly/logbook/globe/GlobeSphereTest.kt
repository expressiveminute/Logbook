package com.highfly.logbook.globe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Prüft das Mesh der Preview-Kugel ([GlobeSphere]): Punktzahl, Einheitskugel,
 * UV-Bereich, Naht und Indizes.
 */
class GlobeSphereTest {

    @Test
    fun `Mesh hat die erwartete Punkt- und Dreieckszahl`() {
        val mesh = GlobeSphere.sphereMesh(lonSegments = 64, latSegments = 32)
        assertEquals((64 + 1) * (32 + 1), mesh.vertexCount)
        assertEquals(64 * 32 * 2, mesh.triangleCount)
        assertEquals(mesh.vertexCount * 3, mesh.positions.size)
        assertEquals(mesh.vertexCount * 2, mesh.uvs.size)
        assertEquals(mesh.triangleCount * 3, mesh.indices.size)
    }

    @Test
    fun `alle Positionen liegen auf der Einheitskugel`() {
        val mesh = GlobeSphere.sphereMesh(24, 12)
        for (v in 0 until mesh.vertexCount) {
            val x = mesh.positions[v * 3]
            val y = mesh.positions[v * 3 + 1]
            val z = mesh.positions[v * 3 + 2]
            assertEquals(1.0, sqrt((x * x + y * y + z * z).toDouble()), 1e-5)
        }
    }

    @Test
    fun `Pole liegen bei z = plusminus 1`() {
        val mesh = GlobeSphere.sphereMesh(16, 8)
        val cols = 17
        // Erste Reihe: lat = -90 -> z = -1; letzte Reihe: lat = +90 -> z = +1.
        for (j in 0..16) {
            assertEquals(-1.0, mesh.positions[j * 3 + 2].toDouble(), 1e-6)
            assertEquals(1.0, mesh.positions[(8 * cols + j) * 3 + 2].toDouble(), 1e-6)
        }
    }

    @Test
    fun `UVs liegen in 0 bis 1 und die Naht ist geschlossen`() {
        val mesh = GlobeSphere.sphereMesh(32, 16)
        val cols = 33
        for (v in 0 until mesh.vertexCount) {
            val u = mesh.uvs[v * 2]
            val t = mesh.uvs[v * 2 + 1]
            assertTrue("u=$u", u in 0f..1f)
            assertTrue("v=$t", t in 0f..1f)
        }
        // Erste und letzte Spalte je Reihe: gleiche Position (sin/cos(2pi) weicht
        // um ~1e-16 ab, daher Delta), u = 0 bzw. 1.
        for (i in 0..16) {
            val first = i * cols
            val last = first + 32
            for (k in 0..2) {
                assertEquals(mesh.positions[first * 3 + k], mesh.positions[last * 3 + k], 1e-6f)
            }
            assertEquals(0f, mesh.uvs[first * 2], 0f)
            assertEquals(1f, mesh.uvs[last * 2], 0f)
        }
    }

    @Test
    fun `Indizes bleiben im gueltigen Bereich`() {
        val mesh = GlobeSphere.sphereMesh(64, 32)
        assertEquals(0, mesh.indices.size % 3)
        for (idx in mesh.indices) {
            assertTrue(idx >= 0 && idx < mesh.vertexCount)
        }
    }

    @Test
    fun `Nordpol oben in der Textur (v klein)`() {
        val mesh = GlobeSphere.sphereMesh(16, 8)
        // Letzte Positionsreihe ist der Nordpol; dort muss v = 0 sein
        // (GLUtils lädt die Bitmap mit der obersten Zeile bei v = 0).
        val cols = 17
        val lastRow = 8 * cols
        assertEquals(0f, mesh.uvs[lastRow * 2 + 1], 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `zu wenige Segmente werden abgelehnt`() {
        GlobeSphere.sphereMesh(lonSegments = 2, latSegments = 8)
    }

    @Test
    fun `Vertexzahl bleibt unter dem Short-Limit der Indizes`() {
        // Default-Mesh: Indizes als ShortArray gespeichert.
        val mesh = GlobeSphere.sphereMesh()
        assertTrue(mesh.vertexCount < Short.MAX_VALUE)
        assertTrue(abs(mesh.triangleCount) > 0)
    }

    @Test
    fun `offsetLon180 negiert x und y, z bleibt`() {
        val units = doubleArrayOf(0.5, -0.3, 0.8, 1.0, 2.0, 3.0)
        val out = GlobeSphere.offsetLon180(units)
        assertEquals(6, out.size)
        assertEquals(-0.5, out[0], 1e-12)
        assertEquals(0.3, out[1], 1e-12)
        assertEquals(0.8, out[2], 1e-12)
        assertEquals(-1.0, out[3], 1e-12)
        assertEquals(-2.0, out[4], 1e-12)
        assertEquals(3.0, out[5], 1e-12)
    }

    @Test
    fun `airportUnit liegt auf der Einheitskugel und um 180 Grad versetzt`() {
        // Gleicher geografischer Ort, einmal direkt, einmal über offsetLon180:
        // x/y negiert, z gleich - das ist genau die Textur-Verschiebung (u = lon/360).
        val lat = 50.1
        val lon = 8.7
        val la = Math.toRadians(lat)
        val lo = Math.toRadians(lon)
        val direct = doubleArrayOf(cos(la) * cos(lo), cos(la) * sin(lo), sin(la))
        val viaOffset = GlobeSphere.offsetLon180(direct)
        val unit = GlobeSphere.airportUnit(lat, lon)
        assertEquals(viaOffset[0], unit[0], 1e-12)
        assertEquals(viaOffset[1], unit[1], 1e-12)
        assertEquals(viaOffset[2], unit[2], 1e-12)
        assertEquals(1.0, sqrt(unit[0] * unit[0] + unit[1] * unit[1] + unit[2] * unit[2]), 1e-12)
    }
}
