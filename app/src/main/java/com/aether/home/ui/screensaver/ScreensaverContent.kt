package com.aether.home.ui.screensaver

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.screensaver.MoonPhase
import com.aether.home.core.screensaver.ScreensaverSlot
import com.aether.home.core.screensaver.ScreensaverTab
import com.aether.home.data.content.LocalContent
import com.aether.home.data.content.WeatherCodes
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.LocalPowerProfile
import com.aether.home.ui.components.rememberNow
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.roundToInt

enum class TabVisual { NONE, BREATH }

/** Einheitliches Datenmodell aller 20 Karten – die Layouts in ScreensaverScreen rendern es. */
@Immutable
data class TabContent(
    val icon: String,
    val headline: String,
    val subline: String? = null,
    val details: List<String> = emptyList(),
    val progress: Float? = null,
    /** Hinweis, z. B. auf einen Platzhalter oder veraltete Daten. */
    val note: String? = null,
    val visual: TabVisual = TabVisual.NONE,
) {
    val compact: Boolean get() = headline.length > 14
}

private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val HMS = DateTimeFormatter.ofPattern("HH:mm:ss")
private val DAY = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)
private val WEEKDAY_SHORT = DateTimeFormatter.ofPattern("EE", Locale.GERMAN)

private fun stand(ms: Long) = "Stand ${HM.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))}"

/**
 * Liefert den Inhalt der Karte. Lokale Inhalte (Zitat, Tipp, Fakt …) werden über den
 * Durchlauf ausgewählt, sodass bei jedem Durchlauf etwas anderes erscheint.
 */
@Composable
fun tabContent(slot: ScreensaverSlot): TabContent {
    val c = LocalAppContainer.current
    val profile = LocalPowerProfile.current
    val pick = slot.cycle + slot.tab.ordinal

    return when (slot.tab) {
        ScreensaverTab.CLOCK -> {
            val now by rememberNow(profile.showSeconds)
            TabContent("🕐", now.format(if (profile.showSeconds) HMS else HM), now.format(DAY))
        }

        ScreensaverTab.DATE -> {
            val today = LocalDate.now()
            TabContent(
                "📅",
                today.format(DateTimeFormatter.ofPattern("d. MMMM", Locale.GERMAN)),
                today.format(DateTimeFormatter.ofPattern("EEEE", Locale.GERMAN)) + " · KW " + today.get(WeekFields.ISO.weekOfWeekBasedYear()),
                listOf("Tag ${today.dayOfYear} von ${today.lengthOfYear()}"),
            )
        }

        ScreensaverTab.WEATHER_NOW -> {
            val state by c.weather.state.collectAsStateWithLifecycle()
            val w = state.data ?: return offline("🌡️")
            val look = WeatherCodes.describe(w.code)
            TabContent(
                look.emoji, "${w.temperatureC.roundToInt()}°", "${look.text} · ${w.place}",
                listOfNotNull(
                    "Gefühlt ${w.apparentC.roundToInt()}°",
                    "Wind ${w.windKmh.roundToInt()} km/h",
                    w.humidity.takeIf { it >= 0 }?.let { "Luftfeuchte $it %" },
                ),
                note = if (state.error != null) stand(state.fetchedAtMs) else null,
            )
        }

        ScreensaverTab.WEATHER_FORECAST -> {
            val state by c.weather.state.collectAsStateWithLifecycle()
            val w = state.data ?: return offline("📆")
            TabContent(
                "📆", "Die nächsten Tage", w.place,
                w.daily.drop(1).map { d ->
                    "${d.date.format(WEEKDAY_SHORT)}  ${WeatherCodes.describe(d.code).emoji}  ${d.minC.roundToInt()}° / ${d.maxC.roundToInt()}°"
                },
            )
        }

        ScreensaverTab.SUN_TIMES -> {
            val state by c.weather.state.collectAsStateWithLifecycle()
            val today = state.data?.daily?.firstOrNull() ?: return offline("🌅")
            TabContent("🌅", "${today.sunrise} – ${today.sunset}", "Sonnenaufgang & -untergang", listOf(state.data?.place.orEmpty()))
        }

        ScreensaverTab.NEWS_TOP -> {
            val state by c.news.state.collectAsStateWithLifecycle()
            val top = state.data?.firstOrNull() ?: return offline("📰")
            TabContent("📰", top.title, note = stand(state.fetchedAtMs))
        }

        ScreensaverTab.NEWS_BRIEFING -> {
            val state by c.news.state.collectAsStateWithLifecycle()
            val list = state.data.orEmpty()
            if (list.isEmpty()) return offline("🗞️")
            TabContent("🗞️", "Kurz & knapp", "${list.size} aktuelle Meldungen", list.drop(1).take(5).map { "• ${it.title}" })
        }

        ScreensaverTab.NOW_PLAYING -> TabContent(
            "🎵", "Keine Wiedergabe", "Medien-Steuerung",
            note = "Platzhalter: MediaSession/NotificationListener für „Läuft gerade“ anbinden",
        )

        ScreensaverTab.MUSIC_PICK -> {
            val (mood, genres) = LocalContent.musicFor(ZonedDateTime.now().hour)
            TabContent("🎧", mood, "Empfehlung für jetzt", genres.map { "♪ $it" }, note = "Platzhalter: Streaming-API für echte Titel")
        }

        ScreensaverTab.PODCAST_PICK -> {
            val (title, desc) = LocalContent.listeningIdeas[pick % LocalContent.listeningIdeas.size]
            TabContent("🎙️", title, desc)
        }

        ScreensaverTab.QUOTE -> {
            val q = LocalContent.quotes[pick % LocalContent.quotes.size]
            TabContent("❝", "„${q.text}“", "— ${q.author}")
        }

        ScreensaverTab.TIP -> TabContent("💡", LocalContent.tips[pick % LocalContent.tips.size])

        ScreensaverTab.FUN_FACT -> TabContent("✨", LocalContent.funFacts[pick % LocalContent.funFacts.size])

        ScreensaverTab.SYSTEM_STATUS -> {
            val st by c.systemStatus.status.collectAsStateWithLifecycle()
            val (avail, total) = remember(slot.index) { c.systemStatus.memorySnapshot() }
            TabContent(
                if (st.charging) "⚡" else "🔋",
                st.batteryPercent?.let { "$it %" } ?: "–",
                if (st.charging) "Lädt" else "Akku",
                listOf(
                    "RAM frei: ${"%.1f".format(avail / 1e9)} von ${"%.1f".format(total / 1e9)} GB",
                    if (st.powerSaveMode) "System-Energiesparmodus aktiv" else "System-Energiesparmodus aus",
                ),
                progress = st.batteryPercent?.let { it / 100f },
            )
        }

        ScreensaverTab.NETWORK_STATUS -> {
            val online by c.connectivity.isOnline.collectAsStateWithLifecycle()
            val metered = remember(online) { c.connectivity.isMetered() }
            TabContent(
                if (online) "📶" else "📴",
                if (online) "Online" else "Offline",
                if (!online) "Lokale Funktionen laufen weiter" else if (metered) "Getaktete Verbindung" else "WLAN / unbegrenzt",
            )
        }

        ScreensaverTab.POWER_MODE -> TabContent(
            "🔆", profile.mode.label, "Aktiver Energiemodus",
            listOf(
                "Animationen: ${if (profile.animationsEnabled) "an" else "aus"}",
                "Kartenwechsel alle ${profile.screensaverRotationMs / 1000} s",
                "Aktualisierung alle ${profile.contentRefreshMs / 60_000} min",
                "Wake-Word dauerhaft: ${if (profile.wakeWordAlwaysOn) "ja" else "nein"}",
            ),
        )

        ScreensaverTab.WORLD_CLOCK -> {
            val now by rememberNow(false)
            val zones = listOf("New York" to "America/New_York", "London" to "Europe/London", "Tokio" to "Asia/Tokyo", "Sydney" to "Australia/Sydney")
            TabContent(
                "🌍", now.format(HM), "Hier",
                zones.map { (name, id) -> "$name  ${ZonedDateTime.now(ZoneId.of(id)).format(HM)}" },
            )
        }

        ScreensaverTab.MOON_PHASE -> {
            val m = remember(slot.index) { MoonPhase.at(System.currentTimeMillis()) }
            TabContent(m.emoji, m.name, "${(m.illumination * 100).roundToInt()} % beleuchtet", listOf("Mondalter: ${"%.1f".format(m.ageDays)} Tage"))
        }

        ScreensaverTab.FOCUS_BREATH -> TabContent(
            "🌬️", "Atempause", "4 Sek. ein · 4 Sek. halten · 6 Sek. aus", visual = TabVisual.BREATH,
        )

        ScreensaverTab.YEAR_PROGRESS -> {
            val today = LocalDate.now()
            val share = today.dayOfYear.toFloat() / today.lengthOfYear()
            val daysToWeekend = ChronoUnit.DAYS.between(today, today.with(java.time.temporal.TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY)))
            TabContent(
                "⏳", "${(share * 100).roundToInt()} %", "von ${today.year} sind vorbei",
                listOf(if (daysToWeekend == 0L || today.dayOfWeek == DayOfWeek.SUNDAY) "Wochenende! 🎉" else "Noch $daysToWeekend Tage bis zum Wochenende"),
                progress = share,
            )
        }
    }
}

private fun offline(icon: String) = TabContent(icon, "Keine Daten", "Offline – wird bei Verbindung aktualisiert")
