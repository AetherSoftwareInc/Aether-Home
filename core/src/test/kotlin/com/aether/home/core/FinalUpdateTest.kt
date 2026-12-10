package com.aether.home.core

import com.aether.home.core.media.NowPlayingQuestion
import com.aether.home.core.tools.DeviceVoiceCommands
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class FinalUpdateTest {
    @Test fun installUpdate() {
        assertTrue(DeviceVoiceCommands.installsUpdate("installiere das update"))
        assertTrue(DeviceVoiceCommands.checksAndInstallsUpdate("such nach updates und installiere das update"))
        assertFalse(DeviceVoiceCommands.installsUpdate("such nach updates"))
    }
    @Test fun recognize() {
        assertTrue(NowPlayingQuestion.asksToRecognize("erkenne dieses lied", "computer"))
        assertTrue(NowPlayingQuestion.matches("was laeuft da gerade", "computer"))
    }
}
