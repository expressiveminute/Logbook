package com.highfly.logbook

import java.time.format.DateTimeFormatter

/**
 * Freitextsuche über die Einträge der Seite „Einträge“.
 *
 * Die Anfrage wird in einzelne Wörter (Tokens) zerlegt; jeder Token muss
 * irgendwo in den durchsuchbaren Inhalten des Eintrags vorkommen (UND-Verknüpfung
 * über alle Felder). Dadurch lassen sich Felder kombinieren, z. B. findet
 * „A320 Max 2026 BOS“ den Flug LH424 MUC-BOS am 12.12.2026 mit Reisebuddy Max
 * und Muster A320.
 *
 * Ohne Android-Abhängigkeiten, damit die Suche im Test prüfbar ist.
 */
object EntrySearch {

    private val WHITESPACE = Regex("\\s+")

    /**
     * Datumsformate, in denen das Flugdatum durchsuchbar ist: deutsch
     * (dd.MM.yyyy, wie angezeigt) und ISO (yyyy-MM-dd, wie in der CSV).
     */
    private val DATE_FORMATS = listOf(
        DateTimeFormatter.ofPattern("dd.MM.yyyy"),
        DateTimeFormatter.ISO_LOCAL_DATE,
    )

    /**
     * Alle durchsuchbaren Inhalte eines Eintrags als ein Text. Neben den
     * Einzelfeldern stehen kombinierte Formen, damit „LH424“ und „MUC-BOS“
     * als ein Wort gefunden werden (airline + flightNumber bzw. from-to).
     */
    fun searchableText(entry: LogbookEntry): String {
        val parts = mutableListOf<String>()
        entry.airline?.let { airline ->
            parts += airline
            entry.flightNumber?.let { number -> parts += airline + number }
        }
        entry.flightNumber?.let { parts += it }
        parts += entry.fromAirport
        parts += entry.toAirport
        parts += "${entry.fromAirport}-${entry.toAirport}"
        entry.aircraftType?.let { parts += it }
        entry.registration?.let { parts += it }
        entry.comment?.let { parts += it }
        entry.flightType?.let { parts += it }
        entry.classType?.let { parts += it }
        entry.travelBuddy?.let { parts += it }
        entry.seat?.let { parts += it }
        entry.function?.let { parts += it }
        entry.fromCountry?.let { parts += it }
        entry.toCountry?.let { parts += it }
        DATE_FORMATS.forEach { parts += entry.date.format(it) }
        return parts.joinToString(" ").lowercase()
    }

    /**
     * Trifft die Freitextanfrage [query] auf den Eintrag? Leer bedeutet Ja.
     * Groß-/Kleinschreibung ist egal; jedes Wort der Anfrage muss in
     * [searchableText] des Eintrags vorkommen.
     */
    fun matches(entry: LogbookEntry, query: String): Boolean {
        val tokens = query.lowercase()
            .split(WHITESPACE)
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        val text = searchableText(entry)
        return tokens.all { text.contains(it) }
    }
}
