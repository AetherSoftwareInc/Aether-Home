package com.aether.home.core

import com.aether.home.core.media.MediaVolumeCommand
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import com.aether.home.core.media.NowPlayingQuestion
import com.aether.home.core.tools.DeviceVoiceCommands

class MediaVolumeCommandTest {
    @Test fun `volume requests use one step or the spoken number of steps`() {
        val louder = MediaVolumeCommand.LOUDER
        val quieter = MediaVolumeCommand.QUIETER
        assertEquals(MediaVolumeCommand.Request(louder), MediaVolumeCommand.parseRequest("Lauter", "Computer"))
        assertEquals(MediaVolumeCommand.Request(louder, 2), MediaVolumeCommand.parseRequest("Computer, zwei Stufen lauter", "Computer"))
        assertEquals(MediaVolumeCommand.Request(louder, 3), MediaVolumeCommand.parseRequest("Mach die Musik drei Stufen lauter", "Computer"))
        assertEquals(MediaVolumeCommand.Request(quieter, 4), MediaVolumeCommand.parseRequest("Leiser um 4 Stufen bitte", "Computer"))
        assertNull(MediaVolumeCommand.parseRequest("Spiele Vier Stufen Lauter", "Computer"))
    }

    @Test fun `recognizes device commands with the configured wake word`() {
        fun command(text: String) = DeviceVoiceCommands.normalize(text, "Computer")
        assertEquals(5, DeviceVoiceCommands.brightnessDelta(command("Computer, Helligkeit hoch")))
        assertEquals(-5, DeviceVoiceCommands.brightnessDelta(command("Mach den Bildschirm etwas dunkler")))
        assertTrue(DeviceVoiceCommands.checksForUpdates(command("Computer, such nach Updates")))
        assertTrue(DeviceVoiceCommands.checksForUpdates(command("Prüfe auf neue Updates")))
        assertTrue(DeviceVoiceCommands.takesHatPhoto(command("Mach ein Foto von mir und setz mir einen Hut auf")))
        assertFalse(DeviceVoiceCommands.takesHatPhoto(command("Kannst du einem Foto einen Hut hinzufügen?")))
    }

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
