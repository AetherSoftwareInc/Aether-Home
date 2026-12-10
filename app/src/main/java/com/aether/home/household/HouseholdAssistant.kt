package com.aether.home.household

import com.aether.home.core.household.Durations
import com.aether.home.core.household.HouseholdCommand
import com.aether.home.core.household.HouseholdParser
import com.aether.home.core.household.HouseholdText
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Sprachbefehle für Timer, Wecker, Erinnerungen und Einkaufsliste – sofort und offline,
 * noch vor den Konnektoren. Merkt sich offene Rückfragen („Wie lange?“ -> „10 Minuten“).
 */
class HouseholdAssistant(private val repo: HouseholdRepository) {

    data class Reply(
        val text: String,
        val lines: List<String> = emptyList(),
        /** Klingeln braucht Benachrichtigungen – fehlt die Freigabe, fragt der Assistent danach. */
        val wantsNotifications: Boolean = false,
        /** Passende Dashboard-Karte (Timer, Liste …). */
        val card: com.aether.home.core.cards.CardKind? = null,
    )

    private var awaiting: Pair<HouseholdCommand.Kind, String>? = null

    /** true, wenn eine Rückfrage offen ist („Wie lange soll der Timer laufen?“). */
    val isAwaiting: Boolean get() = awaiting != null

    fun handle(input: String, now: LocalDateTime = LocalDateTime.now()): Reply? {
        val ringing = repo.ringing.value.isNotEmpty()
        val open = awaiting
        awaiting = null
        val cmd = open?.let { (kind, original) ->
            val combined = when (kind) {
                HouseholdCommand.Kind.TIMER -> "Timer $input"
                HouseholdCommand.Kind.ALARM -> "Wecker $input"
                HouseholdCommand.Kind.REMINDER -> "$original $input"
                HouseholdCommand.Kind.LIST_ADD -> "Setz $input auf die Einkaufsliste"
            }
            HouseholdParser.parse(combined, now, ringing)?.takeIf { it !is HouseholdCommand.Incomplete }
        } ?: HouseholdParser.parse(input, now, ringing) ?: return null
        val card = when (cmd) {
            is HouseholdCommand.StartTimer, is HouseholdCommand.CancelTimer, HouseholdCommand.TimerStatus -> com.aether.home.core.cards.CardKind.TIMER
            is HouseholdCommand.AddToList, is HouseholdCommand.RemoveFromList, HouseholdCommand.ShowList -> com.aether.home.core.cards.CardKind.LIST
            HouseholdCommand.AlarmStatus, HouseholdCommand.ReminderStatus -> com.aether.home.core.cards.CardKind.TIMER
            else -> null
        }
        return execute(cmd, input, now).copy(card = card)
    }

    private fun execute(cmd: HouseholdCommand, input: String, now: LocalDateTime): Reply = when (cmd) {
        is HouseholdCommand.StartTimer -> {
            repo.startTimer(cmd.seconds, cmd.label)
            val d = Durations.speak(cmd.seconds)
            Reply(if (cmd.label != null) "Timer „${cmd.label}“ für $d läuft." else "Timer für $d läuft.", wantsNotifications = true)
        }
        is HouseholdCommand.CancelTimer -> {
            val stopped = repo.cancelTimers(cmd.label, cmd.all)
            Reply(
                when {
                    stopped.isEmpty() -> if (repo.state.value.timers.isEmpty()) "Es läuft gerade kein Timer." else "Welchen Timer meinst du? ${timerNames()}"
                    stopped.size == 1 -> "Timer${stopped[0].label?.let { " „$it“" } ?: ""} gestoppt."
                    else -> "${stopped.size} Timer gestoppt."
                },
            )
        }
        HouseholdCommand.TimerStatus -> {
            val timers = repo.state.value.timers.sortedBy { it.endsAtMs }
            val nowMs = System.currentTimeMillis()
            when (timers.size) {
                0 -> Reply("Es läuft gerade kein Timer.")
                1 -> Reply("${timers[0].label?.let { "„$it“: " } ?: ""}noch ${Durations.speak(((timers[0].endsAtMs - nowMs) / 1000).coerceAtLeast(1))}.")
                else -> Reply(
                    "Es laufen ${timers.size} Timer.",
                    timers.map { t -> "${t.label ?: "Timer"}: noch ${Durations.speak(((t.endsAtMs - nowMs) / 1000).coerceAtLeast(1))}" },
                )
            }
        }
        is HouseholdCommand.SetAlarm -> {
            val a = repo.setAlarm(cmd.hour, cmd.minute, cmd.days, cmd.at, cmd.label)
            val time = "%d:%02d".format(a.hour, a.minute)
            val text = if (cmd.days.isNotEmpty()) "Wecker ${HouseholdText.daysText(cmd.days)} um $time gestellt."
            else "Wecker gestellt für ${HouseholdText.whenText(cmd.at ?: now, now)}."
            Reply(text + exactHint(), wantsNotifications = true)
        }
        HouseholdCommand.CancelAlarms -> {
            val n = repo.cancelAllAlarms()
            Reply(if (n == 0) "Es ist kein Wecker gestellt." else if (n == 1) "Wecker ausgeschaltet." else "$n Wecker ausgeschaltet.")
        }
        HouseholdCommand.AlarmStatus -> {
            val next = repo.nextAlarm()
            Reply(if (next == null) "Es ist kein Wecker gestellt." else "Der nächste Wecker klingelt ${HouseholdText.whenText(next.second, now)}.")
        }
        is HouseholdCommand.AddReminder -> {
            repo.addReminder(cmd.at, cmd.text)
            Reply("Ich erinnere dich ${HouseholdText.whenText(cmd.at, now)}: ${cmd.text}." + exactHint(), wantsNotifications = true)
        }
        HouseholdCommand.ReminderStatus -> {
            val list = repo.state.value.reminders.sortedBy { it.atMs }
            if (list.isEmpty()) Reply("Du hast keine anstehenden Erinnerungen.")
            else Reply(
                if (list.size == 1) "Eine Erinnerung steht an." else "${list.size} Erinnerungen stehen an.",
                list.take(6).map { "${HouseholdText.whenText(toLocal(it.atMs), now)}: ${it.text}" },
            )
        }
        HouseholdCommand.CancelReminders -> {
            val n = repo.clearReminders()
            Reply(if (n == 0) "Es gibt keine Erinnerungen." else "$n Erinnerung${if (n == 1) "" else "en"} gelöscht.")
        }
        is HouseholdCommand.AddToList -> {
            val added = repo.addItems(cmd.items)
            Reply(
                when {
                    added.isEmpty() -> "${HouseholdText.listText(cmd.items)} ${if (cmd.items.size == 1) "steht" else "stehen"} schon auf der Einkaufsliste."
                    added.size == 1 -> "${added[0]} steht jetzt auf der Einkaufsliste."
                    else -> "${HouseholdText.listText(added)} stehen jetzt auf der Einkaufsliste."
                },
            )
        }
        is HouseholdCommand.RemoveFromList -> {
            val removed = repo.removeItems(cmd.items)
            Reply(if (removed.isEmpty()) "${HouseholdText.listText(cmd.items)} steht nicht auf der Einkaufsliste." else "${HouseholdText.listText(removed)} von der Einkaufsliste genommen.")
        }
        HouseholdCommand.ShowList -> {
            val open = repo.state.value.shopping.filter { !it.done }
            when (open.size) {
                0 -> Reply("Die Einkaufsliste ist leer.")
                in 1..4 -> Reply("Auf der Einkaufsliste: ${HouseholdText.listText(open.map { it.text })}.")
                else -> Reply("${open.size} Sachen stehen auf der Einkaufsliste.", open.map { it.text })
            }
        }
        HouseholdCommand.ClearList -> {
            repo.clearList()
            Reply("Die Einkaufsliste ist jetzt leer.")
        }
        HouseholdCommand.StopRinging -> {
            repo.stopRinging()
            Reply("Okay.")
        }
        is HouseholdCommand.Snooze -> {
            repo.snooze(cmd.minutes)
            Reply("Okay, in ${cmd.minutes} Minuten noch einmal.")
        }
        is HouseholdCommand.Incomplete -> {
            awaiting = cmd.kind to input
            Reply(cmd.question)
        }
    }

    private fun exactHint(): String =
        if (repo.scheduler.canScheduleExact()) "" else " Hinweis: Ohne die Freigabe „Wecker & Erinnerungen“ kann Android ein paar Minuten später klingeln."

    private fun timerNames() = repo.state.value.timers.mapNotNull { it.label }.joinToString(", ").let { if (it.isBlank()) "" else "Es laufen: $it." }

    private fun toLocal(ms: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault())
}
