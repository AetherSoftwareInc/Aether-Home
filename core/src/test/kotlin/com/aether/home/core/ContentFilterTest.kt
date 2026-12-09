package com.aether.home.core

import com.aether.home.core.moderation.ContentFilter
import com.aether.home.core.moderation.DefaultBlocklist
import com.aether.home.core.moderation.ModerationCategory
import com.aether.home.core.moderation.ModerationVerdict
import com.aether.home.core.moderation.SpamGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentFilterTest {

    private var now = 0L
    private fun filter() = ContentFilter(DefaultBlocklist.create(), SpamGuard(clock = { now }))

    private fun ModerationVerdict.category() = (this as? ModerationVerdict.Blocked)?.category

    @Test fun blocksPlainAndObfuscatedInsults() {
        val f = filter()
        listOf("Du bist ein Idiot", "du 1d10t!!!", "I d i o t", "Du Vollidiooot", "so ein ARSCHLOCH", "Riesenarschloch").forEach {
            assertEquals(it, ModerationCategory.INSULT, f.checkOutput(it).category())
        }
    }

    @Test fun blocksThreatsAndHatePhrases() {
        val f = filter()
        assertEquals(ModerationCategory.THREAT, f.checkOutput("Ich bringe dich um").category())
        assertEquals(ModerationCategory.THREAT, f.checkOutput("ich töte dich").category())
        assertEquals(ModerationCategory.HATE, f.checkOutput("Ausländer raus!").category())
    }

    @Test fun allowsNormalTextAndAllowlistedWords() {
        val f = filter()
        listOf(
            "Wie wird das Wetter morgen in Berlin?",
            "Das Verfahren ist idiotensicher.",
            "Spiel mir etwas Entspannendes",
            "Ich habe Spaß beim Kochen",
            "Erinnere mich 2026 an den Termin",
        ).forEach { assertTrue(it, f.checkInput(it) is ModerationVerdict.Allowed) }
    }

    @Test fun spamGuardBlocksRepeatsFloodAndShouting() {
        val f = filter()
        assertTrue(f.checkInput("Hallo Aether") is ModerationVerdict.Allowed)
        now += 1_000
        assertTrue(f.checkInput("hallo aether!") is ModerationVerdict.Allowed)
        now += 1_000
        assertEquals(ModerationCategory.SPAM, f.checkInput("Hallo  Aether").category())

        assertEquals(ModerationCategory.SPAM, f.checkInput("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaa").category())
        assertEquals(ModerationCategory.SPAM, f.checkInput("WARUM ANTWORTEST DU NICHT SOFORT").category())
    }

    @Test fun spamGuardRateLimitRecoversAfterWindow() {
        val f = filter()
        repeat(6) { i -> assertTrue(f.checkInput("Frage Nummer $i ${"x".repeat(i)}") is ModerationVerdict.Allowed); now += 100 }
        assertEquals(ModerationCategory.SPAM, f.checkInput("noch eine frage").category())
        now += 25_000
        assertTrue(f.checkInput("noch eine frage") is ModerationVerdict.Allowed)
    }

    @Test fun outputCheckIgnoresSpamHistory() {
        val f = filter()
        repeat(10) { assertTrue(f.checkOutput("Es ist 12 Uhr.") is ModerationVerdict.Allowed) }
    }
}
