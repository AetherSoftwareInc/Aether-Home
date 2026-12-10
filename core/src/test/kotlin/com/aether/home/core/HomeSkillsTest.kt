package com.aether.home.core

import com.aether.home.core.connectors.CommandMatcher
import com.aether.home.core.connectors.ManifestParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeSkillsTest {
    private val ids = listOf("lyrics", "gallery", "sleep", "briefing")
    private val manifests = ids.map { ManifestParser.parseManifest(File(System.getProperty("aether.storeDir"), "connectors/$it/manifest.json").readText()) }
    private val matcher = CommandMatcher(manifests.flatMap { m -> m.actions.flatMap { a -> a.utterances.map { CommandMatcher.Entry(m.id, a.id, it) } } })

    private fun hit(s: String) = matcher.match(s)?.let { "${it.connectorId}/${it.actionId}" }

    @Test fun phrases() {
        assertEquals("aether.lyrics/show", hit("Zeig den Songtext"))
        assertEquals("aether.lyrics/show", hit("Lyrics"))
        assertEquals("aether.gallery/camera", hit("Öffne die Kamera"))
        assertEquals("aether.gallery/gallery", hit("Zeig mir meine Fotos"))
        assertEquals("aether.sleep/start", hit("Schlaftimer 30 Minuten"))
        assertEquals("aether.sleep/start", hit("Musik aus in einer Stunde"))
        assertTrue(hit("Schlaftimer aus")!!.startsWith("aether.sleep/")) // „aus“ als Dauer beendet ihn ebenfalls
        assertEquals("aether.briefing/now", hit("Briefing bitte"))
        assertNull(hit("Wie wird das Wetter morgen"))
    }

    @Test fun durationSlot() {
        val m = matcher.match("Schlaftimer 45 Minuten")!!
        assertEquals("45 minuten", m.params["duration"]?.lowercase())
    }

    @Test fun needsNewApp() {
        manifests.forEach { assertEquals(131, it.minAppVersionCode) }
    }
}
