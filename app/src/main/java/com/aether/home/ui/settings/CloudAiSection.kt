package com.aether.home.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.home.core.cloud.SambaNova
import com.aether.home.ui.components.AetherCard
import com.aether.home.ui.components.LocalAppContainer
import com.aether.home.ui.components.NoteRow
import com.aether.home.ui.components.SwitchRow
import com.aether.home.ui.theme.AetherColors
import com.aether.home.ui.theme.Spacing
import kotlinx.coroutines.launch

/** SambaNova-First: Cloud-KI hat Vorrang, lokale KI nur als Ausweichlösung. */
@Composable
internal fun CloudAiSection() {
    val c = LocalAppContainer.current
    val s = rememberSettings()
    val ui by c.cloud.ui.collectAsStateWithLifecycle()
    val online by c.connectivity.isOnline.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var key by remember(s.cloudApiKey) { mutableStateOf(s.cloudApiKey) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember(s.cloudModel) { mutableStateOf(s.cloudModel) }
    var vision by remember(s.cloudVisionModel) { mutableStateOf(s.cloudVisionModel) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    LaunchedEffect(s.cloudAiEnabled, s.cloudApiKey, s.aiLocalOnly, s.privacyMode, online) { c.cloud.decide(localAvailable = s.aiModelId.isNotBlank()) }

    AetherCard(title = "Cloud-KI (SambaNova)", icon = Icons.Rounded.Cloud) {
        Text(
            "Solange Internet da ist, beantwortet SambaNova Fragen, steuert Konnektoren und analysiert Bilder – schnell und ohne RAM-Last auf dem Gerät. " +
                "Ohne Netz, bei Fehlern oder im Privatsphäre-/Lokal-Modus übernimmt automatisch die lokale KI. Timer, Wecker, Stopp und Musik laufen immer sofort lokal.",
            style = MaterialTheme.typography.bodyMedium, color = AetherColors.TextDim,
        )
        val d = ui.decision
        val routeText = when {
            d == null -> "Status wird ermittelt …"
            d.cloud -> "Aktiv: SambaNova Cloud" + (ui.lastModel?.let { " ($it)" } ?: "")
            d.route == com.aether.home.core.cloud.AiRoute.LOCAL -> "Aktiv: lokale KI – ${d.reason.text}"
            else -> "Keine KI verfügbar – ${d.reason.text}"
        }
        NoteRow(routeText, if (d?.cloud == true) Icons.Rounded.Cloud else Icons.Rounded.CloudOff, if (d?.cloud == true) AetherColors.Ok else AetherColors.TextDim)
        ui.lastError?.let { NoteRow("Letzter Fehler: $it", Icons.Rounded.WarningAmber, AetherColors.Warn) }

        SwitchRow(
            "SambaNova zuerst verwenden",
            s.cloudAiEnabled,
            { on -> scope.launch { c.settings.setCloudAiEnabled(on) } },
            subtitle = "Aus = Aether nutzt nur die lokale KI",
            icon = Icons.Rounded.Cloud,
        )
        SwitchRow(
            "Lokal-Only-Modus",
            s.aiLocalOnly,
            { on -> scope.launch { c.settings.setAiLocalOnly(on) } },
            subtitle = "Nichts verlässt das Gerät – auch keine Bilder. (Der Privatsphäre-Modus schaltet die Cloud ebenfalls ab.)",
            icon = Icons.Rounded.Lock,
        )
        OutlinedTextField(
            key, { key = it.trim() },
            label = { Text("SambaNova-API-Key") },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            supportingText = {
                Text(
                    if (key.isBlank()) "Kostenlos unter cloud.sambanova.ai → API Keys. Wird nur im App-Speicher abgelegt (kein Backup)."
                    else if (!SambaNova.looksLikeKey(key)) "Das sieht nicht wie ein gültiger Key aus." else "Nur im App-Speicher – nie im Backup oder Quellcode.",
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            OutlinedButton(onClick = { scope.launch { c.settings.setCloudApiKey(key); testResult = "Gespeichert." } }, enabled = key != s.cloudApiKey) { Text("Key speichern") }
            TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Verbergen" else "Anzeigen") }
            OutlinedButton(
                onClick = {
                    testing = true
                    scope.launch {
                        if (key != s.cloudApiKey) c.settings.setCloudApiKey(key)
                        testResult = c.cloud.test()
                        testing = false
                    }
                },
                enabled = !testing && SambaNova.looksLikeKey(key) && online,
            ) { Text(if (testing) "Teste …" else "Verbindung testen") }
        }
        testResult?.let { NoteRow(it, Icons.Rounded.Info) }

        if (s.experienceLevel.ordinal >= 1) {
            OutlinedTextField(
                model, { model = it },
                label = { Text("Text-Modell") },
                singleLine = true,
                supportingText = { Text("Standard: ${SambaNova.DEFAULT_MODEL}. Wird es abgelehnt, probiert Aether automatisch Alternativen.") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                vision, { vision = it },
                label = { Text("Vision-Modell (Bildanalyse)") },
                singleLine = true,
                supportingText = { Text("Standard: ${SambaNova.DEFAULT_VISION_MODEL}, z. B. auch Llama-4-Scout-17B-16E-Instruct.") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (model != s.cloudModel || vision != s.cloudVisionModel) {
                OutlinedButton(onClick = { scope.launch { c.settings.setCloudModel(model); c.settings.setCloudVisionModel(vision) } }) { Text("Modelle übernehmen") }
            }
        }
        NoteRow(
            "Bei Cloud-Anfragen gehen deine Frage, der Gesprächsverlauf und ggf. das Bild an SambaNova (USA). Kamerabilder werden vorher auf 1024 px verkleinert und nicht gespeichert.",
            Icons.Rounded.Info,
        )
    }
}
