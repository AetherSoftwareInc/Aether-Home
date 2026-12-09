package com.aether.home.core

import com.aether.home.core.wakeword.KoelnerPhonetik
import com.aether.home.core.wakeword.PronunciationNormalizer
import com.aether.home.core.wakeword.WakeWordCalibrator
import com.aether.home.core.wakeword.WakeWordMatcher
import com.aether.home.core.wakeword.WakeWordProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordTest {

    @Test fun koelnerPhonetikReferenceValues() {
        assertEquals("65752682", KoelnerPhonetik.encode("Müller-Lüdenscheidt"))
        assertEquals("3412", KoelnerPhonetik.encode("Wikipedia"))
    }

    @Test fun pronunciationVariantsCollapse() {
        listOf("Aether", "Äther", "Ether", "Aetha", "Ätha").forEach {
            assertEquals(it, "eta", PronunciationNormalizer.normalize(it))
        }
    }

    @Test fun detectsWakeWordVariants() {
        val m = WakeWordMatcher(WakeWordProfile())
        listOf("Aether", "Äther", "ether", "Hey Aether", "aetha", "Ae ther", "Aether, wie spät ist es?").forEach {
            assertTrue(it, m.evaluate(it).detected)
        }
    }

    @Test fun rejectsDissimilarAndConfusableWords() {
        val m = WakeWordMatcher(WakeWordProfile())
        listOf("Harald", "Peter", "Wie wird das Wetter", "Esther", "Hallo", "etwa", "Theater", "Ethan", "aber", "Beta").forEach {
            assertFalse(it, m.evaluate(it).detected)
        }
        assertTrue("Harald muss deutlich unter der Schwelle liegen", m.evaluate("Harald").score < 0.5)
    }

    @Test fun checksAllRecognizerAlternatives() {
        val m = WakeWordMatcher(WakeWordProfile())
        assertTrue(m.evaluate(listOf("Harald", "Äther")).detected)
    }

    @Test fun extractsCommandAfterWakeWord() {
        val m = WakeWordMatcher(WakeWordProfile())
        assertEquals("wie spät ist es?", m.remainderAfterWakeWord("Aether, wie spät ist es?"))
        assertNull(m.remainderAfterWakeWord("Aether"))
    }

    @Test fun calibrationLearnsPersonalPronunciationWithoutOpeningTheDoorForHarald() {
        val before = WakeWordMatcher(WakeWordProfile())
        assertFalse("Ohne Kalibrierung zu unähnlich", before.evaluate("Ätna").detected)

        val cal = WakeWordCalibrator(WakeWordProfile())
        assertEquals(WakeWordCalibrator.Status.MATCHES_ALREADY, cal.addPositiveSample(listOf("Aether")).status)
        assertEquals(WakeWordCalibrator.Status.ALIAS_ADDED, cal.addPositiveSample(listOf("Ätna")).status)
        assertEquals(WakeWordCalibrator.Status.TOO_DIFFERENT, cal.addPositiveSample(listOf("Harald")).status)
        assertEquals(WakeWordCalibrator.Status.NEGATIVE_ADDED, cal.addNegativeSample(listOf("Edda")).status)

        val after = WakeWordMatcher(cal.result())
        assertTrue(after.evaluate("Ätna").detected)
        assertTrue(after.evaluate("Aether").detected)
        assertFalse(after.evaluate("Harald").detected)
        assertFalse(after.evaluate("Edda").detected)
    }

    @Test fun sensitivityChangesThreshold() {
        assertTrue(WakeWordProfile(sensitivity = 0f).threshold > WakeWordProfile(sensitivity = 1f).threshold)
        // "Atha" ist eine Grenz-Variante: bei strenger Einstellung abgelehnt, bei Standard akzeptiert.
        assertFalse(WakeWordMatcher(WakeWordProfile(sensitivity = 0f)).evaluate("Atha").detected)
        assertTrue(WakeWordMatcher(WakeWordProfile(sensitivity = 0.5f)).evaluate("Atha").detected)
    }

    @Test fun profileRoundTrip() {
        val p = WakeWordProfile(aliases = setOf("etna"), sensitivity = 0.7f)
        assertEquals(p, WakeWordProfile.decode(p.encode()))
        assertEquals(WakeWordProfile(), WakeWordProfile.decode(""))
    }
}
