package com.aether.home.core.ai

/* ════════════════════════════════════════════════════════════════════════════════════════
 * GERÄTE-ANPASSUNG (reines Kotlin, unit-getestet)
 * Ein Aether für zwei Rollen:
 *  - Zweitgerät mit 4 GB RAM (z. B. Galaxy A13 5G) als 24/7-Display im Raum,
 *  - starkes Haupt-Smartphone (8+ GB) als schneller Taschen-Assistent.
 * Aus echtem Arbeitsspeicher und CPU-Kernen werden Modellstufe, Kontextgröße und Threads abgeleitet.
 * Alles bleibt in den Einstellungen manuell überschreibbar.
 * ════════════════════════════════════════════════════════════════════════════════════════ */

/** Betriebsmodus des Geräts. */
enum class DeviceMode(val label: String, val description: String) {
    STATIONARY(
        "Stationär · Dashboard",
        "Echo-Show-Stil: Dauer-Dashboard, Kamera-Anwesenheit, Display wach halten, Nacht-Bildschirmschoner, Apps im Bild-im-Bild.",
    ),
    MOBILE(
        "Mobil · Taschen-Modus",
        "Haupt-Smartphone: keine Kamera-Überwachung, kein Dauer-Zuhören – schneller Sprach- und Textassistent, schont den Akku.",
    ),
}

/** Woher die Spracheingabe kommt, wenn Bluetooth-Geräte verbunden sind. */
enum class MicSource(val label: String, val description: String) {
    BUILTIN(
        "Immer internes Mikrofon (Box-Modus)",
        "Spracheingabe immer über das Handy-Mikrofon. Eine Bluetooth-Box bleibt in voller Musikqualität (A2DP) – kein Wechsel in den Freisprechmodus.",
    ),
    HEADSET(
        "Bluetooth-Headset erlauben (Kopfhörer-Modus)",
        "Bei verbundenen Kopfhörern mit Mikrofon wird deren Mikrofon genutzt (Freisprechmodus während des Zuhörens).",
    ),
    USB(
        "USB-Mikrofon",
        "Nutzt ein angeschlossenes USB-Mikro für das Aktivierungswort und unter Android 13 oder neuer für Sprachbefehle. Ohne USB-Mikro nutzt Aether das Handy-Mikro.",
    ),
}

/** Modellstufen der lokalen KI. */
enum class ModelTier(val id: String, val label: String) {
    ECO("eco", "Ultra-Schnell · Eco"),
    STANDARD("standard", "Smart · Standard"),
    PRO("pro", "Pro");

    companion object {
        fun of(id: String?): ModelTier? = entries.firstOrNull { it.id.equals(id, true) }
    }
}

data class HardwareInfo(val totalRamMb: Long, val cpuCores: Int) {
    /** Echter RAM in GB (ohne „RAM Plus“ / Auslagerung – genau den meldet Android in totalMem). */
    val ramGb: Double get() = totalRamMb / 1024.0
}

/** Laufzeitwerte für llama.cpp. */
data class LlmTuning(
    val contextSize: Int,
    val threads: Int,
    /** Maximale Antwortlänge in Tokens (Sprachassistent: kurz). */
    val maxResponseTokens: Int,
    val batchSize: Int,
)

object DeviceProfile {

    /*
     * Android meldet weniger als die Nenngröße: 4-GB-Geräte ≈ 3,4–3,8 GB, 6 GB ≈ 5,3–5,7 GB, 8 GB ≈ 7,2–7,6 GB.
     * Daher die Schwellen etwas unter den Nenngrößen.
     */
    private const val SIX_GB_REPORTED = 5.0
    private const val EIGHT_GB_REPORTED = 6.8

    /** Automatische Modellstufe: 4 GB → Eco (1B), ab 6 GB → Pro (3B). */
    fun recommendedTier(hw: HardwareInfo): ModelTier = when {
        hw.ramGb >= SIX_GB_REPORTED -> ModelTier.PRO
        else -> ModelTier.ECO
    }

    /** Warnung bei zu großen Modellen (Pro unter 6 GB echtem RAM). */
    fun tierWarning(hw: HardwareInfo, tier: ModelTier): String? = when {
        tier == ModelTier.PRO && hw.ramGb < SIX_GB_REPORTED ->
            "Pro braucht mindestens 6 GB echten Arbeitsspeicher. Auf diesem Gerät (${"%.1f".format(hw.ramGb)} GB) wird es langsam oder vom System beendet."
        tier == ModelTier.STANDARD && hw.ramGb < 3.0 ->
            "Für Standard sind mindestens 4 GB Arbeitsspeicher empfohlen."
        else -> null
    }

    /** Vorschlag für den Betriebsmodus: kleine Geräte sind meist Zweitgeräte. */
    fun suggestedMode(hw: HardwareInfo): DeviceMode = if (hw.ramGb < SIX_GB_REPORTED) DeviceMode.STATIONARY else DeviceMode.MOBILE

    /**
     * Kontextgröße (n_ctx): 1024–2048 auf 4 GB, bis 4096 ab 8 GB. Größere Modelle brauchen pro Token mehr Speicher,
     * deshalb bekommt die größere Stufe auf knappen Geräten weniger Kontext.
     */
    fun contextSize(hw: HardwareInfo, tier: ModelTier): Int = when {
        hw.ramGb >= EIGHT_GB_REPORTED -> 4096
        hw.ramGb >= SIX_GB_REPORTED -> if (tier == ModelTier.PRO) 2048 else 3072
        else -> when (tier) {
            ModelTier.ECO -> 2048
            ModelTier.STANDARD -> 1536
            ModelTier.PRO -> 1024
        }
    }

    /**
     * Threads: Handys haben meist 2–4 große und 4–6 kleine Kerne. Mehr Threads als große Kerne bremst llama.cpp,
     * weil die schnellen Kerne auf die langsamen warten. 4 ist auf 8-Kern-Mittelklasse (A13: 2× A76 + 6× A55) am schnellsten.
     */
    fun threads(hw: HardwareInfo): Int {
        val cores = hw.cpuCores.coerceAtLeast(1)
        return when {
            cores <= 2 -> cores
            cores <= 4 -> cores - 1
            hw.ramGb >= EIGHT_GB_REPORTED && cores >= 8 -> 6
            else -> 4
        }
    }

    fun maxResponseTokens(brief: Boolean): Int = if (brief) 120 else 150

    /** Werte für das laufende Gerät – [contextOverride]/[threadsOverride] 0 = automatisch. */
    fun tuning(hw: HardwareInfo, tier: ModelTier, brief: Boolean, contextOverride: Int = 0, threadsOverride: Int = 0): LlmTuning {
        val ctx = if (contextOverride > 0) contextOverride.coerceIn(512, 8192) else contextSize(hw, tier)
        val t = if (threadsOverride > 0) threadsOverride.coerceIn(1, hw.cpuCores.coerceAtLeast(1)) else threads(hw)
        return LlmTuning(contextSize = ctx, threads = t, maxResponseTokens = maxResponseTokens(brief), batchSize = if (hw.ramGb < SIX_GB_REPORTED) 256 else 512)
    }

    /** Wählbare Kontextgrößen im Menü. */
    val contextChoices = listOf(0, 1024, 1536, 2048, 3072, 4096)
}

/**
 * Schnelle Wege vor dem Sprachmodell: kurze Standardbefehle in Millisekunden ohne KI-Last.
 * (Uhrzeit, Timer und Smart-Home laufen über eigene Parser; hier nur das Stoppen.)
 */
object FastPath {
    private val stopWords = setOf("stopp", "stop", "halt", "ruhe", "sei still", "aufhoeren", "hoer auf", "still", "pause", "abbrechen", "aether stopp", "aether stop")

    /** „Stopp“ allein: laufende Ausgabe/Radio beenden. */
    fun isStop(input: String): Boolean {
        val f = com.aether.home.core.connectors.StoreSearch.fold(input).trim().trimEnd('.', '!')
        return f in stopWords
    }
}
