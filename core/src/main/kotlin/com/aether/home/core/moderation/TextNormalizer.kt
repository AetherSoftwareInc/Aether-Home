package com.aether.home.core.moderation

import java.text.Normalizer
import java.util.Locale

/**
 * Normalisiert Text für die Moderation, damit einfache Umgehungsversuche trotzdem
 * erkannt werden:
 *  - Leetspeak:            "1d10t"      -> "idiot"
 *  - Trennzeichen:         "I.d.i.o.t"  -> "idiot"
 *  - Einzelbuchstaben:     "i d i o t"  -> "idiot"
 *  - Umlaute/Diakritika:   "Idiöt"      -> "idioet", "töte" -> "toete"
 *  - Wiederholungen:       "Idiiiioot"  -> "idiot"   (über [collapseRepeats])
 */
object TextNormalizer {

    private val leetMap = mapOf(
        '0' to 'o', '1' to 'i', '3' to 'e', '4' to 'a', '5' to 's', '7' to 't', '@' to 'a', '$' to 's',
    )
    private val diacritics = Regex("\\p{Mn}+")
    private val whitespace = Regex("\\s+")
    private val nonLetters = Regex("[^a-z]+")

    /** Zerlegt [input] in normalisierte Tokens (nur a–z). */
    fun tokens(input: String): List<String> {
        val result = mutableListOf<String>()
        for (word in input.lowercase(Locale.GERMAN).split(whitespace)) {
            if (word.isEmpty()) continue
            // Leetspeak nur in Wörtern mit Buchstaben auflösen ("2026" bleibt eine Zahl).
            val hasLetter = word.any { it.isLetter() }
            val sb = StringBuilder(word.length + 4)
            for (c in word) {
                when (val ch = if (hasLetter) leetMap[c] ?: c else c) {
                    'ä' -> sb.append("ae")
                    'ö' -> sb.append("oe")
                    'ü' -> sb.append("ue")
                    'ß' -> sb.append("ss")
                    else -> sb.append(ch)
                }
            }
            val ascii = Normalizer.normalize(sb, Normalizer.Form.NFD).replace(diacritics, "")
            ascii.split(nonLetters).filterTo(result) { it.isNotEmpty() }
        }
        return joinSingleLetterRuns(result)
    }

    /** "iiidiooot" -> "idiot". Wird auf Text UND Sperrbegriffe angewendet, damit beide Seiten gleich sind. */
    fun collapseRepeats(token: String): String {
        if (token.length < 2) return token
        val sb = StringBuilder(token.length)
        for (c in token) if (sb.isEmpty() || sb[sb.length - 1] != c) sb.append(c)
        return sb.toString()
    }

    /** Fügt Folgen von >= 3 Einzelbuchstaben zusammen ("i d i o t" -> "idiot"). */
    private fun joinSingleLetterRuns(tokens: List<String>): List<String> {
        val out = ArrayList<String>(tokens.size)
        val run = StringBuilder()
        fun flush() {
            if (run.length >= 3) out += run.toString() else run.forEach { out += it.toString() }
            run.clear()
        }
        for (t in tokens) {
            if (t.length == 1) run.append(t) else {
                flush()
                out += t
            }
        }
        flush()
        return out
    }
}
