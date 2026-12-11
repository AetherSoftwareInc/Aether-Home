package com.aether.home.core.display

import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Display-Nachtmodus: zu [off] geht das Display aus (Geräte-Admin sperrt), zu [on] schaltet Aether es wieder ein.
 * Das Fenster darf über Mitternacht gehen (22:30 → 6:30). Der Wecker schaltet das Display ohnehin ein.
 */
data class NightDisplaySchedule(
    val enabled: Boolean = false,
    val off: LocalTime = LocalTime.of(22, 30),
    val on: LocalTime = LocalTime.of(6, 30),
) {
    /** true, wenn [now] im Nachtfenster liegt. */
    fun isNight(now: LocalTime): Boolean = when {
        off == on -> false
        off < on -> now >= off && now < on
        else -> now >= off || now < on
    }

    /** Nächster Zeitpunkt nach [now], an dem [time] erreicht wird. */
    private fun next(now: LocalDateTime, time: LocalTime): LocalDateTime {
        val today = now.toLocalDate().atTime(time)
        return if (today.isAfter(now)) today else today.plusDays(1)
    }

    fun nextOff(now: LocalDateTime): LocalDateTime = next(now, off)
    fun nextOn(now: LocalDateTime): LocalDateTime = next(now, on)

    companion object {
        /** „22:30“, „6“, „06.30“ → Uhrzeit; sonst null. */
        fun parseTime(text: String): LocalTime? {
            val m = Regex("^\\s*(\\d{1,2})(?:[:.](\\d{2}))?\\s*(?:uhr)?\\s*$", RegexOption.IGNORE_CASE).find(text) ?: return null
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].ifEmpty { "0" }.toInt()
            return if (h in 0..23 && min in 0..59) LocalTime.of(h, min) else null
        }

        fun format(t: LocalTime): String = "%d:%02d".format(t.hour, t.minute)
    }
}
