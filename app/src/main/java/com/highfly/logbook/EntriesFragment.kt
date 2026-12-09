package com.highfly.logbook

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import androidx.core.content.ContextCompat
import androidx.core.view.doOnPreDraw
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.highfly.logbook.databinding.FragmentEntriesBinding

class EntriesFragment : LogbookFragment(), ImeVisibilityAware, BackPressAware {

    private var _binding: FragmentEntriesBinding? = null

    private val binding get() = _binding!!

    companion object {
        /** Schlüssel der Freitextsuche im gespeicherten Instanzzustand. */
        private const val KEY_SEARCH_QUERY = "searchQuery"
    }

    private data class EntryFilter(
        val travelType: String = "",
        val airline: String = "",
        val airport: String = "",
        val aircraftType: String = "",
        val registration: String = "",
        val classType: String = "",
        val layover: String = "",
        val travelBuddy: String = "",
    ) {
        fun isActive(): Boolean = listOf(
            travelType, airline, airport, aircraftType, registration, classType, layover, travelBuddy
        ).any { it.isNotBlank() }
    }

    private lateinit var adapter: EntryListAdapter

    private val allEntries = mutableListOf<LogbookEntry>()
    private var activeFilters = EntryFilter()
    private var dataLoaded = false
    private var loadGeneration = 0
    private var scrollToEntryId: Long? = null

    /**
     * Erfolge, die ein Eintrag auslöste (Entry-ID -> erreichte Erfolge), für
     * die Medaille rechts neben der Reiseart. Wird zusammen mit den Einträgen
     * im Hintergrund geladen, siehe [loadEntries]. Wichtig ist der volle
     * [Achievements.Reached] samt seinem Label (z. B. der Name der
     * Hauptairline): [Achievements.Definition.title] allein kann den Titel
     * "N. Flug mit <Airline>" nicht auflösen und würde mit
     * MissingFormatArgumentException abstürzen.
     */
    private var achievementMedals: Map<Long, List<Achievements.Reached>> = emptyMap()

    /**
     * Ob die Startposition der Liste schon angesprungen wurde. Beim ersten
     * Oeffnen startet die Liste nicht ganz oben, sondern bei den ersten
     * geflogenen Eintraegen - die geplanten Fluege ("Upcoming") stehen darueber
     * und werden erst beim Hochscrollen sichtbar.
     */
    private var initialScrollDone = false

    /** Suchfeld rechts neben der Lupe offen oder zu. */
    private var searchActive = false

    /**
     * Inhalt des Freitextsuchfelds. Bleibt als Instanzfeld über das Bearbeiten
     * eines Flugs und die Bordkarte hinweg erhalten (die Ansicht wird dabei
     * neu aufgebaut) und zusätzlich im savedInstanceState, damit die Suche
     * auch nach Prozess-Neustart wieder aktiv angezeigt wird.
     */
    private var searchQuery = ""

    private val searchHandler = Handler(Looper.getMainLooper())
    private var searchRunnable: Runnable? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentEntriesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // Der letzte Eintrag bleibt über der schwebenden Navigationsleiste sichtbar.
        binding.entriesList.addBottomNavPadding()
        binding.entriesList.layoutManager = LinearLayoutManager(requireContext())
        adapter = EntryListAdapter(requireContext(), ::openEdit, ::confirmDelete, ::openBoardingPass)
        binding.entriesList.adapter = adapter
        binding.entriesList.itemAnimator?.changeDuration = 0
        setupSearch()
        // Eine aktive Freitextsuche wird nach dem Neuaufbau der Ansicht (z. B.
        // Rückkehr vom Bearbeiten oder von der Bordkarte) wieder aufgeklappt.
        restoreSearch(savedInstanceState)
        consumePresetAirport()
        updateFilterIcon()
        binding.tileEntryFilter.setOnClickListener { showFilterDialog() }
        setupBackArrow()
        // Plus-Knopf wie auf dem Dashboard: schwebt über der Navigationsleiste.
        binding.fabAddEntry.addBottomNavMargin()
        binding.fabAddEntry.setOnClickListener {
            findNavController().navigate(R.id.action_entries_to_add_entry)
        }
        // Scroll-Griff am rechten Rand: spiegelt die Scroll-Position, ist per
        // Drag bedienbar und erscheint erst beim Scrollen (siehe FastScrollBar).
        binding.fastScrollBar.bind(binding.entriesList)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SEARCH_QUERY, searchQuery)
    }

    /**
     * Oeffnet sich die Tastatur, verschwindet die Navigationsleiste und der
     * Bereich der Liste wird kleiner. Der letzte Eintrag wird dabei mittig
     * abgeschnitten. Das sieht wie ein leeres Eingabefeld aus, also schieben
     * wir die Liste so weit, dass die Unterkante genau an einer Kartengrenze
     * liegt. doOnPreDraw statt post(), weil die Liste erst im nachfolgenden
     * Layout ihre neue Hoehe bekommt.
     */
    override fun onImeVisibilityChanged(visible: Boolean) {
        if (!visible) return
        // Die Tastaturanimation kann noch laufen, wenn die Seite schon gewechselt
        // ist - dann gibt es keine Ansicht mehr, die geschoben werden könnte.
        val list = _binding?.entriesList ?: return
        list.doOnPreDraw { alignListBottomToItemGap() }
    }

    private fun alignListBottomToItemGap() {
        if (_binding == null) return
        val list = binding.entriesList
        val layoutManager = list.layoutManager as? LinearLayoutManager ?: return
        if (adapter.itemCount == 0) return
        val lastVisible = layoutManager.findLastVisibleItemPosition()
        if (lastVisible == RecyclerView.NO_POSITION) return
        val lastView = layoutManager.findViewByPosition(lastVisible) ?: return
        if (lastView.bottom <= list.height - list.paddingBottom) return
        // Wir wollen an einer Kartengrenze ausrichten, nicht an einer
        // Monatsüberschrift, deshalb suchen wir die nächste Kachel.
        val nextItem = adapter.nextItemPositionAfter(lastVisible)
        val target = if (nextItem >= 0) nextItem else lastVisible
        layoutManager.scrollToPositionWithOffset(target, list.height)
    }

    /**
     * Shows a back arrow when this fragment was opened from the world map,
     * letting the user return directly to the map.
     */
    private fun setupBackArrow() {
        val previousId = findNavController().previousBackStackEntry?.destination?.id
        if (previousId == R.id.nav_world_map) {
            binding.btnBackEntries.visibility = View.VISIBLE
            binding.btnBackEntries.setOnClickListener { findNavController().navigateUp() }
        } else {
            binding.btnBackEntries.visibility = View.GONE
        }
    }

    override fun onResume() {
        super.onResume()
        consumePresetAirport()
        loadEntries()
    }

    /**
     * Loads the entry list in the background so the fragment stays responsive
     * during the (first) database read. A generation counter discards stale
     * results when this fragment is left and re-entered quickly.
     */
    private fun loadEntries() {
        val generation = ++loadGeneration
        binding.entriesProgress.visibility = View.VISIBLE

        val appContext = requireContext().applicationContext
        Thread {
            val entries = LogbookRepository.getEntries()
            // Dieselbe Auswertung wie die Achievements-Seite: welcher Flug
            // welchen Erfolg auslöste.
            val medals = Achievements.evaluate(appContext).reached
                .mapNotNull { reached ->
                    reached.entry.id?.let { it to reached }
                }
                .groupBy({ it.first }, { it.second })
            view?.post {
                if (generation != loadGeneration || _binding == null) return@post
                binding.entriesProgress.visibility = View.GONE
                allEntries.clear()
                allEntries += entries
                achievementMedals = medals
                dataLoaded = true
                renderEntries()
            }
        }.start()
    }

    /**
     * Applies an optional airport preset passed by the world map (tap on an
     * airport -> "show all entries for this airport"). The airport is entered
     * into the search field, which already matches departures and arrivals.
     */
    private fun consumePresetAirport() {
        val airport = arguments?.getString("airportFilter").orEmpty().trim().uppercase()
        if (airport.isBlank()) return
        // Das Feld ist zugeklappt, solange nicht gesucht wird. Damit der
        // uebergebene Flughafen sichtbar bleibt, klappen wir es auf - ohne
        // Tastatur, die Seite wurde ja gerade erst geoeffnet.
        openSearch(showKeyboard = false)
        if (binding.etEntrySearch.text?.toString()?.trim()?.uppercase() != airport) {
            binding.etEntrySearch.setText(airport)
        }
        arguments?.remove("airportFilter")
        renderEntries()
    }

    private fun setupSearch() {
        binding.btnEntrySearch.setOnClickListener {
            if (searchActive) closeSearch() else openSearch(showKeyboard = true)
        }
        binding.etEntrySearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                // Der Text wird sofort mitgenommen, damit er einen Ansichtswechsel
                // (Bearbeiten, Bordkarte) überlebt - siehe restoreSearch.
                searchQuery = s.toString()
                searchRunnable?.let(searchHandler::removeCallbacks)
                val runnable = Runnable { renderEntries() }
                searchRunnable = runnable
                searchHandler.postDelayed(runnable, 250)
            }
        })
        binding.etEntrySearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_DONE
            ) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
    }

    /**
     * Klappt das Suchfeld auf. Es schiebt sich von rechts ueber den ganzen Kopf
     * bis an den Filter; nur der Filter bleibt rechts sichtbar. Die Lupe faehrt
     * dabei an den rechten Feldrand und wird dort zum Schliessen-X.
     */
    private fun openSearch(showKeyboard: Boolean) {
        if (searchActive) return
        searchActive = true
        val field = binding.etEntrySearch
        field.visibility = View.VISIBLE
        field.alpha = 0f
        field.translationX = resources.displayMetrics.widthPixels.toFloat()
        field.doOnPreDraw {
            val view = _binding ?: return@doOnPreDraw
            if (!searchActive) return@doOnPreDraw
            val distance = view.etEntrySearch.width.toFloat().coerceAtLeast(1f)
            view.etEntrySearch.translationX = distance
            view.etEntrySearch.animate()
                .translationX(0f).alpha(1f).setDuration(220).start()
            // Die Lupe sitzt sonst mittig; beim Oeffnen faehrt sie an den
            // rechten Rand des Suchfelds und wird dort zum Schliessen-X.
            val target = view.etEntrySearch.right -
                view.btnEntrySearch.width - view.btnEntrySearch.left
            view.btnEntrySearch.animate()
                .translationX(target.toFloat()).setDuration(220).start()
        }
        binding.btnEntrySearch.setIconResource(R.drawable.ic_close)
        binding.btnEntrySearch.contentDescription = getString(R.string.entries_search_close)
        if (showKeyboard) {
            binding.etEntrySearch.requestFocus()
            ContextCompat.getSystemService(requireContext(), InputMethodManager::class.java)
                ?.showSoftInput(binding.etEntrySearch, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /**
     * Stellt die Freitextsuche nach einem Neuaufbau der Ansicht wieder her:
     * War eine Suche aktiv (Text im Feld), klappt sich das Feld wieder auf und
     * zeigt den Text - ohne Tastatur. So bleibt nach dem Bearbeiten eines
     * Flugs oder der Bordkarte sichtbar, dass ein Freitextfilter wirkt.
     */
    private fun restoreSearch(savedInstanceState: Bundle?) {
        savedInstanceState?.getString(KEY_SEARCH_QUERY)?.let { searchQuery = it }
        val query = searchQuery.trim()
        if (query.isEmpty()) return
        // Die Ansicht ist frisch aufgebaut, das Feld ist zugeklappt (GONE).
        searchActive = false
        openSearch(showKeyboard = false)
        if (binding.etEntrySearch.text?.toString() != query) {
            binding.etEntrySearch.setText(query)
        }
        renderEntries()
    }

    /** Klappt das Suchfeld wieder zu und raeumt die Suche ab. */
    private fun closeSearch() {
        if (!searchActive) return
        searchActive = false
        searchQuery = ""
        val field = binding.etEntrySearch
        field.clearFocus()
        hideKeyboard()
        val distance = field.width.toFloat().coerceAtLeast(1f)
        field.animate()
            .translationX(distance)
            .alpha(0f)
            .setDuration(200)
            .withEndAction {
                val view = _binding ?: return@withEndAction
                view.etEntrySearch.visibility = View.GONE
                view.etEntrySearch.translationX = 0f
                view.etEntrySearch.alpha = 1f
                view.etEntrySearch.setText("")
            }
            .start()
        // Die Lupe kehrt aus dem rechten Feldrand in die Mitte zurueck.
        binding.btnEntrySearch.animate().translationX(0f).setDuration(200).start()
        binding.btnEntrySearch.setIconResource(R.drawable.ic_search)
        binding.btnEntrySearch.contentDescription = getString(R.string.entries_search_open)
    }

    private fun hideKeyboard() {
        ContextCompat.getSystemService(requireContext(), InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(binding.etEntrySearch.windowToken, 0)
    }

    /**
     * Die Zurück-Taste räumt zuerst das Suchfeld ab (wie das Schliessen-X) und
     * navigiert erst beim zweiten Druck zurück.
     */
    override fun onBackPressed(): Boolean {
        if (!searchActive) return false
        closeSearch()
        return true
    }

    private fun renderEntries() {
        val query = binding.etEntrySearch.text?.toString().orEmpty().trim()
        val visible = allEntries.filter { entry ->
            // Freitext über alle Felder kombiniert (Airline+Nummer, Strecke,
            // Buddies, Kommentar, Muster, Datum ...), siehe EntrySearch.
            val matchesQuery = EntrySearch.matches(entry, query)
            val matchesFilters = filtersMatch(entry)
            matchesQuery && matchesFilters
        }
        adapter.schemeColors =
            ClassColorSchemes.textColorsFor(Settings.getClassScheme(requireContext()))
        adapter.achievementMedals = achievementMedals
        // Die Tagesordnung (Layover immer oben, Hin-/Rückflug-Paare ab der
        // Homebase gruppiert, erster Flug des Tages unten) richtet sich nach
        // dem, was tatsächlich angezeigt wird; die Homebase kommt dabei aus
        // dem ganzen Logbuch, nicht nur dem gefilterten Rest, und wird zentral
        // in LogbookRepository gepflegt.
        val homebases = setOfNotNull(Homebase.current)
            .ifEmpty { EntryDayOrder.busiestAirports(allEntries) }
        adapter.submit(EntryDayOrder.reorder(visible, homebases))
        binding.entriesEmpty.setText(
            if (allEntries.isEmpty()) R.string.entries_empty else R.string.entries_no_results
        )
        binding.entriesEmpty.visibility =
            if (dataLoaded && visible.isEmpty()) View.VISIBLE else View.GONE

        val pendingScroll = scrollToEntryId
        if (pendingScroll != null) {
            scrollToEntryId = null
            // Die Startposition ist damit erledigt, auch wenn die Daten erst
            // spaeter eintreffen.
            initialScrollDone = true
            // Die Seite scrollt selbst gezielt zum bearbeiteten Eintrag; die
            // globale Wiederherstellung der Scroll-Position darf nicht dagegen.
            cancelPendingScrollRestore()
            // Die Adapterposition holen wir aus dem Adapter, weil zwischen den
            // Kacheln Monatsüberschriften stehen und die Indexe der Kacheln
            // dadurch nicht mit denen der gefilterten Liste übereinstimmen.
            val target = adapter.positionOfEntry(pendingScroll)
            if (target >= 0) {
                binding.entriesList.post {
                    val layoutManager =
                        binding.entriesList.layoutManager as? LinearLayoutManager
                            ?: return@post
                    layoutManager.scrollToPosition(target)
                    binding.entriesList.post {
                        val item = layoutManager.findViewByPosition(target) ?: return@post
                        val listCenter = binding.entriesList.height / 2f
                        val itemCenter = item.top + item.height / 2f
                        binding.entriesList.scrollBy(0, (itemCenter - listCenter).toInt())
                    }
                }
            }
        } else if (dataLoaded && !initialScrollDone) {
            // Erstmaliges Oeffnen mit geladenen Daten: Die geplanten Fluege
            // ("Upcoming") stehen ganz oben in der Liste, sollen aber erst
            // sichtbar werden, wenn man selbst hochscrollt. Die Liste startet
            // deshalb direkt bei den ersten geflogenen Eintraegen - es sei
            // denn, eine Wiederherstellung der Scroll-Position steht noch aus
            // (Rueckkehr auf die Seite), die hat Vorrang.
            initialScrollDone = true
            if (!hasPendingScrollRestore(binding.entriesList.id)) {
                val target = adapter.firstPastRowPosition()
                if (target > 0) {
                    binding.entriesList.post {
                        val layoutManager =
                            binding.entriesList.layoutManager as? LinearLayoutManager
                                ?: return@post
                        layoutManager.scrollToPositionWithOffset(target, 0)
                    }
                }
            }
        }

    }

    private fun filtersMatch(entry: LogbookEntry): Boolean {
        val travelFilter = activeFilters.travelType
        if (travelFilter.isNotBlank()) {
            val target = ChartData.normalizeFlightType(travelFilter)
            if (target != null && ChartData.normalizeFlightType(entry.flightType) != target) {
                return false
            }
        }
        val airlineFilter = activeFilters.airline
        if (airlineFilter.isNotBlank() && entry.airline?.uppercase() != airlineFilter.uppercase()) {
            return false
        }
        val airportFilter = activeFilters.airport
        if (airportFilter.isNotBlank()) {
            val target = airportFilter.uppercase()
            if (entry.fromAirport.uppercase() != target && entry.toAirport.uppercase() != target) {
                return false
            }
        }
        val aircraftFilter = activeFilters.aircraftType
        if (aircraftFilter.isNotBlank() &&
            entry.aircraftType?.uppercase() != aircraftFilter.uppercase()
        ) {
            return false
        }
        val registrationFilter = activeFilters.registration
        if (registrationFilter.isNotBlank() &&
            entry.registration?.uppercase() != registrationFilter.uppercase()
        ) {
            return false
        }
        val classFilter = activeFilters.classType
        if (classFilter.isNotBlank()) {
            val target = ChartData.normalizeClassType(classFilter)
            if (target != null && ChartData.normalizeClassType(entry.classType) != target) {
                return false
            }
        }
        if (!TravelBuddyStats.matches(entry.travelBuddy, activeFilters.travelBuddy)) {
            return false
        }
        val layoverFilter = activeFilters.layover
        if (layoverFilter.isNotBlank()) {
            val wantLayover = layoverFilter == getString(R.string.world_map_filter_layover_yes)
            if (entry.layover != wantLayover) {
                return false
            }
        }
        return true
    }

    private fun showFilterDialog() {
        val sheetView = layoutInflater.inflate(R.layout.sheet_entry_filter, null)
        val filterTravelType =
            sheetView.findViewById<AutoCompleteTextView>(R.id.filter_travel_type)
        val filterAirline =
            sheetView.findViewById<AutoCompleteTextView>(R.id.filter_airline)
        val filterAirport =
            sheetView.findViewById<AutoCompleteTextView>(R.id.filter_airport)
        val filterAircraftType =
            sheetView.findViewById<AutoCompleteTextView>(R.id.filter_aircraft_type)
        val filterRegistration =
            sheetView.findViewById<AutoCompleteTextView>(R.id.filter_registration)
        val filterClassType =
            sheetView.findViewById<AutoCompleteTextView>(R.id.filter_class_type)
        val filterLayover =
            sheetView.findViewById<AutoCompleteTextView>(R.id.filter_layover)
        // Der Fluggast kennt kein Layover - weder bei der Eingabe noch im Filter.
        sheetView.findViewById<View>(R.id.filter_layover_field).visibility =
            if (Settings.getRole(requireContext()).showsLayover) {
                View.VISIBLE
            } else {
                View.GONE
            }
        val filterTravelBuddy =
            sheetView.findViewById<AutoCompleteTextView>(R.id.filter_travel_buddy)

        filterTravelType.setAdapter(labelAdapter())
        filterAirline.setAdapter(distinctValuesAdapter { it.airline?.uppercase() })
        filterAirport.setAdapter(airportAdapter())
        filterAircraftType.setAdapter(distinctValuesAdapter { it.aircraftType })
        filterRegistration.setAdapter(distinctValuesAdapter { it.registration })
        filterClassType.setAdapter(classAdapter())
        filterLayover.setAdapter(layoverAdapter())
        // Die Vorschlaege kommen aus den Reisebuddies der Eintraege, nicht aus
        // dem Freitextfeld: Ein Eintrag traegt mehrere Namen, die Liste zeigt
        // jeden davon einzeln.
        filterTravelBuddy.setAdapter(buddyAdapter())

        listOf(
            filterTravelType, filterAirline, filterAirport,
            filterAircraftType, filterRegistration, filterClassType,
            filterLayover, filterTravelBuddy
        ).forEach { highlightFilterValue(it) }

        filterTravelType.setText(activeFilters.travelType, false)
        filterAirline.setText(activeFilters.airline, false)
        filterAirport.setText(activeFilters.airport, false)
        filterAircraftType.setText(activeFilters.aircraftType, false)
        filterRegistration.setText(activeFilters.registration, false)
        filterClassType.setText(activeFilters.classType, false)
        filterLayover.setText(activeFilters.layover, false)
        filterTravelBuddy.setText(activeFilters.travelBuddy, false)

        val dialog = BottomSheetDialog(requireContext())
        dialog.setContentView(sheetView)

        sheetView.findViewById<View>(R.id.btn_filter_clear).apply {
            visibility = if (activeFilters.isActive()) View.VISIBLE else View.GONE
            setOnClickListener {
                activeFilters = EntryFilter()
                updateFilterIcon()
                renderEntries()
                dialog.dismiss()
            }
        }
        sheetView.findViewById<View>(R.id.btn_filter_apply).setOnClickListener {
            activeFilters = EntryFilter(
                travelType = filterTravelType.text?.toString()?.trim().orEmpty(),
                airline = filterAirline.text?.toString()?.trim().orEmpty(),
                airport = filterAirport.text?.toString()?.trim().orEmpty(),
                aircraftType = filterAircraftType.text?.toString()?.trim().orEmpty(),
                registration = filterRegistration.text?.toString()?.trim().orEmpty(),
                classType = filterClassType.text?.toString()?.trim().orEmpty(),
                layover = if (Settings.getRole(requireContext()).showsLayover) {
                    filterLayover.text?.toString()?.trim().orEmpty()
                } else {
                    ""
                },
                travelBuddy = filterTravelBuddy.text?.toString()?.trim().orEmpty(),
            )
            updateFilterIcon()
            renderEntries()
            dialog.dismiss()
        }

        dialog.show()
    }

    /**
     * Die waehlbaren Reisearten richten sich nach der Rolle: Die Besatzung
     * filtert ueber alle, der Fluggast nur ueber privat und dienstlich.
     */
    private fun labelAdapter(): ArrayAdapter<String> {
        val labels = if (Settings.getRole(requireContext()).isCrew) {
            listOf(
                R.string.flight_type_private,
                R.string.flight_type_on_duty,
                R.string.flight_type_deadhead,
                R.string.flight_type_ferry,
                R.string.flight_type_ground_transfer,
                R.string.flight_type_duty_travel,
            )
        } else {
            listOf(
                R.string.flight_type_private,
                R.string.flight_type_duty_travel,
            )
        }
        return ArrayAdapter(
            requireContext(),
            android.R.layout.simple_dropdown_item_1line,
            labels.map { getString(it) }
        )
    }

        private fun layoverAdapter(): ArrayAdapter<String> =
        ArrayAdapter(
            requireContext(),
            android.R.layout.simple_dropdown_item_1line,
            listOf(
                getString(R.string.world_map_filter_layover_yes),
                getString(R.string.world_map_filter_layover_no),
            )
        )

    private fun classAdapter(): ArrayAdapter<String> =
        ArrayAdapter(
            requireContext(),
            android.R.layout.simple_dropdown_item_1line,
            listOf(
                getString(R.string.class_economy),
                getString(R.string.class_premium_economy),
                getString(R.string.class_business),
                getString(R.string.class_first),
                getString(R.string.class_jump),
            )
        )

    private fun distinctValuesAdapter(
        selector: (LogbookEntry) -> String?
    ): ArrayAdapter<String> {
        val values = allEntries
            .mapNotNull(selector)
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
        return ArrayAdapter(
            requireContext(), android.R.layout.simple_dropdown_item_1line, values
        )
    }

    /** Die Reisebuddies der Eintraege als Vorschlaege, jeder Name einmal. */
    private fun buddyAdapter(): ArrayAdapter<String> {
        val values = allEntries
            .flatMap { TravelBuddyStats.parse(it.travelBuddy) }
            .distinctBy { it.lowercase() }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
        return ArrayAdapter(
            requireContext(),
            android.R.layout.simple_dropdown_item_1line,
            values
        )
    }

    private fun airportAdapter(): ArrayAdapter<String> {
        val values = allEntries
            .flatMap { listOf(it.fromAirport, it.toAirport) }
            .filter { it.isNotBlank() }
            .map { it.uppercase() }
            .distinct()
            .sorted()
        return ArrayAdapter(
            requireContext(), android.R.layout.simple_dropdown_item_1line, values
        )
    }

    /**
     * Paints the text of a filter field in the accent colour while it holds a
     * value the user entered, so active criteria stand out from empty fields.
     */
    private fun highlightFilterValue(field: AutoCompleteTextView) {
        val accent = MaterialColors.getColor(
            field, com.google.android.material.R.attr.colorPrimary
        )
        val normal = field.currentTextColor
        fun refresh() {
            val active = field.text?.toString()?.trim().orEmpty().isNotBlank()
            field.setTextColor(if (active) accent else normal)
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = refresh()
        })
        refresh()
    }

    /**
     * Der Filter ist wie die Lupe und der Zurückpfeil ein flacher,
     * transparenter Icon-Button. Einen aktiven Filter erkennt man an der
     * Akzentfarbe des Symbols.
     */
    private fun updateFilterIcon() {
        val accent = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorPrimary
        )
        val onSurfaceVariant = MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant
        )
        binding.tileEntryFilter.setIconTint(
            ColorStateList.valueOf(
                if (activeFilters.isActive()) accent else onSurfaceVariant
            )
        )
    }

    /** Tippt auf eine Eintragskachel: Bordkarte des Eintrags öffnen. */
    private fun openBoardingPass(entry: LogbookEntry) {
        val id = entry.id ?: return
        findNavController().navigate(
            R.id.action_entries_to_boarding_pass,
            androidx.core.os.bundleOf("entryId" to id)
        )
    }

    private fun openEdit(entry: LogbookEntry) {
        adapter.dismissOpenRow()
        scrollToEntryId = entry.id
        val args = Bundle().apply { putLong("entryId", entry.id ?: -1L) }
        findNavController().navigate(R.id.action_entries_to_add_entry, args)
    }

    private fun confirmDelete(entry: LogbookEntry) {
        adapter.dismissOpenRow()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.delete_entry_title)
            .setMessage(R.string.delete_entry_message)
            .setPositiveButton(R.string.delete_entry_confirm) { _, _ ->
                deleteWithUndo(entry)
            }
            .setNegativeButton(R.string.discard_cancel, null)
            .show()
    }

    private fun deleteWithUndo(entry: LogbookEntry) {
        val id = entry.id ?: return
        LogbookRepository.deleteEntry(id)
        allEntries.removeAll { it.id == id }
        renderEntries()
        Snackbar.make(binding.root, R.string.entry_deleted, Snackbar.LENGTH_LONG)
            .setAction(R.string.undo) {
                val restored = entry.copy(id = null)
                LogbookRepository.addEntry(restored)
                allEntries += restored
                allEntries.sortByDescending { it.date }
                renderEntries()
            }
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        searchHandler.removeCallbacksAndMessages(null)
        searchRunnable = null
        loadGeneration++
        _binding = null
    }
}