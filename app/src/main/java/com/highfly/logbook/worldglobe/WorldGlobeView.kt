package com.highfly.logbook.worldglobe

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.highfly.logbook.CountryShapes
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Neue interaktive Weltkugel (Detailseite nach Tap auf die Dashboard-Kachel):
 * orthografische Projektion auf einen Canvas, gezeichnet aus
 * [GlobeGeometry]-Einheitsvektoren.
 *
 * Inhalt: Ozean, Landflächen und Grenzen aus `country_shapes.bin`
 * ([CountryShapes]), dazu alle Flugverbindungen als gehobene Großkreisbögen
 * und die Flughäfen als Dreilettercode-Badges (Pill in der Primärfarbe mit
 * weissem Ring). Zusätzlich zoomgestufte Beschriftungen: Ländernamen,
 * Hauptstädte (unterstrichen) und wichtige Städte ([GlobeLabels], Halo +
 * Kollisionsausblendung nach Priorität). Tippen auf einen Badge wählt den
 * Flughafen aus: die nicht
 * verbundenen Badges treten gräulich zurück, die verbundenen bleiben betont,
 * der ausgewählte bekommt einen Akzent-Rahmen (Verhalten wie die Weltkarte,
 * siehe [onAirportTap]).
 *
 * Lückenfreiheit: Die Landringe werden pro Land gegen die sichtbare
 * Hemisphäre geclippt ([GlobeGeometry.DiscClipper]) und mit WINDING gefüllt
 * (Enklaven bleiben Löcher); gemeinsame Grenzen liegen in benachbarten
 * Ländern bit-identisch vor und werden über die [CountryShapes.Country.sharedMasks]
 * beim Dezimieren festgehalten - Landflächen und Grenzlinien klaffen
 * dadurch nicht auseinander.
 *
 * Flüssigkeit: Der teure Teil (Projektion + Dezimierung aller Ringe und
 * Bögen) läuft auf einem Hintergrund-Thread ([buildExecutor]); der Zeichen-
 * Thread malt nur den zuletzt fertig gebauten Zustand ([built]). Während
 * einer Geste wird mit gröberer Dezimierung neu aufgebaut, danach mit
 * voller Qualität. Drehen per Drag mit Fling-Nachlauf, Zoomen per Pinch
 * (fokusverankert) und Doppeltipp, programmatisch [zoomTo]/[resetToWorld].
 */
class WorldGlobeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    // ---------------------------------------------------------------- Inhalt

    @Volatile
    private var scene: GlobeScene = GlobeScene.EMPTY

    @Volatile
    private var countries: List<CountryShapes.Country> = emptyList()

    /** Ausgewählter Flughafen (Tap auf einen Badge), null = alle gleich. */
    @Volatile
    private var selectedIata: String? = null

    /** Interaktiv bedienbar (Drehen/Zoomen/Tippen)? */
    var interactive = true

    /** Tap auf einen Dreilettercode-Badge. */
    var onAirportTap: ((String) -> Unit)? = null

    /** Badge-Füllung (Primärfarbe des aktiven Schemas). */
    private var pointColor = Color.rgb(3, 155, 229)

    /** Routenfarbe (Akzentfarbe des aktiven Schemas). */
    private var routeColor = Color.rgb(3, 155, 229)

    fun setPointColor(argb: Int) {
        pointColor = argb
        badgeFillPaint.color = argb
        scheduleRebuild()
    }

    fun setRouteColor(argb: Int) {
        routeColor = argb
        routePaint.color = argb
        scheduleRebuild()
    }

    // Routen-Dichte abhängig von der Bogenanzahl (Referenz 60 Bögen; darüber
    // sqrt-förmig abgeblendet, sonst wäre die Kugel bei Hunderten Flügen voll
    // Striche). Werden auf dem UI-Thread in setScene gesetzt, im Build gelesen.
    @Volatile
    private var routeAlpha = 0.85f

    @Volatile
    private var routeWidthScale = 1f

    @Volatile
    private var routeStepFactor = 1f

    /** Setzt Routen/Flughäfen; ohne Benutzereingriff stellt sich die Kugel auf den Szenen-Mittelpunkt. */
    fun setScene(value: GlobeScene) {
        scene = value
        val arcCount = value.arcs.size
        routeAlpha = GlobeScene.routeAlpha(arcCount)
        routeWidthScale = GlobeScene.routeWidthScale(arcCount)
        // Mehr Bögen -> gröber dezimieren (Faktor auf den Mindestschritt).
        routeStepFactor = GlobeScene.routeStepFactor(arcCount)
        if (!userMoved) {
            value.focus?.let {
                centerLat = it.lat.coerceIn(-35.0, 35.0)
                centerLon = it.lon
            }
        }
        scheduleRebuild()
    }

    fun setCountries(value: List<CountryShapes.Country>) {
        countries = value
        scheduleRebuild()
    }

    /**
     * Orts-Labels (Hauptstädte + wichtige Städte aus `globe/city_labels.json`);
     * Ländernamen kommen aus den [CountryShapes.Country]. [de] wählt die
     * Namenssprache (de/en).
     */
    fun setCityLabels(value: List<CityLabel>, de: Boolean) {
        cityLabels = value
        labelsDe = de
        scheduleRebuild()
    }

    @Volatile
    private var cityLabels: List<CityLabel> = emptyList()

    @Volatile
    private var labelsDe = true

    /** Nacht-Schatten über der Kugel (Terminator zur aktuellen Sonne). */
    @Volatile
    private var nightOverlay = false

    /** Satellitenbild statt Vektor-Land. */
    @Volatile
    private var satelliteMode = false

    private var satelliteBitmap: android.graphics.Bitmap? = null

    /** Uhr für den Sonnenstand (in Tests austauschbar). */
    var timeProvider: () -> Long = { System.currentTimeMillis() }

    fun setNightOverlay(on: Boolean) {
        nightOverlay = on
        scheduleRebuild()
    }

    fun setSatelliteMode(on: Boolean) {
        if (on && satelliteBitmap == null) {
            satelliteBitmap = try {
                context.assets.open(SATELLITE_ASSET).use { stream ->
                    android.graphics.BitmapFactory.decodeStream(stream, null,
                        android.graphics.BitmapFactory.Options().apply {
                            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                        })
                }
            } catch (t: Throwable) {
                null
            }
        }
        satelliteMode = on
        scheduleRebuild()
    }

    /**
     * Auswahl eines Flughafens (Tap auf Badge): null hebt die Auswahl auf.
     * Die mit ihm verbundenen Badges ([reached]) bleiben betont, die übrigen
     * treten gräulich zurück.
     */
    fun setSelection(selected: String?, reached: Set<String>) {
        selectedIata = selected
        reachedCodes = reached
        scheduleRebuild()
    }

    @Volatile
    private var reachedCodes: Set<String> = emptySet()

    // ---------------------------------------------------------------- Blick/Zustand

    @Volatile
    private var centerLat = 45.0

    @Volatile
    private var centerLon = 15.0

    @Volatile
    private var zoom = 1f
        private set

    private var userMoved = false
    private var paused = false

    private val minZoom = 1f
    private val maxZoom = 64f

    // ---------------------------------------------------------------- Paints

    private val density = resources.displayMetrics.density
    private val oceanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 30, 40) }
    private val landPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.rgb(52, 65, 76)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.rgb(120, 132, 144)
        strokeWidth = 0.7f * density
        strokeCap = Paint.Cap.BUTT
    }
    private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = routeColor
        strokeWidth = ROUTE_BASE_WIDTH_DP * density
        strokeCap = Paint.Cap.BUTT
    }
    private val mutedRoutePaint = Paint(routePaint).apply { alpha = 45 }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = borderPaint.color
        strokeWidth = 1f * density
    }
    private val badgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = pointColor
    }
    private val badgeMutedColor = Color.rgb(96, 104, 116)
    private val badgeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = 1.5f * density
    }
    private val badgeSelectPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = routeColor
        strokeWidth = 2.5f * density
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9f, resources.displayMetrics)
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val badgePadX = 6f * density
    private var badgePadY = 3f * density
    private val textWidthCache = HashMap<String, Float>()
    /** Scratch-Rechteck fürs Zeichnen (keine Allokation im onDraw). */
    private val badgeScratchRect = RectF()

    // Orts-/Länderbeschriftungen: ein Text-Paint je Stufe (Land/Stadt/Hauptstadt),
    // dazu ein Halo-Paint (dunkler Randstrich) für die Lesbarkeit über Land.
    // Stadt- und Hauptstadtnamen sind kleiner und schwächer (gedimmt) als
    // Ländernamen; die Deckkraft je Stufe steht in [labelAlpha].
    private val labelTextColor = Color.rgb(226, 233, 240)
    private val labelPaints = Array(3) { i ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            isFakeBoldText = i != LabelTier.CITY.ordinal
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                when (i) {
                    LabelTier.COUNTRY.ordinal -> 12f
                    LabelTier.CITY.ordinal -> 8.5f
                    else -> 9.5f
                },
                resources.displayMetrics
            )
            color = labelTextColor
        }
    }
    /** Deckkraft je Stufe (COUNTRY, CITY, CAPITAL): Städte am stärksten gedimmt. */
    private val labelAlpha = intArrayOf(255, 165, 200)
    private val labelHaloPaints = Array(3) { i ->
        Paint(labelPaints[i]).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 2.5f * density
            color = Color.rgb(8, 14, 24)
        }
    }
    private val labelUnderlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = labelTextColor
        strokeWidth = 1.1f * density
    }
    private val labelDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = labelTextColor
    }
    private val labelWidthCache = HashMap<String, Float>()

    // Nacht-Schatten: gleichmäßige dunkle Fläche ohne sichtbaren Rand am Terminator.
    private val nightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(178, 2, 5, 14)
    }
    private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = true
    }

    /** Maßstab-Änderung: Meter pro Pixel am Kugelmittelpunkt (für das Maßband unten rechts). */
    var onScaleChanged: ((metersPerPixel: Double) -> Unit)? = null

    /** Aktueller Maßstab in Metern pro Pixel (orthografisch am Scheibenmittelpunkt). */
    fun currentMetersPerPixel(): Double = GlobeGeometry.metersPerPixel(radius(zoom))

    private fun notifyScale() {
        onScaleChanged?.invoke(currentMetersPerPixel())
    }

    // ---------------------------------------------------------------- Aufbau-Thread

    private val buildExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "worldglobe-build").apply { isDaemon = true }
    }

    private val buildLock = Any()
    private var rebuildPending = false
    private var gestureActive = false

    /**
     * Fertig projizierter Zustand, vom Aufbau-Thread gebaut, nur gelesen beim
     * Zeichnen. Gehört exklusiv diesem Build (frische Paths/Arrays) - der nächste
     * Build baut parallel neue Objekte, es gibt kein Überschreiben eines gerade
     * gezeichneten Zustands (das hatte zu flackernden Ländern geführt).
     */
    private class Built(
        val cx: Float,
        val cy: Float,
        val radius: Float,
        val landPaths: List<Path>,
        val borderSegs: FloatArray,
        val routeSegs: FloatArray,
        val mutedRouteSegs: FloatArray,
        val badges: List<Badge>,
        val labels: List<PlacedLabel>,
        val nightPath: Path?,
        val satVerts: FloatArray?,
        val satColors: IntArray?
    )

    private class Badge(
        val code: String,
        val rect: RectF,
        val muted: Boolean,
        val selected: Boolean
    )

    @Volatile
    private var built: Built? = null

    private fun scheduleRebuild() {
        if (paused || width <= 0 || height <= 0) return
        synchronized(buildLock) {
            if (rebuildPending) return // der laufende/angehängte Bau liest den aktuellen Zustand
            rebuildPending = true
        }
        try {
            buildExecutor.execute {
                val b = try {
                    buildFrame()
                } catch (t: Throwable) {
                    null
                }
                synchronized(buildLock) { rebuildPending = false }
                if (b != null) {
                    built = b
                    post { invalidate() }
                }
            }
        } catch (t: Throwable) {
            // Executor abgelehnt (z. B. nach shutdown) - ignorieren.
            synchronized(buildLock) { rebuildPending = false }
        }
    }

    /** Projiziert und dezimiert den aktuellen Zustand komplett neu (läuft auf dem Aufbau-Thread). */
    private fun buildFrame(): Built? {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return null
        val cam = GlobeGeometry.Camera(centerLat, centerLon)
        val r = min(w, h) * 0.46f * zoom
        val cx = w / 2f
        val cy = h / 2f
        // Zoom-abhängig: beim Zoomen mehr Detail, im Standbild die Karte lesbar.
        val minStepPx = ((if (gestureActive) 4f else 2f) / zoom).coerceIn(1.2f, 8f)
        val minStepUnit = (minStepPx / r).toDouble()
        val limbStep = (2.5f / r).coerceIn(0.01f, 0.15f).toDouble()

        // Land: alle sichtbaren Ringe in frische Paths, gebatcht auf
        // MAX_PATH_POINTS Punkte pro Path. Eine EINZIGE Riesen-Path mit >65k
        // Punkten ist langsamer (Skia-Vertex-Limit -> teure Aufteilung), ein
        // Path pro Land kostet Hunderte drawPath-Aufrufe - Batches sind der
        // Sweet Spot. WINDING bleibt: Enklaven bleiben Löcher.
        var land = Path().apply { fillType = Path.FillType.WINDING }
        val landBatches = ArrayList<Path>(4)
        landBatches.add(land)
        var pathPoints = 0
        val border = SegBuilder()
        val clipper = GlobeGeometry.DiscClipper()
        for (country in countries) {
            val rings = country.unitRings
            if (rings.isEmpty()) continue
            val masks = country.sharedMasks
            for (ri in rings.indices) {
                val ring = rings[ri]
                val mask = if (ri < masks.size) masks[ri] else null
                if (!clipper.clip(ring, cam, limbStep, mask, minStepUnit)) continue
                val out = clipper.out
                if (pathPoints + out.count > MAX_PATH_POINTS && pathPoints > 0) {
                    // Path voll -> nächster frischer Path.
                    land = Path().apply { fillType = Path.FillType.WINDING }
                    landBatches.add(land)
                    pathPoints = 0
                }
                pathPoints += out.count
                var first = true
                var prevBorderX = 0f
                var prevBorderY = 0f
                var prevBorder = false
                for (k in 0 until out.count) {
                    val px = cx + out.x(k) * r
                    val py = cy - out.y(k) * r
                    if (first) {
                        land.moveTo(px, py)
                        first = false
                    } else {
                        land.lineTo(px, py)
                    }
                    // Grenzlinien: Folge sichtbarer Punkte (Innenraum + Schnittpunkte,
                    // keine Horizontbogen-Stützpunkte).
                    val kind = out.kind(k)
                    val isBorderPoint = kind != GlobeGeometry.KIND_LIMB
                    if (isBorderPoint && prevBorder) {
                        border.add(prevBorderX, prevBorderY, px, py)
                    }
                    prevBorder = isBorderPoint
                    prevBorderX = px
                    prevBorderY = py
                }
                land.close()
            }
        }

        // Routen: gehobene Bögen, ganz hinten liegende per Skalarprodukt verworfen.
        val selected = selectedIata
        val reached = reachedCodes
        val routes = SegBuilder()
        val mutedRoutes = SegBuilder()
        val minRouteStep = minStepUnit * routeStepFactor
        val minRouteStep2 = minRouteStep * minRouteStep
        for (arc in scene.arcs) {
            if (cam.depth(arc.mid, 0) < -arc.sinHalf) continue
            val target = if (selected != null && arc.from != selected && arc.to != selected) mutedRoutes else routes
            val pts = arc.points
            val n = pts.size / 3
            var pen = false
            var lx = 0f
            var ly = 0f
            for (i in 0 until n) {
                // Camera erwartet den flachen Element-Index (i·3), nicht den Punktindex.
                val d = cam.depth(pts, i * 3)
                if (d < -0.02f) {
                    pen = false
                    continue
                }
                val len = RouteBuilder.pointLength(pts, i)
                // Anhebung am Horizont ausblenden, damit Bögen nicht als Haarspitzen
                // aus dem Kugelrand ragen: effektive Höhe = (len−1)·taper(Tiefe).
                val t = (d / 0.6f).coerceIn(0f, 1f)
                val taper = t * (2f - t)
                val eff = 1f + (len - 1f) * taper
                val px = cx + cam.sx(pts, i * 3) * r * eff
                val py = cy - cam.sy(pts, i * 3) * r * eff
                if (!pen) {
                    pen = true
                    lx = px
                    ly = py
                } else {
                    val dx = px - lx
                    val dy = py - ly
                    if (dx * dx + dy * dy >= minRouteStep2 || i == n - 1) {
                        target.add(lx, ly, px, py)
                        lx = px
                        ly = py
                    }
                }
            }
        }

        // Badges: Sortierung nach Vernetzungsgrad aufsteigend, damit stark
        // vernetzte Hubs bei Überlappung oben liegen; der ausgewählte ganz zuletzt.
        val badges = ArrayList<Badge>()
        val fm = badgeTextPaint.fontMetrics
        val textH = fm.descent - fm.ascent
        badgePadY = ((textH - badgeTextPaint.textSize) / 2f + 3f * density).coerceAtLeast(2f * density)
        val badgeH = textH + 2f * badgePadY
        val nodes = scene.airports.sortedWith(
            compareBy({ (scene.connections[it.code] ?: 0) }, { it.code })
        )
        for (node in nodes) {
            val d = cam.depth(node.unit, 0)
            if (d <= 0.02) continue
            val px = (cx + cam.sx(node.unit, 0) * r).toFloat()
            val py = (cy - cam.sy(node.unit, 0) * r).toFloat()
            val tw = textWidthCache.getOrPut(node.code) { badgeTextPaint.measureText(node.code) }
            val bw = tw + 2f * badgePadX
            val rect = RectF(px - bw / 2f, py - badgeH / 2f, px + bw / 2f, py + badgeH / 2f)
            if (rect.left < -bw || rect.top < -badgeH || rect.right > w + bw || rect.bottom > h + badgeH) continue
            val isSelected = node.code == selected
            // ALLE Badges zeichnen (nicht kollidierende auslassen); die
            // Sortierung oben legt stark vernetzte Hubs ans Ende der Liste,
            // sie landen damit überlappend oben. Der ausgewählte ganz zuletzt.
            val muted = selected != null && !isSelected && node.code !in reached
            badges.add(Badge(node.code, rect, muted, isSelected))
        }
        // Ausgewählten Badge nach hinten (zeichnet oben).
        if (selected != null) {
            val idx = badges.indexOfFirst { it.selected }
            if (idx in 0 until badges.size - 1) {
                val b = badges.removeAt(idx)
                badges.add(b)
            }
        }

        // Orts- und Länderbeschriftungen: Rückseiten-Culling, Zoom-Stufen und
        // Kollisionsauflösung in GlobeLabels; Halo/Text zeichnet onDraw. Die
        // Badge-Rechtecke sind belegt: Stadt-Texte werden darum herum geschoben,
        // der Punkt bleibt am echten Standort.
        val labels = GlobeLabels.layout(
            cam, cx, cy, r, zoom, w, h, countries, cityLabels, labelsDe,
            measure = { tier, text ->
                labelWidthCache.getOrPut(tier.name + ":" + text) {
                    labelPaints[tier.ordinal].measureText(text)
                }
            },
            textHeight = { tier ->
                val fm = labelPaints[tier.ordinal].fontMetrics
                fm.descent - fm.ascent
            },
            pad = 2f * density,
            occupied = badges.map { GlobeLabels.Box(it.rect.left, it.rect.top, it.rect.right, it.rect.bottom) },
            dotRadius = LABEL_DOT_RADIUS_DP * density,
            gap = 3f * density
        )

        // Nacht-Schatten: Terminator + nächtlicher Randbogen als geschlossener Pfad.
        val nightPath = if (nightOverlay) buildNightPath(cam, cx, cy, r) else null
        // Satellitenbild: Textur-Gitter (lon/lat) -> orthografische Projektion,
        // Rückseite über Vertex-Alpha 0 ausgeblendet.
        var satVerts: FloatArray? = null
        var satColors: IntArray? = null
        if (satelliteMode) {
            val verts = FloatArray((SAT_MESH_W + 1) * (SAT_MESH_H + 1) * 2)
            val colors = IntArray((SAT_MESH_W + 1) * (SAT_MESH_H + 1))
            var k = 0
            for (iy in 0..SAT_MESH_H) {
                val lat = 90.0 - 180.0 * iy / SAT_MESH_H
                for (ix in 0..SAT_MESH_W) {
                    val lon = -180.0 + 360.0 * ix / SAT_MESH_W
                    val u = GlobeGeometry.unitFromLatLon(lat, lon)
                    verts[k++] = (cx + cam.sx(u, 0) * r).toFloat()
                    verts[k++] = (cy - cam.sy(u, 0) * r).toFloat()
                    colors[ix + iy * (SAT_MESH_W + 1)] =
                        if (cam.depth(u, 0) > 0.0) -0x1 else 0x0 // -1 = 0xFFFFFFFF
                }
            }
            satVerts = verts
            satColors = colors
        }

        return Built(cx, cy, r, landBatches, border.toArray(), routes.toArray(), mutedRoutes.toArray(), badges, labels, nightPath, satVerts, satColors)
    }

    /**
     * Nachtfläche auf der sichtbaren Scheibe. Polar-Sweep um das Scheibenzentrum
     * (siehe [GlobeGeometry.nightShape]): immer ein einfaches Polygon, keine
     * zusammengesetzten Bögen. Bei nächtigem Zentrum wird die TAG-Kappe per
     * EVEN_ODD vom Kreis abgezogen.
     */
    private fun buildNightPath(cam: GlobeGeometry.Camera, cx: Float, cy: Float, r: Float): Path? {
        val sun = GlobeGeometry.sunUnitVector(timeProvider())
        val shape = GlobeGeometry.nightShape(sun, cam, 256)
        val path = Path()
        if (shape.subtractFromDisc) {
            path.addCircle(cx, cy, r, Path.Direction.CW)
            path.fillType = Path.FillType.EVEN_ODD
        }
        var first = true
        for ((sx, sy) in shape.points) {
            val px = cx + sx.toFloat() * r
            val py = cy - sy.toFloat() * r
            if (first) {
                path.moveTo(px, py)
                first = false
            } else {
                path.lineTo(px, py)
            }
        }
        path.close()
        return path
    }

    /** Wachsendes Segment-Puffer (x0, y0, x1, y1), für drawLines. */
    private class SegBuilder {
        private var data = FloatArray(4096)
        var count = 0
            private set

        fun add(x0: Float, y0: Float, x1: Float, y1: Float) {
            if (count + 4 > data.size) data = data.copyOf(data.size * 2)
            data[count++] = x0
            data[count++] = y0
            data[count++] = x1
            data[count++] = y1
        }

        fun toArray(): FloatArray = data.copyOf(count)
    }

    // ---------------------------------------------------------------- Zeichnen

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = built ?: return
        canvas.drawCircle(b.cx, b.cy, b.radius, oceanPaint)
        val satBmp = satelliteBitmap
        val showSatellite = satelliteMode && satBmp != null && b.satVerts != null && b.satColors != null
        if (showSatellite) {
            // Satellitenbild: Textur per Mesh auf die orthografische Scheibe legen.
            @Suppress("DEPRECATION")
            canvas.drawBitmapMesh(satBmp, SAT_MESH_W, SAT_MESH_H, b.satVerts, 0, b.satColors, 0, satPaint)
        } else {
            for (path in b.landPaths) canvas.drawPath(path, landPaint)
        }
        // Ländergrenzen nur im Vektor-Modus (im Satellitenbild nicht anzeigen).
        if (!showSatellite && b.borderSegs.isNotEmpty()) canvas.drawLines(b.borderSegs, borderPaint)
        // Routen-Deckkraft/-Breite hängen von der Bogenanzahl ab (setScene).
        val ra = (routeAlpha * 255).toInt()
        routePaint.alpha = ra
        routePaint.strokeWidth = ROUTE_BASE_WIDTH_DP * density * routeWidthScale
        mutedRoutePaint.alpha = (ra * 22 / 255).coerceAtLeast(10)
        mutedRoutePaint.strokeWidth = routePaint.strokeWidth
        if (b.mutedRouteSegs.isNotEmpty()) canvas.drawLines(b.mutedRouteSegs, mutedRoutePaint)
        if (b.routeSegs.isNotEmpty()) canvas.drawLines(b.routeSegs, routePaint)
        // Nacht-Schatten über Land/Satellit und Routen, unter Labels und Badges.
        if (b.nightPath != null) {
            canvas.drawPath(b.nightPath, nightPaint)
        }
        // Beschriftungen über Land/Grenzen/Routen, unter Rand und Badges.
        // Erst alle Halos, dann alle Texte - sonst deckt ein Halo den Text
        // einer benachbarten Beschriftung zu.
        if (b.labels.isNotEmpty()) {
            for (p in b.labels) {
                val tier = p.tier.ordinal
                val halo = labelHaloPaints[tier]
                halo.alpha = 190 * labelAlpha[tier] / 255
                val fm = halo.fontMetrics
                canvas.drawText(p.text, p.x, p.y - (fm.ascent + fm.descent) / 2f, halo)
            }
            for (p in b.labels) {
                val tier = p.tier.ordinal
                val paint = labelPaints[tier]
                paint.alpha = labelAlpha[tier]
                val fm = paint.fontMetrics
                val baseline = p.y - (fm.ascent + fm.descent) / 2f
                canvas.drawText(p.text, p.x, baseline, paint)
                if (p.tier == LabelTier.CAPITAL) {
                    // Hauptstädte unterstreichen.
                    labelUnderlinePaint.alpha = labelAlpha[tier]
                    val uy = baseline + fm.descent + 1.2f * density
                    canvas.drawLine(p.x - p.width / 2f, uy, p.x + p.width / 2f, uy, labelUnderlinePaint)
                }
            }
        }
        canvas.drawCircle(b.cx, b.cy, b.radius, rimPaint)
        // Badges obendrauf (über Land, Grenzen und Routen), sofort mit voller
        // Deckkraft (keine Einblend-Animation); bei Auswahl treten die nicht
        // verbundenen Badges deutlicher zurück.
        val fm = badgeTextPaint.fontMetrics
        for (badge in b.badges) {
            val fill = if (badge.muted) badgeMutedColor else pointColor
            badgeFillPaint.color = fill
            badgeFillPaint.alpha = if (badge.muted) MUTED_BADGE_FILL_ALPHA else 255
            badgeRingPaint.alpha = if (badge.muted) MUTED_BADGE_RING_ALPHA else 255
            badgeTextPaint.color = readableOn(fill)
            badgeTextPaint.alpha = if (badge.muted) MUTED_BADGE_TEXT_ALPHA else 255
            badgeSelectPaint.alpha = 255
            canvas.drawRoundRect(badge.rect, badge.rect.height() / 2f, badge.rect.height() / 2f, badgeFillPaint)
            canvas.drawRoundRect(badge.rect, badge.rect.height() / 2f, badge.rect.height() / 2f, badgeRingPaint)
            if (badge.selected) {
                badgeScratchRect.set(badge.rect)
                badgeScratchRect.inset(-3f * density, -3f * density)
                canvas.drawRoundRect(badgeScratchRect, badgeScratchRect.height() / 2f, badgeScratchRect.height() / 2f, badgeSelectPaint)
            }
            val cx = badge.rect.centerX()
            val cy = badge.rect.centerY() - (fm.ascent + fm.descent) / 2f
            canvas.drawText(badge.code, cx, cy, badgeTextPaint)
        }
        // Standort-Punkte der Städte/Hauptstädte ganz obendrauf (auch über den
        // Badges): der Punkt markiert immer die wahre Position der Stadt, auch
        // wenn ihr Name zur Seite geschoben wurde.
        val dotR = LABEL_DOT_RADIUS_DP * density
        for (p in b.labels) {
            if (p.tier == LabelTier.COUNTRY) continue
            labelDotPaint.alpha = labelAlpha[p.tier.ordinal]
            canvas.drawCircle(p.dotX, p.dotY, dotR, labelDotPaint)
        }
    }

    private fun readableOn(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val bl = argb and 0xFF
        val lum = (0.299 * r + 0.587 * g + 0.114 * bl) / 255.0
        return if (lum > 0.6) Color.BLACK else Color.WHITE
    }

    // ---------------------------------------------------------------- Gesten

    private val handler = Handler(Looper.getMainLooper())
    private var flingRunnable: Runnable? = null
    private var zoomAnimator: ValueAnimator? = null

    private fun radius(z: Float): Float = min(width, height) * 0.46f * z

    private fun wrapLon(lon: Double): Double {
        var l = lon
        while (l > 180.0) l -= 360.0
        while (l < -180.0) l += 360.0
        return l
    }

    /** Dreht die Kugel um einen Fingerweg in Pixeln. */
    private fun rotateByPx(dx: Float, dy: Float) {
        val r = radius(zoom)
        if (r <= 0f) return
        val degPerPx = Math.toDegrees(1.0 / r.toDouble())
        centerLon = wrapLon(centerLon - dx * degPerPx)
        centerLat = (centerLat + dy * degPerPx).coerceIn(-85.0, 85.0)
    }

    /**
     * Setzt den Zoom und hält dabei den Punkt unter (anchorX, anchorY) fest,
     * damit Pinch und Doppeltipp in den Finger hinein zoomen.
     */
    private fun zoomAt(target: Float, anchorX: Float, anchorY: Float, animate: Boolean) {
        val old = zoom
        val new = target.coerceIn(minZoom, maxZoom)
        if (new == old) return
        if (animate) {
            animateTo(new, centerLat, centerLon, anchorX, anchorY, 350)
            return
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val offX = anchorX - w / 2f
        val offY = anchorY - h / 2f
        val oldR = radius(old)
        zoom = new
        if (hypot(offX.toDouble(), offY.toDouble()) < oldR) {
            val k = new / old - 1f
            rotateByPx(-offX * k, -offY * k)
        }
        notifyScale()
        scheduleRebuild()
    }

    /** Animiert Zoom und Blickzentrum auf den Zielzustand (ease-out). */
    private fun animateTo(targetZoom: Float, targetLat: Double, targetLon: Double, anchorX: Float, anchorY: Float, durationMs: Long) {
        zoomAnimator?.cancel()
        val fromZoom = zoom
        val fromLat = centerLat
        val fromLon = centerLon
        var dLon = wrapLon(targetLon) - fromLon
        if (dLon > 180.0) dLon -= 360.0
        if (dLon < -180.0) dLon += 360.0
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = durationMs
        animator.addUpdateListener { a ->
            val t = a.animatedValue as Float
            val e = 1f - (1f - t) * (1f - t) // ease-out
            val newZoom = fromZoom + (targetZoom.coerceIn(minZoom, maxZoom) - fromZoom) * e
            // Anker konservieren: Zoom-Schritt um den Anker herum ausgleichen.
            val step = newZoom / max(zoom, 0.001f) - 1f
            zoom = newZoom
            if (step != 0f) {
                val w = width.toFloat()
                val h = height.toFloat()
                val offX = anchorX - w / 2f
                val offY = anchorY - h / 2f
                if (hypot(offX.toDouble(), offY.toDouble()) < radius(zoom)) {
                    rotateByPx(-offX * step, -offY * step)
                }
            }
            centerLat = fromLat + (targetLat - fromLat) * e
            centerLon = wrapLon(fromLon + dLon * e)
            notifyScale()
            scheduleRebuild()
        }
        zoomAnimator = animator
        animator.start()
    }

    /** Animiertes Zentrieren auf einen Ort mit Zoomstufe (z. B. nach Tap auf eine Kachel). */
    fun zoomTo(lat: Double, lon: Double, targetZoom: Float, animate: Boolean = true) {
        userMoved = true
        cancelFling()
        val targetLat = lat.coerceIn(-85.0, 85.0)
        val targetLon = wrapLon(lon)
        if (!animate) {
            zoomAnimator?.cancel()
            centerLat = targetLat
            centerLon = targetLon
            zoom = targetZoom.coerceIn(minZoom, maxZoom)
            notifyScale()
            scheduleRebuild()
            return
        }
        animateTo(targetZoom, targetLat, targetLon, width / 2f, height / 2f, 500)
    }

    /** Zurück auf die Weltansicht (Szenen-Mittelpunkt, Zoom 1). */
    fun resetToWorld() {
        val f = scene.focus
        zoomTo(f?.lat?.coerceIn(-35.0, 35.0) ?: 45.0, f?.lon ?: 15.0, 1f)
    }

    /** Zoom-Schritt (Knopf): hinein ×1.6, hinaus ÷1.6. */
    fun zoomStep(factor: Float) {
        userMoved = true
        cancelFling()
        zoomAnimator?.cancel()
        zoomAt(zoom * factor, width / 2f, height / 2f, animate = true)
    }

    private fun cancelFling() {
        flingRunnable?.let { handler.removeCallbacks(it) }
        flingRunnable = null
    }

    private fun startFling(vx: Float, vy: Float) {
        cancelFling()
        var velX = vx
        var velY = vy
        var last = System.currentTimeMillis()
        val r = object : Runnable {
            override fun run() {
                val now = System.currentTimeMillis()
                val dt = ((now - last) / 1000.0).coerceIn(0.0, 0.1)
                last = now
                if (dt > 0.0 && hypot(velX.toDouble(), velY.toDouble()) > 25.0) {
                    rotateByPx(velX * dt.toFloat(), velY * dt.toFloat())
                    val decay = exp(-3.0 * dt)
                    velX = (velX * decay).toFloat()
                    velY = (velY * decay).toFloat()
                    scheduleRebuild()
                    flingRunnable = this
                    handler.postDelayed(this, 16)
                } else {
                    flingRunnable = null
                }
            }
        }
        flingRunnable = r
        handler.post(r)
    }

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            cancelFling()
            zoomAnimator?.cancel()
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (!interactive || scaleDetector.isInProgress) return false
            userMoved = true
            gestureActive = true
            // distanceX/Y ist e1−e2, also der NEGIERTE Fingerweg; rotateByPx
            // erwartet den Fingerweg (Inhalt folgt dem Finger wie beim alten Globus).
            rotateByPx(-distanceX, -distanceY)
            scheduleRebuild()
            handler.postDelayed({ gestureActive = false; scheduleRebuild() }, 120)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (!interactive) return false
            startFling(velocityX, velocityY)
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (!interactive) return false
            userMoved = true
            val target = if (zoom < 12f) (zoom * 1.6f).coerceAtMost(maxZoom) else 1f
            zoomAt(target, e.x, e.y, animate = true)
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!interactive) return false
            tapDetected = true // performClick() läuft in onTouchEvent bei ACTION_UP
            val hit = hitBadge(e.x, e.y)
            if (hit != null) onAirportTap?.invoke(hit)
            return true
        }
    })

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (!interactive) return false
            userMoved = true
            gestureActive = true
            zoomAt(zoom * detector.scaleFactor, detector.focusX, detector.focusY, animate = false)
            handler.postDelayed({ gestureActive = false; scheduleRebuild() }, 120)
            return true
        }
    })

    /** Liefert den Badge unter dem Tap (Trefferfläche etwas vergrößert), sonst null. */
    private fun hitBadge(x: Float, y: Float): String? {
        val b = built ?: return null
        val slop = 8f * density
        for (i in b.badges.indices.reversed()) {
            val r = b.badges[i].rect
            if (x >= r.left - slop && x <= r.right + slop && y >= r.top - slop && y <= r.bottom + slop) {
                return b.badges[i].code
            }
        }
        return null
    }

    /** Vom GestureDetector bei Single-Tap gesetzt; performClick() folgt in onTouchEvent. */
    private var tapDetected = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive) return super.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP && tapDetected) {
            tapDetected = false
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    // ---------------------------------------------------------------- Lebenszyklus

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        notifyScale()
        scheduleRebuild()
    }

    /** Vom Fragment in onResume weiterzuleiten. */
    fun onResume() {
        paused = false
        scheduleRebuild()
    }

    /** Vom Fragment in onPause weiterzuleiten: stoppt Fling und Aufbau. */
    fun onPause() {
        paused = true
        cancelFling()
        zoomAnimator?.cancel()
    }

    override fun onDetachedFromWindow() {
        cancelFling()
        zoomAnimator?.cancel()
        buildExecutor.shutdown()
        super.onDetachedFromWindow()
    }

    private companion object {
        /** Basis-Routenbreite in dp (die Ansichts-Skala multipliziert drauf). */
        const val ROUTE_BASE_WIDTH_DP = 3.2f
        /** Maximale Punkte pro Land-Path (Skia-Vertex-Limit ~65535 pro Mesh). */
        const val MAX_PATH_POINTS = 8192
        /** Radius des Standort-Punkts bei Städten/Hauptstädten in dp. */
        const val LABEL_DOT_RADIUS_DP = 2.2f
        /** Satellitenbild-Textur (Blue Marble, equirektangular, 2048x1024). */
        const val SATELLITE_ASSET = "globe/earth_satellite_2048.jpg"
        /** Mesh-Auflösung des Satellitenbilds (Quads). */
        const val SAT_MESH_W = 96
        const val SAT_MESH_H = 48
        /** Deckkraft der nicht verbundenen Badges bei Auswahl (deutlich gedimmt). */
        const val MUTED_BADGE_FILL_ALPHA = 70
        const val MUTED_BADGE_RING_ALPHA = 60
        const val MUTED_BADGE_TEXT_ALPHA = 150
    }
}
