package com.aether.home.core

import com.aether.home.core.media.Lrc
import org.junit.Test
import org.junit.Assert.assertEquals

class LyricsTest {
    @Test fun parsesAndFindsCurrentLine() {
        val lines = Lrc.parse("[ar:x]\n[00:01.50] Eins\n[00:04.2]Zwei\n[01:00.123][01:10.00] Refrain\n[00:10.00]")
        assertEquals(listOf(1500L, 4200L, 10_000L, 60_123L, 70_000L), lines.map { it.timeMs })
        assertEquals("Refrain", lines[3].text)
        assertEquals(-1, Lrc.indexAt(lines, 1000))
        assertEquals(0, Lrc.indexAt(lines, 1500))
        assertEquals(1, Lrc.indexAt(lines, 9_999))
        assertEquals(4, Lrc.indexAt(lines, 999_999))
    }
}
