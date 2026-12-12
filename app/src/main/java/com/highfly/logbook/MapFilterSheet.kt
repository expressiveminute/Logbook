package com.highfly.logbook

import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import androidx.fragment.app.Fragment
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors
import com.google.android.material.textfield.MaterialAutoCompleteTextView

/**
 * Gemeinsamer Filter-Dialog der Kartenansichten (Weltkarte, Weltkugel): bläst
 * `sheet_map_filter.xml` auf und liefert den gewählten [MapFilter] an [onApply].
 * Genutzt von [com.highfly.logbook.worldglobe.WorldGlobeFragment];
 * [WorldMapFragment] hat seine historisch gewachsene eigene Variante und
 * bleibt unangetastet.
 */
object MapFilterSheet {

    fun show(
        fragment: Fragment,
        current: MapFilter,
        entries: List<LogbookEntry>,
        onApply: (MapFilter) -> Unit
    ) {
        val context = fragment.requireContext()
        val sheetView = fragment.layoutInflater.inflate(R.layout.sheet_map_filter, null)
        val filterTravelType = sheetView.findViewById<MaterialAutoCompleteTextView>(R.id.filter_travel_type)
        val filterClass = sheetView.findViewById<MaterialAutoCompleteTextView>(R.id.filter_class)
        val filterAircraftType = sheetView.findViewById<MaterialAutoCompleteTextView>(R.id.filter_aircraft_type)
        val filterAirline = sheetView.findViewById<MaterialAutoCompleteTextView>(R.id.filter_airline)
        val filterLayover = sheetView.findViewById<MaterialAutoCompleteTextView>(R.id.filter_layover)
        val filterTravelBuddy = sheetView.findViewById<MaterialAutoCompleteTextView>(R.id.filter_travel_buddy)
        val filterCityLanguage = sheetView.findViewById<MaterialAutoCompleteTextView>(R.id.filter_city_language)

        val role = Settings.getRole(context)
        sheetView.findViewById<View>(R.id.filter_layover_field).visibility =
            if (role.showsLayover) View.VISIBLE else View.GONE

        fun labelAdapter(vararg labels: String): ArrayAdapter<String> =
            ArrayAdapter(context, android.R.layout.simple_dropdown_item_1line, labels.toList())

        fun stringSuggestionsAdapter(value: (LogbookEntry) -> String?): ArrayAdapter<String> {
            val values = entries
                .mapNotNull(value)
                .filter { it.isNotBlank() }
                .distinct()
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
            return ArrayAdapter(context, android.R.layout.simple_dropdown_item_1line, values)
        }

        fun buddyAdapter(): ArrayAdapter<String> {
            val values = entries
                .flatMap { TravelBuddyStats.parse(it.travelBuddy) }
                .distinctBy { it.lowercase() }
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
            return ArrayAdapter(context, android.R.layout.simple_dropdown_item_1line, values)
        }

        fun highlightFilterValue(
            field: MaterialAutoCompleteTextView,
            activeWhen: (String) -> Boolean = { it.isNotBlank() }
        ) {
            val accent = MaterialColors.getColor(field, com.google.android.material.R.attr.colorPrimary)
            val normal = field.currentTextColor
            fun refresh() {
                val text = field.text?.toString()?.trim().orEmpty()
                field.setTextColor(if (activeWhen(text)) accent else normal)
            }
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) = refresh()
            })
            refresh()
        }

        filterTravelType.setAdapter(
            if (role.isCrew) {
                labelAdapter(
                    fragment.getString(R.string.flight_type_private),
                    fragment.getString(R.string.flight_type_on_duty),
                    fragment.getString(R.string.flight_type_deadhead),
                    fragment.getString(R.string.flight_type_ferry),
                    fragment.getString(R.string.flight_type_ground_transfer),
                    fragment.getString(R.string.flight_type_duty_travel)
                )
            } else {
                labelAdapter(
                    fragment.getString(R.string.flight_type_private),
                    fragment.getString(R.string.flight_type_duty_travel)
                )
            }
        )
        filterClass.setAdapter(
            labelAdapter(
                fragment.getString(R.string.class_economy),
                fragment.getString(R.string.class_premium_economy),
                fragment.getString(R.string.class_business),
                fragment.getString(R.string.class_first),
                fragment.getString(R.string.class_jump)
            )
        )
        filterAircraftType.setAdapter(stringSuggestionsAdapter { it.aircraftType })
        filterAirline.setAdapter(stringSuggestionsAdapter { it.airline })
        filterLayover.setAdapter(
            labelAdapter(
                fragment.getString(R.string.world_map_filter_layover_yes),
                fragment.getString(R.string.world_map_filter_layover_no)
            )
        )
        filterCityLanguage.setAdapter(
            labelAdapter(
                fragment.getString(R.string.world_map_city_language_native),
                fragment.getString(R.string.world_map_city_language_en),
                fragment.getString(R.string.world_map_city_language_de)
            )
        )
        filterTravelBuddy.setAdapter(buddyAdapter())

        highlightFilterValue(filterTravelType)
        highlightFilterValue(filterClass)
        highlightFilterValue(filterAircraftType)
        highlightFilterValue(filterAirline)
        highlightFilterValue(filterLayover)
        highlightFilterValue(filterTravelBuddy)
        highlightFilterValue(filterCityLanguage) {
            it != fragment.getString(R.string.world_map_city_language_native)
        }

        fun cityLanguageLabel(): String = when (Settings.getCityLabelLanguage(context)) {
            Settings.CITY_LANG_EN -> fragment.getString(R.string.world_map_city_language_en)
            Settings.CITY_LANG_DE -> fragment.getString(R.string.world_map_city_language_de)
            else -> fragment.getString(R.string.world_map_city_language_native)
        }

        filterTravelType.setText(current.flightType, false)
        filterClass.setText(current.classType, false)
        filterAircraftType.setText(current.aircraftType, false)
        filterAirline.setText(current.airline, false)
        filterLayover.setText(
            when (current.layover) {
                "yes" -> fragment.getString(R.string.world_map_filter_layover_yes)
                "no" -> fragment.getString(R.string.world_map_filter_layover_no)
                else -> ""
            },
            false
        )
        filterTravelBuddy.setText(current.travelBuddy, false)
        filterCityLanguage.setText(cityLanguageLabel(), false)

        val dialog = BottomSheetDialog(context)
        dialog.setContentView(sheetView)

        sheetView.findViewById<View>(R.id.btn_filter_apply).setOnClickListener {
            onApply(
                MapFilter(
                    flightType = filterTravelType.text?.toString()?.trim().orEmpty(),
                    classType = filterClass.text?.toString()?.trim().orEmpty(),
                    aircraftType = filterAircraftType.text?.toString()?.trim().orEmpty(),
                    airline = filterAirline.text?.toString()?.trim().orEmpty(),
                    layover = if (role.showsLayover) {
                        when (filterLayover.text?.toString()?.trim().orEmpty()) {
                            fragment.getString(R.string.world_map_filter_layover_yes) -> "yes"
                            fragment.getString(R.string.world_map_filter_layover_no) -> "no"
                            else -> ""
                        }
                    } else {
                        ""
                    },
                    travelBuddy = filterTravelBuddy.text?.toString()?.trim().orEmpty()
                )
            )
            Settings.setCityLabelLanguage(
                context,
                when (filterCityLanguage.text?.toString()?.trim().orEmpty()) {
                    fragment.getString(R.string.world_map_city_language_en) -> Settings.CITY_LANG_EN
                    fragment.getString(R.string.world_map_city_language_de) -> Settings.CITY_LANG_DE
                    else -> Settings.CITY_LANG_NATIVE
                }
            )
            dialog.dismiss()
        }

        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            val widthFraction =
                if (fragment.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT) {
                    0.9f
                } else {
                    0.5f
                }
            sheet?.layoutParams?.width = (fragment.resources.displayMetrics.widthPixels * widthFraction).toInt()
            sheet?.requestLayout()
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.show()
    }
}
