package com.aether.home.core.connectors

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * Versteht einfache deutsche Zeitangaben für den Kalender-Konnektor:
 * „heute um 15 Uhr“, „morgen 9:30“, „übermorgen“, „am Freitag um 18 Uhr“,
 * „am 24.12. um 20 Uhr“, „in 2 Stunden“, „in 30 Minuten“.
 * Ohne Uhrzeit: 9:00 Uhr. Liegt eine Uhrzeit „heute“ schon in der Vergangenheit, wird morgen genommen.
 */
object GermanDateTime {

    data class Result(val dateTime: LocalDateTime, val hasTime: Boolean)

    private val weekdays = mapOf(
        "montag" to DayOfWeek.MONDAY, "dienstag" to DayOfWeek.TUESDAY, "mittwoch" to DayOfWeek.WEDNESDAY,
        "donnerstag" to DayOfWeek.THURSDAY, "freitag" to DayOfWeek.FRIDAY, "samstag" to DayOfWeek.SATURDAY,
        "sonnabend" to DayOfWeek.SATURDAY, "sonntag" to DayOfWeek.SUNDAY,
    )
    private val relative = Regex("in\\s+(\\S+)\\s+(minute|minuten|stunde|stunden|tag|tagen)")
    private val date = Regex("(\\d{1,2})\\.\\s?(\\d{1,2})\\.(\\d{2,4})?")
    private val time = Regex("(?:um\\s+)?(\\d{1,2})(?:[:.](\\d{2}))?\\s*uhr|um\\s+(\\d{1,2})(?:[:.](\\d{2}))?|(\\d{1,2}):(\\d{2})")

    fun parse(input: String, now: LocalDateTime): Result? {
        val s = StoreSearch.fold(input).let { " $it " }
        val raw = input.lowercase()

        relative.find(s)?.let { m ->
            val n = GermanNumbers.parseWord(m.groupValues[1])?.toLong() ?: m.groupValues[1].toLongOrNull() ?: return@let
            val dt = when {
                m.groupValues[2].startsWith("minute") -> now.plusMinutes(n)
                m.groupValues[2].startsWith("stunde") -> now.plusHours(n)
                else -> now.plusDays(n)
            }
            return Result(dt.withSecond(0).withNano(0), true)
        }

        var day: LocalDate? = when {
            " uebermorgen " in s -> now.toLocalDate().plusDays(2)
            " heute " in s -> now.toLocalDate() // auch „heute morgen“ = heute früh
            " morgen " in s -> now.toLocalDate().plusDays(1)
            else -> null
        }
        if (day == null) {
            weekdays.entries.firstOrNull { " ${it.key} " in s }?.let { (_, dow) ->
                day = now.toLocalDate().with(TemporalAdjusters.next(dow)).let { next ->
                    if (now.dayOfWeek == dow) now.toLocalDate() else next
                }
            }
        }
        date.find(raw)?.let { m ->
            val d = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt()
            val y = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
            runCatching {
                var candidate = LocalDate.of(y ?: now.year, mo, d)
                if (y == null && candidate.isBefore(now.toLocalDate())) candidate = candidate.plusYears(1)
                day = candidate
            }
        }

        // Datumsteile entfernen, damit „24.12.“ nicht als Uhrzeit gelesen wird.
        val withoutDate = raw.replace(date, " ")
        var t: LocalTime? = null
        time.find(withoutDate)?.let { m ->
            val g = m.groupValues
            val (h, min) = when {
                g[1].isNotEmpty() -> g[1].toInt() to (g[2].toIntOrNull() ?: 0)
                g[3].isNotEmpty() -> g[3].toInt() to (g[4].toIntOrNull() ?: 0)
                else -> g[5].toInt() to g[6].toInt()
            }
            if (h in 0..23 && min in 0..59) t = LocalTime.of(h, min)
        }
        if (t == null) {
            t = when {
                "abends" in s || " abend " in s -> LocalTime.of(19, 0)
                "mittags" in s || " mittag " in s -> LocalTime.of(12, 0)
                "nachmittags" in s -> LocalTime.of(15, 0)
                "frueh" in s || "morgens" in s -> LocalTime.of(8, 0)
                else -> null
            }
        }
        if (day == null && t == null) return null
        val hasTime = t != null
        var result = LocalDateTime.of(day ?: now.toLocalDate(), t ?: LocalTime.of(9, 0))
        if (day == null && result.isBefore(now)) result = result.plusDays(1)
        return Result(result, hasTime)
    }

    private val stripPatterns = listOf(
        Regex("\\bin\\s+\\S+\\s+(minute|minuten|stunde|stunden|tag|tagen)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(am\\s+)?\\d{1,2}\\.\\s?\\d{1,2}\\.(\\d{2,4})?", RegexOption.IGNORE_CASE),
        Regex("\\b(um\\s+)?\\d{1,2}([:.]\\d{2})?\\s*uhr\\b", RegexOption.IGNORE_CASE),
        Regex("\\bum\\s+\\d{1,2}([:.]\\d{2})?\\b", RegexOption.IGNORE_CASE),
        Regex("\\b\\d{1,2}:\\d{2}\\b"),
        Regex("\\b(am\\s+)?(montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(übermorgen|uebermorgen|heute|morgen|abends|mittags|nachmittags|morgens|früh|frueh)\\b", RegexOption.IGNORE_CASE),
    )

    /** Entfernt die Zeitangaben – übrig bleibt der Titel („Zahnarzt morgen um 15 Uhr“ -> „Zahnarzt“). */
    fun stripDateWords(input: String): String {
        var s = input
        for (p in stripPatterns) s = s.replace(p, " ")
        return s.replace(Regex("\\s+"), " ").trim().trim(',', '-', ':').trim()
    }
}
