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
    val cloud: CloudLlm,
) {
    /**
     * [streamed]: die Sätze wurden bereits über onSentence ausgegeben.
     * [cloud]: Antwort kam von Cloud-KI; [fallbackReason]: warum lokal geantwortet wurde (null = regulär).
     */
    data class Answer(
        val speech: String,
        val command: String?,
        val streamed: Boolean,
        val cloud: Boolean = false,
        val fallbackReason: String? = null,
    )

    /** Kann Aether überhaupt mit KI antworten (Cloud erreichbar ODER lokales Modell installiert)? */
    suspend fun available(): Boolean {
        val local = active() != null
        return cloud.decide(localAvailable = local).route != com.aether.home.core.cloud.AiRoute.NONE
    }

    suspend fun unavailableReason(): String? {
        val s = settings.current()
        val decision = cloud.decide(localAvailable = active() != null, s = s)
        if (decision.route != com.aether.home.core.cloud.AiRoute.NONE) return null
        return when (decision.reason) {
            com.aether.home.core.cloud.RouteReason.NO_KEY -> null
            else -> "Cloud-KI (${s.cloudProvider.label}) nicht verfügbar: ${decision.reason.text}."
        }
    }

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

    /** Lokales Modell nur vorladen, wenn es gerade wirklich gebraucht wird (Cloud nicht verfügbar). */
    suspend fun preload() {
        val a = active() ?: return
        if (cloud.decide(localAvailable = true).cloud) return
        llm.preload(a.first, a.second, tuning(a.first))
    }

    private fun abilities(cloudModel: Boolean): List<String> {
        val base = listOf("Timer stellen", "Wecker stellen", "an etwas erinnern", "Dinge auf die Einkaufsliste setzen oder entfernen")
        val fromConnectors = connectors.installed.value
            .filter { it.state.enabled }
            .flatMap { c -> c.manifest.actions.take(if (cloudModel) 6 else 3).map { it.title } }
            .distinct()
            .take(if (cloudModel) 40 else 10)
        return base + fromConnectors
    }

    /** Mini-Memory („Merk dir …“) als kurzer Kontext; leer im Gastmodus (setzt der AppContainer). */
    @Volatile var memoryContext: (String) -> String = { "" }

    private fun memoryNote(input: String, maxChars: Int): String {
        val m = runCatching { memoryContext(input) }.getOrDefault("").take(maxChars)
        return if (m.isBlank()) "" else "\nDas hat dir der Nutzer zum Merken gesagt (nur nutzen, wenn es passt): $m"
    }

    private fun nowText(): String =
        LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE, d. MMMM yyyy, HH:mm 'Uhr'", Locale.GERMAN))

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
        val local = active()
        val decision = cloud.decide(localAvailable = local != null)
        if (decision.cloud) {
            try {
                return answerCloud(input, history, onText, onSentence)
            } catch (e: CloudException) {
                if (local == null) throw e
                // nahtlos lokal weiter
                return answerLocal(local, input, history, onText, onSentence)
                    .copy(fallbackReason = "Cloud-KI nicht erreichbar (${com.aether.home.core.cloud.CloudErrors.describe(e.failure)}) – lokale KI")
            }
        }
        if (local == null) return null
        val reason = when (decision.reason) {
            com.aether.home.core.cloud.RouteReason.DISABLED, com.aether.home.core.cloud.RouteReason.NO_KEY -> null
            else -> decision.reason.text
        }
        return answerLocal(local, input, history, onText, onSentence).copy(fallbackReason = reason)
    }

    /** Cloud-KI: OpenAI-kompatible Nachrichten, Token-Streaming, Satz-für-Satz-Ausgabe. */
    private suspend fun answerCloud(
        input: String,
        history: List<Turn>,
        onText: (String) -> Unit,
        onSentence: (String) -> Unit,
    ): Answer {
        val s = settings.current()
        val brief = s.detailLevel == DetailLevel.BRIEF
        val system = SystemPrompt.build(now = nowText(), place = s.placeName, brief = brief, commands = true, abilities = abilities(cloudModel = true)) + memoryNote(input, 2_000)
        val turns = HistoryWindow.fit(history + Turn(true, input), maxChars = 12_000)
        val messages = buildList {
            add(com.aether.home.core.cloud.CloudMessage("system", system))
            turns.forEach { add(com.aether.home.core.cloud.CloudMessage(if (it.user) "user" else "assistant", it.text)) }
        }
        val stream = SentenceStream()
        val text = StringBuilder()
        var commandSeen = false
        val maxTokens = when (s.detailLevel) {
            DetailLevel.BRIEF -> 120
            DetailLevel.BALANCED -> 260
            else -> 600
        }
        val raw = cloud.stream(messages, maxTokens = maxTokens, temperature = if (brief) 0.4f else 0.6f) { piece ->
            text.append(piece)
            val partial = text.toString()
            if (partial.trimStart().startsWith("<") || CommandExtractor.hasOpenTag(partial) || "<befehl" in partial.lowercase()) commandSeen = true
            if (!commandSeen) {
                onText(partial)
                stream.feed(partial).forEach(onSentence)
            }
        }
        val extracted = CommandExtractor.extract(raw)
        if (!commandSeen) stream.finish(raw)?.let(onSentence)
        return Answer(speech = extracted.speech, command = extracted.command, streamed = !commandSeen, cloud = true)
    }

    /** Lokales llama.cpp-Modell (Ausweichlösung bzw. Privatsphäre-/Lokal-Modus). */
    private suspend fun answerLocal(
        local: Pair<LocalModel, File>,
        input: String,
        history: List<Turn>,
        onText: (String) -> Unit,
        onSentence: (String) -> Unit,
    ): Answer {
        val (model, file) = local
        val s = settings.current()
        val system = SystemPrompt.build(
            now = nowText(),
            place = s.placeName,
            brief = s.detailLevel == DetailLevel.BRIEF,
            commands = model.commands,
            abilities = abilities(cloudModel = false),
        ) + memoryNote(input, 600)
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
