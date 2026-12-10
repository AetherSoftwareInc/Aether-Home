package com.aether.home.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Accessibility
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.routines.Routine
import com.aether.home.core.routines.Routines
import com.aether.home.core.sync.DropKind
import com.aether.home.core.sync.DropLogic
import com.aether.home.core.sync.LinkProtocol
import com.aether.home.system.SystemGrant
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.Badge
import com.aether.home.ui.components.IconBadge
import com.aether.home.ui.components.LevelSelector
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.NoteRow
import com.aether.home.ui.components.SwitchRow
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import kotlinx.coroutines.launch

private fun SystemGrant.icon(): ImageVector = when (this) {
    SystemGrant.DEVICE_ADMIN -> Icons.Rounded.AdminPanelSettings
    SystemGrant.OVERLAY -> Icons.Rounded.Layers
    SystemGrant.WRITE_SETTINGS -> Icons.Rounded.BrightnessMedium
    SystemGrant.DND -> Icons.Rounded.DoNotDisturbOn
    SystemGrant.ACCESSIBILITY -> Icons.Rounded.Accessibility
    SystemGrant.BATTERY -> Icons.Rounded.BatteryAlert
}

/** Geführte Liste aller System-Freigaben mit Status – im Einstellungsmenü und im Einrichtungs-Assistenten. */
@Composable
fun SystemGrantsPanel() {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    val states = remember(refresh) { c.systemAccess.states() }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SystemGrant.entries.forEach { g ->
            val granted = states[g] == true
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                IconBadge(g.icon(), size = 36.dp, tint = if (granted) AetherColors.Ok else AetherColors.Accent)
                Spacer(Modifier.width(Spacing.m))
                Column(Modifier.weight(1f)) {
                    Text(g.title, style = MaterialTheme.typography.titleSmall)
                    Text(g.why, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                }
                if (granted) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = "Erteilt", tint = AetherColors.Ok)
                    if (g == SystemGrant.DEVICE_ADMIN) TextButton(onClick = { c.systemAccess.removeAdmin(); refresh++ }) { Text("Entfernen") }
                } else {
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(c.systemAccess.intentFor(g)) }
                            .onFailure { runCatching { context.startActivity(c.systemAccess.fallbackIntent()) } }
                    }) { Text("Freigeben") }
                }
            }
        }
        if (c.systemAccess.isSamsung) {
            NoteRow(
                "Samsung/One UI: zusätzlich unter Einstellungen → Akku → Hintergrundnutzung-Grenzen → „Nie in Standby versetzte Apps“ Aether hinzufügen. Für 24/7-Betrieb außerdem Akku → „Akku schützen“ (max. 85 %) einschalten.",
                Icons.Rounded.BatteryAlert,
            )
        }
    }
}

/** Einmaliger Einrichtungs-Assistent nach der Wahl des Betriebsmodus. */
@Composable
fun SystemWizardDialog(onDone: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Erweiterte Systemverwaltung (optional)") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text("Damit Aether wie ein tief integrierter System-Assistent arbeitet. Alles ist freiwillig und jederzeit unter Einstellungen → Systemverwaltung änderbar.", color = AetherColors.TextDim)
                SystemGrantsPanel()
            }
        },
        confirmButton = { Button(onClick = onDone) { Text("Fertig") } },
        dismissButton = { TextButton(onClick = onDone) { Text("Später") } },
    )
}

@Composable
internal fun SystemSection() {
    val c = LocalAppContainer.current
    val s by c.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val st = s ?: return
    val scope = rememberCoroutineScope()
    AetherCard(title = "Privatsphäre") {
        SwitchRow(
            "Privatsphäre-Modus (Hard-Mute)", st.privacyMode, { on -> scope.launch { c.settings.setPrivacyMode(on) } },
            subtitle = "Stoppt Wake-Word, Spracheingabe und Kamera-Anwesenheit sofort. Auch per „Privatsphäre an“ oder über den Knopf auf dem Dashboard.",
        )
    }
    AetherCard(title = "Freigaben & Device Admin") {
        SystemGrantsPanel()
        NoteRow("Aether nutzt als Geräteadministrator nur „Bildschirm sperren“. Kiosk-Sperren (App anheften) bietet Android nur über „Bildschirm fixieren“ (Einstellungen → Dashboard-Modus).", Icons.Rounded.AdminPanelSettings)
    }
}

// ───────────────────────────── Routinen & Briefing ─────────────────────────────

@Composable
internal fun RoutinesSection() {
    val c = LocalAppContainer.current
    val s by c.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val routines by c.routines.routines.collectAsStateWithLifecycle()
    val st = s ?: return
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<Routine?>(null) }

    AetherCard(title = "Sprach-Routinen") {
        Text("Ein Satz – mehrere Aktionen nacheinander. Nachrichten werden in Routinen nie ohne Bestätigung verschickt.", color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
        routines.forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.name, style = MaterialTheme.typography.titleSmall)
                        if (r.builtin) { Spacer(Modifier.width(6.dp)); Badge("Vorlage", AetherColors.TextDim) }
                    }
                    Text("„${r.triggers.firstOrNull().orEmpty()}“ · ${r.steps.size} Schritte: ${r.steps.take(4).joinToString(", ") { Routines.label(it) }}", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim, maxLines = 2)
                }
                TextButton(onClick = { editing = r }) { Text("Bearbeiten") }
                androidx.compose.material3.Switch(checked = r.enabled, onCheckedChange = { c.routines.setEnabled(r.id, it) })
            }
        }
        OutlinedButton(onClick = { editing = Routine(id = "", name = "", triggers = emptyList(), steps = emptyList()) }) { Text("Eigene Routine") }
    }

    AetherCard(title = "Morgen-Briefing") {
        SwitchRow(
            "Automatisch begrüßen", st.briefingEnabled, { on -> scope.launch { c.settings.setBriefingEnabled(on) } },
            subtitle = "Stationär: Wenn die Kamera morgens zum ersten Mal jemanden erkennt – Wetter, Termine, Erinnerungen, Notizen, Abfahrten.",
        )
        var window by remember(st.briefingWindow) { mutableStateOf(st.briefingWindow) }
        var name by remember(st.userName) { mutableStateOf(st.userName) }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            OutlinedTextField(window, { window = it; scope.launch { c.settings.setBriefingWindow(it) } }, label = { Text("Zeitfenster (z. B. 6-10)") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(name, { name = it; scope.launch { c.settings.setUserName(it) } }, label = { Text("Dein Name (optional)") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Text("Aktiv: ${com.aether.home.core.proactive.BriefingWindow.parse(window)} Uhr · Sag jederzeit „Guten Morgen“.", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
    }

    AetherCard(title = "Antwort-Karten") {
        SwitchRow("Große Karten auf dem Dashboard", st.answerCards, { on -> scope.launch { c.settings.setAnswerCards(on) } }, subtitle = "Wetter, Timer, Listen, Systemstatus, ÖPNV, Aether Fast Drop – zusätzlich zur Sprachausgabe.")
    }

    AetherCard(title = "Akku-Schutz (24/7-Netzbetrieb)") {
        SwitchRow("Akku-Schutz", st.batteryGuard, { on -> scope.launch { c.settings.setBatteryGuard(on) } }, subtitle = "Dauerhaft 100 % schadet dem Akku. Aether warnt oder schaltet eine smarte Steckdose.")
        if (st.batteryGuard) {
            LevelSelector(listOf(80, 85, 90), st.batteryUpper.coerceIn(80, 90).let { if (it in listOf(80, 85, 90)) it else 80 }, { "$it %" }, { v -> scope.launch { c.settings.setBatteryLimits(v, st.batteryLower) } }, description = { "Obergrenze: Warnung bzw. Steckdose aus" })
            SwitchRow("Smarte Steckdose schalten", st.batteryUsePlug, { on -> scope.launch { c.settings.setBatteryUsePlug(on) } }, subtitle = "Aus bei Obergrenze, an bei Untergrenze – über einen installierten Smart-Home-Konnektor.")
            if (st.batteryUsePlug) {
                LevelSelector(listOf(20, 30, 40), st.batteryLower.let { if (it in listOf(20, 30, 40)) it else 30 }, { "$it %" }, { v -> scope.launch { c.settings.setBatteryLimits(st.batteryUpper, v) } }, description = { "Untergrenze: Steckdose wieder an" })
                var off by remember(st.batteryPlugOff) { mutableStateOf(st.batteryPlugOff) }
                var on by remember(st.batteryPlugOn) { mutableStateOf(st.batteryPlugOn) }
                OutlinedTextField(off, { off = it; scope.launch { c.settings.setBatteryPlugCommands(it, on) } }, label = { Text("Befehl „aus“, z. B. Licht im Ladegerät aus") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(on, { on = it; scope.launch { c.settings.setBatteryPlugCommands(off, it) } }, label = { Text("Befehl „an“, z. B. Licht im Ladegerät an") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Tipp: Steckdose in Home Assistant als Licht/Schalter anlegen und im Licht-Konnektor einem Raum („ladegerät=switch.ladegeraet“) zuordnen.", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
            }
        }
    }

    editing?.let { r -> RoutineEditor(r, onClose = { editing = null }) }
}

@Composable
private fun RoutineEditor(r: Routine, onClose: () -> Unit) {
    val c = LocalAppContainer.current
    var name by remember { mutableStateOf(r.name) }
    var triggers by remember { mutableStateOf(r.triggers.joinToString(", ")) }
    var steps by remember { mutableStateOf(Routines.formatSteps(r.steps)) }
    var reply by remember { mutableStateOf(r.reply) }
    val valid = name.isNotBlank() && Routines.parseSteps(steps).isNotEmpty()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (r.id.isEmpty()) "Neue Routine" else "Routine bearbeiten") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(triggers, { triggers = it }, label = { Text("Auslöse-Sätze (mit Komma getrennt)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(steps, { steps = it }, label = { Text("Schritte – einer pro Zeile") }, minLines = 4, modifier = Modifier.fillMaxWidth())
                Text(
                    "Befehle wie gesprochen („Licht aus“, „Heizung auf 20 Grad“, „Timer 10 Minuten“). Systemschritte: " +
                        com.aether.home.core.routines.SystemStep.entries.joinToString(", ") { it.label },
                    style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim,
                )
                OutlinedTextField(reply, { reply = it }, label = { Text("Abschluss-Satz (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = valid, onClick = {
                val id = r.id.ifEmpty { Routines.newId(name, c.routines.routines.value) }
                c.routines.save(
                    r.copy(
                        id = id, name = name.trim(),
                        triggers = Routines.parseTriggers(triggers).ifEmpty { listOf(name.trim().lowercase()) },
                        steps = Routines.parseSteps(steps), reply = reply.trim(),
                    ),
                )
                onClose()
            }) { Text("Speichern") }
        },
        dismissButton = {
            Row {
                if (r.id.isNotEmpty()) TextButton(onClick = { c.routines.delete(r.id); onClose() }) { Text(if (r.builtin) "Zurücksetzen" else "Löschen", color = AetherColors.Danger) }
                TextButton(onClick = onClose) { Text("Abbrechen") }
            }
        },
    )
}

// ───────────────────────────── Intercom & Aether Fast Drop ─────────────────────────────

@Composable
internal fun LinkSection() {
    val c = LocalAppContainer.current
    val enabled by c.link.ui.collectAsStateWithLifecycle()
    LinkPairingCard()
    if (enabled.enabled) QuickDropPanel()
}

@Composable
internal fun LinkPairingCard() {
    val c = LocalAppContainer.current
    val s by c.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val ui by c.link.ui.collectAsStateWithLifecycle()
    val st = s ?: return
    val scope = rememberCoroutineScope()

    AetherCard(title = "Lokale Kopplung (ohne Cloud)") {
        Text(
            "Verbindet zwei Aether-Geräte im selben WLAN – z. B. Haupt-Handy ↔ stationäres Dashboard. Beide brauchen denselben Kopplungscode. Daten verlassen das Heimnetz nicht.",
            style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim,
        )
        var code by remember(st.linkCode) { mutableStateOf(st.linkCode) }
        var name by remember(st.linkName) { mutableStateOf(st.linkName) }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(code, { code = it; scope.launch { c.settings.setLinkCode(it) } }, label = { Text("Kopplungscode (mind. 6 Zeichen)") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = {
                val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
                val rnd = java.security.SecureRandom()
                val gen = (1..8).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
                code = gen
                scope.launch { c.settings.setLinkCode(gen) }
            }) { Text("Erzeugen") }
        }
        OutlinedTextField(name, { name = it; scope.launch { c.settings.setLinkName(it) } }, label = { Text("Gerätename (z. B. Wohnzimmer)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        SwitchRow(
            "Kopplung aktiv", st.linkEnabled, { on -> scope.launch { c.settings.setLinkEnabled(on) } },
            enabled = LinkProtocol.isValidCode(code),
            subtitle = when {
                !LinkProtocol.isValidCode(code) -> "Erst einen Kopplungscode eintragen."
                ui.running -> "Empfangsbereit als „${ui.name}“ (Port ${ui.port})."
                ui.error != null -> ui.error
                else -> "Aus – keine Netzwerk-Dienste aktiv."
            },
        )
        if (st.deviceMode == com.aether.home.core.ai.DeviceMode.STATIONARY && st.linkEnabled) {
            SwitchRow(
                "Geräteverwaltung vom Handy", st.linkManage,
                { on -> scope.launch { c.settings.setLinkManage(on) } },
                subtitle = "Erlaubt Geräten mit demselben Kopplungscode, Aktivierungswort, Empfindlichkeit, Mikrofon und Sprachausgabe einzustellen.",
            )
        }
    }
}

/** Senden & Empfangen – auch aus dem Dashboard-Menü erreichbar. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun QuickDropPanel(showDevices: Boolean = true) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val ui by c.link.ui.collectAsStateWithLifecycle()
    val inbox by c.link.inbox.collectAsStateWithLifecycle()
    val newest = inbox.maxOfOrNull { it.receivedAt }
    LaunchedEffect(newest) { newest?.let { c.settings.markDropsSeen(it) } }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var recording by remember { mutableStateOf(false) }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) recording = c.intercom.startRecording()
    }
    LaunchedEffect(Unit) { if (ui.peers.isEmpty() && ui.enabled) c.link.discover() }
    LaunchedEffect(recording) {
        if (recording) {
            kotlinx.coroutines.delay(com.aether.home.sync.IntercomAudio.MAX_MS.toLong())
            if (recording) { recording = false; c.intercom.stopRecording()?.let { f -> status = c.link.sendAudio(f); f.delete() } }
        }
    }

    if (showDevices) AetherCard(title = "Geräte im Heimnetz") {
        if (ui.searching) Text("Suche …", color = AetherColors.TextDim)
        else if (ui.peers.isEmpty()) Text("Kein anderes Aether gefunden. Ist die Kopplung dort aktiv und der Code gleich?", color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
        ui.peers.forEach { p -> Text("• ${p.name}" + if (p.mode == "STATIONARY") " (Dashboard)" else "", style = MaterialTheme.typography.bodyLarge) }
        TextButton(onClick = { scope.launch { c.link.discover() } }) { Text("Erneut suchen") }
    }

    AetherCard(title = "Aether Fast Drop & Durchsage") {
        OutlinedTextField(text, { text = it.take(LinkProtocol.MAX_TEXT) }, label = { Text("Text oder Link") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Button(enabled = text.isNotBlank(), onClick = { val t = text; scope.launch { status = c.link.sendText(t); text = "" } }) { Text("Senden") }
            OutlinedButton(enabled = text.isNotBlank(), onClick = { val t = text; scope.launch { status = c.link.announce(t); text = "" } }) { Text("Als Durchsage") }
            OutlinedButton(onClick = {
                scope.launch {
                    val f = c.fileShare.pick(com.aether.home.core.messaging.FileKind.ANY)
                    status = if (f == null) "Keine Datei gewählt." else c.link.sendFile(f)
                }
            }) { Text("Datei …") }
            OutlinedButton(onClick = {
                if (recording) {
                    recording = false
                    scope.launch { status = c.intercom.stopRecording()?.let { f -> c.link.sendAudio(f).also { f.delete() } } ?: "Aufnahme zu kurz." }
                } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    recording = c.intercom.startRecording()
                } else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }) { Text(if (recording) "■ Senden (max. 15 s)" else "🎙 Sprach-Durchsage") }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AetherColors.Accent) }
    }

    AetherCard(title = "Empfangen (${inbox.size})") {
        if (inbox.isEmpty()) Text("Noch nichts empfangen. Texte und Links landen zusätzlich in der Zwischenablage.", color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
        inbox.take(10).forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(DropLogic.describe(item).replace(item.fileName, item.fileName.substringAfter('_')), Modifier.weight(1f), maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                if (item.kind != DropKind.TEXT) TextButton(onClick = { openDropItem(c, context, item) }) { Text("Öffnen") }
                TextButton(onClick = { c.link.remove(item.id) }) { Text("✕") }
            }
        }
        if (inbox.isNotEmpty()) TextButton(onClick = { c.link.clearInbox() }) { Text("Alles löschen") }
    }
}

private fun openDropItem(c: com.aether.home.di.AppContainer, context: android.content.Context, item: com.aether.home.core.sync.DropItem) {
    val intent = when (item.kind) {
        DropKind.LINK -> android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(item.text))
        DropKind.FILE -> {
            val f = c.link.fileOf(item) ?: return
            val shared = c.fileShare.fromPrivateFile(f, item.mime)
            android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(shared.uri, shared.mime).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        else -> return
    }
    runCatching { context.startActivity(intent) }
}

/** Für den Dialog im Dashboard-Menü. */
@Composable
fun LinkSectionPublic() = LinkSection()
