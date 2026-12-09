package com.aether.home.core.moderation

enum class ModerationCategory(val label: String) {
    INSULT("Beleidigung"),
    HATE("Hassrede"),
    THREAT("Drohung/Gewalt"),
    HARASSMENT("Belästigung"),
    SPAM("Spam"),
}

sealed interface ModerationVerdict {
    data object Allowed : ModerationVerdict
    data class Blocked(val category: ModerationCategory, val userMessage: String) : ModerationVerdict
}

/**
 * PLATZHALTER-Schnittstelle für ein On-Device-ML-Modell (z. B. MediaPipe Text Classifier
 * oder ein kleines ONNX/TFLite-Toxizitätsmodell). Liefert Scores 0..1 je Kategorie.
 * Bewusst optional: Die regelbasierte Stufe funktioniert ohne Modell und ohne Internet.
 */
fun interface ToxicityClassifier {
    fun score(text: String): Map<ModerationCategory, Float>
}

/**
 * Mehrstufiger Inhaltsfilter für KI-Prompts, Chat und KI-Antworten:
 *  1. Normalisierung (gegen Umgehung)  2. Sperrliste  3. optionales ML-Modell  4. Spam-Schutz
 *
 * Eingaben werden VOR dem Senden an ein (lokales oder Online-)Modell geprüft,
 * Antworten des Modells NACH der Generierung ([checkOutput]).
 */
class ContentFilter(
    private val blocklist: Blocklist,
    private val spamGuard: SpamGuard? = SpamGuard(),
    private val classifier: ToxicityClassifier? = null,
    private val classifierThreshold: Float = 0.8f,
) {

    fun checkInput(text: String): ModerationVerdict = check(text, useSpamGuard = true)

    fun checkOutput(text: String): ModerationVerdict = check(text, useSpamGuard = false)

    private fun check(text: String, useSpamGuard: Boolean): ModerationVerdict {
        if (text.isBlank()) return ModerationVerdict.Allowed
        val tokens = TextNormalizer.tokens(text)

        blocklist.match(tokens)?.let { return blocked(it.category) }

        classifier?.score(text)
            ?.filterValues { it >= classifierThreshold }
            ?.maxByOrNull { it.value }
            ?.let { return blocked(it.key) }

        if (useSpamGuard) {
            spamGuard?.check(text, tokens.joinToString(" "))?.let {
                return ModerationVerdict.Blocked(ModerationCategory.SPAM, it)
            }
        }
        return ModerationVerdict.Allowed
    }

    private fun blocked(category: ModerationCategory) = ModerationVerdict.Blocked(
        category,
        when (category) {
            ModerationCategory.INSULT -> "Die Nachricht enthält beleidigende Sprache und wurde nicht gesendet. Bitte formuliere sie respektvoll."
            ModerationCategory.HATE -> "Hassrede ist in Aether nicht erlaubt. Die Nachricht wurde blockiert."
            ModerationCategory.THREAT -> "Drohungen und Gewaltaufrufe werden blockiert."
            ModerationCategory.HARASSMENT -> "Belästigende Inhalte werden blockiert."
            ModerationCategory.SPAM -> "Die Nachricht wurde als Spam erkannt."
        },
    )
}
