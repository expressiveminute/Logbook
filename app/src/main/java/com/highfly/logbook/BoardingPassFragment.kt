package com.highfly.logbook

import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnNextLayout
import androidx.navigation.fragment.findNavController
import com.google.android.material.color.MaterialColors
import com.highfly.logbook.databinding.FragmentBoardingPassBinding

/**
 * Bordkarte zu einem Eintrag: Tippt man auf die Kachel eines Flugeintrags
 * (Seite „Einträge“), öffnet sich diese Seite - ohne Kopfleiste, sie fängt
 * gleich oben an (Statusleiste als Padding). Aufbau siehe
 * `fragment_boarding_pass.xml`: Logo + Flugnummer oben, rechts die
 * Reiseart-Kachel auf mittiger Höhe der Flugnummer (rechts bündig); darunter
 * das Datum (bündig zur Flugnummer, gleiche Schriftgröße fett) mit der
 * Funktionskachel auf seiner mittigen Höhe - beide Kacheln klein (16 sp,
 * 32 dp hoch), deutlich kleiner als Flugnummer und Datum; darunter, wenn
 * vorhanden, die Erfolge, die der Flug ausgelöst hat (Pokal-Symbol + Titel);
 * dann links ein quadratischer QR-Code, dessen rechter weißer Rand in der
 * Bildschirmmitte
 * sitzt, rechts daneben oben die Reiseklasse in der Klassenfarbe mit dem
 * Sitzplatz in einer eigenen Kachel dahinter, darunter
 * die Strecke in einer Reihe groß und fett, dann die Reisebuddies
 * untereinander (je Name eine Zeile); danach
 * die animierte Streckenkarte, darunter alles in fetter Schrift: Layover,
 * Distanz/Flugzeit, Flugzeug/Registrierung, und der Kommentar in
 * Handschrift. Nicht vorhandene Angaben bleiben weg.
 *
 * Hintergrund der Karte ist die Primärfarbe des aktiven Airline-Schemas -
 * außer bei Lufthansa, dort die Akzentfarbe (Gold) mit bewusst weißer Schrift.
 * Bei den klassischen Akzentfarben ohne Airline-Schema fällt die Karte auf
 * `colorPrimaryContainer` mit `colorOnPrimaryContainer`-Text zurück.
 *
 * Links über der Streckenkarte sitzt ein quadratischer QR-Code
 * ([QrPayload]) in halber Bildschirmbreite: er enthält alle Daten der
 * Karte außer den Reisebuddies (Datenschutz), inklusive Kommentar.
 * Scannt ein anderer Nutzer den Code in der App, landet der Flug
 * vorbefüllt auf der Seite „Neuer Flug“.
 *
 * Oben über dem Rahmen der Karte liegen zwei Knöpfe: links ein Pfeil zurück
 * ([btn_back_pass]), rechts ein Stift ([btn_edit_pass]). Beide werden beim
 * Öffnen eingeblendet und nach [HINT_MS] wieder ausgeblendet (Alpha 0 - bleiben
 * aber klickbar). Ein Tipp auf den Pfeil navigiert zurück, ein Tipp auf den
 * Stift öffnet den Eintrag zum Bearbeiten („Neuer Flug" mit entryId).
 */
class BoardingPassFragment : LogbookFragment() {

    private var _binding: FragmentBoardingPassBinding? = null
    private val binding get() = _binding!!

    /** Runnables, die die Hinweis-Knöpfe (Zurück, Stift) wieder ausblenden. */
    private var backHintRunnable: Runnable? = null
    private var editHintRunnable: Runnable? = null

    private companion object {
        /** Auflösungsquadrat des QR-Bitmaps (das Layout skaliert es herunter). */
        const val QR_PX = 1024

        /** Schriftgrößen-Grenzen der Strecke neben dem QR-Code, in sp. */
        const val ROUTE_MAX_SP = 14f
        const val ROUTE_MIN_SP = 7f

        /** So lange bleiben die Hinweis-Knöpfe nach dem Öffnen eingeblendet. */
        const val HINT_MS = 2000L

        /** Dauer des Ein-/Ausblendens der Hinweis-Knöpfe. */
        const val HINT_FADE_MS = 400L
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentBoardingPassBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.boardingPassScroll.addBottomNavPadding()

        // Kein Header: oben Platz für die Statusleiste einräumen (gepostet wie
        // addBottomNavPadding, damit der Layout-Request ankommt). Die Knöpfe
        // oben (Zurück links, Stift rechts) werden mit ihrer Mitte auf den
        // oberen Rand der Karte gesetzt (Kartenrand = Statusleiste + 8 dp
        // Karten-Margin), damit sie über dem Rand liegen und nicht hinter der
        // Karte verschwinden.
        binding.boardingPassScroll.doOnNextLayout {
            binding.boardingPassScroll.post {
                val top = ViewCompat.getRootWindowInsets(binding.root)
                    ?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
                binding.boardingPassScroll.setPadding(
                    binding.boardingPassScroll.paddingLeft, top,
                    binding.boardingPassScroll.paddingRight, binding.boardingPassScroll.paddingBottom
                )
                val cardTop = top + (8 * resources.displayMetrics.density).toInt()
                listOf(binding.btnBackPass, binding.btnEditPass).forEach { btn ->
                    (btn.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                        it.topMargin = cardTop - btn.layoutParams.height / 2
                        btn.layoutParams = it
                    }
                }
            }
        }

        // QR-Code quadratisch anzeigen; der rechte Rand des weißen Rahmens
        // soll in der Mitte des Bildschirms sitzen. Die Karte hängt zentriert
        // (16 dp Rand + 20 dp Polster je Seite), deshalb: halbe Inhaltsbreite
        // ab linker Inhaltskante landet die rechte Kante bei screenWidth/2.
        // Der weiße Rand sitzt als Quiet Zone mittig im quadratischen Bitmap.
        val insetPx = ((16 + 20) * resources.displayMetrics.density).toInt()
        val qrSize = (resources.displayMetrics.widthPixels - 2 * insetPx) / 2
        binding.qrFrame.layoutParams = binding.qrFrame.layoutParams.apply {
            width = qrSize
            height = qrSize
        }

        val entryId = requireArguments().getLong("entryId", -1L)
        val entry = if (entryId >= 0) LogbookRepository.getEntry(entryId) else null
        if (entry == null) {
            findNavController().navigateUp()
            return
        }
        bind(entry)
        backHintRunnable = setupHintButton(binding.btnBackPass) {
            findNavController().navigateUp()
        }
        editHintRunnable = setupHintButton(binding.btnEditPass) {
            findNavController().navigate(
                R.id.action_boarding_pass_to_add_entry,
                bundleOf("entryId" to entryId)
            )
        }

        // Streckenbeschriftung nach dem ersten Layout dynamisch so groß wie
        // möglich in die Zeile unter der Flugnummer einpassen (je nach
        // Bildschirmbreite).
        binding.tvRoute.doOnNextLayout {
            binding.tvRoute.post { fitRouteTextSize() }
        }
    }

    /**
     * Setzt die Schriftgröße von „FROM - TO“ so, dass der Text in einer
     * Zeile in die Zeile unter der Flugnummer passt: Maßstab linear
     * aus der gemessenen Breite bei Maximalgröße, gedeckelt auf
     * [ROUTE_MAX_SP]..[ROUTE_MIN_SP].
     */
    /**
     * Zeigt unter dem Datum die Erfolge an, die dieser Flug ausgelöst hat:
     * links das Pokal-Symbol, dahinter die Titel (bei mehreren durch Komma
     * getrennt). Die Auswertung läuft wie auf der Achievements- und
     * Eintragsseite über das ganze Logbuch ([Achievements.evaluate]) auf einem
     * Hintergrund-Thread, weil die Länderdaten geladen werden. Ohne Erfolg
     * bleibt die Zeile weg.
     */
    private fun bindAchievements(entry: LogbookEntry, textColor: Int) {
        val appContext = requireContext().applicationContext
        val entryId = entry.id ?: run {
            binding.rowAchievements.visibility = View.GONE
            return
        }
        val root = binding.root
        Thread {
            val titles = Achievements.evaluate(appContext).reached
                .filter { it.entry.id == entryId }
                .map { it.title(appContext) }
            root.post {
                if (_binding == null) return@post
                if (titles.isEmpty()) {
                    binding.rowAchievements.visibility = View.GONE
                    binding.rowAchievements.setOnClickListener(null)
                } else {
                    val joined = titles.joinToString(", ")
                    binding.ivAchievementIcon.setColorFilter(textColor)
                    binding.tvAchievements.text = joined
                    binding.tvAchievements.setTextColor(textColor)
                    binding.rowAchievements.contentDescription = getString(
                        R.string.boarding_pass_achievement_desc, joined
                    ) + " · " + getString(R.string.boarding_pass_achievements_desc)
                    // Antippen: zur Achievements-Seite springen.
                    binding.rowAchievements.setOnClickListener {
                        findNavController().navigate(R.id.action_boarding_pass_to_achievements)
                    }
                    binding.rowAchievements.visibility = View.VISIBLE
                }
            }
        }.start()
    }

    private fun fitRouteTextSize() {
        val route = binding.tvRoute
        if (route.visibility != View.VISIBLE || route.width <= 0) return
        val text = route.text?.toString().orEmpty()
        if (text.isEmpty()) return
        val density = resources.displayMetrics.scaledDensity
        val maxPx = ROUTE_MAX_SP * density
        val minPx = ROUTE_MIN_SP * density
        val paint = route.paint
        paint.textSize = maxPx
        val needed = paint.measureText(text)
        if (needed <= 0f) return
        val size = (maxPx * route.width / needed).coerceIn(minPx, maxPx)
        route.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }

    override fun onDestroyView() {
        backHintRunnable?.let { binding.btnBackPass.removeCallbacks(it) }
        editHintRunnable?.let { binding.btnEditPass.removeCallbacks(it) }
        binding.btnBackPass.animate().cancel()
        binding.btnEditPass.animate().cancel()
        binding.routeMap.cancelRouteAnimation()
        binding.layoverClock.stop()
        super.onDestroyView()
        _binding = null
    }

    /**
     * Hinweis-Knopf über dem oberen Rand der Karte (Zurück links, Stift
     * rechts): wird beim Öffnen eingeblendet und nach [HINT_MS] wieder
     * ausgeblendet. Ausgeblendet heißt nur Alpha 0 - der Knopf bleibt
     * klickbar. Gibt das Runnable zurück, das das Ausblenden plant.
     */
    private fun setupHintButton(button: ImageButton, onClick: () -> Unit): Runnable {
        button.setOnClickListener { onClick() }
        val animate = animationsEnabled()
        button.alpha = 0f
        if (animate) {
            button.animate().alpha(1f).setDuration(HINT_FADE_MS).start()
        } else {
            button.alpha = 1f
        }
        val hintRunnable = Runnable {
            if (animate) {
                button.animate().alpha(0f).setDuration(HINT_FADE_MS).start()
            } else {
                button.alpha = 0f
            }
        }
        button.postDelayed(hintRunnable, HINT_MS)
        return hintRunnable
    }

    /** Ob Systemanimationen laufen dürfen (Einstellung „Animationsdauer“). */
    private fun animationsEnabled(): Boolean =
        android.provider.Settings.Global.getFloat(
            requireContext().contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) != 0f

    private fun bind(entry: LogbookEntry) {
        val context = requireContext()

        // Hintergrund und Textfarbe der Bordkarte.
        val scheme = AirlineSchemes.byKey(Settings.getAccentColor(context))
        val backgroundColor: Int
        val textColor: Int
        if (scheme != null) {
            backgroundColor = when {
                // Ausnahme LH: die Bordkarte bleibt Gold (#FFAD00), auch wenn
                // die Akzentfarbe des Schemas #FF996800 ist.
                scheme.key == BoardingPassLogic.LH_KEY ->
                    ContextCompat.getColor(context, R.color.airline_lh_boarding_gold)
                BoardingPassLogic.backgroundKind(scheme.key) == "accent" ->
                    ContextCompat.getColor(context, scheme.accentRes)
                else ->
                    ContextCompat.getColor(context, scheme.tileBackgroundRes)
            }
            // Bei LH steht die Schrift bewusst weiß auf dem Gold.
            textColor = BoardingPassLogic.textColorFor(scheme?.key, backgroundColor)
        } else {
            backgroundColor = MaterialColors.getColor(
                binding.passCard,
                com.google.android.material.R.attr.colorPrimaryContainer
            )
            textColor = MaterialColors.getColor(
                binding.passCard,
                com.google.android.material.R.attr.colorOnPrimaryContainer
            )
        }
        binding.passCard.setCardBackgroundColor(backgroundColor)
        val secondaryText = Color.argb(0xB3, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
        listOf(
            binding.tvFlightNo, binding.tvDate, binding.tvRoute,
            binding.tvLayoverText, binding.tvDistance, binding.tvFlightTime,
            binding.tvAircraft, binding.tvRegistration, binding.tvComment
        ).forEach { it.setTextColor(textColor) }
        binding.tvLayoverText.setTextColor(secondaryText)

        // Logo + Flugnummer: IATA-Code auflösen, damit "DLH" als "LH" steht.
        val rawAirline = entry.airline?.trim().orEmpty()
        val resolved = rawAirline.takeIf { it.isNotEmpty() }?.let { AirlineCatalog.resolve(context, it) }
        val iata = resolved?.code ?: rawAirline.ifEmpty { null }
        val logo = iata?.let { AirlineCatalog.loadLogo(context, it) }
        if (logo != null) {
            binding.ivAirlineLogo.setImageBitmap(logo)
            binding.ivAirlineLogo.visibility = View.VISIBLE
            binding.logoCircle.visibility = View.VISIBLE
        } else {
            binding.ivAirlineLogo.visibility = View.GONE
            binding.logoCircle.visibility = View.GONE
        }
        val flightNo = listOfNotNull(iata, entry.flightNumber?.trim()?.takeIf { it.isNotEmpty() })
            .joinToString(" ")
        if (flightNo.isNotEmpty()) {
            binding.tvFlightNo.text = flightNo
            binding.tvFlightNo.visibility = View.VISIBLE
        } else {
            binding.tvFlightNo.visibility = View.GONE
        }

        // Reiseklasse als eigene Kachel in der Klassenfarbe.
        val letter = BoardingPassLogic.classLetter(entry.classType)
        val classIndex = BoardingPassLogic.classColorIndex(entry.classType)
        val classColors = ClassColorSchemes.colorsFor(Settings.getClassScheme(context))
        val classColor = classIndex?.let {
            ContextCompat.getColor(context, classColors[it.coerceIn(classColors.indices)])
        }
        if (letter != null && classColor != null) {
            binding.tvClassChip.text = letter
            binding.tvClassChip.setBackgroundColor(classColor)
            binding.tvClassChip.contentDescription = getString(
                R.string.boarding_pass_class_desc, entry.classType.orEmpty()
            )
            binding.tvClassChip.visibility = View.VISIBLE
        } else {
            binding.tvClassChip.visibility = View.GONE
        }

        // Datum, bündig zur Flugnummer (linke Kante wie tv_flight_no).
        binding.tvDate.text = EntryListAdapter.dateFormatter.format(entry.date)

        // Reiseart-Kachel oben rechts, Funktions-Kachel darunter.
        val typeColorRes = BoardingPassLogic.typeColorRes(entry.flightType)
        val typeColor = typeColorRes?.let { ContextCompat.getColor(context, it) }
        if (typeColor != null && !entry.flightType.isNullOrBlank()) {
            binding.tvTypeChip.text = entry.flightType
            binding.tvTypeChip.setBackgroundColor(typeColor)
            binding.tvTypeChip.visibility = View.VISIBLE
        } else {
            binding.tvTypeChip.visibility = View.GONE
        }
        val extraText = BoardingPassLogic.extraChipText(entry.flightType, entry.function)
        if (extraText != null && typeColor != null) {
            binding.tvExtraChip.text = extraText
            binding.tvExtraChip.setBackgroundColor(typeColor)
            binding.tvExtraChip.visibility = View.VISIBLE
        } else {
            binding.tvExtraChip.visibility = View.GONE
        }

        // Sitzplatz als eigene Kachel hinter der Reiseklasse - in der
        // Klassenfarbe, ohne Reiseklasse in der Farbe der Reiseart, sonst
        // in der Sekundärfarbe.
        val seat = entry.seat?.trim()?.takeIf { it.isNotEmpty() }
        if (seat != null) {
            binding.tvSeatChip.text = seat
            binding.tvSeatChip.contentDescription = getString(R.string.boarding_pass_seat_desc, seat)
            val seatBg = classColor ?: typeColor
            if (seatBg != null) {
                binding.tvSeatChip.setBackgroundColor(seatBg)
                binding.tvSeatChip.setTextColor(Color.WHITE)
            } else {
                binding.tvSeatChip.setBackgroundColor(
                    MaterialColors.getColor(
                        binding.passCard,
                        com.google.android.material.R.attr.colorSecondaryContainer
                    )
                )
                binding.tvSeatChip.setTextColor(
                    MaterialColors.getColor(
                        binding.passCard,
                        com.google.android.material.R.attr.colorOnSecondaryContainer
                    )
                )
            }
            binding.tvSeatChip.visibility = View.VISIBLE
        } else {
            binding.tvSeatChip.visibility = View.GONE
        }

        // Strecke rechts neben dem QR-Code, groß und fett.
        val routeCodes = listOf(entry.fromAirport.trim(), entry.toAirport.trim())
            .filter { it.isNotEmpty() }
        if (routeCodes.size == 2) {
            binding.tvRoute.text = routeCodes.joinToString(" - ")
            binding.tvRoute.visibility = View.VISIBLE
        } else {
            binding.tvRoute.visibility = View.GONE
        }

        // Reisebuddies darunter, untereinander - je Name eine eigene Zeile
        // (Freitext, Komma/Semikolon/Zeilenumbruch trennen, siehe
        // TravelBuddyStats.parse).
        val buddies = TravelBuddyStats.parse(entry.travelBuddy)
        if (buddies.isNotEmpty()) {
            binding.llBuddies.removeAllViews()
            buddies.forEach { name ->
                binding.llBuddies.addView(TextView(context).apply {
                    text = name
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    setTextColor(textColor)
                })
            }
            binding.llBuddies.contentDescription = getString(
                R.string.entry_travel_buddy_desc, buddies.joinToString(", ")
            )
            binding.llBuddies.visibility = View.VISIBLE
        } else {
            binding.llBuddies.visibility = View.GONE
        }

        // QR-Code zum Teilen des Flugs: alle Daten der Bordkarte außer den
        // Reisebuddies (Datenschutz), inklusive Kommentar. Wird als Bitmap
        // gerendert und sitzt im weißen Quadrat links neben Reiseklasse
        // und Strecke.
        val qrBitmap = QrCode.qrBitmap(QrPayload.encode(entry), QR_PX)
        if (qrBitmap != null) {
            binding.ivQrCode.setImageBitmap(qrBitmap)
            binding.rowQr.visibility = View.VISIBLE
        } else {
            binding.rowQr.visibility = View.GONE
        }

        // Streckenkarte: Flieger zeichnet die Linie, Zielcode erscheint erst
        // kurz vor der Ankunft.
        binding.routeMap.contentDescription = getString(
            R.string.boarding_pass_map_desc, entry.fromAirport, entry.toAirport
        )
        val from = AirportData.location(context, entry.fromAirport)
        val to = AirportData.location(context, entry.toAirport)
        if (from != null && to != null) {
            binding.routeMap.revealDestinationOnArrival = true
            binding.routeMap.setRoute(from, to, entry.fromAirport, entry.toAirport)
            binding.routeMap.playRouteAnimation()
        } else {
            binding.routeMap.visibility = View.GONE
        }

        // Layover: animierte Uhr + Satz, nur mit eingetragener Dauer.
        val layoverHours = entry.layoverHours
        if (entry.layover && layoverHours != null) {
            binding.rowLayover.visibility = View.VISIBLE
            binding.tvLayoverText.text = resources.getQuantityString(
                R.plurals.boarding_pass_layover_hours, layoverHours, layoverHours
            )
            binding.layoverClock.setColors(secondaryText, textColor)
            binding.layoverClock.playOnce()
        } else {
            binding.rowLayover.visibility = View.GONE
        }

        // Distanz und Flugzeit.
        val distanceKm = entry.distanceKm
        if (distanceKm != null) {
            binding.tvDistance.text = DashboardStats.kmText(context, distanceKm)
            binding.tvDistance.visibility = View.VISIBLE
        } else {
            binding.tvDistance.visibility = View.GONE
        }
        val flightMinutes = entry.flightMinutes
        if (flightMinutes != null) {
            binding.tvFlightTime.text = BoardingPassLogic.flightTimeText(flightMinutes)
            binding.tvFlightTime.visibility = View.VISIBLE
        } else {
            binding.tvFlightTime.visibility = View.GONE
        }

        // Flugzeugmuster und Registrierung. Beide sind antippen: der Typ
        // öffnet die Hangar-Seite des Typs, die Registrierung die Hangar-
        // Seite der Registrierung.
        val aircraft = entry.aircraftType?.trim()?.takeIf { it.isNotEmpty() }
        if (aircraft != null) {
            binding.tvAircraft.text = aircraft
            binding.tvAircraft.visibility = View.VISIBLE
            binding.tvAircraft.setOnClickListener {
                findNavController().navigate(
                    R.id.action_boarding_pass_to_aircraft_flights,
                    bundleOf(
                        AircraftFlightsFragment.ARG_MODE to AircraftFlightsFragment.MODE_TYPE,
                        AircraftFlightsFragment.ARG_VALUE to aircraft
                    )
                )
            }
        } else {
            binding.tvAircraft.visibility = View.GONE
            binding.tvAircraft.setOnClickListener(null)
        }
        val registration = entry.registration?.trim()?.takeIf { it.isNotEmpty() }
        if (registration != null) {
            binding.tvRegistration.text = registration
            binding.tvRegistration.visibility = View.VISIBLE
            // Tipp auf die Registrierung: direkt zur Hangar-Seite dieser
            // Registrierung springen.
            binding.tvRegistration.setOnClickListener {
                findNavController().navigate(
                    R.id.action_boarding_pass_to_aircraft_flights,
                    bundleOf(
                        AircraftFlightsFragment.ARG_MODE to AircraftFlightsFragment.MODE_REG,
                        AircraftFlightsFragment.ARG_VALUE to registration
                    )
                )
            }
        } else {
            binding.tvRegistration.visibility = View.GONE
            binding.tvRegistration.setOnClickListener(null)
        }

        // Erfolge, die dieser Flug ausgelöst hat, unter dem Datum anzeigen.
        bindAchievements(entry, textColor)

        // Kommentar in Handschrift (Patrick Hand, OFL).
        val comment = entry.comment?.trim()?.takeIf { it.isNotEmpty() }
        if (comment != null) {
            binding.tvComment.text = comment
            binding.tvComment.visibility = View.VISIBLE
        } else {
            binding.tvComment.visibility = View.GONE
        }
    }
}
