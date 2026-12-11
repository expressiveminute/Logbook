#!/usr/bin/env python3
"""
Erzeugt die Texturen der Kugel-Ansichten (2048 x 1024, equirektangular, RGB):
    app/src/main/assets/globe/earth_2048.png        Land + gebakte Grenzen (Dashboard-Preview)
    app/src/main/assets/globe/earth_2048_plain.png  reiner Ozean (3D-Detailansicht)

Quelle ist das vorhandene Asset `country_shapes.bin` (Format siehe CountryShapes.kt,
Version 2: int32-Magic "CSHP", Koordinaten als int32 in 1/1440 Grad, lon/lat abwechselnd).

In der Preview werden Land und Laendergrenzen direkt in die Textur gezeichnet (bake): Dort
ist die Kugel eine einzige Textur-Sphaere - Freiraeume zwischen Laendern wie bei getrennten
Vektor-Pfaden sind prinzipiell unmoeglich, und bei der kleinen Preview reicht die
Textur-Aufloesung. In der Detailansicht (WorldWindKotlin) waere die gerasterte Kueste beim
Zoomen verpixelt und wuerde von den Vektor-Linien abweichen, deshalb ist die Detail-Textur
`earth_2048_plain.png` reiner Ozean: Land und Grenzen kommen dort vollstaendig als Vektoren
(direkt aus `country_shapes.bin` gebaut, siehe `GlobeWorldWindShapes.kt`), damit Kueste und
Grenzlinie auf jeder Zoomstufe deckungsgleich sind.

Aufruf: python3 tools/build_globe_texture.py
Farben sind auf den immer dunklen App-Modus abgestimmt (Ozean dunkelblau, Land hellgrau-
blau, Grenzen hell). Nach jeder Aenderung neu laufen lassen; geprueft von
GlobeTextureAssetTest.
"""

import math
import os
import struct
import sys

from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_SRC = os.path.join(ROOT, "app", "src", "main", "assets", "country_shapes.bin")
OUT_DIR = os.path.join(ROOT, "app", "src", "main", "assets", "globe")
OUT = os.path.join(OUT_DIR, "earth_2048.png")
OUT_PLAIN = os.path.join(OUT_DIR, "earth_2048_plain.png")

W, H = 2048, 1024
UNITS_PER_DEGREE = 1440.0
MAGIC = 0x50485343  # "CSHP" little-endian

# Palette (dunkler Modus)
OCEAN_POLE = (9, 20, 38)
OCEAN_EQUATOR = (19, 44, 72)
LAND = (66, 88, 110)
BORDER = (168, 192, 212)
GRATICULE = (170, 200, 230, 26)


def parse_country_shapes(path):
    with open(path, "rb") as f:
        data = f.read()
    off = 0

    def u8():
        nonlocal off
        v = data[off]
        off += 1
        return v

    def i32():
        nonlocal off
        v = struct.unpack_from("<i", data, off)[0]
        off += 4
        return v

    def u16():
        nonlocal off
        v = struct.unpack_from("<H", data, off)[0]
        off += 2
        return v

    def u32():
        nonlocal off
        v = struct.unpack_from("<I", data, off)[0]
        off += 4
        return v

    def f32():
        nonlocal off
        v = struct.unpack_from("<f", data, off)[0]
        off += 4
        return v

    def string():
        n = u8()
        nonlocal off
        s = data[off:off + n].decode("utf-8")
        off += n
        return s

    magic = i32()
    if magic != MAGIC:
        raise ValueError(f"falsches Magic {magic:#x}")
    version = u8()
    if version != 2:
        raise ValueError(f"nicht unterstuetzte Version {version}")
    u8()  # reserviert
    country_count = u16()

    heads = []
    for _ in range(country_count):
        iso2 = data[off:off + 2].decode("ascii")
        off += 2
        first_ring = u32()
        ring_count = u32()
        label_lat = f32()
        label_lon = f32()
        bbox = [f32() for _ in range(4)]
        name_de = string()
        name_en = string()
        heads.append((iso2, first_ring, ring_count, label_lat, label_lon, bbox, name_de, name_en))

    ring_count = u32()
    ring_points = []
    ring_offsets = []
    for _ in range(ring_count):
        ring_points.append(u32())
        ring_offsets.append(u32())
    total = ring_offsets[-1] + ring_points[-1] if ring_count else 0
    coords = []
    for _ in range(total):
        lon = i32() / UNITS_PER_DEGREE
        lat = i32() / UNITS_PER_DEGREE
        coords.append((lon, lat))

    sentinel = f32()
    if sentinel != -90.0:
        raise ValueError(f"Sentinel nicht gefunden: {sentinel}")

    countries = []
    for iso2, first_ring, count, *_ in heads:
        rings = []
        for r in range(first_ring, first_ring + count):
            p, c = ring_offsets[r], ring_points[r]
            if c < 3:
                continue
            rings.append(coords[p:p + c])
        countries.append((iso2, rings))
    return countries


def unwrap_ring(ring):
    """Macht die Laengengrade stetig (Datumslinie): Spruenge > 180 Grad werden um 360 korrigiert."""
    out = [ring[0]]
    prev = ring[0][0]
    shift = 0.0
    for lon, lat in ring[1:]:
        lon += shift
        while lon - prev > 180.0:
            lon -= 360.0
            shift -= 360.0
        while lon - prev < -180.0:
            lon += 360.0
            shift += 360.0
        prev = lon
        out.append((lon, lat))
    return out


def signed_area(ring):
    """Shoelace in lon/lat (y = lat zeigt nach Norden): > 0 = gegen den Uhrzeigersinn."""
    a = 0.0
    for i in range(len(ring)):
        lon1, lat1 = ring[i]
        lon2, lat2 = ring[(i + 1) % len(ring)]
        a += lon1 * lat2 - lon2 * lat1
    return 0.5 * a


def to_xy(lon, lat):
    return ((lon + 180.0) / 360.0 * W, (90.0 - lat) / 180.0 * H)


def render(countries, with_land, with_borders):
    # Aussenring-Orientierung robust bestimmen: der groesste Ring insgesamt
    # (Russland) ist sicher ein Aussenring.
    biggest = max(
        (r for _, rings in countries for r in rings),
        key=lambda r: abs(signed_area(unwrap_ring(r))),
    )
    exterior_sign = 1.0 if signed_area(unwrap_ring(biggest)) > 0 else -1.0

    img = Image.new("RGB", (W, H))
    draw = ImageDraw.Draw(img)

    # Ozean: Verlauf von den Polen (dunkel) zum Aequator (etwas heller).
    for y in range(H):
        t = y / (H - 1)
        s = math.sin(math.pi * t)  # 0 an den Polen, 1 am Aequator
        r = round(OCEAN_POLE[0] + (OCEAN_EQUATOR[0] - OCEAN_POLE[0]) * s)
        g = round(OCEAN_POLE[1] + (OCEAN_EQUATOR[1] - OCEAN_POLE[1]) * s)
        b = round(OCEAN_POLE[2] + (OCEAN_EQUATOR[2] - OCEAN_POLE[2]) * s)
        draw.line([(0, y), (W, y)], fill=(r, g, b))

    if with_borders:
        # Gradnetz alle 30 Grad, sehr dezent, nur auf dem Ozean sichtbar (unter dem Land).
        grat = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        gd = ImageDraw.Draw(grat)
        for lon in range(-180, 181, 30):
            x = (lon + 180.0) / 360.0 * W
            gd.line([(x, 0), (x, H)], fill=GRATICULE, width=1)
        for lat in range(-60, 91, 30):
            y = (90.0 - lat) / 180.0 * H
            gd.line([(0, y), (W, y)], fill=GRATICULE, width=1)
        img = Image.alpha_composite(img.convert("RGBA"), grat).convert("RGB")
        draw = ImageDraw.Draw(img)

    if with_land:
        # Land als Maske: Aussenringe weiß, Loecher (Enklaven) schwarz. Drei
        # X-Offsets (-W, 0, +W) behandeln die Datumslinie.
        mask = Image.new("L", (W, H), 0)
        md = ImageDraw.Draw(mask)
        for _, rings in countries:
            for ring in rings:
                ring = unwrap_ring(ring)
                if len(ring) < 3:
                    continue
                fill = 255 if signed_area(ring) * exterior_sign > 0 else 0
                pts = [to_xy(lon, lat) for lon, lat in ring]
                for off in (-W, 0, W):
                    md.polygon([(x + off, y) for x, y in pts], fill=fill)
        img.paste(LAND, (0, 0), mask)

    if with_borders:
        # Grenzen/Kuesten: alle Ringe als Linie - in die Textur gebaked.
        draw = ImageDraw.Draw(img)
        for _, rings in countries:
            for ring in rings:
                ring = unwrap_ring(ring)
                if len(ring) < 3:
                    continue
                pts = [to_xy(lon, lat) for lon, lat in ring]
                pts.append(pts[0])
                for off in (-W, 0, W):
                    draw.line([(x + off, y) for x, y in pts], fill=BORDER, width=1, joint="curve")
    return img


def main():
    # optional: Quelle als erstes Argument (z. B. country_shapes_110m.bin fuer die Preview oder country_shapes_80m.bin)
    src = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_SRC
    countries = parse_country_shapes(src)
    ring_total = sum(len(rings) for _, rings in countries)
    point_total = sum(len(r) for _, rings in countries for r in rings)
    print(f"{len(countries)} Laender, {ring_total} Ringe, {point_total} Punkte")

    os.makedirs(OUT_DIR, exist_ok=True)
    # Preview: Land + Gradnetz + gebakte Grenzen. Detailansicht: reiner Ozean -
    # Land und Grenzen kommen dort als Vektoren direkt aus country_shapes.bin
    # (GlobeWorldWindShapes.kt).
    for path, with_land, with_borders in ((OUT, True, True), (OUT_PLAIN, False, False)):
        img = render(countries, with_land, with_borders)
        img.save(path, optimize=True)
        size = os.path.getsize(path)
        print(f"geschrieben: {os.path.relpath(path, ROOT)} ({W}x{H}, {size / 1024:.0f} KiB)")
        if size > 3 * 1024 * 1024:
            print("WARNUNG: Textur groesser als 3 MiB", file=sys.stderr)
            sys.exit(1)


if __name__ == "__main__":
    main()
