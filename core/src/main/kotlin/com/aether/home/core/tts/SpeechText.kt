package com.aether.home.core.tts

/** Art der Sprachsynthese-Engine eines Stimmpakets. */
enum class VoiceEngineType { SYSTEM, PIPER_VITS }

data class VoicePackFile(val name: String, val url: String, val sha256: String?)

/**
 * Beschreibung eines herunterladbaren Stimmpakets (aus assets/voices/catalog.json).
 * Neuronale Stimmen kommen als ein Archiv ([archiveUrl], .tar.bz2) mit Modell (.onnx),
 * tokens.txt und espeak-ng-data – genau das Format, das sherpa-onnx erwartet.
 */
data class VoicePack(
    val id: String,
    val displayName: String,
    val language: String,
    val engine: VoiceEngineType,
    val quality: String,
    val sizeBytes: Long,
    val license: String,
    val files: List<VoicePackFile> = emptyList(),
    val archiveUrl: String? = null,
    val archiveSha256: String? = null,
    val description: String = "",
)

/**
 * Bereitet Text für natürlich klingende Sprachausgabe auf und zerlegt ihn in kurze Blöcke.
 * Kurze Blöcke = schnellerer Start (der erste Satz wird synthetisiert, während der Rest wartet)
 * und geringerer Speicherbedarf bei neuronalen Engines.
 */
object SpeechTextPreprocessor {

    private val replacements = listOf(
        Regex("\\bz\\.\\s?B\\.") to "zum Beispiel",
        Regex("\\bu\\.\\s?a\\.") to "unter anderem",
        Regex("\\bd\\.\\s?h\\.") to "das heißt",
        Regex("\\bbzw\\.") to "beziehungsweise",
        Regex("\\busw\\.") to "und so weiter",
        Regex("\\bca\\.") to "circa",
        Regex("\\bNr\\.") to "Nummer",
        Regex("\\bDr\\.") to "Doktor",
        Regex("(^|\\s)-(\\d)") to "$1minus $2",
        Regex("(\\d)\\s?°C") to "$1 Grad",
        Regex("(\\d)\\s?°") to "$1 Grad",
        Regex("(\\d)\\s?%") to "$1 Prozent",
        Regex("(\\d)\\s?km/h") to "$1 Kilometer pro Stunde",
    )
    private val url = Regex("https?://\\S+")
    private val markdown = Regex("[*_#`>|]")
    private val spaces = Regex("\\s+")
    private val spaceBeforePunctuation = Regex("\\s+([,.!?;:])")
    private val sentenceEnd = Regex("(?<=[.!?…])\\s+")

    fun prepare(text: String): String {
        var s = text.replace(url, "Link").replace(markdown, "")
        for ((regex, replacement) in replacements) s = s.replace(regex, replacement)
        return s.replace(spaces, " ").replace(spaceBeforePunctuation, "$1").trim()
    }

    /** Der erste Satz ist immer ein eigener Block (geringe Latenz), danach bis [maxLength] Zeichen. */
    fun chunks(text: String, maxLength: Int = 220): List<String> {
        val sentences = text.trim().split(sentenceEnd).map { it.trim() }.filter { it.isNotEmpty() }
        val out = mutableListOf<String>()
        val current = StringBuilder()
        for (sentence in sentences) {
            for (piece in splitLong(sentence, maxLength)) {
                if (current.isNotEmpty() && current.length + 1 + piece.length > maxLength) {
                    out += current.toString(); current.clear()
                }
                if (current.isNotEmpty()) current.append(' ')
                current.append(piece)
                if (out.isEmpty()) { out += current.toString(); current.clear() }
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }

    private fun splitLong(sentence: String, maxLength: Int): List<String> {
        if (sentence.length <= maxLength) return listOf(sentence)
        val parts = mutableListOf<String>()
        var rest = sentence
        while (rest.length > maxLength) {
            val window = rest.substring(0, maxLength)
            val cut = window.lastIndexOf(", ").takeIf { it > maxLength / 3 }?.plus(1)
                ?: window.lastIndexOf(' ').takeIf { it > 0 }
                ?: maxLength
            parts += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) parts += rest
        return parts
    }
}
