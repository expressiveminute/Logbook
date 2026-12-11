package com.highfly.logbook.globe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Prüft die Kippung der Preview-Kugel ([GlobeRenderer.TILT_DEG]): Das Modell
 * ist RotX(Tilt) · RotY(Spin) · RotX(-90°) (Polachse nach oben), die Kamera
 * schaut von +Z. Mit dem Anfangs-Spin (75°, geografischer Längengrad 15° in der
 * Mitte - die Textur liegt um 180° versetzt, u = Mesh-Lon/360) muss Europa auf
 * der Vorderseite landen und die Bildmitte auf der Kipp-Breite liegen.
 */
class GlobeRendererTiltTest {

    // android.opengl.Matrix-Konvention (rechtshändig, p' = M · p).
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

    /** Mesh-Punkt wie in [GlobeSphere]: x = cos(lat)cos(lon), y = cos(lat)sin(lon), z = sin(lat). */
    private fun mesh(latDeg: Double, geoLonDeg: Double): DoubleArray {
        val lat = Math.toRadians(latDeg)
        val lon = Math.toRadians(geoLonDeg + 180.0) // Textur-U versetzt um 180°
        return doubleArrayOf(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
    }

    /** Modell wie in GlobeRenderer.onDrawFrame: RotX(Tilt) · RotY(Spin) · RotX(-90). */
    private fun model(latDeg: Double, geoLonDeg: Double, spinDeg: Double, tiltDeg: Double): DoubleArray {
        var p = rotX(-90.0, mesh(latDeg, geoLonDeg))
        p = rotY(spinDeg, p)
        p = rotX(tiltDeg, p)
        return p
    }

    @Test
    fun `Europa liegt bei der Preview-Kippung auf der Vorderseite`() {
        val spin = 75.0 // INITIAL_ROTATION_RAD: geografischer Längengrad 15° mittig
        val tilt = GlobeRenderer.TILT_DEG.toDouble()
        val europa = listOf(
            "Frankfurt" to (50.1 to 8.7),
            "Berlin" to (52.5 to 13.4),
            "Madrid" to (40.4 to -3.7),
            "Rom" to (41.9 to 12.5),
            "Warschau" to (52.2 to 21.0),
            "London" to (51.5 to -0.1),
            "Oslo" to (59.9 to 10.7),
            "Athen" to (37.9 to 23.7)
        )
        for ((name, coords) in europa) {
            val m = model(coords.first, coords.second, spin, tilt)
            assertTrue("$name muss vorn liegen (z=${m[2]}): $m", m[2] > 0.0)
        }
    }

    @Test
    fun `Flughafen-Punkt mit Textur-Offset landet bei Fokus-Drehung vorn mittig`() {
        // setFocusLongitudeDeg(FRA): spin = 90° - 8.7°; der Mesh-Punkt des Flughafns
        // (geografischer Lon um 180° versetzt, siehe GlobeSphere.airportUnit) muss
        // dann vorn in der Bildmitte landen - ohne den Offset läge er am Gegenrand.
        val spin = 90.0 - 8.7
        val m = model(50.1, 8.7, spin, GlobeRenderer.TILT_DEG.toDouble())
        assertEquals(0.0, m[0], 0.02)
        assertTrue("FRA muss vorn liegen (z=${m[2]})", m[2] > 0.9)
    }

    @Test
    fun `Bildmitte liegt auf der Kipp-Breite in Europa`() {
        val spin = 75.0
        val tilt = GlobeRenderer.TILT_DEG.toDouble()
        // Geografischer Punkt (TILT_DEG, 15° O) muss nach (0, 0, ~1) - Bildmitte vorn - zeigen.
        val m = model(tilt, 15.0, spin, tilt)
        assertEquals(0.0, m[0], 0.02)
        assertEquals(0.0, m[1], 0.02)
        assertEquals(1.0, m[2], 0.02)
        // Ohne Kippung läge der Äquator mittig - Europa wäre oben am Rand.
        assertTrue(tilt > 30.0)
    }
}
