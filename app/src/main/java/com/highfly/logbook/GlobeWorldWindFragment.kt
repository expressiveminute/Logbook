package com.highfly.logbook

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import kotlinx.coroutines.launch
import earth.worldwind.BasicWorldWindowController
import earth.worldwind.WorldWindow
import earth.worldwind.geom.Angle
import earth.worldwind.geom.AltitudeMode
import earth.worldwind.geom.Camera
import earth.worldwind.geom.Offset
import earth.worldwind.geom.Position
import earth.worldwind.geom.Sector
import earth.worldwind.layer.Layer
import earth.worldwind.layer.RenderableLayer
import earth.worldwind.render.Color as WwColor
import earth.worldwind.render.image.ImageSource
import earth.worldwind.shape.Path
import earth.worldwind.shape.PathType
import earth.worldwind.shape.Placemark
import earth.worldwind.shape.Polygon
import earth.worldwind.shape.PlacemarkAttributes
import earth.worldwind.shape.ShapeAttributes
import earth.worldwind.shape.SurfaceImage
import com.google.android.material.color.MaterialColors
import com.highfly.logbook.databinding.FragmentGlobeWorldwindBinding
import com.highfly.logbook.globe.GlobePreviewView
import java.lang.Math.toRadians
import kotlin.math.atan
import kotlin.math.sin
import kotlin.math.tan

/**
 * Detailansicht der Weltkugel auf Basis von WorldWindKotlin (Apache-2.0):
 * texturierte 3D-Kugel (Ozean-Textur [DETAIL_TEXTURE_ASSET] - Land und Grenzen
 * kommen als Vektoren, damit die Küste auf jeder Zoomstufe scharf ist), darüber
 * die Land-Polygone und Ländergrenzen direkt aus `country_shapes.bin`
 * ([GlobeWorldWindShapes] - gemeinsame Vertices, lückenfrei und deckungsgleich
 * mit der Landkante) und alle geloggten Flugverbindungen als Großkreisbögen mit den
 * angeflogenen Flughäfen als Dreilettercode-Badges - wie auf der alten
 * Canvas-Kugelseite ([GlobeFragment]), samt gleichen Knöpfen (Zurück, Filter,
 * Filter-Reset, Zoom +/−/Reset, 2D-Wechsel) und Stats-Karte.
 *
 * Badges: kompakte Pills in der Primärfarbe, immer über den Fluglinien
 * (Label-Höhe 6 km > Routen-Höhe 5 km). Tippen auf einen Badge wählt den
 * Flughafen aus: nur seine Verbindungen bleiben als Linien stehen, die nicht
 * verbundenen Badges werden stark gedimmt, der ausgewählte bekommt einen
 * Akzent-Rahmen. Bei Überlappung liegen Badges mit mehr Verbindungen oben
 * (zOrder + Einfügereihenfolge: gedimmt → normal nach Vernetzungsgrad →
 * ausgewählter zuletzt).
 *
 * Datenfluss Room -> Kugel: [LogbookRepository] -> [DashboardStats.dashboardEntries]
 * -> [MapFilter.matches] -> [GlobeRoutes.compute] -> [GlobeRoutes.Arc]
 * (Großkreisbogen als Einheitsvektoren) -> [Path]-Renderables. Die Berechnung
 * läuft auf einem Hintergrund-Thread, die Layer werden danach auf dem UI-Thread
 * eingehängt.
 *
 * Anfangsansicht: Die Kugel füllt die Bildschirmbreite bis auf einen kleinen Rand
 * ([FIT_MARGIN_DP] je Seite) und ist auf die Homebase zentriert ([fitToWidth]).
 * Erreichbar über den Tap auf die Dashboard-Preview-Kugel
 * (`action_dashboard_to_globe` zeigt auf dieses Fragment).
 *
 * Laden: Das Lade-Overlay ([loadingOverlay]) deckt die Kugel ab, bis Textur,
 * Land/Grenzen und Routen/Badges im Hintergrund gebaut sind ([bordersReady]) -
 * erst dann wird das Overlay in [maybeHideLoading] ausgeblendet. Land und
 * Grenzen werden direkt aus `country_shapes.bin` in Renderables gebaut (kein
 * GeoJSON-Parsen - das war der OutOfMemoryError, siehe [GlobeWorldWindShapes]);
 * Einhängen und alle View-Zugriffe passieren danach auf dem UI-Thread.
 * Zusätzlich wird das Overlay erst ausgeblendet, nachdem das erste sichtbare Frame
 * MIT den Grenzen tatsächlich präsentiert wurde: Drei Warm-up-Picks
 * (`pickAsync().await()` x3 - das Pick-Deferred kompletiert noch vor dem sichtbaren
 * Frame im selben onDrawFrame, erst nach dem dritten Pick ist das sichtbare Frame
 * garantiert getauscht; das erste Frame mit allen Grenz-Pfaden ist teuer, besonders
 * im Emulator). So baut sich nichts mehr sichtbar nach und nach auf.
 */
class GlobeWorldWindFragment : LogbookFragment() {

    private var _binding: FragmentGlobeWorldwindBinding? = null
    private val binding get() = _binding!!

    private lateinit var worldWindow: WorldWindow

    /** Aktiver Kartenfilter, siehe [MapFilter]. */
    private var activeMapFilter = MapFilter()

    private var entriesData: List<LogbookEntry> = emptyList()
    private var allRoutes: List<GlobeRoutes.Arc> = emptyList()
    private var airportsData: Map<String, GlobeRoutes.Airport> = emptyMap()

    /** Vernetzungsgrad je Flughafen (Badge-Reihenfolge auf der Kugel). */
    private var connectionsData: Map<String, Int> = emptyMap()

    /** Zuletzt geladener Routen-Stand (für erneutes Rendern nach Tap-Auswahl). */
    private var lastResult: GlobeRoutes.Result? = null

    /** Ausgewählter Flughafen (Tipp auf einen Badge), null = alle gleich. */
    private var selectedIata: String? = null

    private var routeLayer: Layer? = null
    private var labelLayer: Layer? = null

    /** Fertig dekodierte Detail-Textur (im Hintergrund-Thread dekodiert, siehe loadAndRender). */
    private var detailTextureBitmap: Bitmap? = null

    /** Land-Polygone aus `country_shapes.bin` (einmalig im Hintergrund-Thread gebaut). */
    private var landPolygons: List<Polygon>? = null

    /** Grenz-Pfade aus `country_shapes.bin` (einmalig im Hintergrund-Thread gebaut). */
    private var borderPaths: List<Path>? = null

    /** Sind die Ländergrenzen fertig geladen? Bis dahin bleibt das Lade-Overlay stehen. */
    private var bordersReady = false

    /** Badge-Bitmaps je Dreilettercode und Modus (bleiben über Filterwechsel erhalten). */
    private val badgeCache = HashMap<String, ImageSource>()

    private var loadGeneration = 0
    private var hasFittedToWidth = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentGlobeWorldwindBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        worldWindow = binding.worldWindow

        // Insets selbst anwenden wie die Weltkarte/alte Kugel: MainActivity
        // konsumiert sie auf der Wurzelansicht, deshalb zusätzlich direkt über
        // die Root-Window-Insets lesen, sobald das Layout steht.
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            applyInsets(insets.getInsets(WindowInsetsCompat.Type.systemBars()))
            insets
        }
        view.doOnLayout {
            ViewCompat.getRootWindowInsets(view)
                ?.getInsets(WindowInsetsCompat.Type.systemBars())
                ?.let { applyInsets(it) }
            // Anfangsansicht: Kugel so breit wie der Bildschirm minus Rand.
            fitToWidthIfNeeded()
        }
        // Stats-Karte vertikal mittig zu den oberen Knöpfen zentrieren.
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (_binding == null) return@addOnLayoutChangeListener
            alignStatsCardToButtons()
        }

        // Filter aus Navigationsargumenten (2D/3D-Wechsel übergibt den ganzen
        // Filter, Deep-Links Einzelfelder).
        activeMapFilter = MapFilter.fromBundle(arguments)
        arguments?.getString("filterTravelBuddy")?.trim()?.takeIf { it.isNotBlank() }?.let {
            activeMapFilter = activeMapFilter.copy(travelBuddy = it)
        }
        arguments?.getString("filterAirline")?.trim()?.takeIf { it.isNotBlank() }?.let {
            activeMapFilter = activeMapFilter.copy(airline = it)
        }

        binding.btnBack.setOnClickListener { findNavController().navigateUp() }
        binding.btnZoomIn.setOnClickListener { zoomBy(ZOOM_STEP) }
        binding.btnZoomOut.setOnClickListener { zoomBy(1.0 / ZOOM_STEP) }
        binding.btnReset.setOnClickListener { resetView() }
        // „2D“-Knopf: wechselt zur 2D-Karte, immer im Querformat; der aktive
        // Filter wird mitgegeben.
        binding.btnToggle2d.setOnClickListener {
            val bundle = Bundle().apply {
                putBoolean(MapFilter.ARG_FORCE_LANDSCAPE, true)
                activeMapFilter.writeTo(this)
            }
            findNavController().navigate(R.id.action_globe_ww_to_world_map, bundle)
        }
        binding.btnFilter.setOnClickListener {
            MapFilterSheet.show(this, activeMapFilter, entriesData) { filter ->
                activeMapFilter = filter
                applyFilters()
            }
        }
        binding.btnFilterReset.setOnClickListener {
            activeMapFilter = MapFilter()
            applyFilters()
        }

        // Reiner Tap auf die Kugel darf nicht zoomen (nur Pinch/Knöpfe zoomen):
        // Controller-Variante, die die Kamera bei Tap ohne Bewegung wiederherstellt.
        // Derselbe Tap meldet sich zusätzlich über onTap - darauf wird ein
        // Dreilettercode-Badge ausgewählt (wie auf der Canvas-Kugelseite).
        val controller = NoTapZoomController(worldWindow)
        controller.onTap = { x, y -> onGlobeTap(x, y) }
        worldWindow.controller = controller

        // Sinnvolle Startkamera, bis das Layout die Breite kennt (fitToWidth):
        // wie die Preview - Äquator mittig, Homebase-Länge zentriert.
        worldWindow.engine.camera.set(
            Angle.fromDegrees(0.0), Angle.fromDegrees(CAMERA_LON), CAMERA_ALTITUDE_M,
            AltitudeMode.ABSOLUTE,
            Angle.ZERO, Angle.ZERO, Angle.ZERO,
            Angle.fromDegrees(CAMERA_FOV_DEG)
        )

        // Textur-Layer und Daten-Layer werden erst in render() eingehängt, sobald
        // Textur und Grenzen im Hintergrund dekodiert/geladen sind - bis dahin
        // deckt das Lade-Overlay die Kugel komplett ab (siehe maybeHideLoading).
        loadAndRender()
    }

    // ---------------------------------------------------------------- Ansicht

    /**
     * Anfangsansicht: Kugel maximal so breit wie der Bildschirm mit [FIT_MARGIN_DP]
     * Abstand je Seite, zentriert auf die Homebase. Löst die Kamerahöhe aus dem
     * Öffnungswinkel: angularer Kugelradius theta = atan(ndcRadius * tan(halfFovH)),
     * Abstand d = R / sin(theta), Kamerahöhe = d - R.
     */
    private fun fitToWidthIfNeeded() {
        if (hasFittedToWidth) return
        val w = worldWindow.width
        val h = worldWindow.height
        if (w <= 0 || h <= 0) return
        hasFittedToWidth = true

        val cam = worldWindow.engine.camera
        val fovDeg = cam.fieldOfView.inDegrees
        val aspect = w.toDouble() / h
        val halfFovH = atan(tan(toRadians(fovDeg / 2.0)) * aspect)
        val marginPx = dp(FIT_MARGIN_DP) * 2
        val ndcRadius = ((w / 2.0 - marginPx) / (w / 2.0)).coerceIn(0.05, 0.98)
        val theta = atan(ndcRadius * tan(halfFovH))
        val distance = EARTH_RADIUS_M / sin(theta)
        val altitude = (distance - EARTH_RADIUS_M).coerceAtLeast(MIN_ALTITUDE_M)

        // Wie die Preview ausgerichtet: Äquator mittig (Breite 0), Homebase-Länge
        // zentriert.
        val home = Homebase.current?.let { AirportData.location(requireContext(), it) }
        cam.set(
            Angle.fromDegrees(0.0),
            Angle.fromDegrees(home?.lon ?: CAMERA_LON),
            altitude,
            AltitudeMode.ABSOLUTE,
            Angle.ZERO, Angle.ZERO, Angle.ZERO,
            Angle.fromDegrees(CAMERA_FOV_DEG)
        )
        worldWindow.requestRedraw()
    }

    /** Zoom-Knöpfe: Kamerahöhe um den Faktor teilen/multiplizieren (alter Schritt 1.6). */
    private fun zoomBy(factor: Double) {
        val cam = worldWindow.engine.camera
        val pos = cam.position
        val altitude = (pos.altitude / factor).coerceIn(MIN_ALTITUDE_M, MAX_ALTITUDE_M)
        cam.set(
            pos.latitude, pos.longitude, altitude, cam.altitudeMode,
            cam.heading, cam.tilt, cam.roll, cam.fieldOfView
        )
        worldWindow.requestRedraw()
    }

    /** Reset-Knopf: zurück auf die Anfangsansicht (Kugel füllt die Breite). */
    private fun resetView() {
        hasFittedToWidth = false
        fitToWidthIfNeeded()
    }

    // ---------------------------------------------------------------- Daten

    /** Lädt Grenzen und gefilterte Routen im Hintergrund und hänge die Layer ein. */
    private fun loadAndRender() {
        val generation = ++loadGeneration
        val appContext = requireContext().applicationContext
        binding.loadingOverlay.visibility = View.VISIBLE
        Thread {
            // Throwable fangen: Ein unbehandelter Fehler in diesem Thread (z. B.
            // OutOfMemoryError beim Lesen der GeoJSON-Assets) wuerde ueber den
            // Default-UncaughtExceptionHandler die App abstuerzen lassen. Bei
            // Fehler trotzdem (leer) rendern, damit das Lade-Overlay nicht stehen
            // bleibt.
            try {
                // Land/Grenzen einmalig direkt aus country_shapes.bin in
                // Renderables bauen (2 MiB Binär statt 9 MiB GeoJSON - der
                // JSON-Pfad hat den Heap über das Wachstums-Limit getrieben,
                // OutOfMemoryError im ersten Frame). CountryShapes.load() teilt
                // den Cache mit Rubbelkarte und 2D-Karte.
                if (landPolygons == null || borderPaths == null) {
                    val countries = CountryShapes.load(appContext) ?: emptyList()
                    landPolygons = GlobeWorldWindShapes.buildLandPolygons(countries)
                    borderPaths = GlobeWorldWindShapes.buildBorderPaths(countries)
                }
                if (detailTextureBitmap == null) {
                    // Textur einmalig im Hintergrund dekodieren und als Bitmap cachen.
                    detailTextureBitmap = appContext.assets.open(DETAIL_TEXTURE_ASSET).use {
                        BitmapFactory.decodeStream(it)
                    }
                }
                val resolveAirline: (String?) -> String? = { raw ->
                    AirlineStats.keyOf(raw) { AirlineCatalog.resolve(appContext, it) }
                }
                val allEntries = DashboardStats.dashboardEntries(appContext)
                val entries = allEntries.filter { activeMapFilter.matches(it, resolveAirline) }
                val result = GlobeRoutes.compute(entries) { AirportData.location(appContext, it) }

                view?.post {
                    if (generation != loadGeneration || _binding == null) return@post
                    entriesData = entries
                    allRoutes = result.routes
                    airportsData = result.airports
                    connectionsData = result.connections
                    lastResult = result
                    render(result)
                }
            } catch (t: Throwable) {
                android.util.Log.e("GlobeWorldWind", "Laden der Kugeldaten fehlgeschlagen", t)
                view?.post {
                    if (generation != loadGeneration || _binding == null) return@post
                    lastResult = GlobeRoutes.Result(emptyMap(), emptyList(), emptyMap())
                    render(lastResult!!)
                }
            }
        }.start()
    }

    /**
     * Reiner Tap auf die Kugel: Pickt an der Stelle und wählt den getroffenen
     * Dreilettercode-Badge aus (bzw. hebt die Auswahl wieder auf, wenn derselbe
     * Code erneut getroffen wird) - wie auf der Canvas-Kugelseite. Trifft der
     * Tap keinen Badge, bleibt die Auswahl bestehen.
     */
    private fun onGlobeTap(x: Float, y: Float) {
        val wwd = _binding?.worldWindow ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val picked = wwd.pickAsync(x, y).await()
                // pickDelegate der Badges ist der Dreilettercode selbst.
                val code = picked.topPickedObject?.userObject as? String ?: return@launch
                if (_binding == null) return@launch
                selectedIata = if (selectedIata == code) null else code
                lastResult?.let { render(it) }
            } catch (t: Throwable) {
                // Unbehandelt wuerde die Exception aus dem lifecycleScope die App
                // abstuerzen lassen (z. B. Pick auf schon zerstoerter View).
                android.util.Log.e("GlobeWorldWind", "Tap-Pick fehlgeschlagen", t)
            }
        }
    }

    /** Baut die dynamischen Layer (Textur, Grenzen, Routen, Labels) neu und aktualisiert Stats. */
    private fun render(result: GlobeRoutes.Result) {
        if (_binding == null) return
        val engine = worldWindow.engine
        val selected = selectedIata

        // Textur-Layer (einmalig, ganz unten): borderlose Variante der
        // Preview-Textur, im Hintergrund dekodiert und als Bitmap gecacht -
        // Land und Grenzen kommen als Vektor-Shapes (aus country_shapes.bin)
        // darueber und bleiben so auf jeder Zoomstufe scharf statt verpixelt.
        if (engine.layers.indexOfLayerNamed("globe-texture") < 0) {
            detailTextureBitmap?.let { bitmap ->
                val textureLayer = RenderableLayer("globe-texture")
                textureLayer.addRenderable(
                    SurfaceImage(
                        Sector(Angle.NEG90, Angle.POS90, Angle.NEG180, Angle.POS180),
                        ImageSource.fromBitmap(bitmap)
                    )
                )
                engine.layers.addLayer(textureLayer)
            }
        }
        // Wie auf der Canvas-Kugelseite: bei Auswahl nur die Verbindungen des
        // angeklickten Flughafens zeichnen, die verbundenen Codes betont lassen.
        val visibleRoutes = if (selected == null) {
            result.routes
        } else {
            result.routes.filter { MapSelection.touches(it.from to it.to, selected) }
        }
        val reached = MapSelection.connected(result.routes.map { it.from to it.to }, selected)

        // Land + Grenzen: direkt aus `country_shapes.bin` gebaute Renderables
        // ([GlobeWorldWindShapes], gemeinsame Vertices wie die 2D-Karte, damit
        // Landkante und Grenzlinie deckungsgleich sind). Die Detail-Textur ist
        // reiner Ozean - die Landmasse kommt vollstaendig aus den Vektor-Polygonen
        // und ist so auf jeder Zoomstufe gestochen scharf (statt gerastert).
        // Beides sind Surface-Shapes (CLAMP_TO_GROUND, isFollowTerrain): WWK
        // tessellert sie im lat/lon-Raum mit Surface-LoD und eigenem Antimeridian-
        // Splitter; die zOrder in der SURFACE-Gruppe (Textur 0 < Land 0.5 <
        // Grenzen 1.0) zeichnet sie deterministisch ohne Z-Fighting. Die Layer
        // werden einmalig hier auf dem UI-Thread eingehängt (die Renderables
        // selbst wurden im Lade-Thread gebaut); bei Filterwechsel bleiben sie
        // bestehen.
        if (engine.layers.indexOfLayerNamed("country-borders") < 0) {
            landPolygons?.let { polys ->
                val landLayer = RenderableLayer("country-land")
                for (polygon in polys) landLayer.addRenderable(polygon)
                engine.layers.addLayer(landLayer) // Land unter die Grenzlinien
            }
            borderPaths?.let { paths ->
                val bordersLayer = RenderableLayer("country-borders")
                for (path in paths) bordersLayer.addRenderable(path)
                engine.layers.addLayer(bordersLayer)
                bordersReady = true
                worldWindow.requestRedraw()
                warmUpGlobe()
            }
        } else {
            // Layer samt Geometrie schon vorhanden (z. B. nach Filterwechsel).
            bordersReady = true
        }

        // Routen-Layer ersetzen (bei Auswahl nur die Verbindungen des Flughafens).
        routeLayer?.let { engine.layers.removeLayer(it) }
        val accent = AirlineSchemes.accentColor(requireContext())
        val routeAttributes = ShapeAttributes().apply {
            isDrawInterior = false
            isDrawOutline = true
            outlineColor = wwColor(accent)
            outlineWidth = 3.0f // ~3.5 px effektiv - etwas dicker
            isDepthTest = true
        }
        val newRouteLayer = RenderableLayer("flight-routes")
        for (arc in visibleRoutes) {
            // Jeder 4. Bogenpunkt genügt: WWK interpoliert dazwischen selbst
            // entlang des Großkreises (PathType.GREAT_CIRCLE).
            val points = arc.points()
            val step = maxOf(1, points.size / 24)
            val positions = points.filterIndexed { i, _ -> i % step == 0 || i == points.size - 1 }
                .map { (lat, lon) -> Position.fromDegrees(lat, lon, ROUTE_ALTITUDE_M) }
            newRouteLayer.addRenderable(
                Path(positions, routeAttributes).apply {
                    pathType = PathType.GREAT_CIRCLE
                    altitudeMode = AltitudeMode.RELATIVE_TO_GROUND
                }
            )
        }
        engine.layers.addLayer(newRouteLayer)
        routeLayer = newRouteLayer

        // Flughäfen als Dreilettercode-Badges wie auf der 2D-Karte: undurchsichtige
        // Pill in der Primärfarbe mit weissem Ring und Kontrast-Text. Zeichenreihenfolge
        // wie auf der Canvas-Kugel: die gräulich zurücktretenden (nicht mit dem
        // ausgewählten verbundenen) zuerst, dann die normalen schwach vernetzten
        // zuerst, stark vernetzte (Hubs) zuletzt, der ausgewählte ganz zum Schluss -
        // bei Überlappung liegen also die Codes mit mehr Verbindungen oben. Das
        // ergibt sich aus der Einfügereihenfolge (WWK sortiert die Shape-Drawables
        // bei gleichem "immer oben" nach Einfügung, Zuletzt eingefügtes liegt oben).
        labelLayer?.let { engine.layers.removeLayer(it) }
        val primary = AirlineSchemes.primaryColor(requireContext())
        val newLabelLayer = RenderableLayer("airport-badges")
        val sortedAirports = result.airports.entries.sortedWith(
            compareBy(
                { (code, _) ->
                    when {
                        selected != null && code != selected && code !in reached -> 0 // gedimmt
                        code == selected -> 2 // ausgewählter zuletzt (oben)
                        else -> 1
                    }
                },
                { (code, _) -> result.connections[code] ?: 0 }
            )
        )
        for (entry in sortedAirports) {
            val (code, airport) = entry
            val mode = when {
                selected != null && code != selected && code !in reached -> BadgeMode.MUTED
                code == selected -> BadgeMode.SELECTED
                else -> BadgeMode.NORMAL
            }
            val badge = badgeCache.getOrPut("$code|$mode") {
                ImageSource.fromBitmap(badgeBitmap(code, primary, mode, accent))
            }
            newLabelLayer.addRenderable(
                Placemark(
                    Position.fromDegrees(airport.lat, airport.lon, LABEL_ALTITUDE_M),
                    PlacemarkAttributes().apply {
                        imageSource = badge
                        // imageScale ist ein Multiplikator der Bitmap-Grösse: 1.0 = natürliche px.
                        imageScaleX = 1.0
                        imageScaleY = 1.0
                        imageOffset = Offset.center()
                        imageColor = WwColor(255, 255, 255, 255)
                    }
                ).apply {
                    altitudeMode = AltitudeMode.RELATIVE_TO_GROUND
                    // Immer über den Fluglinien: WWK sortiert Shape-Drawables nach
                    // Kameradistanz - "immer oben" (Distanz 0) zeichnet den Badge
                    // nach allen Routen, die Label-Höhe (6 km > 5 km) gewinnt
                    // außerdem den Depth-Test. Rückseitig bleibt der Badge dank
                    // Depth-Test hinter der Kugeloberfläche verborgen.
                    isAlwaysOnTop = true
                    // Tap auf den Badge meldet den Code (siehe onGlobeTap).
                    pickDelegate = code
                }
            )
        }
        engine.layers.addLayer(newLabelLayer)
        labelLayer = newLabelLayer

        worldWindow.requestRedraw()
        updateStats(visibleRoutes)
        updateFilterButton()
        fitToWidthIfNeeded()

        // Ladebildschirm erst ausblenden, wenn auch die Grenzen geladen sind.
        maybeHideLoading()
    }

    /**
     * Warm-up nach dem Einhängen von Land+Grenzen: Das erste sichtbare Frame
     * mit allen Vektor-Shapes ist teuer (einmalige Tessellation, GL-Puffer-
     * Uploads; im Emulator/SwiftShader Sekunden). Ein Pick rendert ein
     * komplettes Frame inkl. Land+Grenzen auf dem GL-Thread, aber sein Deferred
     * kompletiert (Frame.recycle) noch VOR dem sichtbaren Frame im selben
     * onDrawFrame. Der GL-Thread arbeitet onDrawFrame strikt sequentiell ab,
     * deshalb DREI Runden requestRedraw+Pick: Nach dem dritten await() ist das
     * sichtbare Frame mit Land+Grenzen garantiert gezeichnet und getauscht
     * (swapBuffers am Frame-Ende). Erst warten, bis der Viewport steht - ohne
     * Surface liefert pickAsync sofort ein fertiges Deferred.
     */
    private fun warmUpGlobe() {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                while (_binding != null && worldWindow.engine.viewport.isEmpty) {
                    kotlinx.coroutines.delay(50)
                }
                if (_binding == null || !isAdded) return@launch
                for (round in 1..3) {
                    worldWindow.requestRedraw()
                    try {
                        worldWindow.pickAsync(1f, 1f).await()
                    } catch (_: Throwable) {
                        // Pick fehlgeschlagen (z. B. View schon weg) - das
                        // Overlay trotzdem ausblenden, Land+Grenzen sind geladen.
                        break
                    }
                }
            } catch (t: Throwable) {
                android.util.Log.e("GlobeWorldWind", "Warm-up der Kugel fehlgeschlagen", t)
            }
            maybeHideLoading()
        }
    }

    /**
     * Blendet das Lade-Overlay weich aus, sobald die Layer gebaut sind UND die
     * Ländergrenzen fertig geladen wurden ([bordersReady]). Vorher sieht man
     * die Kugel mit sich nach und nach aufbauenden Grenzen - das Overlay deckt
     * das ab, bis alles geladen und gecacht ist.
     */
    private fun maybeHideLoading() {
        if (!bordersReady) return
        val current = _binding ?: return
        if (current.loadingOverlay.visibility != View.VISIBLE) return
        current.loadingOverlay.animate()
            .alpha(0f)
            .setDuration(300)
            .withEndAction { current.loadingOverlay.visibility = View.GONE }
            .start()
    }

    /**
     * Stats-Karte wie auf der alten Kugelseite („x Flüge · y Routen · z Flughäfen“);
     * bei ausgewähltem Flughafen nur dessen Verbindungen („FRA · x Flüge · y Routen“).
     */
    private fun updateStats(visibleRoutes: List<GlobeRoutes.Arc>) {
        val b = _binding ?: return
        val selected = selectedIata
        val hasActiveFilter = selected != null || activeMapFilter.isActive()
        if (visibleRoutes.isEmpty()) {
            b.statsCard.visibility = View.GONE
            b.tvEmpty.visibility = View.VISIBLE
            b.tvEmpty.setText(
                if (hasActiveFilter) R.string.entries_no_results else R.string.world_map_empty
            )
        } else {
            b.tvEmpty.visibility = View.GONE
            b.statsCard.visibility = View.VISIBLE
            val totalFlights = visibleRoutes.sumOf { it.count }
            b.tvStats.text = if (selected == null) {
                getString(R.string.world_map_stats, totalFlights, visibleRoutes.size, airportsData.size)
            } else {
                getString(R.string.world_map_filter_stats, selected, totalFlights, visibleRoutes.size)
            }
        }
    }

    /** Filter-Knopf einfärben, solange ein Filter aktiv ist; Reset-Knopf zeigen. */
    private fun updateFilterButton() {
        val b = _binding ?: return
        val active = activeMapFilter.isActive()
        val accent = MaterialColors.getColor(b.root, com.google.android.material.R.attr.colorPrimary)
        val surface = MaterialColors.getColor(b.root, com.google.android.material.R.attr.colorSurfaceContainerHigh)
        b.btnFilter.backgroundTintList = android.content.res.ColorStateList.valueOf(if (active) accent else surface)
        b.btnFilterIcon.imageTintList = android.content.res.ColorStateList.valueOf(
            if (active) android.graphics.Color.WHITE else MaterialColors.getColor(
                b.root, com.google.android.material.R.attr.colorOnSurface
            )
        )
        b.btnFilterReset.visibility = if (active) View.VISIBLE else View.GONE
    }

    /** Wendet den aktiven Filter erneut an (nach Dialog oder Reset). */
    private fun applyFilters() {
        loadAndRender()
    }

    // ---------------------------------------------------------------- Insets/Layout

    private var lastStatusBarTopPx = -1
    private var systemBarsBottomPx = -1

    /**
     * Positioniert die schwebenden Elemente an den Systemleisten: die oberen
     * Knöpfe unterhalb der Statusleiste, die Zoom-Knopfspalte unten direkt über
     * der Systemleiste. Nur bei tatsächlicher Änderung umlegen, damit daraus
     * keine Layoutschleife entsteht.
     */
    private fun applyInsets(bars: Insets) {
        val b = _binding ?: return
        val top = bars.top
        val bottom = bars.bottom
        if (bottom == systemBarsBottomPx && top == lastStatusBarTopPx) return
        systemBarsBottomPx = bottom
        lastStatusBarTopPx = top
        val density = resources.displayMetrics.density
        fun setTopMargin(view: View, extraDp: Int) {
            val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
            val target = top + (extraDp * density).toInt()
            if (lp.topMargin != target) {
                lp.topMargin = target
                view.layoutParams = lp
            }
        }
        fun setBottomMargin(view: View, extraDp: Int) {
            val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
            val target = bottom + (extraDp * density).toInt()
            if (lp.bottomMargin != target) {
                lp.bottomMargin = target
                view.layoutParams = lp
            }
        }
        setTopMargin(b.btnBack, 20)
        setTopMargin(b.filterButtons, 20)
        setBottomMargin(b.mapControls, 0)
    }

    /** Zentriert die Stats-Karte oben vertikal mittig zu den 48-dp-Knöpfen. */
    private fun alignStatsCardToButtons() {
        val b = _binding ?: return
        val back = b.btnBack
        val card = b.statsCard
        if (back.height <= 0 || card.height <= 0) return
        val lp = card.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val target = back.top + (back.height - card.height) / 2
        if (lp.topMargin != target) {
            lp.topMargin = target
            card.layoutParams = lp
        }
    }

    // ---------------------------------------------------------------- Lebenszyklus

    override fun onResume() {
        super.onResume()
        worldWindow.onResume()
    }

    override fun onPause() {
        worldWindow.onPause()
        super.onPause()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    /** Darstellungsmodus eines Dreilettercode-Badges (bei Auswahl eines Flughafens). */
    private enum class BadgeMode {
        /** Normal: betonte Pill in der Primärfarbe. */
        NORMAL,
        /** Stark gedimmt, weil keine Verbindung zum ausgewählten Flughafen besteht. */
        MUTED,
        /** Ausgewählter Flughafen: normale Pill plus Akzent-Rahmen aussen. */
        SELECTED
    }

    /**
     * Zeichnet ein Badge wie auf der 2D-Karte, aber kompakter (die Detailansicht
     * zeigt alle angeflogenen Flughäfen auf einmal): undurchsichtige Pill in der
     * Primärfarbe, weisser Ring aussen, Dreilettercode fett in der Kontrastfarbe.
     * [BadgeMode.MUTED] zeichnet stark gedimmt (niedrige Deckkraft wie auf der
     * Canvas-Kugel), [BadgeMode.SELECTED] zusätzlich mit Akzent-Rahmen aussen.
     */
    private fun badgeBitmap(code: String, primary: Int, mode: BadgeMode, accent: Int): Bitmap {
        val density = resources.displayMetrics.density
        val textSize = BADGE_TEXT_DP * density
        val padX = BADGE_PAD_X_DP * density
        val padY = BADGE_PAD_Y_DP * density
        val ring = 1.5f * density
        // Ausgewählter Badge bekommt einen Akzent-Rahmen aussen.
        val extra = if (mode == BadgeMode.SELECTED) 3f * density else 0f
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.textSize = textSize
            typeface = Typeface.DEFAULT_BOLD
        }
        val textW = textPaint.measureText(code)
        val fm = textPaint.fontMetrics
        val textH = fm.descent - fm.ascent
        val w = (textW + 2 * (padX + ring) + 2 * extra).toInt()
        val h = (textH + 2 * (padY + ring) + 2 * extra).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val radius = h / 2f
        // Deckkraft wie auf der Canvas-Kugel (MUTED_BADGE_*_ALPHA): stark gedimmt.
        val fillAlpha = if (mode == BadgeMode.MUTED) 90 else 255
        val textAlpha = if (mode == BadgeMode.MUTED) 150 else 255
        val ringAlpha = if (mode == BadgeMode.MUTED) 90 else 255
        // Weisser Ring (aussen) als Pill wie auf der 2D-Karte.
        canvas.drawRoundRect(
            extra, extra, w - extra, h - extra, radius - extra, radius - extra,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(ringAlpha, 255, 255, 255); style = Paint.Style.FILL
            }
        )
        // Pill: Primärfarbe, bei gedimmt die graue Grundfarbe.
        val fillBase = if (mode == BadgeMode.MUTED) mutedBadgeColor() else primary
        canvas.drawRoundRect(
            extra + ring, extra + ring, w - extra - ring, h - extra - ring,
            radius - extra - ring, radius - extra - ring,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(fillAlpha, Color.red(fillBase), Color.green(fillBase), Color.blue(fillBase))
                style = Paint.Style.FILL
            }
        )
        // Akzent-Rahmen um den ausgewählten Badge (wie auf der Canvas-Kugel).
        if (mode == BadgeMode.SELECTED) {
            canvas.drawRoundRect(
                0f, 0f, w.toFloat(), h.toFloat(), radius, radius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = accent; style = Paint.Style.STROKE; strokeWidth = 2f * density
                }
            )
        }
        // Text in der Kontrastfarbe (weiss auf dunkler, schwarz auf heller Fläche).
        val r = Color.red(fillBase)
        val g = Color.green(fillBase)
        val b = Color.blue(fillBase)
        textPaint.color = Color.argb(
            textAlpha,
            if (0.299 * r + 0.587 * g + 0.114 * b > 140) 0 else 255,
            if (0.299 * r + 0.587 * g + 0.114 * b > 140) 0 else 255,
            if (0.299 * r + 0.587 * g + 0.114 * b > 140) 0 else 255
        )
        canvas.drawText(code, extra + padX + ring, h / 2f - (fm.ascent + fm.descent) / 2f, textPaint)
        return bmp
    }

    /** Graue Grundfarbe der gedimmten Badges (Dark Mode der App). */
    private fun mutedBadgeColor(): Int = Color.rgb(96, 104, 116)

    /**
     * Controller wie der WWK-Default (Pan/Pinch/Rotate/Tilt), aber ein reiner Tap
     * auf die Kugel ändert die Kamera nicht: erst explizites Zoomen (Pinch oder
     * Zoom-Knöpfe) zoomt heran. Erkennt am Fingerweg (< 10 px, nie mehr als ein
     * Finger) und stellt die Kamera aus dem Snapshot von ACTION_DOWN wieder her.
     */
    private class NoTapZoomController(wwd: WorldWindow) : BasicWorldWindowController(wwd) {
        private var downX = 0f
        private var downY = 0f
        private var sawMultiTouch = false
        private val cameraSnapshot = Camera()

        /** Reiner Tap (kein Wisch, nicht Multitouch) in View-Koordinaten. */
        var onTap: ((x: Float, y: Float) -> Unit)? = null

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    sawMultiTouch = false
                    cameraSnapshot.copy(engine.camera)
                }
                MotionEvent.ACTION_POINTER_DOWN -> sawMultiTouch = true
            }
            val handled = super.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP && !sawMultiTouch) {
                val dx = event.x - downX
                val dy = event.y - downY
                if (dx * dx + dy * dy < 100f) {
                    // Reiner Tap: laufende goTo-Animation stoppen und Kamera
                    // auf den Stand beim Tippen zurücksetzen (kein Hineinzoomen).
                    engine.goToAnimator.cancel()
                    engine.camera.copy(cameraSnapshot)
                    requestRedraw()
                    onTap?.invoke(event.x, event.y)
                }
            }
            return handled
        }
    }

    companion object {
        /**
         * Borderlose Textur für die Detailansicht (die Preview nutzt
         * [GlobePreviewView.TEXTURE_ASSET] mit gebakten Grenzen).
         */
        const val DETAIL_TEXTURE_ASSET = "globe/earth_2048_plain.png"

        // Fallback-Anfangsblick, bis fitToWidth die Breite kennt: Äquator mittig,
        // 15° O zentriert (Homebase-Länge übernimmt fitToWidth).
        private const val CAMERA_LON = 15.0
        private const val CAMERA_ALTITUDE_M = 18_000_000.0
        private const val CAMERA_FOV_DEG = 45.0

        /** Zoom-Schritt der Zoom-Knöpfe (wie die alte Kugel). */
        private const val ZOOM_STEP = 1.6

        /** Kugel füllt anfangs die Bildschirmbreite bis auf diesen Rand je Seite. */
        private const val FIT_MARGIN_DP = 16

        /** Kamerahöhen-Grenzen für die Zoom-Knöpfe. */
        private const val MIN_ALTITUDE_M = 50_000.0
        private const val MAX_ALTITUDE_M = 60_000_000.0

        private const val EARTH_RADIUS_M = 6_371_000.0

        /** Routen schweben 5 km über der Oberfläche (kein Z-Fighting mit der Textur). */
        private const val ROUTE_ALTITUDE_M = 5_000.0

        /**
         * Labels 6 km über Grund - also über den Routen (5 km): Die
         * Dreilettercode-Badges liegen damit immer über den Fluglinien.
         */
        private const val LABEL_ALTITUDE_M = 6_000.0

        /** Badge-Grösse in dp (kompakter als auf der 2D-Karte). */
        private const val BADGE_TEXT_DP = 10f
        private const val BADGE_PAD_X_DP = 7f
        private const val BADGE_PAD_Y_DP = 3f

        /** ARGB-Int -> WorldWind-Color (Kanäle 0..255). */
        private fun wwColor(argb: Int) = WwColor(
            (argb shr 16) and 0xFF,
            (argb shr 8) and 0xFF,
            argb and 0xFF,
            (argb shr 24) and 0xFF
        )
    }
}
