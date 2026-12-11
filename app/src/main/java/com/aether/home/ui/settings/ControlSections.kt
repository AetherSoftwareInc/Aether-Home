package com.aether.home.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.TipsAndUpdates
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.settings.AutomationLevel
import com.aether.home.core.settings.ConnectorUpdateMode
import com.aether.home.core.settings.DetailLevel
import com.aether.home.core.settings.ExperienceLevel
import com.aether.home.core.settings.Proactivity
import com.aether.home.core.settings.UpdateMode
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.LevelSelector
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.NoteRow
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import com.aether.home.update.UpdateState
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Feine Abstufungen statt nur „Simpel/Erweitert“ – vier unabhängige Achsen:
 * Umfang der Einstellungen, Detailgrad der Antworten, Proaktivität, Automatisierung.
 */
@Composable
internal fun ControlSection() {
    val c = LocalAppContainer.current
    val s = rememberSettings()

    AetherCard(title = "Umfang der Einstellungen", icon = Icons.Rounded.Tune) {
        LevelSelector(
            ExperienceLevel.entries, s.experienceLevel, { it.label },
            { v -> c.appScope.launch { c.settings.setExperienceLevel(v) } },
            description = { it.description },
        )
    }
    AetherCard(title = "Detailgrad der Antworten", icon = Icons.Rounded.Notes) {
        LevelSelector(
            DetailLevel.entries, s.detailLevel, { it.label },
            { v -> c.appScope.launch { c.settings.setDetailLevel(v) } },
            description = { it.description },
        )
    }
    AetherCard(title = "Verhalten", icon = Icons.Rounded.TipsAndUpdates) {
        LevelSelector(
            Proactivity.entries, s.proactivity, { it.label },
            { v -> c.appScope.launch { c.settings.setProactivity(v) } },
            description = { it.description },
        )
    }
    AetherCard(title = "Automatisierung von Befehlen", icon = Icons.Rounded.AutoMode) {
        LevelSelector(
            AutomationLevel.entries, s.automationLevel, { it.label },
            { v -> c.appScope.launch { c.settings.setAutomationLevel(v) } },
            description = { it.description },
        )
        NoteRow(
            "Nachrichten und E-Mails werden in jeder Stufe nur vorbereitet und erst nach deiner Bestätigung geöffnet – gesendet wird immer von dir in der Ziel-App.",
            Icons.Rounded.Info,
        )
    }
}

/** Auto-Updater der Haupt-App (GitHub Releases). */
@Composable
internal fun AppUpdateSection() {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val s = rememberSettings()
    val state by c.updater.state.collectAsStateWithLifecycle()

    AetherCard(highlighted = state is UpdateState.Available || state is UpdateState.ReadyToInstall) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            com.aether.home.ui.components.IconBadge(Icons.Rounded.SystemUpdate)
            Spacer(Modifier.width(Spacing.m))
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text("Installiert: ${c.updater.installedVersion}", style = MaterialTheme.typography.titleSmall)
                Text(
                    when (val st = state) {
                        UpdateState.Idle -> if (s.lastAppUpdateCheckMs > 0) "Zuletzt geprüft: ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(s.lastAppUpdateCheckMs))}" else "Noch nicht geprüft"
                        UpdateState.Checking -> "Suche nach Updates …"
                        is UpdateState.UpToDate -> "Aether ist aktuell."
                        is UpdateState.Available -> "Neue Version ${st.manifest.versionName} verfügbar"
                        is UpdateState.Downloading -> "Lädt Version ${st.manifest.versionName} …"
                        is UpdateState.ReadyToInstall -> "Version ${st.manifest.versionName} ist bereit zur Installation"
                        UpdateState.Finished -> "Fertig – Aether wurde aktualisiert."
                        is UpdateState.Installing -> "Installation läuft – bitte im Android-Dialog bestätigen"
                        is UpdateState.NeedsInstallPermission -> "Bitte erlauben, dass Aether Updates installieren darf"
                        is UpdateState.Error -> st.message
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state is UpdateState.Error) AetherColors.Warn else AetherColors.TextDim,
                )
            }
            if (state is UpdateState.Checking || state is UpdateState.Installing) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }
        (state as? UpdateState.Downloading)?.let { LinearProgressIndicator(progress = { it.progress }, modifier = Modifier.fillMaxWidth()) }
        (state as? UpdateState.Available)?.notes?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim, maxLines = 8) }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            when (val st = state) {
                is UpdateState.Available -> Button(onClick = c.updater::download) {
                    Icon(Icons.Rounded.CloudDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Herunterladen")
                }
                is UpdateState.ReadyToInstall -> Button(onClick = c.updater::install) {
                    Icon(Icons.Rounded.InstallMobile, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Jetzt installieren")
                }
                is UpdateState.NeedsInstallPermission -> {
                    Button(onClick = { context.startActivity(c.updater.installPermissionIntent()) }) { Text("Erlauben") }
                    OutlinedButton(onClick = c.updater::install) { Text("Erneut versuchen") }
                }
                UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Installing -> Unit
                else -> OutlinedButton(onClick = { c.appScope.launch { c.updater.check() } }) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Jetzt prüfen")
                }
            }
        }
    }
    AetherCard(title = "Automatische App-Updates") {
        Text("Aether prüft alle zwei Minuten. Wenn jemand da ist, fragt Aether vor dem Download. Im leeren Raum lädt es im Ruhemodus selbst. Die Installation startest du separat.")
        LevelSelector(UpdateMode.entries, s.appUpdateMode, { it.label }, { v -> c.appScope.launch { c.settings.setAppUpdateMode(v) } })
        NoteRow(
            "Quelle: GitHub-Releases des Projekts. Jede APK wird per SHA-256 geprüft; installiert wird immer erst nach deiner Bestätigung im Android-Dialog. Einstellungen bleiben bei Updates erhalten.",
            Icons.Rounded.CheckCircle, AetherColors.TextDim,
        )
        NoteRow(
            "Updates lassen sich nur über eine Version installieren, die mit demselben Schlüssel signiert ist. Test-Builds (Debug) und eigene Release-Builds sind nicht untereinander austauschbar.",
            Icons.Rounded.WarningAmber, AetherColors.TextDim,
        )
    }
}

/** Einstellungen für den Konnektoren-Store. */
@Composable
internal fun ConnectorSection(onOpenStore: () -> Unit) {
    val c = LocalAppContainer.current
    val s = rememberSettings()
    val installed by c.connectors.installed.collectAsStateWithLifecycle()
    val store by c.connectors.store.collectAsStateWithLifecycle()
    var url by rememberSaveable(s.storeUrlOverride) { mutableStateOf(s.storeUrlOverride) }

    AetherCard(highlighted = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            com.aether.home.ui.components.IconBadge(Icons.Rounded.Storefront)
            Spacer(Modifier.width(Spacing.m))
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text("${installed.size} installiert · ${installed.count { it.state.enabled }} aktiv", style = MaterialTheme.typography.titleSmall)
                val updates = store.items.count { it.updateAvailable }
                Text(if (updates > 0) "$updates Update(s) verfügbar" else "Alle Konnektoren sind aktuell", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
            }
            Button(onClick = onOpenStore) {
                Icon(Icons.Rounded.Extension, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Store öffnen")
            }
        }
    }
    AetherCard(title = "Konnektor-Updates") {
        LevelSelector(ConnectorUpdateMode.entries, s.connectorUpdateMode, { it.label }, { v -> c.appScope.launch { c.settings.setConnectorUpdateMode(v) } })
        NoteRow(
            "Aether liest bei einem Update das Manifest neu ein und erkennt neue Aktionen automatisch – dafür ist kein App-Update nötig.",
            Icons.Rounded.Info,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(enabled = !store.refreshing, onClick = { c.appScope.launch { c.connectors.updateAll() } }) {
                Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Jetzt aktualisieren")
            }
            if (store.refreshing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            store.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim) }
        }
    }
    if (s.experienceLevel.shows(ExperienceLevel.EXPERT)) {
        AetherCard(title = "Eigene Store-Quelle (Experte)") {
            Text("HTTPS-Adresse einer index.json. Leer = offizieller Store.", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
            OutlinedTextField(value = url, onValueChange = { url = it.trim() }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(
                enabled = (url.isEmpty() || url.startsWith("https://")) && url != s.storeUrlOverride,
                onClick = { c.appScope.launch { c.settings.setStoreUrlOverride(url); c.connectors.refreshCatalog() } },
            ) { Text("Übernehmen") }
        }
    }
}
