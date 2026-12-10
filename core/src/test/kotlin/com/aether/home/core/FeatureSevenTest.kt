package com.aether.home.core

import com.aether.home.core.cards.AnswerCard
import com.aether.home.core.cards.CardKind
import com.aether.home.core.connectors.AppCapabilities
import com.aether.home.core.connectors.CommandMatcher
import com.aether.home.core.connectors.HandlerTypes
import com.aether.home.core.connectors.ManifestCompatibility
import com.aether.home.core.connectors.ManifestParser
import com.aether.home.core.messaging.FileKind
import com.aether.home.core.messaging.FileRequests
import com.aether.home.core.messaging.FileSource
import com.aether.home.core.monitor.HostTargets
import com.aether.home.core.proactive.BatteryAction
import com.aether.home.core.proactive.BatteryGuard
import com.aether.home.core.proactive.BatteryGuardConfig
import com.aether.home.core.proactive.BriefingInput
import com.aether.home.core.proactive.BriefingWindow
import com.aether.home.core.proactive.MorningBriefing
import com.aether.home.core.routines.RoutineBook
import com.aether.home.core.routines.RoutineStep
import com.aether.home.core.routines.Routines
import com.aether.home.core.routines.SystemCommands
import com.aether.home.core.routines.SystemStep
import com.aether.home.core.sync.DropKind
import com.aether.home.core.sync.DropLogic
import com.aether.home.core.sync.LinkCommand
import com.aether.home.core.sync.LinkParser
import com.aether.home.core.sync.LinkProtocol
import com.aether.home.core.transit.Transit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class FeatureSevenTest {

    private fun matcherOf(ms: List<com.aether.home.core.connectors.ConnectorManifest>) =
        CommandMatcher(ms.flatMap { m -> m.actions.flatMap { a -> a.utterances.map { CommandMatcher.Entry(m.id, a.id, it) } } })

    // ── Routinen ──

    @Test fun routinesMatchOnlyWholePhrases() {
        val r = Routines.defaults()
        assertEquals("good_night", Routines.match("Gute Nacht", r)?.id)
        assertEquals("good_night", Routines.match("Aether, gute Nacht!", r)?.id)
        assertEquals("leaving", Routines.match("Ich gehe los", r)?.id)
        assertEquals("good_morning", Routines.match("Guten Morgen", r)?.id)
        assertNull(Routines.match("Gute Nacht Geschichte vorlesen", r))
        assertNull(Routines.match("Licht aus", r))
        val disabled = r.map { if (it.id == "good_night") it.copy(enabled = false) else it }
        assertNull(Routines.match("gute nacht", disabled))
    }

    @Test fun routineStepsParseAndPersist() {
        val steps = Routines.parseSteps("Licht aus\n- Heizung auf 17 Grad\n#lock\nSystem: Nicht stören an\n\n")
        assertEquals(4, steps.size)
        assertEquals(RoutineStep.command("Licht aus"), steps[0])
        assertEquals(RoutineStep.system(SystemStep.LOCK), steps[2])
        assertEquals(RoutineStep.system(SystemStep.DND_ON), steps[3])
        val book = RoutineBook(routines = listOf(Routines.defaults()[0].copy(name = "Schlafen")))
        val back = RoutineBook.decode(book.encode())
        assertEquals("Schlafen", back.routines.first { it.id == "good_night" }.name)
        assertEquals(Routines.defaults().size, back.routines.size) // fehlende Vorlagen ergänzt
        assertEquals(Routines.defaults().size, RoutineBook.decode("kaputt{").routines.size)
    }

    @Test fun systemCommands() {
        assertEquals(SystemStep.PRIVACY_ON, SystemCommands.parse("Privatsphäre an"))
        assertEquals(SystemStep.PRIVACY_ON, SystemCommands.parse("Privatsphäre Modus einschalten"))
        assertEquals(SystemStep.PRIVACY_OFF, SystemCommands.parse("Privatsphäre aus"))
        assertEquals(SystemStep.LOCK, SystemCommands.parse("Bildschirm sperren"))
        assertEquals(SystemStep.LOCK, SystemCommands.parse("sperr das Handy"))
        assertEquals(SystemStep.DND_ON, SystemCommands.parse("Nicht stören an"))
        assertEquals(SystemStep.DND_OFF, SystemCommands.parse("nicht stören ausschalten"))
        assertNull(SystemCommands.parse("Licht aus"))
        assertNull(SystemCommands.parse("Was ist Privatsphäre?"))
    }

    // ── Briefing & Akku ──

    @Test fun briefingWindowAndText() {
        val w = BriefingWindow.parse("6-10")
        assertTrue(w.contains(LocalTime.of(7, 30)))
        assertFalse(w.contains(LocalTime.of(10, 0)))
        assertEquals(LocalTime.of(6, 30), BriefingWindow.parse("06:30 - 09:00").start)
        assertEquals(BriefingWindow(), BriefingWindow.parse("quatsch"))
        val today = LocalDate.of(2026, 12, 10)
        assertTrue(MorningBriefing.shouldGreet(LocalTime.of(7, 0), today, today.minusDays(1), w))
        assertFalse(MorningBriefing.shouldGreet(LocalTime.of(7, 0), today, today, w))
        assertFalse(MorningBriefing.shouldGreet(LocalTime.of(12, 0), today, null, w))
        val text = MorningBriefing.compose(LocalTime.of(7, 0), BriefingInput(name = "Elli", weather = "Sonnig, 3 Grad", events = listOf("09:00 Zahnarzt"), shoppingCount = 2))
        assertTrue(text, text.startsWith("Guten Morgen, Elli!"))
        assertTrue(text.contains("Sonnig, 3 Grad."))
        assertTrue(text.contains("Zahnarzt"))
        assertTrue(text.contains("2 Einträge"))
    }

    @Test fun batteryGuardHysteresis() {
        val plug = BatteryGuard(BatteryGuardConfig(enabled = true, upper = 80, lower = 30, usePlug = true))
        assertEquals(BatteryAction.NONE, plug.onLevel(70, charging = true))
        assertEquals(BatteryAction.PLUG_OFF, plug.onLevel(80, charging = true))
        assertEquals(BatteryAction.NONE, plug.onLevel(81, charging = true)) // nicht doppelt
        assertEquals(BatteryAction.NONE, plug.onLevel(50, charging = false))
        assertEquals(BatteryAction.PLUG_ON, plug.onLevel(30, charging = false))
        assertEquals(BatteryAction.NONE, plug.onLevel(29, charging = false))
        assertEquals(BatteryAction.PLUG_OFF, plug.onLevel(80, charging = true))
        val warn = BatteryGuard(BatteryGuardConfig(enabled = true, upper = 85))
        assertEquals(BatteryAction.WARN_HIGH, warn.onLevel(85, true))
        assertEquals(BatteryAction.NONE, warn.onLevel(86, true))
        warn.onLevel(70, false)
        assertEquals(BatteryAction.WARN_HIGH, warn.onLevel(85, true))
        assertEquals(BatteryAction.NONE, BatteryGuard().onLevel(99, true)) // aus
    }

    // ── Quick-Drop / Intercom ──

    @Test fun linkSignatureAndAddresses() {
        val now = 1_800_000_000_000L
        val sha = LinkProtocol.sha256Hex("hallo".toByteArray())
        val sig = LinkProtocol.sign("ab12-cd34", now, "/v1/drop", sha)
        assertTrue(LinkProtocol.verify("AB12CD34", now.toString(), sig, "/v1/drop", sha, now + 5_000))
        assertFalse(LinkProtocol.verify("AB12CD35", now.toString(), sig, "/v1/drop", sha, now))
        assertFalse(LinkProtocol.verify("AB12CD34", now.toString(), sig, "/v1/file", sha, now))
        assertFalse(LinkProtocol.verify("AB12CD34", now.toString(), sig, "/v1/drop", sha, now + 10 * 60_000))
        assertFalse(LinkProtocol.verify("123", now.toString(), sig, "/v1/drop", sha, now))
        assertTrue(LinkProtocol.isPrivateAddress("192.168.178.20"))
        assertTrue(LinkProtocol.isPrivateAddress("/10.0.0.5"))
        assertTrue(LinkProtocol.isPrivateAddress("172.20.1.1"))
        assertTrue(LinkProtocol.isPrivateAddress("fe80::1%wlan0"))
        assertFalse(LinkProtocol.isPrivateAddress("8.8.8.8"))
        assertFalse(LinkProtocol.isPrivateAddress("172.32.0.1"))
        assertEquals("passwd", LinkProtocol.safeFileName("../../etc/passwd"))
        assertEquals("Präsentation Q4.pptx", LinkProtocol.safeFileName("C:\\Users\\x\\Präsentation Q4.pptx"))
        assertEquals("datei", LinkProtocol.safeFileName("..."))
    }

    @Test fun linkVoiceCommandsAndInbox() {
        assertEquals(LinkCommand.Announce("Essen ist fertig"), LinkParser.parse("Durchsage: Essen ist fertig"))
        assertEquals(LinkCommand.Announce("kommt runter"), LinkParser.parse("Aether, mach eine Durchsage kommt runter"))
        assertEquals(LinkCommand.SendClipboard, LinkParser.parse("Schick die Zwischenablage ans Dashboard"))
        assertEquals(LinkCommand.ShowInbox, LinkParser.parse("Zeig Quick Drop"))
        assertNull(LinkParser.parse("Wie wird das Wetter"))
        assertEquals(DropKind.LINK, DropLogic.kindOf("https://example.org/a?b=1"))
        assertEquals(DropKind.TEXT, DropLogic.kindOf("Milch kaufen https://x"))
        val items = (1..35).map { com.aether.home.core.sync.DropItem("$it", DropKind.TEXT, "x", receivedAt = it.toLong()) }
        val (keep, drop) = DropLogic.trim(items)
        assertEquals(30, keep.size)
        assertEquals("35", keep.first().id)
        assertEquals(5, drop.size)
    }

    // ── Dateien senden ──

    @Test fun fileRequestsUnderstandKindAndSource() {
        assertEquals(FileKind.PRESENTATION, FileRequests.parse("die Präsentation").kind)
        assertEquals(FileKind.PRESENTATION, FileRequests.parse("die PPTX").kind)
        assertEquals(FileKind.PDF, FileRequests.parse("das PDF").kind)
        assertEquals(FileKind.IMAGE, FileRequests.parse("das Bild").kind)
        assertEquals(FileSource.LATEST, FileRequests.parse("das Bild").source)
        assertEquals(FileSource.LATEST, FileRequests.parse("das letzte Foto").source)
        assertEquals(FileSource.PICK, FileRequests.parse("ein Bild").source)
        assertEquals(FileSource.CAMERA, FileRequests.parse("jetzt ein foto aufnehmen").source)
        assertEquals(FileKind.DOCUMENT, FileRequests.parse("das Dokument").kind)
        assertEquals(FileKind.ANY, FileRequests.parse("die Datei").kind)
        assertEquals("application/vnd.openxmlformats-officedocument.presentationml.presentation", FileRequests.mimeForName("Q4.PPTX"))
        assertTrue(FileRequests.matches(FileKind.IMAGE, "image/jpeg"))
        assertFalse(FileRequests.matches(FileKind.IMAGE, "application/pdf"))
        assertTrue(FileRequests.matches(FileKind.PRESENTATION, "application/pdf"))
        assertEquals("491701234567@s.whatsapp.net", FileRequests.whatsappJid("+49 170 1234567"))
    }

    @Test fun messengerManifestsSendFiles() {
        val store = File(System.getProperty("aether.storeDir") ?: "../store")
        fun manifest(name: String) = ManifestParser.parseManifest(File(store, "connectors/$name/manifest.json").readText())
        val caps = AppCapabilities(1000, setOf(HandlerTypes.INTENT, HandlerTypes.HTTP, HandlerTypes.BUILTIN), setOf("share.file", "apps.launch"))
        val wa = manifest("whatsapp")
        assertEquals(2, wa.versionCode)
        assertTrue(ManifestCompatibility.supportedActions(wa, caps).any { it.id == "send_file" })
        val matcher = matcherOf(listOf(wa, manifest("messenger")))
        val m = matcher.match("Schick das Bild an Anna per WhatsApp")
        assertNotNull(m)
        assertEquals("send_file", m!!.actionId)
        assertEquals("anna", m.params["contact"]?.lowercase())
        assertTrue(m.params["file"]!!.lowercase().contains("bild"))
        val p = matcher.match("Schick die Präsentation per Messenger")
        assertEquals("aether.messenger" to "share_file", p?.connectorId to p?.actionId)
        // Text-Nachrichten unverändert
        assertEquals("send_message", matcher.match("Schreib Anna per WhatsApp bin gleich da")?.actionId)
    }

    @Test fun newConnectorsMatch() {
        val store = File(System.getProperty("aether.storeDir") ?: "../store")
        val ms = listOf("lists", "sysmon", "transit", "lights", "weather").map { ManifestParser.parseManifest(File(store, "connectors/$it/manifest.json").readText()) }
        val matcher = matcherOf(ms)
        assertEquals("note_add", matcher.match("Notiere Paket beim Nachbarn abholen")?.actionId)
        assertEquals("send_list", matcher.match("Schick die Einkaufsliste ans Handy")?.actionId)
        assertEquals("status", matcher.match("Systemstatus")?.actionId)
        assertEquals("host", matcher.match("Ist mein NAS online?")?.actionId)
        assertEquals("departures", matcher.match("Wann fährt der nächste Bus?")?.actionId)
        assertEquals("departures_at", matcher.match("Abfahrten ab Ostkreuz")?.actionId)
        assertEquals("aether.lights", matcher.match("Ist das Licht an")?.connectorId)
    }

    // ── Monitor & ÖPNV ──

    @Test fun hostTargets() {
        val t = HostTargets.parse("NAS=192.168.1.10:5000, PC=192.168.1.20 ; server.local:22, kaputt=, X=a b")
        assertEquals(listOf("NAS", "PC", "server.local"), t.map { it.name })
        assertEquals(5000, t[0].port)
        assertNull(t[1].port)
        assertEquals("NAS", HostTargets.find("ist mein nas online", t)?.name)
        assertNull(HostTargets.find("ist mein drucker online", t))
    }

    @Test fun transitParsing() {
        val json = """{"departures":[
          {"when":"2026-12-10T08:07:00+01:00","plannedWhen":"2026-12-10T08:05:00+01:00","delay":120,"platform":"2","direction":"S Ostkreuz","line":{"name":"S5","product":"suburban"}},
          {"when":null,"plannedWhen":"2026-12-10T08:03:00+01:00","delay":null,"platform":null,"direction":"Hauptbahnhof","cancelled":true,"line":{"name":"Bus 142","product":"bus"}}
        ]}"""
        val zone = ZoneId.of("Europe/Berlin")
        val list = Transit.parseDepartures(json, zone)
        assertEquals(listOf("Bus 142", "S5"), list.map { it.line })
        assertTrue(list[0].cancelled)
        assertEquals(2, list[1].delayMin)
        val now = ZonedDateTime.of(2026, 12, 10, 8, 0, 0, 0, zone)
        assertEquals("S5 → Ostkreuz in 7 Min (+2), Gl. 2", Transit.line(list[1], now))
        assertEquals("S5 Richtung Ostkreuz in 7 Minuten, 2 Minuten verspätet", Transit.spoken(list[1], now))
        assertEquals(listOf("S5"), Transit.filter(list, "s5", "").map { it.line })
        val stops = Transit.parseStops("""[{"type":"stop","id":"900120003","name":"S Ostkreuz (Berlin)"},{"type":"location","id":"x"}]""")
        assertEquals(1, stops.size)
        assertEquals("900120003", stops[0].id)
        assertTrue(Transit.departuresUrl("900120003").startsWith("https://v6.db.transport.rest/stops/900120003/departures"))
    }

    @Test fun answerCardsAreBounded() {
        val c = AnswerCard.of(CardKind.LIST, "Liste", "12", (1..12).map { "$it" })
        assertEquals(AnswerCard.MAX_LINES, c.lines.size)
        assertTrue(c.durationMs in 12_000..45_000)
    }
}
