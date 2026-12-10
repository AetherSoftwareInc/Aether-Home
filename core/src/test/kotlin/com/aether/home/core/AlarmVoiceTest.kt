package com.aether.home.core

import com.aether.home.core.household.HouseholdCommand
import com.aether.home.core.household.HouseholdParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class AlarmVoiceTest {
    private val now = LocalDateTime.of(2026, 12, 10, 21, 0)

    @Test fun snoozeByVoiceWhileRinging() {
        assertEquals(HouseholdCommand.Snooze(10), HouseholdParser.parse("noch 10 Minuten", now, ringing = true))
        assertEquals(HouseholdCommand.StopRinging, HouseholdParser.parse("Stopp", now, ringing = true))
    }

    @Test fun reminderByVoice() {
        val r = HouseholdParser.parse("Erinner mich um 18 Uhr an Wäsche", now) as HouseholdCommand.AddReminder
        assertEquals("Wäsche", r.text)
        assertEquals(18, r.at.hour)
    }

    @Test fun weekendAlarm() {
        val a = HouseholdParser.parse("Stell einen Wecker am Wochenende um 9 Uhr", now)
        assertTrue(a.toString(), a is HouseholdCommand.SetAlarm && a.days == setOf(6, 7) && a.hour == 9)
    }
}
