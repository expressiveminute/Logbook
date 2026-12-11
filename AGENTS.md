# Projektkonventionen Logbook

Android-App (`com.highfly.logbook`), Kotlin + Views/ViewBinding, Material 3, Navigation-Component.
`minSdk 29`, `compileSdk`/`targetSdk 37`. Code-Kommentare und Strings auf Deutsch, englische
Varianten in `values-en`.

## Bauen, Prüfen, Testen

```bash
./gradlew :app:assembleDebug        # Debug-APK
./gradlew :app:testDebugUnitTest    # Unit-Tests
./gradlew :app:lintDebug            # Android Lint
./gradlew :app:assembleRelease      # unsigned Release: app/build/outputs/apk/release/
```

Release-APKs sind mit `*.apk`/`*.idsig` in `.gitignore` und werden nicht committet.

## Releases

1. `versionCode` und `versionName` in `app/build.gradle.kts` erhöhen. Der `versionCode` muss
   monoton steigen, sonst lehnt Android ein Update ab bzw. Obtainium erkennt es nicht.
2. `./gradlew :app:assembleRelease` bauen.
3. Die **bereits signierte** APK **immer in den Ordner `Releases/`** legen, nicht in den
   Projektroot – `assembleRelease` signiert selbst (siehe Signatur unten):
   ```bash
   cp app/build/outputs/apk/release/app-release.apk Releases/app-release-vX.Y.Z.apk
   ```
   Danach die Signatur prüfen – der SHA-256-Fingerabdruck muss `1f269077…` sein:
   ```bash
   apksigner verify --print-certs Releases/app-release-vX.Y.Z.apk | grep "SHA-256"
   ```
   Steht dort `9f8aff1a…` (Debug-Zertifikat), wurde die APK falsch überschrieben – erneut
   aus `app/build/outputs/apk/release/` kopieren. Name des Release-Ordners ist Plural:
   `Releases/`.
4. Commit-Message ist die reine Version (`v0.0.3`), Branch `main`.
5. Hochladen und Tag-Erstellung auf GitHub übernimmt der Nutzer.

**Signatur:** Seit v0.0.32 signiert Gradle die Release-APK selbst über den `signingConfigs`-Block
in `app/build.gradle.kts`; Keystore, Alias und Passwörter kommen aus `keystore.properties` im
Projektroot (in `.gitignore`, nie committen). Das Zertifikat lautet
`CN=Logbook, OU=highfly, O=highfly, L=Berlin, ST=Berlin, C=DE`, SHA-256 `1f269077…`, und muss
unbedingt dasselbe bleiben – sonst verweigert Android das Update bzw. meldet Obtainium
"Signing certificate mismatch". Die fertige APK **nicht** noch einmal mit `apksigner` und dem
Debug-Keystore überschreiben: `~/.android/debug.keystore` (`C=US, O=Android, CN=Android Debug`,
`9f8aff1a…`) war nur bis v0.0.31 in Gebrauch und überschreibt die richtige Signatur. Die
Ausgabe von `assembleRelease` heißt `app-release.apk` (signiert, ohne `-unsigned`), ein `.idsig`
entsteht nicht.

## Logo und Launcher-Icons

`tools/logo_gen.py` erzeugt alle Icons aus einer einzigen Geometrie (Aufruf
`python3 tools/logo_gen.py`, Vorschau-PNGs landen in `/tmp/opencode/logo/`). Es gibt die drei
Entwürfe `logbuch`, `orbit` und `steigflug`; aktiv ist `DEFAULT = "logbuch"`. Das Manifest
zeigt auf `@mipmap/ic_launcher` bzw. `@mipmap/ic_launcher_round`, beide `mipmap-anydpi`-XMLs
verweisen auf den aktiven Entwurf – `anydpi` hat Vorrang vor den alten `webp`-Icons in den
`mipmap-*dpi`-Ordnern, diese liegen nur noch als Fallback dort.

Der aktive Entwurf: das offene Buch steht in der Mitte (`BOOK_SHIFT`); darüber schwebt ein weißes
Flugzeug – verankert mit `side_plane_from_tail` (`PLANE_LEN`/`PLANE_ANG`/`PLANE_TAIL`) und über das
Buch gezeichnet. `center_plane` zentriert die fertige Silhouette mittig über dem Buch (horizontale
Mitte auf die Buchmitte, Unterkante auf Höhe der Buch-Oberkante); das Flugzeug steigt flach nach
rechts oben. Die ganze
Szene skaliert `SCENE`, damit das Icon die Maske gut füllt. Das Monochrom-Themen-Icon entsteht
aus derselben Geometrie ohne Falz und Seitenlinien. Die erzeugten `ic_launcher_*.xml` in
`drawable/` tragen den Hinweis „Nicht von Hand aendern" – immer das Skript neu laufen lassen.

Das Skript schreibt zusätzlich `drawable/ic_logo_round.xml`: dasselbe Icon als Vollkreis
(der sichtbare Kreis r=36 des adaptiven Icons auf r=54 gezogen). Es steht in den Einstellungen
über der Version (`iv_settings_logo` in `fragment_profile.xml`) und auf dem Begrüßungsbildschirm
folgt das Logo weiterhin `@mipmap/app_logo` (`values/app_logo.xml`).

## Rubbelkarte – Bundesstaaten/-länder, EU-Kachel und Bottom-Sheet

Auf der Rubbelkarte zeichnen sich in den **USA und Deutschland** die Grenzen der
Bundesstaaten/-länder als dünne Linien (`STATE_BORDER_ALPHA`, Strich halb so breit wie
Ländergrenzen; `borderPaint` 0,4 dp, `stateBorderPaint` 0,2 dp – bewusst sehr fein). Gab es laut Logbuch einen Flug in das Land (`StateStats.summarize` über
`AirportData.region`, IATA → ISO-3166-2), wird das Land selbst nur schwach gefüllt.
Die **Berliner Flughäfen** (`StateStats.BERLIN_AIRPORTS`: BER, TXL, SXF, THF sowie die
geschlossenen XTXL/XSXF/XTHF) zählen zusätzlich immer zum Bundesland **Berlin (DE-BE)**,
auch wenn BER geografisch Brandenburg (DE-BB) zugeordnet ist oder die übrigen gar keine
Region tragen.
(`STATE_MUTED_ALPHA` = 50) und die **angeflogenen** Staaten darüber in derselben Farbe wie
ein besuchtes Land (`VISITED_ALPHA`); die übrigen Staaten bleiben in der schwachen
Grundfarbe – deutlich weniger stark als angeflogene, aber nicht wie ein unbesuchtes Land.
**Besuchte Länder** werden in **voller Akzentfarbe** gefüllt (`visitedPaint` = `colorPrimary`,
`VISITED_ALPHA` = 255), damit sie sich klar von den offenen Ländern abheben.
**Länder- und Städtenamen** sind je nach Land eingefärbt (`RubbelkarteView.setzeLabelFarben`):
auf unbesuchten Ländern in der **Akzentfarbe** (lesbar auf der grauen Grundfläche), auf
besuchten Ländern in der **Primärfarbe** des aktiven Schemas (`AirlineSchemes.primaryColor`,
z. B. dunkelblau auf gelb beim LH-Schema; bei den klassischen Akzentfarben ist Primär =
Akzent, dort greift auf besuchten Ländern `colorOnPrimary`). Der Halo ist jeweils die
Gegenfarbe zur Schrift (`haloFor`). Gilt für Ländernamen, Städtenamen, Hauptstädte der
Staaten und die unterstrichene Hauptstadt-Marke; die Stadtpunkte bleiben in `colorOnPrimary`.

**Experiment (umschaltbar):** `EXPERIMENT_FARBEN` in `RubbelkarteView` (companion) dreht die
Farben der Kugel um: true = besuchte Länder (inkl. schwacher Staatenfüllung) in der
**Primärfarbe** (unbesuchte bleiben im bekannten Grau), die **Zoom-Hervorhebung**
(`setHighlight`, z. B. per Auge auf ein Land/Kontinent) und **alle Namen** in der
**Akzentfarbe**; die normalen Ländergrenzen (`borderPaint`) bleiben im Outline-Ton.
Zum Zurückdrehen die Flag auf `false` – init und `setzeLabelFarben` verzweigen nur an dieser
einen Stelle (`experimentAktiv` = `EXPERIMENT_FARBEN && !lhSchemaAktiv`).
**Ausnahme LH-Schema:** Ist das Schema `airline_lh` aktiv (`lhSchemaAktiv` in init über
`Settings.getAccentColor`), greift das Experiment nicht: Besuchte Länder (inkl. schwacher
Staatenfüllung) werden in der **Akzentfarbe** (LH-Gold, `colorPrimary`) gefüllt, die
**Zoom-Hervorhebung** in der **Primärfarbe** (LH-Blau, `AirlineSchemes.primaryColor`) und
die Namen wie im Nicht-Experiment (auf besuchten Ländern Primärfarbe, sonst Akzentfarbe).
**Airport-Punkte** (`drawAirports`, nur angeflogene Flughäfen aus `visitedAirports`) sind
einfache Punkte in der **Akzentfarbe** (`airportPaint.color = colorPrimary` in init, Radius
`PUNKT_INNEN` × `PUNKT_ANTEIL`) – **beim LH-Schema in der Primärfarbe**
(`airportPaint.color = AirlineSchemes.primaryColor`) – kein Ring/Halo mehr (früher schwarzer
Punkt mit weissem Ring, `PUNKT_RING`/`airportHaloPaint` entfernt).
Beim Hereinzoomen (`ZOOM_STAEDTE`) erscheinen die Hauptstädte der aktiven Staaten
(`STATE_CAP_MAX` gleichzeitig).
**Fokussiertes Land** (einzelner Code in `setHighlight`, z. B. per Auge auf ein Land):
Dessen Name wird immer gezeichnet (notfalls über den projizierten Beschriftungsanker
`Shape.anker`, in den Bildrand geclampt), dazu die **unterstrichene Hauptstadt**
(`setCapitalMarker`, als kollidierende Stadt durch `platziereStadt` mit eigenem
Halo gezeichnet – die frühere separate Funktion `drawCapitalMarker` gibt es nicht mehr,
der Marker läuft durch `drawBeschriftung`) und bis zu **6 weitere große Städte**
(`STADT_PRO_LAND_FOKUS`, sonst `STADT_PRO_LAND` = 3) – auch unterhalb von `ZOOM_STAEDTE`.
**Kollisionsfreiheit:** `drawBeschriftung` reserviert zuerst alle bereits belegten
Rechtecke (`belegt`), zeichnet Fokus-Ländernamen und -Städte (inkl. Hauptstadt-Marker)
davor, damit keine Länder- oder Städtenamen überlappen; die Marker-Hauptstadt wird
an den übrigen Stellen per `istMarkerStadt` ausgespart, damit sie nicht doppelt
(fett + unterstrichen) erscheint.

Daten: `tools/build_states.py` erzeugt aus Natural Earth Admin 1 (Public Domain, `admin` =
USA/Deutschland/Australien; Großbritannien kommt aus der Admin-0-Subunits-Ebene
`ne_10m_admin_0_map_subunits`, weil Admin 1 dort nur Counties hat – die vier Landesteile
GB-ENG/SCT/WLS/NIR mit SU_A3 als Code; deren Beschriftungsanker fehlt in den Subunits und
wird daher aus dem Polygon gerechnet (`label_anchor`, Pol der Unzugänglichkeit)),
GeoNames `cities5000` (Hauptstädte, Feature-Code
PPLA/PPLC, GeoNames-admin1-Code wird über `gn_a1_code` von Natural Earth auf ISO-3166-2
gemappt), Wikidata (deutsche Namen der US-Bundesstaaten und der AU/GB-Einheiten über P300,
CC0, gecacht in `tmp_ne/wikidata_us_states_de.json` bzw. `tmp_ne/wikidata_subdivisions_de.json`)
und `tmp_ne/airports.csv` zwei Assets:

- `app/src/main/assets/state_shapes.bin` – Binärformat „STSH“ Version 3 (siehe `StateShapes.kt`):
  je Staat char[6] Code („US-CA“, „AU-NSW", „GB-ENG“), char[2] Land, float32 Hauptstadt-Koords, Anker,
  Bounding-Box, Namen de/en, Hauptstadtnamen de/en, Ringe als **int32 in 1/1440°**
  (~77 m Auflösung; Vereinfachung aus den 10m-Daten mit DP-Toleranz 0,004° ≈ 450 m,
  damit Grenzen wie DE–CZ glatt und nicht doppelt zeichnet werden). Dasselbe Format
  (Version 2, 1/1440°) nutzt `country_shapes.bin` (`tools/build_country_shapes.py` aus
  dem offiziellen Natural-Earth-10m-admin-0-GeoJSON `tmp_ne/ne_10m_admin_0_countries.geojson`,
  Toleranz 0,004°; `-99`-ISO-Codes FRA/NOR/KOS werden auf FR/NO/XK gemappt). Beide
  Generatoren vereinfachen **selbstschnittfrei** (`simplify_safe`: bei Schlaufen halbe
  Toleranz, sonst `cut_loops` – Ring an den Schnittpunkten in einfache Teilringe spalten)
  und prüfen das Ergebnis **nach der 1/1440°-Quantisierung** erneut (`quantize` →
  `has_self_intersection` → `cut_loops`), weil die Rundung selbst Schnitte erzeugen kann.
  Der Beschriftungsanker ist der ungefähre Pol der Unzugänglichkeit (Gitterpunkt mit
  größtem Randabstand innerhalb des Landes), damit er bei konkaven Ländern (Norwegen,
  Thailand) nicht im Meer landet; Hauptstädte der Staaten werden ins Polygon geklemmt.
  In der App füllen `GlobeView` (pro Ring) und `RubbelkarteView` (pro Land, WINDING) die
  Flächen, damit Enklaven (Vatikan, San Marino, Lesotho) Löcher bleiben.
- `app/src/main/assets/airports/airports_regions.json` – IATA → Region („FRA“ → „DE-HE“),
  nur US/DE. `AirportData.region` lädt sie. Geprüft von `StateShapesTest` (Format +
  echtes Asset + Abgleich mit den Regionen).

In der Kachelzeile unter der Kugel stehen die Kontinent-Kacheln – **Europa als eigener
Kontinent-Kachel** wie in `Continents.ORDER` vorgesehen. Die **EU als eigene Kachel**
(`Continents.EU`, 27 Mitgliedstaaten in `EU_MEMBERS`; die EU ist *nicht* in
`Continents.ORDER`, damit die Erfolge unverändert bleiben) steht **ganz rechts, hinter
Deutschland, den Vereinigten Staaten, Australien und Großbritannien** (`StateStats.TILE_COUNTRIES`
= DE/US/AU/GB, je mit Staatenliste aus `state_shapes.bin`), auch wenn davor ein Kontinent
0 % hat – siehe
`RubbelkarteFragment.buildTileUis`. Die EU-Kachel zeigt
**zwölf Sterne auf dem Kreis** (`ContinentProgressView.starMode`: die Sterne sitzen auf dem
Kreis, ohne zusätzliche Kreislinie darunter – nur die Sterne sind zu sehen; beginnend oben
füllen sich die ersten Sterne im
**Uhrzeigersinn** mit der Fortschrittsfarbe, der Rest bleibt in der Spurfarbe – der Kreis
schließt sich also im Uhrzeigersinn wie der Bogen der anderen Kacheln), dazu die Prozentzahl
in der Mitte und die EU-Flagge dezent im Kachelhintergrund. Länder- und EU-Kacheln tragen ihre
Flagge als **kompletten Kachelhintergrund**: `tv_continent_flag` (`TileFlagView`) in
`item_continent_tile.xml` füllt die Kachel (`match_parent`, `alpha` 0.12); die View
zeichnet das Emoji selbst, zentriert es über die Tinten-Bounds exakt in der Kachelmitte
und skaliert es auf Kachelgröße ×
`TileFlagView.FILL_FACTOR` (1.35), damit das Emoji über den Rand hinausragt und die ganze
Fläche füllt.

**Akzentfarbe in Kachelzeile und Balken:** Füllbogen, Sterne und die Prozentzahl im Ring
(`ContinentProgressView`: `progressPaint`/`percentPaint` = `colorPrimary`, nur die Spur
bleibt `colorOutline`), die Kachel-Beschriftungen `tv_continent_name`/`tv_continent_count`
in `item_continent_tile.xml` (`?attr/colorPrimary`) und der obere Balken
`progress_rubbelkarte_world` in `fragment_rubbelkarte.xml` (`app:indicatorColor="?attr/colorPrimary"`)
stehen alle in der Akzentfarbe – bei einem Airline-Schema ist `colorPrimary` die
Schema-Akzentfarbe.

Ein Tipp auf eine Kachel zoomt die Kugel programmgesteuert auf die Region und hebt deren
Grenzen hervor (`RubbelkarteView.setHighlight` nimmt eine Menge: Kontinent/EU = alle Länder
der Region, Länder-Kachel = das Land selbst) und öffnet unten im `page_host`
von `fragment_rubbelkarte.xml` eine **komplette, unten eingeklinkte Seite**: `CountriesFragment` als
Child-Fragment mit `ARG_EMBEDDED` (bei DE/US mit `ARG_STATES` für die Staatenliste,
`StateRowAdapter` + `item_state_row.xml`, die Staaten-Zeilen tragen vorn die Flagge des
Bundeslands/-staats als `iv_state_flag` – Assets `assets/state_flags/<ISO-3166-2>.png`,
geladen über `StateFlags`, heruntergeladen von Wikimedia Commons (gemeinfrei) mit
`tools/build_state_flags.py`, geprüft von `StateFlagsAssetTest`; bei AU/GB ohne Staaten im
Asset zeigt die Seite stattdessen die Länder-Checkliste nur mit diesem Land). Alle Kacheln
öffnen die Seite in **einheitlicher Höhe** – der Höhe der Länderliste von Deutschland,
`PAGE_STATES` (ca. **51 %** des Bildschirms = früheres Drittel × `PAGE_HEIGHT_SCALE` 1,4 × 1,1
in `RubbelkarteFragment`). `page_host` liegt als Overlay (`layout_gravity="bottom"`
im FrameLayout-Root) über dem Inhalt, damit die Seite per Wisch beweglich ist: Oben mittig
sitzt der Griff (`page_drag_handle` in `fragment_countries.xml`, nur eingebettet sichtbar,
**waagerechter** Strich `bg_sheet_handle`, 36×4 dp in 16 dp hohem Streifen), dessen Touches über `PageSheetHost.onSheetTouch` an
`RubbelkarteFragment` gehen – die Höhe folgt dem Finger, beim Loslassen schnappt sie auf die
Ausgangshöhe zurück, ein Wisch nach oben (oder ≥ 75 % Höhe) zieht sie bis zum **Vollbild** auf,
ein Wisch nach unten (oder unter die Hälfte der Ausgangshöhe) **schließt** sie über
`popBackStack` – das verhält sich wie die Zurück-Taste (Kugel zurück auf Weltansicht);
darüber bleibt die Kugel sichtbar und bedienbar; die Kachelzeile wird dabei ausgeblendet
(`continent_scroll` auf GONE in `openPage`, zurück in `hidePage`), damit die Kugel oben nicht
auf einen schmalen Streifen schrumpft und kein schwarzer Balken zwischen Kacheln und Liste
stehen bleibt. Die Zurück-Taste schließt zuerst die
halbhohe Seite (`RubbelkarteFragment` implementiert `BackPressAware`) und setzt die Kugel auf
die Weltansicht zurück (`resetToWorld`; nicht beim bloßen Kachelwechsel, dafür sorgt das Flag
`pageOpening`). Der Zoom läuft über `RubbelkarteView.zoomTo` (Animation 500 ms): Mittelpunkt
ist das Vektormittel der Beschriftungsanker, die Ausdehnung der Abstand zu den Ringpunkten der
**Hauptlandmassen** (`MapFocus.dominantRings`: Ringe unter 20 % der größten Ringfläche –
Übersee-Exklaven wie Guayana, Kanaren, Hawaii – fallen heraus, sonst zoomt ein einzelnes Land
auf Weltansicht; mehrere große Inseln wie in Indonesien bleiben erhalten), Zoom über
`MapFocus.zoomForSpan` mit `FIT = 1.0` –
damit liegen die Randpunkte noch innerhalb der sichtbaren Fläche. Ist die Seite unten offen
(`setBottomCover`), rechnet `RubbelkarteView.zoomTo` den Zoom über `zoomForCover` kleiner und
`centerShiftFor` zentriert die Kugel auf die **Mitte des sichtbaren Streifens** (statt nur
wenig nach oben), damit die Region nicht hinter der Seite abgeschnitten wird (z. B.
Deutschland nicht unter Hamburg); `openTile` öffnet die Seite daher **vor** dem Zoom. Das **Auge** je Zeile
steht **rechts von der Flagge, links vom Namen** (`iv_country_zoom`/`iv_state_zoom`,
`ic_visibility`; nur eingebettet sichtbar, auf der vollen Seite hinter dem Stift nicht) und
zoomt über `MapZoomHost` auf das Land bzw. den Staat (`MapFocus.forCountry`/`forState`),
hebt dessen Grenze hervor (`RubbelkarteView.setHighlight`: Glow + kräftige Linie in der
**Primärfarbe** des aktiven Schemas – `AirlineSchemes.primaryColor`, bei Airline-Schemas die
Marken-Primärfarbe, nicht die Akzentfarbe; `highlightPaint` Alpha 230, `highlightGlowPaint`
Alpha 70) und zeigt
dessen **Hauptstadt unterstrichen** auf der Kugel an (`RubbelkarteView.setCapitalMarker`,
unabhängig von der Zoomstufe; beim Land aus `MapCities` per `MapFocus.pointInRings` im
Landumriss gesucht, beim Staat aus `state_shapes.bin` `capLat`/`capLon`/`capDe`/`capEn`;
beim Kachel-Tipp auf eine Region wird der Marker geleert). Rechts in jeder Zeile stehen das
**Flugzeugsymbol** bei angeflogenem Land/Staat (`iv_country_flight`/`iv_state_flight`,
`ic_flight`, `app:tint="?attr/colorPrimary"`) und das **Kästchen** zum händischen Abhaken
(`cb_country`/`cb_state`, `app:buttonTint="?attr/colorPrimary"`) – beide in der
**Akzentfarbe**. Abhaken
auf der eingebetteten Seite schreibt in dieselben Settings wie die volle Seite und lädt über
`MapZoomHost.onCountriesChanged` Karte und Kacheln neu – bei Ländern in
`Settings.getManualCountries`/`getHiddenCountries`, bei Staaten (DE/US, Kästchen rechts in
`item_state_row.xml`) analog in `Settings.getManualStates`/`getHiddenStates`
(ISO-3166-2; `StateStats.summarize` rechnet sie in die besuchten Staaten ein).

## Flughäfen und geschlossene Flughäfen

Flughäfen sind reine Assets unter `app/src/main/assets/airports/`: `airports.json`
(IATA → `[lat,lon]`), `airports_countries.json` (IATA → ISO) und `airport_names.json`
(IATA → Name/Stadt). `AirportData` und `AirportNames` laden sie zur Laufzeit in Maps; ein
`LogbookEntry` speichert nur den Code als Text. **Basel (BSL) zählt als Schweiz (CH)**, nicht
als Frankreich: `airports_countries.json` führt BSL als `CH`, und `AirportData.correctedCountry`
korrigiert ältere Einträge, die BSL noch als `FR` gespeichert haben (`LogbookRepository.getEntries`
wendet die Korrektur zentral beim Laden an).

Ein **geschlossener** Flughafen bekommt ein `X` vor seinen damaligen Dreilettercode
(München-Riem → `XMUC`). Ein offener Flughafen behält seinen Code (der neue Flughafen München
bleibt `MUC`). Da ein echter IATA-Code immer genau drei Zeichen hat, kollidiert `X`+Code nie
mit einem offenen Flughafen. Die geschlossenen stehen in `airports_closed.json` und werden beim
Laden an die bestehenden Maps angehängt, sodass Koordinaten, Land, Name, Distanz, Karte und
Import automatisch funktionieren. Erzeugt wird die Datei von `tools/build_closed_airports.py`. Die damaligen Codes kommen
hauptsächlich aus dem `keywords`-Feld des OurAirports-Bestands – OurAirports hat die entfernten
IATA-Codes dorthin verschoben (Riem: `"EDDM, MUC, XMUC"`). Ein echter, ehemaliger Code ist
eindeutig, kommt also nur auf einer Anlage vor; Wörter wie `OIL`/`AFB` fallen dadurch heraus.
Weitervergebene Codes (der Code gehört heute einem anderen Flughafen, z. B. `MUC`) stehen in der
handgepflegten Liste `REASSIGNED`. Ein älterer OurAirports-Snapshot (z. B. von 2021), dessen
geschlossene Zeilen den damaligen Code direkt führten, lässt sich zusätzlich über `--old`
einspielen – der Generator ordnet ihn per `ident`, notfalls per Koordinate, zu. Die FROM/TO-
Felder in *Neuer Flug* erlauben vier Zeichen nur, wenn das erste `X` ist
(`AddEntryFragment.airportCodeLengthFilter`).

## Flughafen-Detailseite – Satellitenbilder

`AirportDetailFragment` zeigt zwischen den Kenndaten (IATA, ICAO, Höhe, Koordinaten) und der
Verbindungskarte eine eigene Kachel mit dem Satellitenbild des Flughafens. Es kommt als
vorgepacktes Asset aus `app/src/main/assets/airport_satellite/` (`<CODE>.webp` plus
`<CODE>.json` mit den Randkoordinaten `min_lat`/`min_lon`/`max_lat`/`max_lon`). Fehlt das Bild,
bleibt die ganze Kachel weg. `AirportSatellite` lädt Bild und Randkoordinaten (begrenzter
`LruCache`, nur wenige Bilder gleichzeitig), `AirportSatelliteView` legt das Bild in
Web-Mercator-Maßstab in die Ansicht, sodass der Flughafen mittig sitzt, und markiert ihn mit
einer Nadel; die Kachel blendet sich sanft ein. Der Quellennachweis
(`satellite_credit_cloudless`, englisch, `translatable="false"`) steht in der Kachel unter dem
Bild und ist die volle von EOX verlangte Namensnennung samt Link:
„Sentinel-2 cloudless - https://s2maps.eu by EOX IT Services GmbH (Contains modified Copernicus
Sentinel data 2016 & 2017, CC BY 4.0)“ – der Copernicus-Hinweis erfüllt zugleich den Quellenvermerk
der Sentinel-Datenlizenz (Weitergabe nur mit Quellenangabe).

Erzeugt werden die Bilder von `tools/build_airport_satellite.py` (einmalig lokal, die App lädt
nichts nach). Quelle sind die Sentinel-2-Cloudless-Kacheln von EOX IT Services GmbH; verwendet
werden **nur die 2016er und 2017er Ausgaben**, weil nur diese unter **CC BY 4.0** stehen (ab 2018
gilt CC BY-NC-SA 4.0). Keine der beiden deckt alles ab: Die 2017er-Kacheln sind an rund der
Hälfte der Ziele weiß, die 2016er-Ausgabe ist dort geschlossen, deshalb nimmt das Skript die
2017er-Ausgabe und weicht nur bei weißen Lücken auf 2016 aus. Der Ausschnitt ist pro Flughafen
verschieden: Ein quadratischer Kasten in Web-Mercator umfasst die Pisten-Endpunkte (OurAirports
`runways.csv`, Public Domain) samt Flughafenkoordinate plus 1,5 km Rand, gedeckelt auf 8–18 km
Kantenlänge, und liegt mittig auf diesem Gebiet – so bleibt auch bei Riesen wie DEN oder SVO der
ganze Flughafen im Bild. Die Ausgabe ist 12,5 m/px breit, 640–1280 px, Zoomstufe 14 (mehr als die
~10 m Auflösung von Sentinel-2 bringt ohnehin nichts). Das Skript holt die Koordinaten
aus `airports.json` (`FALLBACK_COORDS` für sehr neue Flughäfen, die dort noch fehlen). Der
Zuschnitt und die Projektion prüft `AirportSatelliteAssetTest`; das Skript muss nach jeder
Änderung neu laufen.

## Flughafen-Detailseite – Abflug-Animation der Verbindungskarte

Unter dem Satellitenbild zeigt `AirportDetailFragment` die Verbindungen des Flughafens auf einer
`CountryRouteMapView` (dieselbe Karte wie die Länderseite, hier dicht auf den Flughafen gezoomt,
`focusAirportClose`). Auf dieser Seite starten zusätzlich fortlaufend kleine Flugzeuge vom
hervorgehobenen Flughafen in Richtung jeder Verbindung und ziehen eine nach vorn kräftiger
werdende Spur hinter sich her. Eingeschaltet wird die Animation allein von
`AirportDetailFragment` über `playDepartureAnimation()`; auf der Länderseite bleibt sie aus.

Jede Verbindung ist eine eigene Bahn; `RouteDeparture.planeFraction` verteilt die Startzeiten über
`DEPARTURE_STAGGER`, sodass die Flugzeuge nacheinander starten statt alle zugleich, und lässt ein
Flugzeug nach `DEPARTURE_TRAVEL_FRACTION` des Umlaufs kurz pausieren. Die reine Rechnung –
Länge des projizierten Streckenzugs, Punkt und Fahrtrichtung darauf, Zeitplan – steht in
`RouteDeparture` ohne Android und wird von `RouteDepartureTest` geprüft. Der Streckenzug wird pro
Bild über `Projection.toPixels` in Bildschirmpunkte gelegt (ein `scratch`-Puffer wächst bei
Bedarf); ein Flugzeug legt höchstens `DEPARTURE_TRAVEL_SCREEN_FRACTION` der kleineren
Bildschirmkante zurück, die Spur ist `DEPARTURE_TRAIL_SCREEN_FRACTION` lang – so bleibt der Start
auch dicht am Flughafen sichtbar. Die Spur ist ein `LinearGradient` von durchsichtig (hinten) zur
Akzentfarbe (vorn); das Symbol wird wie bei `PlaneBackgroundView` in Fahrtrichtung gedreht
(`RouteMiniMapView.planeRotation`). Ist der hervorgehobene Flughafen aufgehoben (Tipp auf die
Karte, `zoomToFocus`), gibt es keine Bahn mehr.

Weil ein Animationsbild die ganze Karte samt Land- und Grenzüberlagerung neu zeichnet, stößt ein
`postDelayed`-Lauf nur rund `DEPARTURE_FRAME_MS` (etwa 30 Bilder in der Sekunde) ein
Neuzeichnen an; die Position kommt aus der Uhr (`SystemClock.uptimeMillis`), nicht aus der
Bildzahl, das Tempo bleibt also gleichmäßig. Der Lauf pausiert mit `onWindowVisibilityChanged`
und `onPause`, endet mit `onDetach` und schweigt, wenn der Nutzer Systemanimationen abgeschaltet
hat (`Settings.Global.ANIMATOR_DURATION_SCALE` = 0).

## Seite „Hangar" – Detailseite

Die Hangar-Kachel öffnet `TileDetailFragment` mit den Flugzeugtypen bzw. Registrierungen; ein Tipp
auf eine Zeile öffnet `AircraftFlightsFragment` (`fragment_flight_route_detail.xml`). Beide Ansichten
sind dieselbe Seite mit anderem `mode` (`MODE_TYPE`/`MODE_REG`); die Zahlen ranken nicht, denn
dieselbe Zahl gibt es nur einmal je Typ bzw. Registrierung.

Nur beim Flugzeugtyp (`MODE_TYPE`) steht **über** der Karte ein Abschnitt, der nicht vom Logbuch
abhängt: der Anzeigename des Typs, darunter ein Foto des Typs samt Namensnennung und darunter die
allgemeinen Stammdaten (Hersteller, Baubeginn, Erstauslieferung, Erstkunde, Wikipedia-Link) - siehe
Abschnitt *Flugzeugtypen – Stammdaten und Fotos*. Bei einer Registrierung bleibt der Abschnitt weg;
hat das Asset zu dem Typ weder Foto noch Stammdaten, bleibt er unsichtbar.

Darunter die animierte Karte mit allen Flügen dieses Typs bzw. dieser Registrierung, direkt darunter
die Kennzahlen (Flüge, Gesamtstrecke, Gesamtflugzeit, Zeitraum) - ohne freie Fläche dazwischen.

Unter den Kennzahlen steht zusätzlich ein Zeitstrahl **aller** Flüge dieser Registrierung bzw.
dieses Typs, der jüngste oben, im Aufbau der Layover-Detailseite: dieselbe Zeile
`item_layover_timeline` mit Datum, Dreiletterroute, Fluggesellschaft/-nummer, Reisebuddy und im
Punkt die Flugzeit (unter einer Stunde in Minuten, sonst in Stunden mit einer Nachkommastelle,
`aircraft_flight_dot_minutes`/`aircraft_flight_dot_hours`). Ein Tipp öffnet den Eintrag zum
Bearbeiten (`action_aircraft_flights_to_add_entry`). Titel und Liste bleiben unsichtbar, wenn es
keine passenden Flüge gibt. Gelesen wird die Liste bei jedem `onResume` neu aus
`DashboardStats.dashboardEntries`, damit ein gerade bearbeiteter Eintrag sofort richtig erscheint.
Die anderen Nutzer desselben Layouts (`FlightRouteDetailFragment`, `TravelBuddyDetailFragment`)
lassen Titel und Liste unsichtbar.

## Seite „Layover" – Detailseite

Die Layover-Kachel öffnet dieselbe `TileDetailFragment` mit `MODE_LAYOVER`
(`fragment_tile_detail.xml`): ein Balkendiagramm der Layover-Ziele, sortiert nach Anzahl oder
Dauer (`ChartData.barChart(context, "layover", layoverSort)`). Die Balken nutzen den zweizeiligen
Modus von `BarChartView` (`setStackedLabel(true)`), aufgebaut wie die Zeilen der Airlines-Liste:
ein Balken über die volle Zeilenhöhe (48 dp) in der Primärfarbe mit der Deckkraft der Listenbalken
(`STACKED_BAR_ALPHA` = 45, wie die Hintergrundbalken der Länder-, Airlines- und
Reisebuddy-Listen in `VisitedCountryBarView`), dessen Länge sich rein nach dem Wert richtet – ohne
Mindestbreite, damit die Abstufung zwischen den Balken sichtbar bleibt. Die Beschriftung liegt an
fester Position links im Balken – zwei zentrierte Zeilen, oben der Dreilettercode fett, darunter
„Zuletzt: dd.MM.yyyy" (`layover_last`), im Dark Mode in Weiß (`inBarTextColor`), sonst in der
Oberflächen-Textfarbe – und läuft bei kurzem Balken über dessen rechten Rand hinaus (wie der Name
in den Airlines-Zeilen über dem Balken). Die Zahl steht rechtsbündig in einer festen Spalte am
rechten Rand des Diagramms (`setValueRightAligned(true)` auf beiden Layover-Diagrammen, Balken
enden kurz vor der Zahlenspalte: `barLimit = width - maxCountWidth - countGap`): Alle Zeilen enden
auf einer Linie, und der rechte Rand der Zahlen bündelt mit der rechten Kante der Kachel
„Ältestes Layover" darüber – Diagramm und Kachelzeile sind beide `match_parent` im selben
16-dp-gepolsterten Container, der rechte Diagramm-Rand ist also der Kachel-Rand. Ohne
Rechtsbündigung steht die Zahl wie in den Airlines-Zeilen direkt hinter dem Balken bzw. hinter
der Beschriftung, wenn der Balken kürzer ist als sie, damit sie sich nicht decken.
Rangzeichen (Medaillen bzw. in der Suche die Platznummer aus der ungefilterten Liste) stehen
links daneben; die einklappbare Null-Gruppe darunter (`barChartZero`) nutzt denselben Modus ohne
Rangzeichen und dieselbe Rechtsbündigung, damit beide Diagramme auf einer Linie enden.
Die **beiden oberen Kacheln** (Neuestes/Ältestes Layover, `cardLayoverNewest`/`cardLayoverOldest`)
tragen die **Primärfarbe** des aktiven Schemas als Hintergrund
(`DashboardTileColors.applyPrimaryCardBackground(..., useAccent = false)`, Texte in der
Kontrastfarbe).

**Layover-Detailseite pro Dreilettercode** (`LayoverDetailFragment`, `fragment_layover_detail.xml`,
geöffnet per Tipp auf einen Balken): Kopf mit Code/Name/Stadt-Land, Kartenausschnitt, Layover-Zeit
über einer Leiste und darunter der Zeitstrahl aller Layover an diesem Flughafen (`item_layover_timeline`).
Der **Punkt jeder Zeile trägt die Farbe der Reiseart** des Eintrags
(`bindTimelineDotFlightType` in `TimelineComment.kt`: `BoardingPassLogic.typeColorRes` +
`backgroundTintList`); innen steht weiterhin die Layoverlänge in ganzen Stunden, **immer in
Weiß** (`textColor = Color.WHITE`, auch auf hellem Grund wie Deadhead). Ohne erkannte Reiseart
bleibt der Punkt in der Akzentfarbe.

## Flugzeugtypen – Stammdaten und Fotos

Die Detailseite eines Flugzeugtyps (Hangar → Typ) zeigt über der Karte - wie die
Airline-Detailseite - allgemeine Stammdaten und ein Foto; beides hängt nicht vom Logbuch ab.
Grundlage sind zwei Assets unter `assets/aircraft/`:

- `aircraft_facts.json`: je kanonischem Typ-Code Anzeigename, Hersteller, Baubeginn (Jahr),
  Erstauslieferung (`YYYY-MM-DD`, `YYYY-MM` oder `YYYY`) und Erstkunde sowie der Link zur
  englischen Wikipedia-Seite, dazu `aliases` (normalisierte Codes → Typ). Erzeugt wird die Datei
  von `tools/build_aircraft_facts.py` aus der englischen Wikipedia (CC BY-SA 4.0), gelesen wird
  die Infobox `{{Infobox aircraft}}` im Wikitext; Artikelnamen werden über Redirects aufgelöst
  ("Sukhoi SuperJet 100" → "Yakovlev SJ-100"). Die 50 bekanntesten Typen sind die Familien aus
  `aircraft_seats.json` plus die klassischen Jets und Turboprops. Fünf Typen bekommen einen festen
  Hersteller-Override (`MANUFACTURER_OVERRIDE`), wo die Infobox die Fabrik statt des
  Konstruktionsbüros nennt (Tu-154 → Tupolev, Il-86/Il-96 → Ilyushin, Yak-42 → Yakovlev, Superjet →
  Sukhoi). **Abarten sind eigene Typen**: A320neo, A321neo, A330neo, B737MAX, E190E2 und E195E2
  stehen neben ihren Basisfamilien (A320, A321, A330, B737, E190, E195), damit ceo und neo nicht
  zusammenfallen; die Varianten-Codes (`20N`/`19N`, `21N`, `33X`/`338`/`339`, `7M7`-`7M9`/`37M`-`39M`,
  `E190E2`/`E195E2`) stehen als Aliase in `EXTRA_ALIASES` und gewinnen dort gegen
  `aircraft_seats.json`. Die Boeing-Kurzschreibweise „737-8" (MAX 8) hat bewusst keinen Alias:
  normalisiert „7378" ist ein Präfix von „737800" (737-800 NG) und würde die NG-Varianten falsch
  als MAX erkennen.
- `photos/<CODE>.webp` + `<CODE>_launch.webp` + `photos/photos.json`: **zwei Fotos je Typ** in
  einem `photos`-Array je Eintrag, je Foto mit `kind` (`manufacturer` oder `launch`) samt
  Attribution (Autor, Lizenz, Lizenz-URL, Quell-URL, Aufnahmedatum, Maße). Das Hersteller-Foto
  (`<CODE>.webp`) zeigt den Flieger in der Werks-/Hauslackierung (Airbus/Boeing ohne Airline),
  das Erstkunden-Foto (`<CODE>_launch.webp`) ein Flugzeug der Airline, die den Typ zuerst
  übernahm (`launchCustomer` aus den Stammdaten, z. B. Lufthansa für die A320neo, Malindo Air
  für die 737 MAX). Typen ohne Erstkunden-Foto haben nur eines. Erzeugt wird es von
  `tools/build_aircraft_photos.py` von Wikimedia Commons (Lizenz-Whitelist wie bei den
  Airline-Fotos: PD, CC0, CC BY, GFDL - nicht NC/ND; harte Filter: JPEG/PNG, mindestens
  1200×700 px, Querformat bis 2,5:1, bekannter Autor, Typ-Token im **Titel** - eine Erwähnung nur
  in der Beschreibung ist meist ein Foto eines anderen Flugzeugs; harte Ausschlüsse für
  Modell/Cockpit/Kabine/Karte/Unfall/Militär sowie Titel, die ein Triebwerk, Rumpfteil oder
  Denkmal nennen; Wertung mit Zuschlag für junge Fotos, Ziel höchstens etwa drei Jahre; beim
  Hersteller-Foto zusätzlich +Zuschlag, wenn keine Airline im Titel steht, beim Erstkunden-Foto
  +Zuschlag für den Namen des Erstkunden). Manuelle Vorgaben gewinnt über
  `aircraft_photos_manual/<CODE>.jpg` + `<CODE>.json` im Repo-Root.

`AircraftFacts` lädt die Stammdaten einmalig und löst den eingetragenen Typ über
`AircraftFacts.Catalog.resolve` auf den kanonischen Code auf (wie `AircraftSeats.Catalog.seatsFor`:
Familien, Varianten, Herstellerwörter, Alias-Codes; die Schlüsselschreibweise bleibt erhalten,
"Saab340"). **Reihenfolge: Alias exakt vor Code-Präfix** - sonst würde „A319neo" auf den Code
„A319" treffen statt auf den Alias „A319NEO" → „A320neo" (A319neo gehört zur A320neo-Familie,
nicht zur A319). `AircraftPhotos` lädt die Foto-Liste zum Code (begrenzter `LruCache`, RGB_565).
In der App blättert eine Galerie (`ViewPager2` mit Punkt-Indikatoren wie bei der Airline-Detailseite,
`vp_aircraft_photo` in `fragment_flight_route_detail.xml`) zwischen Hersteller- und
Erstkunden-Foto; unter dem Bild steht die Namensnennung `© Autor · Lizenz · bearbeitet · Wikimedia
Commons`, die mit der Seite wechselt, ein Tipp darauf öffnet die Commons-Dateiseite; die
Stammdaten-Zeilen entstehen aus `item_airport_fact.xml`, der Wikipedia-Link öffnet den Artikel
im Standardbrowser. Geprüft werden beide Assets von `AircraftFactsTest` und
`AircraftPhotosAssetTest`.

## Kachel und Seite „Weltkugel"

**Stand:** Basis ist die Kugel aus v0.0.44 (ein gemergter Land-Pfad, Vorschau-Dezimierung per
`PREVIEW_RING_POINTS`); aus v0.0.45 wurden gezielt übernommen: undurchsichtige Dreilettercode-
Badges, Auswahl per Tipp (nicht verbundene gräulich, ausgewählter mit Akzent-Rahmen -
`GlobeView.Content.selectedIata`/`reached`), Beschriftungsstufen 3/5/7 (`ZOOM_CITIES` 10.4,
`ZOOM_MORE_CITIES` 26.8, Stufe 3 = alle Ränge bis 3 mit Bildschirm-Rand-Prüfung) und
unterstrichene Hauptstädte. Der v0.0.45-Umbau (pro-Land-Pfade, Dezimierungs-Cache, Low-LOD)
wurde bewusst nicht übernommen.

Die Dashboard-Kachel **Weltkugel** (`globe`, Icon `ic_globe`) ist die einzige Kartenkachel in
`DashboardPrefs.DEFAULT_ROWS` (die frühere Weltkarte-Kachel `worldmap` wurde entfernt;
`KEY_TILES` auf `tiles_standard_v21` erhöht). Sie ist **quadratisch**: in
`FirstFragment.resizeStatTiles` bekommt sie die Höhe ihrer Breite (`maxOf(width, minHeight)`).
Die Weltkarte-Kachel zeigte zuletzt eine animierte Vorschau-Kugel – die wurde entfernt
(`WorldMapPreviewView` gelöscht); die einzige animierte Kugel auf dem Dashboard ist die in
der Weltkugel-Kachel.
In der Kachel (`tile_globe_preview` in `item_dashboard_tile.xml`) läuft eine kleine
**langsam rotierende OpenGL-Preview-Kugel** (`com.highfly.logbook.globe.GlobePreviewView`, eine
Umdrehung in 60 s, `GlobeRenderer.DEFAULT_ROTATION_SPEED_RAD_PER_MS`) – nicht bedienbar, reine
Textur-Sphäre ohne Routen/Beschriftung. **Nur die Kugel selbst ist im Bild**: Die Kachel-Karte
hinter der GL-View wird in `FirstFragment` transparent gemacht (kein Hintergrund, kein Rand),
die Beschriftung ausgeblendet und die Preview füllt die ganze quadratische Kachel randlos
(Padding/Margins 0). Zusätzlich wird die Preview-View per `outlineProvider`/`clipToOutline` auf
den eingeschriebenen Kreis geclippt, der Fragment-Shader schreibt **premultiplied Alpha**
(`vec4(color*alpha, alpha)`, BlendFunc `GL_ONE, GL_ONE_MINUS_SRC_ALPHA`) und die Surface ist
`PixelFormat.TRANSLUCENT` mit `glClearColor(0,0,0,0)` – dadurch scheinen die Hintergrund-Flugzeuge
(`PlaneBackgroundView`) um die Kugel herum durch; nur die Kugel selbst verdeckt sie. Es gibt also
keinen schwarzen quadratischen Rand mehr.
Sie ist um **45° gekippt**
(`GlobeRenderer.TILT_DEG`), sodass **Europa mittig** sichtbar ist (Bildmitte ≈ 45° N, 15° O;
geprüft von `GlobeRendererTiltTest`). Bewusst leichtgewichtig: GLES 2.0 ohne MSAA
(weicher Rand im Fragment-Shader), `RENDERMODE_WHEN_DIRTY` mit `requestRender()` nur während
der Drehung, Framerate auf ~20 fps gedeckelt (`GlobeRenderer.FRAME_INTERVAL_MS`), Textur max.
2048×1024. Die Ländergrenzen sind in die Textur gebaked
(`assets/globe/earth_2048.png`, erzeugt von `tools/build_globe_texture.py` aus
`country_shapes.bin`) – Freiräume zwischen Ländern sind damit unmöglich. Lebenszyklus:
die View pausiert den GL-Thread selbst bei detach/GONE/Fenster-unsichtbar, `FirstFragment`
leitet zusätzlich `hostPause`/`hostResume` aus onPause/onResume weiter; Tap geht über
`GlobePreviewView.TapListener` an `FirstFragment.openTile("globe")`. Ohne GLES2 auf dem Gerät
zeigt die Kachel stattdessen das Icon (`glSupported`). Geprüft von `GlobeSphereTest` und
`GlobeTextureAssetTest`.

**Eine wiederverwendbare Kugel-Komponente** zeichnet überall dieselbe Weltkugel:
`GlobeView` (Canvas, orthografische Projektion über `GeoMath.Globe`, Umrisse als
Einheitsvektoren via `CountryShapes.Country.unitRings`). Der Pfadaufbau läuft auf einem
Hintergrund-Thread, der Zeichen-Thread malt nur den zuletzt fertigen Zustand – Drehen per
Finger mit Fling-Nachlauf, Pinch- und Doppeltipp-Zoom, programmatisch `zoomTo`/`resetToWorld`.
Land + Grenzen immer, Flughafen-**Badges mit Dreilettercodes wie auf der Weltkarte**
(undurchsichtige Pill in der **Primärfarbe** des aktiven Schemas — auf der Kugel-Seite über
`setPointColor(AirlineSchemes.primaryColor(...))` gesetzt —,
weißer Ring, Kontrasttext, in der Vollansicht **kein Punkt** darunter; die Dashboard-Kachel
nutzt inzwischen die separate GL-Preview (`GlobePreviewView`, siehe oben) und zeichnet gar
keine Badges;
stark vernetzte zuletzt oben via `connections`, damit Hubs bei Überlappung oben liegen).
Tippt man einen Code an, treten die nicht mit ihm verbundenen gräulich zurück und werden stark
gedimmt (`Content.reached` über `MapSelection.connected`, Deckkraft `MUTED_BADGE_*_ALPHA`), die
verbundenen werden fett betont und liegen in der Zeichenreihenfolge über allen anderen
(gräulich → betont → ausgewählt), der ausgewählte bekommt einen Akzent-Außenrahmen.
**Einheitliche Karten-Farbregel für alle Karten der App** (Weltkugel, 2D-Weltkarte,
`RouteMiniMapView`, `CountryRouteMapView`, `LayoverCountryMapView`): Dreilettercode-Badges /
Flughafenpunkte immer in der **Primärfarbe** des aktiven Schemas
(`AirlineSchemes.primaryColor`), Flugrouten, Spuren und Flugzeuge immer in der
**Akzentfarbe** (`AirlineSchemes.accentColor`, bei LH `#FF996800`). **Beschriftungsstufen je Zoom** (`GlobeView.labelTier`, Zoom-Knopf =
Faktor 1,6): ab ca. 3× Plus (Maßstab erstmals 500 km, `ZOOM_COUNTRY_LABELS`) Ländernamen
(`CountryShapes.Country.nameDe/nameEn` am Label-Anker, große Länder zuerst) und Hauptstädte
(**unterstrichen** wie auf der Weltkarte); ab ca. 5× Plus (`ZOOM_CITIES`, Maßstab ~1.250 km)
zusätzlich die größten Städte (Rang 0); ab ca. 7× Plus (Maßstab ~160 km,
`ZOOM_MORE_CITIES`) **alle Großstädte des Assets (Rang bis 3)** – nur die
tatsächlich auf dem Bildschirm liegenden zählen gegen `CITY_LABEL_MAX_MORE`. Kollision
über `LabelCollision` (die Badge-Flächen sind reserviert, max. 3 Ausweichzeilen), getestet
in `GlobeViewTest`. Zeichenreihenfolge in `onDraw`: erst Länder-/Städtenamen (Badge-Flächen in
der Kollision reserviert), dann die Routen (und die Layover-Spuren während der Animation), zuletzt
die Badges obendrauf — die Dreilettercodes liegen also über allem, auch über den Routen (wie die
Quelle der Linie, ohne Punkt darunter).
`GlobeView.metersPerPixel(centerLatRad, radiusPx)` liefert den Maßstab (getestet in
`GlobeViewTest`). Bisher genutzt von der Kachel und der Seite; die Rubbelkarte
(`RubbelkarteView`) bleibt vorerst unverändert und kann später auf `GlobeView` migrieren.
 damit das Drehen in der kleinen Kachel flüssig bleibt, dezimiert `GlobeView` im
Vorschau-Modus (nicht interaktiv) die Ringe auf `PREVIEW_RING_POINTS` bzw. Routen auf
`PREVIEW_ROUTE_POINTS` Punkte, merged Land/Routen/Punkte in je einen Path (ein
`drawPath` statt hunderter Aufrufe) und cached den Schatten-Shader. Die Eigendrehung
der Kachel läuft im VSync-Takt (`postOnAnimation`/Choreographer statt festem 33-ms-Timer),
und `scheduleRebuild` merkt sich während eines laufenden Aufbaus einen Nachbau
(`rebuildPending`) – sonst gingen Drehwinkel verloren und die Kugel ruckelte. Im
interaktiven Modus werden die Ringe außerdem zoom-abhängig dezimiert
(`GeoMath.ringPointBudget`, ~2 px Punktabstand, globales Kontingent `MAX_BUILD_POINTS`)
und Länder ganz auf der Rückseite oder ganz außerhalb des Bildschirms vorher
ausgeblendet; dasselbe macht `RubbelkarteView` (`ganzHinten`/`dezimiereRinge`).
Wichtig für korrekte Flächen: Die Dezimierung arbeitet mit **Douglas-Peucker in
entrollten lon/lat-Koordinaten** bei bildschirmbezogener Toleranz
(`GeoMath.decimateUnitsDp`/`decimateUnitsSafe`, epsRad = spacingPx/radius → Fehler
höchstens ~2 px). Eine gleichmäßige Schritt-Dezimierung erzeugte lange Sehnen quer
durch konkave Länder (sichtbare Fehlflächen mit geraden Kanten, z. B. Mali/Oman).
Zusätzlich selbstschnittfrei (`selfIntersects` – bei einer Schlaufe bleibt mehr
Detail erhalten), denn eine Figuren-acht im Ring würde bei der Füllung ein Loch in
die Länderfläche reißen. **Gemeinsame Grenzen lückenlos** (`tools/build_country_shapes.py`
`compute_shared_keys` + `CountryShapes.Country.sharedMasks` / `StateShapes.State.sharedMasks`):
Natural Earth speichert gemeinsame Grenzen bit-identisch in beiden Ländern; der Builder zählt
die Vertices (1/1440°-int32-Schlüssel) über alle Länder/Staaten und fügt die in ≥2 Einheiten
vorkommenden nach der Dezimierung wieder ein (`merged_keys`), und der Parser baut pro Ring eine
`sharedMasks`-Maske. Die Runtime-Dezimierung (`GeoMath.decimateUnitsSafe(units, eps, forceKeep)`)
hält diese Punkte fest – sonst würde DP die gemeinsame Grenze in jedem Land anders vereinfachen
und zwischen den Länderflächen klafften Lücken bzw. die Grenzlinie käme doppelt mit Versatz
(beobachtet z. B. DE/PL, BR/AR). Getestet in `CountryShapesTest.sharedMasks_…`,
`StateShapesTest.sharedMasks_…` und `GeoMathDecimateTest.decimateUnitsSafe_forceKeep…`. Das globale Kontingent `MAX_BUILD_POINTS` wird bei
Überschreitung über die Toleranz für ALLE Ringe skaliert (nie einzelne Länder auf
wenige Punkte drücken). Das Bildschirm-Culling projiziert die Bounding-Box-**Ecken**, weil die
Projektion nahe am Horizont stärker dehnt als `diagRad*radius` – sonst würde ein
Land am Rand abgeschnitten (`GlobeView.build`). Die Landfüllung zeichnet `GlobeView`
interaktiv **pro Ring einen eigenen Pfad** (`Built.landPaths`, nur die Kachel-Vorschau
nimmt den gemergten Pfad): Die Horizont-Randslivers verschiedener Ringe überlappen
sich am Kugelrand, und in einem gemergten Pfad löscht die Füllregel die Überlappung
gegenseitig aus (Löcher am Rand bei Weitwinkel). `RubbelkarteView` füllt pro Land mit
**WINDING** (Default): Enklaven-Lochringe sind gegenläufig orientiert und bleiben Löcher,
Randslivers gleicher Orientierung addieren sich statt zu löschen. Die Horizontbögen
(`appendHorizonArc`) werden mit **pixelbasierter** Schrittweite gezeichnet (~2 dp),
sonst ist der Kugelrand bei großer Kugel eckig. Beim Punkt-Kontingent
(`MAX_BUILD_POINTS`) wird **proportional über alle Ringe skaliert**
(`MIN_RING_POINTS` als Untergrenze) – nie einzelne Länder (alphabetisch spät wie
TR/SD) auf 4 Punkte zwingen, das ergäbe Trapezoide statt Umriss. Getestet in
`GeoMathDecimateTest`. Zoom-Max
`ZOOM_MAX` = 280 (kurze Bildschirmseite ≈ 50 km am Äquator); Routenbögen haben 96
Punkte (`GlobeRoutes.arcUnits`).

**Routenbogen (GlobeView):** werden per **Winkel-Subsampling** dezimiert
(`GeoMath.subsampleUnitsMaxSegment`, max. Segmentwinkel = clamp(epsRad, 0.02, 0.25),
pro Bogen gecacht in `GlobeView.arcCache`) – nicht per Douglas-Peucker: DP erzeugt
Sehnen bis sqrt(8·eps) (am Rand der Kachel bis ~36°), die sichtbar durchs Land
schneiden statt dem Kugelrand zu folgen (Glitch in der Dashboard-Kachel). Interaktiv
zeichnet `GlobeView` Füllung und Grenze pro Land aus demselben Pfad (`Built.landPaths`,
`landStroke` nur in der Kachel-Vorschau) – spart eine komplette Punkt-Kopie pro Bild.

**Pfad-Aufbau ohne Mehrfach-Kopien:** Pro Drehwinkel wird jeder Punkt nur EINMAL
nativ in den Ziel-Pfad geschrieben: `GlobeView.appendRingPath` hängt Ringe direkt an
den Land-Pfad an (pro Land einer, `Built.landPaths`, WINDING) und Routen direkt an
`routePath`; `RubbelkarteView.globeRings` schreibt ebenso direkt in den Land-Pfad
(kein `runPath`-Zwischenpuffer mehr). **Nie alle Länder in einen globalen Pfad
mergen**: Am Horizont überlappen sich die Rand-Slivers benachbarter Länder, und
gegenläufig orientierte Slivers löschen sich bei WINDING in einem globalen Pfad
gegenseitig aus (Löcher am Kugelrand, z. B. Kanada/Alaska – in der Python-Emulation
verifiziert). Pro Land heben sich nur die eigenen Enklaven-Lochringe auf.
measureText pro Beschriftung pro Bild ist über einen ConcurrentHashMap-Cache
(`cachedTextWidth`) gecacht, ebenso die vorsortierten Länder/Städte in
`GlobeView.Content`.

**Flüssigkeit beim Drehen (GlobeView + RubbelkarteView):** Die teuerste Stelle pro
Neuaufbau war die Douglas-Peucker-Dekomierung aller sichtbaren Ringe – bei jedem
Frame der Drehung komplett neu gerechnet, obwohl sich weder Ring noch Toleranz
ändert. Beide Views cachen die dezimierten Ringe deshalb je Ring (IdentityHashMap)
und quantisierter Toleranzstufe (`epsBucket`, Faktor ~1,19; `DECIMATE_CACHE_MAX_POINTS`
~400k Punkte, dann Cache-Reset). Während einer Bewegung (Finger/Fling/Eigendrehung)
laufen außerdem niedriger LOD (`gestureActive`/`autoRotateActive`: 4 dp statt 2 dp
Toleranz, Kontingent `MAX_BUILD_POINTS_GESTURE` = 120k statt `MAX_BUILD_POINTS` =
200k); nach Ende der Bewegung wird mit voller Qualität nachgebaut. In der
Kachel-Vorschau wird die Landfüllung als ein gemergter Pfad gezeichnet
(`Built.landPreview`) und die pro-Land-Pfade (`Built.landPaths`) werden gar nicht
erst aufgebaut; interaktiv füllt `GlobeView` pro Land einen eigenen Pfad (WINDING).

Ein Tipp auf die Kachel öffnet die Seite `nav_globe` (`GlobeFragment`, `fragment_globe.xml`,
Action `action_dashboard_to_globe`; `MainActivity` blendet wie bei der Weltkarte die
Navigationsleiste aus): große bedienbare Kugel mit allen Flugverbindungen – **wie die
Weltkarte** mit Dreilettercodes, gleichem Filter-Dialog (`sheet_map_filter.xml`,
gemeinsames `MapFilter` in `MapFilter.kt`), gleichen Knöpfen (Zurück, Filter, Filter-Reset,
Zoom +/−/Reset; der **Filter-Reset-Knopf sitzt unter dem Filter-Knopf** (vertikale Spalte
`filter_buttons`) und trägt das klare X-Symbol `ic_filter_reset`) und der Layover-Animation
(`LayoverAnimation`, Spuren-Knopf `btn_layover_trails` mit Hinweis-Popup; während der
Animation sind die statischen Linien ausgeblendet, `GlobeView` zeichnet die Spuren/Flugzeuge
selbst). Die **Stats-Karte sitzt mittig oben, vertikal zentriert zu den 48-dp-Knöpfen**
(`alignStatsCardToButtons`), der **Maßstab unten links mit fixierter linker Kante bündig zum
Zurück-Pfeil (8 dp), wächst nach rechts, ohne Hintergrund-Box**, auf Höhe des untersten
Zoom-Knopfes rechts (`GlobeScaleBarView`, `scale_bar`, folgt dem Kugel-Zoom über
`onStateChanged`).

**2D/3D-Wechsel:** Unter dem Reset-Knopf der Kugel-Seite liegt der Text-Knopf **„2D“**
(`btn_toggle_2d`, `action_globe_to_world_map`): Er öffnet die bekannte 2D-Weltkarte
(`nav_world_map`) **immer im Querformat** (`MapFilter.ARG_FORCE_LANDSCAPE` →
`SCREEN_ORIENTATION_SENSOR_LANDSCAPE`) und übergibt den aktiven Filter
(`MapFilter.writeTo`/`fromBundle`). Auf der 2D-Karte steht unter dem Reset-Knopf der Knopf
**„3D“** (`btn_toggle_3d`, `action_world_map_to_globe`) und führt zurück zur
Kugel – ebenfalls mit Filterübergabe. Einen Orientierungs-Knopf gibt es auf der 2D-Karte
nicht mehr (`btn_rotate` entfernt; die 2D-Karte ist über die Kugel sowieso immer im
Querformat). Beim 2D/3D-Wechsel dreht die Activity wegen `forceLandscape` ggf. das Display
(Manifest ohne `configChanges` → Recreate); `GlobeView.scheduleRebuild` fängt die dabei
mögliche `RejectedExecutionException` ab.
Laden darf kurz dauern: bis dahin liegt `loading_overlay` über der Kugel. Tippen auf einen
Flughafen-Punkt wählt ihn aus (`MapSelection.touches`) und zeigt die Stats-Karte mit
„Einträge anzeigen“ (`action_globe_to_entries` mit `airportFilter`). Routenberechnung
getestet in `GlobeRoutesTest`.

**3D-Detailkugel (WorldWindKotlin):** Der Tap auf die Dashboard-Preview-Kugel öffnet
`nav_globe_ww` (`GlobeWorldWindFragment`, `fragment_globe_worldwind.xml`, Action
`action_dashboard_to_globe` zeigt darauf; `MainActivity` blendet wie bei `nav_globe` die
Navigationsleiste aus). Basis ist `earth.worldwind:worldwind-android:2.0.0` (Apache-2.0,
gepinnt in `gradle/libs.versions.toml` — ab 2.0.3 ist die Lib mit Kotlin 2.4 gebaut, deren
Metadaten der AGP-9.4-Compiler (Kotlin 2.2.0) nicht lesen kann; 2.0.0 nutzt Kotlin 2.3).
Oberflaechentextur der Detailansicht ist die **reine Ozean-Variante**
`assets/globe/earth_2048_plain.png` (`tools/build_globe_texture.py` schreibt beide Varianten;
Land und gebakte Grenzen waeren beim Zoomen verpixelt und wuerden von den Vektorlinien
abweichen) — die Preview nutzt `earth_2048.png` mit Land + gebakten Grenzen, weil sie klein
bleibt und keine Vektoren zeichnet. In der Detailansicht kommen Land und Grenzen vollstaendig
als Vektoren (siehe naechster Absatz), damit Kueste und Grenzlinie auf jeder Zoomstufe
deckungsgleich und gestochen scharf sind.
Dazu `coreLibraryDesugaring` mit `desugar_jdk_libs:2.1.5` (von WWK verlangt) und
`tools:replace="android:allowBackup"` im Manifest (Konflikt mit der WWK-Transitiven
mil-sym-android). WWK 2.0 nutzt `Angle`-Value-Classen für Winkel (`Angle.fromDegrees`),
`Sector(minLat, maxLat, minLon, maxLon)` und `ShapeAttributes`-Properties mit `is`-Prefix
(`isDrawInterior` …). Inhalt: die Ozean-Textur als `SurfaceImage`
über `Sector(Angle.NEG90, Angle.POS90, Angle.NEG180, Angle.POS180)`, darüber die
**Land-Polygone und Ländergrenzen als Vektoren direkt aus `country_shapes.bin`**
(`GlobeWorldWindShapes.kt` + reine Geometrie in `GlobeCountryGeometry.kt`, im
Lade-Thread gebaut, dann als `RenderableLayer` auf dem UI-Thread eingehängt) —
NICHT über GeoJSON-Assets: zwei GeoJSON-Dateien (9 MiB Text) haben den Heap beim
Parsen plus ersten Frame über das Wachstums-Limit getrieben (OutOfMemoryError in
`Path.makeDrawable`, Crash ca. 10–20 s nach dem Öffnen). Aus dem Binärformat
(2 MiB, wird von Rubbelkarte/2D-Karte ohnehin gecacht) bekommt jedes Land: Land
pro Polygon (Aussenringe nach **CCW normalisiert** — in `country_shapes.bin` sind
sie CW, Enklaven wie Lesotho als **Interior-Ringe (CW)** via `Polygon.addBoundary`;
Datumslinien-Kreuzung (nur Antarktis) gesplittet und entlang des Meridians
geschlossen) und die Grenzen pro Ring als `Path` (an der Datumslinie gesplittet,
Segmente > 100 km gekappt). Land und Grenzen teilen dieselben Vertices, damit
Landkante und Grenzlinie deckungsgleich liegen. Höhe 0 mit `altitudeMode =
CLAMP_TO_GROUND` und `isFollowTerrain = true` = **Surface-Shapes**: WWK tessellert
sie im lat/lon-Raum mit eigenem Antimeridian/Pole-Splitter (robust für sehr große
Länder) und mit Surface-LoD (bei Weitwinkel automatisch weniger Punkte pro Frame —
Performance, besonders im Emulator mit SwiftShader; beim Zoomen volle Auflösung).
Sie zeichnen in derselben SURFACE-Gruppe wie die Ozean-Textur (`SurfaceImage`,
zOrder 0) mit `zOrder = 0.5` (Land) bzw. `1.0` (Grenzen) — sauber über der Textur,
deterministisch ohne Z-Fighting; Land gefüllt in `LAND_COLOR` 0xFF42586E = LAND
(66,88,110) der Textur-Palette, Grenzen `outlineWidth = 1.5f` (~2 px) in
`BORDER_COLOR` 0xFFC9DDF0, und die
Flugverbindungen als `Path`-Renderables
(`PathType.GREAT_CIRCLE`, Akzentfarbe, 5 km über Grund) — gerechnet aus
`DashboardStats.dashboardEntries` über
`GlobeRoutes.compute` auf einem Hintergrund-Thread; Flughäfen als Dreilettercode-**Badges**
(`Placemark` mit pro Code gezeichneter Pill-Bitmap: Primärfarbe, weisser Ring, Kontrasttext;
`imageScaleX/Y = 1.0` = natürliche Bitmap-px, gecacht in `badgeCache` je Code+Modus). Die Badges
sind **kompakter** als auf der 2D-Karte (Text 10 dp, `BADGE_TEXT_DP`), weil die Detailseite alle
angeflogenen Flughäfen auf einmal zeigt, und liegen **immer über den Fluglinien**: `isAlwaysOnTop`
zeichnet die Badges nach allen Routen (WWK sortiert Shape-Drawables sonst nach Kameradistanz) und
die Label-Höhe 6 km > Routen-Höhe 5 km (`LABEL_ALTITUDE_M`/`ROUTE_ALTITUDE_M`) gewinnt den
Depth-Test – die sichtbare Pill überdeckt so jede Linie. Bei Überlappung liegen
Badges mit **mehr Verbindungen oben** (Einfügereihenfolge aufsteigend nach Vernetzungsgrad,
gedimmt → normal → ausgewählter zuletzt, wie auf der Canvas-Kugel; bei `isAlwaysOnTop` entscheidet
die Einfügung, weil alle dieselbe Sortdistanz 0 tragen).
Grenzen: WWK extrudiert Linien als Triangle-Strips in Pixeln (`outlineWidth + 0.5`),
deshalb `outlineWidth = 1.5f` (~2 px) in deckendem Hellblau (`BORDER_COLOR` 0xFFC9DDF0);
Routen `outlineWidth = 3.0f` (~3.5 px). Land-Polygone: `isDrawInterior = true`,
`interiorColor = LAND_COLOR`, `isDrawOutline = false`, `CLAMP_TO_GROUND` (Surface-Shape,
Höhe 0, zOrder 0.5) — in der SURFACE-Gruppe über der Ozean-Textur (zOrder 0), unter den
Grenzen (zOrder 1.0).
Anfangsansicht wie die Preview: **Äquator mittig** (Kamera-Breite 0°),
Homebase-Länge zentriert, Kugel füllt die Bildschirmbreite bis auf 16 dp Rand je Seite
(`fitToWidthIfNeeded`). Zoom-Knöpfe teilen/multiplizieren die Kamerahöhe um 1.6 (wie die alte
Kugel), Reset stellt die Anfangsansicht wieder her. Reiner Tap auf die Kugel zoomt **nicht**:
`NoTapZoomController` (Subklasse von `BasicWorldWindowController`) stellt die Kamera bei Tap
ohne Fingerweg (< 10 px, nie Multitouch) aus dem Snapshot von ACTION_DOWN wieder her und
cancelt laufende goTo-Animationen; derselbe Tap meldet sich über `onTap` ans Fragment, das per
`worldWindow.pickAsync` den getroffenen Badge auflöst (`pickDelegate` = Dreilettercode) und den
Flughafen **auswählt** (erneuter Tap hebt auf): nur seine Verbindungen bleiben als Linien stehen
(`MapSelection.touches`), die nicht verbundenen Badges werden **stark gedimmt**
(`BadgeMode.MUTED`, Deckkraft wie `MUTED_BADGE_*_ALPHA` auf der Canvas-Kugel), der ausgewählte
bekommt einen **Akzent-Rahmen** (`BadgeMode.SELECTED`), die Stats-Karte zählt nur seine Flüge
(`world_map_filter_stats`). Gleiche Knöpfe wie die alte Kugelseite
(`fragment_globe_worldwind.xml`: Zurück, Filter + Filter-Reset, Zoom +/−/Reset, 2D-Wechsel
über `action_globe_ww_to_world_map`), gleicher Filter-Dialog via `MapFilterSheet`
(`sheet_map_filter.xml`), Stats-Karte oben mittig („x Flüge · y Routen · z Flughäfen"),
Insets wie bei `GlobeFragment.applyInsets` (Zurück/Filter unter die Statusleiste).
Gesten (Drehen/Zoomen) macht der eingebaute `BasicWorldWindowController`. Lebenszyklus:
Fragment ruft `worldWindow.onPause()`/`onResume()` in onPause/onResume. Assets geprüft von
`GlobeTextureAssetTest` (Texturen); die Vektor-Geometrie kommt aus `country_shapes.bin`
(geprüft von `CountryShapesTest` und `GlobeCountryGeometryTest`).
**Ladebildschirm:** `loading_overlay` deckt die Kugel ab, bis alles geladen und gecacht ist:
Textur (`detailTextureBitmap`), Land/Grenzen (`GlobeWorldWindShapes` aus
`country_shapes.bin` via `CountryShapes.load`) sowie Routen/Badges werden im
Hintergrund-Thread gebaut; erst danach hängt `render()` auf dem UI-Thread die fertigen
Layer ein und ruft `requestRedraw()` (View-Zugriff nur auf dem UI-Thread, sonst
`CalledFromWrongThreadException`). Ausgeblendet wird das Overlay in `maybeHideLoading()`
aber erst, wenn `bordersReady` gesetzt ist UND das erste **sichtbare** Frame mit Land und
Grenzen tatsächlich präsentiert wurde: Dazu dienen drei Warm-up-Runden
(`warmUpGlobe()`: `requestRedraw()` + `worldWindow.pickAsync(1f,1f).await()` x3, nach einem
Warten auf den Viewport – ohne Surface liefert `pickAsync` sofort ein fertiges Deferred).
Ein Pick rendert ein komplettes Frame inkl. der Land-Polygone und Grenz-Pfade auf dem
GL-Thread und lädt dabei die Puffer hoch, aber sein Deferred kompletiert in
`Frame.recycle()` noch VOR dem sichtbaren Frame im selben `onDrawFrame`; der GL-Thread
arbeitet `onDrawFrame` strikt sequentiell ab, sodass erst nach der dritten Runde das
sichtbare Frame mit Land+Grenzen garantiert gezeichnet und via swapBuffers getauscht ist.
Das erste Frame mit allen Vektor-Daten ist teuer (einmalige Tessellation/Puffer-Uploads +
Rasterung, im Emulator mit SwiftShader Sekunden), und ohne Warm-up sähe man nach dem Laden
die Kugel ohne Grenzen, während das Frame noch zeichnet. So erscheinen die Grenzen nicht
mehr nach und nach, sondern komplett auf einen Schlag. **Absturzhärtung:** Alle
Hintergrund-Arbeit fängt `Throwable` (nicht nur `Exception`) — ein `OutOfMemoryError` im
Lade-Thread darf die App nicht über den Default-UncaughtExceptionHandler abstürzen lassen;
im Lade-Thread rendert der Catch-Block stattdessen ein leeres `GlobeRoutes.Result`, damit
das Lade-Overlay nicht stehen bleibt. Auch `onGlobeTap` und das Warm-up sind komplett in
`try/catch (Throwable)` gewickelt.

Die Dashboard-Preview (`GlobePreviewView`) richtet ihre Anfangsdrehung auf die **Homebase**
aus (`setFocusLongitude`, Drehwinkel 90° − lon; `FirstFragment` liest `Homebase.current` +
`AirportData.location`) und zeichnet zusätzlich die gefilterten Routen als Linien in der
Akzentfarbe und die Airports als **weisse Punkte** (`setFlightData` mit
`GlobeRoutes.compute` aus `FirstFragment.refresh`, im Snapshot gecacht; GL_LINES/GL_POINTS
mit `OVERLAY_RADIUS` 1.004 gegen Z-Fighting, Linien-/Punktbreite an
`GL_ALIASED_*_RANGE` des Geräts geclampt). Die Textur liegt um **180° in der Länge versetzt**
(equirektangular, u = meshLon/360 mit u = 0 = −180°), deshalb werden Routen/Punkte vor dem
Einzeichnen ins Mesh um 180° gedreht (`GlobeSphere.offsetLon180`/`airportUnit`, x/y negiert) –
sonst erschienen die Linien auf der gegenüberliegenden Erdhälfte. Drehrichtung: gegen den
Uhrzeigersinn (`rotationRad -= speed * dt` in `GlobeRenderer.onDrawFrame`).

## Weltkarte – Layover-Animation und Filter-Zurücksetzen

Unten links auf der Weltkarte sitzt ein **Maßstab** (`ScaleBarOverlay` aus `ScaleBar.kt`, in
`WorldMapFragment.buildOverlays` als letztes Overlay eingehängt, damit es oben liegt): eine Linie
mit Endstrichen und der Entfernung, die sie abdeckt. Die Länge wird bei jedem Zeichnen aus dem
aktuellen Zoom neu gewählt und ändert sich so mit dem Zoomen mit. Der linke Rand liegt bei 16 dp
(wie die Buttons); der untere Rand (`bottomInsetPx`) wird in `updateScaleBarInset` gesetzt und
liegt **über der Stats-Karte** („x Flüge · y Routen · z Flughäfen"), sobald diese sichtbar ist –
sonst verdeckt sie den Balken auf schmalen Bildschirmen; ohne Karte genügt der Abstand zur
Systemleiste (`applyInsets`).

Auf der Weltkarte (`WorldMapFragment`) startet mit dem Filter Layover = „Ja" eine Animation: Vom
Flughafen mit den meisten Layover-Abflügen (der Hub) starten kleine Flugzeuge (Icon `ic_flight`) in
Richtung jedes Layover-Ziels und ziehen eine nach vorn kräftiger werdende Spur hinter sich her
(`LinearGradient` von durchsichtig zur Akzentfarbe). Sind die Flugzeuge angekommen, bleiben die
Spuren nur noch kurz stehen und blenden sich dann aus - nur die Dreilettercodes der Ziele
bleiben sichtbar. Solange der Animationsplan aktiv ist, werden **keine** statischen Routenlinien
gezeichnet: Mit Layover = „Ja" bestehen die gefilterten Linien nur aus Layover-Strecken (auch
Rückflüge und Anschlussflüge, die nicht am Hub starten), und eine statische Linie wäre schon vor
der Animation sichtbar und ginge nach ihr nicht weg. Ein Knopf linksbündig am linken Rand auf
Höhe des Hineinzoomen-Knopfes (`btn_layover_trails`, `ic_route_lines`; die Höhe wird nach dem
Layout per `alignLayoverButtonToZoomIn` auf die Oberkante von `btn_zoom_in` gesetzt) blendet die
Spuren **dauerhaft** ein, ohne die Animation erneut abzuspielen (`LayoverOverlay.staticTrails`:
volle Linien, kein Flugzeug, Takt gestoppt). Der Knopf erscheint erst, wenn die Animation
durchgelaufen ist (der Takt blendet ihn am Ende ein); beim Einblenden zeigt ein kurzes Popup
rechts neben dem Knopf dessen Funktion – die Blase ist rechts gerundet und läuft an der linken
Kante (zum Knopf hin) in eine Pfeilspitze aus – und blendet sich nach 3 s wieder aus
(`LAYOVER_HINT_MS`). Die reine Planung (Hub-Wahl,
Zielmenge, Flugzeiten, Phasen) steht ohne Android-Abhängigkeiten in `LayoverAnimation.kt` (geprüft
von `LayoverAnimationTest`), das Zeichnen in der inneren Klasse `LayoverOverlay` des
`WorldMapFragment`; ein `postDelayed`-Lauf stößt nur rund `LAYOVER_FRAME_MS` (etwa 30 Bilder pro
Sekunde) ein Neuzeichnen an, die Position kommt aus der Uhr. Die Animation pausiert mit `onPause` und
`onWindowVisibilityChanged` und schweigt, wenn der Nutzer Systemanimationen abgeschaltet hat
(`Settings.Global.ANIMATOR_DURATION_SCALE` = 0).

Der Knopf zum Zurücksetzen des Filters (`btn_filter_reset`, Pfeil zurück) sitzt oben rechts **links
neben** dem Filterknopf und ist nur sichtbar, solange ein Filter aktiv ist; ein Tipp darauf setzt den
Filter zurück (`activeMapFilter = MapFilter()` samt `applyFilters()`).

Die Zoom-Knopfspalte (`map_controls`) trägt klassisch **Hineinzoomen als Plus** (`btn_zoom_in`,
`ic_add`) und **Herauszoomen als Minus** (`btn_zoom_out`, `ic_remove`). Der dritte Knopf
(`btn_reset`) setzt die Karte auf die Standardansicht zurück und zeigt dazu statisch den
**Doppelpfeil nach außen** (`ic_zoom_out_expand`) – er zoomt auf die Übersicht heraus.

Die Weltkarte hat **keine schwebende Navigationsleiste** (`MainActivity` blendet sie aus) und
`MainActivity` setzt deshalb kein `contentHost`-Padding-Top für sie. Stattdessen wendet
`WorldMapFragment` die Systemleisten-Insets selbst an (`applyInsets`): die oberen Buttons
(`btn_back` links, `btn_filter` und `btn_filter_reset` rechts) bekommen `statusBars.top` plus
20 dp als oberen Margin, die Stats-Karte und die Zoom-Knopfspalte (`map_controls`)
`systemBars.bottom` als unteren. Die Insets kommen dabei **nicht** über den
`ViewCompat.setOnApplyWindowInsetsListener` des Fragments an – `MainActivity` konsumiert sie auf
der Wurzelansicht (`WindowInsetsCompat.CONSUMED`), die Auslieferung stoppt dort. Das Fragment liest
sie deshalb zusätzlich direkt über `ViewCompat.getRootWindowInsets` in `doOnLayout` (erstes Layout
und jede Änderung, z. B. Drehung); `applyInsets` ändert die Margins nur bei tatsächlicher Änderung,
damit daraus keine Layoutschleife entsteht. Der Zurückbutton (`btn_back`) navigiert per
`findNavController().navigateUp()` zurück.

## Seite „Fluggesellschaften"

Die Kachel *Fluggesellschaften* öffnet `AirlinesFragment` (`fragment_airlines.xml`), nicht mehr
`TileDetailFragment`: eine Rangliste im Aufbau der Reisebuddy-Liste (`item_airline.xml` +
`AirlineAdapter` mit `RankBadgeView` und `VisitedCountryBarView`), absteigend nach Flugzahl, der
Balken gemessen am Maximum der ungefilterten Liste. Der Hintergrundbalken ist ein direktes Kind
der Zeilenwurzel und reicht dadurch bis kurz vor den rechten Bildschirmrand – hinter Flugzahl und
Pfeil hindurch (`layout_marginStart` 72 dp: 20 dp Zeilenrand + 36 dp Rangzeichen + 10 dp + 6 dp
Abstand).
Hat die Spitzen-Airline mehr als dreimal so viele Flüge wie die zweithäufigste, überragt ihr
Balken den rechten Rand (Anteil über 1) und die übrigen messen sich an der zweithöchsten Zahl
(`AirlineAdapter.submit(list, maxFlights, secondMaxFlights, ranks)`). Der Balken trägt zusätzlich
`layout_marginEnd` 8 dp, damit der längste Balken (bei Überhang der Zweite) nur wenig Abstand zum
rechten Bildschirmrand hält, während der Überhang der Spitzen-Airline unverändert über den Rand
hinausreicht. Oben rechts im Kopf sitzt eine Lupe wie bei
den Flughäfen: Sie klappt ein Suchfeld aus, das im gesamten Katalog (`AirlineCatalog.search` über
`assets/airlines/airlines.json`) nach IATA-Code, ICAO-Code und Name sucht - "LH", "DLH" und
"Lufthansa" finden dieselbe Airline. Auch nie geflogene Airlines erscheinen dann mit 0 Flügen.
Ein Tipp auf eine Zeile öffnet `AirlineDetailFragment` (`action_airlines_to_detail`); beim
Zurückkehren setzt die Liste an der gemerkten Scrollposition wieder auf (wie die Länderliste,
`savedScrollPosition` in `AirlinesFragment`).
In der Suche trägt das Rangzeichen keine Medaille, sondern den Rang der **ungefilterten Liste**
(`AirlineAdapter.showMedals` / `RankBadgeView.setRank(rank, showMedals)`; der Rang kommt über
`AirlineAdapter.submit` aus der Gesamtliste, eine nie geflogene Airline
trägt keinen Rang) - dasselbe gilt für die Suche der Reisebuddies (`TravelBuddyAdapter`) und der
Kacheln Layover, Flughäfen und Hangar (`BarChartView.setShowMedals`, Rang fest über
`BarChartView.Item.rank` aus der Gesamtliste; die Länderliste rechnet ihn ohnehin über
`VisitedCountries.rankOf` aus der kompletten Liste). Die Suchergebnisse werden also nie nach
ihrer Position in der Trefferliste neu durchnummeriert.

Geöffnet zeigt die Suche ein X statt der Lupe (`ic_close`, Beschriftung `search_clear_desc`): Ein
Tipp darauf löscht die Eingabe und schliesst das Feld. Dieselbe Konvention gilt auf der Seite
*Einträge* (`btnEntrySearch`) und der Länderliste (`btnVisitedCountriesSearch`), die schon immer so
gewechselt haben.

Die Logos liegen als webp unter `assets/airlines/liveries/`, benannt nach dem **ICAO-Code**
(`<ICAO>.webp`); das `file`-Feld in `airlines.json` zeigt darauf. Heruntergeladen werden sie
**nicht automatisch**: ICAO-Codes kollidieren (Wikidata führt „BER" sowohl für Air Berlin als auch
für Fly Air41 Airways; ein früherer Auto-Download legte deshalb das air41-Logo unter AB) und der
Katalog enthielt veraltete Einträge (SN stand auf dem Vorgänger-Code „DAT" von SN Brussels
Airlines, VL auf der 2016 aufgelösten Air VIA, 4Y auf Airbus France). Kuratiert werden die Logos
von Hand im Ordner `liveries_manual/` (Datei nach IATA-Code benannt, z. B. `SN.png`, siehe README
dort); `tools/sync_airline_logos.py` konvertiert sie nach `liveries/<ICAO>.webp` (max. 96 px
Höhe), trägt das `file`-Feld ein und prüft die gesamte Zuordnung (fehlende Dateien, nicht nach
ICAO benannte Dateien, Verwaiste). Quelle der Logos ist Wikimedia Commons (Public Domain).
`AirlineLogosAssetTest` prüft die Zuordnung.

Die Gruppierung läuft über `AirlineStats` (ohne Android, getestet in `AirlineStatsTest`): Ein
gespeicherter Airline-Text wird über `AirlineCatalog.resolve` auf den kanonischen IATA-Code
aufgelöst, "LH" und "DLH" landen in derselben Zeile; unbekannte Codes bleiben als eigener Rohtext
stehen. Wie bei den Reisebuddies zählt die Flugzahl jeden Eintrag, Distanz und Flugzeit dagegen
nur echte Flüge (kein Ground Transfer).

Die Detailseite (`fragment_airline_detail.xml`) zeigt oben mittig das Logo aus
`assets/airlines/liveries/` (`AirlineCatalog.loadLogo`, im Dark Mode aufgehellt wie in der
Eintragsliste; ohne Logo steht der Code gross wie auf der Flughafen-Detailseite), darunter Name
und die Codes ohne Beschriftung - IATA, ICAO, dahinter das Rufzeichen in geraden
Anführungszeichen (`LH · DLH · "Lufthansa"`, `AirlineFacts.displayCallsign` macht aus den
gespeicherten Grossbuchstaben die Wortschreibweise). Ist die Airline insolvent, trägt sie rechts
neben dem Logo einen roten, schrägen **„Insolvent"-Stempel** (`tv_airline_insolvent`,
`?attr/colorError` mit Rahmen aus `bg_airline_insolvent_stamp.xml`). Darunter folgt ein
**Foto** eines Fliegers in der Bemalung (Top 250, Wikimedia Commons, offline mitgeliefert in
`assets/airlines/photos/`: `<IATA>.webp` plus die Attribution aller Fotos in `photos.json` mit
Autor, Lizenz, Lizenz-URL und Quell-URL; die Fotos sind nach dem **IATA-Code** benannt, nicht
nach ICAO wie die Logos, weil IATA-Codes nicht kollidieren). Unter dem Bild steht die
Namensnennung `© Autor · Lizenz · Wikimedia Commons` (bei verkleinerten Bildern mit dem Zusatz
*bearbeitet*, `airline_photo_edited`); ein Tipp darauf öffnet die Commons-Dateiseite. Gibt es
kein Foto, bleibt die ganze Kachel weg (`AirlinePhotos` lädt Bilder und Attribution, begrenzter
`LruCache` wie bei `AirportSatellite`; die Kachel blendet sich sanft ein). **Airlines der
Lufthansa Group** (`group` in `airline_facts.json`) haben eine **Galerie** aus drei Fotos
(`<IATA>.webp`, `<IATA>_2.webp`, `<IATA>_3.webp`), die in der Kachel seitlich gewischt werden
(`ViewPager2` mit Punkten unter dem Bild, `AirlineDetailFragment`); die Credit-Zeile wechselt
mit der Seite. In `photos.json` steht pro Airline ein `photos`-Array, jede Datei mit eigener
Attribution und ihrem `file`-Feld. Erzeugt werden die Fotos von
`tools/build_airline_photos.py`: Die Top-250-Liste rechnet das Skript zur Laufzeit aus
`airline_facts.json` (aktiv, also ohne `dissolved`, mit Flottengröße, mit ICAO im Katalog,
absteigend nach Flotte). Quelle ist die Commons-API (Dateinamensraum); andere Foto-Seiten
(planespotters.net, airliners.net) verbieten das Kopieren. Erlaubt sind nur Lizenzen aus der
Whitelist Public Domain, CC0, CC BY und GFDL (nicht NC/ND); die Auswahl sucht Name +
„aircraft" (Katalogname, Fallback englischer Wikipedia-Titel für veraltete Namen wie EU),
filtert hart (JPEG/PNG, mindestens 1200×700 px, Querformat, Lizenz, bekannter Autor, Airline
in Titel oder Beschreibung, keine andere Airline im Titel, keine Nicht-Außenaufnahme wie
Modell/Cockpit/Kabine/Karte/Unfallfoto/Militär) und wertet (Name im Titel, Flugzeugtyp,
Breite, Seitenverhältnis, Lizenz, Abzüge für Nahaufnahme/Triebwerk/Sitze). Stark zählt das
**Aufnahmedatum** (EXIF, Ersatz Datum im Titel bzw. Upload-Datum): Fotos höchstens etwa drei
Jahre alt sollen gewinnen, damit die Bemalung so aktuell wie möglich ist. Das Einzelfoto zeigt
die **Standardlackierung auf einem Flaggschiff-Typ** (Sonderlackierungen wie Star Alliance oder
Retro werden dafür ausgeschlossen, nur als Fallback erlaubt); in der **Galerie** sind
Sonderlackierungen willkommen und werden bevorzugt. `--refresh` prüft die vorhandenen Fotos
und ersetzt sie nur durch nachweislich jüngere (das Datum der gespeicherten Fotos wird dazu
bei Commons nachgezogen). Die Galerie ergänzt das Skript im selben Lauf inkrementell
(`--no-gallery` schaltet sie ab): Airlines der Gruppe mit weniger als drei Fotos bekommen
weitere, unterschiedliche Treffer (ausgeschlossen sind die schon vorhandenen Quell-URLs und
Crop-Varianten desselben Fotos).
Für Airlines, bei denen die Suche nur falsche Treffer findet (Absturzkontext, Militär, fremde
Bemalung), steht `NO_PHOTO` im Skript – sie bekommen kein Foto, ein früherer Eintrag wird
entfernt. Fotos von Hand nachreichen geht wie bei den Logos über
`photos_manual/` im Repo-Root (`<IATA>.jpg` plus `<IATA>.json` mit der Attribution; manuelle
Dateien gewinnen gegen den Download, beim Entfernen wird der Eintrag bereinigt).
`AirlinePhotosAssetTest` prüft die Zuordnung (vorhandene webp-Dateien, vollständige
Attribution, erlaubte Lizenz, Mindestmaße, keine Verwaisten, Abgleich mit dem Katalog,
verschiedene Galerie-Fotos, drei Fotos je aktiver Lufthansa-Group-Airline). Dann
folgen die **allgemeinen Stammdaten**
über der Karte - unabhängig vom Logbuch, also auch für eine noch nie geflogene Airline: die
**Airlinegruppe** (über der Gründung, z. B. „Lufthansa Group" bei LH, „International Airlines
Group" bei BA), Gründung, darunter direkt der **Besitz** („Staatlich", „Aktiengesellschaft" oder
„Privat"), dann das **Insolvenzjahr** (wenn vorhanden), Sitz, Hubs, Flottengröße, Allianz und ein
**Wikipedia-Link** (Artikel der englischen Wikipedia, `AirlineFacts.wikiTitle` zeigt den
Artikelnamen; ein Tipp öffnet die Seite per `Intent.ACTION_VIEW` im Standardbrowser) als Zeilen
aus `item_airport_fact.xml` unter dem Abschnitt *Allgemein*. Zuletzt eine `RouteMiniMapView` wie
bei Reisebuddy mit allen Strecken der Airline, darunter die Zahl der Flüge und Strecken und der
Abschnitt *Deine Flüge* mit den **eigenen** Kenndaten (Flüge, erster/letzter Flug, Ziele, Distanz,
Flugzeit, Flugzeugtypen). Ganz unten auf der Seite, klein (`LabelSmall`), steht der
Quellennachweis der Stammdaten. Ein Tipp auf die Karte öffnet die Weltkarte mit voreingestelltem
Airline-Filter (`filterAirline`-Argument, eigener Filter `airline` in der Weltkarte samt Feld in
`sheet_map_filter.xml`; der Vergleich läuft über `AirlineStats.keyOf`, damit "LH" auch Einträge
mit "DLH" trifft).

Die Stammdaten liegen als Asset unter `assets/airlines/airline_facts.json`, Schlüssel ist der
IATA-Code. Erzeugt wird die Datei von `tools/build_airline_facts.py`: Gründung (P571), Insolvenz
(P576, frühestes Jahr), Sitz (P159, deutsch und englisch), Hubs (P113 als IATA-Code), Allianz
(P114) und Rufzeichen (P432) kommen aus Wikidata (CC0) über den SPARQL-Endpunkt, dazu der
`wiki`-Link aus dem englischen Sitelink des gewählten Eintrags; die Flottengröße kommt aus der
Wikipedia-Infobox (`Flottenstärke`/`fleet_size`, CC BY-SA 4.0 - daher der Quellennachweis ganz
unten auf der Detailseite). Ebenfalls aus Wikidata kommen die **Airlinegruppe** (`group`, der
Mutterkonzern P749 - staatliche Eigentümer wie „Government of Dubai" zählen nicht als Gruppe,
ebenso wenig fachfremde Typen wie eine Bank; bei mehreren Eltern gewinnt der Konzern, den
mehrere Katalog-Airlines tragen, dann „Group"/„Holdings" im Namen) und der **Besitz**
(`ownership`: `state`, wenn ein Staat, Emirat oder Staatsfonds Eigentümer ist (P127/P31) oder
die Airline ein „state-owned enterprise" ist, sonst `public`, wenn Airline oder Eigentümer
börsennotiert sind, sonst `private` bei einem sonstigen Konzern-Eigentümer;
`AirlineFacts.ownershipLabelRes` übersetzt den Schlüssel in die App-Sprache). `AirlineFacts` lädt die Datei einmalig; die Hubs
werden als IATA-Codes gespeichert und über `AirportNames` als Städtenamen in der App-Sprache
angezeigt. Geprüft wird das Asset von `AirlineFactsTest`.

**Gemeinsame IATA-Codes (Varianten):** Mehrere Airlines können sich einen IATA-Code teilen –
der Katalog (`airlines.json`) hält dann mehrere Einträge mit demselben `iata`; `AirlineCatalog`
meldet den ersten Eintrag als kanonischen (`putIfAbsent`), alle über `variantsOf(iata)`. Auf der
Detailseite (`btn_airline_variant` in `fragment_airline_detail.xml`) erscheint dann oben ein
Auswahlmenü zwischen den Varianten; Stammdaten der Variante liegen in `airline_facts.json`
unter ihrem ICAO-Schlüssel (z. B. `ITY` für ITA Airways, `BAG` für dba, `FCL` für Florida
Coastal), Logos über `AirlineCatalog.loadLogoFor` nur aus dem eigenen `file`-Feld. Hand gepflegte
Stammdaten (Pan Am `PA`/PAA insolvent 1991, Marabu `DI`/MBU, ITA Airways `ITY` als AZ-Variante der
insolventen Alitalia) stehen als `MANUAL_FACTS` in `tools/build_airline_facts.py`, damit ein
Neubau des Assets sie nicht löscht.

**CSV-Import/Export** (`LogbookCsv`): Das Datumsformat in der CSV-Datei ist **dd.MM.yyyy**
(`LogbookCsv.DATE_FORMAT`); beim Import wird als Rückfall auch das alte ISO-Format yyyy-MM-dd
akzeptiert (`parseDate`).

## Karte „CO₂-Ausgleich"

Die Seite zeigt die nötige Pflanzfläche als Kreis in **echtem Maßstab** (Radius in Metern aus
der Fläche) auf einer offline gezeichneten Karte. Damit auch das Umfeld zu sehen ist, füllt der
Wald nur rund 1/4 der kürzeren Bildschirmkante (`FOREST_ZOOM_MARGIN`). Weil der Ausschnitt trotzdem
sehr eng wird, liegen unter `assets/cities_near.json` Ankerorte im Umkreis von 100 km um die
Flughäfen Frankfurt (FRA) und München (MUC); `NearbyCities` lädt sie, die Karte zeichnet die
größten davon mit Namen. Orte außerhalb des Bildes erscheinen als Randhinweis mit Pfeil in
Blickrichtung und Entfernung am Bildrand (`CityEdgeHints`). Erzeugt wird die Datei von
`tools/build_cities_near.py` aus GeoNames `cities5000` (Stadtteile, feature code `PPLX`, fallen
heraus; deutsche/englische Schreibweise kommt aus `cities.json`). Unten links zeigt ein Maßband
die abgedeckte Entfernung an – nur diese eine Karte nutzt außerdem die Randhinweise. Das Maßband
ist das gemeinsame `ScaleBarOverlay` in `ScaleBar.kt` (Schritte 1/2,5/5 × 10ⁿ, also z. B.
500/250/100/50 km; `ScaleBar.distanceText` zeigt gebrochene Kilometer mit einer Nachkommastelle,
z. B. „2,5 km"); dieselbe View nutzt auch die Weltkarte des Dashboards.

### Luftbilder (amtliche Orthophotos, umkehrbar)

Damit sich der Waldkreis auch ohne Straßen einordnen lässt, legt die Karte für **nur diese
beiden Ausschnitte** (FRA, MUC) ein amtliches Luftbild (DOP20) unter den Wald: `Orthophotos`
lädt `assets/orthophotos/<CODE>.webp` samt Randkoordinaten (`<CODE>.json`), `OrthophotoOverlay`
zeichnet es über Land und Grenzen, aber unter Wald, Orten und Kennzeichen. Bei kleiner
Zoomstufe (Landesansicht, `< OrthophotoOverlay.MIN_ZOOM`) ist der Ausschnitt nur ein Punkt und
bleibt aus. Liegt das Bild über dem ganzen Ausschnitt, entfällt der eingefärbte Landesumriss
(`ForestOverlay.drawCountry`), sonst läge ein Farbton über dem Foto. Andere Flughäfen haben kein
Bild und verhalten sich wie bisher.

Erzeugt werden die Bilder von `tools/build_orthophotos.py` (Parameter `--box-km`, `--pixels`,
`--only`): Hessen für FRA über `he_dop_rgb` (dl-de/zero-2.0, keine Nennung nötig), Bayern für MUC
über `by_dop20c` (CC BY 4.0, Nennung nötig – daher der Nachweis unter der Karte). Beide Dienste
drosseln schnelle Abfragen (HTTP 404/502); das Skript kachelt und wartet. Der hessische Dienst
bricht oberhalb von rund 1024 px pro Anfrage ab, deshalb dort 1024er-Kacheln. Der Ausschnitt ist
rund 12 km groß bei 2048 px (gut 6 m/px, bewusst grob). Quelle und Größe prüft
`OrthophotosAssetTest`.

**Rückbau** (das Merkmal ist bewusst in sich geschlossen): `Orthophotos.ENABLED` auf `false`
setzen schaltet es ohne weitere Änderung ab (kein Bild, kein Nachweis, keine Ladezeit). Zum
vollständigen Entfernen: `Orthophotos.kt`, `OrthophotoOverlay.kt` und den Ordner
`app/src/main/assets/orthophotos/` löschen, `tools/build_orthophotos.py` löschen, in
`Co2OffsetMapView.kt` die Zeilen mit `orthophotoOverlay` (Feld, `loadOrthophoto`, die Zeile in
`rebuildOverlays`, die Wache in `drawCountry`) entfernen, `OrthophotosAssetTest.kt` löschen und
im Layout/den Strings die drei `co2_offset_credit_*`-Zeilen bzw. `tv_co2_attribution`
zurücknehmen.

## Kachel „Höhenstrahlung"

Die Kachel *Höhenstrahlung* (Ikone `ic_radiation`, volle Breite, dieselbe Höhe wie die
CO₂-Kachel) zeigt die geschätzte effektive Dosis aus kosmischer Höhenstrahlung in mSv für das
**laufende Kalenderjahr**; rechts daneben steht die Gesamtsumme über alle Jahre. Ein Tipp öffnet
`RadiationFragment` mit der Dosis je Kalenderjahr (neuestes Jahr oben), das i oben rechts im
Kopf öffnet `RadiationInfoFragment` mit der Erklärung von Formel, Daten, Quellen und Grenzen.

Das Modell steht ohne Android-Abhängigkeiten in `RadiationCalculator` (geprüft von
`RadiationCalculatorTest`), die Jahresauswertung in `RadiationStats`:
**Dosis = Dosisleistung × Flugzeit**, Dosisleistung R(h, φ) = 3 µSv/h · e^(0,35·(h−10 km)) ·
(1 + sin²φ). Ankerpunkte sind die BfS-Richtwerte (am Boden ca. 300 µSv/a, in 11 km nördlich
von 60° 8–9 µSv/h, FRA–JFK hin und zurück ca. 120 µSv) und der FED-Standard (4 µSv/h in 10 km);
die Konstante 3 µSv/h in 10 km liegt dazwischen. Die Reiseflughöhe wird aus der
Grosskreis-Distanz geschätzt (9 km auf der Kurzstrecke, je 3000 km ein km mehr, gedeckelt bei
12 km), die Breite ist die des
Grosskreis-Mittelpunkts (45° als Rückfall ohne Koordinaten). Flugzeit und Strecke kommen aus
dem Eintrag, fehlt die Flugzeit, wird sie aus der Strecke geschätzt (`GeoMath.flightMinutes`,
805 km/h plus 25 Minuten); fehlt beides, entfällt die Dosis. Ground Transfers zählen nicht.

Die rechte Karte der Kachel ist glasig: halbtransparentes Indigo (`radiation_card_bg`
`#A63F51B5`) mit hellem 1dp-Rand (`radiation_card_stroke` `#4DFFFFFF`). In der linken Spalte
steht die Jahreszahl oben am Titel, die Dosis zentriert in der Kachelhöhe (FrameLayout,
`layout_gravity="center_vertical"`) und am unteren Rand eine Zeile mit Jahr, Balken und
Warndreieck. Der Balken (`RadiationLimitBar`, eigene View, 18dp hoch) zeigt den Anteil der
Jahresdosis am Grenzwert von 20 mSv (`RadiationCalculator.ANNUAL_LIMIT_USV` = 20_000 µSv,
Obergrenze für fliegendes Personal, Kategorie A der Strahlenschutzverordnung) als Prozent
(`RadiationCalculator.percentOfAnnualLimit`): unter 50 % steht die Zahl rechts neben der
Füllung auf der Spur, ab 50 % im ausgefüllten Balken (`RadiationLimitBar.labelInsideBar`,
getestet in `RadiationLimitBarTest`). Liegt die Dosis über dem Grenzwert, ist die Füllung rot
(`radiation_limit` `#FFD32F2F`, Balken gedeckelt bei 100 %) und ein rotes Warndreieck
(`iv_radiation_warning`) erscheint; ein Tipp darauf öffnet ein Pop-up
(`showRadiationLimitWarning` in `FirstFragment`, `MaterialAlertDialogBuilder`).

Dasselbe Layout gilt für die CO₂-Kachel: Titel oben, darunter die Beschriftung
*CO₂-Emissionen*, die Tonnenzahl zentriert in der Kachelhöhe. Weil die zentrierte Zahl den
oberen Rand der Kachel einnimmt, liegt das `paddingTop` nicht mehr auf der äußeren Zeile,
sondern auf dem Titelblock; die rechte Karte behält ihre Lage über `layout_marginTop="16dp"`
(8dp ehemaliges Zeilen-Padding plus 8dp Rand) und `layout_marginBottom="8dp"`.

Auf der Detailseite steht der Untertitel der Kachel nicht mehr im Kopf, sondern als Karte über
der Jahresliste (im Format der Achievements-Kachel, Text `radiation_detail_subtitle`; die obere
Info-Kachel `cardRadiationSubtitle` trägt die **Primärfarbe** des Schemas,
`applyPrimaryCardBackground(..., useAccent = false)`). Auf der
Infoseite steht der Abschnitt *Grenzen der Schätzung* ganz oben, *Quellen und Richtwerte* ganz
unten; darunter ein Link zum Bundesamt für Strahlenschutz (`tv_radiation_bfs_link` in
`fragment_radiation_info.xml`, URL `radiation_info_bfs_url`), der über `RadiationInfoFragment`
unterstrichen dargestellt wird und im Standardbrowser des Handys öffnet.

Grundlage ist dieselbe Auswahl wie die Kachel selbst: der **Flugart-Filter** gilt
(`DashboardStats.flightTypeEntries`), der **Zeitraum-Filter des Dashboards nicht** – die Kachel
zeigt das laufende Jahr, die Detailseite listet alle Jahre. Die Kachel steht in
`DashboardPrefs.CATALOG` (`Tile("radiation", …, span = SPAN_FULL, heightDp = 104)`) und in
`DEFAULT_ROWS` nach der CO₂-Kachel; dafür wurde `KEY_TILES` auf `tiles_standard_v16` erhöht.

## Kachel „Passagiere"

Die Kachel *Passagiere* (Ikone `ic_passengers`, volle Breite, dieselbe Höhe wie die CO₂- und
Höhenstrahlungs-Kachel) ist eine reine Besatzungs-Kachel: `DashboardPrefs.isTileAvailable`
lässt sie nur bei der Rolle *Crew* zu (`role.isCrew`) - im Dashboard und im Bearbeiten-Dialog
gleichermaßen. Sie zeigt die geschätzte Gesamtzahl der Passagiere über **alle Jahre** (auf volle
Zehner gerundet); rechts daneben steht der Durchschnitt pro Flug. Ein Tipp öffnet
`PassengersFragment` mit der Passagierzahl je Kalenderjahr (neuestes Jahr oben, Balken zum
stärksten Jahr; die obere Info-Kachel `cardPassengersSubtitle` auf der Detailseite trägt die
**Primärfarbe** des Schemas, `applyPrimaryCardBackground(..., useAccent = false)`); das
Adjust-Symbol oben rechts im Kopf (`ic_adjust`) öffnet einen Dialog, der
die Auslastung zwischen 50 und 100 % in 5er-Schritten einstellt (Standard 80 %, pro Nutzer
gespeichert in `Settings.getPassengerLoadFactor`).

Die Rechnung steht ohne Android-Abhängigkeiten in `PassengersCalculator` (geprüft von
`PassengersCalculatorTest`): **Passagiere = Sitzplätze des Typs bei Vollbesetzung × Auslastung
÷ 100**.
Zählen tut nur die Reiseart **On Duty** (`PassengersCalculator.isOnDuty`, über
`ChartData.normalizeFlightType` sprachunabhängig erkannt): Deadhead, Dienstreise, Privat und
Ground Transfer werden nicht ausgewertet, ein Eintrag ohne Reiseart auch nicht.
Die Sitzplätze kommen aus `assets/aircraft/aircraft_seats.json` (`AircraftSeats.load`, geprüft
von `AircraftSeatsTest` und `AircraftSeatsAssetTest`): realistische Vollbesetzungen je Typ
(A319: 139, A320: 168, A320neo: 180, A321: 200, A321neo: 216, A330-300: 252, A340-300: 279,
A340-600: 281, A350-900: 277, A350-1000: 300, A380: 503); Familien ohne eigene Zahl behalten das
zertifizierte Single-Class-Maximum als obere Schranke (z. B. B737: 230). Varianten mit eigener
Zahl stehen neben ihrer Familie und gewinnen per Präfix-Matching (längste Übereinstimmung:
„A320neo“ → A320NEO mit 180, nicht A320 mit 168). Alias-Codes („320“, „738“, „AT72“, „20N“)
bilden auf Familie bzw. Variante ab („A350-900“, „Boeing 737-800“, „B738“, „737 MAX“). Ein
unbekannter oder fehlender Typ bekommt den Durchschnitt des Datensatzes (≈ 255 Sitze).

Weil die Schätzung (Vollbesetzung × Auslastung) eine echte Ungenauigkeit trägt, werden
Summen gerundet, damit sie keine Scheingenauigkeit vortäuschen: Die Kachel rundet auf volle
Zehner (`PassengersCalculator.roundToTens`), die Jahreswerte der Detailseite auf volle
Hunderter (`PassengersCalculator.roundToHundreds`); der Durchschnitt pro Flug bleibt eine
ganze Zahl. Grundlage ist dieselbe Auswahl
wie die Höhenstrahlung: der **Flugart-Filter** gilt (`DashboardStats.flightTypeEntries`), der
**Zeitraum-Filter des Dashboards nicht**; innerhalb der gewählten Flugart zählen nur die
On-Duty-Flüge, die Infozeile der Detailseite nennt beides („Flugart: … · nur On Duty").

Die rechte Karte der Kachel ist wie die Höhenstrahlung glasig: halbtransparentes Teal
(`passengers_card_bg` `#A600897B`) mit hellem 1dp-Rand (`passengers_card_stroke` `#4DFFFFFF`).
Die Kachel steht in `DashboardPrefs.CATALOG` (`Tile("passengers", …, span = SPAN_FULL,
heightDp = 104)`) und in `DEFAULT_ROWS` nach der Höhenstrahlung; dafür wurde `KEY_TILES` auf
`tiles_standard_v17` erhöht.

## Seite „Distanz"

Die Kachel *Distanz* öffnet `DistanceDetailFragment`. Oben stehen der längste und der kürzeste
Flug des Zeitraums als `RouteMiniMapView`, deren Strecke sich einmal aufbaut
(`playRouteAnimation`: Teilstrecke bis zum Fortschritt, Flugzeug an der Spitze). Danach fliegt das
Flugzeug die fertige Strecke wiederholt in der tatsächlichen Flugrichtung ab – von der Herkunft zum
Ziel, nie in die Gegenrichtung (`PlanePhase.CRUISING`), damit die Animation nur die wirkliche Strecke
zeigt. Ohne Animation bleibt die Karte das Standbild der Eintragsliste
(`fraction = null` setzt das Flugzeug in die Mitte).

Darunter zeigen drei `SpaceDistanceView`-Bilder Erdumrundungen (Erde mit kreisendem Flugzeug, ohne
Ende), Weg zum Mond (Erde und Mond, Flugzeug pendelt) und Weg zur
Sonne (Erde und Sonne). Erde und Mond bzw. Sonne sitzen in beiden Bildern an derselben Stelle und
sind gleich groß (`EARTH_CX/CY`, `PARTNER_CX/CY`). Alle vier Fluganimationen – der Dauerflug auf der
Strecke, Erdumrundung, Mond und Sonne – teilen sich dieselbe Dauer `PLANE_ANIM_MS`, laufen also
gleich schnell. Das
Flugzeug der Sonne wandert ehrlich nur bis zu dem Bruchteil, den die Flüge abdecken – der ist winzig,
deshalb stehen darunter die Prozente „erreicht/verbleibend" und die Kilometer „geflogen/verbleibend".
Die Kontinente sind ein grob
vereinfachter Umriss aus `assets/world_land.json` (dieselbe Datei wie die Streckenkarte), kein
feines Küstenbild.

Die Abschnitte werden nacheinander eingeblendet: erst nach der Strecke des längsten Flugs die des
kürzesten, danach die drei Grafiken; jede Zahl zählt erst beim Erscheinen ihres Abschnitts hoch. Die
Grafik-Abschnitte folgen einander im festen `REVEAL_MS`-Takt, unabhängig von den Animationsdauern.
Weil die Seite dabei nach unten wächst, führt `scrollIntoView` (aus `reveal`, erst nach dem
Neuvermessen per `doOnLayout`) jeweils so weit nach, dass der neue Abschnitt zu sehen ist – bei
einem Abschnitt, der höher als der Bildbereich ist, bleibt dessen Oberkante oben stehen.
Die
endlosen Animationen pausieren mit `onWindowVisibilityChanged`, wenn die Seite in den Hintergrund
geht.

Auf dem Kompass (`CompassView`) sitzen die vier Himmelsrichtungen bewusst weit außen: Der
Richtungsbuchstabe steht `LETTER_OFFSET_DP` vom Nadelende entfernt, der Dreilettercode
`CODE_GAP_DP` dahinter. Wird `LETTER_OFFSET_DP` erhöht, wandern Buchstabe und Code gemeinsam nach
außen, der Abstand zwischen beiden bleibt gleich. Damit der Code dabei nicht abgeschnitten wird,
holt `clampCodeRadius()` ihn so weit herein, wie der Platz es zulässt – bei **West und Ost**
gegen die halbe Breite, bei **Nord und Süd** gegen die halbe Höhe (der Code steht dort über bzw.
unter dem Buchstaben, nicht daneben). Ohne die Höhen-Schranke landete der Nord/Süd-Code knapp
außerhalb der Ansicht, obwohl er waagerecht mittig saß.

## Seite „Sitzplatz" – Positionen mit Icons

Die Kachel *Sitzplatz* (Icon `ic_seat_place`) öffnet `SeatDetailFragment` (`fragment_seat_detail.xml`):
oben eine Kachel mit den erfassten Sitzplätzen nach Position gruppiert – **Fenster, Mittelsitz und
Gang als drei Zeilen untereinander**, jede Zeile aus `item_seat_position.xml`: links das Icon
(`ic_seat_window`/`ic_seat_middle`/`ic_seat_aisle` – eine Sitzreihe A B C von oben mit Fensterleiste
und gestricheltem Gang, der betroffene Sitz in `?attr/colorPrimary`, die übrigen in `?attr/colorOutline`),
daneben die Beschriftung, rechts die Anzahl in der Akzentfarbe. Darunter die Kennzahlen-Karte (Anzahl,
häufigster Platz, Fenster-/Gang-Anteil, durchschnittliche Position). Grundlage ist dieselbe Auswahl
wie die Kachel selbst: der **Flugart-Filter** gilt (`DashboardStats.flightTypeEntries`), der
**Zeitraum-Filter des Dashboards nicht** – die Seite wertet alle Jahre aus. Das Kabinenlayout ist das
häufigste unter den Einträgen mit Sitzplatz (`AircraftLayout.mostCommonLayout`, Fallback
`AircraftLayout.DEFAULT`).

`AircraftLayout` kennt die Layouts gängiger Typen (Reihenzahl, Sitzbuchstaben, Gänge; A ist immer
links am Fenster, rechter Fensterplatz F bei 3+3 bzw. K bei 3+4+3, Gangbuchstaben je nach
`aisleAfter`). Jeder geparste Platz landet in genau einer Kategorie: Fenster (`Seat.isWindow`), Gang
(`Seat.isAisle`) oder Mittelsitz (`Seat.isMiddle` = beides nicht) – gezählt in `SeatStats.Summary`
(`windowCount`/`middleCount`/`aisleCount`, geprüft von `SeatStatsTest`).

## Homebase

Die **Homebase** ist der meistgenutzte Flughafen des Logbuchs (jede Landung und jeder Start zählt
als eine Bewegung; Gleichstand gewinnt der alphabetisch erste Code). Sie steht ohne
Android-Abhängigkeiten in `Homebase.kt` (geprüft von `HomebaseTest`) und wird zentral in
`LogbookRepository.getEntries()` bei jedem Neuladen neu berechnet (`Homebase.current`; beim
Nutzerwechsel und in `close()` zurückgesetzt) – nicht pro Seite und nicht über den Zeitraum-Filter.
Angezeigt wird sie in der Mitte des Kompasses auf der Kachel *Flughäfen*: der Dreilettercode mit
der Beschriftung „Homebase" darunter (`compass_homebase`). In der Tagesordnung der Seite *Einträge*
gruppiert sie außerdem Hin- und Rückflüge zu Paaren (siehe dort).

## Discovery – Richtungspfeile

In der Discovery-Liste (`item_discovery_route.xml`) steht vor dem Datum ein Richtungspfeil,
sobald die Strecke auch zurückgeflogen wurde (`RouteDiscovery.returnDate`): Hin- und Rückflug
**am selben Tag** zeigen ein Symbol mit zwei Pfeilen in Gegenrichtung (`ic_arrows_roundtrip`)
vor dem einen Datum; an **verschiedenen Tagen** steht der schlanke Hin-Pfeil (`ic_arrow_slim`)
vor dem
Hinflug-Datum, dann ein Punkt (`tv_discovery_date_sep`), dann der gespiegelte Rück-Pfeil
(`iv_discovery_arrow_back`) vor dem Rückflug-Datum (`tv_discovery_date_back`) –
„12.03.2026 · ↩ 19.03.2026“. Ohne Rückflug bleiben Pfeile, Punkt und zweites Datum frei.

## Hintergrund-Flugzeuge (Einträge, Discovery, Dashboard)

Die drei Seiten *Einträge*, *Discovery* und *Dashboard* legen als erste Kindansicht eine
`PlaneBackgroundView` unter ihren Inhalt. Sie zeichnet kleine Flugzeuge, die langsam in großen
Kurven über den Bildschirm ziehen und eine gestrichelte Spur hinterlassen, die verblasst. Die
Ansicht ist reine Unterlage und weder anklickbar noch fokussierbar – Tippen geht ungehindert an
die Liste bzw. die Kacheln. Sichtbar werden die Flugzeuge deshalb nur in den Lücken, Rändern und
Abständen zwischen den Kacheln.

Jede Bahn ist eine zufällige kubische Bézier-Kurve von einem Bildrand zum gegenüberliegenden, in
`PATH_SAMPLES` Stützstellen zerlegt. Start- und Zielrand liegen gegenüber (`(startEdge + 2) % 4`).
Die beiden Kontrollpunkte weichen unabhängig seitlich aus (`curveControls`, Ausschlag `CURVE_BEND`
der Sehnenlänge): gleiche Richtung ergibt einen Bogen, entgegengesetzte eine S-Kurve mit zwei
Bögen, sodass die Flieger deutlich geschwungen und aus jeder Richtung fliegen und das Bild an der
anderen Seite verlassen. Beim Öffnen der Seite starten `INITIAL_PLANE_COUNT` Flugzeuge verteilt
über alle vier Ränder (nur winzig versetzt); neue kommen später aus einem gerade freien Rand
(`pickEdge`), damit sie möglichst aus verschiedenen Richtungen einfliegen. Weil der Bahnanfang um
den Rand ausserhalb des Bildes liegt, bekommt jede Bahn in `addPlane` per `entryFraction` einen
Vorsprung: Die Startzeit wird so weit zurückgezogen, dass das Flugzeug rund
`ENTER_DELAY_MS` (eine Sekunde) nach dem Erscheinen sichtbar am Rand einfliegt statt erst
nach der ganzen Anflugstrecke. Höchstens `MAX_PLANES` = 6 sind gleichzeitig unterwegs, alle teilen
die Grundgeschwindigkeit `PLANE_SPEED_PX_PER_S`. Die Spur besteht aus zeitgestempelten Punkten und
wird in `TRAIL_CHUNKS` Blöcke geteilt gezeichnet, jeder Block mit dem Verblassungsgrad seines
jüngsten Punktes; nach `TRAIL_FADE_MS` ist ein Punkt verschwunden. Das Strichmuster ist über
`TrailPoint.dist` (Strecke vom Bahnanfang, `arcLengthAt`) am Anfang der Bahn verankert, sonst
begänne es an jeder wandernden Blockgrenze neu und die Striche würden mitlaufen. Weil die Flugzeuge
langsam sind, wird die Spur dadurch sehr lang und bleibt lange stehen.

Die Animation läuft nur, solange die Ansicht sichtbar ist (`onWindowVisibilityChanged`), und
schweigt, wenn der Nutzer Systemanimationen abgeschaltet hat
(`Settings.Global.ANIMATOR_DURATION_SCALE` = 0). Die reine Geometrie – `cubicPoint`, `sampleCubic`,
`pointAt`, `planeRotation`, `pathLength`, `cumulativeLengths`, `arcLengthAt`, `entryFraction` im
Companion – prüft `PlaneBackgroundViewTest`.

**Rückbau:** Die drei `<com.highfly.logbook.PlaneBackgroundView …>`-Einträge aus
`fragment_entries.xml`, `fragment_discovery.xml` und `fragment_first.xml` entfernen, dann
`PlaneBackgroundView.kt` und `PlaneBackgroundViewTest.kt` löschen. `ic_flight` wird auch
andernorts verwendet und bleibt.

## Seite „Einträge" – Bordkarte

Tippt man auf die Kachel eines Flugeintrags (kurzer Tap, kein Wisch-Reveal) — ebenso eine Zeile
des Achievements-Zeitstrahls und eine erreichte Kachel der Achievements-Übersicht — öffnet sich
`nav_boarding_pass` (`BoardingPassFragment`, `fragment_boarding_pass.xml`, Action
`action_entries_to_boarding_pass` bzw. `action_achievements_to_boarding_pass` /
`action_achievements_grid_to_boarding_pass` mit `entryId`; Eintrag wird über
`LogbookRepository.getEntry`
geladen). Die Seite ist als Bordkarte gestaltet: Hintergrund ist die **Primärfarbe** des aktiven
Airline-Schemas, **außer bei LH — dort fest das Gold `#FFAD00`** (`airline_lh_boarding_gold`;
Ausnahme, denn die Akzentfarbe des LH-Schemas ist `#FF996800`); ohne Airline-Schema
`colorPrimaryContainer`. Textfarbe ist Schwarz/Weiß je nach Kontrast (`BoardingPassLogic.onColor`).
Aufbau von oben: Airline-Logo in weißem Kreis (`bg_boarding_pass_logo.xml`) + Flugnummer in
Logogröße (Airline auf IATA aufgelöst via `AirlineCatalog.resolve`, „DLH“ → „LH 2058“), rechts
die Reiseklasse als Ein-Buchstaben-Kachel (Y/E/C/F/J, Hintergrund = `ClassColorSchemes`, weiße
Schrift, randlos). Darunter Datum (links bündig zum Logo) und rechts die Reiseart-Kachel
(Hintergrund = `type_*_bg` zur kanonischen Reiseart, weiß, randlos; 16 sp, 32 dp hoch — deutlich
kleiner als Flugnummer und Datum); **davor** („dahinter“) eine ebenso kleine Kachel mit der
Funktions-Kurzform (P1/P2/FB, `BoardingPassLogic.functionShortForm`) bei
On Duty/Deadhead/Dienstreise/Ferry bzw. dem Sitzplatz bei Privat — fehlt beides, rückt die
Reiseart-Kachel nach rechts. Die Reisebuddies stehen neben dem QR-Code untereinander, je Name
eine eigene Zeile (`TravelBuddyStats.parse`). Dann die `RouteMiniMapView` mit `playRouteAnimation()` und
`revealDestinationOnArrival = true`: der Ziel-Dreilettercode erscheint erst ab 90 % der
Aufbauanimation (`DESTINATION_REVEAL_PROGRESS`). Layover-Zeile nur mit eingetragener Dauer:
`LayoverClockView` (Zeiger drehen sich einmal, respektiert `ANIMATOR_DURATION_SCALE`) + Plural-Satz
`boarding_pass_layover_hours` („In XXX für yy Stunden im Layover verbracht“, XXX = `toAirport`).
Dann Distanz (`DashboardStats.kmText`) links / Flugzeit „x h y min" rechts, Flugzeugmuster links /
Registrierung rechts, Kommentar in Handschrift (`@font/patrick_hand`, Patrick Hand, SIL OFL 1.1 —
in `sources_message` genannt). Fehlende Angaben bleiben weg. Oben rechts auf dem oberen Rand der
Karte (Mitte auf der Kante, über der Karte liegend) sitzt ein Stift (`btn_edit_pass`, `ic_edit`,
weißer Kreis): wird beim Öffnen eingeblendet und nach
2 s wieder ausgeblendet (nur Alpha 0 — bleibt also klickbar); ein Tipp öffnet den Eintrag zum
Bearbeiten (`action_boarding_pass_to_add_entry` mit `entryId`). Reine Logik in `BoardingPassLogic`
(getestet in `BoardingPassLogicTest`).

## Seite „Einträge" – Tagesordnung

Hat ein Flug ein Achievement ausgelöst, trägt seine Kachel rechts neben der Reiseart eine
**Medaille**: der Pokal der Achievements-Kachel (`ic_achievement`, Akzentfarbe), um 15°
schief gedreht (`iv_achievement_medal` in `item_entry.xml`). Grundlage ist
dieselbe Auswertung wie die Achievements-Seite: `EntriesFragment.loadEntries` rechnet
`Achievements.evaluate` mit und füllt `EntryListAdapter.achievementMedals` (Entry-ID ->
Definitionen); bei mehreren Erfolgen pro Flug steht das Icon des ersten, die Description
nennt alle Titel (`entry_achievement_medal_desc`).

Die Kacheln kommen absteigend nach Datum aus der Datenbank (`date DESC, id DESC`); innerhalb eines
Tages steht der erste Flug des Tages unten, der letzte oben. Die Grundreihenfolge ist die
Eintragereihenfolge — beim CSV-Import die Reihenfolge der Datei (die erste Zeile ist der erste
Flug des Tages), ein manuell eingetragener Flug landet als Neuestes oben im Tag. Ein Tag bleibt
ein Block; `EntryDayOrder` (im `EntriesFragment.renderEntries`) ordnet nur innerhalb des Tages um.
Drei Regeln bestimmen die Reihenfolge: **Layover** steht immer ganz oben — auch wenn der Flug
zugleich der Rückflug des Vortags ist. Ganz unten steht der erste Flug des Tages: Endete der
**jüngste Tag mit Flügen** mit einem Layover, ist es der **Rückflug** (die Umkehrung der
Layover-Strecke, sofern nicht selbst wieder ein Layover) — Ruhetage ohne Flug dazwischen werden
übergangen, der Rückflug steht also auch am übernächsten oder einem späteren Tag unten. Dazwischen
werden **Hin- und Rückflüge ab der Homebase zu Paaren gruppiert**
(`pairUp`): Der Hinflug (Abflug ab der Homebase) steht unten, der Rückflug (die Umkehrung) direkt
darüber; die Paare sortieren sich nach der **Position des Hinflugs** in der Eintragereihenfolge.
Flüge ohne passenden Gegenflug (z. B. ein Anschlussflug an einem anderen Ort) behalten ihre
Position. Die Homebase kommt aus `Homebase.current` über das **ganze Logbuch**, nicht nur über den
gefilterten Ausschnitt (Fallback: `EntryDayOrder.busiestAirports`); die Vortag-Regeln dagegen
schauen auf den tatsächlich angezeigten Ausschnitt. Geprüft wird das von `EntryDayOrderTest`
(u. a. die Beispiele der Aufgabe).

Der Aufbau der Zeilen (Monatsüberschriften, die „Upcoming"-Überschrift über den geplanten Flügen)
liegt rein ohne Android in `EntryRows` (geprüft von `EntryRowsTest`); `EntryListAdapter` baut nur
noch die Ansichten. Die geplanten Flüge stehen ganz oben in der Liste, werden aber erst sichtbar,
wenn man selbst hochscrollt: Beim ersten Öffnen startet die Liste direkt bei den ersten geflogenen
Einträgen (`EntryRows.firstPastPosition`, in `EntriesFragment.renderEntries` angesprungen, sobald
die Daten geladen sind und keine Wiederherstellung der Scroll-Position aussteht –
`LogbookFragment.hasPendingScrollRestore`).

## Filter-Signal – Dashboard und Kachelseiten

Ist oben im Dashboard-Kopf ein Filter gesetzt (Flugart oder Zeitraum), pulsiert das Filterwort in
der Akzentfarbe um die Buchstaben herum (`MainActivity.updateFilterGlow`: `setShadowLayer` mit
pulsierendem Radius 10 dp und einer vollen Welle in `FILTER_GLOW_PERIOD_MS` = 1500 ms, also
auffällig, aber langsam; statischer Glow, wenn Systemanimationen abgeschaltet sind; pausiert mit
`onPause` und wenn der Kopf ausgeblendet ist). Auf den Kachelseiten mit Filter im Kopf färbt
`FilterHighlight.accent` den Wert des aktiven Filters in der Akzentfarbe ein (CO₂, Höhenstrahlung
und Passagiere: die Flugart-Zeile; Distanz und Zeit: Zeitraum und Flugart in der Unterzeile; die
`TileDetailFragment`-Seiten Layover, Hangar, Flughäfen, Flugrouten, Reiseklasse, Reiseart und
Funktion: Zeitraum und Flugart in der Kopf-Unterzeile `tv_detail_subtitle`, jeweils nur der Wert,
 dessen Schlüssel nicht `PeriodOptions.KEY_ALL` bzw. `FlightTypeOptions.KEY_ALL` ist –
 `FilterHighlight.accent` kopiert die vorhandenen Spans, daher lassen sich die beiden Aufrufe
 ketten), damit dort ebenso sichtbar ist, dass ein Filter wirkt.

## Seite „Achievements"

Die Dashboard-Kachel *Achievements* (Pokal `ic_achievement`, Standardreihe mit *Reiseart* und
*Reiseklasse*) öffnet `AchievementsFragment`: oben die klassische Kopfleiste, darunter eine
hervorgehobene Kachel über die ganze Breite im Format der beiden Layover-Kacheln (Fortschritt
„x / y" samt `LinearProgressIndicator` und Prozent) und darunter der Zeitstrahl der erreichten
Erfolge, der jüngste oben. Ein Tipp auf die Kachel öffnet `AchievementsGridFragment` mit allen
Erfolgen nach Kategorie, fünf Kacheln je Zeile (Icon oben, Titel darunter, erreicht farbig,
offen ausgegraut); eine Zeile des Zeitstrahls **und** eine erreichte Kachel in der Übersicht
öffnen die Bordkarte des auslösenden Flugs (`action_achievements_to_boarding_pass` bzw.
`action_achievements_grid_to_boarding_pass` mit `entryId`). Ob der auslösende Flug **dienstlich**
(On Duty/Deadhead/Dienstreise) oder **privat** war, ist farblich markiert: im Zeitstrahl
tintet der Punkt des Erfolgs, in der Übersicht das Icon selbst (Primär = dienstlich,
Tertiär = privat, `Reached.isBusiness`) – die Kacheln selbst tragen keine Umrandung mehr.
Unter *Flüge* bekommt die **Hauptairline** (meiste Flüge im Logbuch) dynamisch dieselben
Meilensteine wie die Flugzahl („1. Flug mit LH“, „10. Flug mit LH“, …; `Kind.MAIN_AIRLINE`,
Definitionen entstehen in `evaluate` mit genau der Meilensteinliste der Flugzahl
(1, 10, 50, 100, 250, 500, 1000, 1250, 1500, 2000, 2500, 5000), Titel über `Reached.label` +
`number`), ebenfalls farblich nach dienstlich/privat; in der Übersicht fangen die
Hauptairline-Kacheln in einer **neuen Zeile** an (`AchievementsGridFragment.chunkGrid`). Die Icons sind je Erfolg eigene Vektor-Drawables
(`ic_hourglass`, `ic_flash`, `ic_groups`, `ic_flag`, `ic_verified`; `ic_distance` ist ein
Globus mit Orbit-Ring für „einmal um die Welt`).

Die Erfolge selbst sind rein in `Achievements.kt` beschrieben und werden von
`Achievements.evaluate(entries, role, lookups)` über das **ganze** Logbuch ausgewertet – nicht
über den Zeitraum/Filter des Dashboards, denn ein erreichter Erfolg bleibt erreicht. Die
Auswertung ist ohne Android-Abhängigkeiten: Was sie von außen braucht – Land und Koordinaten
eines Flughafens, die Länderliste eines Kontinents – kommt als `Achievements.Lookups` herein
(alle drei mit Voreinstellung, damit Tests nur das Nötige übergeben); nur `Definition.title` und
die `Context`-Überladung von `evaluate` brauchen Android.
Der Zeitpunkt eines Erfolgs ist der auslösende Flug, deshalb kann der Zeitstrahl Datum,
Flugstrecke und Flugnummer zeigen.

Die Erfolge stehen in elf Kategorien: *Flüge* (1., 10., 50. … 5000. Flug plus Hauptairline), *Distanz* (40.075 km
zusammen, ein einzelner Flug über 10.000 km), *Zeit* (1.000 Stunden, erster Flug über 10 bzw. 15
Stunden, erster unter einer Stunde), *Strecken* (10× dieselbe Strecke), *Fluggesellschaften*
(10/25/50 verschiedene), *Flugzeugtypen* (erster A380/B747), *Geografie* (Äquator, Nullmeridian),
*Kontinente*, *Länder*, *Reiseklassen* und *Besatzung*. Ein „N. Flug" zählt jeden Eintrag wie die
Kachel *Flüge* (ein Ground Transfer also auch), Distanz und Zeit dagegen nur echte Flüge
(`DashboardStats.isFlying`), wie die Kacheln *Distanz* und *Zeit*. Kontinente und Länder zählen
Abflug und Ziel, wie die Rubbelkarte. „Alle Länder eines Kontinents" meint die Länderliste der
App (`CountryShapes`, über `countriesOfContinent` an `evaluate`), nicht die ISO-Liste von
`Continents` – so passt der Erfolg zu den Kontinent-Kacheln der Länder-Seite. Äquator und
Nullmeridian lösen beim ersten Flug aus, dessen Strecke die Linie quert (Breiten- bzw.
Längenvorzeichen wechselt; die Datumsgrenze ist ausgeschlossen). Ein Flugzeugtyp wird über ein
Stück im Typ erkannt (`aircraftToken` „380"/„747", deckt „Airbus A380-800" und „Boeing 747-400"
mit ab). Eine Fluggesellschaft zählt unabhängig von der Schreibweise (getrimmt, klein
geschrieben). Die Kategorie *Besatzung* erscheint nur bei der Rolle Besatzung (`Role.isCrew`);
die Bordfunktion wird sprachunabhängig über Wortstämme erkannt (`Achievements.crewFunctionOf`:
„Purser" mit „ii" → Purser II, sonst Purser I; „flugbegleit"/„flight attendant"/„cabin" →
Flugbegleiter). Eine Zahl im Titel wird mit dem Tausendertrennzeichen der App-Sprache eingesetzt
(`Definition.title`), daher „1.000. Flug" bzw. „40.075 km geflogen". Geprüft wird das von
`AchievementsTest`.

Der Platz der Kachel steht in `DashboardPrefs.DEFAULT_ROWS`; dafür wurde `KEY_TILES` auf
`tiles_standard_v15` erhöht – das setzt das vom Nutzer umsortierte Raster einmalig zurück, wie es
die Konvention bei einer neuen Kachel vorsieht.

**Einheitliche Kachel-Abstände auf dem Dashboard:** Waagerecht ist der Abstand zwischen zwei
Kacheln schon immer `(1 - scale)` mal eine Spalte (`DashboardPrefs.horizontalScale`). Senkrecht
hing er bisher von der Kachelhöhe ab (die Kacheln schrumpfen per `scaleY` um ihre Mitte) – bei der
quadratischen Weltkugel-Kachel war die Lücke viel größer als zwischen kleinen Kacheln.
`DashboardTileScaling.applyVerticalGaps` setzt den Top-Margin jeder Zeile so, dass der sichtbare
Abstand überall gleich `(1 - scale) · Spalte` ist (Rechnung in `rowTopMargin`, getestet in
`DashboardTileScalingTest`). Aufgerufen auf dem Dashboard (`FirstFragment`, nach
`resizeStatTiles`) und in der Bearbeiten-Ansicht (`DashboardEditFragment`, nach `squareSmallTiles`).

## Story – „Story" (Dashboard) und Insights (Layover-Seite)

Zwei Knöpfe öffnen eine **Story** im Stil von Social Media:
`btn_dashboard_story` („Story", Toolbar des Dashboards, `activity_main.xml`) und
`btn_layover_overview` (Stern oben rechts auf der Layover-Detailseite, `fragment_tile_detail.xml`).
Der Story-Knopf und das Nutzericon sitzen in der Dashboard-Kopfzeile bündig mit den sichtbaren
Kachelkanten (`FirstFragment.alignDashboardHeader` misst die Kanten nach der Kachel-Skalierung und
setzt das Padding der Kopfzeile über `MainActivity.alignDashboardHeader`). Ein Tipp auf das
Nutzericon (Avatar) oder den Benutzernamen in derselben Kopfzeile öffnet die Einstellungen
(`nav_profile` über `MainActivity.openSettingsTab`) – die Einstellungen sind nicht mehr als
eigener Tab in der Navigationsleiste.
Beide starten die `StoryActivity` (`StoryActivity.start(context, MODE_PLAY/MODE_INSIGHTS)`,
Manifest-Eintrag ohne Export): oben segmentierte Fortschrittsbalken, darunter der Inhalt, Tippen
auf die rechte Zweidrittel-Seite geht weiter, auf die linke Drittelseite zurück, jede Seite läuft
zehn Sekunden (`PAGE_MS`) und die letzte schließt die Story. Der Timer pausiert mit `onPause` und
`onWindowFocusChanged`, der Bildschirm bleibt an (`FLAG_KEEP_SCREEN_ON`), die Seite ist
Edge-to-Edge mit dunklem Hintergrund (`story_scrim`). Daten lädt die Activity auf einem
Hintergrund-Thread (`LogbookRepository`, `Homebase.current`, `AircraftSeats`, `CountryShapes`).

**Story** zeigt Highlights aus dem ganzen Logbuch (Reihenfolge): Flüge gesamt und dieses Jahr,
Top-3-Ziele und Top-3-Länder (jeweils getrennt Privat / On Duty, On Duty nur bei Crew),
Top-Reisebuddies, häufigster und am weitesten geflogenes Flugzeug, die häufigste Strecke,
nur bei Crew die geschätzten Passagiere, die Reiseklassen-Verteilung, Gesamtstrecke, Gesamtflugzeit
und die nötige CO₂-Kompensation. **Insights** zeigt Layover-Auswertungen — ausschließlich über
Einträge, die als Layover markiert sind: häufigste Layover-Ziele (ohne Dauer, dafür die Flagge des
Landes direkt hinter dem Dreilettercode), Ziele mit den meisten Layover-Stunden und Top-5-Länder nach
summierten Layover-Stunden (doppelt hohe Zeilen: rechts die Einheit h/d/m, links daneben die
Flipzahlen, symmetrisch übereinander – z. B. „120 h" über „5 d" über „0,2 m", jede mit eigener
Flip-Zahl und Count-up, Tage-Format wie `LayoverTimeScale.daysText`; auf der Länder-Seite steht der
Ländername fett über der Flagge, und unter den Tagen folgt eine weitere Zeile mit der Zeit in
Monaten, nur wenn es mehr als ein halber Monat ist), häufigster Layover-Buddy, Top-5-Lieblingsziele
(mit dem durchschnittlichen Abstand als Unterzeile: „Alle x,x Monate") und Top-5-unbeliebte Ziele
(ohne Monatsangabe).

Die reine Auswertung steht ohne Android in `StoryStats` (geprüft von `StoryStatsTest`, 23 Tests):
`playStats(entries, seatsCatalog, loadFactorPercent, homebase, today, lookups)` und
`insightsStats(entries, homebase, lookups)` mit `Lookups(countryOf, countryNameOf)`.
Konventionen: Die Flugzahl zählt jeden Eintrag wie die Kachel *Flüge*, Distanz/Zeit/Ziele/Länder/
Flugzeug/Strecken nur echte Flüge (`DashboardStats.isFlying`); die **Homebase zählt nicht** als
Ziel; Strecken sind ungerichtet (sortiertes Paar); der häufigste Buddy wie bei den Reisebuddies;
Passagiere wie die Kachel *Passagiere* (On Duty × Sitze × Auslastung, auf Hunderter gerundet).
Lieblingsziele sind häufig + regelmäßig (Score = Flüge + verschiedene Monate, nur Ziele mit
mindestens zwei Flügen), unbeliebte selten + lange her (sortiert nach Flügen, Monaten, letztem
Datum aufsteigend) – beides ausschließlich über **Layover-Ziele**: In der Insights-Story werden
nur Ziele gezeigt, die als Layover markiert sind. Layover-Ziel ist das `toAirport` des
`layover`-Eintrags; die Flagge dazu löst `StoryStats` über das Zielland auf
(`LayoverDestination.flag`).

Die Seiten baut `StoryPages` (`StoryPages.play/insights`) aus drei Seitentypen (`StoryPage`):
`HeroNumber` (große Zahl mit Einheit, optional zweite Zahl und Fußzeile), `HeroText` (großer Text,
z. B. die Stammstrecke) und `Ranking` (gruppierte Zeilen mit Rang, Flagge, Label, Unterzeile und
Wert). Eine Zeile kann doppelt so hoch sein (`Row.tall`) und trägt dann unter dem Hauptwert weitere
Wert-Zahlen, zweispaltig rechtsbündig (`Row.stackedValues`, z. B. die Tage unter den Stunden,
darunter die Monate – links die Flipzahlen rechtsbündig, rechts die Einheiten h/d/m in fester
Spaltenbreite, so dass alle symmetrisch übereinander stehen; jede mit eigener Flip-Zahl und
Count-up). Eine Flagge steht entweder direkt
hinter dem Label (`Row.labelFlag`, z. B. hinter dem Dreilettercode) oder unter dem Label, das dann
fett darüber steht (`Row.subFlag`). Leere Abschnitte und die
Crew-only-Passagiere-Seite werden ausgelassen; bei leerem
Logbuch gibt es eine einzelne Hinweisseite. Strings liegen unter `story_*` in `values` (deutsch)
und `values-en` (englisch).

**Flip-Uhr:** Zahlen erscheinen als alte Flughafen-Anzeigetafel. `FlipNumberView` ist eine
waagerechte Reihe von `FlipDigitView`-Karten (Ziffern) mit schlichten Trennzeichen dazwischen;
`setText` flippt nur geänderte Karten und lässt neue Karten bei wachsender Zahl von links
hinzukommen, `countTo` zählt beim Seitenauftritt von 0 hoch (1200 ms) und formatiert jeden
Zwischenwert neu. Eine Karte (`FlipDigitView`) ist in zwei Hälften geteilt und kippt zweiteilig:
Phase 1 (150 ms, ease-in) fällt das obere Flap der alten Ziffer 0° → -90° um die Mittelachse und
verdunkelt sich, sein Schatten wächst auf der unteren Hälfte; Phase 2 (150 ms,
OvershootInterpolator) landet das untere Flap der neuen Ziffer aus +90° → 0° mit leichtem Bounce
und wird heller. Naht und Faltlinien-Gradient (`story_fold`) bleiben ausgerichtet, die Kamera
steht 5× Kartenhöhe entfernt (`cameraDistance`). Gesamtdauer 300 ms. **Wichtig:** Die Kartenhälften
werden nicht in `onSizeChanged` eingebaut, sondern per `post { buildCard() }` – während des
Layouts (aus `onSizeChanged` heraus) eingefügte Kinder werden nicht gemessen, bleiben 0×0 und
unsichtbar. Sind Systemanimationen abgeschaltet (`Settings.Global.ANIMATOR_DURATION_SCALE` = 0),
erscheinen die Ziffern sofort ohne Flip und ohne Count-up, der Story-Timer läuft weiter.

Die Seite selbst zeichnet `StoryPageView`: Icon (64 dp, Akzentfarbe), Titel, Inhalt; der Auftritt
ist choreografiert (Icon-Pop mit Overshoot, Titel gleitet hoch, Inhalt gestaffelt, Zahlen rollen
hoch, Zeilenwerte flippen gestaffelt). Der Hero-Wert ist höchstens 84 dp hoch und wird so
klein, dass die breiteste Zahl in die Inhaltsbreite passt.

## Einstellungen – Aufbau nicht eigenmächtig ändern

Jede Einstellung ist eine Zeile in `fragment_settings_section.xml`: **links** steht immer die
Einstellung, **rechts** ihre Auswahl. Dafür gibt es Styles in `values/styles.xml`; neue Zeilen
entstehen mit `SettingsRow` + `SettingsRowLabel` + `SettingsRowValue`, Aktionen (Export, Crash-Log)
mit `SettingsActionButton`. Für Felder mit eigener Beschriftung (Fluggesellschaft, Zeiträume)
gehört `android:labelFor` der Zeilenbeschriftung auf das Feld. **Eine Ausnahme** ist die Gruppe
*Daten*: Der JSON-Export/Import aller App-Daten steht als eine grosse Kachel oben in der Gruppe
(`card_full_data`, im Stil der Reiseart-Kachel auf der Flüge-Seite: `colorSecondaryContainer`,
16 dp Ecken, Strich aus `colorOutlineVariant`) mit Titel, Beschreibungstext und zwei Knöpfen
unten (links Export mit `ic_export`, rechts Import mit `ic_import`; die Knopf-IDs `btn_full_export`/
`btn_full_import` bleiben, damit die Verknüpfung in `SettingsSectionFragment` steht).

**Auswahlen mit mehreren Werten** (Rolle, Funktion, bevorzugte Arbeitsposition,
Akzentfarbe/Farbschema, Sprache) sind keine Kacheln mehr, sondern ein **Regler** (`SegmentedOptionView`, wie
die Reiseklasse unter „Neuer Flug“): eine gerundete, umrandete Leiste (52 dp) mit gleich breiten
Zellen, deren Markierung zur gewählten Zelle gleitet (250 ms). Darüber steht die Beschriftung in
einem Block (`SettingsBlock` + `SettingsBlockLabel`). Eine Zelle trägt entweder eine Beschriftung
(mit Auto-Size 9–14 sp) oder einen Farbkreis (Akzentfarbe); die Markierungsfarbe ist je Option
festlegbar (die Arbeitsposition nutzt die flugspezifischen Klassenfarben, Beschriftung darauf in
Weiss, sonst `colorPrimaryContainer`). `SettingsSectionFragment` setzt die Optionen über
`setOptions(listOf(SegmentedOptionView.Option(...)), selected = index)` und hört auf
`onOptionSelected`; programmatische Updates laufen über `select(index)`. Die früheren Kachel-Styles
`SettingsTile`/`SettingsTileLabel` nutzt nur noch die Willkommens-Tour (`welcome_page_profile.xml`)
und bleiben deshalb stehen.

Die Punkte sind nach **Themen gruppiert**: innerhalb einer Gruppe 12 dp Abstand, zwischen zwei
Gruppen mit unterschiedlichem Inhalt 28 dp (Profil: Rolle+Funktion | Fluggesellschaft+Arbeitsposition
| Willkommens-Tour; Anpassung: Voreinstellungen; Daten: Sichern/Wiederherstellen |
Gefahrenzone mit Strich und rotem Titel | **ganz unten** Crash-Log und Demo-Datenbank – früher
eigener Abschnitt „Development“, der aufgelöst wurde). Ganz unten auf der Profilseite über dem
Logo (`iv_settings_logo`) sitzt der Reiter **„Disclaimer“** (`header_section_disclaimer`); ein
Tipp öffnet ein Popup (`disclaimer_message`: privates Fanprojekt einer reisenden Person, kein
politisches Statement). Darüber liegt der Reiter **„Datenquellen & Lizenzen“**
(`header_section_sources`): Popup (`sources_message`) mit allen verwendeten Datenquellen und
Lizenzen (GeoNames CC BY 4.0, Natural Earth/OurAirports Public Domain, Wikidata CC0, Wikipedia
CC BY-SA 4.0, Wikimedia Commons je Datei, EOX Sentinel-2 cloudless 2016/2017 CC BY 4.0 samt
Copernicus-Vermerk, HVBG Hessen dl-de/zero-2.0, Bayerische Vermessungsverwaltung CC BY 4.0).

Das Erscheinungsbild ist **immer dunkel**: `MainActivity` und `WelcomeActivity` setzen in
`onCreate` `AppCompatDelegate.setDefaultNightMode(MODE_NIGHT_YES)`; in den Einstellungen gibt es
keine Auswahl mehr (früher `Settings.THEME_MODE_*` mit dem Legacy-Schlüssel `dark_mode`, der
inzwischen ignoriert wird).

Die Sprache der App hat zwei Werte (`Settings.LANG_DE`/`LANG_EN`) und steht unter dem Schlüssel
`language`; Standard ist Deutsch, damit eine bestehende Installation ihre Sprache behält. Die
Anzeigetexte liegen vollständig in `values` (deutsch) und `values-en` (englisch). Angewandt wird
die Sprache in `LogbookApplication`, `MainActivity` und `WelcomeActivity` über
`LocaleUtils.applyLocale`, das zusätzlich `Locale.setDefault` setzt, damit auch Monatsnamen,
Ländernamen und Dezimal-/Tausendertrennzeichen mitgehen. Für Zahlen und Datumsformate im Code
gibt es `Settings.language(context)` (statt fest `Locale.GERMANY`). Beim Umschalten ruft
`SettingsSectionFragment.applyLanguage` zusätzlich `AppCompatDelegate.setApplicationLocales` auf;
damit das sofort greift, hat ein App Bundle die Sprachressourcen nicht aufzuteilen
(`bundle { language { enableSplit = false } }` in `app/build.gradle.kts`).

Die beiden Auswahlfelder *Standard-Zeitraum* und *Standard-Zeitanzeige* tragen bewusst
`android:saveEnabled="false"`, weil ihr Text bei jedem Aufbau neu aus den Einstellungen kommt.
Ohne das stellt die Ansicht beim Activity-Neubau (z. B. beim Sprachwechsel) ihren alten,
anderssprachigen Text wieder her.

## Navigationsleiste (BottomTabBar)

Die untere Navigationszeile ist eine eigene View (`BottomTabBar`). Sie **schwebt als Pill über dem
Seiteninhalt**: Sie liegt als Overlay in `content_host` (`activity_main.xml`, `layout_gravity=
"bottom"`, 12 dp Rand seitlich, 8 dp unten) und ist voll gerundet gezeichnet (`colorSurfaceContainer`,
3 dp Elevation, der Schatten folgt der Rundung über einen `ViewOutlineProvider`), keine Trennlinie.
Die Seite läuft bis zum unteren Bildschirmrand – rechts, links und **darunter** sieht man den
Inhalt neben/unter der schwebenden Leiste (`MainActivity` setzt kein unteres Padding, solange die
Leiste sichtbar ist).

Damit trotzdem nichts **hinter** der Leiste verschwindet, räumen die betroffenen Seiten unten
Platz ein über die Helfer in `LogbookFragment`: `addBottomNavPadding()` (Padding, für Listen und
Scroll-Seiten – der letzte Eintrag scrollt ganz über die Leiste hinaus) und `addBottomNavMargin()`
(Margin, nur für schwebende Bedienelemente). Gemessen wird der Platz an der echten Leiste
(`bottom_nav`: Höhe inklusive ihres Inset-Paddings plus unterer Abstand); Rückfall ist
`BOTTOM_NAV_SPACE_DP` (72 dp = 64 dp Leiste + 8 dp Rand) plus Systemleisten-Inset. Angewendet
wird er beim ersten Layout (`doOnNextLayout`), aber **gepostet**: Ein `requestLayout()` direkt
aus dem Layout-Callback heraus verläuft sich, weil die Elternkette (bis zur
`FragmentContainerView`) mitten im Layout noch das Force-Layout-Flag trägt und den Request
nicht bis zur ViewRootImpl durchlässt – der Platz würde nie wirksam (so geschah es bei den
Fragment-Wurzeln, bis die Anwendung gepostet wurde). Nach dem Posten läuft der Runnable
außerhalb des Layout-Passes, der Request kommt an und die nächste Traversale wendet den Platz
an. **Padding** bekommen alle Scroll-Container und Listen (Einträge, Entdecken, Airlines, Länder,
Reisebuddies, Achievements, Profil, die Einstellungsabschnitte, Import, Neuer Flug sowie die
Detailseiten); die ScrollViews tragen dafür `clipToPadding="false"`, damit der Inhalt sichtbar
unter die Leiste läuft. **Margin** bekommen nur schwebende Bedienelemente: `FirstFragment`
(`fab_add`), `RubbelkarteFragment` (`continent_scroll`, die Kachelzeile),
`DashboardEditFragment` (`edit_bottom_bar`, die Bedienleiste mit Skalierung und Aktionen – der
Kachel-Grid darüber bekommt Padding), `Co2OffsetFragment` (`ll_co2_stats`, die Kennzahlen-Zeile –
die Karte darüber endet über ihr und hebt die FABs mit an), `CountryDetailFragment`
(`tv_country_airport_detail`, ebenfalls mit Karte und FAB darüber) und `WorldMapFragment`
(`map_controls`, die Zoom-Knopfspalte, und `stats_card`). Keine Seite endet mehr fest über der
Leiste.

Die Tabs liegen als **gleichmäßig über die Leiste verteilte Zellen** (Prinzip der schwebenden
Toolbar): Der ausgewählte Tab ist die breite **Indikator-Pill** in der Akzentfarbe des aktiven
Farbschemas ([AirlineSchemes.accentColor], 48 dp hoch; bei LH `#FF996800` – derselbe Ton wie der
FAB auf dem Dashboard; Icon/Beschriftung in der Kontrastfarbe wie auf der Bordkarte – bei LH Weiss) mit Icon und
Beschriftung nebeneinander, die übrigen schmalen Icon-Zellen (48 dp). Zwischen
allen Zellen und an beiden Rändern liegt derselbe Abstand, sodass die Icons die ganze Leiste
gleichmäßig ausfüllen statt in der Mitte zusammengedrängt mit großen Lücken an den Seiten.
Reicht der Platz nicht, rücken die Zellen zusammen (Abstand 0) und die Zeile wird zentriert, damit
nichts am Rand abgeschnitten wird. Beim Wechsel gleitet der Indikator samt seiner Breite zum
neuen Tab (320 ms, Cosinus-Ease) und mischt Icon/Beschriftung weich (Crossfade). Inaktive Tabs
zeigen nur ihr Icon, gedimmt.

Der **Seitenwechsel** zwischen den Tabs ist ein Fade-Through (Crossfade): `MainActivity.
setupBottomNav` setzt in den `NavOptions` `nav_fade_in` (300 ms, decelerate) als enter/popEnter
und `nav_fade_out` (150 ms, accelerate) als exit/popExit.

Die **Auswahl bleibt erhalten**, solange die Leiste sichtbar ist: Öffnet man von einer Tab-Seite
eine Detailseite (z. B. Airline- oder Flughafen-Detail), bleibt der Tab der Ausgangsseite
markiert. `MainActivity.updateTabSelection` setzt die Auswahl nur bei Tab-Zielen neu, bei
Nicht-Tab-Zielen bleibt der zuletzt gewählte Tab stehen (früher wurde hier `-1` gesetzt und die
Markierung ausgeblendet).

Das Design ist angelehnt an die Bottom-Navigation von Tomato (nsh07/Tomato, **GPL-3.0**): schwebende
Leiste, Indikator mit Beschriftung, Crossfade beim Seitenwechsel. Wegen der Copyleft-Lizenz ist das
eine eigene Umsetzung des Designprinzips, kein übernommener Code.

## Seite „Zeit in Ländern" (letzter Tab der Navigationsleiste)

Der fünfte Tab der Navigationsleiste heißt **Länderzeiten** (`nav_time_countries`, Icon
`ic_time`, `TimeCountriesFragment` mit `fragment_time_countries.xml`); die Einstellungen
(`nav_profile`) sind kein Tab mehr, sondern über Avatar/Name in der Dashboard-Kopfzeile
erreichbar (`nav_profile` bleibt Top-Level-Ziel in `appBarConfiguration`, steht aber nicht
mehr in `MainActivity.isMenuTab`, damit bei einem Wechsel dorthin der Dashboard-Tab markiert
bleibt).

Die Seite wertet die Aufenthaltsdauer pro Land aus den Flügen aus: Ein Flug ins Land ist das
Betreten, ein Flug hinaus das Verlassen – dazwischen liegt die Zeit im Land. Die Einträge
haben nur ein Datum (keine Uhrzeit), gerechnet wird also tageweise; ein noch nicht verlassener
Aufenthalt zählt bis heute. **Ein- und Ausreise am selben Tag zählt als halber Tag**
(`CountryTimeStats.HALF_DAY` = 0,5; `StayPeriod.days`/`CountryTime.totalDays` sind `Double`,
die Stunden `days*24`). Ein Verlassen ohne bekanntes Betreten (nur ein Flug aus dem Ausland
im Logbuch, z. B. ALA–FRA bei per Bus erfolgter Einreise) erzeugt einen Aufenthalt mit
**unbekannter Einreise** (`StayPeriod.start` = null, 0 Tage, bis sie nachtragen wird).
**Getrennt nach Reiseart:** Privat-Flüge (`CountryTimeStats.isPrivateFlight`) erzeugen die
Grenzübertritte (Flug hinein = Betreten, Flug hinaus = Verlassen; ein nur-Hinflug ohne Rückflug
bleibt offen und bekommt den „Ausreise“-Button, ein nur-Rückflug die unbekannte Einreise mit
„Einreise“-Button). Dienstliche Flüge (On Duty, Deadhead, Ferry, Dienstreise – nicht Ground
Transfer) zählen nur als Layover (`CountryTimeStats.layoverHoursOf`): Dann zählt nicht das
Datumspaar, sondern die **Layover-Stundenzahl** als Zeit im Zielland (`StayPeriod.hours`,
`StayPeriod.layover = true`; `CountryTime.totalHours` summiert die Stunden, die Balken rechnen
in Stunden). Gibt es am selben Tag einen Flug in die Gegenrichtung, bekommen
beide dieselbe Sequenznummer, damit das Betreten vor dem Verlassen einsortiert wird, auch wenn
der Rückflug die kleinere Datenbank-id hat. Das Land der **Homebase** (`Homebase.current` →
`AirportData.country`) wird nicht gezählt; der Hinweis darauf steht als **Fusszeile ganz unten**
der Liste (`TimeCountryItem.HomebaseNote`, `item_time_homebase.xml`), der Kopf der Seite zeigt nur
noch Titel und Balken (keine „xx Länder · yyy Tage“-Zeile mehr). In der Länderliste steht unter
dem Namen „y Aufenthalte“, bei einem offenen Zeitraum (nur Hin- oder nur Rückflug in den Daten)
hintenangestellt „· Offene Zeiträume“ (`time_countries_open_periods`).

Landweg-Aufenthalte (Auto, Bus, Fähre) stehen nicht im Logbuch: Der FAB unten rechts erfasst
einen kompletten Aufenthalt manuell. Gespeichert werden die Übertritte als eine Zeile pro
Übertritt (`ISO2|yyyy-MM-dd|enter|exit`, `BorderCrossing.toLine`/`parse`)
unter `Settings.getManualBorderCrossings` (nutzerbezogener Schlüssel); der JSON-Export
(`AppDataTransfer`) nimmt die Einstellungs-Preferences pauschal mit, `AppReset` räumt sie auf.

Die reine Auswertung steht ohne Android in `CountryTimeStats.evaluate(entries, countryOf,
homeIso2, manual, today)` (geprüft von `CountryTimeTest`): Ereignisse aus den zählenden Flügen
und manuellen Übertritten, chronologisch sortiert (Datum, dann Erfassungs-id, manuelle am selben
Tag Dahinter), pro Land als Aufenthalte (`StayPeriod`: start, end, days, closedByFlight) und
aufsummiert, Ergebnis absteigend nach Gesamttagen. Formatierung der Tage/Zeilen in
`TimeCountryFormat`, die Liste baut `TimeCountriesAdapter` (ViewTypes: Land, Leer-Hinweis,
Homebase-Fusszeile). Unten rechts schwebt ein FAB wie auf dem Dashboard (`fab_add_stay`, `ic_add`);
scrollt man die Liste ganz nach unten, blendet er sich aus wie der Plus-Knopf des Dashboards
(`TimeCountriesFragment.updateFabVisibility`):
Darüber wird ein kompletter Aufenthalt manuell erfasst (`dialog_manual_stay.xml`: Land per
AutoComplete, darunter zwei Kacheln im Stil der Layover-Dashboard-Kacheln (`colorSecondaryContainer`,
16 dp Ecken, Strich) mit Titel oben links – je eine für Einreise und Ausreise mit Datum (DatePicker)
und Transportmittel als Icon-Dropdown (`TimeCountryFormat.TRANSPORT_KEYS`/`transportIconRes`)) – auch
wenn Hin- und Rückweg nicht per Flugzeug waren. Gespeichert als zwei manuelle `BorderCrossing`
(enter/exit mit Transport), wird als Aufenthalt gezählt (`CountryTimeTest`). Die
Länderzeilen tragen vorn ein `RankBadgeView` wie die Dashboard-Kacheln:
Medaillen für Rang 1–3, danach die Platznummer, sichtbar bis Rang 10; ab Rang 11 bleibt der Platz
mit `INVISIBLE` frei, damit Flaggen und Namen untereinander stehen. Im Kopf der Seite sitzt ein
Balken wie auf der Layover-Detailseite (`LayoverTimeBarView` +
`TimeCountryFormat.breakdownText`/`stepLabel` mit `quarters = false`): die Zeit im Ausland als
Dauer (Tage/Wochen/Monate, ohne Quartale, dafür Jahre ab mehr als einem Jahr) über einer sich
füllenden Leiste. **Ohne Beschriftung darüber** (kein „Zeit im Ausland“-Text, nur die Dauer) und
mit **Füllung in der Akzentfarbe** (`accentFill = true`, sonst überall Primärfarbe).

Ein Tipp auf ein Land öffnet die Detailseite `nav_country_time_detail`
(`CountryTimeDetailFragment`, `fragment_country_time_detail.xml`): Oben der Kopf wie auf der Seite
„Flüge“ (Zurück-Pfeil, Land mit Flagge, rechts die Gesamttage), darunter als Teil des fixen Headers
ein Balken wie auf der Layover-Detailseite (`LayoverTimeBarView`, ebenfalls `quarters = false`:
Tage/Wochen/Monate, dafür Jahre ab mehr als einem Jahr): die Zeit in diesem Land als Dauer
über einer sich füllenden Leiste – **ohne Beschriftung darüber** (kein „Zeit in diesem Land“-Text)
und ebenfalls mit **Füllung in der Akzentfarbe** (`accentFill = true`). Alles darunter scrollt
(`ctd_scroll`): zuerst die Karte des Landes **genau wie die Länderseite des Dashboards**
(Höhe = 1/3 Bildschirm, `CountryRouteMapView.setData` mit den Inland- und Auslands-Verbindungslinien
als Großkreisbögen wie in `CountryDetailFragment`, Flughafenpunkte und Fokus-Box über
`CountryDetailModel.analyze`/`focusBounds`, dazu der Fokus-FAB `fab_ctd_focus`, der auf alle
angeflogenen Flughäfen zoomt) – beim Scrollen verschwindet sie oben. Dann eine Fakten-Karte
(`item_country_fact.xml`-Zeilen) mit Amtssprache, Hauptstadt, Bundesstaaten/-länder (bei US/DE die
echte Anzahl aus `state_shapes.bin`, sonst `adminDivisions`) und Währung aus dem Asset
`assets/country_facts.json` (`tools/build_country_facts.py`: Wikidata CC0 P37/P36/P38/P150 mit
de/en-Labels, en-Währung groß geschrieben; Feiertage (P832/P837) liegen im Asset, werden aber nicht
angezeigt; geprüft von `CountryFactsAssetTest`; Loader `CountryFacts`). Zuletzt die Aufenthalte
(`item_stay.xml`, neueste oben): links der Kreis (`bg_timeline_dot`) mit den Tagen
(`StayPeriod.days`), daneben Einreise (Datum, darunter klein Flugstrecke und Flugnummer/Buddy des
Hinflugs `StayPeriod.enterEntry`), ein Strich mittig zentriert im Bild, dann Ausreise (Datum,
darunter klein Flugstrecke und Flugnummer des Rückflugs `StayPeriod.exitEntry`); Klick auf die
Zeile öffnet den Hinflug zum Bearbeiten (`action_country_time_detail_to_add_entry`). Ein manuell
per Landweg nachtragenes Datum steht wie ein Flugdatum auf Datum-Höhe, darunter das
Transportmittel **mit Icon und ausgeschrieben** auf Flugstrecken-Höhe (Icon `ic_transport_*`
über `TimeCountryFormat.transportIconRes`, ohne Transport nur „Landweg“) – der Button
verschwindet dann. Fehlt ein Datum ganz (Einreise gar nicht im Logbuch – nur Auslandsflug
vorhanden – oder Ausreise noch offen), steht an der Stelle ein TonalButton im Stil des
Story-Knopfs („Einreise“/„Ausreise“, zentrierter Text durch symmetrisches Padding); darüber
öffnet sich ein Popup (`dialog_stay_crossing.xml`)
mit Datum (DatePicker) und Transportmittel (Auto/Zug/Bus/Fähre/Fahrrad/Zu Fuß mit je einem
Material-Icon `ic_transport_*`) – gespeichert als manueller `BorderCrossing` mit Transport
(`ISO2|datum|enter|car`), danach erscheint das Datum samt Transport und der Button verschwindet.

## Tastatur/Insets – nicht regressieren

`MainActivity` verwaltet die Tastatur selbst, weil im Edge-to-Edge-Modus die Fenstergröße nicht
mehr angepasst wird. Die Höhe kommt **ausschließlich** aus den echten `ime()`-Insets, mit
`clampImeBottom()` als Rückfall auf den Animationsrahmen. Der Rahmen einer Insets-Animation
umfasst je nach Gerät den kompletten Fensterbereich (`lowerBound.top == 0`): ungeprüft ergab das
eine "Tastaturhöhe" in Fenstergröße, der Inhaltsbereich klappte auf 0 zusammen und die Seite
stand für die Dauer der Animation schwarz bzw. weiß im Hintergrund. `clampImeBottom()` darf nicht
entfernt oder gelockert werden.

Die Navigationsleiste (`bottom_nav`) wird bei offener Tastatur **ausgeblendet** (`GONE`), der
Inhaltsbereich bekommt dafür `imeBottom` als unteren Abstand. Über der Tastatur soll nichts
stehen. Sie erscheint mit geschlossener Tastatur wieder an ihrem üblichen Platz über der
Systemleiste. Das ist eine bewusste Umkehr der früheren Regel, die sie über die Tastaturhöhe
angehoben hat, damit man auf der Seite *Einträge* während der Eingabe wechseln konnte – der
Seitenwechsel muss jetzt bei geschlossener Tastatur erfolgen.

## Scroll-Position und Zurück-Taste – global

Alle Fragmente erben von der Basisklasse **`LogbookFragment`** (nicht von `Fragment` direkt). Sie
merkt sich in `onPause` die Scroll-Position jedes Scroll-Containers der Seite (RecyclerView,
ScrollView, HorizontalScrollView – Schlüssel ist die View-ID, deshalb tragen alle Scroll-Container
in den `fragment_*.xml` eine ID) und stellt sie beim Wiederaufbau der Ansicht in `onViewCreated`
wieder her, egal ob die Rückkehr über die Zurück-Taste, den Zurück-Pfeil oder die untere Leiste
läuft. Die Position überlebt als Instanzfeld die Navigation und als Instanzzustand Drehung und
Prozess-Neustart. Beim RecyclerView wartet die Wiederherstellung, bis der Adapter Einträge hat
(die Daten kommen asynchron), beim ScrollView, bis sich die Inhaltshöhe nicht mehr ändert (Kacheln
und Bilder wachsen erst nach dem ersten Layout); beides mit einer Frist von 2 s, danach wird die
Position auf das erreichbare Maximum begrenzt. Eine Seite, die selbst gezielt scrollt (z. B. zum
bearbeiteten Eintrag in `EntriesFragment`), ruft `cancelPendingScrollRestore()` auf. Die früheren
manuellen Lösungen (Dashboard, Fluggesellschaften, Länder) sind entfernt – nicht wieder
einführen.

Die **Zurück-Taste** leitet `MainActivity` über einen `OnBackPressedCallback` zuerst an das
aktuelle Navigationsziel weiter (`BackPressAware`): Ist auf der Seite ein Suchfeld offen (alle
sechs Listensuchen: Einträge, Fluggesellschaften, Reisebuddies, Länder, Kacheln samt
Flughafen-Popup sowie die Länderzeiten (Times)), wird es geschlossen und die Eingabe gelöscht – wie das Schliessen-X – und erst
ein weiterer Druck navigiert zurück. Nimmt die Seite den Druck nicht, fällt er an den NavController
durch. Das X im Suchfeld verhält sich wie gehabt: Eingabe löschen und Feld schliessen.

## Reisebuddy-Fotos und Buddy-Podest in der Play-Story

Jeder Reisebuddy kann ein Foto haben: Auf der Detailseite (`TravelBuddyDetailFragment`, Layout
`fragment_flight_route_detail.xml`) sitzt links vom Namen im Kopf ein runder Avatar
(`BuddyAvatarView`, `iv_buddy_avatar`, 56 dp – dadurch wird die Kopfzeile höher). Avatar und Name
stehen als Gruppe mittig im Header (`title_group` mit `gravity="center"`, der Titel hat
`wrap_content`). Ohne Foto zeigt
er einen Avatar. **Vorrang hat immer das Foto**: existiert die Foto-Datei, wird das Foto
gezeigt, der Avatar erst ohne Foto. Ohne eigene Wahl bekommt jeder Buddy automatisch einen
zufälligen Preset-Avatar – aus dem Namens-Hash abgeleitet, also stabil je Name
(`BuddyAvatars.defaultPreset`). Dazu gibt es zehn menschenähnliche Avatare im Avatarstil
(verschiedene Frisuren, männlich/weiblich, Haut-/Haarfarben) als Vektor-Drawables
`ic_avatar_m1..m5`/`ic_avatar_f1..f5` (`BuddyAvatars.presets`).

Ein Tipp auf den Avatar öffnet den **Auswahl-Dialog** (`dialog_buddy_avatar.xml`, nur auf der
Reisebuddy-Detailseite): oben die Avatar-Vorschau (120 dp), darunter das Auswahlfeld
**„Avatar anpassen“**, dann die Standard-Avatare, dann „Aus Galerie hochladen“/„Foto entfernen“
und unten zwei gleich breite Knöpfe (Abbrechen/Übernehmen). „Avatar anpassen“ öffnet die
**Editor-Seite** (`dialog_buddy_avatar_editor.xml`): Live-Vorschau (120 dp), darunter Frisur
(10 Stile), Bart (keiner/Kinnbart/Vollbart/Schnurrbart) und Accessoire (keins/Brille/Ohrringe),
jeweils nach rechts scrollbar, dann die Farben als Zeile mit Beschriftung links und
**Farbpalette mit verschiebbarem Knopf rechts** (`ColorPaletteSliderView`, beides nahtlos):
Hair Color und Skin Tone als Verlauf **zwischen den wenigen Palettenfarben** aus `AvatarConfig`
(die Palettenfarben sind die Stützstellen, dazwischen wird interpoliert; Balken-Reihenfolge Haare:
Schwarz, Braun, Blond rechts neben Braun, Grau, Weiss, ganz rechts Gelb und Rot), Shirt Color mit
dem kompletten Hue-Spektrum (nahtlose Farbauswahl). Der Knopf (`ColorPaletteSliderView`) ist genau
so gross wie der Balken und läuft in einer eigenen Spur, damit er an den Enden nicht abgeschnitten
wird; beim Ziehen darf der Knopf nicht zurückschnappen (Farbe nur neu setzen, wenn sie sich von
aussen geaendert hat). **Jede Änderung malt
die Vorschau sofort neu** (Vorschau wird immer aus der aktuellen Config gebaut; Rechenfunktionen
getestet in `ColorPaletteSliderTest`). Knöpfe gleich breit:
Zurücksetzen (auf den Stand beim Öffnen) / Abbrechen / Übernehmen. Der Dialog arbeitet auf einem
Entwurf – erst „Übernehmen“ im Haupt-Dialog speichert dauerhaft. Gespeichert wird pro Buddy in der Einstellungsdatei (JSON-Export nimmt
sie mit): Preset-Wahl als `buddy_avatar_<hash>` oder eigene Config als `buddy_avatar_cfg_<hash>`
(`AvatarConfig`, Serialisierung als `|`-String mit 6 Feldern inkl. Bart, Legacy-5-Felder werden
beim Lesen auf Vollbart gemappt, getestet in `AvatarConfigTest`). Die Teile des Editors sind
einfarbige Vektor-Drawables `avatar_part_*.xml`, die `BuddyAvatars.buildDrawable` pro Ebene
tintet und als `LayerDrawable` stapelt (Reihenfolge: Shirt, Bart hinten, Haare hinten, Kopf,
Haare vorne, Bart vorne, Augen fest, Brille/Ohrringe; Bart in Haarfarbe). Anzeige-Reihenfolge: **Foto > eigene Config >
Preset-Wahl > Hash-Default**. Das gewählte Galerie-Bild läuft durch einen
Zuschnitt-Dialog (`BuddyPhotoCropView`): fester Kreis in der Mitte als Vorschau des Ausschnitts,
Zoomen mit zwei Fingern und Verschieben mit einem Finger, außerhalb abgedunkelt; „Übernehmen“
schneidet den Kreis zu und speichert ihn.

Gespeichert wird das Foto als 512px-JPEG in `filesDir/buddy_photos/` (`BuddyPhotos`), benannt
nach Nutzer-ID plus SHA-256-Schlüssel des normalisierten Namens (gleiche Normalisierung wie
`TravelBuddyStats.parse`: trimmen, Leerraum kollabieren, kleinschreiben – „Anna“ und „anna“
sind dasselbe Foto). Beim Umbenennen eines Buddys wird die Datei mit umbenannt
(`BuddyPhotos.rename`). Export/Import läuft über `AppDataTransfer` (Array `buddyPhotos` mit
userId/name/base64), `AppReset` räumt die Dateien mit auf. Geprüft wird der Schlüssel von
`BuddyPhotosTest`.

In der **Play-Story** (Dashboard-Knopf) erscheint die Seite „Deine Reisebuddies“ als Podest
(`StoryPage.BuddyPodium`, gebaut in `StoryPages`, gezeichnet in `StoryPageView.buildBuddyPodium`):
Top 6 Buddies (`StoryStats.TOP_BUDDY_LIMIT`), Rang 1–3 als große Kreise (112/96/80 dp), seitlich
versetzt (rechts/links/rechts), mit Medaille rechts oben am Kreis (`RankBadgeView`, Gold/Silber/
Bronze), Name darunter und Flugzahl als Flip-Uhr daneben (Rang 1 und 3 rechts, Rang 2 links);
Rang 4–6 in einer Reihe darunter (64-dp-Kreise, Rangnummer statt Medaille auf einer runden
weissen Scheibe oben rechts am Kreis – `RankBadgeView.setNumberColor` malt die Zahl dunkel; das
Badge hängt mit negativem Margin über den Kreis, deshalb `clipChildren=false` am Avatar-Wrap,
sonst werden die Scheiben eckig abgeschnitten –, Name und Flip-Zahl darunter). Die Podest-Zeilen
1–3 sind seitlich versetzt (Platz 1 leicht links, Platz 2 deutlich rechts, Platz 3 deutlich
links), ebenfalls mit `clipChildren=false`. Die Story lädt im Hintergrund-Thread je Buddy das
Foto (`BuddyPhotos.load`) und sonst den Avatar (`BuddyAvatars.avatarDrawable`: eigene Config
oder Preset) – ohne Foto erscheint der farbige Avatar auf `story_row_bg`.

## Live-Vorschläge im Reisebuddy-Feld („Neuer Flug“)

 Beim Eintippen eines Namens in eines der drei Reisebuddy-Felder (`et_travel_buddy`,
`et_hinflug_travel_buddy`, `et_rueckflug_travel_buddy` in `fragment_add_entry.xml`) prüft
`AddEntryFragment.updateBuddySuggestions` live, ob der getippte Text (nach dem letzten
Zeilenumbruch) in der Historie vorkommt: Passende Namen aus `TravelBuddyStats.build` über alle
Einträge (häufigste zuerst, max. 5) erscheinen als Popup **direkt über** dem Feld
(`PopupWindow` mit `Gravity.NO_GRAVITY` auf absoluten Bildschirmkoordinaten: Inhalt messen,
untere Kante auf die Oberkante des Feldes; klappt oben nicht genug Platz, erscheint es unter
dem Feld; nicht fokussierbar, damit die Tastatur offen bleibt).
Namen, die in diesem Feld schon als Chip stehen, werden nicht vorgeschlagen. Ein Tipp auf einen
Vorschlag übernimmt ihn als Chip und leert das Feld – wie Enter. Die Namen werden einmal pro
Seitenaufbau im Hintergrund geladen (`loadKnownBuddyNames`); bei Fokusverlust oder leerer
Eingabe klappt das Popup ein.

Auf der Reisebuddy-Detailseite zeigen die Kacheln „Erster/Letzter gemeinsamer Flug" unter dem
Datum die Flugnummer **mit Airline** (z. B. „12.03.2026 · LH 800“). Die Kachel „Zeit zusammen“
trägt unten rechts das Standard-Icon `touch_app` (Material Icons, Apache-2.0; `ic_tap` in `item_stat_tile.xml`, `iv_stat_tile_hint`), das
signalisiert, dass ein Tipp die Einheit wechselt.
Die **fünf Kacheln unter der Karte** (Extrem-Kacheln + „Zeit zusammen“ + Distanz) tragen die
**Primärfarbe** des aktiven Schemas (`addTile` → `applyPrimaryCardBackground(..., useAccent = false)`).
Im Zeitstrahl unten steht der **Punkt jeder Zeile in der Farbe der Reiseart** des Flugs
(`bindTimelineDotFlightType`), innen steht **keine Flugdauer** – der Kreis bleibt leer.
