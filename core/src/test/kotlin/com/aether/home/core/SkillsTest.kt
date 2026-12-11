package com.aether.home.core

import com.aether.home.core.media.SongId
import com.aether.home.core.school.WebUntis
import com.aether.home.core.tools.DeviceVoiceCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class SkillsTest {
    private fun cmd(s: String) = DeviceVoiceCommands.normalize(s, "Computer")

    @Test fun spotifyConnectPhrases() {
        for (s in listOf("Verbinde mein Spotify", "Computer, verbinde mein Spotify", "Spotify verbinden", "verbinde dich mit meinem Spotify", "Melde dich bei Spotify an")) {
            assertTrue(s, DeviceVoiceCommands.connectsSpotify(cmd(s.replace(",", ""))))
        }
        assertFalse(DeviceVoiceCommands.connectsSpotify(cmd("Spiel Queen auf Spotify")))
        assertTrue(DeviceVoiceCommands.disconnectsSpotify(cmd("Spotify trennen")))
    }

    @Test fun webUntisTarget() {
        val t = WebUntis.target("https://nessa.webuntis.com/WebUntis/?school=gym-muster#/basic", "")!!
        assertEquals("nessa.webuntis.com", t.host)
        assertEquals("gym-muster", t.school)
        assertEquals("https://nessa.webuntis.com/WebUntis/jsonrpc.do?school=gym-muster", t.url)
        assertEquals("Gym Test", WebUntis.target("herakles.webuntis.com", "Gym Test")!!.school)
        assertNull(WebUntis.target("", "x"))
        assertNull(WebUntis.target("nessa.webuntis.com", ""))
    }

    @Test fun webUntisLoginAndErrors() {
        val l = WebUntis.parseLogin("""{"jsonrpc":"2.0","id":"aether","result":{"sessionId":"ABC","personType":5,"personId":42,"klasseId":7}}""")
        assertEquals("ABC", l.sessionId)
        assertEquals(5 to 42, WebUntis.element(l))
        assertEquals(1 to 7, WebUntis.element(l.copy(personId = 0, personType = 12)))
        val e = runCatching { WebUntis.parseLogin("""{"jsonrpc":"2.0","id":"aether","error":{"code":-8504,"message":"bad credentials"}}""") }.exceptionOrNull()
        assertTrue(e?.message.orEmpty().contains("Passwort"))
        assertTrue(WebUntis.authenticate("lisa", "geheim").contains("\"method\":\"authenticate\""))
    }

    private val subjects = WebUntis.parseSubjects("""{"result":[{"id":1,"name":"M","longName":"Mathematik"},{"id":2,"name":"D","longName":"Deutsch"},{"id":3,"name":"SP","longName":"Sport"}]}""")
    private val lessons = WebUntis.parseLessons(
        """{"result":[
          {"id":1,"date":20261214,"startTime":800,"endTime":845,"su":[{"id":1}]},
          {"id":2,"date":20261214,"startTime":845,"endTime":930,"su":[{"id":1}]},
          {"id":3,"date":20261214,"startTime":950,"endTime":1035,"su":[{"id":2}]},
          {"id":4,"date":20261214,"startTime":1040,"endTime":1125,"su":[{"id":3}],"code":"cancelled"}
        ]}""",
        subjects,
    )

    @Test fun describeDay() {
        val today = LocalDate.of(2026, 12, 13)
        val text = WebUntis.describeDay(lessons, LocalDate.of(2026, 12, 14), today)
        assertEquals("Morgen beginnt die Schule um 8:00 mit Mathematik. Danach: Deutsch. Schluss ist um 10:35. Fällt aus: Sport.", text)
        assertTrue(WebUntis.describeDay(lessons, LocalDate.of(2026, 12, 19), today).contains("Wochenende"))
    }

    @Test fun materials() {
        val map = WebUntis.parseMaterials("Mathe: Taschenrechner, Geodreieck\nDeutsch: Lesebuch\nSport: Sportsachen")
        val text = WebUntis.describeMaterials(lessons, LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 13), map)
        assertEquals("Morgen brauchst du: Taschenrechner, Geodreieck, Lesebuch.", text)
        assertTrue(WebUntis.asksForMaterials("Was brauche ich morgen für die Schule?"))
        assertFalse(WebUntis.asksForMaterials("Wie ist mein Stundenplan morgen?"))
    }

    @Test fun dayFor() {
        val afternoon = LocalDateTime.of(2026, 12, 11, 16, 0)
        assertEquals(LocalDate.of(2026, 12, 12), WebUntis.dayFor("Wie ist mein Stundenplan morgen", afternoon))
        assertEquals(LocalDate.of(2026, 12, 12), WebUntis.dayFor("Wie ist mein Stundenplan", afternoon))
        assertEquals(LocalDate.of(2026, 12, 11), WebUntis.dayFor("Stundenplan heute", afternoon))
    }

    @Test fun songId() {
        assertEquals(
            SongId.Outcome.Found("Blinding Lights", "The Weeknd", "After Hours"),
            SongId.parse("""{"status":"success","result":{"artist":"The Weeknd","title":"Blinding Lights","album":"After Hours"}}"""),
        )
        assertEquals(SongId.Outcome.NoMatch, SongId.parse("""{"status":"success","result":null}"""))
        assertTrue((SongId.parse("""{"status":"error","error":{"error_code":901,"error_message":"x"}}""") as SongId.Outcome.Error).message.contains("Schlüssel"))
        assertTrue(SongId.describe(SongId.Outcome.Found("Blinding Lights", "The Weeknd")).startsWith("Das ist „Blinding Lights“ von The Weeknd."))
        assertEquals("spiele Blinding Lights The Weeknd auf spotify", SongId.spotifyCommand(SongId.Outcome.Found("Blinding Lights", "The Weeknd")))
        val f = { t: String -> DeviceVoiceCommands.normalize(t, "Computer") }
        assertTrue(DeviceVoiceCommands.playsRecognizedSong(f("Spiel das auf Spotify")))
        assertTrue(DeviceVoiceCommands.playsRecognizedSong(f("Spiel das Lied ab")))
        assertFalse(DeviceVoiceCommands.playsRecognizedSong(f("Spiel das Radio")))
    }
}
