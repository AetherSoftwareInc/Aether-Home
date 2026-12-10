package com.aether.home.core

import com.aether.home.core.household.Durations
import com.aether.home.core.household.HouseAlarm
import com.aether.home.core.household.HouseholdCommand
import com.aether.home.core.household.HouseholdCommand.AddReminder
import com.aether.home.core.household.HouseholdCommand.AddToList
import com.aether.home.core.household.HouseholdCommand.SetAlarm
import com.aether.home.core.household.HouseholdCommand.StartTimer
import com.aether.home.core.household.HouseholdParser
import com.aether.home.core.household.HouseholdState
import com.aether.home.core.household.HouseholdText
import com.aether.home.core.household.ShoppingItem
import com.aether.home.core.household.nextTrigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class HouseholdTest {

    private val now = LocalDateTime.of(2026, 12, 10, 10, 0) // Donnerstag
    private fun p(s: String, ringing: Boolean = false) = HouseholdParser.parse(s, now, ringing)

    @Test fun durations() {
        assertEquals(600L, Durations.parse("10 Minuten"))
        assertEquals(5400L, Durations.parse("1 Stunde 30 Minuten"))
        assertEquals(5400L, Durations.parse("eineinhalb Stunden"))
        assertEquals(1800L, Durations.parse("eine halbe Stunde"))
        assertEquals(90L, Durations.parse("90 Sekunden"))
        assertEquals(300L, Durations.parse("fünf min"))
        assertEquals(900L, Durations.parse("eine Viertelstunde"))
        assertEquals(1500L, Durations.parse("fünfundzwanzig Minuten"))
        assertNull(Durations.parse("Nudeln"))
        assertEquals("1 Stunde und 30 Minuten", Durations.speak(5400))
        assertEquals("45 Sekunden", Durations.speak(45))
        assertEquals("9:05", Durations.clock(545))
        assertEquals("1:00:00", Durations.clock(3600))
    }

    @Test fun timers() {
        assertEquals(StartTimer(600, "Nudeln"), p("Timer 10 Minuten Nudeln"))
        assertEquals(StartTimer(300, null), p("Stell einen Timer auf 5 Minuten"))
        assertEquals(StartTimer(1200, "Pizza"), p("Starte einen Pizza Timer für 20 Minuten"))
        assertEquals(StartTimer(600, null), p("Timer auf 10"))
        assertEquals(HouseholdCommand.CancelTimer(null, true), p("Lösche alle Timer"))
        assertTrue(p("Timer stoppen") is HouseholdCommand.CancelTimer)
        assertEquals(HouseholdCommand.TimerStatus, p("Wie lange läuft der Timer noch?"))
        assertTrue(p("Stell einen Timer") is HouseholdCommand.Incomplete)
    }

    @Test fun alarms() {
        val a = p("Weck mich um 7 Uhr") as SetAlarm
        assertEquals(LocalDateTime.of(2026, 12, 11, 7, 0), a.at)
        val b = p("Stell den Wecker auf 6:30 werktags") as SetAlarm
        assertEquals(setOf(1, 2, 3, 4, 5), b.days)
        assertEquals(6 to 30, b.hour to b.minute)
        val c = p("Weck mich in 20 Minuten") as SetAlarm
        assertEquals(LocalDateTime.of(2026, 12, 10, 10, 20), c.at)
        assertEquals(HouseholdCommand.CancelAlarms, p("Wecker aus"))
        assertEquals(HouseholdCommand.AlarmStatus, p("Wann klingelt der Wecker?"))
        assertEquals(HouseholdCommand.StopRinging, p("Stopp", ringing = true))
        assertEquals(HouseholdCommand.Snooze(5), p("Noch 5 Minuten", ringing = true))
        assertNull(p("Stopp"))
    }

    @Test fun alarmNextTrigger() {
        val zone = ZoneId.of("Europe/Berlin")
        val weekdays = HouseAlarm("a", 6, 30, days = setOf(1, 2, 3, 4, 5))
        assertEquals(LocalDateTime.of(2026, 12, 11, 6, 30), weekdays.nextTrigger(now, zone)) // Fr
        val friday = now.plusDays(1).withHour(7)
        assertEquals(LocalDateTime.of(2026, 12, 14, 6, 30), weekdays.nextTrigger(friday, zone)) // Mo
        assertNull(weekdays.copy(enabled = false).nextTrigger(now, zone))
    }

    @Test fun reminders() {
        val r = p("Erinnere mich morgen um 15 Uhr an den Zahnarzt") as AddReminder
        assertEquals(LocalDateTime.of(2026, 12, 11, 15, 0), r.at)
        assertEquals("Zahnarzt", r.text)
        val w = p("Erinnere mich in 20 Minuten die Wäsche aufzuhängen") as AddReminder
        assertEquals(LocalDateTime.of(2026, 12, 10, 10, 20), w.at)
        assertEquals("Die Wäsche aufzuhängen", w.text)
        assertTrue(p("Erinnere mich an Milch") is HouseholdCommand.Incomplete)
        assertEquals(HouseholdCommand.CancelReminders, p("Lösche alle Erinnerungen"))
    }

    @Test fun shoppingList() {
        assertEquals(AddToList(listOf("Milch", "Eier", "2 Brote")), p("Setz Milch, Eier und 2 Brote auf die Einkaufsliste"))
        assertEquals(AddToList(listOf("Bananen")), p("Bananen auf die Einkaufsliste"))
        assertEquals(HouseholdCommand.RemoveFromList(listOf("Milch")), p("Nimm Milch von der Einkaufsliste"))
        assertEquals(HouseholdCommand.ShowList, p("Was steht auf der Einkaufsliste?"))
        assertEquals(HouseholdCommand.ClearList, p("Einkaufsliste leeren"))
        assertEquals(HouseholdCommand.ClearList, p("Lösche die Einkaufsliste"))
        assertNull(p("Wie wird das Wetter morgen?"))
        assertNull(p("Schreib Anna auf WhatsApp hallo"))
    }

    @Test fun stateRoundTrip() {
        val s = HouseholdState(shopping = listOf(ShoppingItem("1", "Milch")), alarms = listOf(HouseAlarm("a", 7, 0, days = setOf(1))))
        assertEquals(s, HouseholdState.decode(s.encode()))
        assertEquals(HouseholdState(), HouseholdState.decode("kaputt"))
        assertEquals("Milch, Eier und Brot", HouseholdText.listText(listOf("Milch", "Eier", "Brot")))
        assertEquals("morgen um 7:00", HouseholdText.whenText(LocalDateTime.of(2026, 12, 11, 7, 0), now))
    }
}
