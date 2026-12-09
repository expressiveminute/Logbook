package com.highfly.logbook

import android.content.res.ColorStateList
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.navigation.fragment.findNavController
import com.highfly.logbook.databinding.FragmentFlightRouteDetailBinding
import com.highfly.logbook.databinding.ItemLayoverTimelineBinding
import com.highfly.logbook.databinding.ItemStatTileBinding
import java.time.format.DateTimeFormatter

/**
 * Detailseite einer einzelnen Flugstrecke der Kachel "Flugrouten": in der
 * Kopfzeile die Strecke (mit der Homebase an beiden Rändern, wenn sie dazu
 * gehört, z. B. "FRA – JFK – FRA"), darunter die animierte Streckenkarte,
 * dann sankey-artig die Flugzahl je Richtung ("FRA – JFK y" und "JFK – FRA z"
 * fließen in die Gesamtanzahl y + z zusammen), daneben zwei Kreisdiagramme
 * (Reiseart und Reiseklasse der Flüge auf der Strecke - antippen vergrößert
 * das Diagramm über abgedunkeltem Hintergrund mit Legende), darunter der
 * letzte Flug, dann eine aufklappbare Liste aller Flüge der Strecke (startet
 * zugeklappt) und ganz unten der erste Flug. Letzter und erster Flug sind
 * wie die Zeilen der Liste aufgebaut, nur nicht im ausklappbaren Menü.
 *
 * Der Streckenschlüssel ist kanonisch ([ChartData.canonicalRouteKey]):
 * "FRA-JFK" und "JFK-FRA" öffnen dieselbe Seite. Die Flugliste ist wie auf
 * der Reisebuddy-Detailseite aufgebaut, jede Zeile trägt zusätzlich rechts
 * neben dem Reiseart-Punkt einen Punkt in der Farbe der Reiseklasse; ein
 * Tipp auf eine Zeile öffnet den Eintrag zum Bearbeiten.
 *
 * Farben: Das Sankey-Diagramm liegt in der Akzentfarbe des aktiven Schemas,
 * die Diagramme und Punkte nutzen die üblichen App-Farben (Reiseart inkl.
 * Privat-Braun, Reiseklassen aus dem Klassen-Farbschema).
 */
class FlightRouteDetailFragment : LogbookFragment(), BackPressAware {

    private var _binding: FragmentFlightRouteDetailBinding? = null
    private val binding get() = _binding!!

    /**
     * Die Strecke als kanonischer Schlüssel der Balkenliste, z. B. "FRA-JFK"
     * (Homebase vorn, wenn sie zur Strecke gehört).
     */
    private var route: String = ""

    /** Verwirft das Ergebnis eines bereits verlassenen Ladevorgangs. */
    private var loadGeneration = 0

    /** Ob die Flugliste unten aufgeklappt ist; startet zugeklappt. */
    private var listExpanded = false

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentFlightRouteDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Platz unter der schwebenden Navigationsleiste.
        binding.scrollView.addBottomNavPadding()

        route = requireArguments().getString(ARG_ROUTE).orEmpty()

        binding.btnBack.setOnClickListener {
            findNavController().navigateUp()
        }
        // Die Strecke im Kopf trägt Gedankenstriche mit Luft; mit Homebase in
        // der Strecke steht sie an beiden Rändern ("FRA – JFK – FRA") - das
        // Ziel in der Mitte (hier JFK) wird in der Akzentfarbe hervorgehoben.
        val title = ChartData.routeTitle(route, Homebase.current)
        val accentRange = ChartData.routeTitleAccentRange(route, Homebase.current)
        binding.tvRouteTitle.text = if (accentRange != null) {
            SpannableString(title).apply {
                setSpan(
                    ForegroundColorSpan(AirlineSchemes.accentColor(requireContext())),
                    accentRange.first,
                    accentRange.last + 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        } else {
            title
        }

        if (route.isBlank()) {
            binding.routeMap.visibility = View.GONE
            binding.tvEmpty.visibility = View.VISIBLE
            return
        }

        // Kopfzeile der Flugliste: antippen klappt die Liste auf und zu.
        binding.flightListHeader.isClickable = true
        binding.flightListHeader.isFocusable = true
        val ripple = TypedValue()
        requireContext().theme.resolveAttribute(
            android.R.attr.selectableItemBackground, ripple, true
        )
        binding.flightListHeader.foreground =
            ContextCompat.getDrawable(requireContext(), ripple.resourceId)
        val pad = (8 * resources.displayMetrics.density).toInt()
        binding.flightListHeader.setPadding(0, pad, 0, pad)
        binding.flightListHeader.contentDescription =
            getString(R.string.flight_route_list_toggle_desc)
        binding.flightListHeader.setOnClickListener { toggleFlightList() }

        // Einheitlicher Abstand zwischen allen Abschnitten der Seite (Karte,
        // Sankey, Diagramme, Kacheln, Flugzeilen, Liste): Die geteilten
        // Listen-Header/Root bekommen hier denselben Top-Margin wie die
        // reinen Routen-Container im Layout (24dp).
        val gap = (SECTION_GAP_DP * resources.displayMetrics.density).toInt()
        listOf(binding.flightListHeader, binding.flightListRoot).forEach { v ->
            (v.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = gap
        }

        // Antippen des Overlays (abgedunkelter Hintergrund) klappt es zu.
        binding.pieOverlay.setOnClickListener { hidePieOverlay() }

        loadStats()
    }

    override fun onBackPressed(): Boolean {
        if (_binding != null && binding.pieOverlay.visibility == View.VISIBLE) {
            hidePieOverlay()
            return true
        }
        return false
    }

    /**
     * Liest die Flüge der Strecke, die Diagramme und die Flughafenkoordinaten
     * im Hintergrund; die Assets der Karte sind beim ersten Aufruf noch nicht
     * im Speicher und würden den Aufbau sonst spürbar verzögern.
     */
    private fun loadStats() {
        val generation = ++loadGeneration
        val appContext = requireContext().applicationContext
        val target = route
        Thread {
            val entries = DashboardStats.dashboardEntries(appContext)
            val routeEntries = ChartData.routeEntries(entries, target)
            val (forward, backward) = ChartData.directionCounts(entries, target)
            val parts = target.split('-')
            val fromCode = parts.firstOrNull().orEmpty().uppercase()
            val toCode = parts.getOrElse(1) { "" }.uppercase()
            val from = AirportData.location(appContext, fromCode)
            val to = AirportData.location(appContext, toCode)
            val typeSlices = ChartData.travelTypeSlices(appContext, routeEntries)
            val classSlices = ChartData.classSlices(appContext, null, routeEntries)
            // Der jüngste Flug steht oben, wie in der Eintragsliste; innerhalb
            // eines Tages entscheidet die Kennung, damit die Reihenfolge fest bleibt.
            val newestFirst = routeEntries.sortedWith(
                compareByDescending<LogbookEntry> { it.date }
                    .thenByDescending { it.id ?: -1L }
            )
            val first = routeEntries.minByOrNull { it.date }
            val last = routeEntries.maxByOrNull { it.date }
            // Distanz und Zeit der Strecke (nur echte Flüge, wie überall).
            val dist = DashboardStats.distanceDetails(appContext, routeEntries)
            val minutes = DashboardStats.flightMinutes(routeEntries)
            view?.post {
                if (generation != loadGeneration || _binding == null) return@post
                bind(
                    routeEntries, forward, backward, typeSlices, classSlices,
                    newestFirst, first, last, dist, minutes, from, to, fromCode, toCode
                )
            }
        }.start()
    }

    private fun bind(
        routeEntries: List<LogbookEntry>,
        forward: Int,
        backward: Int,
        typeSlices: List<ChartData.Slice>,
        classSlices: List<ChartData.Slice>,
        newestFirst: List<LogbookEntry>,
        first: LogbookEntry?,
        last: LogbookEntry?,
        dist: DashboardStats.DistanceDetails,
        minutes: Int,
        from: AirportData.GeoLocation?,
        to: AirportData.GeoLocation?,
        fromCode: String,
        toCode: String
    ) {
        val context = requireContext()

        if (routeEntries.isEmpty()) {
            binding.routeMap.visibility = View.GONE
            binding.routeSankey.visibility = View.GONE
            binding.routePiesRow.visibility = View.GONE
            binding.routeTilesRow.visibility = View.GONE
            binding.routeLastContainer.visibility = View.GONE
            binding.tvFlightListTitle.visibility = View.GONE
            binding.ivFlightListToggle.visibility = View.GONE
            binding.ivFlightListToggleEnd.visibility = View.GONE
            binding.flightListRoot.visibility = View.GONE
            binding.routeFirstContainer.visibility = View.GONE
            binding.tvEmpty.visibility = View.VISIBLE
            return
        }
        binding.tvEmpty.visibility = View.GONE

        // Strecke als animierte Karte - mit zweiter Linie für den Rückflug,
        // die in der Mitte nach unten ausbaucht und in beiden Codes endet;
        // darauf fliegt ein Flugzeug zurück.
        if (from != null && to != null && fromCode.isNotBlank() && toCode.isNotBlank()) {
            binding.routeMap.visibility = View.VISIBLE
            binding.routeMap.setRoute(from, to, fromCode, toCode, returnRoute = true)
            binding.routeMap.playRouteAnimation()
        } else {
            binding.routeMap.visibility = View.GONE
        }

        // Die rangbewerteten Kennzahlen (route_stats_container) nutzt diese
        // Seite nicht mehr; dafür die sankey-artige Aufteilung je Richtung.
        binding.routeStatsContainer.visibility = View.GONE
        binding.routeSankey.visibility = View.VISIBLE
        binding.routeSankey.setData(
            "$fromCode \u2013 $toCode", forward,
            "$toCode \u2013 $fromCode", backward
        )

        // Kreisdiagramme Reiseart und Reiseklasse nebeneinander; antippen
        // öffnet das Diagramm groß über abgedunkeltem Hintergrund.
        val typePieSlices = pieSlices(typeSlices)
        val classPieSlices = pieSlices(classSlices)
        binding.pieRouteType.showLegend = false
        binding.pieRouteType.sliceTouchEnabled = false
        binding.pieRouteType.setSlices(typePieSlices)
        binding.pieRouteType.setOnClickListener {
            showPieOverlay(R.string.tile_travel_type, typePieSlices)
        }
        binding.pieRouteClass.showLegend = false
        binding.pieRouteClass.sliceTouchEnabled = false
        binding.pieRouteClass.setSlices(classPieSlices)
        binding.pieRouteClass.setOnClickListener {
            showPieOverlay(R.string.tile_class, classPieSlices)
        }
        binding.routePieTypeCol.visibility = if (typeSlices.isEmpty()) View.GONE else View.VISIBLE
        binding.routePieClassCol.visibility = if (classSlices.isEmpty()) View.GONE else View.VISIBLE
        binding.routePiesRow.visibility =
            if (typeSlices.isEmpty() && classSlices.isEmpty()) View.GONE else View.VISIBLE

        // Zwei Kacheln unter den Diagrammen: links Distanz (km, darunter um die
        // Welt und zum Mond), rechts Flugzeit (Stunden, darunter Tage/Monate).
        binding.routeTilesRow.removeAllViews()
        binding.routeTilesRow.visibility = View.VISIBLE
        val locale = Settings.language(context)
        val hours = DashboardStats.timeValue(context, minutes, DashboardStats.TimeUnit.HOURS)
        val days = DashboardStats.timeValue(context, minutes, DashboardStats.TimeUnit.DAYS)
        val months = DashboardStats.timeValue(context, minutes, DashboardStats.TimeUnit.MONTHS)
        addRouteTile(
            0, R.string.flight_route_stat_distance,
            DashboardStats.kmText(context, dist.totalKm),
            // um die Welt und zum Mond als Icons mit Faktor, nicht als Text
            sub1 = R.drawable.ic_earth to "${DashboardStats.factorText(dist.earthOrbits, locale)}\u00d7",
            sub2 = R.drawable.ic_moon to "${DashboardStats.factorText(dist.moonTrips, locale)}\u00d7"
        )
        addRouteTile(
            1, R.string.flight_route_stat_duration,
            "${hours.text} ${hours.unit.orEmpty()}".trim(),
            // Tage und Monate auch als zwei kleine Kacheln wie in der Distanz-Kachel
            sub1 = null to "${days.text} ${days.unit.orEmpty()}".trim(),
            sub2 = null to "${months.text} ${months.unit.orEmpty()}".trim()
        )
        // Beide Kacheln enden direkt unter den beiden inneren Mini-Kacheln (kein
        // Freiraum): Höhe = Inhalt (wrap_content); beide Kacheln haben dieselbe
        // Struktur (Beschriftung + Wert + Mini-Kachelzeile) und damit gleiche Höhe.

        // Letzter Flug über der aufklappbaren Liste und erster Flug ganz
        // unten - als dieselben Zeitstrahl-Zeilen wie die Liste.
        renderExtremeRow(binding.routeLastContainer, last)

        // Aufklappbare Liste aller Flüge: Titel mit Flugzahl, startet
        // zugeklappt; die Zeilen werden trotzdem gebaut, damit die Liste beim
        // Aufklappen sofort fertig ist.
        binding.tvFlightListTitle.visibility = View.VISIBLE
        binding.tvFlightListTitle.text = resources.getQuantityString(
            R.plurals.flight_route_further_flights, routeEntries.size, routeEntries.size
        )
        binding.ivFlightListToggle.visibility = View.VISIBLE
        binding.ivFlightListToggleEnd.visibility = View.VISIBLE
        listExpanded = false
        binding.flightListRoot.visibility = View.GONE
        binding.ivFlightListToggle.rotation = 0f
        binding.ivFlightListToggleEnd.rotation = 0f
        renderTimeline(newestFirst)

        renderExtremeRow(binding.routeFirstContainer, first)
    }

    /**
     * Eine Kachel in die Kachelzeile unter den Diagrammen (aus item_stat_tile):
     * oben die Beschriftung, darunter der große Wert, darunter zwei kleine
     * Kacheln nebeneinander ([sub1]/[sub2]: optionales Icon + Text, z. B.
     * (ic_earth, "0,3×") oder (null, "1,1 d")). Wie die Kacheln der Reisebuddy-
     * Seite in der Primärfarbe des aktiven Schemas mit Kontrasttext. Die Kachel
     * endet unter den inneren Mini-Kacheln (Höhe = Inhalt, kein Freiraum).
     */
    private fun addRouteTile(
        index: Int,
        labelRes: Int,
        value: String,
        sub1: Pair<Int?, String>,
        sub2: Pair<Int?, String>
    ) {
        val row = binding.routeTilesRow
        val tile = ItemStatTileBinding.inflate(layoutInflater, row, false)
        val card = tile.root as com.google.android.material.card.MaterialCardView
        DashboardTileColors.applyPrimaryCardBackground(card, recolorTexts = true, useAccent = false)
        tile.tvStatTileLabel.setText(labelRes)
        tile.tvStatTileValue.text = value
        tile.tvStatTileCaption.visibility = View.GONE
        tile.statTileSubRow.visibility = View.VISIBLE
        tile.tvStatTileSub1.text = sub1.second
        tile.tvStatTileSub2.text = sub2.second
        tile.ivStatTileSub1Icon.visibility = if (sub1.first != null) View.VISIBLE else View.GONE
        tile.ivStatTileSub2Icon.visibility = if (sub2.first != null) View.VISIBLE else View.GONE
        if (sub1.first != null) tile.ivStatTileSub1Icon.setImageResource(sub1.first!!)
        if (sub2.first != null) tile.ivStatTileSub2Icon.setImageResource(sub2.first!!)
        // Icons in den Mini-Kacheln in der Kachel-Textfarbe (Kontrast zur Primärfläche).
        val iconTint = android.content.res.ColorStateList.valueOf(
            DashboardTileColors.primaryCardTextColor(card)
        )
        tile.ivStatTileSub1Icon.imageTintList = iconTint
        tile.ivStatTileSub2Icon.imageTintList = iconTint
        if (index > 0) {
            (tile.root.layoutParams as? android.widget.LinearLayout.LayoutParams)?.marginStart =
                (4 * resources.displayMetrics.density).toInt()
        }
        row.addView(tile.root)

        // Die beiden kleinen Kacheln innen bekommen einen transluzenten Hintergrund
        // in der Kachel-Textfarbe (vom Schema abgeleitet, keine neue Farbe).
        val textColor = DashboardTileColors.primaryCardTextColor(card)
        val miniBg = android.graphics.Color.argb(
            0x2E,
            android.graphics.Color.red(textColor),
            android.graphics.Color.green(textColor),
            android.graphics.Color.blue(textColor)
        )
        val radius = (8 * resources.displayMetrics.density)
        for (subCard in listOf(tile.subCard1, tile.subCard2)) {
            subCard.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = radius
                setColor(miniBg)
            }
        }
    }

    /** Klappt die Flugliste auf oder zu und dreht beide Pfeilsymbole mit. */
    private fun toggleFlightList() {
        listExpanded = !listExpanded
        binding.flightListRoot.visibility = if (listExpanded) View.VISIBLE else View.GONE
        val rotation = if (listExpanded) 180f else 0f
        binding.ivFlightListToggle.rotation = rotation
        binding.ivFlightListToggleEnd.rotation = rotation
    }

    /** Letzter bzw. erster Flug als Zeitstrahl-Zeile außerhalb des Menüs. */
    private fun renderExtremeRow(container: ViewGroup, entry: LogbookEntry?) {
        container.removeAllViews()
        if (entry == null) {
            container.visibility = View.GONE
            return
        }
        container.visibility = View.VISIBLE
        val row = ItemLayoverTimelineBinding.inflate(layoutInflater, container, false)
        row.root.setOnClickListener { openEditEntry(entry) }
        bindTimelineRow(row, entry)
        (row.root.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin = 0
        container.addView(row.root)
    }

    /**
     * Zeitstrahl mit allen Flügen der Strecke, der jüngste oben - derselbe
     * Aufbau wie auf der Reisebuddy-Detailseite: Datum, Dreiletterroute,
     * Flugnummer, Reisebuddy und Kommentar. Ein Tipp öffnet den Eintrag zum
     * Bearbeiten.
     */
    private fun renderTimeline(entries: List<LogbookEntry>) {
        binding.flightList.removeAllViews()
        if (entries.isEmpty()) return
        entries.forEachIndexed { index, entry ->
            val row = ItemLayoverTimelineBinding.inflate(
                layoutInflater, binding.flightList, false
            )
            row.root.setOnClickListener { openEditEntry(entry) }
            bindTimelineRow(row, entry)
            if (index == entries.lastIndex) {
                (row.root.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin = 0
            }
            binding.flightList.addView(row.root)
        }
        binding.flightListRoot.post {
            if (_binding != null) alignTimelineLine()
        }
    }

    /**
     * Eine Zeitstrahl-Zeile binden: Punkt in der Farbe der Reiseart (wie in
     * der Eintragsliste), daneben ein gleicher Punkt in der Farbe der
     * Reiseklasse, falls erfasst.
     */
    private fun bindTimelineRow(row: ItemLayoverTimelineBinding, entry: LogbookEntry) {
        val context = requireContext()
        row.tvDate.text = entry.date.format(DATE_FORMAT)
        row.bindTimelineDotFlightType(context, entry.flightType)
        val classIndex = BoardingPassLogic.classColorIndex(entry.classType)
        if (classIndex != null) {
            val colors = ClassColorSchemes.colorsFor(Settings.getClassScheme(context))
            row.timelineDotClass.visibility = View.VISIBLE
            row.timelineDotClass.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(context, colors[classIndex]))
        } else {
            row.timelineDotClass.visibility = View.GONE
        }
        row.tvRoute.text = getString(
            R.string.import_review_summary_route,
            entry.fromAirport.uppercase(),
            entry.toAirport.uppercase()
        )
        // Flugnummer, dahinter nach einem Punkt der Flugzeugtyp ("LH 400 · A320").
        val number = flightNumber(entry)
        val type = entry.aircraftType?.trim()?.takeIf { it.isNotEmpty() }
        val meta = when {
            number != null && type != null -> "$number \u00b7 $type"
            number != null -> number
            else -> type
        }
        row.tvMeta.visibility = if (meta != null) View.VISIBLE else View.GONE
        if (meta != null) row.tvMeta.text = meta
        val buddy = entry.travelBuddy?.takeIf { it.isNotBlank() }
        row.ivBuddy.visibility = if (buddy != null) View.VISIBLE else View.GONE
        row.tvBuddy.visibility = if (buddy != null) View.VISIBLE else View.GONE
        if (buddy != null) row.tvBuddy.text = buddy
        row.bindTimelineComment(entry.comment)
    }

    /** Eintrag des Zeitstrahls bearbeiten: dieselbe Seite "Flug bearbeiten". */
    private fun openEditEntry(entry: LogbookEntry) {
        findNavController().navigate(
            R.id.action_flight_route_detail_to_add_entry,
            bundleOf("entryId" to (entry.id ?: -1L))
        )
    }

    /**
     * Die senkrechte Linie des Zeitstrahls verbindet nur die Punkte: Sie
     * beginnt auf halber Höhe der obersten Zeile und endet auf halber Höhe
     * der untersten, wie auf der Reisebuddy-Detailseite.
     */
    private fun alignTimelineLine() {
        val rows = binding.flightList
        val first = rows.getChildAt(0) ?: return
        val last = rows.getChildAt(rows.childCount - 1)
        val start = first.height / 2
        val end = rows.height - last.height / 2
        val params = binding.flightListLine.layoutParams as? ViewGroup.MarginLayoutParams
            ?: return
        params.height = (end - start).coerceAtLeast(0)
        params.topMargin = start
        binding.flightListLine.layoutParams = params
    }

    /**
     * Diagramm-Stücke für die Anzeige auf dieser Seite: die Farben bleiben wie
     * überall in der App (Reiseart-Farben inkl. Privat-Braun, Reiseklassen
     * aus dem gewählten Klassen-Farbschema).
     */
    private fun pieSlices(slices: List<ChartData.Slice>): List<PieChartView.Slice> {
        val context = requireContext()
        return slices.map {
            PieChartView.Slice(it.label, it.value, ContextCompat.getColor(context, it.colorRes))
        }
    }

    /**
     * Vergrößert ein Kreisdiagramm animiert in die Mitte des Bildschirms über
     * abgedunkeltem Hintergrund; die Legende zeigt Beschriftung und Anzahl
     * je Stück.
     */
    private fun showPieOverlay(titleRes: Int, slices: List<PieChartView.Slice>) {
        if (slices.isEmpty()) return
        binding.tvPieOverlayTitle.setText(titleRes)
        binding.pieOverlayChart.showLegend = true
        binding.pieOverlayChart.sliceTouchEnabled = false
        binding.pieOverlayChart.setSlices(slices)
        binding.pieScrim.animate().cancel()
        binding.pieOverlayChart.animate().cancel()
        binding.pieOverlay.visibility = View.VISIBLE
        if (animationsEnabled()) {
            binding.pieScrim.alpha = 0f
            binding.pieOverlayChart.alpha = 0f
            binding.pieOverlayChart.scaleX = 0.4f
            binding.pieOverlayChart.scaleY = 0.4f
            binding.pieScrim.animate().alpha(1f).setDuration(200).start()
            binding.pieOverlayChart.animate()
                .alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(280)
                .setInterpolator(OvershootInterpolator())
                .start()
        } else {
            binding.pieScrim.alpha = 1f
            binding.pieOverlayChart.alpha = 1f
            binding.pieOverlayChart.scaleX = 1f
            binding.pieOverlayChart.scaleY = 1f
        }
    }

    /** Klappt das vergrößerte Kreisdiagramm wieder zu. */
    private fun hidePieOverlay() {
        if (_binding == null) return
        if (animationsEnabled()) {
            binding.pieScrim.animate().alpha(0f).setDuration(150).start()
            binding.pieOverlayChart.animate()
                .alpha(0f).scaleX(0.4f).scaleY(0.4f)
                .setDuration(150)
                .withEndAction {
                    if (_binding != null) binding.pieOverlay.visibility = View.GONE
                }
                .start()
        } else {
            binding.pieOverlay.visibility = View.GONE
        }
    }

    /** Ob Systemanimationen laufen dürfen (Einstellung „Animationsdauer“). */
    private fun animationsEnabled(): Boolean =
        android.provider.Settings.Global.getFloat(
            requireContext().contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) != 0f

    /** Airline und Flugnummer als Zeile, falls vorhanden. */
    private fun flightNumber(entry: LogbookEntry): String? =
        listOfNotNull(entry.airline, entry.flightNumber)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .takeIf { it.isNotBlank() }

    override fun onDestroyView() {
        super.onDestroyView()
        loadGeneration++
        if (_binding != null) {
            binding.routeMap.cancelRouteAnimation()
            binding.pieScrim.animate().cancel()
            binding.pieOverlayChart.animate().cancel()
        }
        _binding = null
    }

    companion object {
        /** Name des Navigationsarguments, siehe `nav_graph.xml`. */
        const val ARG_ROUTE = "route"

        /** Einheitlicher Abstand zwischen den Abschnitten der Seite in dp. */
        private const val SECTION_GAP_DP = 24

        private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    }
}
