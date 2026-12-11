package com.aether.home.core

import com.aether.home.core.presence.PresenceTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonPresenceTest {
    private fun absentTracker(): PresenceTracker {
        val t = PresenceTracker(60_000, startPresentAtMs = 0)
        t.requirePerson = true
        assertEquals(PresenceTracker.Event.BECAME_ABSENT, t.onMeasurement(0f, 61_000))
        return t
    }

    @Test fun motionWithoutPersonDoesNotWake() {
        val t = absentTracker()
        t.onMeasurement(0.5f, 62_000)
        assertNull(t.onMeasurement(0.5f, 63_000))
        assertEquals(PresenceTracker.State.ABSENT, t.state)
        assertTrue(t.wantsPersonCheck(80_000, lastCheckMs = 0))
        assertNull(t.onPersonCheck(false, 80_000))
        assertNull(t.onPersonCheck(null, 80_000))
        assertEquals(PresenceTracker.Event.BECAME_PRESENT, t.onPersonCheck(true, 81_000))
    }

    @Test fun stillPersonStaysPresent() {
        val t = PresenceTracker(300_000, startPresentAtMs = 0)
        t.requirePerson = true
        assertFalse(t.wantsPersonCheck(30_000, lastCheckMs = 0))
        assertTrue(t.wantsPersonCheck(150_000, lastCheckMs = 0))
        t.onPersonCheck(true, 150_000)
        assertNull(t.onMeasurement(0f, 400_000))
        assertEquals(PresenceTracker.State.PRESENT, t.state)
    }

    @Test fun withoutPersonModeMotionStillWakes() {
        val t = PresenceTracker(60_000, startPresentAtMs = 0)
        t.onMeasurement(0f, 61_000)
        t.onMeasurement(0.5f, 62_000)
        assertEquals(PresenceTracker.Event.BECAME_PRESENT, t.onMeasurement(0.5f, 63_000))
        assertFalse(t.wantsPersonCheck(100_000, 0))
    }
}
