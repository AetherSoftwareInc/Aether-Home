package com.aether.home.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.data.SYSTEM_VOICE_ID
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.PlaceholderNote
import com.aether.home.ui.theme.AetherColors
import com.aether.home.voice.tts.PackState
import kotlinx.coroutines.launch

@Composable
internal fun VoiceSection() {
    val c = LocalAppContainer.current
    val settings = rememberSettings()
    val states by c.voicePacks.states.collectAsStateWithLifecycle()
    val activeLabel by c.voice.activeVoiceLabel.collectAsStateWithLifecycle()
    var rate by remember(settings.speechRate) { mutableFloatStateOf(settings.speechRate) }

    LaunchedEffect(Unit) { c.voicePacks.refreshStates() }

    fun select(id: String) {
        c.appScope.launch { c.settings.setVoice(id) }
    }

    Text("Aktiv: $activeLabel", style = MaterialTheme.typography.titleMedium)

    VoiceRow(
        title = "System-Stimme",
        subtitle = "Beste installierte Offline-Stimme des Geräts · immer verfügbar (Fallback)",
        selected = settings.voiceId == SYSTEM_VOICE_ID,
        onSelect = { select(SYSTEM_VOICE_ID) },
    ) {}

    c.voicePacks.catalog.forEach { pack ->
        val state = states[pack.id] ?: PackState.NotInstalled
        VoiceRow(
            title = pack.displayName,
            subtitle = "Qualität ${pack.quality} · ca. ${pack.sizeBytes / 1_000_000} MB · ${pack.license}",
            selected = settings.voiceId == pack.id,
            onSelect = if (state is PackState.Installed) ({ select(pack.id) }) else null,
        ) {
            when (state) {
                PackState.NotInstalled, is PackState.Failed -> OutlinedButton(onClick = {
                    // Im App-Scope, damit der Download beim Verlassen der Einstellungen weiterläuft.
                    c.appScope.launch { c.voicePacks.install(pack, settings.allowMeteredDownloads) }
                }) { Text(if (state is PackState.Failed) "Erneut laden" else "Laden") }
                is PackState.Downloading -> LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.width(140.dp))
                PackState.Installed -> TextButton(onClick = {
                    if (settings.voiceId == pack.id) select(SYSTEM_VOICE_ID)
                    c.voicePacks.delete(pack)
                }) { Text("Löschen") }
            }
        }
        (state as? PackState.Failed)?.let { Text(it.message, color = AetherColors.Danger, style = MaterialTheme.typography.bodySmall) }
    }

    SettingRow("Downloads auch über mobile Daten", "Stimmpakete sind 20–120 MB groß") {
        Switch(
            checked = settings.allowMeteredDownloads,
            onCheckedChange = { on -> c.appScope.launch { c.settings.setAllowMeteredDownloads(on) } },
        )
    }

    Text("Sprechtempo: ${"%.1f".format(rate)}×", style = MaterialTheme.typography.titleMedium)
    Slider(
        value = rate,
        valueRange = 0.6f..1.6f,
        onValueChange = { rate = it },
        onValueChangeFinished = { c.appScope.launch { c.settings.setSpeechRate(rate) } },
    )
    Button(onClick = { c.voice.say("Hallo, ich bin Aether. So klinge ich mit der aktuell gewählten Stimme – zum Beispiel bei 21 °C.") }) {
        Text("Probe anhören")
    }
    PlaceholderNote(
        "Neuronale Stimmpakete (Piper/VITS) werden über sherpa-onnx abgespielt – Anbindung in NeuralVoiceEngine.kt. " +
            "Solange die Library fehlt, nutzt Aether automatisch die System-Stimme.",
    )
}

@Composable
private fun VoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onSelect: (() -> Unit)?,
    action: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AetherColors.SurfaceHigh)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RadioButton(selected = selected, onClick = onSelect, enabled = onSelect != null)
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
        }
        Spacer(Modifier.width(8.dp))
        action()
    }
}
