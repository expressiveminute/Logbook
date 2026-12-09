package com.highfly.logbook

/**
 * Auswertung der erfassten Sitzplätze. Ohne Android-Abhängigkeiten, damit
 * das Parsen und die Position im Flugzeug im Test geprüft werden können.
 *
 * Ein Sitzplatz besteht aus Reihe (Zahl) und Buchstabe (A, B, C, ...).
 * A ist immer links am Fenster. Bei Kurzstreckenflugzeugen (3+3-Bestuhlung)
 * ist F rechts am Fenster, bei Langstreckenflugzeugen (3+4+3) ist K rechts
 * am Fenster. Welches Layout gilt, bestimmt [AircraftLayout.resolve] anhand
 * des Flugzeugtyps im Eintrag.
 *
 * Die Position wird als Bruchteil von vorne (0) bis hinten (1) angegeben:
 * Je kleiner die Reihe, desto weiter vorne. Innerhalb der Reihe zählt der
 * Buchstabe von links (A) nach rechts.
 *
 * Jeder Platz landet in genau einer von drei Kategorien: Fenster
 * ([Seat.isWindow]), Gang ([Seat.isAisle]) oder Mittelsitz (beides nicht) –
 * die Detailseite zeigt die drei Kategorien mit Icons und Anzahl.
 */
object SeatStats {

    /** Ein geparster Sitzplatz. */
    data class Seat(
        val row: Int,
        val letter: Char,
        /** 0 = ganz vorne, 1 = ganz hinten (geschätzt aus der Reihe). */
        val frontFraction: Float,
        /** 0 = ganz links (Fenster), 1 = ganz rechts (Fenster). */
        val sideFraction: Float,
        /** true, wenn der Platz am Fenster sitzt (A oder rechter Fensterplatz). */
        val isWindow: Boolean,
        /** true, wenn der Platz am Gang sitzt. */
        val isAisle: Boolean
    ) {
        /** true, wenn der Platz weder Fenster noch Gang ist. */
        val isMiddle: Boolean get() = !isWindow && !isAisle
    }

    /** Ergebnis der Auswertung aller Sitzplätze. */
    data class Summary(
        /** Anzahl der Einträge mit Sitzplatz. */
        val total: Int,
        /** Durchschnittliche Position von vorne (0..1). */
        val avgFrontFraction: Float,
        /** Durchschnittliche Position von links (0..1). */
        val avgSideFraction: Float,
        /** Wie oft am Fenster gesessen. */
        val windowCount: Int,
        /** Wie oft in der Mitte gesessen. */
        val middleCount: Int,
        /** Wie oft am Gang gesessen. */
        val aisleCount: Int,
        /** Häufigste Reihe. */
        val mostCommonRow: Int?,
        /** Häufigster Buchstabe. */
        val mostCommonLetter: Char?
    ) {
        /** Anteil Fensterplätze (0..1), 0 bei leerer Auswertung. */
        val windowFraction: Float get() = if (total == 0) 0f else windowCount.toFloat() / total
        /** Anteil Gangplätze (0..1), 0 bei leerer Auswertung. */
        val aisleFraction: Float get() = if (total == 0) 0f else aisleCount.toFloat() / total
    }

    /**
     * Parst einen Sitzplatz-String wie "1A", "24D" oder "12F".
     * Gibt null zurück, wenn das Format nicht erkannt wird.
     *
     * @param layout Optionales Kabinenlayout. Bestimmt die Gesamtzahl der
     *   Reihen (für [Seat.frontFraction]) und den rechten Fensterplatz
     *   (für [Seat.sideFraction] und [Seat.isWindow]). Ohne Layout werden
     *   40 Reihen und K als rechter Fensterplatz angenommen.
     */
    fun parse(seat: String?, layout: AircraftLayout.Layout = AircraftLayout.DEFAULT): Seat? {
        val trimmed = seat?.trim()?.uppercase() ?: return null
        if (trimmed.length < 2 || trimmed.length > 4) return null
        // Format: Zahl gefolgt von Buchstabe, z. B. "1A", "24D", "12F"
        val rowEnd = trimmed.indexOfFirst { it.isLetter() }
        if (rowEnd <= 0) return null
        val row = trimmed.substring(0, rowEnd).toIntOrNull() ?: return null
        if (row <= 0 || row > 100) return null
        val letter = trimmed.substring(rowEnd)
        if (letter.length != 1 || !letter[0].isLetter()) return null
        val letterChar = letter[0]

        // Rechter Fensterplatz hängt vom Layout ab (F bei 3+3, K bei 3+4+3).
        val maxLetter = layout.rightWindowLetter
        val letterRange = (maxLetter - 'A').coerceAtLeast(1)
        val sideFraction = (letterChar - 'A').toFloat() / letterRange
        val isWindow = letterChar == 'A' || letterChar == maxLetter

        // Gangplätze: C und letzter Buchstabe der linken Seite (bei 3+3: C,
        // bei 3+4+3: C und G), sowie erster und letzter Buchstabe der
        // rechten Seite (bei 3+3: D, bei 3+4+3: H und K – K ist aber Fenster).
        // Allgemein: die Buchstaben direkt neben den Gängen.
        val aisleLetters = mutableSetOf<Char>()
        for (aisleIdx in layout.aisleAfter) {
            // Buchstabe vor dem Gang (linke Seite des Gangs)
            if (aisleIdx >= 0 && aisleIdx < layout.seatLetters.size) {
                aisleLetters.add(layout.seatLetters[aisleIdx])
            }
            // Buchstabe nach dem Gang (rechte Seite des Gangs)
            if (aisleIdx + 1 < layout.seatLetters.size) {
                aisleLetters.add(layout.seatLetters[aisleIdx + 1])
            }
        }
        val isAisle = letterChar in aisleLetters && !isWindow

        // Front: Reihe 1 ist vorne, letzte Reihe hinten.
        val frontFraction = (row - 1).toFloat() / (layout.totalRows - 1).coerceAtLeast(1)

        return Seat(
            row = row,
            letter = letterChar,
            frontFraction = frontFraction.coerceIn(0f, 1f),
            sideFraction = sideFraction.coerceIn(0f, 1f),
            isWindow = isWindow,
            isAisle = isAisle
        )
    }

    /**
     * Wertet alle Sitzplätze aus den Einträgen aus. Einträge ohne Sitzplatz
     * oder mit ungültigem Format werden übersprungen.
     *
     * @param layout Das Kabinenlayout, das für die Positionen verwendet wird.
     *   Wird üblicherweise über [AircraftLayout.mostCommonLayout] aus den
     *   Einträgen ermittelt.
     */
    fun summarize(
        entries: List<LogbookEntry>,
        layout: AircraftLayout.Layout = AircraftLayout.DEFAULT
    ): Summary {
        val seats = entries.mapNotNull { parse(it.seat, layout) }
        if (seats.isEmpty()) {
            return Summary(0, 0f, 0f, 0, 0, 0, null, null)
        }
        val total = seats.size
        val avgFront = seats.map { it.frontFraction }.average().toFloat()
        val avgSide = seats.map { it.sideFraction }.average().toFloat()
        val windowCount = seats.count { it.isWindow }
        val aisleCount = seats.count { it.isAisle }
        val middleCount = seats.count { it.isMiddle }
        val rowCounts = seats.groupingBy { it.row }.eachCount()
        val letterCounts = seats.groupingBy { it.letter }.eachCount()
        val mostCommonRow = rowCounts.maxByOrNull { it.value }?.key
        val mostCommonLetter = letterCounts.maxByOrNull { it.value }?.key

        return Summary(
            total = total,
            avgFrontFraction = avgFront,
            avgSideFraction = avgSide,
            windowCount = windowCount,
            middleCount = middleCount,
            aisleCount = aisleCount,
            mostCommonRow = mostCommonRow,
            mostCommonLetter = mostCommonLetter
        )
    }
}
