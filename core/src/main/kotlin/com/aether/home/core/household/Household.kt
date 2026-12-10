package com.aether.home.core.household

import com.aether.home.core.connectors.GermanDateTime
import com.aether.home.core.connectors.GermanNumbers
import com.aether.home.core.connectors.StoreSearch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/* ════════════════════════════════════════════════════════════════════════════════════════
 * HAUSHALT: Timer, Wecker, Erinnerungen, Einkaufsliste – komplett offline.
 * Hier liegen Datenmodell, Sprachbefehl-Erkennung und Zeitlogik (reines Kotlin, unit-getestet).
 * Planung (AlarmManager), Klingeln und Anzeige übernimmt die App (household/HouseholdRepository).
 * ════════════════════════════════════════════════════════════════════════════════════════ */

@Serializable
data class HouseTimer(
    val id: String,
    val label: String? = null,
    val durationMs: Long,
    val endsAtMs: Long,
)

@Serializable
data class HouseAlarm(
    val id: String,
    val hour: Int,
    val minute: Int,
    val label: String? = null,
    /** Leer = einmalig (dann gilt [onceAtMs]). Sonst ISO-Wochentage 1 (Mo) … 7 (So). */
    val days: Set<Int> = emptySet(),
    val onceAtMs: Long? = null,
    val enabled: Boolean = true,
)

@Serializable
data class HouseReminder(
    val id: String,
    val text: String,
    val atMs: Long,
)

@Serializable
data class ShoppingItem(
    val id: String,
    val text: String,
    val done: Boolean = false,
)

@Serializable
data class HouseholdState(
    val timers: List<HouseTimer> = emptyList(),
    val alarms: List<HouseAlarm> = emptyList(),
    val reminders: List<HouseReminder> = emptyList(),
    val shopping: List<ShoppingItem> = emptyList(),
    /** Notizen („Notiz: Paket bei Nachbarn abholen“) – seit 0.7. */
    val notes: List<ShoppingItem> = emptyList(),
) {
    fun encode(): String = json.encodeToString(this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun decode(raw: String?): HouseholdState =
            if (raw.isNullOrBlank()) HouseholdState() else runCatching { json.decodeFromString<HouseholdState>(raw) }.getOrElse { HouseholdState() }
    }
}

/** Nächster Klingelzeitpunkt eines Weckers (oder null, wenn aus/abgelaufen). */
fun HouseAlarm.nextTrigger(now: LocalDateTime, zone: ZoneId): LocalDateTime? {
    if (!enabled) return null
    if (days.isEmpty()) {
        val once = onceAtMs ?: return null
        val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(once), zone)
        return at.takeIf { it.isAfter(now) }
    }
    val time = LocalTime.of(hour, minute)
    for (offset in 0..7) {
        val day = now.toLocalDate().plusDays(offset.toLong())
        if (day.dayOfWeek.value !in days) continue
        val candidate = LocalDateTime.of(day, time)
        if (candidate.isAfter(now)) return candidate
    }
    return null
}

object Durations {
    private val unitPattern = Regex(
        "(\\d+(?:[.,]\\d+)?|[a-zäöüß]+)\\s*(stunden|stunde|std|h|minuten|minute|min|sekunden|sekunde|sek|s)\\b",
    )

    /**
     * „10 Minuten“, „1 Stunde 30 Minuten“, „eineinhalb Stunden“, „eine halbe Stunde“,
     * „90 Sekunden“, „fünf min“, „2,5 Stunden“, „Viertelstunde“. Ergebnis in Sekunden.
     */
    fun parse(input: String): Long? {
        val s = " " + input.lowercase().replace("-", " ") + " "
        var total = 0.0
        var found = false
        if ("dreiviertelstunde" in s || "dreiviertel stunde" in s) { total += 45 * 60; found = true }
        else if ("viertelstunde" in s || "viertel stunde" in s) { total += 15 * 60; found = true }
        if (Regex("\\b(eine\\s+)?halbe\\s+stunde\\b").containsMatchIn(s)) { total += 30 * 60; found = true }
        if (Regex("\\b(eine\\s+)?halbe\\s+minute\\b").containsMatchIn(s)) { total += 30; found = true }
        for (m in unitPattern.findAll(s)) {
            val word = m.groupValues[1]
            val n: Double = when (word) {
                "halbe" -> continue
                "eineinhalb", "anderthalb", "einhalb" -> 1.5
                "zweieinhalb" -> 2.5
                "dreieinhalb" -> 3.5
                else -> word.replace(',', '.').toDoubleOrNull() ?: GermanNumbers.parseWord(word)?.toDouble() ?: continue
            }
            val unit = m.groupValues[2]
            total += when {
                unit.startsWith("st") || unit == "h" -> n * 3600
                unit.startsWith("mi") -> n * 60
                else -> n
            }
            found = true
        }
        // „Timer 10“ ohne Einheit -> Minuten
        if (!found) {
            val bare = Regex("\\b(?:auf|fuer|für)?\\s*(\\d{1,3})\\s*$").find(s.trim())
            if (bare != null) { total = bare.groupValues[1].toDouble() * 60; found = true }
        }
        val secs = total.toLong()
        return if (found && secs in 1..(24 * 3600 * 2)) secs else null
    }

    /** Entfernt die Dauerangabe aus dem Text, übrig bleibt z. B. „Nudeln“. */
    fun strip(input: String): String = input
        .replace(Regex("(?i)\\b(eine\\s+)?(halbe|dreiviertel|viertel)\\s*(stunde|minute)\\b"), " ")
        .replace(Regex("(?i)\\b(dreiviertel|viertel)stunde\\b"), " ")
        .replace(Regex("(?i)(\\d+(?:[.,]\\d+)?|[a-zäöüß]+)\\s*(stunden|stunde|std|h|minuten|minute|min|sekunden|sekunde|sek|s)\\b")) { m ->
            val w = m.groupValues[1].lowercase()
            val isNumber = w.first().isDigit() || GermanNumbers.parseWord(w) != null ||
                w in setOf("eineinhalb", "anderthalb", "einhalb", "zweieinhalb", "dreieinhalb")
            if (isNumber) " " else m.value
        }
        .replace(Regex("\\s+"), " ").trim()

    /** Sprechbare Dauer: „10 Minuten“, „1 Stunde und 30 Minuten“, „45 Sekunden“. */
    fun speak(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        val parts = buildList {
            if (h > 0) add(if (h == 1L) "1 Stunde" else "$h Stunden")
            if (m > 0) add(if (m == 1L) "1 Minute" else "$m Minuten")
            if (s > 0 && h == 0L) add(if (s == 1L) "1 Sekunde" else "$s Sekunden")
        }
        return when (parts.size) {
            0 -> "0 Sekunden"
            1 -> parts[0]
            else -> parts.dropLast(1).joinToString(", ") + " und " + parts.last()
        }
    }

    /** Uhr-Anzeige: „9:05“ oder „1:02:03“. */
    fun clock(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}

sealed interface HouseholdCommand {
    data class StartTimer(val seconds: Long, val label: String?) : HouseholdCommand
    data class CancelTimer(val label: String?, val all: Boolean) : HouseholdCommand
    data object TimerStatus : HouseholdCommand
    data class SetAlarm(val hour: Int, val minute: Int, val days: Set<Int>, val at: LocalDateTime?, val label: String?) : HouseholdCommand
    data object CancelAlarms : HouseholdCommand
    data object AlarmStatus : HouseholdCommand
    data class AddReminder(val at: LocalDateTime, val text: String) : HouseholdCommand
    data object ReminderStatus : HouseholdCommand
    data object CancelReminders : HouseholdCommand
    data class AddToList(val items: List<String>) : HouseholdCommand
    data class RemoveFromList(val items: List<String>) : HouseholdCommand
    data object ShowList : HouseholdCommand
    data object ClearList : HouseholdCommand
    data object StopRinging : HouseholdCommand
    data class Snooze(val minutes: Int) : HouseholdCommand
    /** Befehl erkannt, aber eine Angabe fehlt („Stell einen Timer“ -> wie lange?). */
    data class Incomplete(val question: String, val kind: Kind) : HouseholdCommand
    enum class Kind { TIMER, ALARM, REMINDER, LIST_ADD }
}

/**
 * Erkennt Haushalts-Befehle in freier deutscher Sprache. Gibt null zurück, wenn der Satz nichts damit
 * zu tun hat (dann geht er an die Konnektoren/den Assistenten weiter).
 */
object HouseholdParser {

    private val listWords = Regex("\\b(einkaufsliste|einkaufszettel|shoppingliste|einkaufen liste|liste)\\b")
    private val stopWords = setOf("stopp", "stop", "aus", "ruhe", "schluss", "ok", "okay", "danke", "genug", "halt", "beenden", "ausschalten")

    fun parse(input: String, now: LocalDateTime, ringing: Boolean = false): HouseholdCommand? {
        val raw = input.trim().trimEnd('.', '!', '?')
        val lower = raw.lowercase()
        val f = " " + StoreSearch.fold(raw) + " "
        val words = f.trim().split(' ').filter { it.isNotEmpty() }

        if (ringing) {
            Regex("\\b(schlummer|snooze|spaeter|noch)\\b").find(f)?.let {
                val min = GermanNumbers.firstNumber(lower)?.toInt()?.coerceIn(1, 60) ?: 9
                return HouseholdCommand.Snooze(min)
            }
            if (words.isNotEmpty() && words.size <= 4 && words.any { it in stopWords }) return HouseholdCommand.StopRinging
        }

        val hasTimer = Regex("\\b(timer|zeitschaltuhr|countdown|kurzzeitwecker|eieruhr)\\b").containsMatchIn(f)
        val hasAlarm = Regex("\\b(wecker|weck|wecke|aufwecken|alarm|weckzeit)\\b").containsMatchIn(f)
        val hasReminder = Regex("\\b(erinnere|erinner|erinnerung|erinnerungen|erinnern)\\b").containsMatchIn(f)
        val hasList = listWords.containsMatchIn(f) && Regex("\\b(einkauf\\w*|shopping\\w*|liste)\\b").containsMatchIn(f)
        val cancel = Regex("\\b(stopp\\w*|stop|abbrechen|brich|loesch\\w*|entfern\\w*|beend\\w*|aus|ausschalten|deaktivier\\w*|cancel)\\b").containsMatchIn(f)
        val query = Regex("^ ?(wie|wann|welche|was|zeig|habe|hab|gibt|sind|ist|lies|nenn)\\b|\\b(noch|uebrig)\\b").containsMatchIn(f) ||
            raw.endsWith("?") || input.trim().endsWith("?")

        if (hasTimer) return parseTimer(raw, f, cancel, query)
        if (hasReminder) return parseReminder(raw, f, now, cancel, query)
        if (hasAlarm) return parseAlarm(raw, f, now, cancel, query)
        if (hasList) return parseList(raw, f, query)
        return null
    }

    private fun parseTimer(raw: String, f: String, cancel: Boolean, query: Boolean): HouseholdCommand {
        val secs = Durations.parse(raw)
        if (cancel && (secs == null || " loesch " in f || " stopp " in f)) {
            val all = Regex("\\b(alle|saemtliche)\\b").containsMatchIn(f)
            return HouseholdCommand.CancelTimer(label = if (all) null else labelOf(raw, timerFiller), all = all)
        }
        if (secs == null) {
            return if (query || Regex("\\b(laeuft|laufen|laufende|stand|status)\\b").containsMatchIn(f)) HouseholdCommand.TimerStatus
            else HouseholdCommand.Incomplete("Wie lange soll der Timer laufen?", HouseholdCommand.Kind.TIMER)
        }
        return HouseholdCommand.StartTimer(secs, labelOf(Durations.strip(raw), timerFiller))
    }

    private fun parseAlarm(raw: String, f: String, now: LocalDateTime, cancel: Boolean, query: Boolean): HouseholdCommand {
        if (cancel && !Regex("\\d").containsMatchIn(raw)) return HouseholdCommand.CancelAlarms
        val days = when {
            Regex("\\b(werktags|wochentags|unter der woche|montags bis freitags|montag bis freitag)\\b").containsMatchIn(f) -> setOf(1, 2, 3, 4, 5)
            Regex("\\b(wochenende|am wochenende|samstags und sonntags)\\b").containsMatchIn(f) -> setOf(6, 7)
            Regex("\\b(jeden tag|taeglich|immer)\\b").containsMatchIn(f) -> (1..7).toSet()
            else -> weekdayList(f)
        }
        // „Weck mich in 20 Minuten“
        if (Regex("\\bin\\s+\\S+\\s+(minute|minuten|stunde|stunden)\\b").containsMatchIn(f)) {
            val secs = Durations.parse(raw)
            if (secs != null) {
                val at = now.plusSeconds(secs).withNano(0)
                return HouseholdCommand.SetAlarm(at.hour, at.minute, emptySet(), at, null)
            }
        }
        val parsed = GermanDateTime.parse(raw, now)
        if (parsed == null || !parsed.hasTime) {
            if (query || Regex("\\b(wann|gestellt|klingelt)\\b").containsMatchIn(f)) return HouseholdCommand.AlarmStatus
            return HouseholdCommand.Incomplete("Für wann soll ich den Wecker stellen?", HouseholdCommand.Kind.ALARM)
        }
        var at = parsed.dateTime
        if (Regex("\\b(abends|nachmittags)\\b").containsMatchIn(f) && at.hour in 1..11) at = at.plusHours(12)
        return if (days.isNotEmpty()) HouseholdCommand.SetAlarm(at.hour, at.minute, days, null, null)
        else HouseholdCommand.SetAlarm(at.hour, at.minute, emptySet(), at, null)
    }

    private fun weekdayList(f: String): Set<Int> {
        val map = mapOf(
            "montags" to DayOfWeek.MONDAY, "dienstags" to DayOfWeek.TUESDAY, "mittwochs" to DayOfWeek.WEDNESDAY,
            "donnerstags" to DayOfWeek.THURSDAY, "freitags" to DayOfWeek.FRIDAY, "samstags" to DayOfWeek.SATURDAY,
            "sonntags" to DayOfWeek.SUNDAY,
        )
        return map.filterKeys { " $it " in f }.values.map { it.value }.toSet()
    }

    private fun parseReminder(raw: String, f: String, now: LocalDateTime, cancel: Boolean, query: Boolean): HouseholdCommand {
        if (cancel && Regex("\\b(erinnerung|erinnerungen)\\b").containsMatchIn(f)) return HouseholdCommand.CancelReminders
        val parsed = GermanDateTime.parse(raw, now)
        if (parsed == null) {
            if (query || Regex("\\b(erinnerungen|anstehend\\w*)\\b").containsMatchIn(f)) return HouseholdCommand.ReminderStatus
            return HouseholdCommand.Incomplete("Wann soll ich dich erinnern?", HouseholdCommand.Kind.REMINDER)
        }
        var text = GermanDateTime.stripDateWords(raw)
        text = text.replace(Regex("(?i)^(bitte\\s+)?(erinnere|erinner)\\s+(mich|uns)\\s*"), "")
            .replace(Regex("(?i)^(stell|setz|erstelle|mach)\\w*\\s+(mir\\s+)?(eine\\s+)?erinnerung\\s*"), "")
            .replace(Regex("(?i)^erinnerung\\s*"), "")
            .replace(Regex("(?i)^(daran|dran)\\s*,?\\s*"), "")
            .replace(Regex("(?i)^(an den|an die|an das|ans|an)\\s+"), "")
            .replace(Regex("(?i)^(dass|das)\\s+"), "")
            .replace(Regex("(?i)^(für|fuer)\\s+"), "")
            .replace(Regex("(?i)\\s+(zu\\s+)?(erinnern)$"), "")
            .trim().trim(',', '.').trim()
        if (text.isBlank()) text = "Erinnerung"
        return HouseholdCommand.AddReminder(parsed.dateTime, text.replaceFirstChar { it.uppercase() })
    }

    private fun parseList(raw: String, f: String, query: Boolean): HouseholdCommand {
        if (Regex("\\b(leer\\w*|(loesch|wisch)\\w* (die |meine |unsere )?(ganze |komplette )?(einkaufsliste|einkaufszettel|shoppingliste|liste)|alles (von|weg))\\b").containsMatchIn(f) &&
            !Regex("\\b(setz|pack|schreib|fueg|tu|nimm)\\b").containsMatchIn(f)
        ) return HouseholdCommand.ClearList
        val remove = Regex("\\b(nimm|streich\\w*|entfern\\w*|loesch\\w*|runter|weg|gekauft|abhaken|hak)\\b").containsMatchIn(f)
        val add = Regex("\\b(setz\\w*|pack\\w*|schreib\\w*|fueg\\w*|tu|notier\\w*|auf die|zur|hinzu|ergaenz\\w*|brauchen|brauche)\\b").containsMatchIn(f)
        if (!remove && !add) {
            return HouseholdCommand.ShowList
        }
        if (query && !remove && !Regex("\\b(setz|pack|schreib|fueg)\\w*").containsMatchIn(f)) return HouseholdCommand.ShowList
        val items = extractItems(raw)
        if (items.isEmpty()) {
            return if (remove) HouseholdCommand.ShowList
            else HouseholdCommand.Incomplete("Was soll auf die Einkaufsliste?", HouseholdCommand.Kind.LIST_ADD)
        }
        return if (remove) HouseholdCommand.RemoveFromList(items) else HouseholdCommand.AddToList(items)
    }

    /** „Setz Milch, Eier und 2 Brote auf die Einkaufsliste“ -> [Milch, Eier, 2 Brote] */
    fun extractItems(raw: String): List<String> {
        var s = " " + raw.trim().trimEnd('.', '!', '?') + " "
        val drop = listOf(
            "(?i)\\b(auf|zu|zur|von|aus|in)\\s+(die|der|den|meine|meiner|unsere|unserer)?\\s*(einkaufsliste|einkaufszettel|shoppingliste|liste)\\b",
            "(?i)\\b(einkaufsliste|einkaufszettel|shoppingliste)\\b",
            "(?i)^\\s*(bitte\\s+)?(setz|setze|pack|packe|schreib|schreibe|füg|füge|fueg|fuege|tu|tue|notier|notiere|nimm|streich|streiche|entfern|entferne|lösch|lösche|loesch|loesche|ergänz|ergänze|hak|hake)\\b",
            "(?i)\\b(hinzu|drauf|darauf|runter|weg|ab|herunter|bitte|noch|mal|auch|wir brauchen|ich brauche|brauchen|brauche|gekauft|abhaken)\\b",
        )
        for (p in drop) s = s.replace(Regex(p), " ")
        return s.split(Regex("\\s*(,|;|\\bund\\b|\\bsowie\\b|\\bplus\\b)\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim().trim('.', ',').replace(Regex("\\s+"), " ") }
            .map { it.replace(Regex("(?i)^(etwas|ein|eine|einen|einige|paar|ein paar)\\s+"), "") }
            .filter { it.isNotBlank() && it.length <= 60 }
            .map { it.replaceFirstChar { c -> c.uppercase() } }
            .distinctBy { it.lowercase() }
    }

    private val timerFiller = Regex(
        "(?i)\\b(bitte|stell\\w*|setz\\w*|starte?\\w*|mach\\w*|erstell\\w*|einen|ein|eine|neuen|den|der|die|das|mir|uns|timer|zeitschaltuhr|countdown|kurzzeitwecker|eieruhr|auf|für|fuer|von|mit|namens|lang|lange|stopp\\w*|stop|abbrechen|brich|ab|lösch\\w*|loesch\\w*|beend\\w*|aus|entfern\\w*)\\b",
    )

    private fun labelOf(raw: String, filler: Regex): String? =
        raw.replace(filler, " ").replace(Regex("[^\\p{L}\\p{N} -]"), " ").replace(Regex("\\s+"), " ").trim()
            .takeIf { it.length in 2..40 && !it.all { c -> c.isDigit() || c == ' ' } }
            ?.replaceFirstChar { it.uppercase() }
}

/** Formatiert Uhrzeiten und Tage menschenfreundlich: „heute um 7:30“, „morgen um 6:00“, „am Freitag um 9:00“. */
object HouseholdText {
    private val dayNames = listOf("", "Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")

    fun whenText(at: LocalDateTime, now: LocalDateTime): String {
        val time = "%d:%02d".format(at.hour, at.minute)
        val days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())
        return when (days) {
            0L -> "heute um $time"
            1L -> "morgen um $time"
            2L -> "übermorgen um $time"
            in 3..6 -> "am ${dayNames[at.dayOfWeek.value]} um $time"
            else -> "am %d.%d. um %s".format(at.dayOfMonth, at.monthValue, time)
        }
    }

    fun daysText(days: Set<Int>): String = when {
        days.isEmpty() -> "einmalig"
        days.size == 7 -> "täglich"
        days == setOf(1, 2, 3, 4, 5) -> "werktags"
        days == setOf(6, 7) -> "am Wochenende"
        else -> days.sorted().joinToString(", ") { dayNames[it].take(2) }
    }

    fun listText(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " und " + items.last()
    }
}
