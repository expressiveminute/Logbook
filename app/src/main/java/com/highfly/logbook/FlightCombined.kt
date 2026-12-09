package com.highfly.logbook

/**
 * Fluggesellschaft und Flugnummer stehen in einem einzigen Kästchen, getrennt
 * durch ein Leerzeichen: "LH 400". Der Trenner ist wichtig, weil die Datenbank
 * zwei getrennte Felder hält und beim Bearbeiten eines gespeicherten Eintrags
 * wieder auseinandergefuehrt werden muessen - ohne Trenner ist nicht mehr zu
 * erkennen, wo die Fluggesellschaft endet und die Flugnummer beginnt.
 *
 * Solange der Nutzer tippt, ist der Trenner noch nicht getippt. Dann gelten die
 * ersten beiden Zeichen als Fluggesellschaft, alles dahinter als Nummer - auch
 * wenn der Code aus Buchstabe und Ziffer besteht ("U2 111" easyJet, "9W 123").
 * Eine laengere Buchstabenfolge am Anfang bleibt ebenfalls ganz
 * ("DLH 220", Bestandsdaten wie "Lufthansa 1172"), damit ICAO-Codes und lange
 * Namen nicht zerschnitten werden. Reine Ziffern am Anfang sind eine Nummer
 * ohne Gesellschaft.
 */
object FlightCombined {

    private const val SEPARATOR = ' '

    /** Die hoechstens [MAX_CODE_LENGTH] Zeichen am Anfang gelten als Code. */
    private const val MAX_CODE_LENGTH = 3

    /**
     * Laenge des Fluggesellschaft-Codes am Anfang von [text] (ohne Trenner):
     * die fuehrende Buchstabenfolge (IATA zwei Buchstaben, ICAO drei, laengere
     * Namen bei Bestandsdaten). Ein einzelner Buchstabe plus Ziffer ist ebenso
     * ein IATA-Code ("U2"), ebenso Ziffer plus Buchstabe ("9W"). Stehen am
     * Anfang zwei Ziffern, ist es eine reine Flugnummer ohne Gesellschaft.
     */
    private fun codeLength(text: String): Int {
        val letters = text.takeWhile { it.isLetter() }
        return when {
            letters.length >= 2 -> letters.length
            letters.length == 1 && text.length > 1 && text[1].isDigit() -> 2
            letters.isEmpty() && text.length > 1 && text[1].isLetter() -> 2
            else -> letters.length
        }
    }

    /**
     * Beide Felder fuer das Kästchen zusammenfuehren. Was fehlt, bleibt weg -
     * ein Eintrag ohne Flugnummer soll nicht als "LH " im Kästchen stehen.
     */
    fun format(airline: String?, flightNumber: String?): String {
        val code = airline?.trim().orEmpty()
        val number = flightNumber?.trim().orEmpty()
        return when {
            code.isEmpty() -> number
            number.isEmpty() -> code
            else -> "$code$SEPARATOR$number"
        }
    }

    /**
     * Das Kästchen wieder in die beiden Felder zerlegen: Fluggesellschaft in
     * Grossbuchstaben, Flugnummer so wie getippt. Ohne Trenner gelten die
     * ersten beiden Zeichen als Fluggesellschaft - auch bei Buchstabe plus
     * Ziffer ("U2111" -> "U2" / "111"); eine laengere Buchstabenfolge bleibt
     * ganz ("DLH220" -> "DLH" / "220").
     */
    fun split(combined: String): Pair<String, String> {
        val text = combined.trim()
        if (text.isEmpty()) return Pair("", "")
        val separator = text.indexOfFirst { it.isWhitespace() }
        if (separator >= 0) {
            return Pair(
                text.substring(0, separator).uppercase(),
                text.substring(separator + 1).trim()
            )
        }
        val codeLen = codeLength(text)
        return Pair(text.substring(0, codeLen).uppercase(), text.substring(codeLen).trim())
    }

    /**
     * Vorschlag fuer die Flugnummer des Rueckflugs: die Nummer des Hinflugs wird
     * eins hoeher, damit nicht zwei Eintraege dieselbe Nummer bekommen. Eine
     * selbst eingetippte Nummer hat Vorrag. Eine Nummer ohne Ziffern und eine
     * leere Angabe bleiben unveraendert.
     */
    fun nextNumber(current: String?): String {
        val trimmed = current?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val digits = trimmed.takeLastWhile { it.isDigit() }
        if (digits.isEmpty()) return trimmed
        val prefix = trimmed.dropLast(digits.length)
        val incremented = digits.toLongOrNull()?.plus(1)?.toString() ?: digits
        return prefix + incremented.padStart(digits.length, '0')
    }

    /**
     * Der Code am Anfang des Kästchens wird gross geschrieben, damit dort auch
     * dann "LH" und nicht "lh" steht (bei "U2" aendert sich die Ziffer nicht).
     * Zusaetzlich kommt die Cursorposition zurueck: Nach den ersten beiden
     * Zeichen steht er am Leerzeichenanfang, damit die Flugnummer direkt daneben
     * getippt wird. Laenger als zwei Zeichen lange Gesellschaften (z. B.
     * "Lufthansa") und ein schon vorhandenes Leerzeichen lassen den Cursor am
     * Ende stehen.
     */
    fun capitalizeTyped(combined: String): Pair<String, Int> {
        val codeLen = codeLength(combined)
        if (codeLen == 0) return combined to combined.length
        val text = combined.substring(0, codeLen).uppercase() + combined.substring(codeLen)
        val caret = if (codeLen <= 2 && !text.contains(SEPARATOR)) {
            codeLen
        } else {
            text.length
        }
        return text to caret
    }

    /**
     * Was beim Tippen im Kästchen steht. Nach dem Code (zwei oder drei Zeichen,
     * auch Buchstabe plus Ziffer wie bei "U2") wird das Leerzeichen von selbst
     * gesetzt, sobald die Nummer folgt, damit der Nutzer es nicht selbst tippen
     * muss. Fuehrende Leerzeichen fallen weg.
     */
    fun normalizeTyped(combined: String): String {
        val text = combined.trimStart()
        if (text.any { it.isWhitespace() }) return text
        val codeLen = codeLength(text)
        return if (codeLen in 1..MAX_CODE_LENGTH && codeLen < text.length) {
            text.substring(0, codeLen) + SEPARATOR + text.substring(codeLen)
        } else {
            text
        }
    }
}