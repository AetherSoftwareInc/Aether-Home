package com.aether.home.core.connectors

/**
 * Ordnet eine Eingabe („schreib Anna per WhatsApp ich komme später“) der passenden
 * Konnektor-Aktion zu – anhand der `utterances` aus den Manifesten.
 *
 * Muster-Syntax:
 *   {name}         Platzhalter (wird zum Parameter)
 *   [wort]         optionales Wort/optionale Wortgruppe, z. B. "[bitte] [mach] licht an"
 *   (an|ein)       Alternativen
 * Groß-/Kleinschreibung und Umlaut-Schreibweisen (ä/ae) sind egal; Satzzeichen am Ende werden ignoriert.
 * Erkannte Parameterwerte behalten die Originalschreibweise der Eingabe.
 */
class CommandMatcher(entries: List<Entry>) {

    data class Entry(val connectorId: String, val actionId: String, val utterance: String)

    data class Match(
        val connectorId: String,
        val actionId: String,
        val params: Map<String, String>,
        /** Anteil der Eingabe, der durch feste Wörter abgedeckt ist (0..1) – höher = sicherer. */
        val confidence: Double,
    )

    private class Compiled(val entry: Entry, val regex: Regex, val slots: List<String>, val literalWeight: Int)

    private val compiled: List<Compiled> = entries.mapNotNull { compile(it) }

    fun match(input: String): Match? {
        val text = clean(input)
        if (text.isEmpty()) return null
        var best: Match? = null
        for (c in compiled) {
            val m = c.regex.matchEntire(text) ?: continue
            val params = c.slots.mapIndexed { i, name -> name to m.groupValues[i + 1].trim() }.toMap()
            if (params.values.any { it.isEmpty() }) continue
            val slotChars = params.values.sumOf { it.length }
            val confidence = ((text.length - slotChars).toDouble() / text.length).coerceIn(0.0, 1.0)
            val candidate = Match(c.entry.connectorId, c.entry.actionId, params, confidence)
            // Bevorzugt: mehr feste Wörter, dann höhere Abdeckung.
            if (best == null || confidence > best.confidence + 1e-9 ||
                (kotlin.math.abs(confidence - best.confidence) < 1e-9 && c.literalWeight > weightOf(best))
            ) {
                best = candidate
            }
        }
        return best
    }

    private fun weightOf(m: Match) = compiled.firstOrNull { it.entry.connectorId == m.connectorId && it.entry.actionId == m.actionId }?.literalWeight ?: 0

    companion object {
        private val trailing = Regex("[\\s.!?,;:]+$")
        private val spaces = Regex("\\s+")

        fun clean(input: String): String = input.trim().replace(trailing, "").replace(spaces, " ")

        private fun compile(e: Entry): Compiled? {
            val slots = mutableListOf<String>()
            var literal = 0
            val sb = StringBuilder()
            val tokens = tokenize(e.utterance.trim().lowercase())
            if (tokens.isEmpty()) return null
            tokens.forEachIndexed { i, t ->
                // Wörter dürfen auch durch Komma & Co. getrennt sein („Schau mal, was ist das?“ – so liefert es die Spracherkennung).
                val sep = if (i == 0) "" else "[,;:]?\\s+"
                when {
                    t.startsWith("{") -> {
                        slots += t.removeSurrounding("{", "}")
                        // Immer „genügsam“: matchEntire erzwingt trotzdem das Ende, und optionale
                        // Wörter danach („auf {brightness} [prozent]“) bleiben außerhalb des Werts.
                        sb.append(sep).append("(.+?)")
                    }
                    t.startsWith("[") -> {
                        val innerRaw = t.removeSurrounding("[", "]").trim()
                        val inner = if ('|' in innerRaw) word("($innerRaw)") else innerRaw.split(spaces).joinToString("\\s+") { word(it) }
                        // optional: Trenner gehört mit in die optionale Gruppe
                        sb.append("(?:").append(sep).append(inner).append(")?")
                        if (i == 0) sb.append("\\s*")
                    }
                    else -> {
                        literal += t.length
                        sb.append(sep).append(word(t))
                    }
                }
            }
            if (literal == 0) return null // reine Platzhalter-Muster würden alles treffen
            val pattern = sb.toString().replace("\\s*[,;:]?\\s+", "[,;:]?\\s*")
            return Compiled(e, Regex(pattern, setOf(RegexOption.IGNORE_CASE)), slots, literal)
        }

        /** Zerlegt in Wörter, {slots}, [optionale Gruppen] und (a|b)-Alternativen. */
        private fun tokenize(s: String): List<String> {
            val out = mutableListOf<String>()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c.isWhitespace() -> i++
                    c == '{' || c == '[' || c == '(' -> {
                        val close = when (c) { '{' -> '}'; '[' -> ']'; else -> ')' }
                        val end = s.indexOf(close, i).takeIf { it > i } ?: (s.length - 1)
                        out += s.substring(i, end + 1)
                        i = end + 1
                    }
                    else -> {
                        var j = i
                        while (j < s.length && !s[j].isWhitespace() && s[j] !in "{[(") j++
                        out += s.substring(i, j)
                        i = j
                    }
                }
            }
            return out
        }

        /** Ein festes Wort (oder eine (a|b)-Alternative) als umlaut-tolerantes Regex. */
        private fun word(t: String): String {
            if (t.startsWith("(") && t.endsWith(")")) {
                return t.removeSurrounding("(", ")").split('|').joinToString("|", "(?:", ")") { alt ->
                    alt.trim().split(spaces).joinToString("\\s+") { letters(it) }
                }
            }
            return letters(t)
        }

        private fun letters(w: String): String = buildString {
            for (ch in w) {
                append(
                    when (ch) {
                        'ä' -> "(?:ä|ae)"
                        'ö' -> "(?:ö|oe)"
                        'ü' -> "(?:ü|ue)"
                        'ß' -> "(?:ß|ss)"
                        else -> Regex.escape(ch.toString()).let { if (it.length > 1 && ch.isLetterOrDigit()) ch.toString() else it }
                    },
                )
            }
        }
    }
}
