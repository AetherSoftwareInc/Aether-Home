package com.aether.home.core

import com.aether.home.core.media.RadioBrowser
import com.aether.home.core.media.RadioCommand
import com.aether.home.core.media.RadioParser
import com.aether.home.core.media.RadioStation
import com.aether.home.core.media.StationMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadioTest {

    @Test fun commands() {
        assertEquals(RadioCommand.Play("1LIVE"), RadioParser.parse("Spiel 1Live"))
        assertEquals(RadioCommand.Play("1LIVE"), RadioParser.parse("Spiel Eins Live"))
        assertEquals(RadioCommand.Play("SWR3"), RadioParser.parse("Mach SWR 3 an"))
        assertEquals(RadioCommand.Play("Radio Paradiso"), RadioParser.parse("Spiel Radio Paradiso"))
        assertEquals(RadioCommand.Play("Jazz"), RadioParser.parse("Spiel einen Jazz Sender"))
        assertEquals(RadioCommand.Play(null), RadioParser.parse("Radio an"))
        assertEquals(RadioCommand.Stop, RadioParser.parse("Radio aus"))
        assertEquals(RadioCommand.WhatsPlaying, RadioParser.parse("Was läuft gerade?"))
        assertEquals(RadioCommand.Favorite, RadioParser.parse("Merk dir diesen Sender als Favorit"))
        assertNull(RadioParser.parse("Spiel Bohemian Rhapsody"))
        assertNull(RadioParser.parse("Wie wird das Wetter?"))
    }

    @Test fun matching() {
        val list = listOf(
            RadioStation("a", "1LIVE diggi", "http://a", country = "DE", clicks = 500),
            RadioStation("b", "1LIVE", "http://b", country = "DE", clicks = 300),
            RadioStation("c", "Live Radio 1", "http://c", country = "US", clicks = 9000),
            RadioStation("d", "1LIVE", "", country = "DE", clicks = 9999), // ohne Stream
        )
        assertEquals("b", StationMatcher.best("1LIVE", list)?.id)
        assertNull(StationMatcher.best("x", emptyList()))
    }

    @Test fun parsing() {
        val raw = """[{"stationuuid":"u1","name":"SWR3","url_resolved":"https://x/swr3.mp3","favicon":"","countrycode":"DE","codec":"MP3","bitrate":128,"clickcount":42,"lastcheckok":1,"extra":true},
            {"stationuuid":"u2","name":"Tot","url_resolved":"https://x","lastcheckok":0}]"""
        val s = RadioBrowser.parse(raw)
        assertEquals(1, s.size)
        assertEquals("SWR3", s[0].name)
        assertEquals(RadioBrowser.parse("kaputt"), emptyList<RadioStation>())
    }
}
