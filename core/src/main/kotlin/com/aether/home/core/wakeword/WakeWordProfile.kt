package com.aether.home.core.wakeword

/**
 * Persönliches Aktivierungsprofil.
 *
 * @property aliases   normalisierte Varianten aus den Hörproben des Nutzers
 *                     (z. B. wenn der Erkenner "Aether" bei dieser Person immer als "Ätna" schreibt)
 * @property negatives normalisierte Gegenbeispiele, die NIE auslösen dürfen (z. B. "Harald")
 * @property sensitivity 0 = streng (wenig Fehlalarme) … 1 = tolerant (reagiert auf mehr Varianten)
 */
data class WakeWordProfile(
    val wakeWord: String = "Aether",
    val aliases: Set<String> = emptySet(),
    val negatives: Set<String> = DEFAULT_NEGATIVES,
    val sensitivity: Float = 0.5f,
) {
    /** Das Wort, das im Text-Transkript gesucht wird („Hey Aether“ -> „Aether“, das „Hey“ ist dort optional). */
    val spokenWord: String get() = wakeWord.trim().substringAfterLast(' ')

    /** Tag des Offline-Keyword-Spotters (siehe app/build.gradle.kts, kwsKeywords). */
    val spotterTag: String get() = wakeWord.trim().uppercase().replace(' ', '_')

    /** Mindest-Ähnlichkeit: 0.90 (streng) … 0.70 (tolerant), Standard 0.80. */
    val threshold: Double get() = 0.9 - 0.2 * sensitivity.coerceIn(0f, 1f)

    /** Einfaches Zeilenformat – ohne Serialisierungs-Library. */
    fun encode(): String = buildString {
        appendLine("v=1")
        appendLine("word=${wakeWord.replace('\n', ' ')}")
        appendLine("sens=$sensitivity")
        aliases.sorted().forEach { appendLine("alias=$it") }
        negatives.sorted().forEach { appendLine("neg=$it") }
    }

    companion object {
        /** Wählbare Aktivierungswörter – nur diese kennt der Offline-Keyword-Spotter. */
        val CHOICES = listOf("Aether", "Hey Aether", "Jarvis", "Computer")

        /** Häufige, ähnlich klingende deutsche Wörter/Namen als Start-Gegenbeispiele. */
        val DEFAULT_NEGATIVES: Set<String> = listOf(
            "Harald", "Peter", "Wetter", "Esther", "Ethan", "Etwa", "Beta", "Meter", "Theater",
        ).map(PronunciationNormalizer::normalize).toSet()

        fun decode(stored: String?): WakeWordProfile {
            if (stored.isNullOrBlank()) return WakeWordProfile()
            var word = "Aether"
            var sens = 0.5f
            val aliases = mutableSetOf<String>()
            val negatives = mutableSetOf<String>()
            for (line in stored.lineSequence()) {
                val key = line.substringBefore('=', "")
                val value = line.substringAfter('=', "").trim()
                when (key) {
                    "word" -> if (value.isNotEmpty()) word = value
                    "sens" -> sens = value.toFloatOrNull() ?: sens
                    "alias" -> if (value.isNotEmpty()) aliases += value
                    "neg" -> if (value.isNotEmpty()) negatives += value
                }
            }
            return WakeWordProfile(word, aliases, negatives, sens)
        }
    }
}
