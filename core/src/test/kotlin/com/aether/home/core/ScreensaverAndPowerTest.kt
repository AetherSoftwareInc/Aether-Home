package com.aether.home.core

import com.aether.home.core.power.PowerChoice
import com.aether.home.core.power.PowerMode
import com.aether.home.core.power.PowerPolicy
import com.aether.home.core.power.PowerProfiles
import com.aether.home.core.screensaver.MoonPhase
import com.aether.home.core.screensaver.ScreensaverScheduler
import com.aether.home.core.screensaver.ScreensaverSlot
import com.aether.home.core.screensaver.ScreensaverTab
import com.aether.home.core.tts.SpeechTextPreprocessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ScreensaverAndPowerTest {

    @Test fun thereAreExactlyTwentyTabs() = assertEquals(20, ScreensaverTab.entries.size)

    @Test fun everyCycleShowsAllTabsAndVariesEachTab() {
        val s = ScreensaverScheduler(seed = 42)
        val slots: List<ScreensaverSlot> = List(20 * 4) { s.next() }
        val cycles = slots.chunked(20)
        cycles.forEach { c -> assertEquals(ScreensaverTab.entries.toSet(), c.map { it.tab }.toSet()) }
        slots.zipWithNext().forEach { (a, b) -> assertNotEquals(a.tab, b.tab) }
        for (i in 1 until cycles.size) {
            val prev = cycles[i - 1].associate { it.tab to it.variation }
            cycles[i].forEach { slot ->
                val p = prev.getValue(slot.tab)
                assertTrue("${slot.tab} muss sich sichtbar unterscheiden", p.layout != slot.variation.layout || p.decoration != slot.variation.decoration)
                assertTrue(slot.variation.hueShift in -18f..18f && slot.variation.scale in 0.96f..1.04f)
            }
        }
    }

    @Test fun unavailableTabsAreSkipped() {
        val s = ScreensaverScheduler(seed = 7)
        repeat(60) { assertTrue(!s.next { !it.requiresNetwork }.tab.requiresNetwork) }
        assertEquals(ScreensaverTab.CLOCK, ScreensaverScheduler(seed = 1).next { false }.tab)
    }

    @Test fun powerPolicy() {
        assertEquals(PowerMode.ECO, PowerPolicy.resolve(PowerChoice.AUTO, 15, charging = false, systemPowerSave = false))
        assertEquals(PowerMode.ECO, PowerPolicy.resolve(PowerChoice.AUTO, 90, charging = true, systemPowerSave = true))
        assertEquals(PowerMode.PERFORMANCE, PowerPolicy.resolve(PowerChoice.AUTO, 50, charging = true, systemPowerSave = false))
        assertEquals(PowerMode.BALANCED, PowerPolicy.resolve(PowerChoice.AUTO, 50, charging = false, systemPowerSave = false))
        assertEquals(PowerMode.PERFORMANCE, PowerPolicy.resolve(PowerChoice.PERFORMANCE, 5, charging = false, systemPowerSave = true))
        val eco = PowerProfiles.of(PowerMode.ECO)
        val perf = PowerProfiles.of(PowerMode.PERFORMANCE)
        assertTrue(!eco.animationsEnabled && !eco.wakeWordAlwaysOn && eco.contentRefreshMs > perf.contentRefreshMs)
    }

    @Test fun moonPhaseMatchesKnownDates() {
        val newMoon = MoonPhase.at(Instant.parse("2024-01-11T11:57:00Z").toEpochMilli())
        assertTrue("Alter ${newMoon.ageDays}", newMoon.ageDays < 0.7 || newMoon.ageDays > 28.8)
        val fullMoon = MoonPhase.at(Instant.parse("2024-01-25T17:54:00Z").toEpochMilli())
        assertEquals("Vollmond", fullMoon.name)
        assertTrue(fullMoon.illumination > 0.97)
    }

    @Test fun speechPreprocessing() {
        assertEquals(
            "Heute minus 3 Grad, zum Beispiel in Berlin, Regen zu 80 Prozent.",
            SpeechTextPreprocessor.prepare("Heute -3 °C, z. B. in **Berlin**, Regen zu 80 %."),
        )
        val chunks = SpeechTextPreprocessor.chunks("Erster Satz. Zweiter Satz. Dritter Satz.")
        assertEquals(listOf("Erster Satz.", "Zweiter Satz. Dritter Satz."), chunks)
        val long = "wort ".repeat(120).trim()
        assertTrue(SpeechTextPreprocessor.chunks(long, 100).all { it.length <= 100 })
    }
}
