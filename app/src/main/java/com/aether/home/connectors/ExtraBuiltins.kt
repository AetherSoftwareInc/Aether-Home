package com.aether.home.connectors

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import com.aether.home.core.cards.AnswerCard
import com.aether.home.core.cards.CardKind
import com.aether.home.core.messaging.FileKind
import com.aether.home.core.messaging.FileRequests
import com.aether.home.core.messaging.FileSource
import com.aether.home.core.monitor.DeviceVitals
import com.aether.home.core.monitor.HostStatus
import com.aether.home.core.monitor.HostTarget
import com.aether.home.core.monitor.HostTargets
import com.aether.home.core.monitor.Vitals
import com.aether.home.core.settings.DetailLevel
import com.aether.home.core.transit.Transit
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import com.aether.home.household.HouseholdRepository
import com.aether.home.media.FileShare
import com.aether.home.media.SharedFile
import com.aether.home.sync.LocalLink
import com.aether.home.system.AetherAccessibilityService
import com.aether.home.system.SystemAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.time.ZonedDateTime

/**
 * Fähigkeiten seit 0.7: Dateiversand (WhatsApp/Messenger), Systemverwaltung, Listen & Notizen,
 * System-/Netzwerk-Monitor, ÖPNV-Abfahrten, Aether Fast Drop/Intercom.
 */
class ExtraBuiltins(
    private val context: Context,
    private val http: HttpClient,
    private val household: HouseholdRepository,
    private val files: FileShare,
    private val system: SystemAccess,
    private val link: () -> LocalLink,
    private val connectors: () -> ConnectorRepository,
    private val camera: suspend () -> android.graphics.Bitmap?,
) {
    companion object {
        val SUPPORTED = setOf(
            "share.file",
            "system.lock", "system.dnd", "system.brightness",
            "lists.add", "lists.show", "lists.remove", "lists.clear", "lists.send",
            "monitor.status", "monitor.hosts", "monitor.host",
            "transit.departures",
            "link.send", "link.announce",
        )
    }

    suspend fun run(name: String, call: ActionCall): ActionResult? = when (name) {
        "share.file" -> shareFile(call)
        "system.lock" -> if (system.lockScreen()) ActionResult.Done("Bildschirm gesperrt.") else ActionResult.Failed(
            "Zum Sperren brauche ich die Freigabe „Geräteadministrator“ oder die Bedienungshilfe (Einstellungen → Systemverwaltung).",
        )
        "system.dnd" -> {
            val on = call.arg("on") != "false"
            if (system.setDoNotDisturb(on)) ActionResult.Done(if (on) "„Nicht stören“ ist an – Wecker klingeln trotzdem." else "„Nicht stören“ ist aus.")
            else ActionResult.Failed("Für „Nicht stören“ brauche ich die Freigabe in Einstellungen → Systemverwaltung.")
        }
        "system.brightness" -> brightness(call)
        "lists.add" -> listsAdd(call)
        "lists.show" -> listsShow(call)
        "lists.remove" -> listsRemove(call)
        "lists.clear" -> listsClear(call)
        "lists.send" -> listsSend(call)
        "monitor.status" -> monitorStatus(call)
        "monitor.hosts" -> monitorHosts(call, null)
        "monitor.host" -> monitorHosts(call, call.arg("query"))
        "transit.departures" -> departures(call)
        "link.send" -> ActionResult.Done(link().sendText(call.arg("text")))
        "link.announce" -> ActionResult.Done(link().announce(call.arg("text")))
        else -> null
    }

    // ───────────── Dateien senden (WhatsApp / Messenger) ─────────────

    private suspend fun shareFile(call: ActionCall): ActionResult {
        val pkg = call.arg("package")
        val req = FileRequests.parse(call.arg("file").ifBlank { call.arg("kind") })
        val file: SharedFile = resolveFile(req.kind, req.source)
            ?: return when {
                req.source == FileSource.LATEST && req.kind == FileKind.IMAGE && !files.hasImagePermission() ->
                    ActionResult.NeedsPermission(
                        if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_IMAGES else android.Manifest.permission.READ_EXTERNAL_STORAGE,
                        "Für „das letzte Foto“ brauche ich Zugriff auf deine Bilder.",
                    )
                req.source == FileSource.CAMERA -> ActionResult.Failed("Die Kamera ist gerade nicht verfügbar.")
                else -> ActionResult.Failed("Keine Datei ausgewählt – abgebrochen.")
            }
        val phone = call.arg("phone").filter { it.isDigit() }
        val jid = if (pkg.startsWith("com.whatsapp") && phone.isNotEmpty()) FileRequests.whatsappJid(phone) else null
        val caption = call.arg("text").takeIf { it.isNotBlank() }
        val intent = files.sendIntent(file, pkg.ifBlank { null }, caption, jid)
        val autoSend = call.arg("setting.auto_send") == "true" && AetherAccessibilityService.isRunning
        try {
            if (autoSend && pkg.isNotBlank()) AetherAccessibilityService.armSend(pkg, clicks = if (jid != null) 1 else 2)
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            AetherAccessibilityService.disarm()
            // Ziel-App fehlt → Android-Teilen-Dialog
            return runCatching {
                context.startActivity(Intent.createChooser(files.sendIntent(file, null, caption), "Senden mit …").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                ActionResult.Done("Die App ist nicht installiert – wähle, womit „${file.name}“ gesendet wird.")
            }.getOrElse { ActionResult.Failed("Keine App zum Senden gefunden.") }
        }
        val who = call.arg("contact_name").ifBlank { call.arg("contact") }.takeIf { it.isNotBlank() && jid != null }
        return ActionResult.Done(
            when {
                autoSend -> "„${file.name}“ wird${who?.let { " an $it" } ?: ""} gesendet."
                who != null -> "„${file.name}“ liegt im Chat mit $who bereit – tippe auf Senden."
                else -> "„${file.name}“ ist vorbereitet – wähle den Chat und tippe auf Senden."
            },
        )
    }

    private suspend fun resolveFile(kind: FileKind, source: FileSource): SharedFile? = when (source) {
        FileSource.CAMERA -> camera()?.let { bmp -> try { files.fromBitmap(bmp) } finally { bmp.recycle() } }
        FileSource.LATEST -> {
            // 0. zuletzt von Aether erzeugtes/gezeigtes Bild, 1. zuletzt per Aether Fast Drop empfangen, 2. neuestes Foto, 3. Auswahl
            (if (kind == FileKind.IMAGE || kind == FileKind.ANY) files.recentImage()?.let { files.fromPrivateFile(it, "image/jpeg") } else null)
                ?: link().latestFile { FileRequests.matches(kind, it) }?.let { (item, f) -> files.fromPrivateFile(f, item.mime) }
                ?: (if (kind == FileKind.IMAGE || kind == FileKind.ANY) files.latestImage() else null)
                ?: files.pick(kind)
        }
        FileSource.PICK -> files.pick(kind)
    }

    private fun brightness(call: ActionCall): ActionResult {
        val raw = call.arg("value").lowercase()
        if (raw.contains("auto")) return if (system.setAutoBrightness()) ActionResult.Done("Automatische Helligkeit ist an.") else noWriteSettings()
        val pct = raw.filter { it.isDigit() }.toIntOrNull() ?: when {
            raw.contains("dunk") || raw.contains("min") -> 10
            raw.contains("hell") || raw.contains("max") -> 100
            else -> return ActionResult.NeedsInput(call.action.params.filter { it.name == "value" }, emptyMap(), "Auf wie viel Prozent?")
        }
        return if (system.setBrightness(pct)) ActionResult.Done("Helligkeit $pct Prozent.") else noWriteSettings()
    }

    private fun noWriteSettings() = ActionResult.Failed("Dafür brauche ich die Freigabe „Systemeinstellungen ändern“ (Einstellungen → Systemverwaltung).")

    // ───────────── Listen & Notizen ─────────────

    private fun isNotes(call: ActionCall) = call.arg("list").startsWith("note") || call.arg("list").startsWith("notiz")

    private fun splitItems(text: String): List<String> = text
        .split(Regex(",|\\bund\\b|\\bsowie\\b"))
        .map { it.trim().trim('.', '!').replaceFirstChar { c -> c.uppercase() } }
        .filter { it.isNotBlank() }

    private fun listCard(notes: Boolean): AnswerCard {
        val s = household.state.value
        return if (notes) AnswerCard.of(CardKind.NOTES, "Notizen", if (s.notes.isEmpty()) "Keine Notizen" else "${s.notes.size} Notizen", s.notes.reversed().map { "• ${it.text}" }, listOf("An Handy senden" to "Schick meine Notizen ans Handy"))
        else {
            val open = s.shopping.filter { !it.done }
            AnswerCard.of(CardKind.LIST, "Einkaufsliste", if (open.isEmpty()) "Die Liste ist leer" else "${open.size} Einträge", open.map { "☐ ${it.text}" }, listOf("An Handy senden" to "Schick die Einkaufsliste ans Handy"))
        }
    }

    private fun listsAdd(call: ActionCall): ActionResult {
        val text = call.arg("item")
        if (isNotes(call)) {
            val n = household.addNote(text) ?: return ActionResult.Failed("Was soll ich notieren?")
            return ActionResult.Done("Notiert: ${n.text}", card = listCard(true))
        }
        val items = splitItems(text)
        if (items.isEmpty()) return ActionResult.Failed("Was soll auf die Liste?")
        val added = household.addItems(items)
        return ActionResult.Done(
            if (added.isEmpty()) "${items.joinToString()} steht schon auf der Liste." else "${added.joinToString(" und ")} steht auf der Einkaufsliste.",
            card = listCard(false),
        )
    }

    private fun listsShow(call: ActionCall): ActionResult {
        val notes = isNotes(call)
        val s = household.state.value
        val items = if (notes) s.notes.reversed().map { it.text } else s.shopping.filter { !it.done }.map { it.text }
        val msg = when {
            items.isEmpty() -> if (notes) "Du hast keine Notizen." else "Die Einkaufsliste ist leer."
            items.size == 1 -> if (notes) "Eine Notiz: ${items[0]}." else "Auf der Liste steht: ${items[0]}."
            call.detail == DetailLevel.BRIEF -> "${items.size} Einträge: ${items.take(5).joinToString(", ")}."
            else -> (if (notes) "${items.size} Notizen: " else "Auf der Liste stehen ${items.size} Sachen: ") + items.take(10).joinToString(", ") + "."
        }
        return ActionResult.Done(msg, card = listCard(notes))
    }

    private fun listsRemove(call: ActionCall): ActionResult {
        val notes = isNotes(call)
        val removed = if (notes) household.removeNotes(call.arg("item")) else household.removeItems(splitItems(call.arg("item")))
        return if (removed.isEmpty()) ActionResult.Failed("„${call.arg("item")}“ habe ich nicht gefunden.")
        else ActionResult.Done("${removed.joinToString(", ")} entfernt.", card = listCard(notes))
    }

    private fun listsClear(call: ActionCall): ActionResult = if (isNotes(call)) {
        household.clearNotes(); ActionResult.Done("Alle Notizen gelöscht.")
    } else {
        household.clearList(); ActionResult.Done("Die Einkaufsliste ist leer.")
    }

    private suspend fun listsSend(call: ActionCall): ActionResult {
        val notes = isNotes(call)
        val s = household.state.value
        val items = if (notes) s.notes.map { it.text } else s.shopping.filter { !it.done }.map { it.text }
        if (items.isEmpty()) return ActionResult.Done(if (notes) "Es gibt keine Notizen zum Senden." else "Die Einkaufsliste ist leer – nichts zu senden.")
        val text = (if (notes) "Notizen:\n" else "Einkaufsliste:\n") + items.joinToString("\n") { "• $it" }
        return ActionResult.Done(link().sendText(text))
    }

    // ───────────── System- & Netzwerk-Monitor ─────────────

    private fun vitals(): DeviceVitals {
        val am = context.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.let { b ->
            val l = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (l >= 0 && sc > 0) l * 100 / sc else null
        }
        val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.div(10f)
        val health = when (battery?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "gut"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "überhitzt"
            BatteryManager.BATTERY_HEALTH_DEAD -> "verbraucht"
            BatteryManager.BATTERY_HEALTH_COLD -> "zu kalt"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Überspannung"
            else -> null
        }
        val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val thermal = if (Build.VERSION.SDK_INT >= 29) when (context.getSystemService(PowerManager::class.java).currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "normal"
            PowerManager.THERMAL_STATUS_LIGHT -> "leicht warm"
            PowerManager.THERMAL_STATUS_MODERATE -> "warm"
            PowerManager.THERMAL_STATUS_SEVERE -> "sehr warm"
            else -> "heiß – bitte abkühlen lassen"
        } else null
        val appMb = runCatching { Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss / 1024L }.getOrNull()
        val totalMb = mi.totalMem / (1024 * 1024)
        return DeviceVitals(totalMb - mi.availMem / (1024 * 1024), totalMb, level, charging, temp, health, thermal, appMb)
    }

    private fun monitorStatus(call: ActionCall): ActionResult {
        val v = vitals()
        return ActionResult.Done(Vitals.spoken(v), card = AnswerCard.of(CardKind.SYSTEM, "Systemstatus", Build.MODEL ?: "Gerät", Vitals.lines(v)))
    }

    private suspend fun monitorHosts(call: ActionCall, query: String?): ActionResult {
        val targets = HostTargets.parse(call.arg("setting.hosts"))
        if (targets.isEmpty()) return ActionResult.NeedsSetup(call.connector.id, "Trag zuerst deine Geräte ein, z. B. „NAS=192.168.1.10:5000, PC=192.168.1.20“.")
        val chosen = if (query.isNullOrBlank()) targets else listOfNotNull(HostTargets.find(query, targets))
        if (chosen.isEmpty()) return ActionResult.Failed("Ich kenne kein Gerät „$query“. Eingetragen: ${targets.joinToString { it.name }}.")
        val results = check(chosen)
        val online = results.count { it.online }
        val msg = when {
            results.size == 1 -> results[0].let { if (it.online) "${it.target.name} ist online." else "${it.target.name} ist nicht erreichbar." }
            online == results.size -> "Alle ${results.size} Geräte sind online."
            online == 0 -> "Keines der ${results.size} Geräte ist erreichbar."
            else -> "$online von ${results.size} online. Nicht erreichbar: ${results.filter { !it.online }.joinToString { it.target.name }}."
        }
        return ActionResult.Done(msg, card = AnswerCard.of(CardKind.NETWORK, "Heimnetz", "$online / ${results.size} online", results.map { HostTargets.line(it) }))
    }

    private suspend fun check(targets: List<HostTarget>): List<HostStatus> = coroutineScope {
        targets.map { t -> async(Dispatchers.IO) { probe(t) } }.awaitAll()
    }

    private fun probe(t: HostTarget): HostStatus {
        val ports = t.port?.let { listOf(it) } ?: HostTargets.DEFAULT_PORTS
        for (p in ports) {
            val start = System.nanoTime()
            val ok = runCatching { Socket().use { it.connect(InetSocketAddress(t.host, p), 1_500) }; true }.getOrDefault(false)
            if (ok) return HostStatus(t, true, (System.nanoTime() - start) / 1_000_000, p)
        }
        // Fallback ICMP-ähnlich (funktioniert nur, wenn das Gerät auf Echo antwortet)
        val reach = runCatching { java.net.InetAddress.getByName(t.host).isReachable(1_000) }.getOrDefault(false)
        return HostStatus(t, reach, null, null)
    }

    // ───────────── ÖPNV ─────────────

    private fun okBody(r: NetResult<HttpClient.Response>): String? = when (r) {
        is NetResult.Ok -> r.value.takeIf { it.code in 200..299 }?.body
        is NetResult.Err -> null
    }

    private fun errText(r: NetResult<HttpClient.Response>): String = when (r) {
        is NetResult.Err -> ": ${r.error.userMessage()}"
        is NetResult.Ok -> " (Fehler ${r.value.code})."
    }

    private suspend fun departures(call: ActionCall): ActionResult {
        val c = call.connector
        val stopName = call.arg("stop").ifBlank { call.arg("setting.stop") }
        if (stopName.isBlank()) return ActionResult.NeedsSetup(c.id, "Trag zuerst deine Haltestelle ein (z. B. „Berlin Hauptbahnhof“).")
        // Haltestellen-ID merken (spart eine Anfrage pro Abruf).
        val cachedFor = call.arg("setting.stop_resolved")
        var stopId = call.arg("setting.stop_id").takeIf { cachedFor == stopName && it.isNotBlank() }
        var displayName = stopName
        if (stopId == null) {
            val r = http.send("GET", Transit.locationsUrl(stopName), timeoutMs = 10_000)
            val body = okBody(r) ?: return ActionResult.Failed("Fahrplanauskunft nicht erreichbar" + errText(r))
            val stop = Transit.parseStops(body).firstOrNull() ?: return ActionResult.Failed("Ich finde keine Haltestelle „$stopName“.")
            stopId = stop.id
            displayName = stop.name
            if (call.arg("stop").isBlank()) {
                connectors().setSetting(c.id, "stop_id", stop.id)
                connectors().setSetting(c.id, "stop_resolved", stopName)
            }
        }
        val duration = call.arg("setting.duration").toIntOrNull() ?: 60
        val r = http.send("GET", Transit.departuresUrl(stopId, duration, 12), timeoutMs = 12_000)
        val body = okBody(r) ?: return ActionResult.Failed("Abfahrten gerade nicht abrufbar" + errText(r))
        val all = Transit.filter(Transit.parseDepartures(body), call.arg("setting.lines"), call.arg("setting.direction"))
        val walk = call.arg("setting.walk_minutes").toIntOrNull()?.coerceIn(0, 30) ?: 0
        val now = ZonedDateTime.now()
        val reachable = all.filter { d -> val t = d.actual ?: d.planned; t == null || !t.isBefore(now.plusMinutes(walk.toLong())) }
        if (reachable.isEmpty()) return ActionResult.Done("In der nächsten Stunde fährt ab $displayName nichts mehr.")
        val n = if (call.detail == DetailLevel.BRIEF) 2 else 3
        val speech = "Ab ${displayName.substringBefore(',')}: " + reachable.take(n).joinToString(", ") { Transit.spoken(it, now) } + "."
        return ActionResult.Done(
            speech,
            card = AnswerCard.of(CardKind.TRANSIT, "Abfahrten", displayName, reachable.take(AnswerCard.MAX_LINES).map { Transit.line(it, now) }),
        )
    }
}
