package com.highfly.logbook

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.highfly.logbook.databinding.ItemEntryBinding
import com.highfly.logbook.databinding.ItemEntryMonthBinding
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/**
 * RecyclerView adapter for the entries list. View holders are recycled, so the
 * swipe-reveal state is tracked per entry id and restored/reset in onBind to
 * avoid stale translations on recycled rows.
 *
 * The list is grouped by month: every month gets one header row with month and
 * year, all cards of that month follow underneath it. Geplante Flüge mit einem
 * Datum in der Zukunft stehen ganz oben unter einer "Upcoming"-Überschrift,
 * ihre Kacheln sind dabei sichtbar ausgegraut und kompakter: Die unterste
 * Zeile (Flugzeugtyp, Registrierung, Reiseklasse) und ein vorhandener Kommentar
 * bleiben weg, damit sie sich von den geflogenen Einträgen unterscheiden. Beginnt zwischen zwei Kacheln ein
 * neuer Tag, wächst der Abstand dazwischen, damit die Flüge desselben Tages
 * deutlicher beieinander liegen.
 */
class EntryListAdapter(
    private val context: Context,
    private val onClickEdit: (LogbookEntry) -> Unit,
    private val onClickDelete: (LogbookEntry) -> Unit,
    private val onClickEntry: (LogbookEntry) -> Unit = {},
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    var entries: List<LogbookEntry> = emptyList()
    var schemeColors: List<Int> = emptyList()

    /**
     * Erfolge, die ein Eintrag ausgelöst hat: Entry-ID -> Liste der
     * erreichten Erfolge (voller [Achievements.Reached] samt Label, damit
     * [Achievements.Reached.title] z. B. "10. Flug mit LH" auflösen kann -
     * [Achievements.Definition.title] allein stürzt dabei ab). In der Zeile
     * erscheint rechts neben der Reiseart eine schief gedrehte Medaille mit
     * dem Icon des ersten Erfolgs.
     */
    var achievementMedals: Map<Long, List<Achievements.Reached>> = emptyMap()

    private var rows: List<EntryRow> = emptyList()

    private val touchSlop by lazy { ViewConfiguration.get(context).scaledTouchSlop.toFloat() }
    private val revealWidth by lazy {
        (56 * context.resources.displayMetrics.density).toFloat()
    }
    private val isDarkMode: Boolean
        get() = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private val darkLogoFilter by lazy {
        ColorMatrixColorFilter(
            ColorMatrix(
                floatArrayOf(
                    1.5f, 0f, 0f, 0f, 45f,
                    0f, 1.5f, 0f, 0f, 45f,
                    0f, 0f, 1.5f, 0f, 45f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
        )
    }

    /**
     * Logos geplanter Flüge: Graustufen statt Originalfarben. Passt den Filter
     * dem dunklen Theme an, damit ein dunkles Logo dort nicht in der Kachel
     * verschwindet - derselbe Trick wie beim [darkLogoFilter], nur zusätzlich
     * entsättigt. Graustufen statt schlichter Helligkeit, weil die Logos ohne
     * ihre Farben neutraler wirken als mit einem nur verblassten Original.
     */
    private val grayLogoFilter by lazy {
        val gray = ColorMatrix().apply { setSaturation(0f) }
        if (isDarkMode) {
            gray.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1.5f, 0f, 0f, 0f, 45f,
                        0f, 1.5f, 0f, 0f, 45f,
                        0f, 0f, 1.5f, 0f, 45f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
            )
        }
        ColorMatrixColorFilter(gray)
    }
    private val openEntryId = java.util.concurrent.atomic.AtomicLong(Long.MIN_VALUE)

    private var recyclerView: RecyclerView? = null

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        this.recyclerView = recyclerView
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        this.recyclerView = null
    }

    fun submit(list: List<LogbookEntry>) {
        entries = list
        rows = EntryRows.build(list)
        notifyDataSetChanged()
    }

    /**
     * Position der ersten Zeile der geflogenen Einträge (die Monatsüberschrift
     * über der ersten Kachel, die nicht "Upcoming" ist), oder -1, wenn es
     * keine geflogenen Einträge gibt. Die Seite startet beim ersten Öffnen
     * dort, damit die geplanten Flüge oben in der Liste erst sichtbar werden,
     * wenn man selbst hochscrollt.
     */
    fun firstPastRowPosition(): Int = EntryRows.firstPastPosition(rows)

    /** Position der Kachel mit dieser Id, oder -1 wenn nicht in der Liste. */
    fun positionOfEntry(entryId: Long?): Int {
        if (entryId == null) return -1
        return rows.indexOfFirst { it is EntryRow.Item && it.entry.id == entryId }
    }

    /**
     * Nächste Zeile nach [position], die eine Kachel ist. Überschriften werden
     * übersprungen, damit z. B. das Ausrichten der Listenunterkante an einer
     * Kartengrenze nicht an einer Monatsüberschrift hängen bleibt.
     */
    fun nextItemPositionAfter(position: Int): Int {
        for (index in position + 1 until rows.size) {
            if (rows[index] is EntryRow.Item) return index
        }
        return -1
    }

    private val currentlyOpenId: Long?
        get() = openEntryId.get().takeIf { it != Long.MIN_VALUE }

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is EntryRow.MonthHeader, is EntryRow.UpcomingHeader -> TYPE_MONTH
        is EntryRow.Item -> TYPE_ENTRY
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_MONTH) {
            MonthViewHolder(ItemEntryMonthBinding.inflate(inflater, parent, false))
        } else {
            ViewHolder(ItemEntryBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is EntryRow.MonthHeader -> (holder as MonthViewHolder).bind(row.month)
            is EntryRow.UpcomingHeader -> (holder as MonthViewHolder).bindUpcoming()
            is EntryRow.Item -> (holder as ViewHolder).bind(row.entry, row.upcoming, row.dayStart)
        }
    }

    override fun getItemCount(): Int = rows.size

    /**
     * Zeigt eine Gruppenüberschrift: rechtsbündig über der ersten Kachel der
     * Gruppe. Bei den geflogenen Einträgen ist das der Monat mit Jahr, über den
     * geplanten Flügen steht stattdessen "Upcoming".
     */
    inner class MonthViewHolder(
        private val binding: ItemEntryMonthBinding
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(month: YearMonth) {
            // Monat und Jahr oben rechts in der Akzentfarbe des aktiven Schemas.
            binding.tvEntryMonth.setTextColor(AirlineSchemes.accentColor(context))
            binding.tvEntryMonth.text = context.getString(
                R.string.entries_month,
                month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()),
                month.year,
            )
        }

        fun bindUpcoming() {
            binding.tvEntryMonth.setText(R.string.entries_upcoming)
            // Gleiche Signalfarbe wie das "i" neben der Dashboard-Filterzeile.
            binding.tvEntryMonth.setTextColor(ContextCompat.getColor(context, R.color.upcoming_blue))
        }
    }

    private fun holderForId(id: Long): ViewHolder? {
        val rv = recyclerView ?: return null
        for (i in 0 until rv.childCount) {
            val vh = rv.getChildViewHolder(rv.getChildAt(i)) as? ViewHolder ?: continue
            if (vh.entry?.id == id) return vh
        }
        return null
    }

    private fun setOpen(id: Long?) {
        val prev = currentlyOpenId
        if (prev == id) return
        openEntryId.set(id ?: Long.MIN_VALUE)
        if (prev != null) holderForId(prev)?.closeCard()
    }

    private fun closeOpenRow() {
        setOpen(null)
    }

    fun dismissOpenRow() = closeOpenRow()

    inner class ViewHolder(val binding: ItemEntryBinding) : RecyclerView.ViewHolder(binding.root) {

        var entry: LogbookEntry? = null

        init {
            val card = binding.itemCard
            var dragStartX = 0f
            var baseTranslation = 0f
            var dragging = false

            card.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartX = event.x
                        baseTranslation = card.translationX
                        dragging = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.x - dragStartX
                        if (!dragging && kotlin.math.abs(dx) > touchSlop) {
                            dragging = true
                            card.requestDisallowInterceptTouchEvent(true)
                        }
                        if (dragging) {
                            card.translationX =
                                (baseTranslation + dx).coerceIn(-revealWidth, revealWidth)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (dragging) {
                            val target = when {
                                card.translationX > revealWidth / 2f -> revealWidth
                                card.translationX < -revealWidth / 2f -> -revealWidth
                                else -> 0f
                            }
                            if (target != 0f) {
                                setOpen(entry?.id)
                                card.animate().translationX(target).setDuration(180).start()
                            } else {
                                card.animate().translationX(0f).setDuration(180).start()
                                if (currentlyOpenId == entry?.id) setOpen(null)
                            }
                        } else {
                            // Kurzer Tap auf die Kachel (kein Wischen): Die
                            // Bordkarte des Eintrags oeffnen.
                            closeOpenRow()
                            entry?.let(onClickEntry)
                        }
                        card.requestDisallowInterceptTouchEvent(false)
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        card.animate().translationX(0f).setDuration(180).start()
                        if (currentlyOpenId == entry?.id) setOpen(null)
                        card.requestDisallowInterceptTouchEvent(false)
                        true
                    }
                    else -> true
                }
            }

            binding.btnEditEntry.setOnClickListener {
                entry?.let(onClickEdit)
            }
            binding.btnDeleteEntry.setOnClickListener {
                entry?.let(onClickDelete)
            }
        }

        fun closeCard() {
            if (binding.itemCard.translationX != 0f) {
                binding.itemCard.animate().translationX(0f).setDuration(180).start()
            }
        }

        fun bind(newEntry: LogbookEntry, upcoming: Boolean, dayStart: Boolean) {
            entry = newEntry
            populate(this, newEntry, upcoming)
            val isOpen = currentlyOpenId == newEntry.id
            binding.itemCard.translationX = if (isOpen) revealWidth else 0f
            // Erste Kachel eines neuen Tages: mehr Abstand zur Kachel darüber,
            // damit die Flüge desselben Tages deutlicher beieinander liegen.
            // Geplante Flüge ("Upcoming") stehen dagegen direkt untereinander,
            // ohne Tagesabstand - sie sind kompakter und dichter gruppiert.
            // Beim Recycling wird der Rand hier immer neu gesetzt.
            val params = binding.root.layoutParams as? ViewGroup.MarginLayoutParams
            if (params != null) {
                val gapDp = if (!upcoming && dayStart) DAY_GAP_DP else ITEM_GAP_DP
                params.topMargin = (gapDp * context.resources.displayMetrics.density).toInt()
                binding.root.layoutParams = params
            }
        }
    }

    private fun populate(holder: ViewHolder, newEntry: LogbookEntry, upcoming: Boolean) {
        val item = holder.binding
        val entry = newEntry

        // Geplante Flüge (Datum in der Zukunft) stehen ausgegraut: Logo und all
        // ihre Zeilen in einem gedämpften Grauton, damit die Gruppe "Upcoming"
        // sich auf den ersten Blick von den geflogenen Einträgen abhebt. Die
        // Graustufe löst das Theme auf, damit sie in beiden Themes (hell und
        // dunkel) gleich gut ablesbar ist.
        val grayTone = MaterialColors.getColor(
            item.itemRoute, com.google.android.material.R.attr.colorOnSurfaceVariant
        )

        val flightNo = listOfNotNull(
            entry.airline?.takeIf { it.isNotBlank() },
            entry.flightNumber?.takeIf { it.isNotBlank() },
        ).joinToString(" ")
        item.itemFlightNo.text = flightNo
        item.itemFlightNo.setTextColor(
            if (upcoming) grayTone else MaterialColors.getColor(
                item.itemFlightNo, com.google.android.material.R.attr.colorOnSurface
            )
        )

        val airlineCode = entry.airline?.takeIf { it.isNotBlank() }
        val livery = airlineCode?.let { AirlineCatalog.loadLogo(context, it) }
        if (livery != null) {
            item.ivAirlineLivery.setImageBitmap(livery)
            item.ivAirlineLivery.colorFilter = if (upcoming) {
                grayLogoFilter
            } else if (isDarkMode) {
                darkLogoFilter
            } else {
                null
            }
            item.ivAirlineLivery.visibility = View.VISIBLE
        } else {
            item.ivAirlineLivery.setImageBitmap(null)
            item.ivAirlineLivery.visibility = View.GONE
        }

        item.itemDate.text = EntryListAdapter.dateFormatter.format(entry.date)
        item.itemDate.setTextColor(if (upcoming) grayTone else MaterialColors.getColor(
            item.itemDate, com.google.android.material.R.attr.colorOnSurface
        ))

        // Der Pfeil steht mit je einem Leerzeichen links und rechts im Text;
        // der Span umfasst sie, damit beide Abstände gleich bleiben.
        val route = SpannableStringBuilder()
        route.append(entry.fromAirport)
        val arrowStart = route.length
        route.append(" $ROUTE_ARROW ")
        route.setSpan(
            VerticalCenterSpan(" $ROUTE_ARROW "),
            arrowStart,
            arrowStart + ROUTE_ARROW.length + 2,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        route.append(entry.toAirport)
        item.itemRoute.text = route
        // Flugroute oben mittig in Weiss.
        item.itemRoute.setTextColor(if (upcoming) grayTone else Color.WHITE)

        val meta = listOfNotNull(
            entry.aircraftType?.takeIf { it.isNotBlank() },
            entry.registration?.takeIf { it.isNotBlank() },
        )
        item.itemTypeMeta.text = meta.joinToString(" · ")
        item.itemTypeMeta.setTextColor(if (upcoming) grayTone else MaterialColors.getColor(
            item.itemTypeMeta, com.google.android.material.R.attr.colorOnSurfaceVariant
        ))
        // Geplante Flüge werden kompakter: Die unterste Zeile (Flugzeugtyp,
        // Registrierung, Reiseklasse) und der Kommentar bleiben weg, damit
        // die Kachel kleiner wirkt und die Gruppe "Upcoming" dichter steht.
        item.itemTypeMeta.visibility = if (upcoming) View.GONE else View.VISIBLE

        item.itemFlightType.text = entry.flightType.orEmpty()
        // Reiseart als Kästchen in der Farbe der Reiseart mit weisser
        // Schrift (wie auf der Bordkarte, nur mit leicht abgerundeten
        // Ecken); geplante Flüge und unbekannte Arten bleiben schlicht.
        val typeColorRes = BoardingPassLogic.typeColorRes(entry.flightType)
        if (!upcoming && typeColorRes != null) {
            val typeColor = ContextCompat.getColor(context, typeColorRes)
            val chipBg = android.graphics.drawable.GradientDrawable().apply {
                setColor(typeColor)
                cornerRadius = 6f * context.resources.displayMetrics.density
            }
            item.itemFlightType.background = chipBg
            item.itemFlightType.setTextColor(Color.WHITE)
        } else {
            item.itemFlightType.background = null
            item.itemFlightType.setTextColor(
                if (upcoming) grayTone else MaterialColors.getColor(
                    item.itemFlightType, com.google.android.material.R.attr.colorOnSurfaceVariant
                )
            )
        }

        // Achievement-Medaille rechts neben der Reiseart, wenn der Flug einen
        // Erfolg ausgelöst hat: der Pokal der Achievements-Kachel (fixes Icon),
        // die Titel aller ausgelösten Erfolge stehen in der Description.
        // Der Pokal steht in der Akzentfarbe des aktiven Schemas
        // ([AirlineSchemes.accentColor], bei LH das typische Gold #FF996800 -
        // derselbe Ton wie die Monatsüberschriften), nicht im blasseren
        // Theme-Primär des Dark Mode.
        val medals = entry.id?.let { achievementMedals[it] }
        if (medals.isNullOrEmpty()) {
            item.ivAchievementMedal.visibility = View.GONE
        } else {
            item.ivAchievementMedal.visibility = View.VISIBLE
            item.ivAchievementMedal.imageTintList = ColorStateList.valueOf(
                AirlineSchemes.accentColor(context)
            )
            item.ivAchievementMedal.contentDescription = context.getString(
                R.string.entry_achievement_medal_desc,
                medals.joinToString(", ") { it.title(context) }
            )
        }

        // Die Layover-Uhr erscheint nur, wenn fuer den Flug eine Dauer
        // eingetragen ist. Sie steht links neben dem Reisebuddy-Symbol; ohne
        // Buddy rueckt sie an die rechte Spalte, weil sie am Buddy haengt und
        // dessen Leitlinien dann am Kachelrand liegen. Der Fluggast kennt kein
        // Layover, deshalb bleibt die Uhr bei ihm verborgen.
        val layoverHours = entry.layoverHours
        if (layoverHours == null || !Settings.getRole(context).showsLayover) {
            item.ivLayoverClock.visibility = View.GONE
        } else {
            item.ivLayoverClock.visibility = View.VISIBLE
            item.ivLayoverClock.contentDescription =
                context.getString(R.string.entry_layover_hours_desc, layoverHours)
        }

        // Das Reisebuddy-Icon erscheint nur bei einem Eintrag mit hinterlegtem
        // Buddy. Der Name steht in der Description, damit Talkback ihn vorliest.
        val buddy = entry.travelBuddy?.takeIf { it.isNotBlank() }
        if (buddy == null) {
            item.ivTravelBuddy.visibility = View.GONE
        } else {
            item.ivTravelBuddy.visibility = View.VISIBLE
            item.ivTravelBuddy.contentDescription =
                context.getString(R.string.entry_travel_buddy_desc, buddy)
        }

        item.itemClass.text = entry.classType.orEmpty()
        val classIndex = classColorIndex(entry.classType)
        item.itemClass.setTextColor(
            when {
                upcoming -> grayTone
                classIndex != null && classIndex < schemeColors.size ->
                    ContextCompat.getColor(context, schemeColors[classIndex])
                else -> MaterialColors.getColor(
                    item.itemClass, com.google.android.material.R.attr.colorOnSurfaceVariant
                )
            }
        )
        item.itemClass.visibility = if (upcoming) View.GONE else View.VISIBLE

        // Geplante Flüge blenden den Kommentar ebenfalls aus, damit die
        // kompakten Kacheln nicht unnötig hoch werden.
        val comment = entry.comment?.takeIf { it.isNotBlank() }
        if (comment == null || upcoming) {
            item.itemComment.visibility = View.GONE
        } else {
            item.itemComment.visibility = View.VISIBLE
            item.itemComment.text = comment
            item.itemComment.setTextColor(if (upcoming) grayTone else MaterialColors.getColor(
                item.itemComment, com.google.android.material.R.attr.colorOnSurfaceVariant
            ))
        }
    }

    private fun classColorIndex(classType: String?): Int? {
        val resIds = listOf(
            R.string.class_economy,
            R.string.class_premium_economy,
            R.string.class_business,
            R.string.class_first,
            R.string.class_jump,
        )
        val text = classType ?: return null
        val index = resIds.indexOfFirst { context.getString(it) == text }
        return if (index == -1) null else index
    }

    companion object {
        private const val TYPE_MONTH = 0
        private const val TYPE_ENTRY = 1

        /** Abstand zwischen zwei Kacheln desselben Tages. */
        private const val ITEM_GAP_DP = 8f

        /** Abstand vor der ersten Kachel eines neuen Tages. */
        private const val DAY_GAP_DP = 32f

        /** Pfeil zwischen Abflug und Ankunft, siehe [VerticalCenterSpan]. */
        private const val ROUTE_ARROW = "→"

        val dateFormatter: java.time.format.DateTimeFormatter =
            java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")
    }
}