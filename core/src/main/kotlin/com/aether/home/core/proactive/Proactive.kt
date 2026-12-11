package com.aether.home.core.proactive

import java.time.LocalDate
import java.time.LocalTime

/*
 * Proaktive Funktionen ohne Android-Abhängigkeiten (testbar):
 *  - [MorningBriefing]: wann begrüßt Aether morgens automatisch, und was wird gesagt.
 *  - [BatteryGuard]: Akku-Schutz im 24/7-Netzbetrieb (Warnung / smarte Steckdose mit Hysterese).
 */

data class BriefingWindow(val start: LocalTime = LocalTime.of(6, 0), val end: LocalTime = LocalTime.of(10, 0)) {
    fun contains(t: LocalTime): Boolean =
        if (start <= end) !t.isBefore(start) && t.isBefore(end) else !t.isBefore(start) || t.isBefore(end)

    companion object {
        /** „6-10“, „06:30-09:00“ → Fenster; ungültig → Standard. */
        fun parse(text: String): BriefingWindow {
            val m = Regex("^\\s*(\\d{1,2})(?::(\\d{2}))?\\s*[-–bis ]+\\s*(\\d{1,2})(?::(\\d{2}))?\\s*$").find(text)
                ?: return BriefingWindow()
            fun t(h: String, min: String) = runCatching { LocalTime.of(h.toInt(), min.ifEmpty { "0" }.toInt()) }.getOrNull()
            val s = t(m.groupValues[1], m.groupValues[2]) ?: return BriefingWindow()
            val e = t(m.groupValues[3], m.groupValues[4]) ?: return BriefingWindow()
            return if (s == e) BriefingWindow() else BriefingWindow(s, e)
        }
    }

    override fun toString(): String = "%02d:%02d–%02d:%02d".format(start.hour, start.minute, end.hour, end.minute)
}

/** Inhalte für das Briefing – jeweils optional (fehlende Teile werden weggelassen). */
data class BriefingInput(
    val name: String = "",
    val weather: String? = null,
    val events: List<String> = emptyList(),
    val reminders: List<String> = emptyList(),
    val shoppingCount: Int = 0,
    val notes: List<String> = emptyList(),
    val departures: List<String> = emptyList(),
    val nextAlarm: String? = null,
    /** Stundenplan heute (WebUntis), schon als Satz. */
    val school: String? = null,
)

object MorningBriefing {

    /** Soll jetzt automatisch begrüßt werden? Einmal pro Tag, nur im Zeitfenster. */
    fun shouldGreet(now: LocalTime, today: LocalDate, lastGreeted: LocalDate?, window: BriefingWindow): Boolean =
        window.contains(now) && lastGreeted != today

    fun greeting(now: LocalTime, name: String = ""): String {
        val base = when (now.hour) {
            in 4..10 -> "Guten Morgen"
            in 11..17 -> "Hallo"
            else -> "Guten Abend"
        }
        return if (name.isBlank()) "$base!" else "$base, ${name.trim()}!"
    }

    /** Gesprochener Text: kurz – Echo-Show-Stil, keine Aufzählung von 20 Punkten. */
    fun compose(now: LocalTime, input: BriefingInput): String = buildString {
        append(greeting(now, input.name))
        input.weather?.takeIf { it.isNotBlank() }?.let { append(' ').append(it.trim().ensureDot()) }
        when (input.events.size) {
            0 -> append(" Heute stehen keine Termine an.")
            1 -> append(" Dein Termin heute: ").append(input.events[0].ensureDot())
            else -> append(" Du hast heute ${input.events.size} Termine, der erste: ").append(input.events[0].ensureDot())
        }
        input.school?.takeIf { it.isNotBlank() }?.let { append(' ').append(it.trim().ensureDot()) }
        if (input.reminders.isNotEmpty()) {
            append(if (input.reminders.size == 1) " Erinnerung: " else " ${input.reminders.size} Erinnerungen, zuerst: ")
            append(input.reminders[0].ensureDot())
        }
        input.notes.firstOrNull()?.let { append(" Notiz: ").append(it.ensureDot()) }
        if (input.shoppingCount > 0) {
            append(if (input.shoppingCount == 1) " Auf der Einkaufsliste steht ein Eintrag." else " Auf der Einkaufsliste stehen ${input.shoppingCount} Einträge.")
        }
        input.departures.firstOrNull()?.let { append(" Nächste Abfahrt: ").append(it.ensureDot()) }
    }

    /** Zeilen für die Dashboard-Karte. */
    fun cardLines(input: BriefingInput): List<String> = buildList {
        input.weather?.let { add("☀ $it") }
        input.events.take(4).forEach { add("📅 $it") }
        input.school?.takeIf { it.isNotBlank() }?.let { add("🎒 $it") }
        input.reminders.take(2).forEach { add("⏰ $it") }
        input.notes.take(2).forEach { add("📝 $it") }
        if (input.shoppingCount > 0) add("🛒 ${input.shoppingCount} auf der Einkaufsliste")
        input.departures.take(3).forEach { add("🚆 $it") }
        input.nextAlarm?.let { add("⏰ Wecker: $it") }
    }

    private fun String.ensureDot(): String = trim().let { if (it.endsWith('.') || it.endsWith('!') || it.endsWith('?')) it else "$it." }
}

enum class BatteryAction { NONE, WARN_HIGH, PLUG_OFF, PLUG_ON, WARN_LOW }

data class BatteryGuardConfig(
    val enabled: Boolean = false,
    /** Ab diesem Stand: warnen bzw. Steckdose aus. */
    val upper: Int = 80,
    /** Ab diesem Stand: Steckdose wieder an. */
    val lower: Int = 30,
    /** true = Steckdose über Befehle schalten, false = nur warnen. */
    val usePlug: Boolean = false,
)

/**
 * Hysterese, damit nicht bei 79/80/79 % ständig geschaltet wird: Jede Aktion wird erst wieder
 * ausgelöst, nachdem der Akku die jeweils andere Schwelle erreicht hat.
 */
class BatteryGuard(var config: BatteryGuardConfig = BatteryGuardConfig()) {

    private enum class Phase { UNKNOWN, CHARGING_UP, DRAINING }
    private var phase = Phase.UNKNOWN
    private var warnedHigh = false

    fun onLevel(level: Int, charging: Boolean): BatteryAction {
        val c = config
        if (!c.enabled || level !in 0..100) return BatteryAction.NONE
        val upper = c.upper.coerceIn(50, 100)
        val lower = c.lower.coerceIn(5, upper - 5)
        return if (c.usePlug) {
            when {
                level >= upper && charging && phase != Phase.DRAINING -> { phase = Phase.DRAINING; BatteryAction.PLUG_OFF }
                level <= lower && !charging && phase != Phase.CHARGING_UP -> { phase = Phase.CHARGING_UP; BatteryAction.PLUG_ON }
                else -> BatteryAction.NONE
            }
        } else {
            when {
                level >= upper && charging && !warnedHigh -> { warnedHigh = true; BatteryAction.WARN_HIGH }
                level < upper - 5 || !charging -> { warnedHigh = false; BatteryAction.NONE }
                else -> BatteryAction.NONE
            }
        }
    }

    fun message(action: BatteryAction, level: Int): String? = when (action) {
        BatteryAction.WARN_HIGH -> "Akku bei $level % – für den Dauerbetrieb am besten das Ladegerät trennen (Akku-Schutz)."
        BatteryAction.PLUG_OFF -> "Akku bei $level % – Ladestrom wird ausgeschaltet."
        BatteryAction.PLUG_ON -> "Akku bei $level % – Ladestrom wird wieder eingeschaltet."
        BatteryAction.WARN_LOW -> "Akku bei $level % – bitte laden."
        BatteryAction.NONE -> null
    }
}
