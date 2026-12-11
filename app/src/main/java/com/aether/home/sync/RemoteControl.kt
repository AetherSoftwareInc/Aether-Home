package com.aether.home.sync

import android.content.Context
import android.media.AudioManager
import com.aether.home.core.sync.RemoteAlarm
import com.aether.home.core.sync.RemoteAlarmSettings
import com.aether.home.core.sync.RemoteItem
import com.aether.home.core.sync.RemoteRequest
import com.aether.home.core.sync.RemoteState
import com.aether.home.core.sync.RemoteTimer
import com.aether.home.household.AlarmSettingsStore
import com.aether.home.household.HouseholdRepository
import com.aether.home.household.SleepTimer
import com.aether.home.media.NowPlayingRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import java.time.LocalDateTime

/** Dashboard-Seite der Handy-Fernbedienung: führt Befehle aus und meldet den Zustand zurück. */
class RemoteControl(
    context: Context,
    private val household: HouseholdRepository,
    private val nowPlaying: NowPlayingRepository,
    private val alarm: AlarmSettingsStore,
    private val sleep: SleepTimer,
    private val deviceName: () -> String,
    /** Freitext-Befehle („Spiele …“, „Weck mich …“) laufen wie gesprochen durch den Assistenten. */
    val commands: MutableSharedFlow<String>,
) {
    private val audio = context.getSystemService(AudioManager::class.java)

    suspend fun handle(r: RemoteRequest, from: String): RemoteState {
        val a = r.args
        val message: String? = when (r.action) {
            "media" -> {
                when (a["key"]) { "next" -> nowPlaying.next(); "previous" -> nowPlaying.previous(); else -> nowPlaying.playPause() }
                delay(400); null
            }
            "volume" -> {
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val pct = a["percent"]?.toIntOrNull()?.coerceIn(0, 100) ?: 50
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, com.aether.home.core.media.VolumeMath.percentToIndex(pct, max), 0); null
            }
            "alarm.add" -> {
                val h = a["hour"]?.toIntOrNull()?.coerceIn(0, 23) ?: return state("Uhrzeit fehlt.")
                val m = a["minute"]?.toIntOrNull()?.coerceIn(0, 59) ?: 0
                val days = a["days"].orEmpty().split(',').mapNotNull { it.trim().toIntOrNull()?.takeIf { d -> d in 1..7 } }.toSet()
                val once = if (days.isEmpty()) LocalDateTime.now().withHour(h).withMinute(m).withSecond(0).withNano(0).let { if (it.isAfter(LocalDateTime.now())) it else it.plusDays(1) } else null
                household.setAlarm(h, m, days, once, a["label"]?.takeIf { it.isNotBlank() })
                "Wecker gestellt: %d:%02d Uhr".format(h, m)
            }
            "alarm.toggle" -> { household.toggleAlarm(a["id"].orEmpty(), a["enabled"] == "true"); null }
            "alarm.delete" -> { household.deleteAlarm(a["id"].orEmpty()); "Wecker gelöscht." }
            "alarm.stop" -> { household.stopRinging(); "Wecker aus." }
            "alarm.settings" -> {
                alarm.update { s ->
                    s.copy(
                        gentle = a["gentle"]?.toBooleanStrictOrNull() ?: s.gentle,
                        source = a["source"] ?: s.source,
                        spotifyPlaylist = a["spotifyPlaylist"] ?: s.spotifyPlaylist,
                        fadeMinutes = a["fadeMinutes"]?.toIntOrNull()?.coerceIn(0, 15) ?: s.fadeMinutes,
                        maxVolume = a["maxVolume"]?.toIntOrNull()?.coerceIn(5, 100) ?: s.maxVolume,
                        flash = a["flash"]?.toBooleanStrictOrNull() ?: s.flash,
                        briefing = a["briefing"]?.toBooleanStrictOrNull() ?: s.briefing,
                    )
                }; null
            }
            "shopping.add" -> { household.addItem(a["text"].orEmpty()); null }
            "shopping.toggle" -> { household.toggleItem(a["id"].orEmpty()); null }
            "shopping.clear_done" -> { household.clearDone(); null }
            "sleep" -> { val min = a["minutes"]?.toLongOrNull() ?: 0; if (min > 0) sleep.start(min * 60) else sleep.cancel(); null }
            "command" -> { a["text"]?.takeIf { it.isNotBlank() }?.let { commands.tryEmit(it.take(500)) }; "An ${deviceName()} geschickt."; }
            else -> null
        }
        return state(message)
    }

    private fun state(message: String?): RemoteState {
        val h = household.state.value
        val np = nowPlaying.state.value
        val s = alarm.state.value
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return RemoteState(
            name = deviceName(),
            title = np?.title, artist = np?.artist, app = np?.app, playing = np?.playing == true,
            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max,
            alarms = h.alarms.map { RemoteAlarm(it.id, it.hour, it.minute, it.days, it.enabled, it.label) }.sortedBy { it.hour * 60 + it.minute },
            timers = h.timers.map { RemoteTimer(it.id, it.label, it.endsAtMs) },
            shopping = h.shopping.map { RemoteItem(it.id, it.text, it.done) },
            alarmSettings = RemoteAlarmSettings(s.gentle, s.source, s.toneName, s.spotifyPlaylist, s.fadeMinutes, s.maxVolume, s.flash, s.briefing),
            sleepTimerEndsAt = sleep.endsAt.value,
            ringing = household.ringing.value.isNotEmpty(),
            message = message,
        )
    }
}
