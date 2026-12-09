package com.highfly.logbook

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import androidx.core.content.ContextCompat
import com.highfly.logbook.databinding.ItemLayoverTimelineBinding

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
