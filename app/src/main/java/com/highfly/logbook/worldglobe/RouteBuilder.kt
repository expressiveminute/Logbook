package com.highfly.logbook.worldglobe

import com.highfly.logbook.LogbookEntry
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Geografische Koordinate eines Flughafens. */
data class Coord(val lat: Double, val lon: Double)

/**
 * Fertige Szene für die Weltkugel: Flughäfen, Großkreisbögen und
 * Vernetzungsgrad. Reine Daten, ohne Android - gebaut von [RouteBuilder]
 * aus den Logbuch-Einträgen (Room), konsumiert von Preview und Detailansicht.
 */
class GlobeScene(
    /** Angeflgene Flughäfen mit Code und Position. */
    val airports: List<AirportNode>,
    /** Geflogene Verbindungen als gehobene Großkreisbögen. */
    val arcs: List<RouteArc>,
    /** Zahl der verschiedenen Gegenstellen je Flughafen (Badge-Reihenfolge). */
    val connections: Map<String, Int>,
    /** Mittlerer Blickpunkt aller Flughäfen (Anfangsansicht), null bei leerem Logbuch. */
    val focus: Coord?
) {
    /** Ein Flughafen der Szene. */
    class AirportNode(
        val code: String,
        val coord: Coord,
        val unit: DoubleArray,
        val flights: Int
    )

    /**
     * Eine Verbindung. [points] sind die gehobenen Bogenpunkte (xyz verflacht,
     * Länge > 1 in der Mitte). [mid] ist die Richtung der Bogenmitte und
     * [sinHalf] der Sinus des halben Winkels um [mid], in dem der ganze Bogen
     * liegt - damit reicht beim Zeichnen ein einziges Skalarprodukt, um Bögen
     * auf der Rückseite komplett zu verwerfen.
     */
    class RouteArc(
        val from: String,
        val to: String,
        val count: Int,
        val points: FloatArray,
        val mid: DoubleArray,
        val sinHalf: Double
    )

    companion object {
        val EMPTY = GlobeScene(emptyList(), emptyList(), emptyMap(), null)

        /**
         * Routen-Deckkraft (0..1) in Abhängigkeit von der Bogenanzahl: Referenz
         * [reference] Bögen werden mit 0.85 gezeichnet, darüber sqrt-förmig
         * abgeblendet (sonst wäre die Kugel bei Hunderten Flügen voll Striche),
         * nie stärker als 0.85 und nie schwächer als 0.18.
         */
        fun routeAlpha(arcCount: Int, reference: Double = 60.0): Float =
            (0.85 * sqrt(reference / arcCount.coerceAtLeast(1))).coerceIn(0.18, 0.85).toFloat()

        /** Breitenfaktor der Routenlinien (1.0 = volle 1.6 dp). */
        fun routeWidthScale(arcCount: Int, reference: Double = 60.0): Float =
            sqrt(reference / arcCount.coerceAtLeast(1)).coerceIn(0.6, 1.0).toFloat()

        /** Dezimierungsfaktor der Routen (1.0 = Basis-Schrittweite, bis 2.5x gröber). */
        fun routeStepFactor(arcCount: Int, reference: Double = 60.0): Float =
            sqrt(arcCount.coerceAtLeast(1) / reference).coerceIn(1.0, 2.5).toFloat()
    }
}

/**
 * Baut die Kugel-Szene aus den Logbuch-Einträgen: Abflug-/Zielflughafen werden
 * über [location] (AirportData) in Koordinaten aufgelöst, Verbindungen werden
 * richtungsabhängig gruppiert (FRA→JFK und JFK→FRA sind zwei Bögen, wie auf der
 * Weltkarte). Einträge ohne auflösbare Codes oder mit gleichem Abflug und Ziel
 * fallen heraus.
 */
object RouteBuilder {

    /**
     * Szene aus allen Einträgen. [location] löst einen Dreilettercode in
     * Koordinaten auf (null = unbekannt, Eintrag wird übersprungen).
     */
    fun build(entries: List<LogbookEntry>, location: (String) -> Coord?): GlobeScene {
        val airportCoord = LinkedHashMap<String, Coord>()
        val airportFlights = HashMap<String, Int>()
        val routeCounts = LinkedHashMap<Pair<String, String>, Int>()
        for (entry in entries) {
            val from = entry.fromAirport.trim().uppercase()
            val to = entry.toAirport.trim().uppercase()
            if (from.isEmpty() || to.isEmpty() || from == to) continue
            val fromC = location(from) ?: continue
            val toC = location(to) ?: continue
            airportCoord.putIfAbsent(from, fromC)
            airportCoord.putIfAbsent(to, toC)
            airportFlights[from] = (airportFlights[from] ?: 0) + 1
            airportFlights[to] = (airportFlights[to] ?: 0) + 1
            val key = from to to
            routeCounts[key] = (routeCounts[key] ?: 0) + 1
        }
        val airports = airportCoord.map { (code, coord) ->
            GlobeScene.AirportNode(
                code = code,
                coord = coord,
                unit = GlobeGeometry.unitFromLatLon(coord.lat, coord.lon),
                flights = airportFlights[code] ?: 0
            )
        }
        val arcs = routeCounts.map { (key, count) ->
            val a = GlobeGeometry.unitFromLatLon(airportCoord.getValue(key.first).lat, airportCoord.getValue(key.first).lon)
            val b = GlobeGeometry.unitFromLatLon(airportCoord.getValue(key.second).lat, airportCoord.getValue(key.second).lon)
            val omega = GlobeGeometry.centralAngle(a, b)
            val mid = GlobeGeometry.blendUnit(a, b, 0.5)
            // + eine Sample-Schrittweite Puffer fürs Culling.
            val sinHalf = sin(min(PI / 2.0, omega / 2.0 + Math.toRadians(2.0)))
            GlobeScene.RouteArc(
                from = key.first,
                to = key.second,
                count = count,
                points = GlobeGeometry.greatCircleArc(a, b, stepDeg = 2.0, maxLiftFrac = 0.05),
                mid = mid,
                sinHalf = sinHalf
            )
        }
        val neighbors = HashMap<String, MutableSet<String>>()
        for (arc in arcs) {
            neighbors.getOrPut(arc.from) { HashSet() }.add(arc.to)
            neighbors.getOrPut(arc.to) { HashSet() }.add(arc.from)
        }
        val focus = if (airports.isEmpty()) {
            null
        } else {
            var x = 0.0
            var y = 0.0
            var z = 0.0
            for (a in airports) {
                x += a.unit[0]
                y += a.unit[1]
                z += a.unit[2]
            }
            if (x * x + y * y + z * z < 1e-12) {
                airports.first().coord
            } else {
                val (lat, lon) = GlobeGeometry.latLonOf(doubleArrayOf(x, y, z))
                Coord(lat, lon)
            }
        }
        return GlobeScene(airports, arcs, neighbors.mapValues { it.value.size }, focus)
    }

    /**
     * Pro Bogenpunkt die Länge des Vektors (1 an den Enden, 1 + Anhebung in
     * der Mitte) - für die Projektion mit gehobenen Bögen.
     */
    fun pointLength(points: FloatArray, i: Int): Float {
        val x = points[i * 3]
        val y = points[i * 3 + 1]
        val z = points[i * 3 + 2]
        return sqrt((x * x + y * y + z * z).toDouble()).toFloat()
    }
}
