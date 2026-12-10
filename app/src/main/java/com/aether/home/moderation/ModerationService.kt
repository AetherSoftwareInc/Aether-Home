package com.aether.home.moderation

import android.content.Context
import com.aether.home.BuildConfig
import com.aether.home.core.moderation.ContentFilter
import com.aether.home.core.moderation.DefaultBlocklist
import com.aether.home.core.moderation.ModerationVerdict
import com.aether.home.core.moderation.SpamGuard
import com.aether.home.core.moderation.ToxicityClassifier

/**
 * Android-Hülle um den plattformunabhängigen [ContentFilter] aus `:core`.
 * Alles läuft lokal; geprüfte Texte werden weder gespeichert noch versendet.
 */
class ModerationService(private val context: Context) {

    private val filter: ContentFilter by lazy {
        val extra = runCatching {
            context.assets.open("moderation/blocklist_de.txt").bufferedReader().use { it.readLines() }
        }.getOrDefault(emptyList())
        ContentFilter(
            blocklist = DefaultBlocklist.create(extra),
            spamGuard = SpamGuard(),
            classifier = createClassifier(),
        )
    }

    /** Vor dem Senden an das KI-Modell. */
    fun checkUserInput(text: String): ModerationVerdict =
        if (BuildConfig.MODERATION_ENABLED) filter.checkInput(text) else ModerationVerdict.Allowed

    /** Nach der Antwort des Modells, vor Anzeige & Sprachausgabe. */
    fun checkAssistantOutput(text: String): ModerationVerdict =
        if (BuildConfig.MODERATION_ENABLED) filter.checkOutput(text) else ModerationVerdict.Allowed

    /**
     * PLATZHALTER: On-Device-Toxizitätsmodell anbinden, z. B. MediaPipe Text Classifier:
     *
     * ```
     * val classifier = TextClassifier.createFromFile(context, "moderation/toxicity.tflite")
     * return ToxicityClassifier { text ->
     *     classifier.classify(text).classificationResult().classifications().first().categories()
     *         .associate { mapLabel(it.categoryName()) to it.score() }
     * }
     * ```
     * Modell unter app/src/main/assets/moderation/ ablegen (oder nachladen wie Stimmpakete).
     */
    private fun createClassifier(): ToxicityClassifier? = null
}
