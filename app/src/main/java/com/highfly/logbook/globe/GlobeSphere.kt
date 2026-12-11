package com.highfly.logbook.globe

import kotlin.math.cos
import kotlin.math.sin

/**
 * Geometrie der Preview-Kugel: eine einfache UV-Sphäre mit Radius 1.
 *
 * Konvention wie bei [com.highfly.logbook.CountryShapes.Country.unitRings]:
 * x = cos(lat)·cos(lon), y = cos(lat)·sin(lon), z = sin(lat) - die Polachse ist Z.
 * Die Textur wird equirektangular gemappt: u = lon/360, v = 0 oben (Nordpol),
 * weil [android.opengl.GLUtils.texImage2D] die Bitmap mit der obersten Zeile
 * bei v = 0 hochlädt.
 *
 * Bewusst ohne Android-/OpenGL-Abhängigkeiten, damit [GlobeSphereTest] das
 * Mesh direkt prüfen kann.
 */
object GlobeSphere {

    /** Fertiges Mesh: Positionen (x,y,z), Texturkoordinaten (u,v), Dreiecksindizes. */
    data class Mesh(
        val positions: FloatArray,
        val uvs: FloatArray,
        val indices: ShortArray
    ) {
        val vertexCount: Int get() = positions.size / 3
        val triangleCount: Int get() = indices.size / 3
    }

    /**
     * Verschiebt Einheitsvektoren aus geografischen Koordinaten (x = cos(lat)·cos(lon) …)
     * ins Mesh-System der Textur: Dort zeigt u = meshLon/360 auf den geografischen
     * Längengrad meshLon − 180 (equirektangular, u = 0 = −180°). Ein geografischer Punkt
     * landet also bei meshLon = geoLon + 180°, das entspricht einer Negation von x und y.
     * Ohne diese Verschiebung zeichnen die Flugrouten der Preview um 180° versetzt
     * (Pazifik statt Europa).
     */
    fun offsetLon180(units: DoubleArray): DoubleArray {
        val out = DoubleArray(units.size)
        for (i in 0 until units.size step 3) {
            out[i] = -units[i]
            out[i + 1] = -units[i + 1]
            out[i + 2] = units[i + 2]
        }
        return out
    }

    /** Mesh-Punkt eines Flughafens aus geografischem lat/lon (siehe [offsetLon180]). */
    fun airportUnit(latDeg: Double, lonDeg: Double): DoubleArray {
        val lat = Math.toRadians(latDeg)
        val lon = Math.toRadians(lonDeg + 180.0)
        val cosLat = cos(lat)
        return doubleArrayOf(cosLat * cos(lon), cosLat * sin(lon), sin(lat))
    }

    /**
     * Erzeugt die Sphäre. [lonSegments] × [latSegments] ist bewusst klein
     * (Default 64 × 32 ≈ 4.000 Dreiecke): Die Preview läuft gedrosselt auf
     * ~20 fps in einer kleinen Kachel, da reicht das völlig und die GPU langweilt sich.
     */
    fun sphereMesh(lonSegments: Int = 64, latSegments: Int = 32): Mesh {
        require(lonSegments >= 3) { "lonSegments zu klein" }
        require(latSegments >= 2) { "latSegments zu klein" }
        // Spalte lonSegments wiederholt den Naht-Vertex mit u = 1, damit die
        // Textur an der Datumslinie sauber schließt (Wrap ist CLAMP_TO_EDGE).
        val cols = lonSegments + 1
        val rows = latSegments + 1
        val positions = FloatArray(rows * cols * 3)
        val uvs = FloatArray(rows * cols * 2)
        var p = 0
        var t = 0
        for (i in 0..latSegments) {
            val latRad = Math.toRadians(-90.0 + 180.0 * i / latSegments)
            val cosLat = cos(latRad)
            val sinLat = sin(latRad)
            for (j in 0..lonSegments) {
                val lonRad = Math.toRadians(360.0 * j / lonSegments)
                positions[p++] = (cosLat * cos(lonRad)).toFloat()
                positions[p++] = (cosLat * sin(lonRad)).toFloat()
                positions[p++] = sinLat.toFloat()
                uvs[t++] = j.toFloat() / lonSegments
                uvs[t++] = 1f - i.toFloat() / latSegments
            }
        }
        val indices = ShortArray(latSegments * lonSegments * 6)
        var k = 0
        for (i in 0 until latSegments) {
            for (j in 0 until lonSegments) {
                val a = (i * cols + j).toShort()
                val b = (a + 1).toShort()
                val c = (a + cols).toShort()
                val d = (c + 1).toShort()
                indices[k++] = a
                indices[k++] = c
                indices[k++] = b
                indices[k++] = b
                indices[k++] = c
                indices[k++] = d
            }
        }
        return Mesh(positions, uvs, indices)
    }
}
