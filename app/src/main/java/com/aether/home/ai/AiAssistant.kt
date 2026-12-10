package com.aether.home.ai

import com.aether.home.connectors.ConnectorRepository
import com.aether.home.core.ai.ChatTemplate
import com.aether.home.core.ai.DeviceProfile
import com.aether.home.core.ai.LlmTuning
import com.aether.home.core.ai.CommandExtractor
import com.aether.home.core.ai.HistoryWindow
import com.aether.home.core.ai.LocalModel
import com.aether.home.core.ai.SentenceStream
import com.aether.home.core.ai.SystemPrompt
import com.aether.home.core.ai.Turn
import com.aether.home.core.settings.DetailLevel
import com.aether.home.data.SettingsRepository
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Verbindet Gesprächsverlauf, System-Anweisung und lokales Modell.
 * Die KI antwortet frei – oder übersetzt einen Wunsch in einen klaren Befehl (<befehl>…</befehl>),
 * den die bewährten Befehle (Timer, Konnektoren …) dann ausführen.
 */
class AiAssistant(
    private val context: android.content.Context,
    private val models: ModelManager,
    val llm: LocalLlm,
    private val settings: SettingsRepository,
    private val connectors: ConnectorRepository,
) {
    /** [streamed]: die Sätze wurden bereits über onSentence ausgegeben. */
    data class Answer(val speech: String, val command: String?, val streamed: Boolean)

    /** Aktives, installiertes Modell – oder null (dann antwortet Aether ohne KI). */
    suspend fun active(): Pair<LocalModel, File>? {
        val id = settings.current().aiModelId
        if (id.isBlank()) return null
        val m = models.byId(id) ?: return null
        return if (models.isInstalled(m)) m to models.fileFor(m) else null
    }

    /** Kontextgröße/Threads/Antwortlänge passend zu Gerät, Modellstufe und Einstellungen. */
    suspend fun tuning(model: LocalModel): LlmTuning {
        val s = settings.current()
        val hw = Hardware.info(context)
        val tier = model.modelTier ?: DeviceProfile.recommendedTier(hw)
        val t = DeviceProfile.tuning(hw, tier, brief = s.detailLevel == DetailLevel.BRIEF, contextOverride = s.aiContextSize, threadsOverride = s.aiThreads)
        // Importierte Modelle (MediaPipe) haben ihre eigene feste Kontextgröße.
        return if (model.isGguf) t else t.copy(contextSize = model.maxTokens)
    }

    suspend fun preload() {
        active()?.let { (m, f) -> llm.preload(m, f, tuning(m)) }
    }

    private fun abilities(): List<String> {
        val base = listOf("Timer stellen", "Wecker stellen", "an etwas erinnern", "Dinge auf die Einkaufsliste setzen oder entfernen")
        val fromConnectors = connectors.installed.value
            .filter { it.state.enabled }
            .flatMap { c -> c.manifest.actions.take(3).map { it.title } }
            .distinct()
            .take(10)
        return base + fromConnectors
    }

    /**
     * Beantwortet [input] mit Verlauf [history] (ohne die aktuelle Eingabe).
     * [onSentence] wird für jeden fertigen Satz aufgerufen (zum Vorlesen), [onText] mit dem bisherigen Text.
     */
    suspend fun answer(
        input: String,
        history: List<Turn>,
        onText: (String) -> Unit,
        onSentence: (String) -> Unit,
    ): Answer? {
        val (model, file) = active() ?: return null
        val s = settings.current()
        val now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE, d. MMMM yyyy, HH:mm 'Uhr'", Locale.GERMAN))
        val system = SystemPrompt.build(
            now = now,
            place = s.placeName,
            brief = s.detailLevel == DetailLevel.BRIEF,
            commands = model.commands,
            abilities = abilities(),
        )
        val template = ChatTemplate.parse(s.aiTemplateOverride.ifBlank { model.template })
        val tuning = tuning(model)
        // Budget: ca. 3 Zeichen pro Token (Deutsch), Platz für System-Anweisung und Antwort lassen.
        val budget = ((tuning.contextSize - tuning.maxResponseTokens - 120) * 3 - system.length).coerceIn(400, 9000)
        val turns = HistoryWindow.fit(history + Turn(true, input), maxChars = budget.coerceAtLeast(400))
        val prompt = template.format(system, turns)

        val stream = SentenceStream()
        var commandSeen = false
        val raw = llm.generate(model, file, prompt, tuning, temperature = if (s.detailLevel == DetailLevel.BRIEF) 0.4f else 0.6f) { partial ->
            val cleaned = template.clean(partial)
            if (cleaned.trimStart().startsWith("<") || CommandExtractor.hasOpenTag(cleaned) || "<befehl" in cleaned.lowercase()) {
                commandSeen = true
            }
            if (!commandSeen) {
                onText(cleaned)
                stream.feed(cleaned).forEach(onSentence)
            }
        }
        val cleaned = template.clean(raw)
        val extracted = CommandExtractor.extract(cleaned)
        if (!commandSeen) stream.finish(cleaned)?.let(onSentence)
        return Answer(speech = extracted.speech, command = extracted.command, streamed = !commandSeen)
    }
}
