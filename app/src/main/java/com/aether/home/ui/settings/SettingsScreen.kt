@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.aether.home.ui.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.BuildConfig
import com.aether.home.core.power.PowerChoice
import com.aether.home.core.screensaver.ScreensaverTab
import com.aether.home.data.AppSettings
import com.aether.home.data.DEFAULT_NEWS_FEED
import com.aether.home.data.network.userMessage
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.LocalPowerProfile
import com.aether.home.ui.theme.AetherColors
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private enum class SettingsSection(val label: String, val icon: ImageVector) {
    ENERGY("Energie", Icons.Default.Settings),
    ASSISTANT("Assistent & Wake-Word", Icons.Default.Face),
    VOICE("Stimme", Icons.Default.PlayArrow),
    SCREENSAVER("Bildschirmschoner", Icons.Default.Star),
    CONTENT("Standort & Inhalte", Icons.Default.LocationOn),
    PERMISSIONS("Berechtigungen", Icons.Default.Lock),
    ABOUT("Rechtliches & Info", Icons.Default.Info),
}

/** Einstellungen im Querformat: Navigation links, Inhalt rechts. */
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenLegal: () -> Unit) {
    BackHandler(onBack = onBack)
    var section by rememberSaveable { mutableStateOf(SettingsSection.ENERGY) }

    Row(Modifier.fillMaxSize().padding(16.dp)) {
        Column(Modifier.width(250.dp).fillMaxHeight().verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück", tint = Color.White)
                }
                Text("Einstellungen", style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.size(8.dp))
            SettingsSection.entries.forEach { s ->
                val selected = s == section
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) AetherColors.Accent.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { section = s }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(s.icon, null, tint = if (selected) AetherColors.Accent else AetherColors.TextDim, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(s.label, color = if (selected) AetherColors.Text else AetherColors.TextDim)
                }
            }
        }
        Spacer(Modifier.width(16.dp))
        Surface(Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface) {
            key(section) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(section.label, style = MaterialTheme.typography.headlineSmall)
                    when (section) {
                        SettingsSection.ENERGY -> EnergySection()
                        SettingsSection.ASSISTANT -> AssistantSettingsSection()
                        SettingsSection.VOICE -> VoiceSection()
                        SettingsSection.SCREENSAVER -> ScreensaverSection()
                        SettingsSection.CONTENT -> ContentSection()
                        SettingsSection.PERMISSIONS -> PermissionsSection()
                        SettingsSection.ABOUT -> AboutSection(onOpenLegal)
                    }
                }
            }
        }
    }
}

@Composable
internal fun rememberSettings(): AppSettings {
    val c = LocalAppContainer.current
    val s by c.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    return s
}

@Composable
internal fun SettingRow(title: String, subtitle: String? = null, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim) }
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

@Composable
internal fun InfoTable(rows: List<Pair<String, String>>) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AetherColors.SurfaceHigh).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEach { (k, v) ->
            Row {
                Text(k, color = AetherColors.TextDim, modifier = Modifier.weight(1f))
                Text(v)
            }
        }
    }
}

@Composable
private fun EnergySection() {
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val settings = rememberSettings()
    val profile = LocalPowerProfile.current
    val status by c.systemStatus.status.collectAsStateWithLifecycle()

    Text(
        "„Automatisch“ wechselt bei aktivem System-Energiesparmodus oder Akku ≤ 20 % in „Akku sparen“ " +
            "und am Netzteil in „Leistung“. Eine feste Wahl hat immer Vorrang.",
        color = AetherColors.TextDim,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PowerChoice.entries.forEach { choice ->
            FilterChip(
                selected = settings.powerChoice == choice,
                onClick = { scope.launch { c.settings.setPowerChoice(choice) } },
                label = { Text(choice.label) },
            )
        }
    }
    InfoTable(
        listOf(
            "Aktiver Modus" to profile.mode.label,
            "Animationen" to if (profile.animationsEnabled) "an (${(profile.animationScale * 100).roundToInt()} %)" else "aus",
            "Bildschirmschoner nach" to "${profile.idleTimeoutMs / 1000} s Inaktivität",
            "Kartenwechsel" to "alle ${profile.screensaverRotationMs / 1000} s",
            "Online-Inhalte aktualisieren" to "alle ${profile.contentRefreshMs / 60_000} min",
            "Wake-Word dauerhaft aktiv" to if (profile.wakeWordAlwaysOn) "ja" else "nein (Push-to-Talk)",
            "Display bleibt an" to if (profile.keepScreenOn) "ja" else "nein",
            "Akku" to (status.batteryPercent?.let { "$it %" } ?: "–") + if (status.charging) " · lädt" else "",
        ),
    )
}

@Composable
private fun ScreensaverSection() {
    val c = LocalAppContainer.current
    val profile = LocalPowerProfile.current
    Text(
        "Startet nach ${profile.idleTimeoutMs / 1000} s ohne Berührung und wechselt alle ${profile.screensaverRotationMs / 1000} s die Karte. " +
            "Jeder Durchlauf mischt die Reihenfolge neu und variiert Layout, Akzentfarbe und Position leicht.",
        color = AetherColors.TextDim,
    )
    Button(onClick = { c.idle.showScreensaverNow() }) { Text("Jetzt starten") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreensaverTab.entries.forEach { tab ->
            Text(
                tab.title + if (tab.requiresNetwork) " 🌐" else "",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(AetherColors.SurfaceHigh).padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
    Text("🌐 = benötigt Online-Daten (wird offline übersprungen, solange nichts zwischengespeichert ist)", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
}

private data class Place(val name: String, val lat: Double, val lon: Double)

private val PLACES = listOf(
    Place("Berlin", 52.52, 13.41), Place("Hamburg", 53.55, 9.99), Place("München", 48.14, 11.58),
    Place("Köln", 50.94, 6.96), Place("Frankfurt", 50.11, 8.68), Place("Wien", 48.21, 16.37), Place("Zürich", 47.37, 8.54),
)

@Composable
private fun ContentSection() {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val settings = rememberSettings()
    val weather by c.weather.state.collectAsStateWithLifecycle()
    var feed by rememberSaveable(settings.newsFeedUrl) { mutableStateOf(settings.newsFeedUrl) }
    var locationMessage by remember { mutableStateOf<String?>(null) }

    fun applyPlace(name: String, lat: Double, lon: Double) {
        c.appScope.launch {
            c.settings.setLocation(lat, lon, name)
            c.weather.refresh(force = true)
        }
    }

    fun useDeviceLocation() {
        val loc = lastKnownCoarseLocation(context)
        if (loc == null) {
            locationMessage = "Kein Standort verfügbar – bitte eine Stadt wählen."
        } else {
            // Auf 2 Nachkommastellen (~1 km) runden: genug für Wetter, schont die Privatsphäre.
            val lat = (loc.latitude * 100).roundToInt() / 100.0
            val lon = (loc.longitude * 100).roundToInt() / 100.0
            applyPlace("Mein Standort", lat, lon)
            locationMessage = "Standort übernommen (gerundet: $lat, $lon)."
        }
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            useDeviceLocation()
        } else {
            locationMessage = "Ohne Freigabe bitte eine Stadt manuell wählen."
        }
    }

    Text("Ort für das Wetter: ${settings.placeName}", style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PLACES.forEach { p ->
            FilterChip(selected = settings.placeName == p.name, onClick = { applyPlace(p.name, p.lat, p.lon) }, label = { Text(p.name) })
        }
    }
    OutlinedButton(onClick = {
        if (hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)) useDeviceLocation()
        else locationPermission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
    }) { Text("Ungefähren Gerätestandort verwenden") }
    locationMessage?.let { Text(it, color = AetherColors.TextDim) }
    weather.error?.let { Text("Wetter: ${it.userMessage()}", color = AetherColors.Warn) }

    Spacer(Modifier.size(6.dp))
    Text("Nachrichtenquelle (RSS/Atom, nur HTTPS)", style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(value = feed, onValueChange = { feed = it.trim() }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            enabled = feed.startsWith("https://") && feed != settings.newsFeedUrl,
            onClick = { c.appScope.launch { c.settings.setNewsFeedUrl(feed); c.news.refresh(force = true) } },
        ) { Text("Übernehmen") }
        OutlinedButton(onClick = { feed = DEFAULT_NEWS_FEED }) { Text("Standard") }
    }
}

@Composable
private fun AboutSection(onOpenLegal: () -> Unit) {
    InfoTable(
        listOf(
            "Version" to BuildConfig.VERSION_NAME,
            "Tracking / Werbung" to "keine",
            "Cloud-Backup" to "deaktiviert",
            "Datenspeicherung" to "nur lokal auf dem Gerät",
        ),
    )
    Button(onClick = onOpenLegal) { Text("Nutzungsregeln, Datenschutz & Impressum") }
    Text(
        "Alle lokalen Daten löschst du über Android-Einstellungen → Apps → Aether Home → Speicher → Daten löschen.",
        color = AetherColors.TextDim,
    )
}

internal fun hasPermission(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission") // wird vorher geprüft
private fun lastKnownCoarseLocation(context: Context): Location? {
    if (!hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)) return null
    val lm = context.getSystemService(LocationManager::class.java) ?: return null
    return listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }
}
