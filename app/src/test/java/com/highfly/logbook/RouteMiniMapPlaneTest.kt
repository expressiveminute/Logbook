package com.highfly.logbook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Das Flugzeugsymbol auf der Strecke: mittig platziert und in Fahrtrichtung
 * gedreht. Die Drehung selbst wird getestet, das Platzieren braucht eine
 * Projektion und damit Android.
 */
class RouteMiniMapPlaneTest {

    @Test
    fun flugzeugDrehtSichInFahrtrichtung() {
        // Das Symbol zeigt nach oben, nach Osten muss es also um 90 Grad
        // gedreht werden, nach Sueden um 180.
        assertEquals(90f, RouteMiniMapView.planeRotation(1f, 0f), 0.01f)
        assertEquals(180f, RouteMiniMapView.planeRotation(0f, 1f), 0.01f)
        // Nach Westen muss es auf der anderen Seite liegen, nicht bei 270.
        assertEquals(-90f, RouteMiniMapView.planeRotation(-1f, 0f), 0.01f)
        // Nach Norden bleibt es unverdreht.
        assertEquals(0f, RouteMiniMapView.planeRotation(0f, -1f), 0.01f)
    }

    @Test
    fun flugzeugDrehtSichInDiagonalenRichtungen() {
        // Nordost: Diagonale zwischen oben und rechts.
        assertEquals(45f, RouteMiniMapView.planeRotation(1f, -1f), 0.01f)
        // Suedost
        assertEquals(135f, RouteMiniMapView.planeRotation(1f, 1f), 0.01f)
        // Suedwest
        assertEquals(-135f, RouteMiniMapView.planeRotation(-1f, 1f), 0.01f)
    }

    @Test
    fun richtungOhneLageBleibtUngedreht() {
        // Eine Strecke ohne Ausdehnung hat keine Tangente. Dann darf die
        // Drehung nicht aus einem NaN oder 0/0 werden.
        val wert = RouteMiniMapView.planeRotation(0f, 0f)
        assertTrue(wert.isFinite())
        assertEquals(0f, wert, 0f)
    }

    @Test
    fun mitteLiegtAufDerStrecke() {
        // 49 Stuetzstellen aus ARC_POINTS + 1, die Mitte ist Punkt 24.
        assertEquals(24, RouteMiniMapView.mitte(49))
        // Und immer ein gueltiger Index, egal wie viele Stuetzstellen es gibt.
        for (anzahl in 3..200) {
            val mitte = RouteMiniMapView.mitte(anzahl)
            assertTrue("Anzahl $anzahl", mitte in 1 until anzahl)
        }
    }

    @Test
    fun roundTripSymboleLiegenLinksUndRechtsDerMitte() {
        val (hin, zurueck) = RouteMiniMapView.roundTripPlaneFractions()
        // Je eines links und rechts der Streckenmitte, nie an den Enden.
        assertTrue(hin < 0.5f)
        assertTrue(zurueck > 0.5f)
        assertTrue(hin > 0f)
        assertTrue(zurueck < 1f)
        // Symmetrisch um die Mitte und in der richtigen Reihenfolge.
        assertEquals(0.5f, (hin + zurueck) / 2f, 0.0001f)
        assertTrue(hin < zurueck)
    }

    @Test
    fun rueckflugLinieLiegtWeiterUnten() {
        // Die zweite Linie liegt um einen festen Anteil der Kartenhoehe
        // unterhalb der Hinflug-Linie (Bildschirm-y nach unten).
        assertEquals(
            240f * RouteMiniMapView.RETURN_ROUTE_OFFSET_FRACTION,
            RouteMiniMapView.returnRouteOffsetPx(240f),
            0.001f
        )
        assertTrue(RouteMiniMapView.returnRouteOffsetPx(240f) > 0f)
        assertEquals(0f, RouteMiniMapView.returnRouteOffsetPx(0f), 0.001f)
    }

    @Test
    fun rueckflugLinieEndetInBeidenBadges() {
        val max = RouteMiniMapView.returnRouteOffsetPx(240f)
        // An beiden Enden (Abflug und Ziel) ist der Versatz 0: Die Linie
        // muendet in die Dreilettercode-Badges.
        assertEquals(0f, RouteMiniMapView.returnRouteOffsetAt(max, 0f), 0.001f)
        assertEquals(0f, RouteMiniMapView.returnRouteOffsetAt(max, 1f), 0.001f)
        // In der Mitte maximal, dazwischen monoton steigend und symmetrisch.
        assertEquals(max, RouteMiniMapView.returnRouteOffsetAt(max, 0.5f), 0.001f)
        assertEquals(
            RouteMiniMapView.returnRouteOffsetAt(max, 0.25f),
            RouteMiniMapView.returnRouteOffsetAt(max, 0.75f),
            0.001f
        )
        assertTrue(RouteMiniMapView.returnRouteOffsetAt(max, 0.25f) > 0f)
        assertTrue(RouteMiniMapView.returnRouteOffsetAt(max, 0.25f) < max)
        // Ausserhalb der Strecke geklemmt: nie negativ, nie groesser als max.
        assertEquals(0f, RouteMiniMapView.returnRouteOffsetAt(max, -1f), 0.001f)
        assertEquals(0f, RouteMiniMapView.returnRouteOffsetAt(max, 2f), 0.001f)
    }

    @Test
    fun hinUndRueckflugSindSymmetrisch() {
        // Der Hinflug bekommt das negative Profil (nach oben versetzt), der
        // Rueckflug das positive (nach unten): gleiche Staerke, gleiche
        // Laenge, beide enden in den Badges.
        val max = RouteMiniMapView.returnRouteOffsetPx(240f)
        assertEquals(-max, RouteMiniMapView.returnRouteOffsetAt(-max, 0.5f), 0.001f)
        for (f in listOf(0f, 0.1f, 0.25f, 0.5f, 0.75f, 0.9f, 1f)) {
            assertEquals(
                -RouteMiniMapView.returnRouteOffsetAt(-max, f),
                RouteMiniMapView.returnRouteOffsetAt(max, f),
                0.001f
            )
        }
    }

    @Test
    fun fortschrittZeigtImmerAufGueltigenStuetzpunkt() {
        // Am Anfang der erste, am Ende der letzte Punkt, dazwischen linear.
        assertEquals(0, RouteMiniMapView.progressIndex(49, 0f))
        assertEquals(48, RouteMiniMapView.progressIndex(49, 1f))
        assertEquals(24, RouteMiniMapView.progressIndex(49, 0.5f))
        // Rundungsfehler und Werte ausserhalb 0..1 duerfen nicht aus der
        // Strecke laufen.
        assertEquals(0, RouteMiniMapView.progressIndex(49, -3f))
        assertEquals(48, RouteMiniMapView.progressIndex(49, 4f))
        // Zu kurze Strecken liefern weiterhin einen gueltigen Index.
        assertEquals(0, RouteMiniMapView.progressIndex(0, 0.5f))
        assertEquals(0, RouteMiniMapView.progressIndex(1, 0.5f))
    }
}
