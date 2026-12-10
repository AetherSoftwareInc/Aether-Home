package com.aether.home.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aether.home.assistant.AssistantViewModel
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.NoteRow
import com.aether.home.ui.components.SwitchRow
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import kotlinx.coroutines.launch

/** Dashboard-Werkzeuge (0.9): Schnell-Kacheln, Gäste-WLAN, NFC-Routine, Gastprofil, Mini-Memory. */
@Composable
internal fun ToolsSection() {
    val c = LocalAppContainer.current
    val s = rememberSettings()
    val scope = rememberCoroutineScope()
    val vm: AssistantViewModel = viewModel(factory = AssistantViewModel.factory(c))
    val routines by c.routines.routines.collectAsStateWithLifecycle()
    val facts by c.memory.facts.collectAsStateWithLifecycle()
    var ssid by remember(s.guestWifiSsid) { mutableStateOf(s.guestWifiSsid) }
    var pass by remember(s.guestWifiPassword) { mutableStateOf(s.guestWifiPassword) }
    var showPass by remember { mutableStateOf(false) }
    val hasNfc = remember { android.nfc.NfcAdapter.getDefaultAdapter(c.appContext) != null }

    AetherCard(title = "Dashboard-Werkzeuge", icon = Icons.Rounded.Dashboard) {
        SwitchRow(
            "Schnell-Kacheln anzeigen",
            s.dashboardTiles,
            { on -> scope.launch { c.settings.setDashboardTiles(on) } },
            subtitle = "Licht · Musik · Kamera · Fokus · Gäste-WLAN · Privatsphäre · Gast",
            icon = Icons.Rounded.Dashboard,
        )
        NoteRow("Fokus-Modus per Sprache: „Starte 25 Minuten Fokus-Modus“ – mit Countdown und „Nicht stören“ (Freigabe unter System nötig).", Icons.Rounded.Info)
    }

    AetherCard(title = "Gäste-WLAN", icon = Icons.Rounded.Wifi) {
        Text("„Zeig mir das Gäste-WLAN“ zeigt einen QR-Code, den Gäste mit der Handykamera scannen.", style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim)
        OutlinedTextField(ssid, { ssid = it }, label = { Text("Netzwerkname (SSID)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            pass, { pass = it },
            label = { Text("Passwort (leer = offenes Netz)") },
            singleLine = true,
            visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        SwitchRow("Verstecktes Netzwerk", s.guestWifiHidden, { on -> scope.launch { c.settings.setGuestWifi(s.guestWifiSsid, s.guestWifiPassword, on) } })
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            OutlinedButton(
                onClick = { scope.launch { c.settings.setGuestWifi(ssid.trim(), pass, s.guestWifiHidden) } },
                enabled = ssid.trim() != s.guestWifiSsid || pass != s.guestWifiPassword,
            ) { Text("Speichern") }
            TextButton(onClick = { showPass = !showPass }) { Text(if (showPass) "Verbergen" else "Anzeigen") }
            TextButton(onClick = { vm.showGuestWifi() }, enabled = s.guestWifiSsid.isNotBlank()) { Text("QR anzeigen") }
        }
        NoteRow("Nur fürs Gäste-WLAN gedacht – das Passwort liegt im App-Speicher und wird jedem gezeigt, der den QR öffnet.", Icons.Rounded.Info)
    }

    AetherCard(title = "NFC-Routine", icon = Icons.Rounded.Nfc) {
        if (!hasNfc) {
            NoteRow("Dieses Gerät hat kein NFC.", Icons.Rounded.Info)
        } else {
            Text(
                "Halte einen beliebigen NFC-Tag an das Gerät, während Aether offen ist – die gewählte Routine startet. " +
                    "Tags mit „aether://routine/<id>“ starten gezielt eine bestimmte Routine.",
                style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim,
            )
            RoutineChoice("Aus", s.nfcRoutineId.isBlank()) { scope.launch { c.settings.setNfcRoutine("") } }
            routines.filter { it.enabled }.forEach { r ->
                RoutineChoice(r.name, s.nfcRoutineId == r.id) { scope.launch { c.settings.setNfcRoutine(r.id) } }
            }
        }
    }

    AetherCard(title = "Gastprofil", icon = Icons.Rounded.PersonOutline) {
        SwitchRow(
            "Gastprofil",
            s.guestMode,
            { on -> vm.setGuestMode(on) },
            subtitle = "Sperrt Nachrichten, E-Mail, Kalender, Fotos, Fernsteuerung und Gemerktes. Beenden nur mit der Displaysperre des Geräts.",
            icon = Icons.Rounded.PersonOutline,
        )
    }

    AetherCard(title = "Mini-Memory", icon = Icons.Rounded.Memory) {
        Text(
            "„Merk dir, der Müll kommt dienstags“ · „Wann kommt der Müll?“ · „Vergiss den Müll“. Passwörter, PINs und Kontonummern werden nie gespeichert. " +
                "Gemerktes hilft auch der KI bei Antworten.",
            style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim,
        )
        if (s.guestMode || c.guestMode) {
            NoteRow("Im Gastprofil verborgen.", Icons.Rounded.VisibilityOff)
        } else if (facts.isEmpty()) {
            NoteRow("Noch nichts gemerkt.", Icons.Rounded.Info)
        } else {
            facts.forEach { f ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (f.label.isBlank()) f.value else "${f.label}: ${f.value}",
                        Modifier.weight(1f), color = AetherColors.Text, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = { c.memory.delete(f.key) }) { Icon(Icons.Rounded.Delete, contentDescription = "Löschen", tint = AetherColors.TextDim) }
                }
            }
            TextButton(onClick = { c.memory.clear() }) { Text("Alles vergessen") }
        }
    }
}

@Composable
private fun RoutineChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, color = AetherColors.Text, style = MaterialTheme.typography.bodyLarge)
    }
}
