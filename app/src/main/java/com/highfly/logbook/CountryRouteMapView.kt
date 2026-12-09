package com.highfly.logbook

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.view.ViewTreeObserver
import androidx.core.content.ContextCompat
import com.google.android.material.color.MaterialColors
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import kotlin.math.hypot

/** Anteil der kleineren Bildschirmkante, den ein abfliegendes Flugzeug zurücklegt. */
private const val DEPARTURE_TRAVEL_SCREEN_FRACTION = 0.9f

/** Anteil der kleineren Bildschirmkante für die Länge der verblassenden Spur. */
private const val DEPARTURE_TRAIL_SCREEN_FRACTION = 0.3f

/** Dauer eines vollen Umlaufs der Abflug-Animation in Millisekunden. */
private const val DEPARTURE_PERIOD_MS = 12000L

/** Versatz zwischen zwei startenden Flugzeugen, als Anteil des Umlaufs. */
private const val DEPARTURE_STAGGER = 0.14f

/** Anteil des Umlaufs, in dem ein Flugzeug fliegt; danach folgt eine Pause. */
private const val DEPARTURE_TRAVEL_FRACTION = 0.72f

/** Abstand zweier Animationsbilder in Millisekunden. */
private const val DEPARTURE_FRAME_MS = 33L

/** Kantenlänge des Flugzeugsymbols der Animation. */
private const val DEPARTURE_PLANE_DP = 15f

/** Höchste Deckkraft der Abflugspur. */
private const val DEPARTURE_TRAIL_ALPHA = 235

/**
 * Karte zur Länderseite des Dashboards: ein Ausschnitt der offline gezeichneten
 * Weltkarte, auf das gewählte Land gezoomt.
 *
 * Das Land wird mit der Akzentfarbe hervorgehoben. Die angeflogenen Flughäfen
 * stehen als Badges mit ihrem IATA-Code. Verbindungen innerhalb des Landes
 * werden als ganze Großkreis-Linien gezeichnet; Verbindungen ins Ausland nur
 * als kurze Linie direkt am Flughafen des Landes, die nach außen schnell
 * verblasst - so ist sichtbar, dass von dort ins Ausland geflogen wurde, ohne
 * dass der ganze Strich über die Karte läuft.
 *
 * Anders als [LayoverCountryMapView] ist diese Karte frei bedienbar: Der
 * Nutzer kann zoomen und verschieben, darf aber nicht weiter herauszoomen als
 * die Ansicht, die das Land anfangs füllt.
 *
 * Dieselbe Karte dient der Flughafen-Detailseite ohne [country]: Dort startet
 * sie über [focusAirportClose] dicht am Flughafen, damit die abgehenden
 * Strecken zu sehen sind; [zoomToRoutes] holt anschließend alle Verbindungen
 * animiert ins Bild.
 */
class CountryRouteMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : MapView(context, attrs) {

    /** Eine geflogene Verbindung als Großkreis-Bogen, [points] schon entfaltet. */
    data class RouteLine(
        val from: String,
        val to: String,
        val points: List<GeoPoint>,
        val count: Int
    )

    private var country: CountryShapes.Country? = null
    private var airports: List<CountryDetailModel.AirportMarker> = emptyList()
    private var domestic: List<RouteLine> = emptyList()
    private var international: List<RouteLine> = emptyList()
    private var focus: CountryDetailModel.GeoBox? = null

    /** Angeklickter Flughafen, dessen Verbindungen hervorgehoben werden. */
    private var selectedAirport: String? = null

    /**
     * Enger Anfangsausschnitt der Flughafen-Detailseite. Ist er gesetzt,
     * startet die Karte dicht am Flughafen statt auf der ganzen Strecke.
     */
    private var initialBox: BoundingBox? = null

    /**
     * Meldet der Länderseite den angeklickten Flughafen (null, sobald keiner
     * mehr ausgewählt ist), damit sie ihren Detailtext ein- und ausblenden
     * kann.
     */
    var onAirportSelectionChanged: ((String?) -> Unit)? = null

    /** Zoomstufe der Länderansicht; dorthin kehrt die Karte ohne Auswahl zurück. */
    private var countryMinZoom: Double = 1.0

    private var fitted = false
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
        removeOnGlobalLayoutListener()
        fitToCountry()
    }

    private val landOverlay = OfflineLandOverlay(context)
    private val borderOverlay = OfflineBorderOverlay(context)
    private var loadThread: Thread? = null

    /**
     * Abflug-Animation der Flughafen-Detailseite: kleine Flugzeuge starten vom
     * hervorgehobenen Flughafen in Richtung jeder Verbindung und ziehen eine
     * verblassende Spur hinter sich her. Läuft nur, solange die Seite sichtbar
     * ist, und nur, wenn der Nutzer Systemanimationen nicht abgeschaltet hat.
     */
    private var departureEnabled = false
    private var departureStartMs = 0L
    private var departureTickerActive = false

    /** Flugzeugsymbol der Abflug-Animation, in der Akzentfarbe getönt. */
    private val departurePlane: Drawable? =
        ContextCompat.getDrawable(context, R.drawable.ic_flight)?.mutate()

    /** Takt der Animation: stößt das Neuzeichnen der Karte an. */
    private val departureTicker = object : Runnable {
        override fun run() {
            if (!departureEnabled || !isAttachedToWindow) {
                departureTickerActive = false
                return
            }
            invalidate()
            postDelayed(this, DEPARTURE_FRAME_MS)
        }
    }

    /** Akzentfarbe des aktiven Schemas (bei LH #FF996800) für Strecke und Flugzeug. */
    private val accentColor by lazy {
        AirlineSchemes.accentColor(context)
    }

    /** Primärfarbe des aktiven Schemas (bei LH #05164D) für die Flughafen-Badges. */
    private val primaryColor by lazy {
        AirlineSchemes.primaryColor(context)
    }

    /** Grau für die zurücktretenden Verbindungen bei aktiver Auswahl. */
    private val mutedColor by lazy {
        MaterialColors.getColor(
            this, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
    }

    /** Farbe für den Landhintergrund, wie die Weltkarte sie im Dunkelmodus nutzt. */
    private val isDark = (resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    init {
        // Vollständig offline: keine Netzwerk-Kacheln, nur die eigenen Overlays.
        setUseDataConnection(false)
        overlayManager.tilesOverlay.isEnabled = false
        overlayManager.tilesOverlay.setLoadingBackgroundColor(Color.TRANSPARENT)
        overlayManager.tilesOverlay.setLoadingLineColor(Color.TRANSPARENT)
        tileProvider.clearTileCache()

        setBuiltInZoomControls(false)
        setMultiTouchControls(true)
        setVerticalMapRepetitionEnabled(false)
        setHorizontalMapRepetitionEnabled(false)
        setScrollableAreaLimitDouble(
            BoundingBox(85.05, 180.0, -85.05, -180.0)
        )
        minZoomLevel = 1.0
        maxZoomLevel = WorldMapFragment.MAX_ZOOM
        controller.setZoom(1.0)
        controller.setCenter(GeoPoint(25.0, 0.0))

        val ocean = if (isDark) Color.rgb(20, 30, 40) else Color.rgb(174, 202, 226)
        val land = if (isDark) Color.rgb(52, 65, 76) else Color.rgb(222, 226, 220)
        val coast = if (isDark) Color.rgb(75, 90, 102) else Color.rgb(150, 160, 152)
        landOverlay.setColors(ocean, land, coast)

        val borderColor = if (isDark) Color.rgb(120, 132, 144) else Color.rgb(128, 140, 130)
        borderOverlay.setColor(borderColor)

        departurePlane?.setTint(accentColor)

        startLoading()
    }

    /** Setzt Land, Flughäfen und Verbindungen für den Ausschnitt. */
    fun setData(
        country: CountryShapes.Country?,
        airports: List<CountryDetailModel.AirportMarker>,
        domestic: List<RouteLine>,
        international: List<RouteLine>
    ) {
        this.country = country
        this.airports = airports
        this.domestic = domestic
        this.international = international
        selectedAirport = null
        fitted = false
        rebuildOverlays()
        fitWhenReady()
    }

    /** Setzt den Fokus für [zoomToFocus]; null blendet den Knopf aus. */
    fun setFocus(box: CountryDetailModel.GeoBox?) {
        focus = box
    }

    /**
     * Startet dicht am gewählten Flughafen: nur seine nächste Umgebung ist zu
     * sehen, die Verbindungen laufen aus dem Bild heraus. [zoomToRoutes] holt
     * später alle Verbindungen ins Bild. Wird nach [setData] aufgerufen.
     */
    fun focusAirportClose(code: String, spanDegrees: Double = CLOSE_SPAN_DEGREES) {
        selectedAirport = code
        val airport = airports.firstOrNull { it.iata == code }
        initialBox = airport?.let { closeBox(it, spanDegrees) }
        fitted = false
        rebuildOverlays()
        fitWhenReady()
        invalidate()
    }

    /**
     * Zoomt animiert auf alle Verbindungen des gewählten Flughafens - der
     * Herauszoom-Knopf der Flughafen-Detailseite.
     */
    fun zoomToRoutes() {
        if (selectedAirport == null || width <= 0 || height <= 0) return
        minZoomLevel = 1.0
        fitToSelectedAirport()
        invalidate()
    }

    /**
     * Startet die Abflug-Animation: Flugzeuge starten vom hervorgehobenen
     * Flughafen in Richtung jeder Verbindung. Ohne hervorgehobenen Flughafen
     * (etwa auf der Länderseite) passiert nichts, ebenso wenn der Nutzer
     * Systemanimationen abgeschaltet hat.
     */
    fun playDepartureAnimation() {
        if (departureEnabled || !animationsEnabled()) return
        departureEnabled = true
        departureStartMs = SystemClock.uptimeMillis()
        rebuildOverlays()
        startDepartureTicker()
    }

    /** Ob Systemanimationen laufen dürfen (Einstellung "Animationsdauer"). */
    private fun animationsEnabled(): Boolean =
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) != 0f

    private fun startDepartureTicker() {
        if (departureTickerActive || !departureEnabled || !isAttachedToWindow) return
        departureTickerActive = true
        postDelayed(departureTicker, DEPARTURE_FRAME_MS)
    }

    private fun stopDepartureTicker() {
        departureTickerActive = false
        removeCallbacks(departureTicker)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) startDepartureTicker() else stopDepartureTicker()
    }

    override fun onResume() {
        super.onResume()
        startDepartureTicker()
    }

    override fun onPause() {
        stopDepartureTicker()
        super.onPause()
    }

    /** Enger Kasten um einen Flughafen, notfalls an die Datumslinie gelegt. */
    private fun closeBox(
        airport: CountryDetailModel.AirportMarker,
        span: Double
    ): BoundingBox {
        var west = airport.lon - span
        var east = airport.lon + span
        if (west < -180.0) {
            west = -180.0
            east = -180.0 + 2 * span
        }
        if (east > 180.0) {
            east = 180.0
            west = 180.0 - 2 * span
        }
        return BoundingBox(
            (airport.lat + span).coerceAtMost(85.0),
            east,
            (airport.lat - span).coerceAtLeast(-85.0),
            west
        )
    }

    /**
     * Zoomt animiert auf alle angeflogenen Flughäfen des Landes. Die Box
     * kommt aus [CountryDetailModel.focusBounds] und umschließt nur die
     * Flughäfen - nicht das ganze Land mit seinen Überseegebieten, deren
     * Umrisse den Ausschnitt sonst winzig machten. Weiter hereinzoomen kann
     * der Nutzer danach selbst. Eine aktive Flughafen-Auswahl wird dabei
     * aufgehoben: Der Knopf führt zurück zur Länderansicht.
     */
    fun zoomToFocus() {
        val box = focus ?: return
        if (width <= 0 || height <= 0) return
        if (selectedAirport != null) {
            selectedAirport = null
            minZoomLevel = countryMinZoom
            rebuildOverlays()
            onAirportSelectionChanged?.invoke(null)
        }
        zoomToBoundingBox(
            BoundingBox(box.maxLat, box.maxLon, box.minLat, box.minLon),
            true,
            (24 * resources.displayMetrics.density).toInt()
        )
        invalidate()
    }

    /** Reaktion auf einen Tipp auf ein Flughafen-Badge. */
    private fun handleAirportTap(code: String) {
        if (selectedAirport == code) {
            // Nochmal getippt: Auswahl aufheben, zurück zur Länderansicht.
            selectedAirport = null
            minZoomLevel = countryMinZoom
            rebuildOverlays()
            onAirportSelectionChanged?.invoke(null)
            zoomToFocus()
        } else {
            // Neuer Flughafen: seine Verbindungen hervorheben und so weit
            // herauszoomen, dass alle sichtbar sind.
            selectedAirport = code
            rebuildOverlays()
            onAirportSelectionChanged?.invoke(code)
            fitToSelectedAirport()
        }
        invalidate()
    }

    /**
     * Zoomt heraus, bis alle Verbindungen des ausgewählten Flughafens im Bild
     * sind. Die Box umschließt die kompletten Bögen der betroffenen Routen;
     * Längengrade über die Datumslinie werden um den Flughafen herum
     * eingeordnet, damit auch Strecken bis zur Antipode zusammenhängend
     * erscheinen.
     */
    private fun fitToSelectedAirport() {
        val selected = selectedAirport ?: return
        if (width <= 0 || height <= 0) return
        val routes = (domestic + international).filter {
            it.from == selected || it.to == selected
        }
        if (routes.isEmpty()) return
        val reference = airports.firstOrNull { it.iata == selected }?.lon ?: return

        var west = Double.MAX_VALUE
        var east = -Double.MAX_VALUE
        var north = -Double.MAX_VALUE
        var south = Double.MAX_VALUE
        for (route in routes) {
            for (point in route.points) {
                val lon = unwind(point.longitude, reference)
                if (lon < west) west = lon
                if (lon > east) east = lon
                if (point.latitude > north) north = point.latitude
                if (point.latitude < south) south = point.latitude
            }
        }
        if (west == Double.MAX_VALUE) return
        if (east - west < SELECTION_MIN_SPAN) east = west + SELECTION_MIN_SPAN
        if (north - south < SELECTION_MIN_SPAN) north = south + SELECTION_MIN_SPAN
        // Überschreitet die Box die Datumslinie, wird sie um 360 Grad in die
        // sichtbare Welt [-180, 180] geschoben; sonst schrumpfte sie beim
        // Beschneiden auf einen winzigen Streifen am Kartenrand.
        var center = (west + east) / 2.0
        while (center > 180.0) {
            west -= 360.0
            east -= 360.0
            center -= 360.0
        }
        while (center < -180.0) {
            west += 360.0
            east += 360.0
            center += 360.0
        }
        west = west.coerceIn(-180.0, 180.0)
        east = east.coerceIn(-180.0, 180.0)
        if (west >= east) east = (west + 1.0).coerceAtMost(180.0)
        north = north.coerceIn(-85.0, 85.0)
        south = south.coerceIn(-85.0, 85.0)
        if (south >= north) north = (south + 1.0).coerceAtMost(85.0)

        // Für die Verbindungen darf die Karte weiter herauszoomen als für das
        // Land; [zoomToFocus] stellt die Länderansicht wieder her.
        minZoomLevel = 1.0
        zoomToBoundingBox(
            BoundingBox(north, east, south, west),
            true,
            (24 * resources.displayMetrics.density).toInt()
        )
        invalidate()
    }

    /** Land, Grenzen und danach Hervorhebung, Linien und Badges als Overlays. */
    private fun rebuildOverlays() {
        overlayManager.overlays().clear()
        if (landOverlay.isLoaded) overlayManager.overlays().add(landOverlay)
        if (borderOverlay.isLoaded) overlayManager.overlays().add(borderOverlay)

        overlayManager.overlays().add(
            CountryDataOverlay(
                country = country,
                airports = airports,
                domestic = domestic,
                international = international,
                accent = accentColor,
                primary = primaryColor,
                muted = mutedColor,
                density = resources.displayMetrics.density,
                selection = selectedAirport,
                onAirportTap = { handleAirportTap(it) },
                departure = departureEnabled,
                departureClockMs = { SystemClock.uptimeMillis() - departureStartMs },
                plane = departurePlane
            )
        )
        invalidate()
    }

    private fun startLoading() {
        loadThread = Thread {
            landOverlay.load()
            borderOverlay.load()
            post {
                rebuildOverlays()
                fitToCountry()
            }
        }.apply { start() }
    }

    /** Führt den Ausschnitt nach dem ersten Layout auf das Land zusammen. */
    private fun fitWhenReady() {
        if (width <= 0 || height <= 0) {
            viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        } else {
            fitToCountry()
        }
    }

    private fun removeOnGlobalLayoutListener() {
        viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
    }

    private fun fitToCountry() {
        if (fitted || width <= 0 || height <= 0) return
        val close = initialBox
        val box = close ?: bounds() ?: return
        fitted = true
        if (close != null) {
            // Die Flughafen-Detailseite startet dicht am Flughafen; die Sperre
            // muss vorher fallen, sonst bliebe die enge Ansicht am alten
            // Maßstab hängen. Der Nutzer darf danach herauszoomen, der Knopf
            // holt alle Verbindungen ins Bild.
            minZoomLevel = 1.0
        }
        zoomToBoundingBox(box, false, (24 * resources.displayMetrics.density).toInt())
        if (close == null) {
            // Nicht weiter herauszoomen als die eingangs gezeigte Füllung: Der
            // Ausschnitt ist auf das Land gerichtet, herauszoomen brächte nur
            // fremde Teile der Weltkarte ins Bild.
            minZoomLevel = zoomLevelDouble
            countryMinZoom = zoomLevelDouble
        }
        invalidate()
    }

    /**
     * Bounding-Box für [zoomToBoundingBox]: die des Landes, sonst - wenn das
     * Land keine Umrisse hat - die der angeflogenen Flughäfen. Längengrade,
     * die über die Datumslinie reichen, werden um den Ankerpunkt des Landes
     * herum gelegt und danach auf die sichtbare Welt [-180, 180] beschnitten,
     * damit die Box nie fast 360 Grad breit wirkt.
     */
    private fun bounds(): BoundingBox? {
        val shape = country
        if (shape != null) {
            val reference = shape.labelLon
            var west = Double.MAX_VALUE
            var east = -Double.MAX_VALUE
            for (ring in shape.rings) {
                var i = 0
                while (i + 1 < ring.size) {
                    val lon = unwind(ring[i].toDouble(), reference)
                    if (lon < west) west = lon
                    if (lon > east) east = lon
                    i += 2
                }
            }
            if (west == Double.MAX_VALUE) return null
            if (east - west < 1.0) east = west + 1.0
            west = west.coerceIn(-180.0, 180.0)
            east = east.coerceIn(-180.0, 180.0)
            if (west >= east) east = (west + 1.0).coerceAtMost(180.0)
            val north = shape.maxLat.coerceIn(-85.0, 85.0)
            val south = shape.minLat.coerceIn(-85.0, 85.0)
            return BoundingBox(north, east, south, west)
        }

        if (airports.isEmpty()) return null
        val reference = airports.first().lon
        var west = Double.MAX_VALUE
        var east = -Double.MAX_VALUE
        var north = -Double.MAX_VALUE
        var south = Double.MAX_VALUE
        for (airport in airports) {
            val lon = unwind(airport.lon, reference)
            if (lon < west) west = lon
            if (lon > east) east = lon
            if (airport.lat > north) north = airport.lat
            if (airport.lat < south) south = airport.lat
        }
        if (east - west < 1.0) east = west + 1.0
        if (north - south < 1.0) north = south + 1.0
        west = west.coerceIn(-180.0, 180.0)
        east = east.coerceIn(-180.0, 180.0)
        if (west >= east) east = (west + 1.0).coerceAtMost(180.0)
        return BoundingBox(
            north.coerceIn(-85.0, 85.0),
            east,
            south.coerceIn(-85.0, 85.0),
            west
        )
    }

    /** Verschiebt einen Längengrad nahe an [reference], über die Datumslinie. */
    private fun unwind(lon: Double, reference: Double): Double {
        var value = lon
        while (value - reference > 180.0) value -= 360.0
        while (reference - value > 180.0) value += 360.0
        return value
    }

    override fun onDetach() {
        stopDepartureTicker()
        loadThread?.interrupt()
        loadThread = null
        super.onDetach()
    }

    /**
     * Zeichnet Land, Verbindungen und Flughafen-Badges. Die Ringe des Landes
     * werden wie die Landoverlays über dieselbe Projektion gezeichnet, also
     * deckungsgleich mit der Weltkarte.
     */
    private class CountryDataOverlay(
        private val country: CountryShapes.Country?,
        private val airports: List<CountryDetailModel.AirportMarker>,
        private val domestic: List<RouteLine>,
        private val international: List<RouteLine>,
        private val accent: Int,
        private val primary: Int,
        private val muted: Int,
        private val density: Float,
        private val selection: String?,
        private val onAirportTap: (String) -> Unit,
        private val departure: Boolean,
        private val departureClockMs: () -> Long,
        private val plane: Drawable?
    ) : Overlay() {

        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            alpha = 55
            style = Paint.Style.FILL
        }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }
        private val routePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            alpha = ROUTE_ALPHA
            style = Paint.Style.STROKE
            strokeWidth = 1.3f * density
            strokeCap = Paint.Cap.ROUND
        }
        /** Hervorgehoben: die Verbindungen des angeklickten Flughafens. */
        private val selectedRoutePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            alpha = 255
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * density
            strokeCap = Paint.Cap.ROUND
        }
        /** Ausgegraut: alle übrigen Verbindungen, solange eine Auswahl steht. */
        private val mutedRoutePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            alpha = 140
            style = Paint.Style.STROKE
            strokeWidth = 1.3f * density
            strokeCap = Paint.Cap.ROUND
        }
        private val stubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            alpha = STUB_START_ALPHA
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            strokeCap = Paint.Cap.ROUND
        }
        /** Ausgegrauter Stummel für die übrigen Auslandsflüge bei Auswahl. */
        private val mutedStubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            alpha = STUB_START_ALPHA
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            strokeCap = Paint.Cap.ROUND
        }
        private val badgeLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 8.5f * density
            isFakeBoldText = true
        }
        private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            // Dreilettercode-Badges in der Primärfarbe des Schemas (wie auf der
            // Weltkugel), nicht in der Akzentfarbe.
            color = primary
            alpha = 235
            style = Paint.Style.FILL
        }
        private val badgeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            alpha = 200
        }
        /** Ausgegrauter Badge: ein Flughafen ohne Bezug zur aktiven Auswahl. */
        private val dimmedBadgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            alpha = 120
            style = Paint.Style.FILL
        }
        private val dimmedBadgeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            alpha = 100
        }
        /** Ring um den ausgewählten Flughafen, damit er sofort auffällt. */
        private val selectedBadgeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            alpha = 255
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
        }
        private val reusePoint = Point()

        /** Farbe der Abflugspur: die Akzentfarbe mit der Deckkraft der Spur. */
        private val trailColor = Color.argb(
            DEPARTURE_TRAIL_ALPHA,
            Color.red(accent),
            Color.green(accent),
            Color.blue(accent)
        )
        private val departurePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val departurePath = Path()
        private val departureHead = FloatArray(3)
        private val departureTail = FloatArray(3)
        private val planeBounds = Rect()
        private val planeSize = DEPARTURE_PLANE_DP * density

        /** Projektionspuffer des aktuellen Streckenzugs, wächst bei Bedarf. */
        private var scratch = FloatArray(0)

        override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
            if (shadow) return
            val projection = mapView.projection

            drawCountry(canvas, projection)
            drawRoutes(canvas, mapView, projection)
            drawDepartures(canvas, mapView, projection)
            drawAirports(canvas, projection)
            drawDestinationBadges(canvas, projection)
            // Ganz zuletzt: der angeklickte Flughafen liegt damit immer über
            // allen anderen Badges und bleibt im Vordergrund.
            drawSelectedAirport(canvas, projection)
        }

        /** Tipp auf ein Badge wählt den Flughafen aus, ein zweiter hebt es auf. */
        override fun onSingleTapConfirmed(
            event: android.view.MotionEvent,
            mapView: MapView
        ): Boolean {
            if (airports.isEmpty()) return false
            val hit = 40f * density
            var best: String? = null
            var bestDist = Float.MAX_VALUE
            for (airport in airports) {
                mapView.projection.toPixels(GeoPoint(airport.lat, airport.lon), reusePoint)
                val dx = event.x - reusePoint.x
                val dy = event.y - reusePoint.y
                val dist = hypot(dx, dy)
                if (dist <= hit && dist < bestDist) {
                    best = airport.iata
                    bestDist = dist
                }
            }
            if (best != null) {
                onAirportTap(best)
                return true
            }
            // Tipp auf die freie Karte bei aktiver Auswahl beendet diese.
            if (selection != null) {
                onAirportTap(selection)
                return true
            }
            return false
        }

        /** Land in Akzentfarbe hervorheben, wenn Umrisse vorliegen. */
        private fun drawCountry(canvas: Canvas, projection: org.osmdroid.views.Projection) {
            val shape = country ?: return
            val path = Path()
            for (ring in shape.rings) {
                var i = 0
                var started = false
                while (i + 1 < ring.size) {
                    val lon = ring[i].toDouble()
                    val lat = ring[i + 1].toDouble()
                    projection.toPixels(GeoPoint(lat, lon), reusePoint)
                    val x = reusePoint.x.toFloat()
                    val y = reusePoint.y.toFloat()
                    if (started) path.lineTo(x, y) else path.moveTo(x, y)
                    started = true
                    i += 2
                }
                if (started) path.close()
            }
            if (path.isEmpty) return
            canvas.drawPath(path, fill)
            canvas.drawPath(path, stroke)
        }

        /**
         * Inlandsrouten ganz, Auslandsflüge als kurze, verblassende Linie.
         * Mit Auswahl werden die Verbindungen des angeklickten Flughafens -
         * Inland wie Ausland - komplett und betont gezeichnet, ihre Ziele im
         * Ausland als Badges. Alle übrigen Verbindungen bleiben sichtbar,
         * treten aber ausgegraut zurück.
         */
        private fun drawRoutes(
            canvas: Canvas,
            mapView: MapView,
            projection: org.osmdroid.views.Projection
        ) {
            val selected = selection
            for (route in domestic) {
                val isSelectedRoute = selected != null &&
                    (route.from == selected || route.to == selected)
                drawFullLine(
                    canvas, projection, route,
                    when {
                        isSelectedRoute -> selectedRoutePaint
                        selected == null -> routePaint
                        else -> mutedRoutePaint
                    }
                )
            }
            if (international.isEmpty()) return
            val stubLen = (minOf(mapView.width, mapView.height) * STUB_SCREEN_FRACTION)
                .coerceIn(MIN_STUB_DP * density, MAX_STUB_DP * density)
            for (route in international) {
                val isSelectedRoute = selected != null &&
                    (route.from == selected || route.to == selected)
                if (isSelectedRoute) {
                    drawFullLine(canvas, projection, route, selectedRoutePaint)
                } else {
                    drawFadingStub(
                        canvas, projection, route.points, stubLen,
                        if (selected == null) stubPaint else mutedStubPaint
                    )
                }
            }
        }

        /**
         * Die Abflug-Animation: vom hervorgehobenen Flughafen starten kleine
         * Flugzeuge in Richtung jeder Verbindung und ziehen eine verblassende
         * Spur hinter sich her. Jede Verbindung ist eine eigene Bahn; der
         * Versatz [DEPARTURE_STAGGER] sorgt dafür, dass sie nacheinander
         * starten statt alle zugleich. Gezeichnet werden nur die ersten
         * [DEPARTURE_TRAVEL_SCREEN_FRACTION] der kleineren Bildschirmkante, damit
         * die Flugzeuge auch dicht am Flughafen sichtbar bleiben.
         */
        private fun drawDepartures(
            canvas: Canvas,
            mapView: MapView,
            projection: org.osmdroid.views.Projection
        ) {
            if (!departure) return
            val selected = selection ?: return
            val symbol = plane ?: return
            val routes = if (international.isEmpty()) domestic else domestic + international
            if (routes.isEmpty()) return
            val clock = departureClockMs()
            val minSide = minOf(mapView.width, mapView.height).toFloat()
            val travelCap = minSide * DEPARTURE_TRAVEL_SCREEN_FRACTION
            val trailLength = minSide * DEPARTURE_TRAIL_SCREEN_FRACTION
            var index = 0
            for (route in routes) {
                val points = orientedPoints(route, selected) ?: continue
                val fraction = RouteDeparture.planeFraction(
                    clock,
                    DEPARTURE_PERIOD_MS,
                    index,
                    DEPARTURE_STAGGER,
                    DEPARTURE_TRAVEL_FRACTION
                )
                if (fraction != null) {
                    drawDeparture(canvas, projection, points, fraction, travelCap, trailLength, symbol)
                }
                index++
            }
        }

        /** Der Streckenzug so gedreht, dass er am Flughafen [selected] beginnt. */
        private fun orientedPoints(route: RouteLine, selected: String): List<GeoPoint>? =
            when (selected) {
                route.from -> route.points
                route.to -> route.points.asReversed()
                else -> null
            }

        /**
         * Ein einzelnes abfliegendes Flugzeug: projiziert die Strecke, zeichnet
         * die verblassende Spur und setzt das Symbol an ihre Spitze.
         */
        private fun drawDeparture(
            canvas: Canvas,
            projection: org.osmdroid.views.Projection,
            points: List<GeoPoint>,
            fraction: Float,
            travelCap: Float,
            trailLength: Float,
            symbol: Drawable
        ) {
            val count = points.size
            if (count < 2) return
            val needed = count * 2
            if (scratch.size < needed) scratch = FloatArray(needed)
            val projected = scratch
            var i = 0
            for (point in points) {
                projection.toPixels(point, reusePoint)
                projected[i++] = reusePoint.x.toFloat()
                projected[i++] = reusePoint.y.toFloat()
            }
            val total = RouteDeparture.length(projected, count)
            if (total <= 0f) return
            val travel = minOf(total, travelCap)
            val head = fraction * travel
            val tail = (head - trailLength).coerceAtLeast(0f)
            if (!RouteDeparture.pointAt(projected, count, head, departureHead)) return
            RouteDeparture.pointAt(projected, count, tail, departureTail)
            drawDepartureTrail(canvas, projected, count, tail, head)
            drawDeparturePlane(canvas, symbol)
        }

        /** Die Spur: der zurückgelegte Abschnitt, hinten verblassend nach vorn. */
        private fun drawDepartureTrail(
            canvas: Canvas,
            points: FloatArray,
            count: Int,
            tail: Float,
            head: Float
        ) {
            departurePath.reset()
            if (head - tail <= 0.5f) return
            var covered = 0f
            var moved = false
            var i = 1
            while (i < count) {
                val ax = points[(i - 1) * 2]
                val ay = points[(i - 1) * 2 + 1]
                val dx = points[i * 2] - ax
                val dy = points[i * 2 + 1] - ay
                val segment = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (segment > 0f) {
                    val next = covered + segment
                    if (next >= tail && covered <= head) {
                        val t0 = ((tail - covered) / segment).coerceIn(0f, 1f)
                        val t1 = ((head - covered) / segment).coerceIn(0f, 1f)
                        val x0 = ax + dx * t0
                        val y0 = ay + dy * t0
                        val x1 = ax + dx * t1
                        val y1 = ay + dy * t1
                        if (moved) departurePath.lineTo(x0, y0)
                        else {
                            departurePath.moveTo(x0, y0)
                            moved = true
                        }
                        departurePath.lineTo(x1, y1)
                    }
                    covered = next
                }
                i++
            }
            if (!moved) return
            departurePaint.shader = LinearGradient(
                departureTail[0], departureTail[1],
                departureHead[0], departureHead[1],
                Color.TRANSPARENT, trailColor, Shader.TileMode.CLAMP
            )
            canvas.drawPath(departurePath, departurePaint)
            departurePaint.shader = null
        }

        /** Das Flugzeugsymbol an der Spitze der Spur, in Fahrtrichtung gedreht. */
        private fun drawDeparturePlane(canvas: Canvas, symbol: Drawable) {
            val half = planeSize / 2f
            canvas.save()
            canvas.rotate(departureHead[2], departureHead[0], departureHead[1])
            planeBounds.set(
                (departureHead[0] - half).toInt(),
                (departureHead[1] - half).toInt(),
                (departureHead[0] + half).toInt(),
                (departureHead[1] + half).toInt()
            )
            symbol.bounds = planeBounds
            symbol.draw(canvas)
            canvas.restore()
        }

        private fun drawFullLine(
            canvas: Canvas,
            projection: org.osmdroid.views.Projection,
            route: RouteLine,
            paint: Paint
        ) {
            val points = route.points
            if (points.size < 2) return
            val path = Path()
            var started = false
            for (point in points) {
                projection.toPixels(point, reusePoint)
                val x = reusePoint.x.toFloat()
                val y = reusePoint.y.toFloat()
                if (started) path.lineTo(x, y) else path.moveTo(x, y)
                started = true
            }
            canvas.drawPath(path, paint)
        }

        /**
         * Die ersten ein paar Prozent des Bogens als Linie, deren Deckkraft
         * nach außen auf null fällt. Die Länge wird an der Bildschirmgröße
         * gemessen: So bleibt der Stummel bei jedem Zoom sichtbar, während die
         * ganze Strecke bewusst nicht gezeichnet wird.
         */
        private fun drawFadingStub(
            canvas: Canvas,
            projection: org.osmdroid.views.Projection,
            points: List<GeoPoint>,
            stubLen: Float,
            paint: Paint
        ) {
            if (points.size < 2) return
            projection.toPixels(points[0], reusePoint)
            var prevX = reusePoint.x.toFloat()
            var prevY = reusePoint.y.toFloat()
            var covered = 0f
            for (i in 1 until points.size) {
                projection.toPixels(points[i], reusePoint)
                val x = reusePoint.x.toFloat()
                val y = reusePoint.y.toFloat()
                val dx = x - prevX
                val dy = y - prevY
                val segment = hypot(dx, dy)
                if (segment <= 0f) continue
                val next = covered + segment
                if (next >= stubLen || i == points.lastIndex) {
                    // Endpunkt interpolieren, damit der Stummel nicht über das
                    // Ziel hinausläuft und alle Abschnitte gleichmäßig dimmen.
                    val t = ((stubLen - covered) / segment).coerceIn(0f, 1f)
                    drawSegment(canvas, prevX, prevY, prevX + dx * t, prevY + dy * t, 1f, paint)
                    return
                }
                drawSegment(canvas, prevX, prevY, x, y, next / stubLen, paint)
                prevX = x
                prevY = y
                covered = next
            }
        }

        /** Ein Abschnitt des Stummels; am Start voll, am Ende durchsichtig. */
        private fun drawSegment(
            canvas: Canvas,
            x1: Float,
            y1: Float,
            x2: Float,
            y2: Float,
            fade: Float,
            paint: Paint
        ) {
            paint.alpha = (STUB_START_ALPHA * (1f - fade.coerceIn(0f, 1f))).toInt()
            canvas.drawLine(x1, y1, x2, y2, paint)
        }

        /**
         * Die angeflogenen Flughäfen des Landes als Badges mit IATA-Code.
         * Häufig angeflogene liegen zuletzt, damit sie bei überlappenden
         * Badges obenauf liegen. Bei aktiver Auswahl treten alle Flughäfen
         * zurück, die mit dem angeklickten Flughafen und seinen Verbindungen
         * nichts zu tun haben; der angeklickte selbst wird zuletzt gezeichnet
         * und liegt damit ganz vorn.
         */
        private fun drawAirports(
            canvas: Canvas,
            projection: org.osmdroid.views.Projection
        ) {
            if (airports.isEmpty()) return
            val selected = selection
            val connected = connectedAirports(selected)
            val ordered = airports.sortedWith(
                compareBy<CountryDetailModel.AirportMarker> {
                    if (it.iata == selection) 1 else 0
                }.thenBy { it.count }.thenBy { it.iata }
            )
            for (airport in ordered) {
                if (airport.iata == selected) continue
                val dimmed = selected != null && airport.iata !in connected
                drawBadge(
                    canvas, projection, airport.lat, airport.lon, airport.iata,
                    highlighted = false, dimmed = dimmed
                )
            }
        }

        /**
         * Die IATA-Codes, die mit dem angeklickten Flughafen über eine
         * Verbindung zusammenhängen: das jeweils andere Ende seiner Inlands-
         * und Auslandsrouten. Ohne Auswahl gibt es nichts zurückzuhalten.
         */
        private fun connectedAirports(selected: String?): Set<String> {
            if (selected == null) return emptySet()
            val result = HashSet<String>()
            for (route in domestic) {
                if (route.from == selected) result += route.to
                if (route.to == selected) result += route.from
            }
            for (route in international) {
                if (route.from == selected) result += route.to
                if (route.to == selected) result += route.from
            }
            return result
        }

        /** Der angeklickte Flughafen, ganz zuletzt und damit im Vordergrund. */
        private fun drawSelectedAirport(
            canvas: Canvas,
            projection: org.osmdroid.views.Projection
        ) {
            val selected = selection ?: return
            val airport = airports.firstOrNull { it.iata == selected } ?: return
            drawBadge(
                canvas, projection, airport.lat, airport.lon, selected,
                highlighted = true, dimmed = false
            )
        }

        /**
         * Die Ziele des ausgewählten Flughafens im Ausland als Badges, damit
         * die vollständig gezeichneten Verbindungen einen Namen tragen.
         * Jede entfaltete Route endet (oder beginnt) beim angeklickten
         * Flughafen; das jeweilige andere Ende wird um ±360 Grad zurück auf
         * die sichtbare Welt gelegt.
         */
        private fun drawDestinationBadges(
            canvas: Canvas,
            projection: org.osmdroid.views.Projection
        ) {
            val selected = selection ?: return
            val destinations = LinkedHashMap<String, GeoPoint>()
            for (route in international) {
                when (selected) {
                    route.from -> destinations.putIfAbsent(
                        route.to, normalizedEndpoint(route.points, last = true)
                    )
                    route.to -> destinations.putIfAbsent(
                        route.from, normalizedEndpoint(route.points, last = false)
                    )
                }
            }
            if (destinations.isEmpty()) return
            for ((code, point) in destinations) {
                drawBadge(
                    canvas, projection, point.latitude, point.longitude, code,
                    highlighted = false, dimmed = false
                )
            }
        }

        /** Ein Badge mit IATA-Code; [highlighted] bekommt einen Akzentring,
         * [dimmed] tritt bei aktiver Auswahl grau zurück. */
        private fun drawBadge(
            canvas: Canvas,
            projection: org.osmdroid.views.Projection,
            lat: Double,
            lon: Double,
            code: String,
            highlighted: Boolean,
            dimmed: Boolean
        ) {
            projection.toPixels(GeoPoint(lat, lon), reusePoint)
            val sx = reusePoint.x.toFloat()
            val sy = reusePoint.y.toFloat()
            val fm = badgeLabel.fontMetrics
            val textHeight = fm.descent - fm.ascent
            val textWidth = badgeLabel.measureText(code)
            val padX = 3f * density
            val padY = 1.5f * density
            val badgeWidth = textWidth + 2 * padX
            val badgeHeight = textHeight + 2 * padY
            val left = sx - badgeWidth / 2
            val top = sy - badgeHeight / 2
            val radius = badgeHeight / 2
            if (highlighted) {
                val extra = 3f * density
                canvas.drawRoundRect(
                    left - extra,
                    top - extra,
                    left + badgeWidth + extra,
                    top + badgeHeight + extra,
                    radius + extra,
                    radius + extra,
                    selectedBadgeRing
                )
            }
            val fillPaint = if (dimmed) dimmedBadgeFill else badgeFill
            val ringPaint = if (dimmed) dimmedBadgeRing else badgeRing
            badgeLabel.color = readableOn(if (dimmed) muted else primary)
            badgeLabel.alpha = if (dimmed) 150 else 255
            canvas.drawRoundRect(left, top, left + badgeWidth, top + badgeHeight, radius, radius, fillPaint)
            canvas.drawRoundRect(left, top, left + badgeWidth, top + badgeHeight, radius, radius, ringPaint)
            canvas.drawText(
                code,
                sx - textWidth / 2,
                sy - (fm.descent + fm.ascent) / 2,
                badgeLabel
            )
        }

        /**
         * Erster oder letzter Punkt eines entfalteten Bogens, zurück auf die
         * sichtbare Welt [-180, 180] gelegt - das ist der reale Ort des
         * Zielflughafens.
         */
        private fun normalizedEndpoint(points: List<GeoPoint>, last: Boolean): GeoPoint {
            val point = if (last) points.last() else points.first()
            var lon = point.longitude
            while (lon > 180.0) lon -= 360.0
            while (lon < -180.0) lon += 360.0
            return GeoPoint(point.latitude, lon)
        }

        private fun readableOn(bg: Int): Int {
            val r = Color.red(bg) / 255f
            val g = Color.green(bg) / 255f
            val b = Color.blue(bg) / 255f
            val luminance = 0.299f * r + 0.587f * g + 0.114f * b
            return if (luminance > 0.5f) Color.rgb(43, 43, 43) else Color.WHITE
        }
    }

    private companion object {
        /** Deckkraft der Inlandsrouten. */
        const val ROUTE_ALPHA = 200

        /** Deckkraft der Auslandsflüge direkt am Flughafen. */
        const val STUB_START_ALPHA = 235

        /** Länge des Stummels als Anteil der kleineren Bildschirmkante. */
        const val STUB_SCREEN_FRACTION = 0.36f

        /** Unter- und Obergrenze des Stummels in dp. */
        const val MIN_STUB_DP = 66f
        const val MAX_STUB_DP = 240f

        /** Mindestausdehnung der Verbindungs-Box für die Auswahl (Grad). */
        const val SELECTION_MIN_SPAN = 4.0

        /** Enger Anfangsausschnitt der Flughafen-Detailseite (Grad). */
        const val CLOSE_SPAN_DEGREES = 3.5
    }
}