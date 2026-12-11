package com.aether.home.core

import com.aether.home.core.connectors.ActionRisk
import com.aether.home.core.connectors.AppCapabilities
import com.aether.home.core.connectors.CommandMatcher
import com.aether.home.core.connectors.ConnectorCategory
import com.aether.home.core.connectors.ConnectorManifest
import com.aether.home.core.connectors.HandlerTypes
import com.aether.home.core.connectors.ManifestCompatibility
import com.aether.home.core.connectors.ManifestDiff
import com.aether.home.core.connectors.ManifestException
import com.aether.home.core.connectors.ManifestParser
import com.aether.home.core.connectors.StoreSearch
import com.aether.home.core.connectors.Templates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Prüft die ECHTEN Manifeste aus /store – ein kaputtes Manifest lässt den Build scheitern. */
class ConnectorStoreTest {

    private val storeDir = File(System.getProperty("aether.storeDir") ?: "../store")
    private val index by lazy { ManifestParser.parseIndex(File(storeDir, "index.json").readText()) }
    private val manifests: List<ConnectorManifest> by lazy {
        index.connectors.map { ManifestParser.parseManifest(File(storeDir, it.manifest).readText()) }
    }

    @Test fun exactlyTheTenStartConnectorsInTheRightCategories() {
        val byCategory = manifests.groupBy({ it.categoryEnum }, { it.id })
        assertEquals(25, manifests.size)
        assertEquals(setOf("aether.whatsapp", "aether.messenger", "aether.fastdrop2"), byCategory[ConnectorCategory.COMMUNICATION]?.toSet())
        assertEquals(setOf("aether.weather", "aether.email", "aether.calendar", "aether.lists", "aether.transit", "aether.translate", "aether.briefing", "aether.webuntis"), byCategory[ConnectorCategory.ORGANIZATION]?.toSet())
        assertEquals(setOf("aether.music", "aether.images", "aether.camera", "aether.imagegen", "aether.spotify", "aether.lyrics", "aether.gallery", "aether.sleep", "aether.songid"), byCategory[ConnectorCategory.MEDIA]?.toSet())
        assertEquals(setOf("aether.lights", "aether.heating"), byCategory[ConnectorCategory.SMART_HOME]?.toSet())
        assertEquals(setOf("aether.apps", "aether.sysmon", "aether.remote"), byCategory[ConnectorCategory.SYSTEM]?.toSet())
    }

    @Test fun indexMatchesManifests() {
        for (entry in index.connectors) {
            val bytes = File(storeDir, entry.manifest).readBytes()
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            assertEquals("Prüfsumme ${entry.id} – tools/build_store_index.py ausführen!", entry.sha256, sha)
            val m = manifests.first { it.id == entry.id }
            assertEquals(entry.versionCode, m.versionCode)
        }
    }

    @Test fun searchForNachrichtenFindsWhatsappAndMessengerFirst() {
        val docs = manifests.map { StoreSearch.Doc(it.id, it.name, it.categoryEnum, it.tags, it.description, it.actions.map { a -> a.title }) }
        val hits = StoreSearch.search("Nachrichten", docs).map { it.id }
        assertEquals(setOf("aether.whatsapp", "aether.messenger"), hits.take(2).toSet())
        assertEquals(listOf("aether.lights"), StoreSearch.search("lampe", docs).map { it.id })
        assertTrue(StoreSearch.search("fotos", docs).take(2).map { it.id }.containsAll(listOf("aether.images", "aether.gallery")))
        assertEquals("aether.heating", StoreSearch.search("Wärme", docs).first().id)
        assertEquals(2, StoreSearch.search("", docs, ConnectorCategory.SMART_HOME).size)
    }

    @Test fun commandsReachTheRightActions() {
        val matcher = CommandMatcher(
            manifests.flatMap { m -> m.actions.flatMap { a -> a.utterances.map { CommandMatcher.Entry(m.id, a.id, it) } } },
        )
        fun check(input: String, connector: String, action: String, vararg params: Pair<String, String>) {
            val m = matcher.match(input) ?: return fail("Kein Treffer für „$input“")
            assertEquals(input, "$connector/$action", "${m.connectorId}/${m.actionId}")
            params.forEach { (k, v) -> assertEquals(input, v, m.params[k]) }
        }
        check("Schreib Anna per WhatsApp Ich komme später!", "aether.whatsapp", "send_message", "contact" to "Anna", "text" to "Ich komme später")
        check("schicke eine WhatsApp an Papa bin gleich da", "aether.whatsapp", "send_message", "contact" to "Papa", "text" to "bin gleich da")
        check("Mach das Licht im Wohnzimmer an", "aether.lights", "on", "room" to "Wohnzimmer")
        check("Licht aus", "aether.lights", "off")
        check("dimme das Licht auf 40 Prozent", "aether.lights", "dim", "brightness" to "40")
        check("Stell die Heizung auf 21 Grad", "aether.heating", "set_temperature", "temperature" to "21")
        check("Zeig mir Fotos von Katzen", "aether.images", "search", "query" to "Katzen")
        check("Wie ist das Wetter?", "aether.weather", "current")
        check("Wetter in Hamburg", "aether.weather", "place", "place" to "Hamburg")
        check("Wie ist mein Stundenplan morgen?", "aether.webuntis", "timetable")
        check("Stundenplan", "aether.webuntis", "timetable")
        check("Was habe ich morgen in der Schule", "aether.webuntis", "timetable")
        check("Was brauche ich morgen für die Schule?", "aether.webuntis", "materials")
        check("Was muss in meinen Ranzen für morgen", "aether.webuntis", "materials")
        check("Erkenne dieses Lied", "aether.songid", "recognize")
        check("Shazam das", "aether.songid", "recognize")
        check("Verbinde mein Spotify", "aether.spotify", "connect")
        check("nächster Titel", "aether.music", "next")
        check("öffne WhatsApp", "aether.whatsapp", "open")
        check("starte YouTube im Fenster", "aether.apps", "launch_floating", "app" to "YouTube")
        check("starte YouTube", "aether.apps", "launch", "app" to "YouTube")
        check("Erstelle einen Termin Zahnarzt morgen um 15 Uhr", "aether.calendar", "create", "text" to "Zahnarzt morgen um 15 Uhr")
        check("Schreib eine Mail an Lisa Treffen verschoben", "aether.email", "compose", "to" to "Lisa", "text" to "Treffen verschoben")
        check("Zurück zum Dashboard", "aether.apps", "return_home")
        check("gute Nacht", "aether.apps", "sleep")
        assertNull(matcher.match("Erzähl mir einen Witz"))
    }

    @Test fun templatesRenderSafely() {
        val values = mapOf("text" to "Hallo & \"du\"", "contact" to "0170 1234567", "setting.country_code" to "49",
            "setting.rooms" to "wohnzimmer=light.wz, küche=light.kueche", "room" to "Küche")
        assertEquals("https://wa.me/491701234567?text=Hallo+%26+%22du%22", Templates.render("https://wa.me/{contact|intl}?text={text|url}", values).text)
        assertEquals("{\"m\":\"Hallo & \\\"du\\\"\"}", Templates.render("{\"m\":\"{text|json}\"}", values).text)
        assertEquals("light.kueche", Templates.render("{room|entity}", values).text)
        assertEquals(listOf("missing"), Templates.render("a{missing}b{opt?}", values).missing)
        assertEquals("an", Templates.render("{s|onoff}", mapOf("s" to "on")).text)
        assertEquals("50", Templates.render("{b|number}", mapOf("b" to "fünfzig")).text)
    }

    @Test fun manifestUpdateDetectsNewActionsAndUnsupportedHandlers() {
        val weather = manifests.first { it.id == "aether.weather" }
        val newAction = weather.actions.first().copy(id = "rain_radar", title = "Regenradar",
            handler = weather.actions.first().handler.copy(builtin = "weather.radar"))
        val updated = weather.copy(versionCode = 2, version = "1.1.0", actions = weather.actions + newAction)
        val diff = ManifestDiff.between(weather, updated)
        assertEquals(listOf("rain_radar"), diff.addedActions.map { it.id })
        assertTrue(diff.summary().contains("Regenradar"))

        val caps = AppCapabilities(10, setOf(HandlerTypes.BUILTIN, HandlerTypes.INTENT, HandlerTypes.HTTP), setOf("weather.current", "weather.forecast", "weather.place"))
        assertNotNull(ManifestCompatibility.unsupportedReason(updated, newAction, caps))
        assertEquals(3, ManifestCompatibility.supportedActions(updated, caps).size)
        // Re-Serialisieren und erneut einlesen (wie beim Speichern nach dem Update)
        val roundTrip = ManifestParser.parseManifest(ManifestParser.encodeManifest(updated))
        assertEquals(updated, roundTrip)
    }

    @Test fun rejectsBrokenOrDangerousManifests() {
        val good = File(storeDir, "connectors/lights/manifest.json").readText()
        try {
            ManifestParser.parseManifest(good.replace("{setting.base_url}/api/services/light/turn_on", "http://evil.example/x"))
            fail("http-URL ohne Einstellung muss abgelehnt werden")
        } catch (e: ManifestException) { /* erwartet */ }
        try {
            ManifestParser.parseManifest("""{"id":"x","name":"x","version":"1","versionCode":1,"category":"system","actions":[]}""")
            fail("ungültige ID/keine Aktionen")
        } catch (e: ManifestException) { /* erwartet */ }
        // Unbekannte Felder aus neueren Manifesten werden ignoriert:
        ManifestParser.parseManifest(good.replaceFirst("{", "{\"futureField\": {\"a\": 1},"))
    }

    @Test fun highRiskActionsAreCommunicatingOrServerCommands() {
        val high = manifests.flatMap { m -> m.actions.filter { it.risk == ActionRisk.HIGH }.map { m.id } }.toSet()
        assertEquals(setOf("aether.whatsapp", "aether.messenger", "aether.email", "aether.remote"), high)
    }
}
