package com.aether.home.assistant

import com.aether.home.data.content.WeatherCodes
import com.aether.home.data.content.WeatherRepository
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

data class ChatMessage(
    val id: Long,
    val role: Role,
    val text: String,
    /** Zusätzliche Zeilen (Termine, Vorhersage …) – als Liste dargestellt. */
    val lines: List<String> = emptyList(),
    /** Gefundene Fotos (lokale Bildersuche). */
    val images: List<com.aether.home.media.ImageHit> = emptyList(),
    /** Optionaler Knopf unter der Nachricht (z. B. „Einrichten“). */
    val action: ChatAction? = null,
    val includeInAiHistory: Boolean = true,
) {
    enum class Role { USER, AETHER, NOTICE }
}

/** Knopf unter einer Chat-Nachricht. */
data class ChatAction(val label: String, val kind: Kind, val target: String = "") {
    enum class Kind { OPEN_CONNECTOR, OPEN_STORE, GRANT_PERMISSION, ACTIVATE_SKILL }
}

/**
 * Schnittstelle zum eigentlichen KI-Modell. Die UI kennt nur diese Schnittstelle.
 *
 * ┌──────────────────────────────────────────────────────────────────────────────┐
 * │ PLATZHALTER – mögliche Implementierungen:                                    │
 * │  • Lokal:  MediaPipe LLM Inference (z. B. Gemma-2B/3-1B .task), llama.cpp     │
 * │            per JNI (GGUF), Gemini Nano über AICore (nur unterstützte Geräte)  │
 * │  • Online: eigener Backend-Proxy zu einer LLM-API (API-Key NIE in die App!)   │
 * │ Tipp: Modell erst bei Bedarf laden und im Energiemodus ECO wieder freigeben.  │
 * └──────────────────────────────────────────────────────────────────────────────┘
 */
interface AssistantBrain {
    suspend fun reply(prompt: String, history: List<ChatMessage>): String
}

/** Regelbasierter Platzhalter, damit die App ohne Modell sinnvoll antwortet. */
class LocalRulesBrain(
    private val weather: WeatherRepository,
    private val detail: () -> com.aether.home.core.settings.DetailLevel = { com.aether.home.core.settings.DetailLevel.BALANCED },
) : AssistantBrain {

    override suspend fun reply(prompt: String, history: List<ChatMessage>): String =
        known(prompt, aiAvailable = false)
            ?: "Dafür brauche ich KI: Hinterlege unter Einstellungen → KI einen API-Key (Groq, xAI Grok oder Google Gemini) (Cloud) oder lade ein lokales Modell herunter."

    /**
     * Sofortige Antwort ohne KI – oder null, wenn die Frage etwas für das Sprachmodell ist.
     * Mit KI werden nur Uhrzeit und Datum direkt beantwortet (dort ist die Regel genauer als jedes Modell).
     */
    fun known(prompt: String, aiAvailable: Boolean): String? {
        val brief = detail() == com.aether.home.core.settings.DetailLevel.BRIEF
        val p = prompt.lowercase(Locale.GERMAN)
        val short = p.split(' ').size <= 6
        return when {
            "wie spät" in p || "uhrzeit" in p || p.startsWith("uhr") ->
                "Es ist ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))} Uhr."
            "datum" in p || "welcher tag" in p || "welches datum" in p ->
                "Heute ist ${LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d. MMMM yyyy", Locale.GERMAN))}."
            aiAvailable && !short -> null
            ("wetter" in p || "temperatur" in p) && (!aiAvailable || "morgen" !in p) -> weather.state.value.data?.let { w ->
                val look = WeatherCodes.describe(w.code)
                if (brief) "${w.temperatureC.roundToInt()} Grad, ${look.text.lowercase(Locale.GERMAN)}." else
                "In ${w.place} sind es gerade ${w.temperatureC.roundToInt()} Grad, ${look.text.lowercase(Locale.GERMAN)}. " +
                    "Gefühlt ${w.apparentC.roundToInt()} Grad."
            } ?: "Ich habe gerade keine Wetterdaten – bitte prüfe die Internetverbindung."
            aiAvailable -> null
            p.startsWith("hallo") || p.startsWith("hi") || p.startsWith("guten") ->
                "Hallo! Ich bin Aether. Frag mich nach Uhrzeit, Wetter oder Terminen – oder sag z. B. „Licht im Wohnzimmer an“. Weitere Fähigkeiten gibt es im Konnektoren-Store."
            "danke" in p -> "Gern geschehen!"
            else -> null
        }
    }
}
