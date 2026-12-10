package com.aether.home.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.ai.LlmStatus
import com.aether.home.ai.ModelState
import com.aether.home.core.ai.LocalModel
import com.aether.home.core.settings.ExperienceLevel
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.Badge
import com.aether.home.ui.components.IconBadge
import com.aether.home.ui.components.LevelSelector
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.NoteRow
import com.aether.home.ui.components.SwitchRow
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import kotlinx.coroutines.launch

/** Lokale KI: Modell wählen/herunterladen/importieren, Live-Gespräch und Kontext. */
@Composable
internal fun AiSection() {
    val c = LocalAppContainer.current
    val s = rememberSettings()
    val catalog by c.models.catalog.collectAsStateWithLifecycle()
    val imported by c.models.imported.collectAsStateWithLifecycle()
    val states by c.models.states.collectAsStateWithLifecycle()
    val llmStatus by c.llm.status.collectAsStateWithLifecycle()
    var importMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { c.models.refreshStates(); c.models.refreshCatalog() }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) c.appScope.launch {
            importMessage = "Importiere … (kann bei großen Dateien eine Minute dauern)"
            c.models.import(uri)
                .onSuccess { id -> c.settings.setAiModel(id); importMessage = "Importiert und aktiviert." }
                .onFailure { importMessage = it.message ?: "Import fehlgeschlagen" }
        }
    }

    val ramGb = c.models.totalRamMb / 1024.0
    val recommended = c.models.recommended()
    AetherCard(title = "Lokale KI", icon = Icons.Rounded.Psychology) {
        Text(
            "Aether beantwortet freie Fragen mit einem Sprachmodell, das komplett auf diesem Gerät läuft – ohne Cloud, ohne Konto, ohne laufende Kosten. " +
                "Timer, Wecker, Listen und Konnektoren funktionieren auch ohne Modell.",
            style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim,
        )
        val hw = com.aether.home.ai.Hardware.info(c.appContext)
        NoteRow(
            "Gerät: %.1f GB echter Arbeitsspeicher · %d Kerne · %d MB frei · Empfehlung: %s".format(ramGb, hw.cpuCores, c.models.freeStorageMb(), recommended?.name ?: "–"),
            Icons.Rounded.Memory,
        )
        com.aether.home.ai.LlamaNative.unavailableReason?.let { NoteRow(it, Icons.Rounded.WarningAmber, AetherColors.Warn) }
        val statusText = when (val st = llmStatus) {
            LlmStatus.Off -> if (s.aiModelId.isBlank()) "Kein Modell aktiv" else "Bereit (wird bei der ersten Frage geladen)"
            LlmStatus.Loading -> "Modell wird geladen …"
            is LlmStatus.Ready -> "Geladen: ${st.modelName}"
            LlmStatus.Thinking -> "Denkt nach …"
            is LlmStatus.Error -> st.message
        }
        NoteRow(statusText, if (llmStatus is LlmStatus.Error) Icons.Rounded.WarningAmber else Icons.Rounded.Info,
            if (llmStatus is LlmStatus.Error) AetherColors.Warn else AetherColors.TextDim)
    }

    (catalog + imported).forEach { m ->
        ModelCard(
            m, states[m.id] ?: ModelState.NotInstalled, active = s.aiModelId == m.id, recommended = m.id == recommended?.id,
            fits = m.minRamGb <= 0.0 || c.models.fits(m),
            onDownload = { c.models.download(m, s.allowMeteredDownloads) },
            onCancel = { c.models.cancel(m) },
            onUse = { c.appScope.launch { c.settings.setAiModel(m.id); c.llm.unloadNow() } },
            onDisable = { c.appScope.launch { c.settings.setAiModel(""); c.llm.unloadNow() } },
            onDelete = {
                c.appScope.launch { if (s.aiModelId == m.id) c.settings.setAiModel("") }
                c.llm.unloadNow()
                c.models.delete(m)
            },
        )
    }

    // ── Leistung: automatisch nach Gerät, manuell überschreibbar ──
    run {
        val hw = com.aether.home.ai.Hardware.info(c.appContext)
        val active = c.models.byId(s.aiModelId)
        val tier = active?.modelTier ?: com.aether.home.core.ai.DeviceProfile.recommendedTier(hw)
        val auto = com.aether.home.core.ai.DeviceProfile.tuning(hw, tier, brief = false)
        AetherCard(title = "Leistung", icon = Icons.Rounded.Memory) {
            com.aether.home.core.ai.DeviceProfile.tierWarning(hw, tier)?.let { NoteRow(it, Icons.Rounded.WarningAmber, AetherColors.Warn) }
            LevelSelector(
                com.aether.home.core.ai.DeviceProfile.contextChoices, s.aiContextSize,
                { if (it == 0) "Auto (${auto.contextSize})" else "$it" },
                { v -> c.appScope.launch { c.settings.setAiContextSize(v); c.llm.unloadNow() } },
                description = { "Kontextgröße: wie viel Gesprächsverlauf die KI sieht. Größer = mehr Arbeitsspeicher." },
            )
            LevelSelector(
                listOf(0) + (1..hw.cpuCores.coerceAtMost(8)).toList(), s.aiThreads,
                { if (it == 0) "Auto (${auto.threads})" else "$it" },
                { v -> c.appScope.launch { c.settings.setAiThreads(v); c.llm.unloadNow() } },
                description = { "CPU-Threads: mehr ist nicht immer schneller – die kleinen Kerne bremsen die großen." },
            )
            NoteRow(
                "Antworten sind auf ca. ${auto.maxResponseTokens} Tokens begrenzt (kurz wie ein Sprachassistent). Das Modell wird per mmap ohne mlock geladen " +
                    "und bleibt so im echten Arbeitsspeicher, statt über „RAM Plus“ ausgelagert zu werden.",
                Icons.Rounded.Info,
            )
        }
    }

    AetherCard(title = "Eigenes Modell importieren", icon = Icons.Rounded.UploadFile) {
        Text(
            "Unterstützt werden GGUF-Modelle für llama.cpp (empfohlen: Q4_K_M), z. B. andere Instruct-Modelle von Hugging Face. " +
                "Die Datei wird in den privaten App-Speicher kopiert; das Original kannst du danach löschen. Alte MediaPipe-Modelle (.task) laufen weiter.",
            style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim,
        )
        OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text("Datei auswählen") }
        importMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AetherColors.Accent2) }
    }

    AetherCard(title = "Gespräch", icon = Icons.Rounded.Forum) {
        SwitchRow(
            "Live-Gespräch", s.conversationMode,
            { on -> c.appScope.launch { c.settings.setConversationMode(on) } },
            subtitle = "Nach jeder Antwort hört Aether kurz weiter zu – du kannst einfach weiterreden, ohne erneut „Aether“ zu sagen. Beenden mit „Danke, das war's“ oder einfach schweigen.",
        )
        SwitchRow(
            "Zusammenhang verstehen", s.useContext,
            { on -> c.appScope.launch { c.settings.setUseContext(on) } },
            subtitle = "Anschlussfragen wie „und morgen?“ oder „was ist mit Hamburg?“ beziehen sich auf die vorherige Frage. Die KI kennt außerdem die letzten Nachrichten.",
        )
        NoteRow("Rückfragen von Aether („Soll ich das ausführen?“) kannst du immer direkt beantworten – auch ohne Live-Gespräch.", Icons.Rounded.Info)
    }

    if (s.experienceLevel.shows(ExperienceLevel.EXPERT)) {
        AetherCard(title = "Prompt-Format (Experten)", icon = Icons.Rounded.Memory) {
            LevelSelector(
                listOf("", "CHATML", "GEMMA", "LLAMA3", "PLAIN"), s.aiTemplateOverride,
                { if (it.isBlank()) "Automatisch" else it },
                { v -> c.appScope.launch { c.settings.setAiTemplateOverride(v) } },
                description = { "Nur ändern, wenn ein importiertes Modell wirre Antworten gibt." },
            )
        }
    }
}

@Composable
private fun ModelCard(
    m: LocalModel,
    state: ModelState,
    active: Boolean,
    recommended: Boolean,
    fits: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onUse: () -> Unit,
    onDisable: () -> Unit,
    onDelete: () -> Unit,
) {
    AetherCard(highlighted = active) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.Psychology, tint = if (active) AetherColors.Accent else AetherColors.TextDim)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.name, style = MaterialTheme.typography.titleSmall)
                    if (active) Badge("Aktiv", AetherColors.Ok)
                    if (recommended && !active) Badge("Empfohlen", AetherColors.Accent)
                }
                Text(
                    listOfNotNull("${m.sizeMb} MB", m.license.takeIf { it.isNotBlank() }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = AetherColors.TextFaint,
                )
            }
        }
        if (m.description.isNotBlank()) Text(m.description, style = MaterialTheme.typography.bodySmall, color = AetherColors.TextDim)
        if (!fits) NoteRow("Für dieses Gerät eigentlich zu groß – kann langsam sein oder andere Apps verdrängen.", Icons.Rounded.WarningAmber, AetherColors.Warn)
        when (state) {
            is ModelState.Downloading -> {
                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${state.doneMb} / ${if (state.totalMb > 0) state.totalMb else m.sizeMb} MB", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = onCancel) { Text("Abbrechen") }
                }
            }
            ModelState.Installed -> Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (active) OutlinedButton(onClick = onDisable) { Text("KI ausschalten") } else Button(onClick = onUse) { Text("Verwenden") }
                TextButton(onClick = onDelete) { Text("Löschen") }
            }
            ModelState.NotInstalled -> if (m.url.isNotBlank()) Button(onClick = onDownload) { Text("Herunterladen (${m.sizeMb} MB)") }
            is ModelState.Failed -> {
                NoteRow(state.message, Icons.Rounded.WarningAmber, AetherColors.Warn)
                if (m.url.isNotBlank()) Button(onClick = onDownload) { Text("Erneut versuchen") }
            }
        }
        if (state == ModelState.Installed && active) NoteRow("Antworten kommen von diesem Modell, sobald keine feste Funktion passt.", Icons.Rounded.CheckCircle, AetherColors.Ok)
    }
}

