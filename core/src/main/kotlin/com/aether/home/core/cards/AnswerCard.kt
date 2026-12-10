package com.aether.home.core.cards

/*
 * Echo-Show-artige Antwort-Karten: Zusätzlich zur Sprachausgabe erscheint bei passenden
 * Anfragen (Wetter, Timer, Liste, Systemstatus, ÖPNV, Briefing, Aether Fast Drop) eine große Karte.
 */
enum class CardKind(val icon: String) {
    WEATHER("partly_cloudy_day"),
    TIMER("timer"),
    LIST("checklist"),
    NOTES("sticky_note"),
    SYSTEM("monitor_heart"),
    NETWORK("lan"),
    TRANSIT("directions_bus"),
    BRIEFING("wb_sunny"),
    CALENDAR("event"),
    DROP("download"),
    ROUTINE("bolt"),
    IMAGE("image"),
    VISION("visibility"),
    INFO("info"),
}

data class AnswerCard(
    val kind: CardKind,
    val title: String,
    val headline: String = "",
    val lines: List<String> = emptyList(),
    /** Aktion auf der Karte (z. B. „An Handy senden“) – Bezeichnung + Befehl. */
    val actions: List<Pair<String, String>> = emptyList(),
    /** Anzeigedauer. */
    val durationMs: Long = 20_000,
    val createdAt: Long = System.currentTimeMillis(),
    /** Bild aus dem App-Speicher (generiert oder analysiert) – wird groß angezeigt. */
    val imagePath: String? = null,
) {
    companion object {
        const val MAX_LINES = 8

        fun of(kind: CardKind, title: String, headline: String, lines: List<String>, actions: List<Pair<String, String>> = emptyList()) =
            AnswerCard(kind, title, headline, lines.take(MAX_LINES), actions, durationMs = (12_000L + lines.size * 2_500L).coerceAtMost(45_000L))
    }
}

/** Welcher Karten-Typ passt zu einer ausgeführten Konnektor-Fähigkeit? */
object Cards {
    fun kindForBuiltin(builtin: String?): CardKind? = when {
        builtin == null -> null
        builtin.startsWith("weather.") -> CardKind.WEATHER
        builtin.startsWith("calendar.upcoming") -> CardKind.CALENDAR
        builtin.startsWith("lists.") -> CardKind.LIST
        builtin == "monitor.status" -> CardKind.SYSTEM
        builtin == "monitor.hosts" || builtin == "monitor.host" -> CardKind.NETWORK
        builtin.startsWith("transit.") -> CardKind.TRANSIT
        builtin.startsWith("image.") -> CardKind.IMAGE
        builtin.startsWith("camera.describe") || builtin.startsWith("camera.read") || builtin.startsWith("vision.") -> CardKind.VISION
        else -> null
    }
}
