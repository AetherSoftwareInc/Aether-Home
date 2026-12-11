package com.aether.home.ui.onboarding

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.ai.DeviceMode
import com.aether.home.core.wakeword.WakeWordMatcher
import com.aether.home.data.AppSettings
import com.aether.home.di.AppContainer
import com.aether.home.voice.wakeword.CaptureResult
import com.aether.home.voice.wakeword.describe
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal const val BetaSetupVersion = 1

@Composable
internal fun BetaSetupDialog(container: AppContainer, settings: AppSettings) {
    val scope = rememberCoroutineScope()
    val profile by container.wakeWord.profile.collectAsStateWithLifecycle()
    val microphone by container.audioRouter.input.collectAsStateWithLifecycle()
    var step by rememberSaveable { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    fun tryMicrophone() {
        if (running) return
        scope.launch {
            running = true
            result = "Sag jetzt „${profile.wakeWord}, wie spät ist es?“"
            try {
                result = when (val capture = container.wakeWord.captureUtterance()) {
                    is CaptureResult.Heard -> {
                        val match = WakeWordMatcher(profile)
                        val word = if (match.evaluate(capture.alternatives).detected) "Aktivierungswort erkannt." else "Aktivierungswort nicht erkannt."
                        "$word Gehört: ${capture.alternatives.firstOrNull().orEmpty()}"
                    }
                    else -> capture.describe()
                }
            } finally {
                running = false
            }
        }
    }

    fun tryWakeWord() {
        scope.launch {
            running = true
            result = "Sag in den nächsten 12 Sekunden „${profile.wakeWord}“. Lass die Musik beim Test gerne laufen."
            try {
                result = if (withTimeoutOrNull(12_000) { container.wakeWord.events.first() } != null) {
                    "„${profile.wakeWord}“ hat Aether aktiviert. Mit dem Mikrofontest kannst du danach einen ganzen Satz prüfen."
                } else "Keine Aktivierung erkannt. Prüfe den Abstand zum Mikrofon und den Energiemodus."
            } finally {
                running = false
            }
        }
    }

    val requestMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        container.wakeWord.refreshPermission()
        if (allowed) tryMicrophone() else result = "Mikrofonzugriff wurde nicht freigegeben."
    }

    AlertDialog(
        onDismissRequest = {},
        title = { Text(listOf("Willkommen bei Aether", "Gerät einrichten", "Mikrofon ausprobieren")[step]) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (step) {
                    0 -> {
                        Text("Wähle die Sprache für die Spracherkennung. Die Befehle und die Oberfläche dieser Beta sind auf Deutsch.")
                        listOf("de-DE" to "Deutsch · Deutschland", "de-AT" to "Deutsch · Österreich", "de-CH" to "Deutsch · Schweiz", "en-US" to "English · Spracheingabe").forEach { (tag, label) ->
                            FilterChip(selected = settings.recognitionLanguage == tag,
                                onClick = { scope.launch { container.settings.setRecognitionLanguage(tag) } },
                                label = { Text(label) })
                        }
                    }
                    1 -> {
                        Text("Auf der Station stehen Uhr, Medien und Timer im Vordergrund. Auf dem Handy kannst du Geräte verwalten und Dateien senden.")
                        DeviceMode.entries.forEach { mode ->
                            FilterChip(selected = settings.deviceMode == mode,
                                onClick = { scope.launch { container.deviceMode.apply(mode) } },
                                label = { Text(if (mode == DeviceMode.STATIONARY) "Station · Raumdisplay" else "Mobil · Handy") })
                        }
                    }
                    else -> {
                        Text("Mikrofon für das Aktivierungswort: ${microphone?.productName ?: "Gerätemikrofon"}")
                        Text("Teste bei Bedarf mit laufender Musik. Die Befehlsprobe zeigt, welchen Text Android erkannt hat.")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Switch(checked = settings.wakeWordEnabled, enabled = !running, onCheckedChange = { enabled ->
                                scope.launch { container.settings.setWakeWordEnabled(enabled) }
                            })
                            Text("Auf „${profile.wakeWord}“ hören")
                        }
                        OutlinedButton(enabled = settings.wakeWordEnabled && container.wakeWord.hasMicPermission() && !running,
                            onClick = { tryWakeWord() }) { Text("Aktivierungswort testen") }
                        OutlinedButton(enabled = !running, onClick = {
                            if (container.wakeWord.hasMicPermission()) tryMicrophone() else requestMic.launch(Manifest.permission.RECORD_AUDIO)
                        }) { Text("Mikrofon testen") }
                        result?.let { Text(it) }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = !running && (step != 1 || settings.deviceMode != null), onClick = {
                if (step < 2) step++ else scope.launch { container.settings.finishBetaSetup(BetaSetupVersion) }
            }) { Text(if (step < 2) "Weiter" else "Aether öffnen") }
        },
        dismissButton = {
            if (step > 0) TextButton(enabled = !running, onClick = { step-- }) { Text("Zurück") }
        },
    )
}
