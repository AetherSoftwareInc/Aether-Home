package com.aether.home.core.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/*
 * SambaNova-First: Cloud-KI hat Vorrang, solange Internet da ist und kein Privatsphäre-/Lokal-Modus aktiv ist.
 * Lokale Modelle (llama.cpp) und ML Kit sind nur Ausweichlösung. Alles hier ist reine Logik (testbar).
 */

enum class AiRoute { CLOUD, LOCAL, NONE }

/** Warum diese Route gewählt wurde – für Statusanzeige und Hinweise. */
enum class RouteReason(val text: String) {
    CLOUD_OK("SambaNova Cloud"),
    DISABLED("Cloud-KI ausgeschaltet"),
    NO_KEY("Kein SambaNova-API-Key hinterlegt"),
    OFFLINE("Kein Internet"),
    PRIVACY("Privatsphäre-Modus"),
    LOCAL_ONLY("Lokal-Only-Modus"),
    COOLDOWN("Cloud kurz pausiert (Fehler/Rate-Limit)"),
    AUTH("API-Key ungültig"),
}

data class RouteInput(
    val cloudEnabled: Boolean,
    val hasKey: Boolean,
    val online: Boolean,
    val privacy: Boolean,
    val localOnly: Boolean,
    val cloudBlocked: RouteReason?,
    val localAvailable: Boolean,
)

data class RouteDecision(val route: AiRoute, val reason: RouteReason) {
    val cloud: Boolean get() = route == AiRoute.CLOUD
}

object AiRouter {
    /** Erst prüfen, ob die Cloud darf und kann – sonst lokal (falls ein Modell da ist). */
    fun decide(i: RouteInput): RouteDecision {
        val blocker: RouteReason? = when {
            i.privacy -> RouteReason.PRIVACY
            i.localOnly -> RouteReason.LOCAL_ONLY
            !i.cloudEnabled -> RouteReason.DISABLED
            !i.hasKey -> RouteReason.NO_KEY
            !i.online -> RouteReason.OFFLINE
            i.cloudBlocked != null -> i.cloudBlocked
            else -> null
        }
        if (blocker == null) return RouteDecision(AiRoute.CLOUD, RouteReason.CLOUD_OK)
        return RouteDecision(if (i.localAvailable) AiRoute.LOCAL else AiRoute.NONE, blocker)
    }
}

/** Fehlerarten der Cloud-Anfrage. */
enum class CloudFailure { OFFLINE, TIMEOUT, RATE_LIMIT, AUTH, MODEL, SERVER, BAD_RESPONSE }

object CloudErrors {
    fun classify(httpCode: Int): CloudFailure = when (httpCode) {
        401, 403 -> CloudFailure.AUTH
        404, 400, 422 -> CloudFailure.MODEL
        408 -> CloudFailure.TIMEOUT
        429 -> CloudFailure.RATE_LIMIT
        else -> CloudFailure.SERVER
    }

    fun describe(f: CloudFailure): String = when (f) {
        CloudFailure.OFFLINE -> "keine Verbindung"
        CloudFailure.TIMEOUT -> "Zeitüberschreitung"
        CloudFailure.RATE_LIMIT -> "Anfrage-Limit erreicht"
        CloudFailure.AUTH -> "API-Key ungültig"
        CloudFailure.MODEL -> "Modell nicht verfügbar"
        CloudFailure.SERVER -> "Server-Fehler"
        CloudFailure.BAD_RESPONSE -> "unerwartete Antwort"
    }
}

/**
 * Merkt sich Cloud-Fehler und pausiert die Cloud kurz (exponentiell, max. 5 Min.).
 * Ein ungültiger Key pausiert, bis der Key geändert wird. Neue Netzverbindung hebt die Pause auf.
 */
class CloudHealth(private val clock: () -> Long = System::currentTimeMillis) {
    private var failures = 0
    private var blockedUntil = 0L
    private var authFailed = false
    var lastFailure: CloudFailure? = null
        private set

    @Synchronized
    fun blocked(): RouteReason? = when {
        authFailed -> RouteReason.AUTH
        clock() < blockedUntil -> RouteReason.COOLDOWN
        else -> null
    }

    @Synchronized
    fun onSuccess() { failures = 0; blockedUntil = 0; lastFailure = null }

    /** @param retryAfterSec Wert aus dem Retry-After-Header (falls vorhanden). */
    @Synchronized
    fun onFailure(f: CloudFailure, retryAfterSec: Int? = null) {
        lastFailure = f
        if (f == CloudFailure.AUTH) { authFailed = true; return }
        failures++
        val pause = when (f) {
            CloudFailure.RATE_LIMIT -> (retryAfterSec?.times(1000L) ?: 30_000L)
            CloudFailure.MODEL -> 10 * 60_000L
            else -> 10_000L shl (failures - 1).coerceIn(0, 5)
        }.coerceIn(5_000L, 5 * 60_000L)
        blockedUntil = clock() + pause
    }

    /** Netz ist zurück → sofort wieder Cloud versuchen (Key-Fehler bleiben). */
    @Synchronized
    fun onNetworkBack() { if (lastFailure != CloudFailure.MODEL) blockedUntil = 0; failures = 0 }

    /** Neuer Key → alles zurücksetzen. */
    @Synchronized
    fun reset() { failures = 0; blockedUntil = 0; authFailed = false; lastFailure = null }
}

/** Nachricht im OpenAI-kompatiblen Chat-Format (SambaNova). */
data class CloudMessage(val role: String, val text: String, val imageDataUrl: String? = null)

object SambaNova {
    const val ENDPOINT = "https://api.sambanova.ai/v1/chat/completions"
    const val HOST = "api.sambanova.ai"
    const val DEFAULT_MODEL = "Meta-Llama-3.3-70B-Instruct"
    const val DEFAULT_VISION_MODEL = "Llama-4-Maverick-17B-128E-Instruct"

    /** Wird ein Vision-Modell abgelehnt (404/400), probiert Aether diese der Reihe nach. */
    val VISION_FALLBACKS = listOf("Llama-4-Maverick-17B-128E-Instruct", "Llama-4-Scout-17B-16E-Instruct", "Llama-3.2-90B-Vision-Instruct", "Llama-3.2-11B-Vision-Instruct")
    val TEXT_FALLBACKS = listOf("Meta-Llama-3.3-70B-Instruct", "Meta-Llama-3.1-8B-Instruct", "DeepSeek-V3-0324")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun looksLikeKey(key: String): Boolean = key.trim().length in 20..200 && key.trim().none { it.isWhitespace() }

    fun requestBody(model: String, messages: List<CloudMessage>, maxTokens: Int, temperature: Float, stream: Boolean = true): String =
        buildJsonObject {
            put("model", model)
            put("stream", stream)
            put("max_tokens", maxTokens)
            put("temperature", temperature.toDouble())
            put("top_p", 0.9)
            put("messages", buildJsonArray {
                for (m in messages) add(buildJsonObject {
                    put("role", m.role)
                    if (m.imageDataUrl == null) put("content", m.text)
                    else put("content", buildJsonArray {
                        add(buildJsonObject { put("type", "text"); put("text", m.text) })
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject { put("url", m.imageDataUrl) })
                        })
                    })
                })
            })
        }.toString()

    /** Eine SSE-Zeile auswerten: Textstück, Ende oder nichts. */
    sealed interface Chunk {
        data class Text(val text: String) : Chunk
        data object Done : Chunk
        data class Error(val message: String) : Chunk
    }

    fun parseSseLine(line: String): Chunk? {
        val l = line.trim()
        if (!l.startsWith("data:")) return null
        val data = l.removePrefix("data:").trim()
        if (data == "[DONE]") return Chunk.Done
        if (data.isEmpty()) return null
        val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return null
        (obj["error"] as? JsonObject)?.let { e -> return Chunk.Error((e["message"] as? JsonPrimitive)?.content ?: "Fehler") }
        val choice = (obj["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val delta = (choice["delta"] as? JsonObject) ?: (choice["message"] as? JsonObject) ?: return null
        val content = (delta["content"] as? JsonPrimitive)?.content ?: return null
        return if (content.isEmpty()) null else Chunk.Text(content)
    }

    /** Antwort ohne Streaming (z. B. Prompt-Übersetzung). */
    fun parseCompletion(body: String): String? = runCatching {
        val obj = json.parseToJsonElement(body).jsonObject
        obj["choices"]!!.jsonArray.first().jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
    }.getOrNull()

    /** Fehlermeldung aus einer JSON-Fehlerantwort. */
    fun errorMessage(body: String): String? = runCatching {
        val obj = json.parseToJsonElement(body).jsonObject
        val e = obj["error"]
        when (e) {
            is JsonObject -> (e["message"] as? JsonPrimitive)?.content
            is JsonPrimitive -> e.content
            else -> (obj["message"] as? JsonPrimitive)?.content
        }
    }.getOrNull()
}
