package com.aether.home.core.wakeword

data class WakeWordDecision(
    val detected: Boolean,
    /** Ähnlichkeit zum Aktivierungswort bzw. zur besten angelernten Variante (0..1). */
    val score: Double,
    /** Normalisierter Kandidat, der bewertet wurde. */
    val heard: String?,
    val reason: String,
)

/**
 * Zweite Stufe der Wake-Word-Erkennung: prüft Transkripte (inkl. N-Best-Alternativen)
 * des Spracherkenners gegen das persönliche [WakeWordProfile].
 *
 * Entscheidungslogik je Kandidat (Einzelwort oder zwei zusammengezogene Wörter, z. B. "Ae ther"):
 *  1. exakt angelernte Variante oder Grundform            -> erkannt
 *  2. exakt ein Gegenbeispiel ("Harald")                   -> abgelehnt
 *  3. Ähnlichkeit >= Schwelle UND näher am Wake-Word als an jedem Gegenbeispiel -> erkannt
 */
class WakeWordMatcher(val profile: WakeWordProfile) {

    private val target = PronunciationNormalizer.normalize(profile.spokenWord)
    private val references: List<String> = (listOf(target) + profile.aliases).filter { it.isNotEmpty() }.distinct()

    fun evaluate(alternatives: List<String>): WakeWordDecision =
        alternatives.map(::evaluate).fold(NONE) { best, d -> better(best, d) }

    fun evaluate(transcript: String): WakeWordDecision =
        candidates(transcript).map(::decide).fold(NONE) { best, d -> better(best, d) }

    /**
     * Liefert den Befehl, der direkt nach dem Wake-Word gesprochen wurde:
     * "Aether, wie spät ist es?" -> "wie spät ist es?"
     */
    fun remainderAfterWakeWord(transcript: String): String? {
        val words = transcript.split(WHITESPACE).filter { it.isNotBlank() }
        val idx = words.indexOfFirst { w ->
            val n = PronunciationNormalizer.normalize(w)
            n.length >= 2 && decide(n).detected
        }
        if (idx < 0 || idx == words.lastIndex) return null
        return words.drop(idx + 1).joinToString(" ").trim(' ', ',', '.', '!', ':').ifBlank { null }
    }

    fun candidates(transcript: String): List<String> {
        val words = transcript.split(NON_LETTERS).filter { it.isNotBlank() }
        val singles = words.map(PronunciationNormalizer::normalize)
        val pairs = words.zipWithNext { a, b -> PronunciationNormalizer.normalize(a + b) }
        return (singles + pairs).filter { it.length >= 2 }.distinct()
    }

    private fun decide(candidate: String): WakeWordDecision {
        if (candidate == target || candidate in profile.aliases) {
            return WakeWordDecision(true, 1.0, candidate, "Exakte Übereinstimmung")
        }
        val pos = references.maxOf { WakeWordSimilarity.score(candidate, it) }
        if (candidate in profile.negatives) {
            return WakeWordDecision(false, pos, candidate, "Bekanntes Gegenbeispiel")
        }
        val neg = profile.negatives.maxOfOrNull { WakeWordSimilarity.score(candidate, it) } ?: 0.0
        return when {
            pos < profile.threshold -> WakeWordDecision(false, pos, candidate, "Zu unähnlich")
            neg > pos -> WakeWordDecision(false, pos, candidate, "Ähnelt eher einem Gegenbeispiel")
            else -> WakeWordDecision(true, pos, candidate, "Ähnlich genug")
        }
    }

    private fun better(a: WakeWordDecision, b: WakeWordDecision): WakeWordDecision = when {
        a.detected != b.detected -> if (b.detected) b else a
        b.score > a.score -> b
        else -> a
    }

    private companion object {
        val NONE = WakeWordDecision(false, 0.0, null, "Kein Kandidat")
        val WHITESPACE = Regex("\\s+")
        val NON_LETTERS = Regex("[^\\p{L}]+")
    }
}
