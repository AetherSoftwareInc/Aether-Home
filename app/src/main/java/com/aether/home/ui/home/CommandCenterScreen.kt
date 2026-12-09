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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aether.home.assistant.AssistantViewModel
import com.aether.home.data.content.WeatherCodes
import com.aether.home.data.network.userMessage
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.LocalPowerProfile
import com.aether.home.ui.components.PlaceholderNote
import com.aether.home.ui.components.Tile
import com.aether.home.ui.components.rememberNow
import com.aether.home.ui.theme.AetherColors
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * Hauptbildschirm im Querformat:
 *  ┌ Statusleiste (Menü-Icon links, Uhr/Netz/Energie/Akku rechts) ──────────────┐
 *  │ Assistent-Panel (Chat + Mikrofon)          │ Wetter │ Nachrichten │ Aktionen │
 *  └─────────────────────────────────────────────┴───────────────────────────────┘
 */
@Composable
fun CommandCenterScreen(onOpenSettings: () -> Unit, onOpenLegal: () -> Unit) {
    val c = LocalAppContainer.current
    val vm: AssistantViewModel = viewModel(factory = AssistantViewModel.factory(c))
    val online by c.connectivity.isOnline.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 10.dp)) {
        StatusStrip(
            onOpenSettings = onOpenSettings,
            onOpenLegal = onOpenLegal,
            onStartScreensaver = { c.idle.showScreensaverNow() },
        )
        if (!online) OfflineBanner()
        Row(
            Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AssistantPanel(vm, Modifier.weight(1.35f).fillMaxHeight())
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                WeatherTile(Modifier.weight(1f).fillMaxWidth())
                NewsTile(Modifier.weight(1.1f).fillMaxWidth())
                Row(Modifier.weight(0.7f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Tile(Modifier.weight(1f).fillMaxHeight(), title = "Bildschirmschoner", onClick = { c.idle.showScreensaverNow() }) {
                        Text("20 Karten · jetzt starten", color = AetherColors.TextDim)
                    }
                    Tile(Modifier.weight(1f).fillMaxHeight(), title = "Module") {
                        // PLATZHALTER: Mini-Apps / Smart-Home / Medien als weitere Compose-Screens einhängen.
                        Text("Smart-Home, Medien … (Platzhalter)", color = AetherColors.TextDim, maxLines = 2)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusStrip(onOpenSettings: () -> Unit, onOpenLegal: () -> Unit, onStartScreensaver: () -> Unit) {
    val c = LocalAppContainer.current
    val profile = LocalPowerProfile.current
    val online by c.connectivity.isOnline.collectAsStateWithLifecycle()
    val status by c.systemStatus.status.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }

    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            // Helles, kontrastreiches Menü-Icon (weiß auf hellem Kreis + Rand) – auch aus Entfernung gut sichtbar.
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier
                    .size(48.dp)
                    .background(Color.White.copy(alpha = 0.16f), CircleShape)
                    .border(1.5.dp, Color.White.copy(alpha = 0.85f), CircleShape),
            ) {
                Icon(Icons.Default.Menu, contentDescription = "Menü öffnen", tint = Color.White, modifier = Modifier.size(28.dp))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Einstellungen") },
                    leadingIcon = { Icon(Icons.Default.Settings, null) },
                    onClick = { menuOpen = false; onOpenSettings() },
                )
                DropdownMenuItem(
                    text = { Text("Bildschirmschoner starten") },
                    leadingIcon = { Icon(Icons.Default.Star, null) },
                    onClick = { menuOpen = false; onStartScreensaver() },
                )
                DropdownMenuItem(
                    text = { Text("Inhalte aktualisieren") },
                    leadingIcon = { Icon(Icons.Default.Refresh, null) },
                    onClick = {
                        menuOpen = false
                        c.appScope.launch { c.weather.refresh(force = true); c.news.refresh(force = true) }
                    },
                )
                DropdownMenuItem(
                    text = { Text("Nutzungsregeln & Datenschutz") },
                    leadingIcon = { Icon(Icons.Default.Info, null) },
                    onClick = { menuOpen = false; onOpenLegal() },
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Text("AETHER", style = MaterialTheme.typography.titleMedium, letterSpacing = 5.sp, color = AetherColors.Accent)
        Spacer(Modifier.weight(1f))

        StatusChip(profile.mode.label)
        Spacer(Modifier.width(10.dp))
        StatusChip(if (online) "● Online" else "○ Offline", color = if (online) AetherColors.Ok else AetherColors.Warn)
        Spacer(Modifier.width(10.dp))
        status.batteryPercent?.let { StatusChip("${if (status.charging) "⚡" else "🔋"} $it %") }
        Spacer(Modifier.width(14.dp))
        Clock()
    }
}

@Composable
private fun Clock() {
    val now by rememberNow(showSeconds = false)
    Text(now.format(HM), style = MaterialTheme.typography.headlineSmall)
}

@Composable
private fun StatusChip(text: String, color: Color = AetherColors.TextDim) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(AetherColors.Surface)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun OfflineBanner() {
    val c = LocalAppContainer.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(AetherColors.Warn.copy(alpha = 0.12f))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
    Tile(modifier, title = "Wetter", onClick = { c.appScope.launch { c.weather.refresh(force = true) } }) {
        val w = state.data
        when {
            w != null -> {
                val look = WeatherCodes.describe(w.code)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(look.emoji, fontSize = 40.sp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("${w.temperatureC.roundToInt()}°", style = MaterialTheme.typography.displaySmall)
                        Text("${look.text} · ${w.place}", color = AetherColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    Tile(modifier, title = "Nachrichten", onClick = { c.appScope.launch { c.news.refresh(force = true) } }) {
        val items = state.data
        when {
            !items.isNullOrEmpty() -> items.take(3).forEach { h ->
                Text("• ${h.title}", maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            }
            state.loading -> CircularProgressIndicator(Modifier.size(28.dp))
            state.error != null -> Text("${state.error?.userMessage()} – tippen zum Wiederholen", color = AetherColors.Warn)
            else -> PlaceholderNote("Nachrichtenquelle in Einstellungen → Standort & Inhalte festlegen.")
        }
    }
}

