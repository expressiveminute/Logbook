package com.highfly.logbook

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Die Freitextsuche der Seite „Einträge“: kombinierte Felder und UND-Verknüpfung
 * aller Wörter der Anfrage (siehe [EntrySearch]).
 */
class EntrySearchTest {

    private val entry = LogbookEntry(
        id = 1,
        date = LocalDate.of(2026, 12, 12),
        flightType = "Privat",
        classType = "Economy",
        seat = "24D",
        fromAirport = "MUC",
        toAirport = "BOS",
        airline = "LH",
        flightNumber = "424",
        aircraftType = "A320",
        registration = "D-AIXC",
        comment = "Heiß wars",
        travelBuddy = "Max",
    )

    @Test
    fun leereAnfrageTrifftAlles() {
        assertTrue(EntrySearch.matches(entry, ""))
        assertTrue(EntrySearch.matches(entry, "   "))
    }

    @Test
    fun einzelnesFeldTrifft() {
        assertTrue(EntrySearch.matches(entry, "bos"))
        assertTrue(EntrySearch.matches(entry, "A320"))
        assertTrue(EntrySearch.matches(entry, "heiß"))
    }

    @Test
    fun reisebuddyIstSuchbar() {
        assertTrue(EntrySearch.matches(entry, "Max"))
        assertFalse(EntrySearch.matches(entry, "Moritz"))
    }

    @Test
    fun alleWoerterMuessenVorkommen_mehrereFelderKombiniert() {
        // Das Beispiel aus der Aufgabe: Muster + Buddy + Jahr + Zielflughafen.
        assertTrue(EntrySearch.matches(entry, "A320 Max 2026 BOS"))
        // Ein Wort, das nirgends steht, verwirft den Treffer.
        assertFalse(EntrySearch.matches(entry, "A320 Max 2026 JFK"))
        assertFalse(EntrySearch.matches(entry, "B738 Max"))
    }

    @Test
    fun kombinierteSchreibweisenOhneLeerzeichen() {
        assertTrue(EntrySearch.matches(entry, "LH424"))
        assertTrue(EntrySearch.matches(entry, "MUC-BOS"))
        assertFalse(EntrySearch.matches(entry, "LH425"))
    }

    @Test
    fun datumInBeidenFormaten() {
        assertTrue(EntrySearch.matches(entry, "12.12.2026"))
        assertTrue(EntrySearch.matches(entry, "2026-12-12"))
        assertTrue(EntrySearch.matches(entry, "2026"))
        assertFalse(EntrySearch.matches(entry, "13.12.2026"))
    }

    @Test
    fun grossKleinschreibungEgal() {
        assertTrue(EntrySearch.matches(entry, "a320 max"))
        assertTrue(EntrySearch.matches(entry, "muc"))
    }

    @Test
    fun sitzplatzRegistrierungFunktionLand() {
        assertTrue(EntrySearch.matches(entry, "24D"))
        assertTrue(EntrySearch.matches(entry, "D-AIXC"))
        val crew = entry.copy(
            flightType = "On Duty",
            function = "Purser",
            fromCountry = "DE",
            toCountry = "US",
        )
        assertTrue(EntrySearch.matches(crew, "Purser"))
        assertTrue(EntrySearch.matches(crew, "US"))
    }
}
