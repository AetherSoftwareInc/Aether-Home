package com.aether.home.core

import com.aether.home.core.ai.ChatTemplate
import com.aether.home.core.ai.DeviceMode
import com.aether.home.core.ai.DeviceProfile
import com.aether.home.core.ai.FastPath
import com.aether.home.core.ai.HardwareInfo
import com.aether.home.core.ai.ModelTier
import com.aether.home.core.ai.SentenceStream
import com.aether.home.core.ai.ThinkFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceProfileTest {
    private val a13 = HardwareInfo(totalRamMb = 3650, cpuCores = 8)
    private val flagship = HardwareInfo(totalRamMb = 7500, cpuCores = 8)
    private val big = HardwareInfo(totalRamMb = 11_400, cpuCores = 8)

    @Test fun tiers() {
        assertEquals(ModelTier.ECO, DeviceProfile.recommendedTier(a13))
        assertEquals(ModelTier.PRO, DeviceProfile.recommendedTier(flagship))
        assertNotNull(DeviceProfile.tierWarning(a13, ModelTier.PRO))
        assertNull(DeviceProfile.tierWarning(a13, ModelTier.STANDARD))
        assertNull(DeviceProfile.tierWarning(flagship, ModelTier.PRO))
        assertEquals(DeviceMode.STATIONARY, DeviceProfile.suggestedMode(a13))
        assertEquals(DeviceMode.MOBILE, DeviceProfile.suggestedMode(flagship))
    }

    @Test fun tuning() {
        val t = DeviceProfile.tuning(a13, ModelTier.ECO, brief = false)
        assertTrue(t.contextSize in 1024..2048)
        assertEquals(4, t.threads)
        assertTrue(t.maxResponseTokens in 120..150)
        assertTrue(DeviceProfile.tuning(a13, ModelTier.STANDARD, false).contextSize in 1024..2048)
        assertEquals(4096, DeviceProfile.tuning(flagship, ModelTier.PRO, false).contextSize)
        assertEquals(6, DeviceProfile.threads(big))
        assertEquals(3, DeviceProfile.threads(HardwareInfo(2000, 4)))
        // Manuelle Werte gewinnen
        val m = DeviceProfile.tuning(a13, ModelTier.ECO, true, contextOverride = 1024, threadsOverride = 2)
        assertEquals(1024, m.contextSize); assertEquals(2, m.threads); assertEquals(120, m.maxResponseTokens)
    }

    @Test fun thinkTagsNeverSpoken() {
        assertEquals("Es ist 12 Uhr.", ChatTemplate.CHATML.clean("<think>Der Nutzer fragt…</think>Es ist 12 Uhr."))
        // Während des Streamings: offener Block bleibt unsichtbar
        assertEquals("", ThinkFilter.strip("<think>Hmm, ich überlege"))
        assertEquals("Hallo", ThinkFilter.strip("Hallo<thi"))
        assertEquals("Ja.", ChatTemplate.LLAMA3.clean("Ja.<|eot_id|>"))
    }

    @Test fun firstClauseEarly() {
        val s = SentenceStream()
        assertEquals(listOf("Morgen wird es in Hamburg sonnig und warm,"), s.feed("Morgen wird es in Hamburg sonnig und warm, mit bis"))
        // Danach wieder nur ganze Sätze
        assertEquals(listOf("mit bis zu 24 Grad."), s.feed("Morgen wird es in Hamburg sonnig und warm, mit bis zu 24 Grad. Am"))
        val short = SentenceStream()
        assertTrue(short.feed("Ja, klar").isEmpty())
    }

    @Test fun fastStop() {
        assertTrue(FastPath.isStop("Stopp!"))
        assertTrue(FastPath.isStop("hör auf"))
        assertFalse(FastPath.isStop("stopp den Timer"))
    }
}
