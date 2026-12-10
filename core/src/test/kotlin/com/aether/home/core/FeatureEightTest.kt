package com.aether.home.core

import com.aether.home.core.cards.CardKind
import com.aether.home.core.cards.Cards
import com.aether.home.core.cloud.AiRoute
import com.aether.home.core.cloud.AiRouter
import com.aether.home.core.cloud.CloudErrors
import com.aether.home.core.cloud.CloudFailure
import com.aether.home.core.cloud.CloudHealth
import com.aether.home.core.cloud.CloudMessage
import com.aether.home.core.cloud.RouteInput
import com.aether.home.core.cloud.RouteReason
import com.aether.home.core.cloud.CloudApi
import com.aether.home.core.cloud.CloudProvider
import com.aether.home.core.connectors.CommandMatcher
import com.aether.home.core.connectors.ManifestParser
import com.aether.home.core.imagegen.ImageFormat
import com.aether.home.core.imagegen.ImageGen
import com.aether.home.core.imagegen.ImageProvider
import com.aether.home.core.messaging.FileKind
import com.aether.home.core.messaging.FileRequest
import com.aether.home.core.messaging.FileRequests
import com.aether.home.core.messaging.FileSource
import com.aether.home.core.vision.CodeHit
import com.aether.home.core.vision.OfflineVision
import com.aether.home.core.vision.VisionMode
import com.aether.home.core.vision.VisionRequests
import com.aether.home.core.vision.VisionSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FeatureEightTest {

    private val store = File(System.getProperty("aether.storeDir") ?: "../store")
    private fun manifest(name: String) = ManifestParser.parseManifest(File(store, "connectors/$name/manifest.json").readText())
    private fun matcherOf(vararg names: String) = CommandMatcher(
        names.map { manifest(it) }.flatMap { m -> m.actions.flatMap { a -> a.utterances.map { CommandMatcher.Entry(m.id, a.id, it) } } },
    )

    private fun input(online: Boolean = true, key: Boolean = true, privacy: Boolean = false, localOnly: Boolean = false, enabled: Boolean = true, blocked: RouteReason? = null, local: Boolean = true) =
        RouteInput(cloudEnabled = enabled, hasKey = key, online = online, privacy = privacy, localOnly = localOnly, cloudBlocked = blocked, localAvailable = local)

    // ── Cloud-First-Routing ──

    @Test fun cloudFirstWhenOnlineWithKey() {
        assertEquals(AiRoute.CLOUD, AiRouter.decide(input()).route)
        assertEquals(AiRoute.CLOUD, AiRouter.decide(input(local = false)).route)
    }

    @Test fun localFallbackRules() {
        assertEquals(AiRoute.LOCAL to RouteReason.OFFLINE, AiRouter.decide(input(online = false)).let { it.route to it.reason })
        assertEquals(RouteReason.PRIVACY, AiRouter.decide(input(privacy = true)).reason)
        assertEquals(RouteReason.LOCAL_ONLY, AiRouter.decide(input(localOnly = true)).reason)
        assertEquals(RouteReason.NO_KEY, AiRouter.decide(input(key = false)).reason)
        assertEquals(AiRoute.LOCAL, AiRouter.decide(input(blocked = RouteReason.COOLDOWN)).route)
        assertEquals(AiRoute.NONE, AiRouter.decide(input(online = false, local = false)).route)
        // Privatsphäre schlägt alles – auch wenn online
        assertEquals(AiRoute.LOCAL, AiRouter.decide(input(privacy = true, online = true)).route)
    }

    @Test fun healthPausesAndRecovers() {
        var now = 1_000_000L
        val h = CloudHealth { now }
        assertNull(h.blocked())
        h.onFailure(CloudFailure.TIMEOUT)
        assertEquals(RouteReason.COOLDOWN, h.blocked())
        now += 11_000
        assertNull(h.blocked())
        h.onFailure(CloudFailure.RATE_LIMIT, retryAfterSec = 60)
        now += 30_000
        assertEquals(RouteReason.COOLDOWN, h.blocked())
        h.onNetworkBack()
        assertNull(h.blocked())
        h.onFailure(CloudFailure.AUTH)
        now += 3_600_000
        assertEquals(RouteReason.AUTH, h.blocked())
        h.reset()
        assertNull(h.blocked())
        h.onSuccess()
        assertEquals(CloudFailure.RATE_LIMIT, CloudErrors.classify(429))
        assertEquals(CloudFailure.AUTH, CloudErrors.classify(401))
        assertEquals(CloudFailure.SERVER, CloudErrors.classify(503))
    }

    @Test fun requestAndStreamFormat() {
        val body = CloudApi.requestBody(
            CloudProvider.GROQ.defaultModel,
            listOf(CloudMessage("system", "Du bist Aether."), CloudMessage("user", "Was ist das?", "data:image/jpeg;base64,AAAA")),
            maxTokens = 300, temperature = 0.5f,
        )
        val o = Json.parseToJsonElement(body).jsonObject
        assertEquals(CloudProvider.GROQ.defaultModel, o["model"]!!.jsonPrimitive.content)
        assertEquals("true", o["stream"]!!.jsonPrimitive.content)
        val msgs = o["messages"]!!.jsonArray
        assertEquals("Du bist Aether.", msgs[0].jsonObject["content"]!!.jsonPrimitive.content)
        val parts = msgs[1].jsonObject["content"]!!.jsonArray
        assertEquals("image_url", parts[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(parts[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content.startsWith("data:image/jpeg;base64,"))

        assertEquals(CloudApi.Chunk.Text("Hallo"), CloudApi.parseSseLine("""data: {"choices":[{"index":0,"delta":{"content":"Hallo"}}]}"""))
        assertEquals(CloudApi.Chunk.Done, CloudApi.parseSseLine("data: [DONE]"))
        assertNull(CloudApi.parseSseLine("""data: {"choices":[{"delta":{"role":"assistant"}}]}"""))
        assertNull(CloudApi.parseSseLine(": keep-alive"))
        assertTrue(CloudApi.parseSseLine("""data: {"error":{"message":"rate limit"}}""") is CloudApi.Chunk.Error)
        assertEquals("Hi", CloudApi.parseCompletion("""{"choices":[{"message":{"role":"assistant","content":"Hi"}}]}"""))
        assertEquals("Invalid API key", CloudApi.errorMessage("""{"error":{"message":"Invalid API key"}}"""))
        assertTrue(CloudApi.looksLikeKey("12345678-1234-1234-1234-123456789012"))
        assertFalse(CloudApi.looksLikeKey("abc"))
    }

    // ── Bildanalyse ──

    @Test fun visionRequestsParse() {
        assertEquals(VisionMode.READ, VisionRequests.parse("Lies das vor").mode)
        assertEquals(VisionMode.EXPLAIN, VisionRequests.parse("Erklär mir das").mode)
        assertEquals(VisionMode.ANALYZE, VisionRequests.parse("Analysiere das Bild").mode)
        assertEquals(VisionSource.LATEST, VisionRequests.parse("Analysiere das Bild").source)
        assertEquals(VisionMode.IDENTIFY, VisionRequests.parse("Schau mal, was ist das?").mode)
        assertEquals(VisionSource.CAMERA, VisionRequests.parse("Was siehst du?").source)
        assertEquals(VisionSource.SCREEN, VisionRequests.parse("Was steht auf dem Bildschirm?").source)
        assertEquals(VisionMode.EXPLAIN, VisionRequests.mode("explain"))
        assertEquals(VisionSource.LATEST, VisionRequests.source("latest"))
        val p = VisionRequests.prompt(VisionRequests.parse("Erklär mir das"), brief = true)
        assertTrue(p.contains("Deutsch") && p.contains("Erkläre"))
    }

    @Test fun offlineVisionComposesGerman() {
        val s = OfflineVision.compose(VisionMode.DESCRIBE, null, listOf("Cup" to 0.9f, "Table" to 0.7f, "Sky" to 0.2f), emptyList())
        assertEquals("Ich erkenne eine Tasse und ein Tisch.", s)
        assertEquals("Da steht: Ausgang. Notausgang", OfflineVision.compose(VisionMode.READ, "Ausgang\nNotausgang\n~", emptyList(), emptyList()))
        assertTrue(OfflineVision.compose(VisionMode.READ, "", emptyList(), emptyList()).startsWith("Ich sehe keinen"))
        val qr = OfflineVision.compose(VisionMode.DESCRIBE, null, emptyList(), listOf(CodeHit("QR_CODE", "https://example.org", "url")))
        assertTrue(qr.contains("https://example.org"))
        assertTrue(OfflineVision.compose(VisionMode.EXPLAIN, null, listOf("Dog" to 0.8f), emptyList()).contains("Internet"))
    }

    @Test fun cameraManifestRoutesNewCommands() {
        val m = matcherOf("camera", "images", "whatsapp", "imagegen")
        assertEquals("describe", m.match("Was siehst du?")?.actionId)
        assertEquals("identify", m.match("Schau mal, was ist das?")?.actionId)
        assertEquals("read", m.match("Lies das vor")?.actionId)
        assertEquals("explain", m.match("Erklär mir das")?.actionId)
        assertEquals("analyze", m.match("Analysiere das Bild")?.actionId)
        assertEquals("screen", m.match("Was steht auf dem Bildschirm?")?.actionId)
        assertEquals("photo", m.match("Mach ein Foto")?.actionId)
        assertEquals(3, manifest("camera").versionCode)
    }

    // ── Bildgenerator ──

    @Test fun imageGenManifestAndMatching() {
        val ig = manifest("imagegen")
        assertEquals("media", ig.category)
        val m = matcherOf("camera", "imagegen", "whatsapp", "music")
        val g = m.match("Erstelle ein Bild von einem Leuchtturm im Sturm")
        assertEquals("aether.imagegen" to "generate", g?.connectorId to g?.actionId)
        assertEquals("einem leuchtturm im sturm", g?.params?.get("prompt")?.lowercase())
        assertEquals("generate", m.match("Male mir eine Katze auf dem Mond")?.actionId)
        assertEquals("again", m.match("Noch eine Variante")?.actionId)
        // Kamera-Foto bleibt Kamera
        assertEquals("aether.camera", m.match("Mach ein Foto")?.connectorId)
        // Weiterleiten des generierten Bilds über WhatsApp
        val s = m.match("Schick das Bild an Anna per WhatsApp")
        assertEquals("send_file", s?.actionId)
        assertEquals(FileRequest(FileKind.IMAGE, FileSource.LATEST), FileRequests.parse("das generierte Bild"))
    }

    @Test fun imageGenUrls() {
        val url = ImageGen.pollinationsUrl("a lighthouse in a storm", ImageFormat.LANDSCAPE, seed = 42)
        assertTrue(url.startsWith("https://image.pollinations.ai/prompt/a%20lighthouse%20in%20a%20storm?"))
        assertTrue(url.contains("width=1280") && url.contains("height=720") && url.contains("nologo=true") && url.contains("seed=42"))
        assertEquals("ä%26ö", ImageGen.encodePath("ä&ö").let { java.net.URLDecoder.decode(it, "UTF-8").replace("&", "%26") })
        assertEquals("https://router.huggingface.co/hf-inference/models/black-forest-labs/FLUX.1-schnell", ImageGen.huggingFaceUrl())
        assertTrue(ImageGen.huggingFaceBody("cat", ImageFormat.SQUARE).contains("\"inputs\":\"cat\""))
        assertEquals(ImageProvider.HUGGINGFACE, ImageGen.provider("huggingface"))
        assertEquals(ImageProvider.POLLINATIONS, ImageGen.provider(""))
        assertEquals("einem Leuchtturm", ImageGen.cleanPrompt("bitte einem Leuchtturm bitte."))
        assertTrue(ImageGen.isImage(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)))
        assertFalse(ImageGen.isImage("{\"error\":\"x\"}".toByteArray()))
        assertTrue(ImageGen.fileName("Ein Hund!", 5).startsWith("gen_5_ein_hund"))
        assertEquals(CardKind.IMAGE, Cards.kindForBuiltin("image.generate"))
        assertEquals(CardKind.VISION, Cards.kindForBuiltin("camera.describe"))
    }
}
