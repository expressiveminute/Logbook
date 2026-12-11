package com.highfly.logbook

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ChartDataAirportTest {

    private fun entry(
        from: String,
        to: String,
        date: LocalDate = LocalDate.of(2026, 3, 12)
    ) = LogbookEntry(
        id = null,
        date = date,
        fromAirport = from,
        toAirport = to
    )

    @Test
    fun airportBars_ANZAHL_countsDeparturesAndArrivals() {
        val entries = listOf(
            entry("FRA", "JFK"),
            entry("JFK", "FRA"),
            entry("FRA", "MUC"),
            entry("BER", "FRA")
        )
        val bars = ChartData.airportBars(entries, ChartData.AirportSort.ANZAHL)
        // FRA: 4 (zwei Abflüge + zwei Ankünfte), JFK: 2, MUC: 1, BER: 1
        assertEquals(listOf("FRA", "JFK", "BER", "MUC"), bars.map { it.label })
        assertEquals(listOf(4, 2, 1, 1), bars.map { it.count })
    }

    @Test
    fun airportBars_VERBINDUNGEN_countsDistinctDestinationsPerDepartureAirport() {
        val entries = listOf(
            entry("FRA", "JFK"),
            entry("FRA", "JFK"), // gleiches Ziel doppelt zaehlt nur einmal
            entry("FRA", "MUC"),
            entry("JFK", "FRA"),
            entry("BER", "FRA"),
            entry("BER", "MUC")
        )
        val bars = ChartData.airportBars(entries, ChartData.AirportSort.VERBINDUNGEN)
        // FRA: 2 Ziele (JFK, MUC), BER: 2 Ziele (FRA, MUC), JFK: 1, MUC: 0
        assertEquals(listOf("BER", "FRA", "JFK", "MUC"), bars.map { it.label })
        assertEquals(listOf(2, 2, 1, 0), bars.map { it.count })
    }

    @Test
    fun airportBars_VERBINDUNGEN_ignoresBlankCodes() {
        val entries = listOf(
            entry("FRA", ""),
            entry("", "JFK"),
            entry("FRA", "JFK")
        )
        val bars = ChartData.airportBars(entries, ChartData.AirportSort.VERBINDUNGEN)
        // FRA hat ein gueltiges Ziel, JFK taucht nur als Ankunft auf (0 Verbindungen).
        assertEquals(listOf("FRA", "JFK"), bars.map { it.label })
        assertEquals(listOf(1, 0), bars.map { it.count })
    }
}
