package com.aether.home.core

import com.aether.home.core.display.NightDisplaySchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime

class NightDisplayTest {
    private val s = NightDisplaySchedule(true, LocalTime.of(22, 30), LocalTime.of(6, 30))

    @Test fun windowOverMidnight() {
        assertTrue(s.isNight(LocalTime.of(23, 0)))
        assertTrue(s.isNight(LocalTime.of(3, 0)))
        assertFalse(s.isNight(LocalTime.of(6, 30)))
        assertFalse(s.isNight(LocalTime.of(12, 0)))
        assertTrue(NightDisplaySchedule(true, LocalTime.of(1, 0), LocalTime.of(5, 0)).isNight(LocalTime.of(2, 0)))
        assertFalse(NightDisplaySchedule(true, LocalTime.of(1, 0), LocalTime.of(1, 0)).isNight(LocalTime.of(1, 0)))
    }

    @Test fun nextTimes() {
        val now = LocalDateTime.of(2026, 12, 11, 20, 0)
        assertEquals(LocalDateTime.of(2026, 12, 11, 22, 30), s.nextOff(now))
        assertEquals(LocalDateTime.of(2026, 12, 12, 6, 30), s.nextOn(now))
        assertEquals(LocalDateTime.of(2026, 12, 12, 22, 30), s.nextOff(LocalDateTime.of(2026, 12, 11, 22, 30)))
    }

    @Test fun voiceDisplayOff() {
        val f = { t: String -> com.aether.home.core.tools.DeviceVoiceCommands.normalize(t, "Computer") }
        assertTrue(com.aether.home.core.tools.DeviceVoiceCommands.turnsDisplayOff(f("Display aus")))
        assertTrue(com.aether.home.core.tools.DeviceVoiceCommands.turnsDisplayOff(f("Mach den Bildschirm aus")))
        assertFalse(com.aether.home.core.tools.DeviceVoiceCommands.turnsDisplayOff(f("Bildschirm heller")))
    }

    @Test fun parse() {
        assertEquals(LocalTime.of(6, 0), NightDisplaySchedule.parseTime("6"))
        assertEquals(LocalTime.of(22, 30), NightDisplaySchedule.parseTime("22.30 Uhr"))
        assertNull(NightDisplaySchedule.parseTime("25:00"))
        assertEquals("6:05", NightDisplaySchedule.format(LocalTime.of(6, 5)))
    }
}
