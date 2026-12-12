package com.highfly.logbook

import android.content.Context
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.highfly.logbook.databinding.ItemLayoverTimelineBinding

/**
 * Aufklappbarer Zeitstrahl aus [item_layover_timeline]-Zeilen mit Kopfzeile,
 * wie auf der Flugstrecken-Detailseite: Titel mittig mit Mengentext
 * (z. B. "12 weitere Flüge"), daneben links und rechts je ein Aufklapp-Pfeil.
 * Antippen der Kopfzeile klappt die Liste auf und zu und dreht beide Pfeile
 * mit. Die Liste startet beim ersten Aufbau zugeklappt; der Aufklapp-Zustand
 * bleibt über Neuladen erhalten (z. B. nach der Rückkehr von der Bordkarte).
 * Die Zeilen werden trotzdem sofort gebaut, damit das Aufklappen nicht auf
 * den Aufbau warten muss.
 *
 * Genutzt von allen Seiten mit Flugliste (Flugstrecke, Reisebuddy, Layover,
 * Flugzeug/Hangar, Airline), damit die Liste überall gleich aussieht und
 * gleich bedienbar ist.
 */
class TimelineListController(
    private val header: View,
    private val title: TextView,
    private val toggleStart: ImageView,
    private val toggleEnd: ImageView,
    private val root: ViewGroup,
    private val line: View,
    private val list: LinearLayout
) {
    /** Ob die Liste gerade aufgeklappt ist. */
    var expanded = false
        private set

    /**
     * Macht die Kopfzeile zum Aufklapp-Schalter: Druckeffekt (Ripple) als
     * Vordergrund, etwas Polsterung und eine Beschriftung für TalkBack.
     */
    fun setupToggle(context: Context) {
        header.isClickable = true
        header.isFocusable = true
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        header.foreground = ContextCompat.getDrawable(context, ripple.resourceId)
        val pad = (8 * context.resources.displayMetrics.density).toInt()
        header.setPadding(0, pad, 0, pad)
        header.contentDescription = context.getString(R.string.flight_route_list_toggle_desc)
        header.setOnClickListener { toggle() }
    }

    /** Klappt die Liste auf oder zu und dreht beide Pfeilsymbole mit. */
    fun toggle() {
        expanded = !expanded
        root.visibility = if (expanded) View.VISIBLE else View.GONE
        val rotation = if (expanded) 180f else 0f
        toggleStart.rotation = rotation
        toggleEnd.rotation = rotation
    }

    /** Blendet Kopfzeile und Liste komplett aus (keine Einträge). */
    fun hide() {
        header.visibility = View.GONE
        root.visibility = View.GONE
    }

    /**
     * Baut die Liste mit [entries] auf (der jüngste oben, wie überall auf den
     * Detailseiten) und setzt die Kopfzeile: Titel als Mengentext über
     * [pluralRes] mit [count], Pfeile sichtbar, Aufklapp-Zustand bleibt
     * erhalten. [bindRow]
     * füllt eine Zeile (Datum, Punkte, Route, Meta, Buddy, Kommentar),
     * [onEntryClick] reagiert auf den Tipp auf eine Zeile (Bordkarte öffnen).
     */
    fun show(
        context: Context,
        count: Int,
        pluralRes: Int,
        inflater: LayoutInflater,
        entries: List<LogbookEntry>,
        bindRow: (ItemLayoverTimelineBinding, LogbookEntry) -> Unit,
        onEntryClick: (LogbookEntry) -> Unit
    ) {
        if (entries.isEmpty()) {
            hide()
            return
        }
        header.visibility = View.VISIBLE
        title.visibility = View.VISIBLE
        toggleStart.visibility = View.VISIBLE
        toggleEnd.visibility = View.VISIBLE
        title.text = context.resources.getQuantityString(pluralRes, count, count)
        // Aufklapp-Zustand übernehmen, nicht zurücksetzen: Beim Neuladen der
        // Seite (z. B. Rückkehr von der Bordkarte) soll die Liste so bleiben,
        // wie der Nutzer sie hinterlassen hat.
        root.visibility = if (expanded) View.VISIBLE else View.GONE
        val rotation = if (expanded) 180f else 0f
        toggleStart.rotation = rotation
        toggleEnd.rotation = rotation
        list.removeAllViews()
        entries.forEachIndexed { index, entry ->
            val row = ItemLayoverTimelineBinding.inflate(inflater, list, false)
            row.root.setOnClickListener { onEntryClick(entry) }
            bindRow(row, entry)
            if (index == entries.lastIndex) {
                (row.root.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin = 0
            }
            list.addView(row.root)
        }
        // Die Linienhöhe kennt man erst nach dem Layout.
        root.post { alignTimelineLineToDots(line, list) }
    }

    /**
     * Wie [show], aber der neueste Eintrag ([entries] absteigend sortiert, der
     * jüngste vorn) steht als eigene Zeile über der Liste in [lastContainer]
     * und der älteste als eigene Zeile darunter in [firstContainer] - wie auf
     * der Flugstrecken-Detailseite. Bei nur einem Eintrag steht er nur oben,
     * die untere Zeile bleibt weg. Die aufklappbare Liste enthält die übrigen
     * Einträge; sind es keine, bleibt ihre Kopfzeile weg.
     */
    fun showWithExtremes(
        context: Context,
        pluralRes: Int,
        inflater: LayoutInflater,
        entries: List<LogbookEntry>,
        lastContainer: ViewGroup,
        firstContainer: ViewGroup,
        bindRow: (ItemLayoverTimelineBinding, LogbookEntry) -> Unit,
        onEntryClick: (LogbookEntry) -> Unit
    ) {
        if (entries.isEmpty()) {
            hide()
            lastContainer.renderExtremeTimelineRow(inflater, null, bindRow, onEntryClick)
            firstContainer.renderExtremeTimelineRow(inflater, null, bindRow, onEntryClick)
            return
        }
        val last = entries.first()
        val first = if (entries.size > 1) entries.last() else null
        val middle = if (entries.size > 2) entries.subList(1, entries.size - 1) else emptyList()
        lastContainer.renderExtremeTimelineRow(inflater, last, bindRow, onEntryClick)
        firstContainer.renderExtremeTimelineRow(inflater, first, bindRow, onEntryClick)
        show(context, middle.size, pluralRes, inflater, middle, bindRow, onEntryClick)
    }
}

/**
 * Einzelne Zeitstrahl-Zeile (neuester bzw. ältester Flug) außerhalb der
 * aufklappbaren Liste in [container] rendern; [entry] null räumt den
 * Container und blendet ihn aus. Die Zeile ist wie die Listen-Zeilen
 * antippbar ([onEntryClick], z. B. Bordkarte öffnen).
 */
fun ViewGroup.renderExtremeTimelineRow(
    inflater: LayoutInflater,
    entry: LogbookEntry?,
    bindRow: (ItemLayoverTimelineBinding, LogbookEntry) -> Unit,
    onEntryClick: (LogbookEntry) -> Unit
) {
    removeAllViews()
    if (entry == null) {
        visibility = View.GONE
        return
    }
    visibility = View.VISIBLE
    val row = ItemLayoverTimelineBinding.inflate(inflater, this, false)
    row.root.setOnClickListener { onEntryClick(entry) }
    bindRow(row, entry)
    (row.root.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin = 0
    addView(row.root)
}

/**
 * Die senkrechte Linie des Zeitstrahls verbindet nur die Punkte: Sie beginnt
 * auf halber Höhe der obersten Zeile und endet auf halber Höhe der untersten
 * und ist mittig auf den vorderen Punkt der ersten Zeile gesetzt (die Kreise
 * sind so gross wie die Textzeilen, ihr Mittelpunkt wandert). Von selbst
 * spannte sie sich über die ganze Liste und stünde an beiden Enden ein Stück
 * ins Leere. Die Zeilenhöhen kennt man erst nach dem Layout.
 */
fun alignTimelineLineToDots(line: View, list: LinearLayout) {
    val first = list.getChildAt(0) ?: return
    val last = list.getChildAt(list.childCount - 1)
    val start = first.height / 2
    val end = list.height - last.height / 2
    val params = line.layoutParams as? ViewGroup.MarginLayoutParams ?: return
    val dots = (first as? ViewGroup)?.getChildAt(0) as? ViewGroup
    val frontDot = dots?.getChildAt(dots.childCount - 1)
    val frontLp = frontDot?.layoutParams
    val dotsLp = dots?.layoutParams as? ViewGroup.MarginLayoutParams
    if (frontLp != null && dotsLp != null) {
        val lineWidth = params.width.coerceAtLeast(1)
        params.marginStart = dotsLp.marginStart + frontLp.width / 2 - lineWidth / 2
    }
    params.height = (end - start).coerceAtLeast(0)
    params.topMargin = start
    line.layoutParams = params
}
