package com.aether.home.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Battery5Bar
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Balance
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aether.home.assistant.AssistantViewModel
import com.aether.home.core.power.PowerMode
import com.aether.home.data.content.WeatherCodes
import com.aether.home.data.network.userMessage
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.AetherIcons
import com.aether.home.ui.components.Badge
import com.aether.home.ui.components.IconBadge
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.LocalPowerProfile
import com.aether.home.ui.components.PlaceholderNote
import com.aether.home.ui.components.StatusPill
import com.aether.home.ui.components.rememberNow
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import com.aether.home.update.UpdateState
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)
private val WD: DateTimeFormatter = DateTimeFormatter.ofPattern("EE", Locale.GERMAN)

/**
 * Hauptbildschirm im Querformat:
 *  ┌ Statusleiste (Menü links · Status-Pills · Uhr rechts) ─────────────────────────┐
 *  │ Assistent (Chat, Mikrofon, Bestätigungen)   │ Wetter │ Timer & Listen · Nachrichten │ Store/Schoner │
 *  └─────────────────────────────────────────────┴────────────────────────────────────┘
 */
@Composable
fun CommandCenterScreen(onOpenSettings: () -> Unit, onOpenLegal: () -> Unit, onOpenStore: (String?) -> Unit, onOpenHousehold: () -> Unit, onOpenRadio: () -> Unit, onOpenFastDrop: () -> Unit) {
    val c = LocalAppContainer.current
    val vm: AssistantViewModel = viewModel(factory = AssistantViewModel.factory(c))
    val online by c.connectivity.isOnline.collectAsStateWithLifecycle()
    val tilesOn by remember { c.settings.settings.map { it.dashboardTiles } }.collectAsStateWithLifecycle(initialValue = false)
    val config = LocalConfiguration.current
    val mode by remember { c.settings.settings.map { it.deviceMode } }.collectAsStateWithLifecycle(initialValue = null)
    if (mode == com.aether.home.core.ai.DeviceMode.STATIONARY) {
        val presentation by c.studio.workspace.presentation.collectAsStateWithLifecycle()
        presentation?.let {
            com.aether.home.studio.StudioPresentation(c, it)
            return
        }
        val studioTheme by c.studio.theme.collectAsStateWithLifecycle()
        if (studioTheme != null) {
            com.aether.home.studio.StudioDashboard(c, vm, studioTheme!!, onOpenSettings, onOpenRadio, onOpenHousehold, onOpenFastDrop)
            return
        }
        StationaryDashboard(
            vm = vm,
            header = { StatusStrip(onOpenSettings, onOpenLegal, { onOpenStore(null) }, compact = true, showClock = false) },
            onOpenStore = onOpenStore, onOpenHousehold = onOpenHousehold,
            onOpenRadio = onOpenRadio, onOpenFastDrop = onOpenFastDrop,
            extraShortcuts = if (tilesOn) ({ QuickTilesRow(c, vm, scrollable = true) }) else null,
        )
        return
    }

    // Hochformat (Handy im Mobil-Modus): einspaltig – Kacheln als Wischleiste oben, Chat darunter, Schnellbuttons unten.
    if (config.screenWidthDp < config.screenHeightDp) {
        Column(Modifier.fillMaxSize().padding(horizontal = Spacing.m, vertical = Spacing.s)) {
            StatusStrip(onOpenSettings = onOpenSettings, onOpenLegal = onOpenLegal, onOpenStore = { onOpenStore(null) }, compact = true)
            if (!online) OfflineBanner()
            Row(
                Modifier.fillMaxWidth().height(184.dp).padding(top = Spacing.s).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                WeatherTile(Modifier.width(280.dp).fillMaxHeight())
                HouseholdTile(Modifier.width(220.dp).fillMaxHeight(), onOpen = onOpenHousehold)
                NewsTile(Modifier.width(260.dp).fillMaxHeight())
                NowPlayingTile(Modifier.width(260.dp).fillMaxHeight(), onOpenRadio = onOpenRadio)
                StoreTile(Modifier.width(200.dp).fillMaxHeight()) { onOpenStore(null) }
            }
            AssistantPanel(vm, Modifier.weight(1f).fillMaxWidth().padding(top = Spacing.m), onOpenConnector = onOpenStore)
            if (tilesOn) QuickTilesRow(c, vm, Modifier.padding(top = Spacing.s), scrollable = true)
        }
        return
    }

    // Handy quer (wenig Höhe): aufgeräumt – Chat links, Kacheln rechts untereinander zum Scrollen in voller Größe,
    // statt alles auf eine Bildschirmhöhe zu quetschen. Statuspillen weg, Schnellbuttons als Wischleiste.
    if (config.screenHeightDp < 480) {
        Column(Modifier.fillMaxSize().padding(horizontal = Spacing.l, vertical = Spacing.s)) {
            StatusStrip(onOpenSettings = onOpenSettings, onOpenLegal = onOpenLegal, onOpenStore = { onOpenStore(null) }, compact = true)
            if (!online) OfflineBanner()
            Row(
                Modifier.weight(1f).fillMaxWidth().padding(top = Spacing.s),
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                AssistantPanel(vm, Modifier.weight(1.25f).fillMaxHeight(), onOpenConnector = onOpenStore)
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    WeatherTile(Modifier.fillMaxWidth().height(170.dp))
                    HouseholdTile(Modifier.fillMaxWidth().height(140.dp), onOpen = onOpenHousehold)
                    NowPlayingTile(Modifier.fillMaxWidth().height(130.dp), onOpenRadio = onOpenRadio)
                    NewsTile(Modifier.fillMaxWidth().height(150.dp))
                    StoreTile(Modifier.fillMaxWidth().height(96.dp)) { onOpenStore(null) }
                }
            }
            if (tilesOn) QuickTilesRow(c, vm, Modifier.padding(top = Spacing.s), scrollable = true)
        }
        return
    }

    Column(Modifier.fillMaxSize().padding(horizontal = Spacing.xl, vertical = Spacing.m)) {
        StatusStrip(onOpenSettings = onOpenSettings, onOpenLegal = onOpenLegal, onOpenStore = { onOpenStore(null) })
        if (!online) OfflineBanner()
        Row(
            Modifier.weight(1f).fillMaxWidth().padding(top = Spacing.m),
            horizontalArrangement = Arrangement.spacedBy(Spacing.l),
        ) {
            AssistantPanel(vm, Modifier.weight(1.3f).fillMaxHeight(), onOpenConnector = onOpenStore)
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                WeatherTile(Modifier.weight(0.9f).fillMaxWidth())
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    HouseholdTile(Modifier.weight(1.1f).fillMaxHeight(), onOpen = onOpenHousehold)
                    NewsTile(Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(0.75f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    NowPlayingTile(Modifier.weight(1.7f).fillMaxHeight(), onOpenRadio = onOpenRadio)
                    StoreTile(Modifier.weight(1f).fillMaxHeight()) { onOpenStore(null) }
                }
            }
        }
        if (tilesOn) QuickTilesRow(c, vm, Modifier.padding(top = Spacing.s))
    }
}

@Composable
private fun StatusStrip(onOpenSettings: () -> Unit, onOpenLegal: () -> Unit, onOpenStore: () -> Unit, compact: Boolean = false, showClock: Boolean = true) {
    val c = LocalAppContainer.current
    val profile = LocalPowerProfile.current
    val online by c.connectivity.isOnline.collectAsStateWithLifecycle()
    val status by c.systemStatus.status.collectAsStateWithLifecycle()
    val presence by c.presence.ui.collectAsStateWithLifecycle()
    val update by c.updater.state.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }
    var dropOpen by remember { mutableStateOf(false) }
    val privacy by remember { c.settings.settings.map { it.privacyMode } }.collectAsStateWithLifecycle(initialValue = false)
    val vm: AssistantViewModel = viewModel(factory = AssistantViewModel.factory(c))

    if (dropOpen) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { dropOpen = false },
            title = { Text("Intercom & Aether Fast Drop") },
            text = {
                Column(
                    Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.m),
                ) { com.aether.home.ui.settings.LinkSectionPublic() }
            },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { dropOpen = false }) { Text("Schließen") } },
        )
    }

    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            // Helles, kontrastreiches Menü-Icon (weiß auf hellem Kreis + Rand) – auch aus Entfernung gut sichtbar.
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier
                    .size(48.dp)
                    .background(Color.White.copy(alpha = 0.16f), CircleShape)
                    .border(1.5.dp, Color.White.copy(alpha = 0.85f), CircleShape),
            ) {
                Icon(Icons.Rounded.Menu, contentDescription = "Menü öffnen", tint = Color.White, modifier = Modifier.size(28.dp))
            }
            if (menuOpen) QuickMenu(onDismiss = { menuOpen = false }) {
                MenuGroup("Zuhause")
                MenuItem("Einstellungen", Icons.Rounded.Settings) { menuOpen = false; onOpenSettings() }
                MenuItem("Konnektoren-Store", Icons.Rounded.Extension) { menuOpen = false; onOpenStore() }
                MenuGroup("Medien")
                MenuItem("Kamera", Icons.Rounded.PhotoCamera) { menuOpen = false; c.bridge.emit(com.aether.home.system.UiEvent.OPEN_CAMERA) }
                MenuItem("Aethers Fotos", Icons.Rounded.PhotoLibrary) { menuOpen = false; c.bridge.emit(com.aether.home.system.UiEvent.OPEN_GALLERY) }
                MenuGroup("Geräte")
                MenuItem("Betriebsmodus: stationär / mobil", Icons.Rounded.Devices) { menuOpen = false; c.deviceMode.chooserRequested.value = true }
                MenuItem("Intercom & Aether Fast Drop", Icons.Rounded.Share) { menuOpen = false; dropOpen = true }
                MenuGroup("System")
                MenuItem(if (privacy) "Privatsphäre beenden" else "Privatsphäre an (Mikro & Kamera aus)", Icons.Rounded.MicOff) { menuOpen = false; vm.setPrivacy(!privacy) }
                MenuItem("Bildschirmschoner starten", Icons.Rounded.Wallpaper) { menuOpen = false; c.idle.showScreensaverNow() }
                MenuItem("Ruhemodus", Icons.Rounded.Bedtime) { menuOpen = false; c.presence.sleepNow() }
                MenuItem("Inhalte aktualisieren", Icons.Rounded.Refresh) {
                    menuOpen = false
                    c.appScope.launch { c.weather.refresh(force = true); c.news.refresh(force = true) }
                }
                MenuItem("Nutzungsregeln & Datenschutz", Icons.Rounded.Gavel) { menuOpen = false; onOpenLegal() }
            }
        }
        Spacer(Modifier.width(Spacing.l))
        Column {
            Text("AETHER", style = MaterialTheme.typography.titleMedium, letterSpacing = 6.sp, color = AetherColors.Accent)
            if (showClock) {
                val now by rememberNow(showSeconds = false)
                Text(now.format(DAY), style = MaterialTheme.typography.labelMedium, color = AetherColors.TextDim)
            }
        }
        Spacer(Modifier.weight(1f))

        if (!compact) Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            if (update is UpdateState.Available || update is UpdateState.ReadyToInstall) {
                StatusPill("Update", Icons.Rounded.SystemUpdate, AetherColors.Accent2)
            }
            if (presence.running) {
                StatusPill(if (presence.present) "Anwesend" else "Niemand da", Icons.Rounded.Sensors, if (presence.present) AetherColors.Ok else AetherColors.TextDim)
            }
            StatusPill(
                profile.mode.label,
                when (profile.mode) { PowerMode.PERFORMANCE -> Icons.Rounded.Bolt; PowerMode.BALANCED -> Icons.Rounded.Balance; PowerMode.ECO -> Icons.Rounded.Eco },
            )
            StatusPill(if (online) "Online" else "Offline", if (online) Icons.Rounded.Wifi else Icons.Rounded.CloudOff, if (online) AetherColors.Ok else AetherColors.Warn)
            status.batteryPercent?.let { StatusPill("$it %", if (status.charging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.Battery5Bar) }
        }
        Spacer(Modifier.width(Spacing.m))
        // Prominenter Privatsphäre-Knopf: rot = Mikrofon & Kamera sind aus.
        IconButton(
            onClick = { vm.setPrivacy(!privacy) },
            modifier = Modifier
                .size(48.dp)
                .background(if (privacy) AetherColors.Danger else Color.White.copy(alpha = 0.10f), CircleShape)
                .border(1.5.dp, if (privacy) AetherColors.Danger else Color.White.copy(alpha = 0.5f), CircleShape),
        ) {
            Icon(
                if (privacy) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                contentDescription = if (privacy) "Privatsphäre beenden" else "Privatsphäre einschalten",
                tint = if (privacy) AetherColors.Background else Color.White,
                modifier = Modifier.size(26.dp),
            )
        }
        Spacer(Modifier.width(if (compact) Spacing.m else Spacing.l))
        if (showClock) Clock(compact)
    }
}

@Composable
private fun MenuItem(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    androidx.compose.material3.Surface(
        onClick = onClick, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp), color = AetherColors.SurfaceHigh,
    ) {
        Row(
            Modifier.heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(icon, size = 34.dp, tint = AetherColors.Accent)
            Spacer(Modifier.width(12.dp))
            Text(text, style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun QuickMenu(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Schnellzugriff") },
        text = {
            Column(
                Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) { content() }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
        containerColor = AetherColors.Surface,
    )
}

@Composable
private fun MenuGroup(label: String) {
    Text(label, color = AetherColors.Accent2, style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun Clock(compact: Boolean = false) {
    val now by rememberNow(showSeconds = false)
    Text(now.format(HM), style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium)
}

@Composable
private fun OfflineBanner() {
    val c = LocalAppContainer.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(AetherColors.Warn.copy(alpha = 0.08f))
            .border(1.dp, AetherColors.Warn.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .padding(horizontal = Spacing.l, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.CloudOff, null, tint = AetherColors.Warn, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(Spacing.m))
        Text(
            "Offline – lokale Funktionen laufen weiter, Online-Inhalte werden bei Verbindung automatisch aktualisiert.",
            color = AetherColors.Warn,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { c.appScope.launch { c.weather.refresh(force = true); c.news.refresh(force = true) } }) {
            Text("Erneut versuchen")
        }
    }
}

@Composable
private fun WeatherTile(modifier: Modifier) {
    val c = LocalAppContainer.current
    val state by c.weather.state.collectAsStateWithLifecycle()
    AetherCard(modifier, title = "Wetter", icon = Icons.Rounded.WbSunny, onClick = { c.appScope.launch { c.weather.refresh(force = true) } }) {
        val w = state.data
        when {
            w != null -> {
                val look = WeatherCodes.describe(w.code)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(AetherIcons.weather(look.kind), contentDescription = look.text, tint = AetherColors.Accent, modifier = Modifier.size(52.dp))
                    Spacer(Modifier.width(Spacing.l))
                    Column(Modifier.weight(1f)) {
                        Text("${w.temperatureC.roundToInt()}°", style = MaterialTheme.typography.displaySmall)
                        Text("${look.text} · ${w.place}", color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), modifier = Modifier.fillMaxWidth()) {
                    w.daily.drop(1).take(4).forEach { d ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(d.date.format(WD), style = MaterialTheme.typography.labelMedium, color = AetherColors.TextDim)
                            Icon(AetherIcons.weather(WeatherCodes.describe(d.code).kind), null, tint = AetherColors.TextDim, modifier = Modifier.size(20.dp))
                            Text("${d.maxC.roundToInt()}° ${d.minC.roundToInt()}°", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                state.error?.let {
                    Text("${it.userMessage()} · Stand ${HM.format(Instant.ofEpochMilli(state.fetchedAtMs).atZone(ZoneId.systemDefault()))}", color = AetherColors.Warn, style = MaterialTheme.typography.bodySmall)
                }
            }
            state.loading -> CircularProgressIndicator(Modifier.size(28.dp))
            state.error != null -> Text("${state.error?.userMessage()} – tippen zum Wiederholen", color = AetherColors.Warn)
            else -> Text("Wird geladen …", color = AetherColors.TextDim)
        }
    }
}

@Composable
private fun NewsTile(modifier: Modifier) {
    val c = LocalAppContainer.current
    val state by c.news.state.collectAsStateWithLifecycle()
    AetherCard(modifier, title = "Nachrichten", icon = Icons.Rounded.Newspaper, onClick = { c.appScope.launch { c.news.refresh(force = true) } }) {
        val items = state.data
        when {
            !items.isNullOrEmpty() -> items.take(3).forEach { h ->
                Row {
                    Box(Modifier.padding(top = 8.dp).size(5.dp).background(AetherColors.Accent, CircleShape))
                    Spacer(Modifier.width(Spacing.s))
                    Text(h.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                }
            }
            state.loading -> CircularProgressIndicator(Modifier.size(28.dp))
            state.error != null -> Text("${state.error?.userMessage()} – tippen zum Wiederholen", color = AetherColors.Warn)
            else -> PlaceholderNote("Nachrichtenquelle in Einstellungen → Standort & Inhalte festlegen.")
        }
    }
}

@Composable
private fun StoreTile(modifier: Modifier, onClick: () -> Unit) {
    val c = LocalAppContainer.current
    val installed by c.connectors.installed.collectAsStateWithLifecycle()
    val store by c.connectors.store.collectAsStateWithLifecycle()
    val updates = store.items.count { it.updateAvailable }
    val newActions = installed.sumOf { it.state.newActions.size }
    AetherCard(modifier, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.Extension, size = 38.dp)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text("Konnektoren", style = MaterialTheme.typography.titleSmall)
                Text("${installed.size} installiert", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (updates > 0) Badge("$updates Update", AetherColors.Accent2)
            if (newActions > 0) Badge("$newActions neu", AetherColors.Warn)
            if (updates == 0 && newActions == 0) Badge("Store öffnen", AetherColors.Accent)
        }
    }
}

@Composable
private fun QuickTile(modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    AetherCard(modifier, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, size = 38.dp, tint = AetherColors.Accent2)
            Spacer(Modifier.width(Spacing.m))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
            }
        }
    }
}
