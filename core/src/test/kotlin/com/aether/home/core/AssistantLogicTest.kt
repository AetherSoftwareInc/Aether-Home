package com.aether.home.core

import com.aether.home.core.connectors.ActionRisk
import com.aether.home.core.connectors.GermanDateTime
import com.aether.home.core.images.ImageQuery
import com.aether.home.core.presence.MotionDetector
import com.aether.home.core.presence.PresenceTracker
import com.aether.home.core.settings.ActionDecision
import com.aether.home.core.settings.ActionPolicy
import com.aether.home.core.settings.AutomationLevel
import com.aether.home.core.update.GitHubAsset
import com.aether.home.core.update.GitHubRelease
import com.aether.home.core.update.ReleaseManifest
import com.aether.home.core.update.UpdateCheck
import com.aether.home.core.update.UpdateLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class AssistantLogicTest {

    private val now = LocalDateTime.of(2026, 12, 10, 10, 0) // Donnerstag

    @Test fun germanDateTimes() {
        assertEquals(LocalDateTime.of(2026, 12, 11, 15, 0), GermanDateTime.parse("Zahnarzt morgen um 15 Uhr", now)?.dateTime)
        assertEquals(LocalDateTime.of(2026, 12, 10, 18, 30), GermanDateTime.parse("heute 18:30 Training", now)?.dateTime)
        assertEquals(LocalDateTime.of(2026, 12, 12, 9, 0), GermanDateTime.parse("übermorgen", now)?.dateTime)
        assertEquals(LocalDateTime.of(2026, 12, 11, 20, 0), GermanDateTime.parse("am Freitag um 20 Uhr Kino", now)?.dateTime)
        assertEquals(LocalDateTime.of(2026, 12, 24, 19, 0), GermanDateTime.parse("Bescherung am 24.12. um 19 Uhr", now)?.dateTime)
        assertEquals(LocalDateTime.of(2026, 12, 10, 12, 0), GermanDateTime.parse("in 2 Stunden", now)?.dateTime)
        assertEquals(LocalDateTime.of(2026, 12, 11, 8, 0), GermanDateTime.parse("um 8 Uhr joggen", now)?.dateTime) // 8 Uhr heute ist vorbei
        assertEquals(null, GermanDateTime.parse("Einkaufen", now))
        assertEquals("Zahnarzt", GermanDateTime.stripDateWords("Zahnarzt morgen um 15 Uhr"))
        assertEquals("Kino", GermanDateTime.stripDateWords("am Freitag um 20 Uhr Kino"))
    }

    @Test fun automationPolicy() {
        assertEquals(ActionDecision.EXECUTE, ActionPolicy.decide(AutomationLevel.SAFE_AUTO, ActionRisk.LOW))
        assertEquals(ActionDecision.CONFIRM, ActionPolicy.decide(AutomationLevel.SAFE_AUTO, ActionRisk.MEDIUM))
        assertEquals(ActionDecision.EXECUTE, ActionPolicy.decide(AutomationLevel.FULL, ActionRisk.MEDIUM))
        assertEquals(ActionDecision.CONFIRM, ActionPolicy.decide(AutomationLevel.FULL, ActionRisk.HIGH))
        assertEquals(ActionDecision.BLOCKED, ActionPolicy.decide(AutomationLevel.OFF, ActionRisk.LOW))
    }

    @Test fun motionAndPresence() {
        val w = 64; val h = 48
        val still = ByteArray(w * h) { 100 }
        val moved = still.copyOf().also { for (y in 0 until 24) for (x in 0 until 32) it[y * w + x] = 200.toByte() }
        val brighter = ByteArray(w * h) { 140.toByte() }
        val d = MotionDetector()
        assertEquals(0f, d.feed(still, w, h))
        assertEquals(0f, d.feed(still, w, h))
        assertTrue(d.feed(moved, w, h) > 0.2f)
        d.reset(); d.feed(still, w, h)
        assertEquals("Licht an ist keine Bewegung", 0f, d.feed(brighter, w, h))

        val t = PresenceTracker(absenceTimeoutMs = 60_000, startPresentAtMs = 0)
        assertEquals(null, t.onMeasurement(0f, 30_000))
        assertEquals(PresenceTracker.Event.BECAME_ABSENT, t.onMeasurement(0f, 61_000))
        assertEquals("eine einzelne Störung reicht nicht", null, t.onMeasurement(0.5f, 62_000))
        assertEquals(PresenceTracker.Event.BECAME_PRESENT, t.onMeasurement(0.5f, 63_000))
    }

    @Test fun imageQueryVocabulary() {
        val labels = listOf("background", "tench", "goldfish", "Chihuahua", "beagle", "Mexican hairless", "timber wolf", "tabby", "tiger cat", "sports car", "seashore")
        val v = ImageQuery.Vocabulary(labels)
        assertEquals(setOf("tabby", "tiger cat"), v.labelsFor("Katze").intersect(labels.map { it.lowercase() }.toSet()))
        assertEquals(setOf("chihuahua", "beagle", "mexican hairless"), v.labelsFor("Hund"))
        assertTrue("seashore" in v.labelsFor("Strand"))
        val wanted = v.labelsFor("Katzen")
        assertTrue(ImageQuery.score(listOf("tabby" to 0.7f, "beagle" to 0.1f), wanted, "Katzen", "IMG_1.jpg", "Camera") > 0.6f)
        assertTrue(ImageQuery.score(emptyList(), wanted, "Urlaub", "urlaub_2024.jpg", "Camera") > 0.5f)
    }

    @Test fun updateDecision() {
        val sha = "a".repeat(64)
        val rel = GitHubRelease("v0.2.0-b12", assets = listOf(GitHubAsset("update.json", "https://x/update.json"), GitHubAsset("aether.apk", "https://x/aether.apk")))
        val manifest = ReleaseManifest(12, "0.2.0", "aether.apk", sha)
        assertTrue(UpdateLogic.evaluate(5, 34, rel, manifest) is UpdateCheck.Available)
        assertEquals(UpdateCheck.UpToDate, UpdateLogic.evaluate(12, 34, rel, manifest))
        assertTrue(UpdateLogic.evaluate(5, 34, rel, manifest.copy(sha256 = "")) is UpdateCheck.Failed)
        assertTrue(UpdateLogic.evaluate(5, 25, rel, manifest.copy(minSdk = 26)) is UpdateCheck.Incompatible)
        val parsed = UpdateLogic.parseRelease("""{"tag_name":"v1","assets":[{"name":"update.json","browser_download_url":"https://u","size":3}],"unknown":1}""")
        assertEquals("https://u", UpdateLogic.manifestUrl(parsed))
    }
}
