package com.highfly.logbook.worldglobe

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.navigation.fragment.findNavController
import com.highfly.logbook.AirlineCatalog
import com.highfly.logbook.AirlineSchemes
import com.highfly.logbook.AirlineStats
import com.highfly.logbook.AirportData
import com.highfly.logbook.CountryShapes
import com.highfly.logbook.DashboardStats
import com.highfly.logbook.LogbookEntry
import com.highfly.logbook.LogbookFragment
import com.highfly.logbook.MapFilter
import com.highfly.logbook.MapFilterSheet
import com.highfly.logbook.MapSelection
import com.highfly.logbook.R
import com.highfly.logbook.Settings
import com.highfly.logbook.databinding.FragmentWorldGlobeBinding

/**
 * Neue Detailseite der Weltkugel (Tap auf die Dashboard-Preview-Kugel
 * [WorldGlobePreviewView]): große interaktive Kugel ([WorldGlobeView]) mit
 * allen Flugverbindungen aus dem Logbuch (Room) als Großkreisbögen und den
 * Flughäfen als Dreilettercode-Badges.
 *
 * Datenfluss Room → Kugel: [DashboardStats.dashboardEntries] liest alle
 * Einträge, [RouteBuilder.build] rechnet daraus Flughäfen, Bögen und
 * Vernetzungsgrad (Koordinaten über [AirportData.location]), [CountryShapes]
 * lädt die Landumrisse. Alles auf einem Hintergrund-Thread, danach wird der
 * fertige Zustand auf die Kugel gelegt; Laden darf kurz dauern, bis dahin
 * liegt ein Ladebildschirm über der Kugel.
 *
 * Tippen auf einen Badge wählt den Flughafen aus (wie auf der Weltkarte):
 * nicht verbundene Badges und Routen treten gedimmt zurück. Oben rechts sitzt
 * der gemeinsame Kartenfilter ([MapFilterSheet]), der die angezeigten Flüge
 * einschränkt.
 */
class WorldGlobeFragment : LogbookFragment() {

    private var _binding: FragmentWorldGlobeBinding? = null
    private val binding get() = _binding!!

    private var loadGeneration = 0

    /** Alle Einträge aus Room (ungefiltert - die Seite zeigt das ganze Logbuch). */
    private var entriesData: List<LogbookEntry> = emptyList()

    /** Aktiver Kartenfilter, siehe [MapFilter]. */
    private var activeMapFilter = MapFilter()

    /** Szene (Flughäfen, Bögen, Vernetzungsgrad) aus den gefilterten Einträgen. */
    private var scene: GlobeScene = GlobeScene.EMPTY

    /** Ausgewählter Flughafen (Tap auf einen Badge), null = alle. */
    private var selectedIata: String? = null

    private var systemBarsBottomPx = -1
    private var lastStatusBarTopPx = -1

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentWorldGlobeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Insets selbst anwenden wie die Weltkarte: MainActivity konsumiert sie
        // auf der Wurzelansicht, deshalb zusätzlich direkt über die
        // Root-Window-Insets lesen, sobald das Layout steht.
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            applyInsets(insets.getInsets(WindowInsetsCompat.Type.systemBars()))
            insets
        }
        view.doOnLayout {
            ViewCompat.getRootWindowInsets(view)
                ?.getInsets(WindowInsetsCompat.Type.systemBars())
                ?.let { applyInsets(it) }
        }

        val globe = binding.globeView
        // Badges und Knöpfe in der Primärfarbe des aktiven Schemas (z. B. LH-Dunkelblau),
        // Routen in der Akzentfarbe. Nicht ?attr/colorPrimary aus dem Layout nutzen -
        // das ist im LH-Schema der Goldton.
        val primary = AirlineSchemes.primaryColor(view.context)
        globe.setPointColor(primary)
        globe.setRouteColor(AirlineSchemes.accentColor(view.context))
        val primaryTint = ColorStateList.valueOf(primary)
        for (btn in listOf(
            binding.btnBack, binding.btnFilter, binding.btnFilterReset,
            binding.btnZoomIn, binding.btnZoomOut, binding.btnReset,
            binding.displayModeToggle
        )) {
            btn.backgroundTintList = primaryTint
        }
        globe.interactive = true
        globe.onAirportTap = { onAirportTap(it) }

        // Segment-Schalter oben mittig: Mond = Nacht-Schatten, Satellit = Satellitenbild.
        // Aktiv wird das jeweilige Icon einfach in der Akzentfarbe statt weiß angezeigt;
        // der Mond wechselt dabei zum Sonnensymbol.
        val accent = AirlineSchemes.accentColor(view.context)
        var nightMode = false
        var satelliteMode = false
        binding.btnNight.setOnClickListener {
            nightMode = !nightMode
            binding.ivNight.setImageResource(if (nightMode) R.drawable.ic_sun else R.drawable.ic_moon)
            binding.ivNight.imageTintList = ColorStateList.valueOf(if (nightMode) accent else Color.WHITE)
            globe.setNightOverlay(nightMode)
        }
        binding.btnSatellite.setOnClickListener {
            satelliteMode = !satelliteMode
            binding.ivSatellite.imageTintList = ColorStateList.valueOf(if (satelliteMode) accent else Color.WHITE)
            globe.setSatelliteMode(satelliteMode)
        }
        // Dynamisches Maßband unten rechts: folgt dem Zoom der Kugel.
        globe.onScaleChanged = { mpp -> binding.globeScaleBar.setMetersPerPixel(mpp) }
        binding.globeView.doOnLayout {
            binding.globeScaleBar.setMetersPerPixel(globe.currentMetersPerPixel())
        }

        // Filter aus Navigationsargumenten übernehmen (falls gesetzt).
        activeMapFilter = MapFilter.fromBundle(arguments)

        binding.btnBack.setOnClickListener { findNavController().navigateUp() }
        binding.btnZoomIn.setOnClickListener { globe.zoomStep(1.6f) }
        binding.btnZoomOut.setOnClickListener { globe.zoomStep(1f / 1.6f) }
        binding.btnReset.setOnClickListener { globe.resetToWorld() }
        binding.btnFilter.setOnClickListener {
            MapFilterSheet.show(this, activeMapFilter, entriesData) { filter ->
                activeMapFilter = filter
                applyContent()
            }
        }
        binding.btnFilterReset.setOnClickListener {
            activeMapFilter = MapFilter()
            applyContent()
        }

        loadAndRender()
    }

    override fun onResume() {
        super.onResume()
        _binding?.globeView?.onResume()
    }

    override fun onPause() {
        super.onPause()
        _binding?.globeView?.onPause()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    /**
     * Positioniert die schwebenden Elemente an den Systemleisten: Zurück- und
     * Filter-Knöpfe unterhalb der Statusleiste, Zoom-Knöpfe oberhalb der
     * unteren Systemleiste. Nur bei tatsächlicher Änderung umlegen, damit
     * daraus keine Layoutschleife entsteht.
     */
    private fun applyInsets(bars: androidx.core.graphics.Insets) {
        val b = _binding ?: return
        if (bars.bottom == systemBarsBottomPx && bars.top == lastStatusBarTopPx) return
        systemBarsBottomPx = bars.bottom
        lastStatusBarTopPx = bars.top
        val density = resources.displayMetrics.density
        fun setTopMargin(view: View, extraDp: Int) {
            val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
            val target = bars.top + (extraDp * density).toInt()
            if (lp.topMargin != target) {
                lp.topMargin = target
                view.layoutParams = lp
            }
        }
        fun setBottomMargin(view: View, extraDp: Int) {
            val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
            val target = bars.bottom + (extraDp * density).toInt()
            if (lp.bottomMargin != target) {
                lp.bottomMargin = target
                view.layoutParams = lp
            }
        }
        setTopMargin(b.btnBack, 20)
        setTopMargin(b.displayModeToggle, 20)
        setTopMargin(b.filterButtons, 20)
        setBottomMargin(b.mapControls, 20)
        // Maßband links auf gleicher Höhe wie der unterste Knopf rechts.
        setBottomMargin(b.globeScaleBar, 20)
    }

    /** Lädt Einträge und Landumrisse auf einem Hintergrund-Thread; die Szene baut [applyContent]. */
    private fun loadAndRender() {
        val generation = ++loadGeneration
        val appContext = requireContext().applicationContext
        binding.loadingOverlay.visibility = View.VISIBLE
        Thread {
            val context = appContext
            val entries = DashboardStats.dashboardEntries(context)
            // 80m-Variante für die Kugel: ~37k statt ~260k Punkte pro Frame
            // (weniger Clip-/Zeichen-Arbeit beim Drehen), Format und
            // sharedMasks identisch - keine Lücken an gemeinsamen Grenzen.
            val countries = CountryShapes.load(context, CountryShapes.ASSET_80M).orEmpty()
            // Orts-Labels (Hauptstädte + wichtige Städte, GeoNames cities5000).
            val labels = GlobeLabels.load(context)
            val labelsDe = Settings.language(context).language == Settings.LANG_DE
            view?.post {
                if (generation != loadGeneration || _binding == null) return@post
                entriesData = entries
                binding.globeView.setCountries(countries)
                binding.globeView.setCityLabels(labels, labelsDe)
                hideLoading()
                applyContent()
            }
        }.start()
    }

    private fun hideLoading() {
        val current = _binding ?: return
        current.loadingOverlay.animate()
            .alpha(0f)
            .setDuration(300)
            .withEndAction { current.loadingOverlay.visibility = View.GONE }
            .start()
    }

    /**
     * Wendet den aktiven [MapFilter] auf die Einträge an, baut daraus die Szene
     * und übergibt sie der Kugel; danach die Auswahl (Badge-Tap) darüberlegen.
     */
    private fun applyContent() {
        val b = _binding ?: return
        val context = requireContext()
        val resolveAirline = airlineKeyResolver(context)
        val filtered = if (activeMapFilter.isActive()) {
            entriesData.filter { activeMapFilter.matches(it, resolveAirline) }
        } else {
            entriesData
        }
        scene = RouteBuilder.build(filtered) { code ->
            AirportData.location(context, code)?.let { Coord(it.lat, it.lon) }
        }
        val selected = selectedIata
        val visibleArcs = if (selected == null) {
            scene.arcs
        } else {
            scene.arcs.filter { MapSelection.touches(it.from to it.to, selected) }
        }
        val reached = MapSelection.connected(scene.arcs.map { it.from to it.to }, selected)
        b.globeView.setScene(
            GlobeScene(scene.airports, visibleArcs, scene.connections, scene.focus)
        )
        b.globeView.setSelection(selected, reached)
        b.tvEmpty.visibility = if (visibleArcs.isEmpty()) View.VISIBLE else View.GONE
        updateFilterButton()
    }

    private fun airlineKeyResolver(context: Context): (String?) -> String? = { raw ->
        AirlineStats.keyOf(raw) { AirlineCatalog.resolve(context, it) }
    }

    /** Reset-Knopf nur sichtbar, solange ein Filter aktiv ist (Tint macht das Layout). */
    private fun updateFilterButton() {
        _binding?.btnFilterReset?.visibility =
            if (activeMapFilter.isActive()) View.VISIBLE else View.GONE
    }

    /** Tippen auf einen Badge: Auswahl umschalten. */
    private fun onAirportTap(iata: String) {
        selectedIata = if (selectedIata == iata) null else iata
        applyContent()
    }
}
