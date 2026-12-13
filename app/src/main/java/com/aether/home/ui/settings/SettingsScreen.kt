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
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wallpaper
import com.aether.home.core.settings.ExperienceLevel
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.LevelSelector
import com.aether.home.ui.components.NoteRow
import com.aether.home.ui.theme.Spacing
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

private enum class SettingsSection(val label: String, val subtitle: String, val icon: ImageVector, val group: String) {
    CONTROL("Bedienung", "Umfang, Detailgrad, Automatisierung", Icons.Rounded.Tune, "Allgemein"),
    CONTENT("Standort & Inhalte", "Wetter-Ort, Nachrichten", Icons.Rounded.LocationOn, "Allgemein"),
    VOICE("Stimme", "Stimmpakete, Tempo, Vorlesen", Icons.Rounded.RecordVoiceOver, "Assistent"),
    ASSISTANT("Zuhören & Mikrofon", "Aktivierungswort, Aussprache, Mikrofontest", Icons.Rounded.Mic, "Assistent"),
    AI("KI", "Cloud-KI Cloud, lokale KI, Live-Gespräch, Kontext", Icons.Rounded.Psychology, "Assistent"),
    DASHBOARD("Dashboard-Modus", "Dauer-Hören, Autostart, Startbildschirm, Werkzeuge", Icons.Rounded.Dashboard, "Zuhause"),
    ALARM("Wecker", "Weckton, sanft lauter, Taschenlampe", Icons.Rounded.Alarm, "Zuhause"),
    ROUTINES("Routinen & Briefing", "Gute Nacht, Morgen-Update, Akku-Schutz", Icons.Rounded.Bolt, "Zuhause"),
    SCREENSAVER("Bildschirmschoner", "Karten & Wartezeit", Icons.Rounded.Wallpaper, "Zuhause"),
    LINK("Geräte & Fast Drop", "Handy und Aether Studio verbinden", Icons.Rounded.Wifi, "Zuhause"),
    CONNECTORS("Konnektoren", "Store, Updates, Quellen", Icons.Rounded.Extension, "Skills"),
    SYSTEM("Systemverwaltung", "Privatsphäre, Device Admin, Freigaben", Icons.Rounded.AdminPanelSettings, "System"),
    ENERGY("Energie", "Leistung, Ausgewogen, Akku sparen", Icons.Rounded.BatteryChargingFull, "System"),
    PERMISSIONS("Berechtigungen", "Freigaben verwalten", Icons.Rounded.Security, "System"),
    UPDATES("App-Updates", "Version & Auto-Update", Icons.Rounded.SystemUpdate, "System"),
    ACCOUNT("Konto", "AETHER-Konto und angemeldete Geräte", Icons.Rounded.Person, "System"),
    ABOUT("Rechtliches & Info", "Datenschutz, Version", Icons.Rounded.Info, "System"),
}

/** Einstellungen im Querformat: Navigation links, Inhalt rechts. */
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenLegal: () -> Unit, onOpenStore: () -> Unit) {
    var section by rememberSaveable { mutableStateOf(SettingsSection.CONTROL) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var compactDetail by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 680.dp
        val back = { if (compact && compactDetail) compactDetail = false else onBack() }
        BackHandler(onBack = back)
        val menu: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Zurück", tint = Color.White)
                    }
                    Text("Einstellungen", style = MaterialTheme.typography.headlineSmall)
                }
                Spacer(Modifier.size(Spacing.s))
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    label = { Text("Einstellung suchen") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Switch(checked = showAll, onCheckedChange = { showAll = it })
                    Text("Alle Einstellungen", Modifier.padding(start = 8.dp))
                }
                val essentials = setOf(SettingsSection.ASSISTANT, SettingsSection.VOICE, SettingsSection.CONTENT,
                    SettingsSection.SCREENSAVER, SettingsSection.LINK, SettingsSection.ROUTINES, SettingsSection.UPDATES,
                    SettingsSection.PERMISSIONS, SettingsSection.ACCOUNT)
                val sections = SettingsSection.entries.filter {
                    showAll || query.isNotBlank() || it in essentials || it == section
                }.filter {
                    "${it.label} ${it.subtitle} ${it.group}".contains(query.trim(), ignoreCase = true)
                }
                if (sections.isEmpty()) Text("Keine Einstellung gefunden.", Modifier.padding(12.dp))
                sections.groupBy { it.group }.forEach { (group, items) ->
                    Text(
                        group.uppercase(), style = MaterialTheme.typography.labelSmall, color = AetherColors.TextFaint,
                        modifier = Modifier.padding(start = 14.dp, top = Spacing.m, bottom = 4.dp),
                    )
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(AetherColors.Surface).padding(4.dp)) {
                        items.forEach { item ->
                            val selected = !compact && item == section
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) AetherColors.AccentDim.copy(alpha = 0.55f) else Color.Transparent)
                                    .clickable { section = item; compactDetail = true }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                com.aether.home.ui.components.IconBadge(item.icon, size = 32.dp, tint = if (selected) AetherColors.Accent else AetherColors.TextDim)
                                Spacer(Modifier.width(Spacing.m))
                                Column(Modifier.weight(1f)) {
                                    Text(item.label, style = MaterialTheme.typography.titleSmall, color = if (selected) AetherColors.Accent else AetherColors.Text)
                                    Text(item.subtitle, style = MaterialTheme.typography.labelSmall, color = AetherColors.TextDim, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                }
                                if (compact) Text("›", color = AetherColors.TextFaint, style = MaterialTheme.typography.titleLarge)
                            }
                        }
                    }
                }
                Spacer(Modifier.size(Spacing.l))
            }
        }
        val content: @Composable (Modifier) -> Unit = { modifier ->
            Surface(modifier, shape = RoundedCornerShape(24.dp), color = AetherColors.Background) {
                key(section) {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = if (compact) Spacing.l else Spacing.xl, vertical = Spacing.l),
                        verticalArrangement = Arrangement.spacedBy(Spacing.m),
                    ) {
                        if (compact) IconButton(onClick = back) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Zurück zu Einstellungen")
                        }
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(AetherColors.AccentDim.copy(alpha = 0.7f), AetherColors.Surface)))
                                .padding(horizontal = Spacing.l, vertical = Spacing.m),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            com.aether.home.ui.components.IconBadge(section.icon, size = 48.dp, tint = AetherColors.Accent)
                            Spacer(Modifier.width(Spacing.l))
                            Column {
                                Text(section.label, style = MaterialTheme.typography.headlineSmall, color = AetherColors.Text)
                                Text(section.subtitle, style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim)
                            }
                        }
                        when (section) {
                            SettingsSection.CONTROL -> ControlSection()
                            SettingsSection.CONNECTORS -> ConnectorSection(onOpenStore)
                            SettingsSection.UPDATES -> AppUpdateSection()
                            SettingsSection.ENERGY -> EnergySection()
                            SettingsSection.ASSISTANT -> AssistantSettingsSection()
                            SettingsSection.DASHBOARD -> { DashboardSection(); ToolsSection() }
                            SettingsSection.ALARM -> AlarmSection()
                            SettingsSection.ROUTINES -> RoutinesSection()
                            SettingsSection.LINK -> LinkSection()
                            SettingsSection.SYSTEM -> SystemSection()
                            SettingsSection.AI -> { CloudAiSection(); AiSection() }
                            SettingsSection.VOICE -> VoiceSection()
                            SettingsSection.SCREENSAVER -> ScreensaverSection()
                            SettingsSection.CONTENT -> ContentSection()
                            SettingsSection.PERMISSIONS -> PermissionsSection()
                            SettingsSection.ACCOUNT -> AccountSection()
                            SettingsSection.ABOUT -> AboutSection(onOpenLegal)
                        }
                    }
                }
            }
        }
        if (compact) {
            if (compactDetail) content(Modifier.fillMaxSize())
            else menu(Modifier.fillMaxSize().padding(Spacing.l))
        } else {
            Row(Modifier.fillMaxSize().padding(Spacing.l)) {
                menu(Modifier.width(272.dp).fillMaxHeight())
                Spacer(Modifier.width(Spacing.l))
                content(Modifier.weight(1f).fillMaxHeight())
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
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(AetherColors.Surface).padding(Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        rows.forEach { (k, v) ->
            Row {
                Text(k, color = AetherColors.TextDim, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(v, style = MaterialTheme.typography.bodyMedium)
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
    if (settings.experienceLevel.shows(ExperienceLevel.ADVANCED)) InfoTable(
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
    val settings = rememberSettings()
    val delays = listOf(0, 1, 2, 5, 10, 30)
    AetherCard(title = "Wartezeit bis zum Bildschirmschoner") {
        LevelSelector(
            delays, settings.screensaverDelayMin.takeIf { it in delays } ?: 0,
            { if (it == 0) "Automatisch" else "$it min" },
            { v -> c.appScope.launch { c.settings.setScreensaverDelay(v) } },
            description = { if (it == 0) "Richtet sich nach dem Energiemodus (aktuell ${profile.idleTimeoutMs / 1000} s)." else "Startet nach $it Minute(n) ohne Berührung." },
        )
    }
    Text(
        "Wechselt alle ${profile.screensaverRotationMs / 1000} s die Karte. Jeder Durchlauf mischt die Reihenfolge neu und variiert Layout, Akzentfarbe und Position leicht.",
        color = AetherColors.TextDim,
    )
    Button(onClick = { c.idle.showScreensaverNow() }) { Text("Jetzt starten") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreensaverTab.entries.forEach { tab ->
            com.aether.home.ui.components.StatusPill(tab.title, icon = if (tab.requiresNetwork) Icons.Rounded.Public else null, color = AetherColors.Text)
        }
    }
    NoteRow("Karten mit Globus-Symbol benötigen Online-Daten und werden offline übersprungen, solange nichts zwischengespeichert ist.", Icons.Rounded.Public)
    NightDisplayCard()
}

/** Display-Nachtmodus: abends aus, morgens von selbst wieder an. */
@Composable
private fun NightDisplayCard() {
    val c = LocalAppContainer.current
    val night by c.nightDisplay.state.collectAsStateWithLifecycle()
    val admin = remember(night) { c.nightDisplay.canTurnOff() }
    AetherCard(title = "Display nachts ausschalten") {
        SettingRow("Nach Zeitplan aus und wieder an", "Auch per Sprache: „Display aus“. Der Wecker schaltet das Display immer ein.") {
            androidx.compose.material3.Switch(checked = night.enabled, onCheckedChange = { v -> c.nightDisplay.update { it.copy(enabled = v) } })
        }
        var off by remember(night.off) { mutableStateOf(com.aether.home.core.display.NightDisplaySchedule.format(night.off)) }
        var on by remember(night.on) { mutableStateOf(com.aether.home.core.display.NightDisplaySchedule.format(night.on)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = off, onValueChange = { off = it.take(5) }, label = { Text("Aus um") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(value = on, onValueChange = { on = it.take(5) }, label = { Text("An um") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        val offT = com.aether.home.core.display.NightDisplaySchedule.parseTime(off)
        val onT = com.aether.home.core.display.NightDisplaySchedule.parseTime(on)
        if (offT != null && onT != null && (offT != night.off || onT != night.on)) {
            Button(onClick = { c.nightDisplay.update { it.copy(off = offT, on = onT) } }) { Text("Zeiten speichern") }
        } else if (offT == null || onT == null) {
            Text("Uhrzeit bitte als 22:30 eingeben.", color = AetherColors.TextDim)
        }
        if (!admin) NoteRow("Zum Ausschalten braucht Aether den Geräte-Administrator (Einstellungen → Berechtigungen).", Icons.Rounded.Public)
        if (c.nightDisplay.isSecureLock()) {
            Text("Mit PIN oder Muster bleibt das Gerät morgens gesperrt; Aether ist trotzdem über dem Sperrbildschirm zu sehen.", color = AetherColors.TextDim)
        }
    }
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

    if (!settings.experienceLevel.shows(ExperienceLevel.STANDARD)) return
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
