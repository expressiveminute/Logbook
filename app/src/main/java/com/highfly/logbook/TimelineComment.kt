package com.highfly.logbook

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.view.View
import androidx.core.content.ContextCompat
import com.highfly.logbook.databinding.ItemLayoverTimelineBinding

/**
 * Setzt die Flugroute einer Zeitstrahl-Zeile (item_layover_timeline) als
 * "FRA → JFK". Nur das Ziel, das nicht die Homebase ist, wird in der
 * Akzentfarbe des aktiven Schemas ([AirlineSchemes.accentColor]) gesetzt;
 * die Homebase und der Pfeil in der Mitte sind immer weiss.
 */
fun ItemLayoverTimelineBinding.bindTimelineRoute(from: String, to: String) {
    val context = tvRoute.context
    val homebase = Homebase.current?.uppercase()
    val accent = AirlineSchemes.accentColor(context)
    val text = SpannableString(
        context.getString(R.string.import_review_summary_route, from, to)
    )
    val sepStart = from.length
    val sepEnd = text.length - to.length
    text.setSpan(
        ForegroundColorSpan(if (from.uppercase() == homebase) Color.WHITE else accent),
        0, sepStart, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
    )
    text.setSpan(
        ForegroundColorSpan(Color.WHITE),
        sepStart, sepEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
    )
    text.setSpan(
        ForegroundColorSpan(if (to.uppercase() == homebase) Color.WHITE else accent),
        sepEnd, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
    )
    // Der Pfeil in der Mitte soll mittig in der Zeile stehen; im Font sitzt
    // er leicht zu tief, deshalb wird der Trenner (Pfeil samt Leerzeichen)
    // ein Stück angehoben.
    text.setSpan(
        BaselineShiftSpan(-tvRoute.textSize * ARROW_LIFT_FACTOR),
        sepStart, sepEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
    )
    tvRoute.text = text
}

/** Hebt den Pfeil in der Flugstrecken-Zeile um diesen Anteil der Schriftgröße an. */
private const val ARROW_LIFT_FACTOR = 0.12f

/**
 * Verschiebt einen Textbereich um [shiftPx] vertikal (negativ hebt an), ohne
 * die Glyphen zu skalieren - für den Pfeil "→" in der Flugstrecken-Zeile.
 */
private class BaselineShiftSpan(private val shiftPx: Float) : MetricAffectingSpan() {
    override fun updateDrawState(tp: TextPaint) {
        tp.baselineShift += shiftPx.toInt()
    }

    override fun updateMeasureState(tp: TextPaint) {
        tp.baselineShift += shiftPx.toInt()
    }
}


/**
 * Bindet den Kommentar einer Zeitstrahl-Zeile (item_layover_timeline) in der
 * rechten Gruppe (`timeline_right`) - neben Reisebuddy-Icon und -Name, die
 * der Aufrufer selbst sichtbar schaltet. Ohne Kommentar bleibt die
 * Kommentar-Spalte eingeklappt; Buddy und Kommentar stehen nebeneinander am
 * rechten Rand, der Textblock links darf bis an die Gruppe heranreichen (keine
 * Mittellinie mehr).
 */
fun ItemLayoverTimelineBinding.bindTimelineComment(comment: String?) {
    val text = comment?.takeIf { it.isNotBlank() }
    if (text == null) {
        tvComment.visibility = View.GONE
    } else {
        tvComment.visibility = View.VISIBLE
        tvComment.text = text
    }
}

/**
 * Färbt den Punkt einer Zeitstrahl-Zeile (item_layover_timeline) in der Farbe
 * der Reiseart des Eintrags ([BoardingPassLogic.typeColorRes]: On Duty z. B.
 * dunkelblau, Deadhead hellblau, Privat braun). Die Textfarbe im Punkt wechselt
 * auf den passenden Kontrast ([BoardingPassLogic.onColor]), außer [textColor]
 * ist gesetzt (Layover-Detailseite: dort steht die Dauer immer in Weiss).
 * Ohne erkannte Reiseart bleibt der Punkt in der Akzentfarbe (Standard-
 * Hintergrund des Drawables).
 */
fun ItemLayoverTimelineBinding.bindTimelineDotFlightType(
    context: Context,
    flightType: String?,
    textColor: Int? = null
) {
    val colorRes = BoardingPassLogic.typeColorRes(flightType) ?: return
    val color = ContextCompat.getColor(context, colorRes)
    timelineDot.backgroundTintList = ColorStateList.valueOf(color)
    timelineDot.setTextColor(textColor ?: BoardingPassLogic.onColor(color))
}
