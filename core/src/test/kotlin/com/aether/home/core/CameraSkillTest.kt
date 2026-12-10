package com.aether.home.core

import com.aether.home.core.connectors.CommandMatcher
import com.aether.home.core.connectors.ManifestParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class CameraSkillTest {
    private val manifest = ManifestParser.parseManifest(File(System.getProperty("aether.storeDir"), "connectors/camera/manifest.json").readText())
    private val matcher = CommandMatcher(manifest.actions.flatMap { a -> a.utterances.map { CommandMatcher.Entry(manifest.id, a.id, it) } })

    private fun action(s: String) = matcher.match(s)?.actionId

    @Test fun phrases() {
        assertEquals("describe", action("Was siehst du?"))
        assertEquals("identify", action("Schau mal, was ist das?"))
        assertEquals("identify", action("Was ist das?"))
        assertEquals("describe", action("Schau mal"))
        assertEquals("read", action("Was steht da drauf?"))
        assertEquals("read", action("Lies mir das vor"))
        assertEquals("photo", action("Mach ein Foto"))
        assertEquals("photo", action("mach mal ein Selfie"))
        assertNull(action("Was ist das Wetter morgen"))
    }

    @Test fun builtinsDeclared() {
        assertEquals(setOf("camera.describe", "camera.read", "camera.photo"), manifest.actions.map { it.handler.builtin }.toSet())
    }
}

class VisionTextTest {
    private val labels = listOf("background", "tench", "chihuahua", "golden retriever", "mexican hairless", "tabby", "coffee mug", "spaceship thing")

    @Test fun sentences() {
        val v = com.aether.home.core.images.VisionText
        assertEquals("Das ist eine Kaffeetasse.", v.describe(listOf("coffee mug" to 0.8f), labels))
        assertEquals("Ich glaube, das ist ein Hund.", v.describe(listOf("golden retriever" to 0.4f), labels))
        org.junit.Assert.assertTrue(v.describe(listOf("tabby" to 0.2f, "coffee mug" to 0.16f), labels).contains("Katze"))
        org.junit.Assert.assertTrue(v.describe(listOf("spaceship thing" to 0.7f), labels).contains("spaceship thing"))
        org.junit.Assert.assertTrue(v.describe(emptyList(), labels).contains("nichts"))
        assertEquals("Milch 1,5 % Fett. Haltbar bis 12.03.", v.readable("Milch 1,5 %\nFett.\n\nHaltbar bis 12.03."))
    }
}

class CameraQuestionTest {
    private val manifest = ManifestParser.parseManifest(File(System.getProperty("aether.storeDir"), "connectors/camera/manifest.json").readText())
    private val matcher = CommandMatcher(manifest.actions.flatMap { a -> a.utterances.map { CommandMatcher.Entry(manifest.id, a.id, it) } })
    private fun hit(s: String) = matcher.match(s)?.actionId

    @Test fun freeQuestions() {
        listOf(
            "Was halte ich in meiner Hand?", "Was hab ich auf dem Kopf?", "Warum ist das in meiner Hand rot?",
            "Welche Farbe hat mein Pulli?", "Wie viele Finger zeige ich?", "Wie findest du mein Outfit?", "Warum ist mein Gesicht rot?",
        ).forEach { org.junit.Assert.assertTrue(it, hit(it) in setOf("ask", "identify")) }
        org.junit.Assert.assertNull(hit("Warum ist der Himmel blau"))
        org.junit.Assert.assertNull(hit("Wie viele Tage bis Weihnachten"))
    }

    @Test fun promptCarriesQuestion() {
        val p = com.aether.home.core.vision.VisionRequests.prompt(
            com.aether.home.core.vision.VisionRequest(com.aether.home.core.vision.VisionMode.IDENTIFY, com.aether.home.core.vision.VisionSource.CAMERA, "Was halte ich in meiner Hand?"), brief = true,
        )
        org.junit.Assert.assertTrue(p.contains("Was halte ich in meiner Hand?"))
        org.junit.Assert.assertTrue(p.contains("Frontkamera"))
    }
}
