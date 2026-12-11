package com.aether.home.core

import com.aether.home.core.media.VolumeMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeMathTest {
    @Test fun normalDeviceKeepsSteps() {
        assertEquals(1, VolumeMath.scaledSteps(1, 15))
        assertEquals(3, VolumeMath.scaledSteps(3, 15))
    }

    @Test fun fineStepsAreScaled() {
        assertEquals(10, VolumeMath.scaledSteps(1, 150))
        assertEquals(2, VolumeMath.scaledSteps(1, 25))
    }

    @Test fun stepTargetStaysInRange() {
        assertEquals(15, VolumeMath.stepTarget(14, 15, 3, up = true))
        assertEquals(0, VolumeMath.stepTarget(1, 15, 2, up = false))
        assertEquals(7, VolumeMath.stepTarget(5, 15, 2, up = true))
    }

    @Test fun smallPercentStaysAudible() {
        assertEquals(1, VolumeMath.percentToIndex(2, 15))
        assertEquals(0, VolumeMath.percentToIndex(0, 15))
        assertEquals(15, VolumeMath.percentToIndex(100, 15))
    }

    @Test fun rampIsMonotonicAndCapped() {
        var last = 0
        for (i in 0..100) {
            val v = VolumeMath.rampIndex(i / 100f, 15, 0.5f)
            assertTrue(v >= last)
            assertTrue(v in 1..8)
            last = v
        }
        assertEquals(1, VolumeMath.rampIndex(0f, 15, 0.5f))
        assertEquals(8, VolumeMath.rampIndex(1f, 15, 0.5f))
        // Mitte der Rampe ist schon hörbar lauter (nicht erst am Ende wie bei doppelt exponentieller Kurve).
        assertTrue(VolumeMath.rampIndex(0.5f, 15, 0.5f) >= 4)
    }

    @Test fun gainRamp() {
        assertEquals(0.016f, VolumeMath.rampGain(0f), 1e-4f)
        assertEquals(1f, VolumeMath.rampGain(1f), 1e-4f)
    }
}
