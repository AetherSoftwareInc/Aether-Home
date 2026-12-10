package com.aether.home.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aether.home.core.sync.RemoteState
import com.aether.home.sync.LinkPeer
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.theme.AetherColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val DAY_NAMES = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

/** Handy als Fernbedienung fürs Dashboard – wie eine Begleit-App: Musik, Wecker, Liste, Befehle. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteDashboardScreen(peer: LinkPeer, onBack: () -> Unit, onDeviceSettings: () -> Unit) {
    val link = LocalAppContainer.current.link
    val scope = rememberCoroutineScope()
    var state by remember(peer) { mutableStateOf<RemoteState?>(null) }
    var offline by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)

    fun send(action: String, args: Map<String, String> = emptyMap()) {
        scope.launch {
            val s = link.remote(peer, action, args)
            if (s != null) { state = s; offline = false; s.message?.let { note = it } } else { offline = true; note = "${peer.name} antwortet gerade nicht." }
        }
    }
    LaunchedEffect(peer) {
        while (true) {
            val s = link.remote(peer, "state")
            if (s != null) { state = s; offline = false } else offline = true
            delay(4_000)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Zurück") }
            Column(Modifier.weight(1f)) {
                Text(state?.name?.ifBlank { null } ?: peer.name, style = MaterialTheme.typography.headlineSmall)
                Text(if (offline) "Nicht erreichbar – versuche es erneut …" else if (state == null) "Verbinde …" else "Verbunden",
                    color = if (offline) MaterialTheme.colorScheme.error else AetherColors.Ok, style = MaterialTheme.typography.labelMedium)
            }
            IconButton(onClick = onDeviceSettings) { Icon(Icons.Rounded.Tune, "Gerät einstellen") }
        }
        note?.let { Text(it, color = AetherColors.Accent, style = MaterialTheme.typography.bodyMedium) }
        val s = state ?: return@Column

        if (s.ringing) Button(onClick = { send("alarm.stop") }, modifier = Modifier.fillMaxWidth()) { Text("Wecker ausschalten") }

        // ── Sprechen / Befehl ──
        AetherCard(title = "Sag Aether …", icon = Icons.Rounded.RecordVoiceOver) {
            var text by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("z. B. Spiele Dein Mix der Woche") })
                IconButton(enabled = text.isNotBlank(), onClick = { send("command", mapOf("text" to text)); text = "" }) { Icon(Icons.AutoMirrored.Rounded.Send, "Senden") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Wie wird das Wetter?", "Spiele meine Musik", "Morgen-Briefing", "Gute Nacht").forEach { q ->
                    AssistChip(onClick = { send("command", mapOf("text" to q)) }, label = { Text(q) })
                }
            }
        }

        // ── Musik ──
        AetherCard(title = "Jetzt läuft", icon = Icons.Rounded.MusicNote) {
            Text(s.title ?: "Gerade läuft nichts", style = MaterialTheme.typography.titleMedium)
            listOfNotNull(s.artist, s.app).joinToString(" · ").takeIf { it.isNotBlank() }?.let { Text(it, color = AetherColors.TextDim) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                IconButton(onClick = { send("media", mapOf("key" to "previous")) }) { Icon(Icons.Rounded.SkipPrevious, "Zurück") }
                IconButton(onClick = { send("media", mapOf("key" to "play_pause")) }) { Icon(if (s.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Wiedergabe") }
                IconButton(onClick = { send("media", mapOf("key" to "next")) }) { Icon(Icons.Rounded.SkipNext, "Weiter") }
            }
            var vol by remember(s.volume) { mutableFloatStateOf(s.volume.toFloat()) }
            Text("Lautstärke ${vol.toInt()} %", style = MaterialTheme.typography.labelMedium)
            Slider(vol, { vol = it }, valueRange = 0f..100f, onValueChangeFinished = { send("volume", mapOf("percent" to vol.toInt().toString())) })
        }

        // ── Wecker ──
        AetherCard(title = "Wecker", icon = Icons.Rounded.Alarm) {
            if (s.alarms.isEmpty()) Text("Kein Wecker gestellt.", color = AetherColors.TextDim)
            s.alarms.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("%d:%02d".format(a.hour, a.minute), style = MaterialTheme.typography.headlineSmall)
                        Text(listOfNotNull(a.label, dayText(a.days)).joinToString(" · "), color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(a.enabled, { on -> send("alarm.toggle", mapOf("id" to a.id, "enabled" to on.toString())) })
                    IconButton(onClick = { send("alarm.delete", mapOf("id" to a.id)) }) { Icon(Icons.Rounded.Delete, "Löschen") }
                }
            }
            var time by remember { mutableStateOf("07:00") }
            var days by remember { mutableStateOf(setOf<Int>()) }
            Text("Neuer Wecker", style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(time, { time = it.filter { c -> c.isDigit() || c == ':' }.take(5) }, Modifier.width(110.dp), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text("Uhrzeit") })
                Button(onClick = {
                    val (h, m) = time.split(':').let { (it.getOrNull(0)?.toIntOrNull() ?: 7) to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
                    send("alarm.add", mapOf("hour" to h.toString(), "minute" to m.toString(), "days" to days.sorted().joinToString(",")))
                }) { Text("Stellen") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DAY_NAMES.forEachIndexed { i, d ->
                    val day = i + 1
                    FilterChip(day in days, { days = if (day in days) days - day else days + day }, label = { Text(d) })
                }
                TextButton(onClick = { days = setOf(1, 2, 3, 4, 5) }) { Text("Werktags") }
                TextButton(onClick = { days = setOf(6, 7) }) { Text("Wochenende") }
            }
            Text("Ohne Tage = einmalig.", color = AetherColors.TextDim, style = MaterialTheme.typography.bodySmall)
        }

        // ── Wecker-Einstellungen ──
        AetherCard(title = "Wie der Wecker klingelt", icon = Icons.Rounded.Tune) {
            val st = s.alarmSettings
            RemoteSwitch("Sanft lauter werden", st.gentle) { send("alarm.settings", mapOf("gentle" to it.toString())) }
            var fade by remember(st.fadeMinutes) { mutableFloatStateOf(st.fadeMinutes.toFloat()) }
            Text("Lauter werden über ${fade.toInt()} Min.", style = MaterialTheme.typography.labelMedium)
            Slider(fade, { fade = it }, valueRange = 0f..15f, steps = 14, onValueChangeFinished = { send("alarm.settings", mapOf("fadeMinutes" to fade.toInt().toString())) })
            var max by remember(st.maxVolume) { mutableFloatStateOf(st.maxVolume.toFloat()) }
            Text("Höchstens ${max.toInt()} % laut", style = MaterialTheme.typography.labelMedium)
            Slider(max, { max = it }, valueRange = 5f..100f, onValueChangeFinished = { send("alarm.settings", mapOf("maxVolume" to max.toInt().toString())) })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(st.source != "spotify", { send("alarm.settings", mapOf("source" to "ringtone")) }, label = { Text(st.toneName.ifBlank { "Weckton" }) })
                FilterChip(st.source == "spotify", { send("alarm.settings", mapOf("source" to "spotify")) }, label = { Text("Spotify") })
            }
            if (st.source == "spotify") {
                var pl by remember(st.spotifyPlaylist) { mutableStateOf(st.spotifyPlaylist) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(pl, { pl = it }, Modifier.weight(1f), singleLine = true, label = { Text("Playlist") })
                    TextButton(onClick = { send("alarm.settings", mapOf("spotifyPlaylist" to pl)) }) { Text("Ok") }
                }
            }
            RemoteSwitch("Taschenlampe blinkt", st.flash) { send("alarm.settings", mapOf("flash" to it.toString())) }
            RemoteSwitch("Danach Wetter & Termine", st.briefing) { send("alarm.settings", mapOf("briefing" to it.toString())) }
        }

        // ── Einkaufsliste ──
        AetherCard(title = "Einkaufsliste", icon = Icons.Rounded.Checklist) {
            s.shopping.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(item.done, { send("shopping.toggle", mapOf("id" to item.id)) })
                    Text(item.text, color = if (item.done) AetherColors.TextDim else AetherColors.Text)
                }
            }
            var add by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(add, { add = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Hinzufügen …") })
                TextButton(enabled = add.isNotBlank(), onClick = { send("shopping.add", mapOf("text" to add)); add = "" }) { Text("Ok") }
            }
            if (s.shopping.any { it.done }) TextButton(onClick = { send("shopping.clear_done") }) { Text("Erledigte löschen") }
        }

        // ── Einschlafen ──
        AetherCard(title = "Einschlaf-Timer", icon = Icons.Rounded.Bedtime) {
            if (s.sleepTimerEndsAt > 0) Text("Musik geht aus in ca. ${((s.sleepTimerEndsAt - System.currentTimeMillis()) / 60_000).coerceAtLeast(0)} Min.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 30, 45, 60, 90).forEach { m -> AssistChip(onClick = { send("sleep", mapOf("minutes" to "$m")) }, label = { Text("$m Min.") }) }
                if (s.sleepTimerEndsAt > 0) AssistChip(onClick = { send("sleep", mapOf("minutes" to "0")) }, label = { Text("Aus") })
            }
        }
        if (s.timers.isNotEmpty()) AetherCard(title = "Timer") {
            s.timers.forEach { t ->
                Text("${t.label ?: "Timer"}: noch ${((t.endsAtMs - System.currentTimeMillis()) / 60_000).coerceAtLeast(0)} Min.")
            }
        }
    }
}

@Composable
private fun RemoteSwitch(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, onChange)
    }
}

private fun dayText(days: Set<Int>): String = when {
    days.isEmpty() -> "einmalig"
    days == setOf(1, 2, 3, 4, 5) -> "werktags"
    days == setOf(6, 7) -> "am Wochenende"
    days.size == 7 -> "täglich"
    else -> days.sorted().joinToString(", ") { DAY_NAMES[it - 1] }
}
