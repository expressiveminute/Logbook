package com.highfly.logbook.worldglobe

import com.highfly.logbook.CountryShapes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Tests für die Beschriftungslogik der Detailkugel ([GlobeLabels]): Asset-Qualität
 * (Hauptstädte/Städte aus GeoNames cities5000), Rückseiten-Culling, Zoom-Stufen
 * und Kollisionsauflösung nach Priorität.
 */
class GlobeLabelsTest {

    private val cityLabels by lazy {
        // org.json steht in lokalen Unit-Tests nicht zur Verfügung (nicht
        // gemockt) - das kompakte Asset wird wie in den anderen Asset-Tests
        // per Regex gelesen: [lat, lon, "iso2", kind, pop, "de", "en"]
        val pattern = Regex(
            """\[(-?[\d.]+),(-?[\d.]+),"([A-Z]{2})",([01]),(\d+),"((?:[^"\\]|\\.)*)","((?:[^"\\]|\\.)*)"]"""
        )
        pattern.findAll(File("src/main/assets/globe/city_labels.json").readText()).map {
            val (lat, lon, iso2, kind, pop, de, en) = it.destructured
            CityLabel(
                lat = lat.toDouble(), lon = lon.toDouble(), iso2 = iso2,
                isCapital = kind == "1", population = pop.toLong(),
                nameDe = de.replace("\\\"", "\"").replace("\\\\", "\\"),
                nameEn = en.replace("\\\"", "\"").replace("\\\\", "\\")
            )
        }.toList()
    }

    private val countries by lazy {
        CountryShapes.parse(File("src/main/assets/country_shapes_80m.bin").readBytes())
    }

    private val measure: (LabelTier, String) -> Float = { tier, text ->
        text.length * if (tier == LabelTier.COUNTRY) 7f else 5f
    }
    private val textHeight: (LabelTier) -> Float = { 12f }

    private fun layout(
        cam: GlobeGeometry.Camera,
        zoom: Float,
        de: Boolean = true,
        r: Float = 300f * zoom,
        countryList: List<CountryShapes.Country> = countries,
        cityList: List<CityLabel> = cityLabels
    ): List<PlacedLabel> = GlobeLabels.layout(
        cam = cam, cx = 400f, cy = 400f, r = r, zoom = zoom, w = 800f, h = 800f,
        countries = countryList, cityLabels = cityList, de = de,
        measure = measure, textHeight = textHeight, pad = 2f
    )

    private val deCountry get() = countries.single { it.iso2 == "DE" }
    private val deCities get() = cityLabels.filter { it.iso2 == "DE" }

    // ------------------------------------------------------------ Asset

    @Test
    fun `Asset enthaelt Hauptstaedte und Staedte mit gueltigen Daten`() {
        val capitals = cityLabels.filter { it.isCapital }
        val cities = cityLabels.filter { !it.isCapital }
        assertTrue("mindestens 200 Hauptstaedte: ${capitals.size}", capitals.size >= 200)
        assertTrue("mindestens 180 Laender mit Hauptstadt", capitals.map { it.iso2 }.distinct().size >= 180)
        assertTrue("mindestens 400 Staedte: ${cities.size}", cities.size >= 400)
        for (l in cityLabels) {
            assertTrue("lat gueltig: ${l.lat}", l.lat in -85.0..85.0)
            assertTrue("lon gueltig: ${l.lon}", l.lon in -180.0..180.0)
            assertEquals("iso2 zwei Zeichen", 2, l.iso2.length)
            assertTrue("Name nicht leer", l.nameDe.isNotBlank() && l.nameEn.isNotBlank())
        }
        val keys = cityLabels.map { Triple(it.iso2, it.lat, it.lon) }
        assertEquals("keine Duplikate", keys.size, keys.distinct().size)
        // Hauptstaedte nicht doppelt als Stadt
        val capKeys = capitals.map { Triple(it.iso2, it.lat, it.lon) }.toSet()
        assertTrue("keine Hauptstadt unter den Staedten", cities.none { Triple(it.iso2, it.lat, it.lon) in capKeys })
    }

    // ------------------------------------------------------------ Layout

    @Test
    fun `Zoomstufen entsprechen Klicks auf Zoom-in - Land 3, Hauptstadt 4, Stadt 5`() {
        assertEquals(1.6, GlobeLabels.ZOOM_STEP.toDouble(), 1e-6)
        assertTrue(GlobeLabels.COUNTRY_ZOOM < GlobeLabels.CAPITAL_ZOOM)
        assertTrue(GlobeLabels.CAPITAL_ZOOM < GlobeLabels.CITY_ZOOM)
        // 3/4/5 Klicks à ×1.6 (mit Toleranz gegen Fließkomma-Rundung)
        assertEquals(1.6f * 1.6f * 1.6f, GlobeLabels.COUNTRY_ZOOM, 0.01f)
        assertEquals(1.6f * 1.6f * 1.6f * 1.6f, GlobeLabels.CAPITAL_ZOOM, 0.02f)
        assertEquals(1.6f * 1.6f * 1.6f * 1.6f * 1.6f, GlobeLabels.CITY_ZOOM, 0.04f)
    }

    @Test
    fun `Laendername erst ab 3 Klicks, Hauptstadt ab 4, Staedte ab 5`() {
        val cam = GlobeGeometry.Camera(51.0, 10.0)
        // nur DE, damit die Kollisionsauflösung gegen ~100 sichtbare Laender
        // das Ergebnis nicht mitbestimmt
        fun labelsAt(zoom: Float, de: Boolean = true) =
            layout(cam, zoom = zoom, de = de, countryList = listOf(deCountry), cityList = deCities)

        // Zoom 1 (Weltansicht): noch gar keine Beschriftungen
        val z1 = labelsAt(1f)
        assertFalse("keine Beschriftungen bei Zoom 1", z1.isNotEmpty())

        // knapp unter 3 Klicks: noch kein Ländername
        assertFalse("kein Laendername knapp unter COUNTRY_ZOOM",
            labelsAt(GlobeLabels.COUNTRY_ZOOM * 0.98f).any { it.tier == LabelTier.COUNTRY })
        // 3 Klicks: Ländername da, aber noch keine Hauptstädte/Städte
        val z3 = labelsAt(GlobeLabels.COUNTRY_ZOOM)
        assertTrue("Deutschland ab 3 Klicks", z3.any { it.text == "Deutschland" && it.tier == LabelTier.COUNTRY })
        assertFalse("keine Hauptstadt bei 3 Klicks", z3.any { it.tier == LabelTier.CAPITAL })

        // 4 Klicks: Hauptstadt da, noch keine reinen Städte
        val z4 = labelsAt(GlobeLabels.CAPITAL_ZOOM)
        assertTrue("Berlin ab 4 Klicks", z4.any { it.text == "Berlin" && it.tier == LabelTier.CAPITAL })
        assertFalse("noch keine reinen Staedte bei 4 Klicks", z4.any { it.tier == LabelTier.CITY })

        // 5 Klicks: auch Städte
        val z5 = labelsAt(GlobeLabels.CITY_ZOOM)
        assertTrue("Hamburg ab 5 Klicks", z5.any { it.tier == LabelTier.CITY && it.text == "Hamburg" })
    }

    @Test
    fun `englische Namen bei de=false`() {
        val cam = GlobeGeometry.Camera(51.0, 10.0)
        val en = layout(cam, zoom = GlobeLabels.COUNTRY_ZOOM, de = false, countryList = listOf(deCountry), cityList = deCities)
        assertTrue("Germany sichtbar", en.any { it.text == "Germany" && it.tier == LabelTier.COUNTRY })
        assertFalse("kein deutscher Name", en.any { it.text == "Deutschland" })
    }

    @Test
    fun `ab 3 Klicks sind Laendernamen auf der Hemisphaere sichtbar`() {
        val cam = GlobeGeometry.Camera(51.0, 10.0)
        val z3 = layout(cam, zoom = GlobeLabels.COUNTRY_ZOOM)
        assertTrue("mindestens 10 Laendernamen sichtbar", z3.count { it.tier == LabelTier.COUNTRY } >= 10)
    }

    @Test
    fun `Rueckseite wird gecullt`() {
        val cam = GlobeGeometry.Camera(51.0, 10.0)
        val labels = layout(cam, zoom = GlobeLabels.CITY_ZOOM)
        assertFalse("Canberra liegt auf der Rueckseite", labels.any { it.text == "Canberra" })
        assertFalse("Sydney liegt auf der Rueckseite", labels.any { it.text == "Sydney" })
        assertFalse("Neuseeland-Rueckseite", labels.any { it.text == "New Zealand" })
    }

    // ------------------------------------------------------------ Declutter

    @Test
    fun `Kollision nach Prioritaet - Punkt bleibt am Standort, Text wird verschoben`() {
        val cands = listOf(
            GlobeLabels.Candidate("Land", 100f, 100f, 50f, 12f, LabelTier.COUNTRY, 10),
            GlobeLabels.Candidate("Hauptstadt", 110f, 100f, 50f, 12f, LabelTier.CAPITAL, 30),
            GlobeLabels.Candidate("WeitWeg", 500f, 500f, 50f, 12f, LabelTier.CITY, 20),
            GlobeLabels.Candidate("Aussen", 5000f, 5000f, 50f, 12f, LabelTier.CITY, 29)
        )
        val kept = GlobeLabels.declutter(cands, w = 800f, h = 800f, pad = 2f, dotRadius = 2f, gap = 3f)
        val texts = kept.map { it.text }
        assertTrue("Hauptstadt gewinnt die Kollision", "Hauptstadt" in texts)
        assertFalse("Landesname wird ausgeblendet", "Land" in texts)
        assertTrue("freier Kandidat bleibt", "WeitWeg" in texts)
        assertFalse("ausserhalb des Bildes verworfen", "Aussen" in texts)
        // Punkt der Hauptstadt exakt am Standort, Text daneben (rechts: x > dotX)
        val cap = kept.single { it.tier == LabelTier.CAPITAL }
        assertEquals(110f, cap.dotX, 0.001f)
        assertEquals(100f, cap.dotY, 0.001f)
        assertTrue("Text rechts neben dem Punkt", cap.x > cap.dotX)
        // Ergebnis nach Tier sortiert: COUNTRY vor CITY vor CAPITAL
        assertEquals(listOf(LabelTier.CITY, LabelTier.CAPITAL), kept.map { it.tier })
    }

    @Test
    fun `nicht ueberlappende Kandidaten bleiben alle liegen`() {
        val cands = listOf(
            GlobeLabels.Candidate("A", 100f, 100f, 40f, 12f, LabelTier.COUNTRY, 10),
            GlobeLabels.Candidate("B", 300f, 100f, 40f, 12f, LabelTier.CITY, 20),
            GlobeLabels.Candidate("C", 100f, 300f, 40f, 12f, LabelTier.CAPITAL, 30)
        )
        val kept = GlobeLabels.declutter(cands, w = 800f, h = 800f, pad = 2f, dotRadius = 2f, gap = 3f)
        assertEquals(3, kept.size)
        // Ländername zentriert auf dem Punkt (kein Versatz)
        assertEquals(100f, kept.single { it.tier == LabelTier.COUNTRY }.x, 0.001f)
    }

    @Test
    fun `Stadt am rechten Rand wird nach links verschoben, Punkt bleibt am Rand`() {
        val cands = listOf(
            GlobeLabels.Candidate("Stadt", 790f, 400f, 60f, 12f, LabelTier.CITY, 20)
        )
        val kept = GlobeLabels.declutter(cands, w = 800f, h = 800f, pad = 2f, dotRadius = 2f, gap = 3f)
        val label = kept.single()
        assertEquals(790f, label.dotX, 0.001f) // Punkt exakt am Standort
        assertTrue("Text nach links geschoben (rechts waere ausserhalb)", label.x < 790f)
        assertTrue("Text komplett im Bild", label.x + label.width / 2f <= 800f + 2f)
    }

    @Test
    fun `Badge-Rechteck wird gemieden - Text weicht auf die andere Seite aus`() {
        val cands = listOf(
            GlobeLabels.Candidate("Stadt", 400f, 400f, 60f, 12f, LabelTier.CITY, 20)
        )
        // Badge belegt die rechte Seite des Punkts
        val badge = GlobeLabels.Box(440f, 390f, 520f, 410f)
        val kept = GlobeLabels.declutter(
            cands, w = 800f, h = 800f, pad = 2f,
            occupied = listOf(badge), dotRadius = 2f, gap = 3f
        )
        val label = kept.single()
        assertEquals(400f, label.dotX, 0.001f)
        val l = label.x - label.width / 2f
        val r = label.x + label.width / 2f
        val t = label.y - 6f
        val b = label.y + 6f
        assertFalse("Text kollidiert nicht mit dem Badge", l < badge.r && r > badge.l && t < badge.b && b > badge.t)
    }
}
