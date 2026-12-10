package com.aether.home.household

import android.content.Context
import com.aether.home.core.household.HouseAlarm
import com.aether.home.core.household.HouseReminder
import com.aether.home.core.household.HouseTimer
import com.aether.home.core.household.HouseholdState
import com.aether.home.core.household.ShoppingItem
import com.aether.home.core.household.nextTrigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** Etwas klingelt gerade (Timer abgelaufen, Wecker, Erinnerung). */
data class Ringing(
    val id: String,
    val kind: RingKind,
    val title: String,
    val text: String,
    val sinceMs: Long = System.currentTimeMillis(),
)

enum class RingKind { TIMER, ALARM, REMINDER }

/**
 * Timer, Wecker, Erinnerungen und Einkaufsliste – lokal in `files/household.json`
 * (bleibt bei App-Updates erhalten). Planung über [HouseholdScheduler] (AlarmManager), damit
 * auch bei geschlossener App und im Doze-Modus pünktlich geklingelt wird.
 */
class HouseholdRepository(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val file = File(context.filesDir, "household.json")
    private val lock = Any()
    val scheduler = HouseholdScheduler(context)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<HouseholdState> = _state.asStateFlow()

    private val _ringing = MutableStateFlow<List<Ringing>>(emptyList())
    val ringing: StateFlow<List<Ringing>> = _ringing.asStateFlow()

    private fun load(): HouseholdState =
        runCatching { HouseholdState.decode(file.takeIf { it.exists() }?.readText()) }.getOrDefault(HouseholdState())

    private fun mutate(block: (HouseholdState) -> HouseholdState): HouseholdState {
        val next = synchronized(lock) {
            val n = block(_state.value)
            _state.value = n
            n
        }
        scope.launch(Dispatchers.IO) {
            synchronized(lock) {
                runCatching {
                    val tmp = File(file.parentFile, file.name + ".tmp")
                    tmp.writeText(_state.value.encode())
                    if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
                }
            }
        }
        return next
    }

    private fun newId() = UUID.randomUUID().toString().take(8)
    private val zone: ZoneId get() = ZoneId.systemDefault()

    // ── Timer ──
    fun startTimer(seconds: Long, label: String?): HouseTimer {
        val now = System.currentTimeMillis()
        val t = HouseTimer(newId(), label?.takeIf { it.isNotBlank() }, seconds * 1000, now + seconds * 1000)
        mutate { it.copy(timers = it.timers + t) }
        scheduler.scheduleTimer(t)
        return t
    }

    fun cancelTimer(id: String) {
        mutate { it.copy(timers = it.timers.filterNot { t -> t.id == id }) }
        scheduler.cancel(HouseholdScheduler.KIND_TIMER, id)
    }

    /** Bricht Timer ab: alle, einen mit passendem Namen oder – wenn eindeutig – den einzigen. */
    fun cancelTimers(label: String?, all: Boolean): List<HouseTimer> {
        val timers = _state.value.timers
        val targets = when {
            all -> timers
            label != null -> timers.filter { it.label?.contains(label, ignoreCase = true) == true }.ifEmpty { if (timers.size == 1) timers else emptyList() }
            timers.size == 1 -> timers
            else -> timers.sortedBy { it.endsAtMs }.take(1)
        }
        targets.forEach { cancelTimer(it.id) }
        return targets
    }

    // ── Wecker ──
    fun setAlarm(hour: Int, minute: Int, days: Set<Int>, once: LocalDateTime?, label: String?): HouseAlarm {
        val a = HouseAlarm(
            id = newId(), hour = hour, minute = minute, label = label, days = days,
            onceAtMs = if (days.isEmpty()) (once ?: nextOnce(hour, minute)).atZone(zone).toInstant().toEpochMilli() else null,
        )
        mutate { s -> s.copy(alarms = s.alarms.filterNot { it.hour == hour && it.minute == minute && it.days == days && it.days.isNotEmpty() } + a) }
        scheduler.scheduleAlarm(a)
        return a
    }

    private fun nextOnce(hour: Int, minute: Int): LocalDateTime {
        val now = LocalDateTime.now()
        val today = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        return if (today.isAfter(now)) today else today.plusDays(1)
    }

    fun toggleAlarm(id: String, enabled: Boolean) {
        val s = mutate { st ->
            st.copy(alarms = st.alarms.map { a ->
                if (a.id != id) a
                else if (enabled && a.days.isEmpty()) a.copy(enabled = true, onceAtMs = nextOnce(a.hour, a.minute).atZone(zone).toInstant().toEpochMilli())
                else a.copy(enabled = enabled)
            })
        }
        s.alarms.firstOrNull { it.id == id }?.let { if (it.enabled) scheduler.scheduleAlarm(it) else scheduler.cancel(HouseholdScheduler.KIND_ALARM, id) }
    }

    fun deleteAlarm(id: String) {
        mutate { it.copy(alarms = it.alarms.filterNot { a -> a.id == id }) }
        scheduler.cancel(HouseholdScheduler.KIND_ALARM, id)
    }

    fun cancelAllAlarms(): Int {
        val active = _state.value.alarms.filter { it.enabled }
        active.forEach { toggleAlarm(it.id, false) }
        return active.size
    }

    fun nextAlarm(): Pair<HouseAlarm, LocalDateTime>? {
        val now = LocalDateTime.now()
        return _state.value.alarms.mapNotNull { a -> a.nextTrigger(now, zone)?.let { a to it } }.minByOrNull { it.second }
    }

    // ── Erinnerungen ──
    fun addReminder(at: LocalDateTime, text: String): HouseReminder {
        val r = HouseReminder(newId(), text, at.atZone(zone).toInstant().toEpochMilli())
        mutate { it.copy(reminders = (it.reminders + r).sortedBy { x -> x.atMs }) }
        scheduler.scheduleReminder(r)
        return r
    }

    fun deleteReminder(id: String) {
        mutate { it.copy(reminders = it.reminders.filterNot { r -> r.id == id }) }
        scheduler.cancel(HouseholdScheduler.KIND_REMINDER, id)
    }

    fun clearReminders(): Int {
        val all = _state.value.reminders
        all.forEach { deleteReminder(it.id) }
        return all.size
    }

    // ── Einkaufsliste ──
    fun addItems(items: List<String>): List<String> {
        val existing = _state.value.shopping.filter { !it.done }.map { it.text.lowercase() }.toSet()
        val fresh = items.filter { it.lowercase() !in existing }
        mutate { s ->
            val revived = s.shopping.map { item -> if (item.done && items.any { it.equals(item.text, true) }) item.copy(done = false) else item }
            val reviveTexts = revived.map { it.text.lowercase() }.toSet()
            s.copy(shopping = revived + fresh.filter { it.lowercase() !in reviveTexts }.map { ShoppingItem(newId(), it) })
        }
        return fresh
    }

    /** Entfernt Einträge (auch Teiltreffer: „Milch“ trifft „Hafermilch“). Gibt die entfernten Texte zurück. */
    fun removeItems(items: List<String>): List<String> {
        val removed = mutableListOf<String>()
        mutate { s ->
            s.copy(shopping = s.shopping.filterNot { item ->
                val hit = items.any { q -> item.text.equals(q, true) || item.text.contains(q, true) || q.contains(item.text, true) }
                if (hit) removed += item.text
                hit
            })
        }
        return removed
    }

    fun addItem(text: String) { if (text.isNotBlank()) addItems(listOf(text.trim().replaceFirstChar { it.uppercase() })) }
    fun toggleItem(id: String) = mutate { s -> s.copy(shopping = s.shopping.map { if (it.id == id) it.copy(done = !it.done) else it }) }
    fun deleteItem(id: String) = mutate { s -> s.copy(shopping = s.shopping.filterNot { it.id == id }) }
    fun clearDone() = mutate { s -> s.copy(shopping = s.shopping.filterNot { it.done }) }
    fun clearList() = mutate { it.copy(shopping = emptyList()) }

    // ── Notizen ──
    fun addNote(text: String): ShoppingItem? {
        val t = text.trim().replaceFirstChar { it.uppercase() }.take(300)
        if (t.isEmpty()) return null
        val item = ShoppingItem(newId(), t)
        mutate { s -> s.copy(notes = (s.notes + item).takeLast(MAX_NOTES)) }
        return item
    }

    fun removeNotes(query: String): List<String> {
        val removed = mutableListOf<String>()
        mutate { s ->
            s.copy(notes = s.notes.filterNot { n ->
                val hit = n.text.contains(query, true) || query.contains(n.text, true)
                if (hit) removed += n.text
                hit
            })
        }
        return removed
    }

    fun deleteNote(id: String) = mutate { s -> s.copy(notes = s.notes.filterNot { it.id == id }) }
    fun clearNotes() = mutate { it.copy(notes = emptyList()) }

    // ── Klingeln ──

    /** Vom [HouseholdReceiver] aufgerufen, wenn ein geplanter Zeitpunkt erreicht ist. */
    fun onFired(kind: String, id: String) {
        val s = _state.value
        when (kind) {
            HouseholdScheduler.KIND_TIMER -> {
                val t = s.timers.firstOrNull { it.id == id } ?: return
                mutate { st -> st.copy(timers = st.timers.filterNot { it.id == id }) }
                ring(Ringing(id, RingKind.TIMER, t.label?.let { "Timer „$it“" } ?: "Timer abgelaufen",
                    "${com.aether.home.core.household.Durations.speak(t.durationMs / 1000)} sind um."))
            }
            HouseholdScheduler.KIND_ALARM -> {
                val a = s.alarms.firstOrNull { it.id == id } ?: return
                if (a.days.isEmpty()) {
                    mutate { st -> st.copy(alarms = st.alarms.map { if (it.id == id) it.copy(enabled = false) else it }) }
                } else {
                    scheduler.scheduleAlarm(a) // nächsten Termin planen
                }
                ring(Ringing(id, RingKind.ALARM, a.label ?: "Wecker", "Es ist %d:%02d Uhr.".format(a.hour, a.minute)))
            }
            HouseholdScheduler.KIND_REMINDER -> {
                val r = s.reminders.firstOrNull { it.id == id } ?: return
                mutate { st -> st.copy(reminders = st.reminders.filterNot { it.id == id }) }
                ring(Ringing(id, RingKind.REMINDER, "Erinnerung", r.text))
            }
            HouseholdScheduler.KIND_SNOOZE -> {
                ring(Ringing(id, RingKind.ALARM, "Wecker", "Schlummerzeit vorbei."))
            }
        }
    }

    /** Sanfter Wecker (eigene Wiedergabe statt Benachrichtigungston); wird vom AppContainer gesetzt. */
    var gentleAlarm: GentleAlarm? = null

    /** Wecker wurde ausgeschaltet (nicht geschlummert) – Anlass fürs Morgen-Briefing. */
    private val _alarmDismissed = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val alarmDismissed: kotlinx.coroutines.flow.SharedFlow<Unit> = _alarmDismissed

    private fun ring(r: Ringing) {
        _ringing.update { list -> list.filterNot { it.id == r.id } + r }
        val alarm = gentleAlarm.takeIf { r.kind == RingKind.ALARM }
        if (alarm != null) alarm.start(onTimeout = { stopRinging(r.id, dismissed = false) })
        HouseholdNotifications.showRinging(context, r, silent = alarm != null)
    }

    fun stopRinging(id: String? = null) = stopRinging(id, dismissed = true)

    private fun stopRinging(id: String?, dismissed: Boolean) {
        val stopped = if (id == null) _ringing.value else _ringing.value.filter { it.id == id }
        _ringing.update { list -> if (id == null) emptyList() else list.filterNot { it.id == id } }
        stopped.forEach { HouseholdNotifications.cancel(context, it.id) }
        if (stopped.any { it.kind == RingKind.ALARM } && _ringing.value.none { it.kind == RingKind.ALARM }) {
            gentleAlarm?.stop()
            if (dismissed) _alarmDismissed.tryEmit(Unit)
        }
    }

    fun snooze(minutes: Int, id: String? = null) {
        val targets = if (id == null) _ringing.value else _ringing.value.filter { it.id == id }
        stopRinging(id, dismissed = false)
        targets.forEach { scheduler.scheduleSnooze(it.id, System.currentTimeMillis() + minutes * 60_000L) }
    }

    /** Nach Neustart, Zeitumstellung oder App-Start: alles neu planen, Verpasstes nachholen. */
    fun rescheduleAll() {
        val now = System.currentTimeMillis()
        val s = _state.value
        s.timers.forEach { t -> if (t.endsAtMs <= now) onFired(HouseholdScheduler.KIND_TIMER, t.id) else scheduler.scheduleTimer(t) }
        s.reminders.forEach { r -> if (r.atMs <= now - 6 * 3600_000L) deleteReminder(r.id) else if (r.atMs <= now) onFired(HouseholdScheduler.KIND_REMINDER, r.id) else scheduler.scheduleReminder(r) }
        s.alarms.forEach { a ->
            if (a.days.isEmpty() && a.enabled && (a.onceAtMs ?: 0) <= now) {
                mutate { st -> st.copy(alarms = st.alarms.map { if (it.id == a.id) it.copy(enabled = false) else it }) }
            } else if (a.enabled) scheduler.scheduleAlarm(a)
        }
    }

    companion object {
        const val MAX_NOTES = 50
    }
}
