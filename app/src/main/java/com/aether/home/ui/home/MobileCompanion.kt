package com.aether.home.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.ai.MicSource
import com.aether.home.core.sync.LinkedDeviceSettings
import com.aether.home.core.wakeword.WakeWordProfile
import com.aether.home.sync.LinkPeer
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.LevelSelector
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.SwitchRow
import com.aether.home.ui.settings.LinkPairingCard
import com.aether.home.ui.settings.QuickDropPanel
import com.aether.home.ui.theme.AetherColors
import kotlinx.coroutines.launch

internal enum class MobileDestination { DEVICES, ASSISTANT, PHOTOS, DROP, SETTINGS }

@Composable
internal fun MobileNavigation(selected: MobileDestination, onSelect: (MobileDestination) -> Unit) {
    NavigationBar(containerColor = AetherColors.SurfaceHigh) {
        NavigationBarItem(selected == MobileDestination.DEVICES, { onSelect(MobileDestination.DEVICES) },
            icon = { Icon(Icons.Rounded.Dashboard, null) }, label = { Text("Geräte") })
        NavigationBarItem(selected == MobileDestination.ASSISTANT, { onSelect(MobileDestination.ASSISTANT) },
            icon = { Icon(Icons.Rounded.Mic, null) }, label = { Text("Assistent") })
        NavigationBarItem(selected == MobileDestination.PHOTOS, { onSelect(MobileDestination.PHOTOS) },
            icon = { Icon(Icons.Rounded.PhotoLibrary, null) }, label = { Text("Bilder") })
        NavigationBarItem(selected == MobileDestination.DROP, { onSelect(MobileDestination.DROP) },
            icon = { Icon(Icons.Rounded.Folder, null) }, label = { Text("Fast Drop") })
        NavigationBarItem(selected == MobileDestination.SETTINGS, { onSelect(MobileDestination.SETTINGS) },
            icon = { Icon(Icons.Rounded.Settings, null) }, label = { Text("Setup") })
    }
}

@Composable
internal fun MobileDevicesScreen() {
    val c = LocalAppContainer.current
    val link by c.link.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<LinkPeer?>(null) }
    var jobsPeer by remember { mutableStateOf<LinkPeer?>(null) }
    var remote by remember { mutableStateOf<LinkPeer?>(null) }
    var connecting by remember { mutableStateOf<String?>(null) }
    var connectNote by remember { mutableStateOf<String?>(null) }
    // Beim Öffnen immer suchen: auch nicht verbundene Geräte erscheinen (Tap & Connect).
    LaunchedEffect(Unit) { c.link.discover() }
    remote?.let { peer ->
        RemoteDashboardScreen(peer, onBack = { remote = null }, onDeviceSettings = { selected = peer })
        selected?.let { p -> LinkedDeviceDialog(p, onClose = { selected = null }) }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("Aether Home", style = MaterialTheme.typography.labelLarge, color = AetherColors.Accent)
                Text("Meine Geräte", style = MaterialTheme.typography.headlineMedium)
            }
            OutlinedButton(enabled = !link.searching, onClick = { scope.launch { c.link.discover() } }) {
                Text(if (link.searching) "Sucht …" else "Suchen")
            }
        }
        connectNote?.let { Text(it, color = AetherColors.Accent, style = MaterialTheme.typography.bodyLarge) }
        link.peers.filter { !it.paired }.forEach { peer ->
            AetherCard(title = peer.name) {
                Text(if (peer.mode == "STATIONARY") "Dashboard im WLAN – noch nicht verbunden" else "Aether-Gerät im WLAN – noch nicht verbunden",
                    style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim)
                Button(enabled = connecting == null, onClick = {
                    val pin = (1000 + java.security.SecureRandom().nextInt(9000)).toString()
                    connecting = pin
                    connectNote = "Tippe auf ${peer.name} auf „Erlauben“. Dort steht: $pin"
                    scope.launch {
                        connectNote = c.link.connect(peer, pin)
                        connecting = null
                    }
                }) { Text(if (connecting != null) "Warte auf Bestätigung …" else "Verbinden") }
            }
        }
        link.peers.filter { it.paired }.forEach { peer ->
            AetherCard(title = peer.name) {
                val dashboard = peer.mode == "STATIONARY"
                Text(if (dashboard) "Stationäres Dashboard" else "Aether-Gerät im WLAN",
                    style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim)
                if (dashboard) {
                    if (peer.settingsAllowed) Text("Musik · Wecker · Einkaufsliste · Befehle · Aktivierungswort",
                        style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                    if (peer.settingsAllowed) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { remote = peer }) { Text("Steuern") }
                        OutlinedButton(onClick = { selected = peer }) { Text("Gerät einstellen") }
                    }
                    if (peer.settingsAllowed) TextButton(onClick = { jobsPeer = peer }) { Text("Aufträge") }
                    else Text("Aktiviere auf dem Dashboard „Geräteverwaltung vom Handy“ und suche erneut.",
                        style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
                }
            }
        }
        if (link.peers.isEmpty() && !link.searching) {
            Text("Kein Gerät gefunden. Ist Aether auf dem anderen Gerät offen und im selben WLAN?",
                style = MaterialTheme.typography.bodyMedium)
        }
        link.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        var expert by remember { mutableStateOf(false) }
        TextButton(onClick = { expert = !expert }) { Text(if (expert) "Erweitert ausblenden" else "Erweitert (Kopplungscode von Hand)") }
        if (expert) LinkPairingCard()
    }
    jobsPeer?.let { peer -> com.aether.home.studio.StudioJobsDialog(c, peer) { jobsPeer = null } }
    selected?.let { peer -> LinkedDeviceDialog(peer, onClose = { selected = null }) }
}

@Composable
internal fun MobileFastDropScreen(onOpenDevices: () -> Unit, onBack: (() -> Unit)? = null) {
    val c = LocalAppContainer.current
    val link by c.link.ui.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (onBack != null) TextButton(onClick = onBack) { Text("Zurück") }
            Text("Aether Fast Drop", style = MaterialTheme.typography.headlineMedium)
        }
        if (link.enabled) QuickDropPanel(showDevices = false)
        else {
            Text("Kopple das Handy mit deinem Dashboard, um Dateien, Links und Texte zu senden.")
            Button(onClick = onOpenDevices) { Text("Gerät koppeln") }
        }
    }
}

@Composable
private fun LinkedDeviceDialog(peer: LinkPeer, onClose: () -> Unit) {
    val link = LocalAppContainer.current.link
    val scope = rememberCoroutineScope()
    var pending by remember(peer) { mutableStateOf(true) }
    var draft by remember(peer) { mutableStateOf<LinkedDeviceSettings?>(null) }
    var status by remember(peer) { mutableStateOf<String?>(null) }
    LaunchedEffect(peer) {
        draft = link.deviceSettings(peer)
        if (draft == null) status = "Gerät nicht erreichbar oder Verwaltung nicht freigegeben."
        pending = false
    }
    AlertDialog(
        onDismissRequest = { if (!pending) onClose() },
        title = { Text(peer.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (pending) Text(if (draft == null) "Lade Einstellungen …" else "Speichert …")
                draft?.let { value ->
                    Text("Aktivierungswort", style = MaterialTheme.typography.titleSmall)
                    LevelSelector(WakeWordProfile.CHOICES, value.wakeWord, { it }, { draft = value.copy(wakeWord = it) })
                    Text("Empfindlichkeit", style = MaterialTheme.typography.titleSmall)
                    LevelSelector((1..5).toList(), value.sensitivity, { it.toString() }, { draft = value.copy(sensitivity = it) })
                    Text("Mikrofon", style = MaterialTheme.typography.titleSmall)
                    val choice = MicSource.entries.firstOrNull { it.name == value.mic } ?: MicSource.BUILTIN
                    LevelSelector(MicSource.entries, choice, { it.label }, { draft = value.copy(mic = it.name) })
                    SwitchRow("Antworten vorlesen", value.speakReplies, { draft = value.copy(speakReplies = it) })
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(enabled = draft != null && !pending, onClick = {
                val change = draft ?: return@Button
                pending = true
                status = null
                scope.launch {
                    val saved = link.deviceSettings(peer, change)
                    if (saved != null) {
                        draft = saved
                        status = "Auf dem Dashboard gespeichert."
                    } else status = "Änderung konnte nicht bestätigt werden."
                    pending = false
                }
            }) { Text("Speichern") }
        },
        dismissButton = { TextButton(enabled = !pending, onClick = onClose) { Text("Schließen") } },
    )
}
