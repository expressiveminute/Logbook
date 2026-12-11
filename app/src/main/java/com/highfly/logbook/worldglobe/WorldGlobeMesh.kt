package com.highfly.logbook.worldglobe

import kotlin.math.cos
import kotlin.math.sin

/**
 * Mesh der Preview-Kugel: einfache Kugel aus Längen-/Breitenringen.
 * Reine Daten, ohne Android/OpenGL - der Renderer lädt sie 1:1 in GL-Puffer.
 *
 * Textur-Konvention (equirektangular, u = 0 bei Längengrad −180°, v = 1 am
 * Nordpol, weil die Bitmap oben zuerst hochgeladen wird): Ein geografischer
 * Punkt (lat, lon) liegt im Mesh bei der Drehwinkel-Position θ = lon + 180°,
 * also x = cos(lat)·cos(θ), y = cos(lat)·sin(θ), z = sin(lat) und
 * u = θ/360, v = 1 − (lat + 90)/180.
 */
object WorldGlobeMesh {

    /** Fertiges Mesh: Positionen (xyz), Texturkoordinaten (uv), Dreiecksindizes. */
    class Mesh(
        val positions: FloatArray,
        val uvs: FloatArray,
        val indices: ShortArray
    ) {
        val vertexCount: Int get() = positions.size / 3
        val indexCount: Int get() = indices.size
    }

    /**
     * Erzeugt die Kugel mit [lonSteps] × [latSteps] Zellen. Bewusst klein
     * (Default 72 × 36 ≈ 5.200 Dreiecke): Die Preview dreht gedrosselt in
     * einer kleinen Kachel, da reicht das völlig.
     */
    fun sphere(lonSteps: Int = 72, latSteps: Int = 36): Mesh {
        require(lonSteps >= 3) { "lonSteps zu klein" }
        require(latSteps >= 2) { "latSteps zu klein" }
        // Eine Spalte mehr: der Naht-Vertex wird mit u = 1 wiederholt, damit
        // die Textur an der Datumslinie sauber schließt (Wrap = CLAMP_TO_EDGE).
        val cols = lonSteps + 1
        val rows = latSteps + 1
        val positions = FloatArray(rows * cols * 3)
        val uvs = FloatArray(rows * cols * 2)
        var p = 0
        var t = 0
        for (row in 0..latSteps) {
            val lat = -90.0 + 180.0 * row / latSteps
            val phi = Math.toRadians(lat)
            val c = cos(phi)
            val s = sin(phi)
            for (col in 0..lonSteps) {
                val theta = Math.toRadians(360.0 * col / lonSteps)
                positions[p++] = (c * cos(theta)).toFloat()
                positions[p++] = (c * sin(theta)).toFloat()
                positions[p++] = s.toFloat()
                uvs[t++] = col.toFloat() / lonSteps
                uvs[t++] = 1f - row.toFloat() / latSteps
            }
        }
        val indices = ShortArray(latSteps * lonSteps * 6)
        var k = 0
        for (row in 0 until latSteps) {
            for (col in 0 until lonSteps) {
                val a = (row * cols + col).toShort()
                val b = (a + 1).toShort()
                val c = (a + cols.toShort()).toShort()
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

    /**
     * Punkt eines geografischen Ortes im Mesh-Koordinatensystem (siehe
     * Klassenkommentar): gegenüber [GlobeGeometry.unitFromLatLon] sind x und y
     * negiert (Drehung um 180° um die Polachse), damit Overlay-Geometrie
     * (Routen, Flughafenpunkte) deckungsgleich auf der Textur liegt.
     */
    fun overlayUnit(latDeg: Double, lonDeg: Double): DoubleArray {
        val phi = Math.toRadians(latDeg)
        val theta = Math.toRadians(lonDeg + 180.0)
        val c = cos(phi)
        return doubleArrayOf(c * cos(theta), c * sin(theta), sin(phi))
    }
}
