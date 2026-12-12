package com.aether.home.core

import com.aether.home.core.connectors.CommandMatcher
import com.aether.home.core.connectors.ManifestParser
import com.aether.home.core.tools.Focus
import com.aether.home.core.tools.FocusCommand
import com.aether.home.core.tools.GuestMode
import com.aether.home.core.tools.MemoryCommand
import com.aether.home.core.tools.MiniMemory
import com.aether.home.core.tools.Remote
import com.aether.home.core.tools.Spotify
import com.aether.home.core.tools.Translate
import com.aether.home.core.tools.WifiQr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FeatureNineTest {

    private val BS = "\\"

    private val store = File(System.getProperty("aether.storeDir") ?: "../store")
    private fun manifest(name: String) = ManifestParser.parseManifest(File(store, "connectors/$name/manifest.json").readText())
    private val all = File(store, "connectors").listFiles()!!.filter { File(it, "manifest.json").exists() }.map { manifest(it.name) }
    private val matcher = CommandMatcher(all.flatMap { m -> m.actions.flatMap { a -> a.utterances.map { CommandMatcher.Entry(m.id, a.id, it) } } })
    private fun hit(s: String) = matcher.match(s)?.let { it.connectorId + "/" + it.actionId }

    @Test fun birthdayMemoryIsScopedToPersonalRequests() {
        val record = MemoryCommand.Remember("mein Geburtstag", "7. Dezember")
        assertEquals(record, MiniMemory.parse("Ich hab am 7. Dezember Geburtstag."))
        assertEquals(MemoryCommand.Remember("mein Geburtstag", "7 dec"), MiniMemory.parse("Ich habe am 7 dec Geburtstag"))
        assertEquals(MemoryCommand.Recall("mein Geburtstag", false), MiniMemory.parse("Wann habe ich Geburtstag?"))
        assertNull(MiniMemory.parse("Meine Schwester hat am 7. Dezember Geburtstag"))
        val facts = MiniMemory.upsert(emptyList(), record.label, record.value, 1)!!.first
        assertEquals("", MiniMemory.context(facts, "Erzähl mir einen Witz."))
        assertEquals("", MiniMemory.context(facts, "Was ist ein Geburtstag?"))
        assertEquals("", MiniMemory.context(facts, "Was soll ich meiner Schwester zum Geburtstag schenken?"))
        assertEquals("mein Geburtstag: 7. Dezember", MiniMemory.context(facts, "Wie viele Tage bis zu meinem Geburtstag?"))
        assertNull(MiniMemory.find(facts, "Geburtstag meiner Schwester"))
        val corrected = MiniMemory.upsert(facts, "mein Geburtstag", "8. Dezember", 2)!!.first
        assertEquals(1, corrected.size)
        assertEquals("8. Dezember", MiniMemory.find(corrected, "mein Geburtstag")?.value)
    }

    @Test fun miniMemoryParsing() {
        assertEquals(MemoryCommand.Remember("das WLAN von Oma", "Fritzbox 7590"), MiniMemory.parse("Merk dir das WLAN von Oma: Fritzbox 7590"))
        assertEquals(MemoryCommand.Remember("mein Parkplatz", "Ebene 3, Platz 41"), MiniMemory.parse("Merk dir mein Parkplatz ist Ebene 3, Platz 41"))
        assertEquals(MemoryCommand.Remember("", "der Schlüssel unter der Matte liegt"), MiniMemory.parse("Merk dir, dass der Schlüssel unter der Matte liegt"))
        assertEquals(MemoryCommand.Recall("mein Parkplatz", true), MiniMemory.parse("Wo ist mein Parkplatz?"))
        assertEquals(MemoryCommand.Forget("mein Parkplatz"), MiniMemory.parse("Vergiss mein Parkplatz"))
        assertNull(MiniMemory.parse("Lösche den Timer"))
        assertEquals(MemoryCommand.ListAll, MiniMemory.parse("Was hast du dir gemerkt?"))
    }

    @Test fun miniMemoryStoreAndFind() {
        var facts = MiniMemory.upsert(emptyList(), "mein Parkplatz", "Ebene 3, Platz 41", 1)!!.first
        facts = MiniMemory.upsert(facts, "", "der Schlüssel unter der Matte liegt", 2)!!.first
        assertEquals("Ebene 3, Platz 41", MiniMemory.find(facts, "Parkplatz")?.value)
        assertEquals("der Schlüssel unter der Matte liegt", MiniMemory.find(facts, "der Schlüssel")?.value)
        assertNull(MiniMemory.find(facts, "das Wetter"))
        // Geheimnisse werden abgelehnt
        assertNull(MiniMemory.upsert(facts, "mein WLAN-Passwort", "geheim123", 3))
        assertNull(MiniMemory.upsert(facts, "Karte", "4111 1111 1111 1111", 3))
        // Überschreiben statt doppelt
        facts = MiniMemory.upsert(facts, "Mein Parkplatz", "Ebene 1", 4)!!.first
        assertEquals(2, facts.size)
        assertEquals("Mein Parkplatz: Ebene 1.", MiniMemory.answer(MiniMemory.find(facts, "parkplatz")!!))
    }

    @Test fun focusAndGuest() {
        assertEquals(FocusCommand.Start(25), Focus.parse("Starte 25 Minuten Fokus-Modus"))
        assertEquals(FocusCommand.Start(45), Focus.parse("45 Minuten Lernmodus"))
        assertEquals(FocusCommand.Start(25), Focus.parse("Fokusmodus an"))
        assertEquals(FocusCommand.Start(30), Focus.parse("Fokus für 30 Minuten"))
        assertEquals(FocusCommand.Stop, Focus.parse("Fokus beenden"))
        assertNull(Focus.parse("Starte einen Timer für 25 Minuten"))
        assertEquals("24:59", Focus.clock(1_499_000))
        assertEquals(true, GuestMode.parse("Gastmodus an"))
        assertEquals(false, GuestMode.parse("Gastmodus aus"))
        assertEquals(false, GuestMode.parse("Entsperre mein Profil"))
        assertNull(GuestMode.parse("Gast WLAN"))
    }

    @Test fun wifiRemoteSpotifyTranslate() {
        assertEquals("WIFI:T:WPA;S:Gäste" + BS + ";Netz;P:a" + BS + ":b" + BS + BS + "c;;", WifiQr.payload("Gäste;Netz", "a:b" + BS + "c"))
        assertEquals("WIFI:T:nopass;S:Cafe;H:true;;", WifiQr.payload("Cafe", "", hidden = true))
        assertTrue(WifiQr.isShowCommand("Zeig das Gäste-WLAN"))
        assertTrue(WifiQr.isShowCommand("Gäste WLAN Passwort"))
        assertFalse(WifiQr.isShowCommand("WLAN aus"))

        val mac = Remote.parseMac("AA:BB:cc-dd:ee:FF")!!
        assertEquals(0xAA.toByte(), mac[0])
        val pkt = Remote.magicPacket(mac)
        assertEquals(102, pkt.size)
        assertEquals(0xFF.toByte(), pkt[5]); assertEquals(0xAA.toByte(), pkt[6]); assertEquals(0xFF.toByte(), pkt[101])
        assertNull(Remote.parseMac("xyz"))
        val e = Remote.entries("NAS neustarten=sudo reboot; Backup=/home/pi/backup.sh")
        assertEquals("sudo reboot", Remote.pick(e, "nas neu starten")?.value ?: Remote.pick(e, "NAS neustarten")?.value)
        assertEquals("/home/pi/backup.sh", Remote.pick(e, "backup")?.value)
        assertTrue(Remote.isHomeHost("192.168.178.20")); assertTrue(Remote.isHomeHost("nas.local"))
        assertFalse(Remote.isHomeHost("8.8.8.8")); assertFalse(Remote.isHomeHost("example.com"))

        assertEquals("37i9dQZF1DXcBWIGoYBM5M", Spotify.playlistId("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc"))
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", Spotify.playlistId("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(Spotify.playlistId("hallo"))

        assertEquals("pl", Translate.language("Polnische")?.code)
        assertEquals("fr", Translate.language("Französisch")?.code)
        assertEquals("en", Translate.language("dem Englischen")?.code)
        assertNull(Translate.language("Klingonisch"))
    }

    @Test fun newConnectorsMatchWithoutClashes() {
        assertEquals("aether.translate/translate", hit("Was heißt Guten Morgen auf Polnisch?"))
        assertEquals("aether.translate/translate", hit("Übersetze Danke schön ins Englische"))
        assertEquals("aether.remote/wake", hit("Schalte den PC an"))
        assertEquals("aether.spotify/playlist", hit("Spiel meine Playlist auf Spotify"))
        assertEquals("aether.spotify/stream", hit("Spiel mein eigenes Radio"))
        assertEquals("aether.spotify/resume", hit("Spotify"))
        assertEquals("aether.spotify/resume", hit("Spotify starten"))
        assertEquals("aether.spotify/play_playlist", hit("Spiele die Playlist Chill Vibes"))
        assertEquals("aether.spotify/play", hit("Spiele Queen auf Spotify"))
        assertEquals("aether.music/play_search", hit("Spiele Bohemian Rhapsody"))
        assertEquals("aether.music/play_search", hit("Spiele das Lied Nie mehr"))
        assertEquals("aether.remote/ssh", hit("Führe Backup auf dem Server aus"))
        // bestehende Befehle bleiben, wo sie waren
        val lights = hit("Schalte das Licht an")
        assertTrue(lights, lights!!.startsWith("aether.lights"))
        assertEquals("aether.camera/describe", hit("Was siehst du?"))
        val m = matcher.match("Was heißt Guten Morgen auf Polnisch?")
        assertNotNull(m)
        assertEquals("guten morgen", m!!.params["text"]?.lowercase())
    }
}
