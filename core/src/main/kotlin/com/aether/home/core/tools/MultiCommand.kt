package com.aether.home.core.tools

import com.aether.home.core.household.HouseholdCommand
import com.aether.home.core.household.HouseholdParser
import com.aether.home.core.media.MediaVolumeCommand
import com.aether.home.core.media.RadioParser
import com.aether.home.core.routines.SystemCommands
import java.time.LocalDateTime

/**
 * Mehrere Befehle in einem Satz: „Stell einen Timer auf fünf Minuten und mach die Musik zwei Stufen leiser“.
 *
 * Getrennt wird nur, wenn JEDER Teil für sich ein lokal erkannter Befehl ist. Dadurch bleiben Titel wie
 * „Spiel Liebe und Musik“ oder Listen wie „Setz Milch und Eier auf die Einkaufsliste“ zusammen, weil
 * „Musik“ bzw. „Setz Milch“ allein kein Befehl ist.
 */
object MultiCommand {
    const val MAX_PARTS = 4
    private const val MAX_PIECES = 8

    private val separator = Regex(
        "\\s*,?\\s+(?:und dann|und danach|und anschließend|und anschliessend|und|dann|danach|anschließend|anschliessend)\\s+|\\s*,\\s*(?=dann\\b|danach\\b)",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Zerlegt [input] in einzelne Befehle oder gibt null zurück, wenn der Satz einer bleibt.
     * [extraKnown] ergänzt Erkenner aus der App (z. B. Konnektoren mit hoher Sicherheit).
     */
    fun split(
        input: String,
        wakeWord: String,
        now: LocalDateTime = LocalDateTime.now(),
        extraKnown: (String) -> Boolean = { false },
    ): List<String>? {
        val text = input.trim().trimEnd('.', '!', '?')
        if (wholeIsStrict(text, wakeWord)) return null
        val pieces = text.split(separator).map { it.trim().trim(',', '.') }.filter { it.isNotEmpty() }
        if (pieces.size < 2 || pieces.size > MAX_PIECES) return null
        val known = HashMap<String, Boolean>()
        fun ok(part: String) = known.getOrPut(part) { isLocalCommand(part, wakeWord, now) || extraKnown(part) }
        return best(text, pieces, ::ok)
    }

    /**
     * Sucht die Zerlegung mit den meisten Teilen (höchstens [MAX_PARTS]), in der jeder Teil erkannt wird.
     * Die meisten Teile, weil manche Erkenner gierig sind („… und stell einen Timer“ enthält „Timer“);
     * ein Titel wie „Liebe und Musik“ bleibt trotzdem ganz, weil „Musik“ allein nichts erkennt.
     */
    private fun best(text: String, pieces: List<String>, ok: (String) -> Boolean): List<String>? {
        // Zusammengefügte Teile nehmen den Originaltext zwischen den Stücken, damit „und“ im Titel erhalten bleibt.
        val ranges = locate(text, pieces) ?: return null
        fun join(from: Int, to: Int) = text.substring(ranges[from].first, ranges[to - 1].last + 1).trim()
        var result: List<String>? = null
        fun search(start: Int, acc: List<String>) {
            if (acc.size > MAX_PARTS) return
            if (start == pieces.size) {
                if (acc.size >= 2 && acc.size > (result?.size ?: 0)) result = acc
                return
            }
            for (end in start + 1..pieces.size) {
                if (start == 0 && end == pieces.size) continue
                val part = join(start, end)
                if (ok(part)) search(end, acc + part)
            }
        }
        search(0, emptyList())
        return result
    }

    private fun locate(text: String, pieces: List<String>): List<IntRange>? {
        var from = 0
        return pieces.map { p ->
            val i = text.indexOf(p, from)
            if (i < 0) return null
            from = i + p.length
            i until from
        }
    }

    /** Sätze, die als Ganzes schon ein fester Befehl sind („Such nach Updates und installiere das Update“). */
    private fun wholeIsStrict(text: String, wakeWord: String): Boolean {
        val cmd = DeviceVoiceCommands.normalize(text, wakeWord)
        return DeviceVoiceCommands.checksAndInstallsUpdate(cmd) || DeviceVoiceCommands.takesHatPhoto(cmd) ||
            MediaVolumeCommand.parseRequest(text, wakeWord) != null
    }

    /** Lokale, cloudfreie Erkenner. Rückfragen („Stell einen Timer“ ohne Dauer) zählen nicht als eigener Teil. */
    fun isLocalCommand(part: String, wakeWord: String, now: LocalDateTime = LocalDateTime.now()): Boolean {
        val cmd = DeviceVoiceCommands.normalize(part, wakeWord)
        if (MediaVolumeCommand.parseRequest(part, wakeWord) != null) return true
        if (DeviceVoiceCommands.brightnessDelta(cmd) != null || DeviceVoiceCommands.turnsDisplayOff(cmd)) return true
        if (DeviceVoiceCommands.checksForUpdates(cmd) || DeviceVoiceCommands.installsUpdate(cmd)) return true
        if (SystemCommands.parse(part) != null) return true
        if (RadioParser.parse(part) != null) return true
        val household = HouseholdParser.parse(part, now)
        return household != null && household !is HouseholdCommand.Incomplete
    }
}
