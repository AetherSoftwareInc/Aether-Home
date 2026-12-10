package com.aether.home.core.ai

import com.aether.home.core.connectors.StoreSearch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/* ════════════════════════════════════════════════════════════════════════════════════════
 * PHASE 2 – KI-GEHIRN (reines Kotlin, unit-getestet):
 *  - FollowUpResolver: „Wie wird das Wetter in Hamburg?“ → „und morgen?“ wird zu einer vollständigen Frage.
 *  - ChatTemplate: Gesprächsverlauf im Format des jeweiligen lokalen Modells (Gemma, Qwen/ChatML, Llama 3).
 *  - CommandExtractor: Das Modell darf freie Sätze in einen klaren Befehl übersetzen (<befehl>…</befehl>),
 *    der dann von den bewährten, deterministischen Befehlen ausgeführt wird.
 *  - SentenceStream: Antworten Satz für Satz vorlesen, während das Modell noch schreibt.
 *  - Modellkatalog + Empfehlung nach Arbeitsspeicher.
 * ════════════════════════════════════════════════════════════════════════════════════════ */

data class Turn(val user: Boolean, val text: String)

/**
 * Ergänzt kurze Anschlussfragen um den Zusammenhang der vorherigen Frage.
 * Bewusst regelbasiert: funktioniert auch ohne KI-Modell und ist vorhersagbar.
 */
object FollowUpResolver {

    private val dateWords = listOf(
        "übermorgen", "uebermorgen", "heute", "morgen", "gestern", "heute abend", "morgen früh", "am wochenende",
        "montag", "dienstag", "mittwoch", "donnerstag", "freitag", "samstag", "sonntag",
    )
    private val starters = Regex(
        "^(und|aber|dann|was ist mit|wie ist es mit|wie sieht es mit|wie siehts mit|wie sieht's mit|und wie ist es mit|und was ist mit|und wie|und was|auch)\\b\\s*",
        RegexOption.IGNORE_CASE,
    )
    private val placeRe = Regex("\\b(in|für|fuer|bei)\\s+([A-ZÄÖÜ][\\wäöüß-]+(?:\\s+[A-ZÄÖÜ][\\wäöüß-]+)?)")

    /** true, wenn [input] wie eine Ellipse aussieht („und morgen?“, „was ist mit Hamburg?“). */
    fun isFollowUp(input: String): Boolean {
        val t = input.trim().trimEnd('?', '.', '!')
        val words = t.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 6) return false
        return starters.containsMatchIn(t) || (words.size <= 2 && dateWords.any { t.equals(it, true) })
    }

    /**
     * Gibt die vervollständigte Frage zurück – oder [input] unverändert, wenn kein Zusammenhang erkennbar ist.
     * [previousUser]: die letzte Nutzer-Anfrage (bereits selbst aufgelöst).
     */
    fun resolve(input: String, previousUser: String?): String {
        val prev = previousUser?.trim()?.trimEnd('?', '.', '!') ?: return input
        if (prev.isBlank() || !isFollowUp(input)) return input
        val rest = input.trim().trimEnd('?', '.', '!').replace(starters, "").trim()
        if (rest.isBlank()) return input
        val restLower = rest.lowercase()

        // 1) Neue Zeitangabe ersetzt die alte (oder wird ergänzt).
        val newDate = dateWords.sortedByDescending { it.length }.firstOrNull { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(restLower) }
        // 2) Neuer Ort: „und in Hamburg?“ / „was ist mit Hamburg?“
        val newPlace = placeRe.find(rest)?.groupValues?.get(2)
            ?: rest.takeIf { newDate == null && it.split(" ").size <= 3 && it.first().isUpperCase() }?.removePrefix("mit ")

        var result = prev
        if (newDate != null) {
            val oldDate = dateWords.sortedByDescending { it.length }.firstOrNull { Regex("\\b${Regex.escape(it)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(result) }
            result = if (oldDate != null) result.replace(Regex("\\b${Regex.escape(oldDate)}\\b", RegexOption.IGNORE_CASE), newDate)
            else "$result $newDate"
        }
        if (newPlace != null) {
            val m = placeRe.find(result)
            result = if (m != null) result.replaceRange(m.groups[2]!!.range, newPlace) else "$result in $newPlace"
        }
        if (result == prev) {
            // Unbekannte Ergänzung: Zusammenhang für das Sprachmodell mitgeben.
            return "$prev – $rest"
        }
        return "$result?"
    }
}

/** Gesprächsende im Live-Modus („danke, das war's“, „tschüss“). */
object ConversationEnd {
    private val phrases = listOf(
        "danke das wars", "danke das war es", "das wars", "das war es", "das war alles", "tschuess", "tschuss", "ciao",
        "nichts", "nein danke", "stopp", "stop", "ende", "fertig", "gute nacht", "nichts mehr", "passt danke", "danke",
    )

    fun isEnd(input: String): Boolean {
        val f = StoreSearch.fold(input.replace("'", "").replace("’", ""))
        return phrases.any { f == it || (f.split(' ').size <= 4 && f.endsWith(it) && it.length > 4) }
    }
}

enum class ChatTemplate { GEMMA, CHATML, LLAMA3, PLAIN;

    /** Baut den kompletten Prompt inkl. Verlauf; endet mit dem Beginn der Modell-Antwort. */
    fun format(system: String, turns: List<Turn>): String = buildString {
        when (this@ChatTemplate) {
            GEMMA -> {
                // Gemma kennt keine System-Rolle: Anweisungen in die erste Nutzer-Nachricht.
                turns.forEachIndexed { i, t ->
                    append(if (t.user) "<start_of_turn>user\n" else "<start_of_turn>model\n")
                    if (i == 0 && t.user) append(system).append("\n\n")
                    append(t.text).append("<end_of_turn>\n")
                }
                append("<start_of_turn>model\n")
            }
            CHATML -> {
                append("<|im_start|>system\n").append(system).append("<|im_end|>\n")
                turns.forEach { t -> append(if (t.user) "<|im_start|>user\n" else "<|im_start|>assistant\n").append(t.text).append("<|im_end|>\n") }
                append("<|im_start|>assistant\n")
            }
            LLAMA3 -> {
                append("<|begin_of_text|><|start_header_id|>system<|end_header_id|>\n\n").append(system).append("<|eot_id|>")
                turns.forEach { t ->
                    append(if (t.user) "<|start_header_id|>user<|end_header_id|>\n\n" else "<|start_header_id|>assistant<|end_header_id|>\n\n")
                    append(t.text).append("<|eot_id|>")
                }
                append("<|start_header_id|>assistant<|end_header_id|>\n\n")
            }
            PLAIN -> {
                append(system).append("\n\n")
                turns.forEach { t -> append(if (t.user) "Nutzer: " else "Aether: ").append(t.text).append('\n') }
                append("Aether: ")
            }
        }
    }

    /** Entfernt Steuer-Tokens, falls das Modell sie mit ausgibt. */
    fun clean(output: String): String = ThinkFilter.strip(output)
        .replace(Regex("<\\|im_end\\|>|<\\|im_start\\|>\\w*|<end_of_turn>|<start_of_turn>\\w*|<\\|eot_id\\|>|<\\|end_of_text\\|>|<eos>"), "")
        .substringBefore("\nNutzer:")
        .trim()

    companion object {
        fun parse(name: String?): ChatTemplate = entries.firstOrNull { it.name.equals(name, true) } ?: CHATML
    }
}

/**
 * Entfernt „Denk“-Ausgaben (<think>…</think>), falls ein Modell sie trotz Anweisung erzeugt.
 * Ein noch offener <think>-Block wird während des Streamings komplett verborgen,
 * damit nie ein Gedankengang vorgelesen wird.
 */
object ThinkFilter {
    private val closed = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    private val open = Regex("<think>[\\s\\S]*$", RegexOption.IGNORE_CASE)
    private val partialTag = Regex("<(t(h(i(nk?)?)?)?)?$", RegexOption.IGNORE_CASE)

    fun strip(text: String): String = text.replace(closed, "").replace(open, "").replace(partialTag, "")
}

/**
 * Hält den Verlauf kurz genug für kleine Modelle: neueste Beiträge zuerst, bis zum Zeichenbudget
 * (≈ 4 Zeichen pro Token). Der erste Beitrag ist immer eine Nutzer-Nachricht.
 */
object HistoryWindow {
    fun fit(turns: List<Turn>, maxChars: Int, maxTurns: Int = 12): List<Turn> {
        val out = ArrayDeque<Turn>()
        var used = 0
        for (t in turns.asReversed()) {
            if (out.size >= maxTurns) break
            val len = t.text.length + 16
            if (used + len > maxChars && out.isNotEmpty()) break
            out.addFirst(t.copy(text = t.text.take(maxChars)))
            used += len
        }
        while (out.isNotEmpty() && !out.first().user) out.removeFirst()
        return out.toList()
    }
}

/** Liest einen vom Modell vorgeschlagenen Befehl aus der Antwort: <befehl>Timer 10 Minuten</befehl>. */
object CommandExtractor {
    private val re = Regex("<\\s*befehl\\s*>(.*?)<\\s*/\\s*befehl\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val open = Regex("<\\s*befehl\\s*>", RegexOption.IGNORE_CASE)

    data class Extracted(val command: String?, val speech: String)

    fun extract(output: String): Extracted {
        val m = re.find(output)
        val command = m?.groupValues?.get(1)?.trim()?.trim('"', '„', '“')?.takeIf { it.isNotBlank() && it.length <= 200 }
        val speech = output.replace(re, " ").replace(open, " ").replace(Regex("\\s+"), " ").trim()
        return Extracted(command, speech)
    }

    /** true, solange ein <befehl> begonnen, aber noch nicht geschlossen wurde (beim Streamen nicht vorlesen). */
    fun hasOpenTag(partial: String): Boolean = open.findAll(partial).count() > Regex("<\\s*/\\s*befehl\\s*>", RegexOption.IGNORE_CASE).findAll(partial).count()
}

/** Zerlegt einen wachsenden Text in fertige Sätze (für Vorlesen während der Generierung). */
class SentenceStream {
    private var emitted = 0
    private var firstChunk = true

    private companion object { const val FIRST_CLAUSE_MIN = 24 }

    /** Gibt neu abgeschlossene Sätze aus [fullText] zurück. */
    fun feed(fullText: String): List<String> {
        val out = mutableListOf<String>()
        var start = emitted
        var i = emitted
        while (i < fullText.length) {
            val c = fullText[i]
            val endsSentence = ((c == '.' || c == '!' || c == '?' || c == '\n') &&
                (i + 1 < fullText.length && fullText[i + 1].isWhitespace()) &&
                !(c == '.' && i > 0 && fullText[i - 1].isDigit())) || // „3. Dezember“, „1.5“
                // Erster Teilsatz: schon am Komma/Doppelpunkt vorlesen, wenn er lang genug ist (schnellerer Start).
                (firstChunk && (c == ',' || c == ';' || c == ':') && i - start >= FIRST_CLAUSE_MIN &&
                    i + 1 < fullText.length && fullText[i + 1].isWhitespace())
            if (endsSentence) {
                val s = fullText.substring(start, i + 1).trim()
                if (s.length >= 2) { out += s; firstChunk = false }
                start = i + 1
                emitted = start
            }
            i++
        }
        return out
    }

    /** Rest am Ende der Generierung. */
    fun finish(fullText: String): String? = fullText.substring(emitted.coerceAtMost(fullText.length)).trim().takeIf { it.length >= 2 }.also { emitted = fullText.length }
}

@Serializable
data class LocalModel(
    val id: String,
    val name: String,
    val description: String,
    val url: String,
    val fileName: String,
    val sizeMb: Int,
    /** Empfohlener Arbeitsspeicher des Geräts. */
    val minRamGb: Double,
    val template: String = "CHATML",
    val license: String = "",
    val sha256: String? = null,
    val maxTokens: Int = 1024,
    /** Kann das Modell zuverlässig <befehl>-Übersetzungen? (ab ~1 Mrd. Parameter) */
    val commands: Boolean = true,
    /** Stufe: eco / standard / pro (siehe [ModelTier]). */
    val tier: String = "",
) {
    /** GGUF (llama.cpp) oder .task (MediaPipe, nur für importierte Altmodelle). */
    val isGguf: Boolean get() = fileName.endsWith(".gguf", ignoreCase = true)
    val modelTier: ModelTier? get() = ModelTier.of(tier)
}

@Serializable
data class ModelCatalog(val version: Int = 1, val models: List<LocalModel> = emptyList()) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(raw: String): ModelCatalog? = runCatching { json.decodeFromString<ModelCatalog>(raw) }.getOrNull()
    }
}

object ModelAdvisor {
    /** Größtes Modell, das bequem in den Arbeitsspeicher passt (sonst das kleinste). */
    fun recommend(totalRamMb: Long, models: List<LocalModel>, cpuCores: Int = 8): LocalModel? {
        val wanted = DeviceProfile.recommendedTier(HardwareInfo(totalRamMb, cpuCores))
        models.firstOrNull { it.modelTier == wanted }?.let { return it }
        val ramGb = totalRamMb / 1024.0
        return models.filter { it.minRamGb <= ramGb + 0.25 }.maxByOrNull { it.sizeMb } ?: models.minByOrNull { it.sizeMb }
    }

    fun fits(totalRamMb: Long, model: LocalModel): Boolean = model.minRamGb <= totalRamMb / 1024.0 + 0.25
}

/** System-Anweisung für das lokale Modell – kurz, weil kleine Modelle lange Prompts schlecht verkraften. */
object SystemPrompt {
    fun build(now: String, place: String, brief: Boolean, commands: Boolean, abilities: List<String>): String = buildString {
        append("Du bist Aether, ein freundlicher Sprachassistent im Zuhause. ")
        append("Antworte immer auf Deutsch, sofort und direkt mit der fertigen Antwort – ohne Nachdenken, ohne Einleitung, ohne Wiederholung der Frage. ")
        append(if (brief) "Höchstens ein kurzer Satz. " else "Extrem kurz und natürlich gesprochen, höchstens zwei kurze Sätze. ")
        append("Keine Listen, kein Markdown, keine Emojis. Wenn du etwas nicht weißt, sag es ehrlich. ")
        append("Beziehe dich auf das bisherige Gespräch, wenn die Frage daran anschließt. ")
        append("Jetzt: $now. Ort: $place.")
        if (commands && abilities.isNotEmpty()) {
            append("\n\nWenn der Nutzer etwas tun lassen will, das Aether kann, antworte NUR mit dem passenden Befehl in diesem Format: ")
            append("<befehl>klarer deutscher Befehl</befehl>\n")
            append("Aether kann: ").append(abilities.joinToString("; ")).append('.')
            append("\nBeispiele:\nNutzer: Sag mir in einer Viertelstunde wegen dem Ofen Bescheid\nAether: <befehl>Erinnere mich in 15 Minuten an den Ofen</befehl>\n")
            append("Nutzer: Wir haben keine Milch mehr\nAether: <befehl>Setz Milch auf die Einkaufsliste</befehl>")
        }
    }
}
