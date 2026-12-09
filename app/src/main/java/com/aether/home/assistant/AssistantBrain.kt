package com.aether.home.assistant

import com.aether.home.data.content.WeatherCodes
import com.aether.home.data.content.WeatherRepository
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

data class ChatMessage(val id: Long, val role: Role, val text: String) {
    enum class Role { USER, AETHER, NOTICE }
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
class LocalRulesBrain(private val weather: WeatherRepository) : AssistantBrain {

    override suspend fun reply(prompt: String, history: List<ChatMessage>): String {
        val p = prompt.lowercase(Locale.GERMAN)
        return when {
            "wie spät" in p || "uhrzeit" in p || p.startsWith("uhr") ->
                "Es ist ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))} Uhr."
            "datum" in p || "welcher tag" in p || "welches datum" in p ->
                "Heute ist ${LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d. MMMM yyyy", Locale.GERMAN))}."
            "wetter" in p || "temperatur" in p -> weather.state.value.data?.let { w ->
                val look = WeatherCodes.describe(w.code)
                "In ${w.place} sind es gerade ${w.temperatureC.roundToInt()} Grad, ${look.text.lowercase(Locale.GERMAN)}. " +
                    "Gefühlt ${w.apparentC.roundToInt()} Grad."
            } ?: "Ich habe gerade keine Wetterdaten – bitte prüfe die Internetverbindung."
            p.startsWith("hallo") || p.startsWith("hi") || p.startsWith("guten") ->
                "Hallo! Ich bin Aether. Frag mich nach Uhrzeit, Datum oder Wetter."
            "danke" in p -> "Gern geschehen!"
            else -> "Dafür ist noch kein KI-Modell verbunden. (Platzhalter: AssistantBrain mit lokalem LLM oder Online-API verbinden.)"
        }
    }
}
