package com.aether.home.core.imagegen

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder
import kotlin.random.Random

/*
 * Bildgenerator: Die Bilder entstehen in der Cloud (Pollinations.ai kostenlos ohne Key, optional
 * Hugging Face FLUX.1-schnell mit eigenem Token) – auf dem Gerät wird nur das fertige JPEG gespeichert.
 */

enum class ImageProvider { POLLINATIONS, HUGGINGFACE }

enum class ImageFormat(val width: Int, val height: Int) {
    SQUARE(1024, 1024), LANDSCAPE(1280, 720), PORTRAIT(768, 1152);

    companion object {
        fun of(value: String): ImageFormat = entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) } ?: LANDSCAPE
    }
}

object ImageGen {
    const val POLLINATIONS_HOST = "image.pollinations.ai"
    const val HF_HOST = "router.huggingface.co"
    const val HF_MODEL = "black-forest-labs/FLUX.1-schnell"
    const val MAX_PROMPT = 400
    const val MAX_IMAGES = 24

    fun provider(value: String): ImageProvider =
        if (value.trim().lowercase() in setOf("huggingface", "hf", "flux")) ImageProvider.HUGGINGFACE else ImageProvider.POLLINATIONS

    /** Füllwörter am Anfang/Ende entfernen: „eine Katze im Weltall bitte“ → „Katze im Weltall“. */
    fun cleanPrompt(raw: String): String {
        var p = raw.trim().trimEnd('.', '!', '?').trim()
        p = p.replace(Regex("\\s+(bitte|mal|danke)$", RegexOption.IGNORE_CASE), "")
        p = p.replace(Regex("^(bitte\\s+|mal\\s+)", RegexOption.IGNORE_CASE), "")
        return p.take(MAX_PROMPT).trim()
    }

    /** Stil-Zusatz aus der Konnektor-Einstellung. */
    fun withStyle(prompt: String, style: String): String = when (style.trim().lowercase()) {
        "photo", "foto" -> "$prompt, photorealistic, natural light, high detail"
        "illustration" -> "$prompt, digital illustration, vibrant colors"
        "painting", "gemaelde" -> "$prompt, oil painting, artistic brush strokes"
        "anime" -> "$prompt, anime style"
        "3d" -> "$prompt, 3d render, soft lighting"
        else -> prompt
    }

    /** Leerzeichen als %20 (Pfadsegment), nicht als „+“. */
    fun encodePath(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    fun pollinationsUrl(prompt: String, format: ImageFormat, seed: Int = Random.nextInt(1, 1_000_000), model: String = "flux"): String =
        "https://$POLLINATIONS_HOST/prompt/${encodePath(prompt)}?width=${format.width}&height=${format.height}" +
            "&seed=$seed&model=${encodePath(model)}&nologo=true&safe=true&private=true"

    fun huggingFaceUrl(model: String = HF_MODEL): String = "https://$HF_HOST/hf-inference/models/$model"

    fun huggingFaceBody(prompt: String, format: ImageFormat): String = buildJsonObject {
        put("inputs", prompt)
        put("parameters", buildJsonObject {
            put("width", format.width - format.width % 16)
            put("height", format.height - format.height % 16)
            put("num_inference_steps", 4)
        })
    }.toString()

    /** Anweisung an die Cloud-KI, den deutschen Wunsch in einen englischen Bild-Prompt zu übersetzen. */
    fun enhanceInstruction(prompt: String): String =
        "Translate this image request into one concise English prompt for an image generator (max 60 words). " +
            "Keep every detail, add helpful visual details only if missing. Reply with the prompt only, no quotes.\nRequest: $prompt"

    /** Prüft, ob die Antwort wirklich ein Bild ist (JPEG/PNG/WebP-Signatur). */
    fun isImage(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val jpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        val png = bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte()
        val webp = String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" && String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
        return jpeg || png || webp
    }

    fun fileName(prompt: String, now: Long = System.currentTimeMillis()): String {
        val slug = com.aether.home.core.connectors.StoreSearch.fold(prompt).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(32).ifBlank { "bild" }
        return "gen_${now}_$slug.jpg"
    }
}
