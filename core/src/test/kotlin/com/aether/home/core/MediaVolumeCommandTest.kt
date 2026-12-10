package com.aether.home.core

import com.aether.home.core.media.MediaVolumeCommand
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import com.aether.home.core.media.NowPlayingQuestion

class MediaVolumeCommandTest {
    @Test fun recognizesShortAndExplicitVolumeCommands() {
        assertEquals(MediaVolumeCommand.LOUDER, MediaVolumeCommand.parse("Lauter!", "Computer"))
        assertEquals(MediaVolumeCommand.QUIETER, MediaVolumeCommand.parse("Computer, leise bitte", "Computer"))
        assertEquals(MediaVolumeCommand.QUIETER, MediaVolumeCommand.parse("Mach die Musik etwas leiser", "Computer"))
        assertEquals(MediaVolumeCommand.LOUDER, MediaVolumeCommand.parse("Dreh die Lautstärke hoch", "Computer"))
    }

    @Test fun recognizesNowPlayingQuestions() {
        assertTrue(NowPlayingQuestion.matches("Computer, wie heißt das Lied?", "Computer"))
        assertTrue(NowPlayingQuestion.matches("Welcher Song läuft gerade?", "Computer"))
        assertTrue(NowPlayingQuestion.matches("Was läuft gerade auf Spotify?", "Computer"))
        assertFalse(NowPlayingQuestion.matches("Was läuft morgen im Fernsehen?", "Computer"))
    }

    @Test fun leavesQuestionsAndSongRequestsAlone() {
        assertNull(MediaVolumeCommand.parse("Warum ist das so leise?", "Computer"))
        assertNull(MediaVolumeCommand.parse("Spiele Leise", "Computer"))
    }
}
