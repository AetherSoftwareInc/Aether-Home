package com.aether.home.core.wakeword

/**
 * Lernt die individuelle Aussprache aus Hörproben.
 *
 * Ablauf in der App:
 *  1. Nutzer sagt mehrmals "Aether" -> [addPositiveSample] mit den N-Best-Transkripten.
 *     Erkennt der Matcher es bereits, bleibt das Profil unverändert. Schreibt der Erkenner
 *     es "falsch" (z. B. "Ätna"), aber noch plausibel ähnlich, wird die Variante als Alias gelernt.
 *  2. Optional: Wörter/Namen, die NICHT auslösen sollen ("Harald") -> [addNegativeSample].
 *  3. [result] speichern.
 */
class WakeWordCalibrator(initial: WakeWordProfile) {

    enum class Status { MATCHES_ALREADY, ALIAS_ADDED, TOO_DIFFERENT, CONFLICTS_WITH_NEGATIVE, NEGATIVE_ADDED, EMPTY }

    data class Feedback(val status: Status, val heard: String?, val score: Double, val message: String)

    private var profile = initial
    private val userNegatives = mutableSetOf<String>()

    var acceptedPositives: Int = 0
        private set

    fun result(): WakeWordProfile = profile

    fun addPositiveSample(alternatives: List<String>): Feedback {
        val matcher = WakeWordMatcher(profile)
        val target = PronunciationNormalizer.normalize(profile.wakeWord)
        val candidates = alternatives.flatMap(matcher::candidates).distinct()
        if (candidates.isEmpty()) return Feedback(Status.EMPTY, null, 0.0, "Nichts verstanden – bitte noch einmal.")

        val decision = matcher.evaluate(alternatives)
        if (decision.detected) {
            acceptedPositives++
            return Feedback(Status.MATCHES_ALREADY, decision.heard, decision.score, "Erkannt (${pct(decision.score)}) – passt bereits.")
        }

        val (best, score) = candidates.map { it to WakeWordSimilarity.score(it, target) }.maxBy { it.second }
        if (best in userNegatives) {
            return Feedback(Status.CONFLICTS_WITH_NEGATIVE, best, score, "„$best“ ist als Gegenbeispiel gespeichert – nicht übernommen.")
        }
        if (score < MIN_PLAUSIBLE) {
            return Feedback(Status.TOO_DIFFERENT, best, score, "„$best“ weicht stark ab (${pct(score)}). Wiederholen oder bewusst übernehmen.")
        }
        learnAlias(best)
        return Feedback(Status.ALIAS_ADDED, best, score, "Variante „$best“ gelernt (${pct(score)}).")
    }

    /** Für "Trotzdem übernehmen" bei [Status.TOO_DIFFERENT]. */
    fun acceptAlias(candidate: String): Feedback {
        val n = PronunciationNormalizer.normalize(candidate)
        if (n in userNegatives) return Feedback(Status.CONFLICTS_WITH_NEGATIVE, n, 0.0, "„$n“ ist ein Gegenbeispiel.")
        learnAlias(n)
        return Feedback(Status.ALIAS_ADDED, n, 1.0, "Variante „$n“ manuell übernommen.")
    }

    fun addNegativeSample(alternatives: List<String>): Feedback {
        val top = alternatives.firstOrNull().orEmpty()
        val target = PronunciationNormalizer.normalize(profile.wakeWord)
        val words = top.split(Regex("[^\\p{L}]+"))
            .map(PronunciationNormalizer::normalize)
            .filter { it.length >= 2 && it != target && it !in profile.aliases }
            .distinct()
        if (words.isEmpty()) return Feedback(Status.EMPTY, null, 0.0, "Kein verwertbares Wort erkannt.")
        userNegatives += words
        profile = profile.copy(negatives = profile.negatives + words)
        val shown = words.joinToString { "„$it“ (${pct(WakeWordSimilarity.score(it, target))} Ähnlichkeit)" }
        return Feedback(Status.NEGATIVE_ADDED, words.first(), 0.0, "Wird ignoriert: $shown")
    }

    private fun learnAlias(alias: String) {
        acceptedPositives++
        // Nutzer-Absicht schlägt Standard-Gegenbeispiele (z. B. wenn jemand "Aether" wie "Esther" ausspricht).
        profile = profile.copy(aliases = profile.aliases + alias, negatives = profile.negatives - alias)
    }

    private fun pct(score: Double) = "${(score * 100).toInt()} %"

    companion object {
        const val MIN_PLAUSIBLE = 0.4
        const val RECOMMENDED_SAMPLES = 5
    }
}
