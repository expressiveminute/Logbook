package com.highfly.logbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class DiscoveryRoutesTest {

    private fun entry(
        date: LocalDate,
        id: Long? = null,
        from: String = "MUC",
        to: String = "DEN",
        aircraftType: String? = null,
        registration: String? = null,
        airline: String? = null,
        layover: Boolean = false
    ) = LogbookEntry(
        id = id,
        date = date,
        fromAirport = from,
        toAirport = to,
        aircraftType = aircraftType,
        registration = registration,
        airline = airline,
        layover = layover
    )

    @Test
    fun firstFlown_keepsEarliestFlightPerRoute() {
        val entries = listOf(
            entry(LocalDate.of(2026, 3, 12)),
            entry(LocalDate.of(2025, 7, 2), from = "FRA", to = "JFK"),
            entry(LocalDate.of(2026, 8, 1))
        )
        val discoveries = DiscoveryRoutes.firstFlown(entries)
        assertEquals(2, discoveries.size)
        assertEquals(
            RouteDiscovery("FRA", "JFK", LocalDate.of(2025, 7, 2)),
            discoveries.first { it.from == "FRA" }
        )
        assertEquals(
            RouteDiscovery("MUC", "DEN", LocalDate.of(2026, 3, 12)),
            discoveries.first { it.from == "MUC" }
        )
    }

    @Test
    fun firstFlown_routeIsDirectional() {
        val entries = listOf(
            entry(LocalDate.of(2026, 1, 5), from = "MUC", to = "DEN"),
            entry(LocalDate.of(2026, 2, 5), from = "DEN", to = "MUC")
        )
        assertEquals(2, DiscoveryRoutes.firstFlown(entries).size)
    }

    @Test
    fun firstFlown_ignoresBlankAirportsAndNormalizesCodes() {
        val entries = listOf(
            entry(LocalDate.of(2026, 1, 5), from = " ", to = "DEN"),
            entry(LocalDate.of(2026, 1, 6), from = "MUC", to = ""),
            entry(LocalDate.of(2026, 1, 7), from = " muc ", to = "den"),
            entry(LocalDate.of(2026, 2, 7), from = "MUC", to = "DEN")
        )
        val discoveries = DiscoveryRoutes.firstFlown(entries)
        assertEquals(1, discoveries.size)
        assertEquals(RouteDiscovery("MUC", "DEN", LocalDate.of(2026, 1, 7)), discoveries.first())
    }

    @Test
    fun firstFlown_sameDay_usesFirstCreatedEntry() {
        val entries = listOf(
            entry(LocalDate.of(2026, 4, 4), id = 7, from = "FRA", to = "JFK"),
            entry(LocalDate.of(2026, 4, 4), id = 2, from = "MUC", to = "DEN")
        )
        val discovery = DiscoveryRoutes.firstFlown(entries).first { it.to == "DEN" }
        assertEquals(RouteDiscovery("MUC", "DEN", LocalDate.of(2026, 4, 4), entryId = 2), discovery)
        assertEquals(2L, discovery.entryId)
    }

    @Test
    fun firstFlownInYear_onlyKeepsEntriesOfThatYear() {
        val entries = listOf(
            entry(LocalDate.of(2025, 5, 5), from = "BER", to = "CGN"),
            entry(LocalDate.of(2026, 5, 5), from = "MUC", to = "DEN"),
            entry(LocalDate.of(2026, 6, 5), from = "FRA", to = "JFK")
        )
        val discoveries = DiscoveryRoutes.firstFlownInYear(entries, 2026)
        assertEquals(2, discoveries.size)
        assertTrue(discoveries.all { it.date.year == 2026 })
    }

    @Test
    fun byMonth_ordersMonthsAndEntriesDescending() {
        val entries = listOf(
            entry(LocalDate.of(2026, 1, 20), from = "A", to = "B"),
            entry(LocalDate.of(2026, 3, 2), from = "C", to = "D"),
            entry(LocalDate.of(2026, 3, 18), from = "E", to = "F"),
            entry(LocalDate.of(2026, 3, 9), from = "G", to = "H")
        )
        val months = DiscoveryRoutes.byMonth(entries, 2026)
        assertEquals(
            listOf(YearMonth.of(2026, 3), YearMonth.of(2026, 1)),
            months.map { it.month }
        )
        assertEquals(
            listOf("E", "G", "C"),
            months.first().routes.map { it.from }
        )
    }

    @Test
    fun firstFlownInYear_repeatFlightOfEarlierYearIsNoDiscovery() {
        val entries = listOf(
            entry(LocalDate.of(2026, 2, 1)),
            entry(LocalDate.of(2024, 9, 1))
        )
        assertEquals(
            RouteDiscovery("MUC", "DEN", LocalDate.of(2024, 9, 1)),
            DiscoveryRoutes.firstFlownInYear(entries, 2024).single()
        )
        assertTrue(DiscoveryRoutes.firstFlownInYear(entries, 2026).isEmpty())
    }

    @Test
    fun firstFlown_mergesRoundTripWithinThirtyDays() {
        val entries = listOf(
            entry(LocalDate.of(2026, 3, 12), from = "MUC", to = "DEN"),
            entry(LocalDate.of(2026, 3, 15), from = "DEN", to = "MUC")
        )
        val discovery = DiscoveryRoutes.firstFlown(entries).single()
        assertEquals("MUC", discovery.from)
        assertEquals("DEN", discovery.to)
        assertEquals(LocalDate.of(2026, 3, 12), discovery.date)
        assertEquals(LocalDate.of(2026, 3, 15), discovery.returnDate)
        assertTrue(discovery.isRoundTrip)
    }

    @Test
    fun firstFlown_mergesRoundTripOnDayThirty() {
        val entries = listOf(
            entry(LocalDate.of(2026, 3, 1), from = "MUC", to = "DEN"),
            entry(LocalDate.of(2026, 3, 31), from = "DEN", to = "MUC")
        )
        val discovery = DiscoveryRoutes.firstFlown(entries).single()
        assertEquals(LocalDate.of(2026, 3, 31), discovery.returnDate)
    }

    @Test
    fun firstFlown_keepsBothDirectionsWhenRoundTripIsTooLongApart() {
        val entries = listOf(
            entry(LocalDate.of(2026, 3, 1), from = "MUC", to = "DEN"),
            entry(LocalDate.of(2026, 4, 1), from = "DEN", to = "MUC")
        )
        val discoveries = DiscoveryRoutes.firstFlown(entries)
        assertEquals(2, discoveries.size)
        assertTrue(discoveries.none { it.isRoundTrip })
    }

    @Test
    fun firstFlown_sameDayRoundTripKeepsOneEntryWithLaterCreatedFlight() {
        val entries = listOf(
            entry(LocalDate.of(2026, 3, 12), id = 7, from = "MUC", to = "DEN"),
            entry(LocalDate.of(2026, 3, 12), id = 2, from = "DEN", to = "MUC")
        )
        val discovery = DiscoveryRoutes.firstFlown(entries).single()
        assertEquals("DEN", discovery.from)
        assertEquals("MUC", discovery.to)
        assertEquals(LocalDate.of(2026, 3, 12), discovery.returnDate)
    }

    @Test
    fun firstFlown_roundTripKeepsAircraftOfOutboundFlight() {
        val entries = listOf(
            entry(
                LocalDate.of(2026, 3, 12), from = "MUC", to = "DEN",
                aircraftType = "A320", registration = "D-ABXA"
            ),
            entry(
                LocalDate.of(2026, 3, 15), from = "DEN", to = "MUC",
                aircraftType = "A321", registration = "D-ABXB"
            )
        )
        val discovery = DiscoveryRoutes.firstFlown(entries).single()
        assertEquals("A320", discovery.aircraftType)
        assertEquals("D-ABXA", discovery.registration)
    }

    @Test
    fun byMonth_groupsRoundTripByOutboundMonth() {
        val entries = listOf(
            entry(LocalDate.of(2026, 3, 30), from = "MUC", to = "DEN"),
            entry(LocalDate.of(2026, 4, 2), from = "DEN", to = "MUC")
        )
        val months = DiscoveryRoutes.byMonth(entries, 2026)
        assertEquals(listOf(YearMonth.of(2026, 3)), months.map { it.month })
        assertEquals(1, months.single().routes.size)
        assertEquals(
            listOf("MUC", "DEN"),
            months.single().routes.single().let { listOf(it.from, it.to) }
        )
    }

    @Test
    fun firstFlownInYear_mergedRoundTripOnlyShowsInOutboundYear() {
        val entries = listOf(
            entry(LocalDate.of(2024, 12, 30), from = "MUC", to = "DEN"),
            entry(LocalDate.of(2025, 1, 3), from = "DEN", to = "MUC")
        )
        assertEquals(1, DiscoveryRoutes.firstFlownInYear(entries, 2024).size)
        assertTrue(DiscoveryRoutes.firstFlownInYear(entries, 2025).isEmpty())
    }

    @Test
    fun byMonth_returnsEmptyListForYearWithoutDiscoveries() {
        val entries = listOf(entry(LocalDate.of(2025, 5, 5)))
        assertTrue(DiscoveryRoutes.byMonth(entries, 2026).isEmpty())
    }

    @Test
    fun firstFlown_carriesAircraftOfEarliestFlight() {
        val entries = listOf(
            entry(
                LocalDate.of(2025, 2, 2), from = "MUC", to = "DEN",
                aircraftType = "A320", registration = "D-ABXA"
            ),
            entry(
                LocalDate.of(2026, 2, 2), from = "MUC", to = "DEN",
                aircraftType = "A321", registration = "D-ABXB"
            )
        )
        assertEquals(
            RouteDiscovery(
                "MUC", "DEN", LocalDate.of(2025, 2, 2),
                aircraftType = "A320", registration = "D-ABXA"
            ),
            DiscoveryRoutes.firstFlown(entries).single()
        )
    }

    @Test
    fun firstFlown_blankAircraftFieldsBecomeNull() {
        val entries = listOf(
            entry(
                LocalDate.of(2026, 2, 2),
                aircraftType = "  ", registration = " D-ABXB "
            )
        )
        val discovery = DiscoveryRoutes.firstFlown(entries).single()
        assertEquals(null, discovery.aircraftType)
        assertEquals("D-ABXB", discovery.registration)
    }

    @Test
    fun firstFlown_carriesAirlineOfEarliestFlight() {
        val entries = listOf(
            entry(
                LocalDate.of(2025, 1, 1), from = "MUC", to = "DEN",
                airline = " LH "
            ),
            entry(
                LocalDate.of(2026, 1, 1), from = "MUC", to = "DEN",
                airline = "AF"
            )
        )
        assertEquals("LH", DiscoveryRoutes.firstFlown(entries).single().airline)
    }

    @Test
    fun firstFlown_blankAirlineBecomesNull() {
        val entries = listOf(entry(LocalDate.of(2026, 2, 2), airline = "   "))
        assertEquals(null, DiscoveryRoutes.firstFlown(entries).single().airline)
    }

    @Test
    fun isSameDayRoundTrip_onlyWhenReturnDateEqualsOutboundDate() {
        val sameDay = RouteDiscovery(
            "MUC", "DEN", LocalDate.of(2026, 3, 12),
            returnDate = LocalDate.of(2026, 3, 12)
        )
        assertTrue(sameDay.isRoundTrip)
        assertTrue(sameDay.isSameDayRoundTrip)

        val otherDay = sameDay.copy(returnDate = LocalDate.of(2026, 3, 15))
        assertTrue(otherDay.isRoundTrip)
        assertTrue(!otherDay.isSameDayRoundTrip)

        val oneWay = RouteDiscovery("MUC", "DEN", LocalDate.of(2026, 3, 12))
        assertTrue(!oneWay.isRoundTrip)
        assertTrue(!oneWay.isSameDayRoundTrip)
    }

    @Test
    fun firstFlown_sameDayRoundTripIsMarkedAsSameDay() {
        val entries = listOf(
            entry(LocalDate.of(2026, 3, 12), id = 7, from = "MUC", to = "DEN"),
            entry(LocalDate.of(2026, 3, 12), id = 2, from = "DEN", to = "MUC")
        )
        assertTrue(DiscoveryRoutes.firstFlown(entries).single().isSameDayRoundTrip)
    }

    @Test
    fun firstLayover_keepsEarliestLayoverPerDestination() {
        val entries = listOf(
            entry(LocalDate.of(2026, 3, 12), from = "FRA", to = "DXB", layover = true),
            entry(LocalDate.of(2025, 7, 2), from = "MUC", to = "DXB", layover = true),
            // Kein Layover-Flag: zaehlt nicht als Layover-Ziel.
            entry(LocalDate.of(2024, 1, 1), from = "MUC", to = "SIN")
        )
        val discoveries = DiscoveryRoutes.firstLayover(entries)
        assertEquals(1, discoveries.size)
        assertEquals(
            RouteDiscovery("MUC", "DXB", LocalDate.of(2025, 7, 2)),
            discoveries.single()
        )
    }

    @Test
    fun firstLayover_ignoresEntriesWithoutLayoverFlagAndBlankCodes() {
        val entries = listOf(
            entry(LocalDate.of(2026, 1, 5), from = "MUC", to = "DXB"),
            entry(LocalDate.of(2026, 1, 6), from = " ", to = "SIN", layover = true),
            entry(LocalDate.of(2026, 1, 7), from = "MUC", to = " sin ", layover = true)
        )
        val discoveries = DiscoveryRoutes.firstLayover(entries)
        assertEquals(1, discoveries.size)
        assertEquals("SIN", discoveries.single().to)
    }

    @Test
    fun firstLayoverInYear_filtersByFirstDiscoveryYear() {
        val entries = listOf(
            entry(LocalDate.of(2025, 6, 1), from = "FRA", to = "DXB", layover = true),
            entry(LocalDate.of(2026, 2, 1), from = "MUC", to = "SIN", layover = true),
            entry(LocalDate.of(2026, 5, 1), from = "MUC", to = "DXB", layover = true)
        )
        // DXB wurde schon 2025 als Layover angeflogen, 2026 zählt es nicht mehr.
        val in2026 = DiscoveryRoutes.firstLayoverInYear(entries, 2026)
        assertEquals(1, in2026.size)
        assertEquals("SIN", in2026.single().to)
        // 2025 nur DXB.
        assertEquals(1, DiscoveryRoutes.firstLayoverInYear(entries, 2025).size)
        assertEquals("DXB", DiscoveryRoutes.firstLayoverInYear(entries, 2025).single().to)
    }
}
