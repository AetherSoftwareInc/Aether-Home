package com.aether.home.system

import android.content.Context
import com.aether.home.connectors.ActionExecutor
import com.aether.home.connectors.ActionResult
import com.aether.home.connectors.CalendarAccess
import com.aether.home.connectors.ConnectorRepository
import com.aether.home.core.ai.DeviceMode
import com.aether.home.core.cards.AnswerCard
import com.aether.home.core.cards.CardKind
import com.aether.home.core.proactive.BatteryAction
import com.aether.home.core.proactive.BatteryGuard
import com.aether.home.core.proactive.BatteryGuardConfig
import com.aether.home.core.proactive.BriefingInput
import com.aether.home.core.proactive.BriefingWindow
import com.aether.home.core.proactive.MorningBriefing
import com.aether.home.core.settings.DetailLevel
import com.aether.home.data.SettingsRepository
import com.aether.home.data.content.WeatherCodes
import com.aether.home.data.content.WeatherRepository
import com.aether.home.household.HouseholdRepository
import com.aether.home.presence.PresenceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Proaktive Meldung an den Assistenten: vorlesen, Karte zeigen – oder einen Befehl ausführen. */
sealed interface ProactiveEvent {
    data class Say(val text: String, val card: AnswerCard? = null, val notice: Boolean = false) : ProactiveEvent
    /** Befehl wie gesprochen ausführen (z. B. Smart-Home-Steckdose beim Akku-Schutz). */
    data class Command(val text: String, val silent: Boolean = true) : ProactiveEvent
}

/**
 * Proaktive Routinen ohne eigene Dienste (keine zusätzlichen Threads/Timer):
 *  - Morgen-Briefing: hängt an der Anwesenheitserkennung (stationär) – erste Bewegung im Zeitfenster.
 *  - Akku-Schutz: hängt am Akku-Broadcast (SystemStatusMonitor).
 *  - Privatsphäre-Modus: schaltet Kamera-Anwesenheit und Wake-Word hart ab.
 *  - Antwort-Karten: zentrale Anzeige mit automatischem Ausblenden.
 */
class ProactiveController(
    private val context: Context,
    private val settings: SettingsRepository,
    private val presence: PresenceController,
    private val systemStatus: SystemStatusMonitor,
    private val weather: WeatherRepository,
    private val household: HouseholdRepository,
    private val connectors: ConnectorRepository,
    private val executor: () -> ActionExecutor,
    private val scope: CoroutineScope,
) {
    private val calendar = CalendarAccess(context)
    private val guard = BatteryGuard()

    private val _events = MutableSharedFlow<ProactiveEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<ProactiveEvent> = _events.asSharedFlow()

    private val _card = MutableStateFlow<AnswerCard?>(null)
    val card: StateFlow<AnswerCard?> = _card.asStateFlow()
    @Volatile private var cardsEnabled = true

    fun start() {
        scope.launch { settings.settings.map { it.answerCards }.distinctUntilChanged().collect { cardsEnabled = it; if (!it) _card.value = null } }
        scope.launch { eveningSchoolLoop() }
        // Morgen-Briefing bei erkannter Ankunft/Bewegung
        scope.launch {
            presence.arrivals.collect { maybeGreet() }
        }
        // Akku-Schutz
        scope.launch {
            settings.settings.map { BatteryGuardConfig(it.batteryGuard, it.batteryUpper, it.batteryLower, it.batteryUsePlug) }
                .distinctUntilChanged().collect { guard.config = it }
        }
        scope.launch {
            systemStatus.status.collect { st ->
                val level = st.batteryPercent ?: return@collect
                val action = guard.onLevel(level, st.charging)
                if (action == BatteryAction.NONE) return@collect
                val s = settings.current()
                guard.message(action, level)?.let { _events.tryEmit(ProactiveEvent.Say(it, notice = action != BatteryAction.WARN_HIGH)) }
                when (action) {
                    BatteryAction.PLUG_OFF -> s.batteryPlugOff.takeIf { it.isNotBlank() }?.let { _events.tryEmit(ProactiveEvent.Command(it)) }
                    BatteryAction.PLUG_ON -> s.batteryPlugOn.takeIf { it.isNotBlank() }?.let { _events.tryEmit(ProactiveEvent.Command(it)) }
                    else -> Unit
                }
            }
        }
    }

    // ───────────── Karten ─────────────

    fun showCard(card: AnswerCard?) {
        if (card == null || !cardsEnabled) return
        _card.value = card
        val shown = card
        scope.launch {
            kotlinx.coroutines.delay(card.durationMs)
            if (_card.value === shown) _card.value = null
        }
    }

    fun dismissCard() { _card.value = null }

    // ───────────── Morgen-Briefing ─────────────

    private suspend fun maybeGreet() {
        val s = settings.current()
        if (!s.briefingEnabled || s.privacyMode || s.deviceMode != DeviceMode.STATIONARY) return
        val today = LocalDate.now()
        val last = runCatching { LocalDate.parse(s.briefingLastDate) }.getOrNull()
        if (!MorningBriefing.shouldGreet(LocalTime.now(), today, last, BriefingWindow.parse(s.briefingWindow))) return
        settings.setBriefingLastDate(today.toString())
        val (text, card) = composeBriefing()
        _events.tryEmit(ProactiveEvent.Say(text, card))
    }

    /** Briefing zusammenstellen (auch für „Guten Morgen“ und die Routine). */
    suspend fun composeBriefing(): Pair<String, AnswerCard> {
        val s = settings.current()
        val input = BriefingInput(
            name = s.userName,
            weather = weatherLine(),
            events = events(),
            reminders = remindersToday(),
            shoppingCount = household.state.value.shopping.count { !it.done },
            notes = household.state.value.notes.takeLast(2).reversed().map { it.text },
            departures = departures(),
            nextAlarm = household.nextAlarm()?.second?.format(TIME),
            school = schoolToday(),
        )
        val now = LocalTime.now()
        val text = MorningBriefing.compose(now, input)
        val card = AnswerCard.of(CardKind.BRIEFING, MorningBriefing.greeting(now, s.userName).trimEnd('!'), LocalDate.now().format(DAY), MorningBriefing.cardLines(input))
        return text to card
    }

    private suspend fun weatherLine(): String? = withTimeoutOrNull(6_000) {
        weather.refresh(maxAgeMs = 30 * 60_000L)
        val w = weather.state.value.data ?: return@withTimeoutOrNull null
        val today = w.daily.firstOrNull()
        "${WeatherCodes.describe(w.code).text}, ${w.temperatureC.roundToInt()} Grad" +
            (today?.let { ", bis ${it.maxC.roundToInt()} Grad" } ?: "")
    }

    private suspend fun events(): List<String> {
        if (!calendar.hasPermission()) return emptyList()
        val today = LocalDate.now()
        return runCatching { calendar.upcoming(1) }.getOrDefault(emptyList())
            .filter { it.begin.toLocalDate() == today }
            .map { if (it.allDay) it.title else "${it.begin.format(TIME)} ${it.title}" }
    }

    private fun remindersToday(): List<String> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        return household.state.value.reminders
            .map { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.atMs), zone) to it.text }
            .filter { it.first.toLocalDate() == today }
            .sortedBy { it.first }
            .map { "${it.first.format(TIME)} ${it.second}" }
    }

    /** WebUntis eingerichtet, eingeschaltet und nicht im Privatsphäremodus? */
    private suspend fun schoolReady(key: String): Boolean {
        val c = connectors.get(WEBUNTIS) ?: return false
        if (!c.state.enabled || c.setting("username").isBlank() || c.setting("password").isBlank()) return false
        if (settings.current().privacyMode) return false
        return c.setting(key) != "false" && c.setting(key) != "off"
    }

    /** Stundenplan heute fürs Morgen-Briefing (nur Schultage). */
    private suspend fun schoolToday(): String? {
        if (!schoolReady("in_briefing")) return null
        val r = withTimeoutOrNull(10_000) { executor().execute(WEBUNTIS, "timetable", mapOf("_input" to "heute"), DetailLevel.BRIEF) }
        return (r as? ActionResult.Done)?.message?.takeUnless { "keinen Unterricht" in it }
    }

    /** Am Vorabend: Schulsachen für morgen ansagen (Uhrzeit aus dem WebUntis-Skill, „aus“ = nie). */
    private suspend fun eveningSchoolLoop() {
        var lastDay: LocalDate? = null
        while (true) {
            val at = connectors.get(WEBUNTIS)?.setting("evening")?.let { com.aether.home.core.display.NightDisplaySchedule.parseTime(it) }
            val now = LocalDateTime.now()
            if (at == null) { kotlinx.coroutines.delay(15 * 60_000L); continue }
            val target = now.toLocalDate().atTime(at)
            if (now.isBefore(target)) {
                kotlinx.coroutines.delay(java.time.Duration.between(now, target).toMillis().coerceAtMost(15 * 60_000L).coerceAtLeast(1_000))
                continue
            }
            // Bis zu 30 min nach der Zeit noch ansagen (z. B. wenn das Gerät gerade schlief), aber nur einmal am Tag.
            if (lastDay != now.toLocalDate() && now.isBefore(target.plusMinutes(30)) && schoolReady("evening")) {
                lastDay = now.toLocalDate()
                val r = withTimeoutOrNull(10_000) { executor().execute(WEBUNTIS, "materials", mapOf("_input" to "morgen"), DetailLevel.BRIEF) }
                (r as? ActionResult.Done)?.message?.takeUnless { "keinen Unterricht" in it }?.let {
                    _events.tryEmit(ProactiveEvent.Say("Für die Schule: $it"))
                }
            }
            kotlinx.coroutines.delay(15 * 60_000L)
        }
    }

    /** Abfahrten nur, wenn der ÖPNV-Konnektor installiert/aktiv und eingerichtet ist. */
    private suspend fun departures(): List<String> {
        val c = connectors.get(TRANSIT) ?: return emptyList()
        if (!c.state.enabled || c.setting("stop").isBlank() || c.setting("in_briefing") == "false") return emptyList()
        val r = withTimeoutOrNull(8_000) { executor().execute(TRANSIT, "departures", emptyMap(), DetailLevel.BRIEF) }
        return (r as? ActionResult.Done)?.card?.lines?.take(3).orEmpty()
    }

    companion object {
        const val TRANSIT = "aether.transit"
        const val WEBUNTIS = "aether.webuntis"
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
        private val DAY = DateTimeFormatter.ofPattern("EEEE, d. MMMM", java.util.Locale.GERMAN)
    }
}
