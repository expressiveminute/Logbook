package com.highfly.logbook

import earth.worldwind.geom.AltitudeMode
import earth.worldwind.geom.Position
import earth.worldwind.render.Color as WwColor
import earth.worldwind.shape.Path
import earth.worldwind.shape.Polygon
import earth.worldwind.shape.ShapeAttributes

/**
 * Baut die Land- und Grenz-Renderables für die WorldWind-Detailkugel
 * (`GlobeWorldWindFragment`) DIREKT aus `country_shapes.bin`
 * ([CountryShapes.load]) - ohne GeoJSON-Zwischenschritt. Der frühere Umweg über
 * zwei GeoJSON-Assets (9 MiB Text) hat den Heap beim Parsen und im ersten
 * Frame über das Wachstums-Limit getrieben (OutOfMemoryError in
 * `Path.makeDrawable`, siehe Crash-Log); das Binärformat ist 2 MiB groß und
 * wird ohnehin schon von Rubbelkarte und 2D-Karte geladen.
 *
 * Land und Grenzen teilen dieselben Ring-Vertices (Logik in
 * [GlobeCountryGeometry]), deshalb liegen Landkante und Grenzlinie
 * deckungsgleich aufeinander. Beide sind Surface-Shapes
 * (`altitudeMode = CLAMP_TO_GROUND`, `isFollowTerrain = true`): WWK tessellert
 * sie im lat/lon-Raum mit eigenem Antimeridian/Pole-Splitter und mit
 * Surface-LoD (bei Weitwinkel automatisch weniger Punkte pro Frame), und die
 * zOrder in derselben SURFACE-Gruppe sorgt für deterministische Reihenfolge
 * ohne Z-Fighting: Ozean-Textur (zOrder 0) < Land (0.5) < Grenzen (1.0).
 */
object GlobeWorldWindShapes {

    /** Landfarbe der Vektor-Polygone = LAND (66, 88, 110) aus tools/build_globe_texture.py. */
    const val LAND_COLOR = 0xFF42586E.toInt()

    /** Grenzlinien: heller, deckender Blauton auf der dunklen Textur. */
    const val BORDER_COLOR = 0xFFC9DDF0.toInt()

    /** zOrder Land in der SURFACE-Gruppe: über der Ozean-Textur (0), unter den Grenzen (1). */
    const val LAND_Z_ORDER = 0.5

    /** zOrder Grenzen in der SURFACE-Gruppe. */
    const val BORDER_Z_ORDER = 1.0

    /** WWK extrudiert Linien als Triangle-Strips in Pixeln (plus 0.5 Bonus): 1.5f ≈ 2 px. */
    const val BORDER_OUTLINE_WIDTH = 1.5f

    /**
     * WWK unterteilt für Surface-Shapes jede Kante in bis zu
     * `maximumNumEdgeIntervals` Intervalle (Default 64!) und tessellert daraus
     * die Polygone/Pfade - bei ~260k Kanten aus `country_shapes.bin` wären das
     * zig Millionen Vertices und der Heap explodiert im ersten Frame
     * (OutOfMemoryError in `Polygon.assembleGeometryFull`, auch mit largeHeap).
     * Die Ringe sind bereits auf das 1/1440°-Raster (~77 m) quantisiert, deshalb
     * genügen wenige Intervalle pro Kante; die 100-km-Kappung der Grenzlinien
     * bleibt dadurch ebenfalls feiner als das sichtbare Raster.
     */
    const val MAX_EDGE_INTERVALS = 8

    fun landShapeAttributes(): ShapeAttributes = ShapeAttributes().apply {
        isDrawInterior = true
        interiorColor = wwColor(LAND_COLOR)
        isDrawOutline = false
    }

    fun borderShapeAttributes(): ShapeAttributes = ShapeAttributes().apply {
        isDrawInterior = false
        isDrawOutline = true
        outlineColor = wwColor(BORDER_COLOR)
        outlineWidth = BORDER_OUTLINE_WIDTH
    }

    /**
     * Land-Polygone aller Länder: Außenring CCW, Enklaven als Interior-Ringe
     * (CW) - siehe [GlobeCountryGeometry.buildPolygons]. Als Surface-Shapes
     * (CLAMP_TO_GROUND, Höhe 0) mit zOrder [LAND_Z_ORDER].
     */
    fun buildLandPolygons(countries: List<CountryShapes.Country>): List<Polygon> {
        val attrs = landShapeAttributes()
        val out = ArrayList<Polygon>()
        for (country in countries) {
            for (polyRings in GlobeCountryGeometry.buildPolygons(country.rings)) {
                val outer = polyRings.firstOrNull() ?: continue
                val polygon = Polygon(toPositions(outer), attrs)
                for (hole in polyRings.drop(1)) {
                    polygon.addBoundary(toPositions(hole))
                }
                polygon.altitudeMode = AltitudeMode.CLAMP_TO_GROUND
                polygon.isFollowTerrain = true
                polygon.zOrder = LAND_Z_ORDER
                polygon.maximumNumEdgeIntervals = MAX_EDGE_INTERVALS
                out.add(polygon)
            }
        }
        return out
    }

    /**
     * Grenzlinien aller Länder als Pfade (offene Polylinien, an der Datumslinie
     * gesplittet, Segmente gekappt). Als Surface-Shapes (CLAMP_TO_GROUND) mit
     * zOrder [BORDER_Z_ORDER], damit sie deckungsgleich auf der Landkante liegen.
     */
    fun buildBorderPaths(countries: List<CountryShapes.Country>): List<Path> {
        val attrs = borderShapeAttributes()
        val out = ArrayList<Path>()
        for (country in countries) {
            for (line in GlobeCountryGeometry.borderLines(country.rings)) {
                val path = Path(toPositions(line), attrs)
                path.altitudeMode = AltitudeMode.CLAMP_TO_GROUND
                path.isFollowTerrain = true
                path.zOrder = BORDER_Z_ORDER
                path.maximumNumEdgeIntervals = MAX_EDGE_INTERVALS
                out.add(path)
            }
        }
        return out
    }

    private fun toPositions(line: List<Pair<Double, Double>>): List<Position> {
        val out = ArrayList<Position>(line.size)
        for ((lon, lat) in line) {
            out.add(Position.fromDegrees(lat, lon, 0.0))
        }
        return out
    }

    /** ARGB-Int -> WorldWind-Color (Kanäle 0..255). */
    fun wwColor(argb: Int) = WwColor(
        (argb shr 16) and 0xFF,
        (argb shr 8) and 0xFF,
        argb and 0xFF,
        (argb shr 24) and 0xFF
    )
}
