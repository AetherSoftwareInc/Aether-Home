package com.aether.home.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.settings.ExperienceLevel
import com.aether.home.data.SYSTEM_VOICE_ID
import com.aether.home.data.SYSTEM_VOICE_PREFIX
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.Badge
import com.aether.home.ui.components.IconBadge
import com.aether.home.ui.components.NoteRow
import com.aether.home.ui.components.SwitchRow
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.voice.tts.PackState
import com.aether.home.voice.tts.SystemVoice
import kotlinx.coroutines.launch

/**
 * Stimme wählen. Die Auswahl wird gespeichert (DataStore) und vom VoiceController nach jedem Start
 * und jeder Paket-Installation wieder angewendet. Der Kopf zeigt, welche Stimme WIRKLICH spricht.
 */
@Composable
internal fun VoiceSection() {
    val c = LocalAppContainer.current
    val settings = rememberSettings()
    val states by c.voicePacks.states.collectAsStateWithLifecycle()
    val status by c.voice.status.collectAsStateWithLifecycle()
    var rate by remember(settings.speechRate) { mutableFloatStateOf(settings.speechRate) }
    var pitch by remember(settings.speechPitch) { mutableFloatStateOf(settings.speechPitch) }
    val systemVoices by produceState(emptyList<SystemVoice>()) { value = c.voice.system.availableVoices() }
    var showAllSystem by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { c.voicePacks.refreshStates() }

    fun select(id: String) {
        c.appScope.launch { c.settings.setVoice(id) }
    }

    // ── Aktive Stimme ──
    AetherCard(highlighted = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.RecordVoiceOver)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text("Aktive Stimme", style = MaterialTheme.typography.labelMedium, color = AetherColors.TextDim)
                Text(status.activeLabel, style = MaterialTheme.typography.titleMedium)
            }
            if (status.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(Spacing.s))
            Button(onClick = { c.voice.say("Hallo, ich bin Aether. So klinge ich mit dieser Stimme – zum Beispiel bei 21 Grad und Sonnenschein.") }) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Probe")
            }
        }
        status.problem?.let { NoteRow(it, Icons.Rounded.WarningAmber, AetherColors.Warn) }
    }

    // ── Neuronale Stimmpakete ──
    Text("Natürliche Stimmen (offline)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.s))
    if (!c.voicePacks.neuralRuntimeAvailable) {
        NoteRow(
            "Die Sprach-Engine (sherpa-onnx) ist in diesem Build nicht enthalten – Stimmpakete können geladen, aber erst mit einem vollständigen Build genutzt werden.",
            Icons.Rounded.WarningAmber, AetherColors.Warn,
        )
    }
    c.voicePacks.catalog.forEach { pack ->
        val state = states[pack.id] ?: PackState.NotInstalled
        val selected = settings.voiceId == pack.id
        val active = status.activeId == pack.id
        VoiceRow(
            title = pack.displayName,
            subtitle = listOf(pack.description.ifBlank { null }, "Qualität ${pack.quality}", "ca. ${pack.sizeBytes / 1_000_000} MB", pack.license).filterNotNull().joinToString(" · "),
            icon = Icons.Rounded.GraphicEq,
            selected = selected,
            onSelect = if (state is PackState.Installed) ({ select(pack.id) }) else null,
            badge = when {
                active -> "Aktiv"
                selected && !active -> "Gewählt"
                state is PackState.Installed -> "Installiert"
                else -> null
            },
        ) {
            when (state) {
                PackState.NotInstalled, is PackState.Failed -> OutlinedButton(onClick = {
                    // Im App-Scope, damit der Download beim Verlassen der Einstellungen weiterläuft.
                    // Nach erfolgreicher Installation wird die Stimme automatisch ausgewählt.
                    c.appScope.launch {
                        if (c.voicePacks.install(pack, settings.allowMeteredDownloads)) c.settings.setVoice(pack.id)
                    }
                }) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (state is PackState.Failed) "Erneut" else "Laden")
                }
                is PackState.Downloading -> Column(horizontalAlignment = Alignment.End) {
                    LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.width(120.dp))
                    Text("${state.phase} ${(state.progress * 100).toInt()} %", style = MaterialTheme.typography.labelSmall, color = AetherColors.TextDim)
                }
                PackState.Installed -> IconButton(onClick = {
                    if (settings.voiceId == pack.id) select(SYSTEM_VOICE_ID)
                    c.voicePacks.delete(pack)
                }) { Icon(Icons.Rounded.Delete, contentDescription = "Löschen", tint = AetherColors.TextDim) }
            }
        }
        (state as? PackState.Failed)?.let { NoteRow(it.message, Icons.Rounded.WarningAmber, AetherColors.Danger) }
    }

    // ── System-Stimmen ──
    Text("System-Stimmen", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.s))
    VoiceRow(
        title = "Automatisch",
        subtitle = "Beste installierte deutsche Offline-Stimme – immer verfügbar (Fallback)",
        icon = Icons.Rounded.PhoneAndroid,
        selected = settings.voiceId == SYSTEM_VOICE_ID,
        onSelect = { select(SYSTEM_VOICE_ID) },
        badge = if (status.activeId == SYSTEM_VOICE_ID) "Aktiv" else null,
    ) {}
    if (settings.experienceLevel.shows(ExperienceLevel.STANDARD)) {
        val list = if (showAllSystem) systemVoices else systemVoices.take(4)
        list.forEach { v ->
            val id = SYSTEM_VOICE_PREFIX + v.name
            VoiceRow(
                title = v.label,
                subtitle = (if (v.offline) "offline" else "benötigt Internet") + " · Qualität ${v.quality}",
                icon = Icons.Rounded.PhoneAndroid,
                selected = settings.voiceId == id,
                onSelect = { select(id) },
                badge = if (status.activeId == id) "Aktiv" else null,
            ) {}
        }
        if (systemVoices.size > 4) {
            Text(
                if (showAllSystem) "Weniger anzeigen" else "Alle ${systemVoices.size} System-Stimmen anzeigen",
                color = AetherColors.Accent,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { showAllSystem = !showAllSystem }.padding(8.dp),
            )
        }
    }

    // ── Klang ──
    AetherCard(title = "Klang") {
        Text("Sprechtempo: ${"%.1f".format(rate)}×", style = MaterialTheme.typography.titleSmall)
        Slider(value = rate, valueRange = 0.6f..1.6f, onValueChange = { rate = it }, onValueChangeFinished = { c.appScope.launch { c.settings.setSpeechRate(rate) } })
        if (settings.experienceLevel.shows(ExperienceLevel.ADVANCED)) {
            Text("Tonhöhe (System-Stimmen): ${"%.1f".format(pitch)}", style = MaterialTheme.typography.titleSmall)
            Slider(value = pitch, valueRange = 0.7f..1.4f, onValueChange = { pitch = it }, onValueChangeFinished = { c.appScope.launch { c.settings.setSpeechPitch(pitch) } })
        }
        SwitchRow("Antworten vorlesen", settings.speakReplies, { on -> c.appScope.launch { c.settings.setSpeakReplies(on) } }, "Aus = nur Text im Chat")
        SwitchRow("Downloads auch über mobile Daten", settings.allowMeteredDownloads, { on -> c.appScope.launch { c.settings.setAllowMeteredDownloads(on) } }, "Stimmpakete sind 20–120 MB groß")
    }
}

@Composable
private fun VoiceRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onSelect: (() -> Unit)?,
    badge: String? = null,
    action: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) AetherColors.SurfaceHigh else AetherColors.Surface)
            .border(1.dp, if (selected) AetherColors.Accent.copy(alpha = 0.5f) else AetherColors.Outline.copy(alpha = 0.6f), shape)
            .then(if (onSelect != null) Modifier.clickable(onClick = onSelect) else Modifier)
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        RadioButton(selected = selected, onClick = onSelect, enabled = onSelect != null)
        IconBadge(icon, size = 34.dp, tint = if (selected) AetherColors.Accent else AetherColors.TextDim)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                badge?.let {
                    Spacer(Modifier.width(Spacing.s))
                    Badge(it, if (it == "Aktiv") AetherColors.Ok else AetherColors.Accent)
                }
                if (badge == "Aktiv") {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.CheckCircle, null, tint = AetherColors.Ok, modifier = Modifier.size(14.dp))
                }
            }
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
        }
        action()
    }
}
