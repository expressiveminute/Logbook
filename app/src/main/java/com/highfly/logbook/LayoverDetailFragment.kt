package com.highfly.logbook

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.navigation.fragment.findNavController
import com.highfly.logbook.databinding.FragmentLayoverDetailBinding
import com.highfly.logbook.databinding.ItemLayoverTimelineBinding
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Detailseite zu einem Layover-Ziel: zentrierter Kopfbereich (Code, Name,
 * Stadt und Land mit Flagge), Länderauszug mit Flughafen-Marker, darunter die
 * Auswertung der im Layover verbrachten Zeit und ein Zeitstrahl aller Layover
 * an diesem Flughafen, der jüngste oben. Der Zeitraum entspricht der Kachel,
 * von der aus die Seite geöffnet wurde.
 */
class LayoverDetailFragment : LogbookFragment() {

    private var _binding: FragmentLayoverDetailBinding? = null
    private val binding get() = _binding!!

    /**
     * Aufklappbarer Zeitstrahl unten: Titel mit Flugzahl und Aufklapp-Pfeile,
     * wie auf der Flugstrecken-Detailseite - siehe [TimelineListController].
     */
    private val listController by lazy {
        TimelineListController(
            binding.layoverListHeader,
            binding.tvLayoverListTitle,
            binding.ivLayoverListToggle,
            binding.ivLayoverListToggleEnd,
            binding.timelineRoot,
            binding.timelineLine,
            binding.layoverTimeline
        )
    }

    private var code: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val context = requireContext()
        val config = org.osmdroid.config.Configuration.getInstance()
        config.load(context, context.getSharedPreferences("osmdroid", android.content.Context.MODE_PRIVATE))
        config.userAgentValue = context.packageName
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentLayoverDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Platz unter der schwebenden Navigationsleiste.
        binding.detailScroll.addBottomNavPadding()

        // Kopfzeile des Zeitstrahls: antippen klappt die Liste auf und zu.
        listController.setupToggle(requireContext())

        code = requireArguments().getString(ARG_AIRPORT_CODE)?.trim()?.uppercase() ?: ""

        binding.btnBack.setOnClickListener {
            findNavController().navigateUp()
        }
        binding.tvDetailSubtitle.text = getString(
            R.string.tile_detail_period_flight_type,
            PeriodOptions.label(
                requireContext(),
                Settings.getDefaultPeriodKey(requireContext())
            ),
            FlightTypeOptions.label(
                requireContext(),
                Settings.getFlightTypeFilterKey(requireContext())
            )
        )

        renderHeader()
        renderMap()
    }

    /**
     * Code mittig, darunter der Name, darunter "Stadt, Land" mit der Flagge
     * dahinter. Die Flagge steht nicht neben dem Code: neben dem Code wirkt
     * sie wie eine zweite Beschriftung, in der Ortszeile gehört sie zum Land.
     */
    private fun renderHeader() {
        binding.tvAirportCode.text = code
        val info = AirportNames.get(requireContext(), code)
        val iso = AirportData.country(requireContext(), code)
        if (info?.name != null && info.name.isNotBlank()) {
            binding.tvAirportName.visibility = View.VISIBLE
            binding.tvAirportName.text = info.name
        }
        val location = listOfNotNull(
            info?.city?.takeIf { it.isNotBlank() },
            iso?.takeIf { it.isNotBlank() }?.let { countryName(it) }
        ).joinToString(", ")
        val line = listOfNotNull(
            location.takeIf { it.isNotBlank() },
            iso?.takeIf { it.isNotBlank() }?.let { AirportData.flagEmoji(it) }
        ).joinToString(" ")
        if (line.isNotBlank()) {
            binding.tvAirportCityCountry.visibility = View.VISIBLE
            binding.tvAirportCityCountry.text = line
        }
    }

    private fun countryName(iso: String): String? {
        val country = CountryShapes.load(requireContext())
            ?.firstOrNull { it.iso2 == iso }
            ?: return null
        return if (useGermanNames(Locale.getDefault())) country.nameDe else country.nameEn
    }

    /** Die App ist deutschsprachig, values-en liefert die englischen Namen. */
    private fun useGermanNames(locale: Locale): Boolean =
        locale.language.isEmpty() || locale.language == Settings.LANG_DE

    /** Kartenausschnitt der Weltkarte, auf das Land gezoomt, mit Marker. */
    private fun renderMap() {
        val iso = AirportData.country(requireContext(), code)
        val country = iso?.let { ic ->
            CountryShapes.load(requireContext())?.firstOrNull { it.iso2 == ic }
        }
        val marker = AirportData.location(requireContext(), code)
        if (country == null || marker == null) return
        binding.countryMapCard.visibility = View.VISIBLE
        binding.countryMap.setData(country, marker, code)
        val label = binding.tvAirportCityCountry.text.ifBlank { code }
        binding.countryMap.contentDescription = getString(
            R.string.layover_map_desc,
            label,
            code
        )
    }

    /**
     * Auswertung der Layover-Zeit unter der Karte: die Summe der Längen aus
     * "Neuer Flug" steht über einer Leiste, die mit dieser Zeit füllt. Die
     * Einheit richtet sich nach der Zeit: unter einem Tag zählt die Leiste in
     * Tagen, darüber in Wochen, Monaten, Quartalen und Jahren.
     *
     * Ohne erfasste Längen steht dort eine leere Leiste mit 0 h - das ist
     * eine Angabe ("nichts eingetragen"), kein Fehler.
     */
    private fun renderLayoverTime() {
        val hours = ChartData.layoverHoursTotal(
            DashboardStats.dashboardEntries(requireContext()),
            code
        )
        binding.layoverTimeContainer.visibility = View.VISIBLE
        binding.tvLayoverTime.text = breakdownText(hours)
        binding.layoverTimeBar.setLayoverHours(hours, stepLabel(hours))
    }

    /**
     * Beschriftung des Skalenendes, also die Einheit, in der gerade gezählt
     * wird: 30 Stunden stehen als "1 Woche" an der Leiste, 400 Stunden als
     * "1 Quartal". Erst wenn das Jahr überzogen ist, zählt die Leiste in
     * ganzen Jahren, weil eine längere Strecke dann mehr als ein Jahr umfasst.
     */
    private fun stepLabel(hours: Int): String {
        val units = LayoverTimeScale.scaleUnits(hours)
        return when (LayoverTimeScale.stepIndex(hours)) {
            0 -> getString(R.string.layover_time_step_day)
            1 -> getString(R.string.layover_time_step_week)
            2 -> getString(R.string.layover_time_step_month)
            3 -> getString(R.string.layover_time_step_quarter)
            else -> resources.getQuantityString(
                R.plurals.layover_time_step_year, units, units
            )
        }
    }

    /**
     * Dauer über der Leiste: die verbrachte Zeit in jeder Einheit als
     * Gesamtwert, getrennt durch Punkte - 2 Wochen, 6 Tage und 19 Stunden
     * stehen als "499 h · 20,8 Tage · 3 Wochen". Stunden stehen ganzzahlig,
     * alle anderen Einheiten mit höchstens einer Nachkommastelle; eine volle
     * Einheit fällt ohne ",0" an. Gezeigt wird nur, was die Leiste auch zeigt:
     * die größte Einheit bleibt eine Stufe unter dem Skalenende.
     */
    private fun breakdownText(hours: Int): String {
        val totals = LayoverTimeScale.totals(hours)
        val step = LayoverTimeScale.stepIndex(hours)
        val parts = buildList {
            add(getString(R.string.layover_time_unit_hours, number(totals.hours)))
            if (step >= 1) {
                add(part(R.plurals.layover_time_unit_days, totals.days))
            }
            if (step >= 2) {
                add(part(R.plurals.layover_time_unit_weeks, totals.weeks))
            }
            if (step >= 3) {
                add(part(R.plurals.layover_time_unit_months, totals.months))
            }
            if (step >= 4) {
                add(part(R.plurals.layover_time_unit_quarters, totals.quarters))
            }
        }
        return parts.joinToString(BREAKDOWN_SEPARATOR)
    }

    /** Ganzzahl mit Tausendertrennzeichen, wie überall sonst in der App. */
    private fun number(value: Int): String =
        String.format(Settings.language(requireContext()), "%,d", value)

    /**
     * Einheiten-Teil mit höchstens einer Nachkommastelle und passendem
     * Singular/Plural. Die Form richtet sich nach dem, was dasteht: nur eine
     * glatt als "1" angezeigte Zahl steht im Singular. Sonst stünde bei knapp
     * einer Woche "1 Wochen", weil die Anzeige die ",0" weglässt.
     */
    private fun part(resId: Int, value: Double): String {
        val text = decimal(value)
        val quantity = if (text == decimal(1.0)) 1 else 2
        return resources.getQuantityString(resId, quantity, text)
    }

    private fun decimal(value: Double): String =
        LayoverTimeScale.trimmedDecimal(value, Locale.getDefault())

    /**
     * Aufklappbarer Zeitstrahl mit allen Layovern des Zeitraums an diesem
     * Flughafen, der jüngste oben, wie auf der Flugstrecken-Detailseite
     * (Titel mit Flugzahl, Aufklapp-Pfeile, startet zugeklappt).
     */
    private fun renderTimeline() {
        val entries = ChartData.layoverHistoryNewestFirst(
            DashboardStats.dashboardEntries(requireContext()),
            code
        )
        // Neuestes Layover als eigene Zeile über der aufklappbaren Liste,
        // ältestes Layover darunter - wie auf der Flugstrecken-Detailseite.
        binding.tvEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        listController.showWithExtremes(
            requireContext(),
            R.plurals.timeline_further_flights,
            layoutInflater,
            entries,
            binding.layoverLastContainer,
            binding.layoverFirstContainer,
            bindRow = { row, entry -> bindTimelineRow(row, entry) },
            onEntryClick = { entry -> openBoardingPass(entry) }
        )
    }

    /**
     * Eine Zeitstrahl-Zeile binden: Neben dem Datum steht die Flugroute, im
     * Punkt der Reiseart steht die Layoverlänge des Eintrags in Stunden (die
     * Dauer steht immer in Weiss, auch auf hellem Grund), daneben Flugnummer,
     * rechts davon der Reisebuddy und der Kommentar, falls vorhanden.
     */
    private fun bindTimelineRow(row: ItemLayoverTimelineBinding, entry: LogbookEntry) {
        row.tvDate.text = entry.date.format(DATE_LABEL_FORMAT)
        // Im Punkt steht die Layoverlänge aus "Neuer Flug", also genau die
        // Zeit, die auch die Leiste weiter oben zusammenzählt. Die Flugzeit
        // des Eintrags gehört nicht hierher - sie wäre eine andere Größe.
        // Der Punkt selbst trägt die Farbe der Reiseart des Eintrags.
        row.timelineDot.text =
            entry.layoverHours?.let { hours -> "$hours h" }.orEmpty()
        // Die Dauer im Punkt steht immer in Weiss, auch auf hellem Grund
        // (z. B. Deadhead).
        row.bindTimelineDotFlightType(
            requireContext(), entry.flightType, textColor = android.graphics.Color.WHITE
        )
        row.bindTimelineRoute(
            entry.fromAirport.uppercase(),
            entry.toAirport.uppercase()
        )
        val number = listOfNotNull(entry.airline, entry.flightNumber)
            .joinToString(" ")
        row.tvMeta.visibility = if (number.isNotBlank()) View.VISIBLE else View.GONE
        if (number.isNotBlank()) row.tvMeta.text = number
        val buddy = entry.travelBuddy?.takeIf { it.isNotBlank() }
        row.ivBuddy.visibility = if (buddy != null) View.VISIBLE else View.GONE
        row.tvBuddy.visibility = if (buddy != null) View.VISIBLE else View.GONE
        if (buddy != null) row.tvBuddy.text = buddy
        row.bindTimelineComment(entry.comment)
    }

    /**
     * Tipp auf eine Zeile des Zeitstrahls: Bordkarte des Flugs öffnen, mit
     * der Kennung des Eintrags als Argument.
     */
    private fun openBoardingPass(entry: LogbookEntry) {
        findNavController().navigate(
            R.id.action_layover_detail_to_boarding_pass,
            bundleOf("entryId" to (entry.id ?: -1L))
        )
    }

    /**
     * Layover-Zeit und Zeitstrahl werden erst hier und damit bei jeder
     * Rueckkehr aus dem Bearbeiten-Screen neu gezeichnet. Nur so sind
     * Aenderungen an einem Eintrag (Layoverlänge, Route, Reisebuddy) sofort
     * sichtbar, ohne dass man die Seite dafuer neu oeffnen muss.
     */
    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            binding.countryMap.onResume()
            renderLayoverTime()
            renderTimeline()
        }
    }

    override fun onPause() {
        if (_binding != null) binding.countryMap.onPause()
        super.onPause()
    }

    override fun onDestroyView() {
        if (_binding != null) binding.countryMap.onDetach()
        super.onDestroyView()
        _binding = null
    }

    companion object {
        /** Name des Navigationsarguments, siehe `nav_graph.xml`. */
        const val ARG_AIRPORT_CODE = "code"

        /** Trenner zwischen den Teilen der Dauerangabe über der Leiste. */
        const val BREAKDOWN_SEPARATOR = " · "

        val DATE_LABEL_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    }
}