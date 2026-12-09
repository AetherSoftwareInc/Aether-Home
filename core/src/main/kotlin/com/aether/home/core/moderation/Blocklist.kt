package com.aether.home.core.moderation

/**
 * Regelbasierte Sperrliste. Format pro Zeile (siehe auch assets/moderation/blocklist_de.txt):
 *
 * ```
 * # Kommentar
 * insult:penner            -> exaktes Wort
 * insult:idiot*            -> Wortanfang ("idioten", "idiotisch")
 * insult:*arschloch*       -> Teilwort, auch in Komposita ("riesenarschloch")
 * threat:ich bring dich um -> Phrase (mehrere Wörter)
 * allow:idiotensicher      -> Ausnahme gegen Fehlalarme ("Scunthorpe-Problem")
 * ```
 *
 * Kategorien: insult, hate, threat, harassment, spam, allow.
 */
class Blocklist private constructor(
    private val exact: Map<String, ModerationCategory>,
    private val prefixes: List<Pair<String, ModerationCategory>>,
    private val infixes: List<Pair<String, ModerationCategory>>,
    private val phrases: List<Pair<String, ModerationCategory>>,
    private val allow: Set<String>,
) {

    data class Match(val category: ModerationCategory, val term: String)

    val size: Int get() = exact.size + prefixes.size + infixes.size + phrases.size

    /** Erwartet Tokens aus [TextNormalizer.tokens]. */
    fun match(tokens: List<String>): Match? {
        val collapsed = tokens.map(TextNormalizer::collapseRepeats)
        for (t in collapsed) {
            if (t in allow) continue
            exact[t]?.let { return Match(it, t) }
            prefixes.firstOrNull { t.startsWith(it.first) }?.let { return Match(it.second, t) }
            infixes.firstOrNull { t.contains(it.first) }?.let { return Match(it.second, t) }
        }
        if (phrases.isNotEmpty()) {
            val joined = collapsed.joinToString(separator = " ", prefix = " ", postfix = " ")
            phrases.firstOrNull { joined.contains(" ${it.first} ") }?.let { return Match(it.second, it.first) }
        }
        return null
    }

    companion object {
        fun parse(lines: Iterable<String>): Blocklist {
            val exact = HashMap<String, ModerationCategory>()
            val prefixes = mutableListOf<Pair<String, ModerationCategory>>()
            val infixes = mutableListOf<Pair<String, ModerationCategory>>()
            val phrases = mutableListOf<Pair<String, ModerationCategory>>()
            val allow = HashSet<String>()

            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val sep = line.indexOf(':')
                if (sep <= 0) continue
                val kind = line.substring(0, sep).trim().lowercase()
                val term = line.substring(sep + 1).trim()
                val startsWild = term.startsWith("*")
                val endsWild = term.endsWith("*")
                val words = TextNormalizer.tokens(term.trim('*')).map(TextNormalizer::collapseRepeats)
                if (words.isEmpty()) continue

                if (kind == "allow") {
                    allow += words.joinToString("")
                    continue
                }
                val category = when (kind) {
                    "insult" -> ModerationCategory.INSULT
                    "hate" -> ModerationCategory.HATE
                    "threat" -> ModerationCategory.THREAT
                    "harassment" -> ModerationCategory.HARASSMENT
                    "spam" -> ModerationCategory.SPAM
                    else -> continue
                }
                when {
                    words.size > 1 -> phrases += words.joinToString(" ") to category
                    startsWild && endsWild -> infixes += words[0] to category
                    endsWild -> prefixes += words[0] to category
                    else -> exact[words[0]] = category
                }
            }
            return Blocklist(exact, prefixes, infixes, phrases, allow)
        }
    }
}
