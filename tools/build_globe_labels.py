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
    [lat, lon, iso2, kind, population, nameDe, nameEn]   kind: 1 = Hauptstadt
"""

import argparse
import json
import os
import unicodedata

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

TOP_CITIES_PER_COUNTRY = 6
MIN_CITY_POPULATION = 100_000
CITY_FEATURE_CODES = ("PPL", "PPLA", "PPLA2", "PPLA3", "PPLL", "PPLF")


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

    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump(out, handle, ensure_ascii=False, separators=(",", ":"))
    size = os.path.getsize(args.out)
    print(
        "%d Hauptstädte (%d Laender), %d Städte -> %s (%.0f KiB)"
        % (len(capitals), len(capitals), city_count, os.path.relpath(args.out, HERE), size / 1024)
    )


if __name__ == "__main__":
    main()
