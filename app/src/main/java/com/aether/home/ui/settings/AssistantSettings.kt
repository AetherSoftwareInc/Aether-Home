package com.aether.home.ui.settings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.wakeword.WakeWordCalibrator
import com.aether.home.core.wakeword.WakeWordMatcher
import com.aether.home.core.wakeword.WakeWordProfile
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.NoteRow
import com.aether.home.ui.components.PlaceholderNote
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.aether.home.ui.theme.AetherColors
import com.aether.home.voice.wakeword.CaptureResult
import com.aether.home.voice.wakeword.describe
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun AssistantSettingsSection() {
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val settings = rememberSettings()
    val wakeState by c.wakeWord.state.collectAsStateWithLifecycle()
    val profile by c.wakeWord.profile.collectAsStateWithLifecycle()
    var showCalibration by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<LogLine?>(null) }
    var sensitivity by remember(profile.sensitivity) { mutableFloatStateOf(profile.sensitivity) }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        c.wakeWord.refreshPermission()
        if (granted) scope.launch { c.settings.setWakeWordEnabled(true) }
    }

    SettingRow("Aktivierungswort „${profile.wakeWord}“", "Status: ${wakeState.labelFor(profile.wakeWord)}") {
        Switch(
            checked = settings.wakeWordEnabled,
            onCheckedChange = { on ->
                if (on && !c.wakeWord.hasMicPermission()) micPermission.launch(Manifest.permission.RECORD_AUDIO)
                else scope.launch { c.settings.setWakeWordEnabled(on) }
            },
        )
    }

    Text("Aktivierungswort", style = MaterialTheme.typography.titleMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WakeWordProfile.CHOICES.forEach { word ->
            FilterChip(
                selected = profile.wakeWord == word,
                onClick = {
                    // Angelernte Aussprache gehört zum alten Wort – beim Wechsel zurücksetzen.
                    if (profile.wakeWord != word) scope.launch { c.settings.setWakeWordProfile(WakeWordProfile(wakeWord = word, sensitivity = profile.sensitivity).encode()) }
                },
                label = { Text(word) },
            )
        }
    }
    Text("Kurze, klare Wörter wie „Jarvis“ oder „Computer“ werden zuverlässiger erkannt als „Aether“.", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)

    Text(
        "Empfindlichkeit: ${(sensitivity * 100).roundToInt()} % · Mindest-Ähnlichkeit ${(WakeWordProfile(sensitivity = sensitivity).threshold * 100).roundToInt()} %",
        style = MaterialTheme.typography.titleMedium,
    )
    Slider(
        value = sensitivity,
        onValueChange = { sensitivity = it },
        onValueChangeFinished = { scope.launch { c.settings.setWakeWordProfile(profile.copy(sensitivity = sensitivity).encode()) } },
    )
    Text("Niedrig = weniger Fehlaktivierungen · Hoch = reagiert auch auf undeutlichere Aussprache.", style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { showCalibration = true }) { Text("Aussprache anlernen") }
        if (com.aether.home.BuildConfig.DEV_TOOLS) {
            var trainNote by remember { mutableStateOf<String?>(null) }
            var trainCount by remember { mutableStateOf(0) }
            OutlinedButton(enabled = trainNote?.startsWith("Aufnahme läuft") != true, onClick = {
                scope.launch {
                    trainNote = "Aufnahme läuft (30 s): sag alle 3 Sekunden „${profile.wakeWord}“ …"
                    val f = c.wakeWord.recordTrainingClip(30, profile.spotterTag.lowercase())
                    if (f != null) trainCount++
                    trainNote = if (f != null) "Gespeichert ($trainCount). Gern noch eine Runde: anderer Abstand oder mit Musik." else "Aufnahme fehlgeschlagen (Mikro?)."
                }
            }) { Text("Trainings-Aufnahme 30 s") }
            trainNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim) }
        }
        OutlinedButton(onClick = {
            scope.launch {
                testResult = LogLine(LogKind.INFO, "Sag jetzt „${profile.wakeWord}“ – oder ein anderes Wort zum Gegentest …")
                testResult = when (val r = c.wakeWord.captureUtterance()) {
                    is CaptureResult.Heard -> {
                        val d = WakeWordMatcher(profile).evaluate(r.alternatives)
                        val heard = r.alternatives.first()
                        if (d.detected) LogLine(LogKind.OK, "Würde auslösen – gehört „$heard“, Ähnlichkeit ${(d.score * 100).roundToInt()} %")
                        else LogLine(LogKind.NO, "Würde NICHT auslösen – gehört „$heard“, ${(d.score * 100).roundToInt()} % (${d.reason})")
                    }
                    else -> LogLine(LogKind.WARN, r.describe())
                }
            }
        }) { Text("Erkennung testen") }
        TextButton(onClick = {
            scope.launch { c.settings.setWakeWordProfile(WakeWordProfile(wakeWord = profile.wakeWord, sensitivity = profile.sensitivity).encode()) }
        }) { Text("Angelerntes zurücksetzen") }
    }
    testResult?.let { LogText(it) }

    InfoTable(
        listOf(
            "Angelernte Varianten" to profile.aliases.joinToString().ifEmpty { "–" },
            "Wird ignoriert" to profile.negatives.sorted().joinToString(),
        ),
    )
    PlaceholderNote(
        "Produktiv-Empfehlung: Für dauerhaftes, stromsparendes Mithören einen Keyword-Spotter " +
            "(openWakeWord, sherpa-onnx KWS oder Porcupine) als Stufe 1 in WakeWordController einhängen. " +
            "Hier dient der Android-Spracherkenner als Referenz-Implementierung.",
    )

    // ── Bluetooth-Audio-Routing & Unterbrechen ──
    val btConnected by c.audioRouter.bluetoothConnected.collectAsStateWithLifecycle()
    Text("Mikrofon-Quelle", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
    com.aether.home.ui.components.LevelSelector(
        com.aether.home.core.ai.MicSource.entries.toList(), settings.micSource,
        { it.label },
        { v -> scope.launch { c.settings.setMicSource(v) } },
        description = { it.description },
    )
    Text(
        if (btConnected) "Bluetooth-Audiogerät verbunden." else "Kein Bluetooth-Audiogerät verbunden.",
        style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim,
    )
    com.aether.home.ui.components.SwitchRow(
        "Mit „Aether“ unterbrechen", settings.bargeInByVoice,
        { on -> scope.launch { c.settings.setBargeInByVoice(on) } },
        subtitle = "Während Aether spricht, unterbricht „Aether“ sofort und hört wieder zu. Tippen auf den Bildschirm unterbricht immer. " +
            "Ausschalten, falls Aether sich über einen Lautsprecher selbst unterbricht.",
    )

    if (showCalibration) WakeWordCalibrationDialog(onDismiss = { showCalibration = false })
}

/**
 * Hörproben-Dialog: erst ~5× das Aktivierungswort sprechen, optional Gegenproben
 * (Namen/Wörter, die nicht auslösen sollen, z. B. „Harald“). Danach speichern.
 */
@Composable
private fun WakeWordCalibrationDialog(onDismiss: () -> Unit) {
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val calibrator = remember { WakeWordCalibrator(c.wakeWord.profile.value) }
    var negativeMode by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }
    var accepted by remember { mutableIntStateOf(0) }
    var forceCandidate by remember { mutableStateOf<String?>(null) }
    val log = remember { mutableStateListOf<LogLine>() }

    DisposableEffect(Unit) {
        c.idle.hold("calibration")
        onDispose { c.idle.release("calibration") }
    }

    fun record() {
        if (listening) return
        listening = true
        forceCandidate = null
        scope.launch {
            val r = c.wakeWord.captureUtterance()
            listening = false
            if (r !is CaptureResult.Heard) {
                log.add(0, LogLine(LogKind.WARN, r.describe()))
                return@launch
            }
            val fb = if (negativeMode) calibrator.addNegativeSample(r.alternatives) else calibrator.addPositiveSample(r.alternatives)
            accepted = calibrator.acceptedPositives
            val kind = when (fb.status) {
                WakeWordCalibrator.Status.MATCHES_ALREADY, WakeWordCalibrator.Status.ALIAS_ADDED -> LogKind.OK
                WakeWordCalibrator.Status.NEGATIVE_ADDED -> LogKind.BLOCKED
                else -> LogKind.WARN
            }
            if (fb.status == WakeWordCalibrator.Status.TOO_DIFFERENT) forceCandidate = fb.heard
            log.add(0, LogLine(kind, fb.message))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth(0.82f),
        title = { Text("Aussprache von „Aether“ anlernen") },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !negativeMode, onClick = { negativeMode = false }, label = { Text("Hörproben") })
                        FilterChip(selected = negativeMode, onClick = { negativeMode = true }, label = { Text("Gegenproben") })
                    }
                    Text(
                        if (negativeMode) "Sag ein Wort oder einen Namen, auf den Aether NICHT reagieren soll (z. B. „Harald“)."
                        else "Sag „Aether“ so, wie du es normalerweise sagst. Empfohlen: ${WakeWordCalibrator.RECOMMENDED_SAMPLES} Proben " +
                            "(bisher $accepted).",
                    )
                    Button(onClick = ::record, enabled = !listening) { Text(if (listening) "Ich höre …" else "Probe aufnehmen") }
                    forceCandidate?.let { cand ->
                        OutlinedButton(onClick = {
                            log.add(0, LogLine(LogKind.OK, calibrator.acceptAlias(cand).message))
                            accepted = calibrator.acceptedPositives
                            forceCandidate = null
                        }) { Text("„$cand“ trotzdem übernehmen") }
                    }
                }
                Column(Modifier.weight(1f).heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    if (log.isEmpty()) Text("Noch keine Proben.", color = AetherColors.TextDim)
                    log.forEach { LogText(it) }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                c.appScope.launch { c.settings.setWakeWordProfile(calibrator.result().encode()) }
                onDismiss()
            }) { Text("Speichern") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

internal enum class LogKind(val icon: ImageVector, val color: Color) {
    OK(Icons.Rounded.CheckCircle, AetherColors.Ok),
    NO(Icons.Rounded.Cancel, AetherColors.Danger),
    BLOCKED(Icons.Rounded.Block, AetherColors.Accent2),
    WARN(Icons.Rounded.WarningAmber, AetherColors.Warn),
    INFO(Icons.Rounded.Info, AetherColors.TextDim),
}

internal data class LogLine(val kind: LogKind, val text: String)

@Composable
private fun LogText(line: LogLine) = NoteRow(line.text, line.kind.icon, line.kind.color, Modifier.padding(vertical = 2.dp))
