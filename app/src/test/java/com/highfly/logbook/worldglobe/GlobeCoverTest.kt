package com.highfly.logbook.worldglobe

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Tests für die Cover-Geometrie der Rubbelkarte ([GlobeGeometry.zoomForCover]
 * und [GlobeGeometry.coverUpShift]): Ist unten die halbhohe Seite offen, rutscht
 * die Kugel in die Mitte des sichtbaren Streifens und der Zoom wird kleiner
 * gerechnet, damit die angefahrene Region nicht hinter der Seite verschwindet.
 */
class GlobeCoverTest {

    @Test
    fun `zoomForCover ohne offene Seite bleibt unverändert`() {
        assertEquals(4f, GlobeGeometry.zoomForCover(4f, 1000, 800, 0), 1e-6f)
        assertEquals(1f, GlobeGeometry.zoomForCover(1f, 0, 800, 400), 1e-6f)
    }

    @Test
    fun `zoomForCover voller Streifen skaliert nicht runter`() {
        // view 1000x800, cover 400 -> hEff=400, base=min(1000,400)*0.46=184
        // stripHalf=200-min(16,100)=184, maxExtent=min(184,500)=184 >= base
        assertEquals(4f, GlobeGeometry.zoomForCover(4f, 1000, 800, 400), 1e-6f)
    }

    @Test
    fun `zoomForCover schmaler Streifen skaliert runter`() {
        // cover 700 -> hEff=100, base=46, stripHalf=50-min(16,175)=34
        // maxExtent=min(34,500)=34 < 46 -> zoom * 34/46
        assertEquals(4f * 34f / 46f, GlobeGeometry.zoomForCover(4f, 1000, 800, 700), 1e-4f)
    }

    @Test
    fun `coverUpShift ohne Seite ist null`() {
        assertEquals(0f, GlobeGeometry.coverUpShift(800f, 0), 1e-6f)
    }

    @Test
    fun `coverUpShift ist gedeckelt auf Anteil der View-Höhe`() {
        // min(800*0.02, 400*0.25) = min(16, 100) = 16
        assertEquals(16f, GlobeGeometry.coverUpShift(800f, 400), 1e-6f)
        // min(16, 2500) = 16 - die View-Höhe deckelt
        assertEquals(16f, GlobeGeometry.coverUpShift(800f, 10000), 1e-6f)
        // min(16, 10) = 10 - die Seitenhöhe deckelt
        assertEquals(10f, GlobeGeometry.coverUpShift(800f, 40), 1e-6f)
    }
}
