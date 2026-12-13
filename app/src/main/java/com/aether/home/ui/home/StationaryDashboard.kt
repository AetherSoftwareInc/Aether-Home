package com.aether.home.ui.home

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.KeyboardVoice
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.assistant.AssistantStatus
import com.aether.home.assistant.AssistantViewModel
import com.aether.home.assistant.ChatMessage
import com.aether.home.core.household.Durations
import com.aether.home.data.content.WeatherCodes
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.rememberNow
import com.aether.home.ui.theme.AetherColors
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.map

private val DASH_TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DASH_DATE = DateTimeFormatter.ofPattern("EEEE, d. MMMM", Locale.GERMAN)
private val dashboardShape = RoundedCornerShape(22.dp)
private val dashboardBackground = Brush.linearGradient(listOf(Color(0xFF131D34), Color(0xFF0A1322), Color(0xFF101A29)))
private val clockBackground = Brush.linearGradient(listOf(Color(0xFF1F314A), Color(0xFF163139), Color(0xFF122333)))

@Composable
internal fun StationaryDashboard(
    vm: AssistantViewModel,
    header: @Composable () -> Unit,
    onOpenStore: (String?) -> Unit,
    onOpenHousehold: () -> Unit,
    onOpenRadio: () -> Unit,
    onOpenFastDrop: () -> Unit,
    extraShortcuts: (@Composable () -> Unit)?,
) {
    val c = LocalAppContainer.current
    val status by vm.status.collectAsStateWithLifecycle()
    val wakeState by c.wakeWord.state.collectAsStateWithLifecycle()
    val wakeProfile by c.wakeWord.profile.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val permission by vm.permission.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val inbox by c.link.inbox.collectAsStateWithLifecycle()
    val lastSeenDropAt by remember { c.settings.settings.map { it.lastSeenDropAt } }.collectAsStateWithLifecycle(initialValue = 0L)
    val unread = inbox.count { it.receivedAt > lastSeenDropAt }
    var chat by rememberSaveable { mutableStateOf(false) }
    var skills by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(permission, pending) { if (permission != null || pending != null) chat = true }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        c.wakeWord.refreshPermission()
        if (granted) vm.startVoiceInput()
    }
    val voiceAction = {
        when {
            status != AssistantStatus.IDLE -> vm.endConversation()
            c.wakeWord.hasMicPermission() -> vm.startVoiceInput()
            else -> micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(dashboardBackground)) {
        val tight = maxHeight < 410.dp
        if (chat) Dialog(onDismissRequest = { chat = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            AssistantPanel(
                vm,
                Modifier.fillMaxWidth(0.87f).widthIn(max = 780.dp).fillMaxHeight(0.88f),
                onOpenConnector = { id -> chat = false; onOpenStore(id) },
            )
        }
        if (skills) DashboardSkills(
            onDismiss = { skills = false },
            onOpen = { id -> skills = false; onOpenStore(id) },
        )

        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = if (tight) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (tight) 8.dp else 12.dp),
        ) {
            header()
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1.05f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ClockAndWeather(Modifier.fillMaxWidth().weight(1.15f), tight)
                    val output = if (status == AssistantStatus.SPEAKING) c.audioRouter.speechOutput() else null
                    val label = when (status) {
                        AssistantStatus.IDLE -> wakeState.labelFor(wakeProfile.wakeWord).removeSuffix(" (offline)")
                        AssistantStatus.LISTENING -> "Hört zu"
                        AssistantStatus.THINKING -> "Antwort wird vorbereitet"
                        AssistantStatus.SPEAKING -> output?.let { "Spricht über $it" } ?: "Spricht"
                    }
                    val latest = messages.lastOrNull { it.id != 0L && it.role == ChatMessage.Role.AETHER }
                    Surface(
                        modifier = Modifier.fillMaxWidth().weight(0.9f),
                        shape = dashboardShape,
                        color = Color(0xFF18283B),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = voiceAction,
                                modifier = Modifier.size(44.dp).background(Color(0xFF274B53), CircleShape),
                            ) {
                                Icon(
                                    if (status == AssistantStatus.IDLE) Icons.Rounded.KeyboardVoice else Icons.Rounded.Stop,
                                    if (status == AssistantStatus.IDLE) "Sprechen" else "Abbrechen",
                                    tint = AetherColors.Accent,
                                )
                            }
                            Column(
                                Modifier.weight(1f).clickable { chat = true },
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(label, color = AetherColors.Accent, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (latest != null) {
                                    Text(latest.text, style = MaterialTheme.typography.bodyLarge, maxLines = if (tight) 2 else 3, overflow = TextOverflow.Ellipsis)
                                    latest.action?.let {
                                        Text(it.label, color = AetherColors.Accent, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                    }
                                } else Text("Chat öffnen", style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim)
                            }
                            IconButton(onClick = { chat = true }, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Rounded.ChatBubbleOutline, "Chat öffnen", tint = AetherColors.TextDim)
                            }
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DashboardMedia(Modifier.fillMaxWidth().weight(1.16f), onOpenRadio)
                    DashboardTimers(Modifier.fillMaxWidth().weight(0.84f), onOpenHousehold)
                }
            }
            Row(Modifier.fillMaxWidth().height(if (tight) 42.dp else 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DashboardShortcut(Icons.Rounded.LibraryMusic, "Radio", onOpenRadio)
                DashboardShortcut(Icons.Rounded.Timer, "Timer & Listen", onOpenHousehold)
                DashboardShortcut(Icons.Rounded.Folder, if (unread > 0) "Fast Drop · $unread neu" else "Fast Drop", onOpenFastDrop)
                DashboardShortcut(Icons.Rounded.Extension, "Skills") { skills = true }
                val app = LocalAppContainer.current
                DashboardShortcut(Icons.Rounded.PhotoLibrary, "Mehr") { more = true }
                if (more) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { more = false },
                        title = { Text("Mehr auf Aether") },
                        text = {
                            Column {
                                listOf(
                                    "Kamera" to com.aether.home.system.UiEvent.OPEN_CAMERA,
                                    "Fotos" to com.aether.home.system.UiEvent.OPEN_GALLERY,
                                    "Songtext" to com.aether.home.system.UiEvent.OPEN_LYRICS,
                                ).forEach { (label, event) ->
                                    TextButton(onClick = { more = false; app.bridge.emit(event) }) { Text(label) }
                                }
                                TextButton(onClick = { more = false; vm.submit("Morgen-Briefing") }) { Text("Briefing") }
                            }
                        },
                        confirmButton = { TextButton(onClick = { more = false }) { Text("Schließen") } },
                    )
                }
            }
            extraShortcuts?.invoke()
        }
    }
}

@Composable
private fun ClockAndWeather(modifier: Modifier, tight: Boolean) {
    val c = LocalAppContainer.current
    val now by rememberNow(showSeconds = false)
    val weather by c.weather.state.collectAsStateWithLifecycle()
    Row(
        modifier.clip(dashboardShape).background(clockBackground).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                now.format(DASH_TIME),
                style = MaterialTheme.typography.displayLarge.copy(
                    fontSize = if (tight) 58.sp else 72.sp,
                    lineHeight = if (tight) 61.sp else 76.sp,
                    fontWeight = FontWeight.Light,
                ),
                maxLines = 1,
            )
            Text(now.format(DASH_DATE), style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim, maxLines = 1)
        }
        weather.data?.let { w ->
            val look = WeatherCodes.describe(w.code)
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.WbSunny, look.text, tint = Color(0xFFEDC589), modifier = Modifier.size(20.dp))
                    Text("${w.temperatureC.roundToInt()}°", style = MaterialTheme.typography.headlineSmall)
                }
                Text(w.place, color = AetherColors.TextDim, style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

@Composable
private fun DashboardMedia(modifier: Modifier, onOpenRadio: () -> Unit) {
    val c = LocalAppContainer.current
    val radio by c.radio.ui.collectAsStateWithLifecycle()
    val external by c.nowPlaying.state.collectAsStateWithLifecycle()
    val session = external?.takeIf { it.packageName != androidx.compose.ui.platform.LocalContext.current.packageName && (it.playing || !radio.playing) }
    val playing = session?.playing ?: radio.playing
    Surface(modifier, shape = dashboardShape, color = Color(0xFF18283B)) {
        Column(
            Modifier.padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("Läuft gerade", color = AetherColors.TextDim, style = MaterialTheme.typography.labelLarge)
                Text(session?.title ?: radio.station?.name ?: "Keine Wiedergabe", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val details = if (session != null) listOfNotNull(session.artist, session.app).joinToString(" · ")
                    else radio.streamTitle ?: radio.station?.let { "Webradio" }.orEmpty()
                if (details.isNotBlank()) Text(details, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val play = {
                    when {
                        session != null -> c.nowPlaying.playPause()
                        radio.station != null -> c.radio.togglePlay()
                        else -> onOpenRadio()
                    }
                    Unit
                }
                IconButton(onClick = play, modifier = Modifier.size(38.dp)) {
                    Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Wiedergabe", tint = AetherColors.Accent)
                }
                IconButton(
                    onClick = { c.nowPlaying.next() },
                    enabled = session != null, modifier = Modifier.size(38.dp),
                ) { Icon(Icons.Rounded.SkipNext, "Weiter") }
                androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                IconButton(onClick = { c.media.volume("down") }, modifier = Modifier.size(38.dp)) { Icon(Icons.Rounded.Remove, "Leiser") }
                IconButton(onClick = { c.media.volume("up") }, modifier = Modifier.size(38.dp)) { Icon(Icons.Rounded.Add, "Lauter") }
            }
        }
    }
}

@Composable
private fun DashboardTimers(modifier: Modifier, onOpen: () -> Unit) {
    val c = LocalAppContainer.current
    val tasks by c.household.state.collectAsStateWithLifecycle()
    val timers = tasks.timers.sortedBy { it.endsAtMs }
    val now by rememberNow(showSeconds = timers.isNotEmpty())
    Surface(modifier.clickable(onClick = onOpen), shape = dashboardShape, color = Color(0xFF18283B)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.Center) {
            Text("Timer", color = AetherColors.TextDim, style = MaterialTheme.typography.labelLarge)
            timers.firstOrNull()?.let { timer ->
                val nowMs = now.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                Text(Durations.clock(((timer.endsAtMs - nowMs + 999) / 1000).coerceAtLeast(0)), style = MaterialTheme.typography.headlineMedium, color = AetherColors.Accent, maxLines = 1)
                val remaining = if (timers.size > 1) " · +${timers.size - 1}" else ""
                Text((timer.label ?: "Läuft") + remaining, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } ?: Text("Kein Timer aktiv", style = MaterialTheme.typography.titleMedium, maxLines = 1)
        }
    }
}

@Composable
private fun RowScope.DashboardShortcut(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(Color(0xFF1D2D40))
            .border(1.dp, Color(0xFF304456), RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, null, tint = AetherColors.Accent, modifier = Modifier.size(17.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DashboardSkills(onDismiss: () -> Unit, onOpen: (String?) -> Unit) {
    val c = LocalAppContainer.current
    val installed by c.connectors.installed.collectAsStateWithLifecycle()
    val shortcuts = listOf(
        Triple("aether.music", "Musik", "„Lauter“ oder „Spiele Queen“"),
        Triple("aether.spotify", "Spotify", "„Spotify“ oder „Spiele die Playlist Chill“"),
        Triple("aether.camera", "Kamera", "„Was siehst du?“"),
        Triple("aether.lists", "Listen", "„Milch auf die Einkaufsliste“"),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Skills") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                shortcuts.forEach { (id, name, example) ->
                    val connector = installed.firstOrNull { it.id == id }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AetherColors.SurfaceHigh)
                            .clickable { onOpen(id) }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.titleMedium)
                            Text(example, color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            if (connector?.state?.enabled == true) "Aktiv" else if (connector != null) "Aus" else "Im Store",
                            style = MaterialTheme.typography.labelMedium, color = AetherColors.Accent,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onOpen(null) }) { Text("Alle Skills") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Schließen") } },
    )
}
