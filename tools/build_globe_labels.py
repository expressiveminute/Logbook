#!/usr/bin/env python3
"""Baut das Label-Asset für die interaktive Weltkugel (Detailansicht).

Quelle: GeoNames `cities5000` (Orte ab rund 5000 Einwohnern),
https://download.geonames.org/export/dump/cities5000.zip
Lizenz: Creative Commons Attribution 4.0 (Namensnennung GeoNames, siehe
Quellen-Seite in den App-Einstellungen). Deutsche/englische Namen kommen
über `app/src/main/assets/cities.json` (Schreibweise beider Sprachen),
Fallback ist der GeoNames-Name (de) bzw. der ASCII-Name (en).

Pro Land wird die Hauptstadt (feature code PPLC) und eine Handvoll weiterer
großer Städte (Top 6 nach Einwohnerzahl, mindestens 100.000 Einwohner)
genommen. Ländernamen kommen nicht hierher, sondern liegen samt
Beschriftungsanker (labelLat/labelLon) schon in `country_shapes_*.bin`.

Usage:
    python3 tools/build_globe_labels.py
    python3 tools/build_globe_labels.py --cities tmp_ne/cities5000.txt \
        --out app/src/main/assets/globe/city_labels.json

Ausgabe: JSON-Array, ein Eintrag pro Ort:
    [lat, lon, iso2, kind, population, nameDe, nameEn]
    kind: 1 = Hauptstadt, 0 = Stadt, 2 = Meer/Ozean (manuell, iso2 leer, population 0),
          3 = Sehenswürdigkeit/Nationalpark (manuell, population 0)

Manuelle Ergänzungen (MANUAL_CITIES/MANUAL_SEAS/MANUAL_POIS unten): Städte, die
es nicht in die Top 6 eines Landes schaffen bzw. abseits der Zentren liegen
(z. B. Durness, Stornoway, Abu Simbel), Ozean-/Meernamen sowie Sehenswürdigkeiten
und Nationalparks. Ein manueller Stadt-Eintrag, der schon aus cities5000
übernommen wurde, wird automatisch übersprungen.
"""

import argparse
import json
import os
import unicodedata

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

TOP_CITIES_PER_COUNTRY = 6
MIN_CITY_POPULATION = 100_000
CITY_FEATURE_CODES = ("PPL", "PPLA", "PPLA2", "PPLA3", "PPLL", "PPLF")

# Manuelle Städte: (lat, lon, iso2, population, nameDe, nameEn), kind 0.
# population dient nur der Beschriftungs-Priorität auf der Kugel.
MANUAL_CITIES = [
    # Schottland
    (57.1497, -2.0943, "GB", 196670, "Aberdeen", "Aberdeen"),
    (57.4778, -4.2247, "GB", 46872, "Inverness", "Inverness"),
    (58.563828, -4.736318, "GB", 1300, "Durness", "Durness"),
    (58.2130, -6.3880, "GB", 8000, "Stornoway", "Stornoway"),
    # Deutschland
    (54.7818, 9.4370, "DE", 92908, "Flensburg", "Flensburg"),
    (54.0949, 13.3808, "DE", 59400, "Greifswald", "Greifswald"),
    (47.9990, 7.8421, "DE", 231195, "Freiburg im Breisgau", "Freiburg"),
    (51.2277, 6.7735, "DE", 653253, "Düsseldorf", "Dusseldorf"),
    (51.5136, 7.4653, "DE", 593317, "Dortmund", "Dortmund"),
    (50.9375, 6.9603, "DE", 1086988, "Köln", "Cologne"),
    (53.5511, 9.9937, "DE", 1851503, "Hamburg", "Hamburg"),
    # USA
    (39.7392, -104.9903, "US", 715522, "Denver", "Denver"),
    (41.8781, -87.6298, "US", 2746388, "Chicago", "Chicago"),
    (34.0522, -118.2437, "US", 3898747, "Los Angeles", "Los Angeles"),
    (37.7749, -122.4194, "US", 873965, "San Francisco", "San Francisco"),
    (33.4484, -112.0740, "US", 1608139, "Phoenix", "Phoenix"),
    (32.2226, -110.9747, "US", 542629, "Tucson", "Tucson"),
    (30.2672, -97.7431, "US", 978908, "Austin", "Austin"),
    (25.7617, -80.1918, "US", 442241, "Miami", "Miami"),
    (40.7608, -111.8910, "US", 200591, "Salt Lake City", "Salt Lake City"),
    (35.0844, -106.6504, "US", 564243, "Albuquerque", "Albuquerque"),
    (35.4676, -97.5164, "US", 681054, "Oklahoma City", "Oklahoma City"),
    (35.1495, -90.0490, "US", 633104, "Memphis", "Memphis"),
    (28.5383, -81.3792, "US", 309282, "Orlando", "Orlando"),
    (27.9506, -82.4572, "US", 384959, "Tampa", "Tampa"),
    (35.2271, -80.8431, "US", 874579, "Charlotte", "Charlotte"),
    (32.7765, -79.9311, "US", 150227, "Charleston", "Charleston"),
    (39.9526, -75.1652, "US", 1603797, "Philadelphia", "Philadelphia"),
    (40.7128, -74.0060, "US", 8804190, "New York", "New York"),
    (42.3601, -71.0589, "US", 675647, "Boston", "Boston"),
    (42.3314, -83.0458, "US", 639111, "Detroit", "Detroit"),
    (41.2565, -95.9345, "US", 478192, "Omaha", "Omaha"),
    (47.6062, -122.3321, "US", 737015, "Seattle", "Seattle"),
    (45.5152, -122.6784, "US", 652503, "Portland", "Portland"),
    (36.1699, -115.1398, "US", 641903, "Las Vegas", "Las Vegas"),
    # Usbekistan
    (39.7747, 64.4225, "UZ", 280000, "Bukahra", "Bukhara"),
    (41.3775, 60.3600, "UZ", 92000, "Khiva", "Khiva"),
    # Indonesien
    (-8.6705, 115.2126, "ID", 897300, "Denpasar", "Denpasar"),
    # Oman
    (19.6634, 57.7069, "OM", 13000, "Duqm", "Duqm"),
    # Ägypten
    (27.2579, 33.8116, "EG", 180000, "Hurghada", "Hurghada"),
    (25.0672, 34.9018, "EG", 12000, "Marsa Alam", "Marsa Alam"),
    (27.9158, 34.3299, "EG", 73000, "Scharm el-Scheich", "Sharm El Sheikh"),
    (25.6872, 32.6396, "EG", 350000, "Luxor", "Luxor"),
    (24.0889, 32.8998, "EG", 300000, "Assuan", "Aswan"),
    (22.3372, 31.6256, "EG", 5000, "Abu Simbel", "Abu Simbel"),
]

# Ozeane und Meere: (lat, lon, nameDe, nameEn), kind 2, iso2 leer.
# Der Anker liegt mitten im Gewässer, fern der Küstenbeschriftungen.
MANUAL_SEAS = [
    (30.0, -40.0, "Atlantik", "Atlantic Ocean"),
    (-15.0, -150.0, "Pazifik", "Pacific Ocean"),
    (-20.0, 80.0, "Indischer Ozean", "Indian Ocean"),
    (80.0, 0.0, "Arktischer Ozean", "Arctic Ocean"),
    (-65.0, 0.0, "Südlicher Ozean", "Southern Ocean"),
    (35.5, 18.0, "Mittelmeer", "Mediterranean Sea"),
    (15.0, -75.0, "Karibisches Meer", "Caribbean Sea"),
    (56.0, 3.5, "Nordsee", "North Sea"),
    (58.5, 19.5, "Ostsee", "Baltic Sea"),
    (43.5, 34.0, "Schwarzes Meer", "Black Sea"),
    (20.0, 38.5, "Rotes Meer", "Red Sea"),
    (27.0, 51.5, "Persischer Golf", "Persian Gulf"),
    (25.0, -90.0, "Golf von Mexiko", "Gulf of Mexico"),
    (58.0, -175.0, "Beringmeer", "Bering Sea"),
    (40.0, 135.0, "Japanisches Meer", "Sea of Japan"),
    (14.0, 114.0, "Südchinesisches Meer", "South China Sea"),
    (-18.0, 155.0, "Korallenmeer", "Coral Sea"),
    (-40.0, 160.0, "Tasmansee", "Tasman Sea"),
    (18.0, 65.0, "Arabisches Meer", "Arabian Sea"),
    (14.0, 88.0, "Golf von Bengalen", "Bay of Bengal"),
    (60.0, -85.0, "Hudson Bay", "Hudson Bay"),
]

# Sehenswürdigkeiten und Nationalparks: (lat, lon, iso2, nameDe, nameEn), kind 3.
# Werden auf der Kugel braun beschriftet (Tier POI).
MANUAL_POIS = [
    # Sehenswürdigkeiten
    (29.9792, 31.1342, "EG", "Pyramiden von Giza", "Pyramids of Giza"),
    (40.4319, 116.5704, "CN", "Große Mauer", "Great Wall of China"),
    (36.0544, -112.1401, "US", "Grand Canyon", "Grand Canyon"),
    (43.8791, -103.4591, "US", "Mount Rushmore", "Mount Rushmore"),
    (40.6892, -74.0445, "US", "Freiheitsstatue", "Statue of Liberty"),
    (37.8199, -122.4783, "US", "Golden Gate Bridge", "Golden Gate Bridge"),
    (48.8584, 2.2945, "FR", "Eiffelturm", "Eiffel Tower"),
    (41.8902, 12.4922, "IT", "Kolosseum", "Colosseum"),
    (41.4036, 2.1744, "ES", "Sagrada Família", "Sagrada Familia"),
    (27.1751, 78.0421, "IN", "Taj Mahal", "Taj Mahal"),
    (-33.8568, 151.2153, "AU", "Opernhaus Sydney", "Sydney Opera House"),
    (-25.3444, 131.0369, "AU", "Uluru", "Uluru (Ayers Rock)"),
    (-22.9519, -43.2105, "BR", "Christus-Erlöser", "Christ the Redeemer"),
    (-13.1631, -72.5450, "PE", "Machu Picchu", "Machu Picchu"),
    (51.1788, -1.8262, "GB", "Stonehenge", "Stonehenge"),
    (51.5007, -0.1246, "GB", "Big Ben", "Big Ben"),
    (37.9715, 23.7267, "GR", "Akropolis", "Acropolis of Athens"),
    (30.3285, 35.4444, "JO", "Petra", "Petra"),
    (20.6843, -88.5678, "MX", "Chichén Itzá", "Chichen Itza"),
    (43.0962, -79.0377, "US", "Niagarafälle", "Niagara Falls"),
    (31.7767, 35.2354, "IL", "Felsenmoschee", "Dome of the Rock"),
    (13.4125, 103.8670, "KH", "Angkor Wat", "Angkor Wat"),
    (35.3606, 138.7274, "JP", "Fujisan", "Mount Fuji"),
    (52.5163, 13.3777, "DE", "Brandenburger Tor", "Brandenburg Gate"),
    (47.5576, 10.7498, "DE", "Schloss Neuschwanstein", "Neuschwanstein Castle"),
    # Nationalparks
    (44.4280, -110.5885, "US", "Yellowstone-Nationalpark", "Yellowstone National Park"),
    (37.8651, -119.5383, "US", "Yosemite-Nationalpark", "Yosemite National Park"),
    (-2.3333, 34.8333, "TZ", "Serengeti-Nationalpark", "Serengeti National Park"),
    (-23.9884, 31.5547, "ZA", "Krüger-Nationalpark", "Kruger National Park"),
    (51.4968, -115.9281, "CA", "Banff-Nationalpark", "Banff National Park"),
    (44.8654, 15.5820, "HR", "Nationalpark Plitvicer Seen", "Plitvice Lakes National Park"),
    (27.9881, 86.9250, "NP", "Sagarmatha-Nationalpark", "Sagarmatha National Park"),
]


def norm(name):
    """Normalisiert einen Ortsnamen für den Abgleich (Groß/Klein, Akzente, Satzzeichen)."""
    s = unicodedata.normalize("NFKD", name)
    s = "".join(c for c in s if not unicodedata.combining(c))
    return "".join(c for c in s.lower() if c.isalnum())


def load_name_index(path):
    """cities.json: normalisierte Namen (key/de/en) -> (nameDe, nameEn)."""
    index = {}
    with open(path, encoding="utf-8") as handle:
        data = json.load(handle)
    for key, values in data.items():
        de = values[4] if len(values) > 4 and values[4] else key
        en = values[5] if len(values) > 5 and values[5] else key
        for cand in (key, de, en):
            n = norm(cand)
            if n and n not in index:
                index[n] = (de, en)
    return index


def localized(f, name_index):
    """(de, en)-Namen eines cities5000-Eintrags über cities.json, sonst Fallback."""
    name = f[1]
    ascii_name = f[2] if len(f) > 2 else name
    for cand in (name, ascii_name):
        hit = name_index.get(norm(cand))
        if hit:
            return hit
    return (name, ascii_name)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--cities", default=os.path.join(HERE, "tmp_ne", "cities5000.txt"))
    parser.add_argument(
        "--names", default=os.path.join(HERE, "app", "src", "main", "assets", "cities.json")
    )
    parser.add_argument(
        "--out", default=os.path.join(HERE, "app", "src", "main", "assets", "globe", "city_labels.json")
    )
    args = parser.parse_args()

    name_index = load_name_index(args.names)

    capitals = {}  # iso2 -> (population, fields)
    cities = {}    # iso2 -> [(population, fields)]
    with open(args.cities, encoding="utf-8") as handle:
        for line in handle:
            f = line.rstrip("\n").split("\t")
            if len(f) < 15:
                continue
            fclass, fcode, iso2 = f[6], f[7], f[8]
            if fclass != "P" or len(iso2) != 2 or iso2 == "-99":
                continue
            try:
                lat, lon = float(f[4]), float(f[5])
                pop = int(f[14]) if f[14] else 0
            except ValueError:
                continue
            if abs(lat) > 85.0:
                continue
            if fcode == "PPLC":
                cur = capitals.get(iso2)
                if cur is None or pop > cur[0]:
                    capitals[iso2] = (pop, f)
            elif fcode in CITY_FEATURE_CODES and pop >= MIN_CITY_POPULATION:
                cities.setdefault(iso2, []).append((pop, f))

    out = []
    for iso2 in sorted(capitals):
        pop, f = capitals[iso2]
        de, en = localized(f, name_index)
        out.append([round(float(f[4]), 4), round(float(f[5]), 4), iso2, 1, pop, de, en])

    cap_ids = {f[0] for _, f in capitals.values()}
    city_count = 0
    for iso2 in sorted(cities):
        rows = sorted(cities[iso2], key=lambda t: -t[0])
        taken = 0
        for pop, f in rows:
            if taken >= TOP_CITIES_PER_COUNTRY:
                break
            if f[0] in cap_ids:
                continue  # Hauptstadt nicht doppelt als Stadt führen
            de, en = localized(f, name_index)
            out.append([round(float(f[4]), 4), round(float(f[5]), 4), iso2, 0, pop, de, en])
            taken += 1
            city_count += 1

    # Manuelle Städte anhängen, soweit sie nicht schon aus cities5000 kamen.
    seen = set()
    for e in out:
        seen.add((e[2], norm(e[5])))
        seen.add((e[2], norm(e[6])))
    manual_cities = 0
    for lat, lon, iso2, pop, de, en in MANUAL_CITIES:
        if (iso2, norm(de)) in seen or (iso2, norm(en)) in seen:
            continue  # schon über cities5000/top-N übernommen
        seen.add((iso2, norm(de)))
        out.append([round(lat, 4), round(lon, 4), iso2, 0, pop, de, en])
        manual_cities += 1
    # Ozeane/Meere: kind 2, kein Land.
    for lat, lon, de, en in MANUAL_SEAS:
        out.append([round(lat, 4), round(lon, 4), "", 2, 0, de, en])
    # Sehenswürdigkeiten/Nationalparks: kind 3.
    manual_pois = 0
    for lat, lon, iso2, de, en in MANUAL_POIS:
        if (iso2, norm(de)) in seen or (iso2, norm(en)) in seen:
            continue
        seen.add((iso2, norm(de)))
        out.append([round(lat, 4), round(lon, 4), iso2, 3, 0, de, en])
        manual_pois += 1

    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump(out, handle, ensure_ascii=False, separators=(",", ":"))
    size = os.path.getsize(args.out)
    print(
        "%d Hauptstädte (%d Laender), %d Städte + %d manuelle Städte + %d Meere + %d POIs"
        " -> %s (%.0f KiB)"
        % (len(capitals), len(capitals), city_count, manual_cities, len(MANUAL_SEAS),
           manual_pois, os.path.relpath(args.out, HERE), size / 1024)
    )


if __name__ == "__main__":
    main()
