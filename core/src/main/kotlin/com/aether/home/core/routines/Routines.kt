package com.aether.home.core.routines

import com.aether.home.core.connectors.StoreSearch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * Multi-Aktions-Routinen („Gute Nacht“, „Ich gehe los“): EIN Sprachbefehl führt mehrere
 * Schritte nacheinander aus. Ein Schritt ist entweder
 *   - ein normaler Befehl („Licht aus“, „Heizung auf 17 Grad“) – läuft über dieselbe Erkennung
 *     wie gesprochene Befehle (Haushalt, Konnektoren), oder
 *   - eine Systemaktion ([SystemStep]): Bildschirm sperren, Bildschirmschoner, PiP-Apps schließen …
 * Gespeichert als JSON im App-privaten Speicher (filesDir/routines.json); Änderungen wirken sofort.
 */

@Serializable
data class RoutineStep(
    /** "command" oder "system". */
    val type: String = COMMAND,
    /** Befehlstext bzw. [SystemStep.id]. */
    val value: String,
) {
    companion object {
        const val COMMAND = "command"
        const val SYSTEM = "system"
        fun command(text: String) = RoutineStep(COMMAND, text)
        fun system(step: SystemStep) = RoutineStep(SYSTEM, step.id)
    }
}

enum class SystemStep(val id: String, val label: String) {
    CLOSE_APPS("close_apps", "Bild-im-Bild-Apps schließen"),
    SCREENSAVER("screensaver", "Nacht-Bildschirmschoner"),
    LOCK("lock", "Bildschirm sperren"),
    DND_ON("dnd_on", "Nicht stören an"),
    DND_OFF("dnd_off", "Nicht stören aus"),
    ALARM_CHECK("alarm_check", "Wecker prüfen"),
    BRIEFING("briefing", "Morgen-Briefing"),
    PRIVACY_ON("privacy_on", "Privatsphäre an"),
    PRIVACY_OFF("privacy_off", "Privatsphäre aus"),
    RADIO_OFF("radio_off", "Radio aus"),
    ;

    companion object {
        fun of(id: String): SystemStep? = entries.firstOrNull { it.id == id }
    }
}

@Serializable
data class Routine(
    val id: String,
    val name: String,
    /** Auslöse-Sätze, z. B. „gute nacht“. */
    val triggers: List<String>,
    val steps: List<RoutineStep>,
    val enabled: Boolean = true,
    /** Mitgelieferte Routine (kann angepasst, aber nicht gelöscht werden). */
    val builtin: Boolean = false,
    /** Abschlusssatz; leer = automatisch. */
    val reply: String = "",
)

@Serializable
data class RoutineBook(val version: Int = 1, val routines: List<Routine> = emptyList()) {
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Liest gespeicherte Routinen; fehlende mitgelieferte Routinen werden ergänzt. */
        fun decode(raw: String?): RoutineBook {
            val stored = raw?.let { runCatching { json.decodeFromString(serializer(), it) }.getOrNull() } ?: RoutineBook()
            val missing = Routines.defaults().filter { d -> stored.routines.none { it.id == d.id } }
            return stored.copy(routines = stored.routines + missing)
        }
    }
}

object Routines {

    fun defaults(): List<Routine> = listOf(
        Routine(
            id = "good_night", name = "Gute Nacht", builtin = true,
            triggers = listOf("gute nacht", "ich gehe schlafen", "ich geh schlafen", "schlafenszeit"),
            steps = listOf(
                RoutineStep.command("Licht aus"),
                RoutineStep.system(SystemStep.RADIO_OFF),
                RoutineStep.system(SystemStep.CLOSE_APPS),
                RoutineStep.system(SystemStep.ALARM_CHECK),
                RoutineStep.system(SystemStep.DND_ON),
                RoutineStep.system(SystemStep.SCREENSAVER),
            ),
            reply = "Gute Nacht!",
        ),
        Routine(
            id = "leaving", name = "Ich gehe los", builtin = true,
            triggers = listOf("ich gehe los", "ich geh los", "ich bin weg", "ich gehe jetzt", "bis spaeter"),
            steps = listOf(
                RoutineStep.command("Licht aus"),
                RoutineStep.command("Heizung auf 17 Grad"),
                RoutineStep.system(SystemStep.RADIO_OFF),
                RoutineStep.system(SystemStep.CLOSE_APPS),
            ),
            reply = "Bis später!",
        ),
        Routine(
            id = "good_morning", name = "Guten Morgen", builtin = true,
            triggers = listOf("guten morgen", "morgen briefing", "morgenbriefing", "was steht heute an"),
            steps = listOf(
                RoutineStep.system(SystemStep.DND_OFF),
                RoutineStep.system(SystemStep.BRIEFING),
            ),
        ),
    )

    private val fillers = setOf("aether", "bitte", "hey", "hallo", "so", "also", "dann", "jetzt", "mal", "und", "ok", "okay")

    /** Normalisiert eine Eingabe für den Vergleich mit Auslöse-Sätzen. */
    fun normalize(text: String): String =
        StoreSearch.fold(text).split(' ').filter { it.isNotEmpty() && it !in fillers }.joinToString(" ")

    /**
     * Passende aktive Routine – nur bei (fast) wörtlicher Übereinstimmung, damit z. B.
     * „Gute Nacht Geschichte vorlesen“ nicht versehentlich alles ausschaltet.
     */
    fun match(input: String, routines: List<Routine>): Routine? {
        val n = normalize(input)
        if (n.isEmpty()) return null
        return routines.filter { it.enabled }.firstOrNull { r ->
            r.triggers.any { t -> normalize(t).let { it.isNotEmpty() && it == n } } ||
                normalize(r.name) == n
        }
    }

    /**
     * Schritte aus Text (eine Zeile pro Schritt) – für eigene Routinen in den Einstellungen.
     * Zeilen wie „System: Bildschirm sperren“ oder „#lock“ werden Systemschritte.
     */
    fun parseSteps(text: String): List<RoutineStep> = text.lines()
        .map { it.trim().trimStart('-', '•', '*').trim() }
        .filter { it.isNotEmpty() }
        .map { line ->
            val sys = when {
                line.startsWith("#") -> SystemStep.of(line.drop(1).trim())
                else -> SystemStep.entries.firstOrNull { StoreSearch.fold(it.label) == StoreSearch.fold(line.removePrefix("System:").removePrefix("system:")) }
            }
            if (sys != null) RoutineStep.system(sys) else RoutineStep.command(line)
        }
        .take(MAX_STEPS)

    fun formatSteps(steps: List<RoutineStep>): String = steps.joinToString("\n") { label(it) }

    fun label(step: RoutineStep): String = when (step.type) {
        RoutineStep.SYSTEM -> SystemStep.of(step.value)?.label ?: step.value
        else -> step.value
    }

    fun parseTriggers(text: String): List<String> =
        text.split(',', ';', '\n').map { it.trim() }.filter { it.length >= 3 }.distinct().take(8)

    fun newId(name: String, existing: List<Routine>): String {
        val base = StoreSearch.fold(name).replace(' ', '_').take(24).ifEmpty { "routine" }
        var id = "user_$base"
        var i = 2
        while (existing.any { it.id == id }) id = "user_${base}_${i++}"
        return id
    }

    const val MAX_STEPS = 12
}

/** Direkte Systembefehle per Sprache („Bildschirm sperren“, „Privatsphäre an“, „Nicht stören aus“). */
object SystemCommands {
    private fun f(t: String) = " " + StoreSearch.fold(t) + " "

    fun parse(input: String): SystemStep? {
        val s = f(input)
        val off = Regex(" (aus|ausschalten|beenden|deaktivier\\w*|stopp\\w*|ende) ").containsMatchIn(s)
        val on = Regex(" (an|ein|einschalten|aktivier\\w*|starten) ").containsMatchIn(s)
        return when {
            Regex(" (privatsphaere|privatmodus|privacy)( modus)? ").containsMatchIn(s) && (on || off) ->
                if (off) SystemStep.PRIVACY_OFF else SystemStep.PRIVACY_ON
            Regex(" (mikrofon|kamera und mikrofon|mikro) (aus|stumm) ").containsMatchIn(s) || s.trim() == "hoer nicht zu" || s.trim() == "nicht zuhoeren" -> SystemStep.PRIVACY_ON
            Regex(" nicht stoeren ").containsMatchIn(s) && (on || off) -> if (off) SystemStep.DND_OFF else SystemStep.DND_ON
            Regex(" (bildschirm|display|handy|geraet|tablet) (sperren|abschliessen|zusperren) ").containsMatchIn(s) ||
                Regex(" sperr\\w* (den |das )?(bildschirm|display|handy|geraet) ").containsMatchIn(s) -> SystemStep.LOCK
            else -> null
        }
    }
}
