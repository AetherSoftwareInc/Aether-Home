package com.aether.home.core.wakeword

import java.text.Normalizer
import java.util.Locale
import kotlin.math.max

/**
 * Bringt ein vom Spracherkenner transkribiertes Wort in eine aussprachenahe Grundform.
 *
 * Beispiel: "Aether", "Äther", "Ether", "Aetha", "Ätha"  ->  "eta"
 * Dagegen:  "Harald" -> "harald", "Peter" -> "peta", "Wetter" -> "weta"
 *
 * Die Regeln sind bewusst einfach (deutsche Ausspracheregeln + typische ASR-Schreibvarianten).
 */
object PronunciationNormalizer {
    private val marks = Regex("\\p{Mn}+")
    private val silentH = Regex("([aeiou])h(?![aeiou])") // Dehnungs-h: "Ätha" ~ "Äta"

    fun normalize(word: String): String {
        var s = word.lowercase(Locale.GERMAN)
            .replace("ä", "e").replace("ö", "o").replace("ü", "u").replace("ß", "ss")
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "")
        s = s.filter { it in 'a'..'z' }
        s = s.replace("ae", "e").replace("oe", "o").replace("ue", "u")
            .replace("th", "t").replace("ph", "f").replace("ck", "k").replace("dt", "t")
            .replace("ey", "ai").replace("ay", "ai").replace("ei", "ai")
        s = silentH.replace(s, "$1")
        s = collapseDoubles(s)
        // Auslautendes "-er" wird im Deutschen als "-a" gesprochen ("Äther" ≈ "Äta").
        if (s.length > 3 && s.endsWith("er")) s = s.dropLast(2) + "a"
        return s
    }

    private fun collapseDoubles(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) if (sb.isEmpty() || sb[sb.length - 1] != c) sb.append(c)
        return sb.toString()
    }
}

/**
 * Kölner Phonetik – phonetischer Code für deutsche Wörter (gleich klingend => gleicher Code).
 * "Müller-Lüdenscheidt" -> "65752682", "Aether" -> "027", "Harald" -> "0752".
 */
object KoelnerPhonetik {
    fun encode(word: String): String {
        val s = word.uppercase(Locale.GERMAN)
            .replace("Ä", "A").replace("Ö", "O").replace("Ü", "U").replace("ß", "S")
            .filter { it in 'A'..'Z' }
        if (s.isEmpty()) return ""

        val raw = StringBuilder()
        for (i in s.indices) {
            val c = s[i]
            val prev = if (i > 0) s[i - 1] else ' '
            val next = if (i < s.lastIndex) s[i + 1] else ' '
            raw.append(
                when (c) {
                    'A', 'E', 'I', 'J', 'O', 'U', 'Y' -> "0"
                    'H' -> ""
                    'B' -> "1"
                    'P' -> if (next == 'H') "3" else "1"
                    'D', 'T' -> if (next in "CSZ") "8" else "2"
                    'F', 'V', 'W' -> "3"
                    'G', 'K', 'Q' -> "4"
                    'C' -> when {
                        i == 0 -> if (next in "AHKLOQRUX") "4" else "8"
                        prev in "SZ" -> "8"
                        next in "AHKOQUX" -> "4"
                        else -> "8"
                    }
                    'X' -> if (prev in "CKQ") "8" else "48"
                    'L' -> "5"
                    'M', 'N' -> "6"
                    'R' -> "7"
                    'S', 'Z' -> "8"
                    else -> ""
                },
            )
        }
        // 1) aufeinanderfolgende gleiche Ziffern zusammenfassen  2) "0" nur am Anfang behalten
        val dedup = StringBuilder()
        for (ch in raw) if (dedup.isEmpty() || dedup[dedup.length - 1] != ch) dedup.append(ch)
        return buildString { dedup.forEachIndexed { i, ch -> if (ch != '0' || i == 0) append(ch) } }
    }
}

object StringSimilarity {
    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** 1.0 = identisch, 0.0 = völlig verschieden. */
    fun ratio(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        return 1.0 - levenshtein(a, b).toDouble() / max(a.length, b.length)
    }
}

/**
 * Kombinierte Ähnlichkeit zweier BEREITS normalisierter Wörter:
 * 60 % Schreibweise (Levenshtein) + 40 % Klang (Kölner Phonetik).
 * Nur beides zusammen trennt "Ether" (=1.0) zuverlässig von "Peter"/"Wetter" (≈0.65).
 */
object WakeWordSimilarity {
    fun score(a: String, b: String): Double {
        if (a == b) return 1.0
        val ortho = StringSimilarity.ratio(a, b)
        val pa = KoelnerPhonetik.encode(a)
        val pb = KoelnerPhonetik.encode(b)
        val phon = if (pa.isEmpty() || pb.isEmpty()) ortho else StringSimilarity.ratio(pa, pb)
        return 0.6 * ortho + 0.4 * phon
    }
}
