package com.highfly.logbook.worldglobe

import android.content.Context
import com.highfly.logbook.CountryShapes
import org.json.JSONArray
import kotlin.math.pow

/** Beschriftungsarten auf der Detailkugel; CAPITAL wird unterstrichen gezeichnet. */
enum class LabelTier { COUNTRY, CITY, CAPITAL }

/** Ein Ort aus dem Label-Asset (Hauptstadt oder wichtige Stadt eines Landes). */
class CityLabel(
    val lat: Double,
    val lon: Double,
    val iso2: String,
    val isCapital: Boolean,
    val population: Long,
    val nameDe: String,
    val nameEn: String
) {
    fun name(de: Boolean): String {
        val primary = if (de) nameDe else nameEn
        return if (primary.isNotBlank()) primary else if (de) nameEn else nameDe
    }
}

/**
 * Fertig platzierte Beschriftung in Bildschirmpixeln: (x, y) ist die Mitte des
 * Textes, (dotX, dotY) der echte Standort (Punkt) - bei Städten und
 * Hauptstädten kann der Text neben den Punkt geschoben sein, der Punkt bleibt
 * immer an der wahren Position.
 */
class PlacedLabel(
    val text: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val tier: LabelTier,
    val dotX: Float,
    val dotY: Float
)

/**
 * Platzierung der Orts- und Länderbeschriftungen auf der Detailkugel.
 *
 * Reine Logik (abgesehen vom Asset-Laden), damit sie sich in Unit-Tests prüfen
 * lässt: [layout] projiziert die Anker der Länder (labelLat/labelLon aus
 * `country_shapes_80m.bin`) sowie die Hauptstädte und wichtigen Städte aus
 * `globe/city_labels.json` (GeoNames cities5000, CC BY 4.0) mit der
 * [GlobeGeometry.Camera], wirft alles auf der Rückseite und außerhalb des
 * Bildschirms weg und stuft die sichtbaren Beschriftungen nach Zoom
 * ([CAPITAL_ZOOM], [CITY_ZOOM]) ein. [declutter] blendet dann überlappende
 * Beschriftungen nach Priorität aus (Hauptstadt vor Stadt vor Landesname),
 * damit nichts übereinander zeichnet.
 */
object GlobeLabels {

    const val ASSET = "globe/city_labels.json"

    /** Zoomfaktor pro Klick auf den Zoom-in-Knopf (siehe WorldGlobeView.zoomStep). */
    const val ZOOM_STEP = 1.6f

    /** Zoomstufe nach [n] Klicks auf Zoom-in (kleine Toleranz gegen Fließkomma-Rundung). */
    fun zoomForClicks(n: Int): Float = ZOOM_STEP.toDouble().pow(n).toFloat() * 0.999f

    /** Ab dieser Zoomstufe (3 Klicks Zoom-in) werden Ländernamen beschriftet. */
    val COUNTRY_ZOOM: Float = zoomForClicks(3)

    /** Ab dieser Zoomstufe (4 Klicks Zoom-in) werden Hauptstädte beschriftet. */
    val CAPITAL_ZOOM: Float = zoomForClicks(4)

    /** Ab dieser Zoomstufe (5 Klicks Zoom-in) werden weitere wichtige Städte beschriftet. */
    val CITY_ZOOM: Float = zoomForClicks(5)

    /** Mindest-Tiefe (Skalarprodukt mit Blickrichtung), ab der ein Punkt als sichtbar gilt. */
    private const val DEPTH_MIN = 0.02

    @Volatile
    private var cached: List<CityLabel>? = null

    /** Lädt das Label-Asset einmalig (Cache überlebt die Fragment-Neuschöpfung). */
    @Synchronized
    fun load(context: Context): List<CityLabel> {
        cached?.let { return it }
        val json = context.assets.open(ASSET).bufferedReader().use { it.readText() }
        return parse(json).also { cached = it }
    }

    /** Parst das JSON-Array: [lat, lon, iso2, kind(1=Hauptstadt), population, nameDe, nameEn]. */
    fun parse(json: String): List<CityLabel> {
        val arr = JSONArray(json)
        val out = ArrayList<CityLabel>(arr.length())
        for (i in 0 until arr.length()) {
            val e = arr.getJSONArray(i)
            out.add(
                CityLabel(
                    lat = e.getDouble(0),
                    lon = e.getDouble(1),
                    iso2 = e.getString(2),
                    isCapital = e.getInt(3) == 1,
                    population = e.getLong(4),
                    nameDe = e.getString(5),
                    nameEn = e.getString(6)
                )
            )
        }
        return out
    }

    /** Layout-Kandidat vor der Kollisionsauflösung; (x, y) ist der Standort-Punkt. */
    class Candidate(
        val text: String,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val tier: LabelTier,
        val priority: Int
    )

    /** belegtes Rechteck (z. B. Badge) in Bildschirmpixeln. */
    class Box(val l: Float, val t: Float, val r: Float, val b: Float)

    /**
     * Projiziert alle Beschriftungen für die aktuelle Kamera und räumt auf.
     *
     * @param cam Projektion (Blickzentrum)
     * @param cx cy r Kugel-Mittelpunkt und -Radius in Pixeln
     * @param zoom aktueller Zoomfaktor (1 = ganze Kugel)
     * @param w h View-Größe in Pixeln
     * @param countries Länder mit Beschriftungsanker (aus dem 80m-Asset)
     * @param cityLabels Hauptstädte/Städte aus dem Label-Asset
     * @param de true für deutsche, false für englische Namen
     * @param measure Textbreite je Tier (Paint.measureText, im Aufrufer gecacht)
     * @param textHeight Texthöhe je Tier in Pixeln
     * @param pad Zusatzrand um jede Beschriftung für die Kollisionsprüfung
     * @param occupied belegte Rechtecke (Badges), die Stadt-Texte meiden
     * @param dotRadius Radius des Standort-Punkts in Pixeln
     * @param gap Abstand zwischen Punkt und Text in Pixeln
     */
    fun layout(
        cam: GlobeGeometry.Camera,
        cx: Float,
        cy: Float,
        r: Float,
        zoom: Float,
        w: Float,
        h: Float,
        countries: List<CountryShapes.Country>,
        cityLabels: List<CityLabel>,
        de: Boolean,
        measure: (LabelTier, String) -> Float,
        textHeight: (LabelTier) -> Float,
        pad: Float,
        occupied: List<Box> = emptyList(),
        dotRadius: Float = 0f,
        gap: Float = 0f
    ): List<PlacedLabel> {
        val candidates = ArrayList<Candidate>(countries.size + cityLabels.size)
        fun add(lat: Double, lon: Double, text: String, tier: LabelTier, priority: Int) {
            if (text.isBlank()) return
            val u = GlobeGeometry.unitFromLatLon(lat, lon)
            if (cam.depth(u, 0) <= DEPTH_MIN) return // Rückseite
            val x = (cx + cam.sx(u, 0) * r).toFloat()
            val y = (cy - cam.sy(u, 0) * r).toFloat()
            candidates.add(Candidate(text, x, y, measure(tier, text), textHeight(tier), tier, priority))
        }
        // Ländernamen erst ab COUNTRY_ZOOM (niedrigste Priorität, werden bei
        // Kollision zuerst ausgeblendet).
        if (zoom >= COUNTRY_ZOOM) {
            for (c in countries) {
                var text = if (de) c.nameDe else c.nameEn
                if (text.isBlank()) text = if (de) c.nameEn else c.nameDe
                add(c.labelLat, c.labelLon, text, LabelTier.COUNTRY, 10)
            }
        }
        if (zoom >= CAPITAL_ZOOM) {
            for (l in cityLabels) {
                if (l.isCapital) add(l.lat, l.lon, l.name(de), LabelTier.CAPITAL, 30)
            }
        }
        if (zoom >= CITY_ZOOM) {
            for (l in cityLabels) {
                if (!l.isCapital) {
                    // Größere Städte höhere Priorität (max. +9 über Basis 20).
                    val popBonus = (l.population / 500_000L).toInt().coerceIn(0, 9)
                    add(l.lat, l.lon, l.name(de), LabelTier.CITY, 20 + popBonus)
                }
            }
        }
        return declutter(candidates, w, h, pad, occupied, dotRadius, gap)
    }

    /**
     * Greedy-Kollisionsauflösung: Kandidaten nach Priorität absteigend. Ein
     * Kandidat bleibt liegen, wenn sein Rechteck (plus [pad]) weder eines der
     * bereits belegten noch eines der [occupied]-Rechtecke schneidet und seine
     * Mitte im Bild liegt. Ländernamen werden zentriert auf den Punkt gesetzt,
     * Städte/Hauptstädte werden falls nötig neben den Punkt geschoben (erst
     * rechts, dann links, oben, unten) - der Punkt selbst ([PlacedLabel.dotX]/
     * [dotY]) bleibt immer am wahren Standort. Ergebnis ist nach Tier sortiert
     * (COUNTRY, CITY, CAPITAL), damit Hauptstädte beim Zeichnen oben liegen.
     */
    fun declutter(
        candidates: List<Candidate>,
        w: Float,
        h: Float,
        pad: Float,
        occupied: List<Box> = emptyList(),
        dotRadius: Float = 0f,
        gap: Float = 0f
    ): List<PlacedLabel> {
        val sorted = candidates.sortedByDescending { it.priority }
        val kept = ArrayList<PlacedLabel>(sorted.size)
        val boxes = ArrayList<Box>(sorted.size)
        fun collides(l: Float, t: Float, r: Float, b: Float): Boolean {
            for (k in boxes) {
                if (l < k.r && r > k.l && t < k.b && b > k.t) return true
            }
            for (o in occupied) {
                if (l < o.r && r > o.l && t < o.b && b > o.t) return true
            }
            return false
        }
        for (c in sorted) {
            val offsets: Array<Pair<Float, Float>> = if (c.tier == LabelTier.COUNTRY) {
                arrayOf(0f to 0f)
            } else {
                val dx = dotRadius + gap + c.width / 2f
                val dy = dotRadius + gap + c.height / 2f
                arrayOf(dx to 0f, -dx to 0f, 0f to -dy, 0f to dy)
            }
            for ((ox, oy) in offsets) {
                val tx = c.x + ox
                val ty = c.y + oy
                if (tx < -pad || tx > w + pad || ty < -pad || ty > h + pad) continue
                val l = tx - c.width / 2f - pad
                val t = ty - c.height / 2f - pad
                val r = tx + c.width / 2f + pad
                val b = ty + c.height / 2f + pad
                if (collides(l, t, r, b)) continue
                boxes.add(Box(l, t, r, b))
                kept.add(PlacedLabel(c.text, tx, ty, c.width, c.tier, c.x, c.y))
                break
            }
        }
        return kept.sortedBy { it.tier.ordinal }
    }
}
