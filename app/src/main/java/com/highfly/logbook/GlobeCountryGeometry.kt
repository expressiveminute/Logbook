package com.highfly.logbook

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Reine Geometrie für die WorldWind-Detailkugel (ohne Android, ohne WorldWind,
 * getestet in `GlobeCountryGeometryTest`): wandelt die Ringe aus
 * `country_shapes.bin` (FloatArray, abwechselnd lon/lat in Grad, offene
 * Polylinien) in Kugel-geeignete Punktlisten um.
 *
 * Die Logik ist 1:1 portiert aus den früheren GeoJSON-Generatoren
 * (`tools/build_country_borders_geojson.py` / `tools/build_country_land_geojson.py`,
 * inzwischen entfernt): Land und Grenzen werden aus DERSELBEN Binärdatei
 * gelesen, deshalb liegen Landkante und Grenzlinie deckungsgleich aufeinander
 * (keine Lücken an gemeinsamen Grenzen). Gegenüber dem früheren GeoJSON entfällt
 * das DP-Simplify - `country_shapes.bin` ist bereits mit derselben Toleranz
 * (0.004°) vereinfacht und auf das 1/1440°-Raster quantisiert.
 */
object GlobeCountryGeometry {

    private const val KM_PER_DEG = 111.32

    /** Segmente länger als das werden unterteilt (WWK zeichnet Pfade sonst als Sehnen). */
    const val MAX_SEGMENT_KM = 100.0

    /** Ring (FloatArray lon/lat) als Punktliste. */
    fun ringPoints(ring: FloatArray): List<Pair<Double, Double>> {
        val n = ring.size / 2
        val out = ArrayList<Pair<Double, Double>>(n)
        for (i in 0 until n) {
            out.add(ring[i * 2].toDouble() to ring[i * 2 + 1].toDouble())
        }
        return out
    }

    fun wrapLon(lon: Double): Double {
        var l = lon
        while (l > 180.0) l -= 360.0
        while (l < -180.0) l += 360.0
        return l
    }

    /** Längengrade stetig machen (Datumslinie entrollen). */
    fun unwrapRing(ring: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        if (ring.isEmpty()) return ring
        val out = ArrayList<Pair<Double, Double>>(ring.size)
        out.add(ring[0])
        var prev = ring[0].first
        var shift = 0.0
        for (i in 1 until ring.size) {
            var lon = ring[i].first + shift
            val lat = ring[i].second
            while (lon - prev > 180.0) {
                lon -= 360.0
                shift -= 360.0
            }
            while (lon - prev < -180.0) {
                lon += 360.0
                shift += 360.0
            }
            prev = lon
            out.add(lon to lat)
        }
        return out
    }

    /**
     * Entrollten Ring an der Datumslinie in Abschnitte teilen, die ganz in
     * [-180, 180] liegen (Schnittpunkte an ±180 einfügen). Ergebnis: offene
     * Polylinien für die Grenzlinien.
     */
    fun splitAtAntimeridian(ringIn: List<Pair<Double, Double>>): List<List<Pair<Double, Double>>> {
        val ring = unwrapRing(ringIn)
        if (ring.size < 2) return emptyList()
        val out = ArrayList<List<Pair<Double, Double>>>()
        var cur = mutableListOf(ring[0])
        for (i in 1 until ring.size) {
            var l2 = ring[i].first
            val a2 = ring[i].second
            val (l1, a1) = cur[cur.size - 1]
            while (l2 - l1 > 180.0) l2 -= 360.0
            while (l2 - l1 < -180.0) l2 += 360.0
            if (l2 >= -180.0 && l2 <= 180.0) {
                cur.add(l2 to a2)
            } else {
                val b = if (l2 > 180.0) 180.0 else -180.0
                val t = (b - l1) / (l2 - l1)
                val lat = a1 + t * (a2 - a1)
                if (cur.size >= 2) out.add(cur)
                val shifted = l2 - (if (b > 0) 360.0 else -360.0)
                cur = mutableListOf(-b to lat, shifted to a2)
            }
        }
        if (cur.size >= 2) out.add(cur)
        return out
    }

    /**
     * Entrollten Ring an der Datumslinie in Stücke teilen (Schnittpunkte an
     * ±180 einfügen), erstes+letztes Stück verschmelzen (der Ring ist
     * geschlossen) und jedes Stück entlang des Meridians zu einem Ring
     * schließen. Ringe ohne Datumslinien-Kreuzung bleiben ein Stück.
     */
    fun splitRingClosed(ringIn: List<Pair<Double, Double>>): List<List<Pair<Double, Double>>> {
        val unw = unwrapRing(ringIn)
        if (unw.isEmpty()) return emptyList()
        val seq = ArrayList<Pair<Double, Double>>(unw.size + 2)
        seq.add(wrapLon(unw[0].first) to unw[0].second)
        for (i in 1 until unw.size) {
            val (l1, a1) = unw[i - 1]
            val (l2raw, a2) = unw[i]
            var l2 = l2raw
            if (abs(l2 - l1) <= 180.0) {
                seq.add(wrapLon(l2) to a2)
            } else {
                val b = if (l2 > l1) 180.0 else -180.0
                val t = (b - l1) / (l2 - l1)
                val lat = a1 + t * (a2 - a1)
                seq.add(b to lat)
                seq.add(-b to lat)
                seq.add(wrapLon(l2) to a2)
            }
        }
        val pieces = ArrayList<MutableList<Pair<Double, Double>>>()
        var cur = mutableListOf(seq[0])
        for (i in 1 until seq.size) {
            val p = seq[i]
            if (abs(p.first - cur[cur.size - 1].first) > 180.0) {
                pieces.add(cur)
                cur = mutableListOf(p)
            } else {
                cur.add(p)
            }
        }
        pieces.add(cur)
        // Ring geschlossen (seq[-1] == seq[0]): letztes und erstes Stück
        // gehören zusammen - verschmelzen, damit beide Enden an der Grenze liegen.
        if (pieces.size > 1 && pieces[0].first() == pieces[pieces.size - 1].last()) {
            val merged = pieces[pieces.size - 1] + pieces[0].drop(1)
            pieces.removeAt(pieces.size - 1)
            pieces[0] = merged.toMutableList()
        }
        val rings = ArrayList<List<Pair<Double, Double>>>()
        for (piece in pieces) {
            var p = piece.toMutableList()
            var b: Double? = null
            if (abs(p.first().first) == 180.0) b = p.first().first
            else if (abs(p.last().first) == 180.0) b = p.last().first
            if (b != null) {
                // Grenzpunkte auf eine Seite normalisieren und beide Enden auf den
                // Meridian ziehen, dann entlang des Meridians schließen.
                p = p.map { (lon, lat) -> (if (abs(lon) == 180.0) b else lon) to lat }.toMutableList()
                if (p.first().first != b) p.add(0, b to p.first().second)
                if (p.last().first != b) p.add(b to p.last().second)
            }
            p.add(p.first()) // Ring schließen
            rings.add(p)
        }
        return rings
    }

    /** Unterteilt Segmente länger als [maxKm] (in lon/lat interpoliert). */
    fun capSegments(seg: List<Pair<Double, Double>>, maxKm: Double = MAX_SEGMENT_KM): List<Pair<Double, Double>> {
        if (seg.size < 2) return seg
        val out = ArrayList<Pair<Double, Double>>(seg.size + 8)
        out.add(seg[0])
        for (i in 1 until seg.size) {
            val (lon1, lat1) = seg[i - 1]
            val (lon2, lat2) = seg[i]
            val dKm = hypot((lon2 - lon1) * KM_PER_DEG * cos(Math.toRadians(lat1)), (lat2 - lat1) * KM_PER_DEG)
            if (dKm > maxKm) {
                val steps = ceil(dKm / maxKm).toInt()
                for (s in 1 until steps) {
                    val t = s.toDouble() / steps
                    out.add((lon1 + (lon2 - lon1) * t) to (lat1 + (lat2 - lat1) * t))
                }
            }
            out.add(seg[i])
        }
        return out
    }

    /** Vorzeichenfläche in lon/lat (y = lat zeigt nach Norden): > 0 = CCW. */
    fun shoelace(ring: List<Pair<Double, Double>>): Double {
        var a = 0.0
        val n = ring.size
        for (i in 0 until n) {
            val (lon1, lat1) = ring[i]
            val (lon2, lat2) = ring[(i + 1) % n]
            a += lon1 * lat2 - lon2 * lat1
        }
        return 0.5 * a
    }

    /** Ray-Casting in lon/lat (Ring entrollt). */
    fun pointInRing(pt: Pair<Double, Double>, ring: List<Pair<Double, Double>>): Boolean {
        val (x, y) = pt
        var inside = false
        var j = ring.size - 1
        for (i in 0 until ring.size) {
            val (xi, yi) = ring[i]
            val (xj, yj) = ring[j]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) {
                inside = !inside
            }
            j = i
        }
        return inside
    }

    /**
     * Ringe eines Landes zu Polygonen gruppieren: Außenringe nach CCW
     * normalisieren (in `country_shapes.bin` sind sie CW - bei CW würde WWK
     * sie als Loch werten und große Flächen blieben ungefüllt), Enklaven
     * (z. B. Lesotho in ZA) als Interior-Ringe (CW) des umschließenden
     * Außenrings. Ergebnis: pro Polygon die Ringliste (Außenring zuerst),
     * jeder Ring geschlossen (erster == letzter Punkt).
     */
    fun buildPolygons(rings: List<FloatArray>): List<List<List<Pair<Double, Double>>>> {
        val unw = rings.map { unwrapRing(ringPoints(it)) }
        val areas = unw.map { shoelace(it) }
        val isHole = BooleanArray(rings.size)
        val holeOf = IntArray(rings.size) { -1 }
        for (i in unw.indices) {
            for (j in unw.indices) {
                if (i != j && abs(areas[j]) > abs(areas[i]) && pointInRing(unw[i][0], unw[j])) {
                    isHole[i] = true
                    holeOf[i] = j
                    break
                }
            }
        }
        val polys = ArrayList<List<List<Pair<Double, Double>>>>()
        for (oi in rings.indices) {
            if (isHole[oi]) continue
            val holes = (rings.indices).filter { isHole[it] && holeOf[it] == oi }
            val outerPieces = splitRingClosed(ringPoints(rings[oi]))
            for ((k, piece) in outerPieces.withIndex()) {
                var p = piece
                if (shoelace(p) < 0) p = p.asReversed() // Außenring nach CCW
                // Degenerierte Slivers (Fläche 0 - z. B. die Meridian-Schnitte der
                // Antarktis an der Datumslinie) zeichnen nichts und werden verworfen.
                if (p.size < 4 || abs(shoelace(p)) < 1e-12) continue
                val polyRings = ArrayList<List<Pair<Double, Double>>>()
                polyRings.add(p)
                if (k == 0) {
                    for (h in holes) {
                        for (hp in splitRingClosed(ringPoints(rings[h]))) {
                            var hole = hp
                            if (shoelace(hole) > 0) hole = hole.asReversed() // Loch nach CW
                            if (hole.size >= 4 && abs(shoelace(hole)) >= 1e-12) polyRings.add(hole)
                        }
                    }
                }
                polys.add(polyRings)
            }
        }
        return polys
    }

    /**
     * Grenzlinien eines Landes: Ringe entrollt an der Datumslinie gesplittet
     * und lange Segmente gekappt (offene Polylinien, mindestens 2 Punkte).
     */
    fun borderLines(rings: List<FloatArray>): List<List<Pair<Double, Double>>> {
        val out = ArrayList<List<Pair<Double, Double>>>()
        for (ring in rings) {
            for (seg in splitAtAntimeridian(ringPoints(ring))) {
                val capped = capSegments(seg)
                if (capped.size >= 2) out.add(capped)
            }
        }
        return out
    }
}
