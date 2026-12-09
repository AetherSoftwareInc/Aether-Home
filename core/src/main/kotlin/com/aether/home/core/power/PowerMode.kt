package com.aether.home.core.power

/** Tatsächlich aktiver Modus. */
enum class PowerMode(val label: String) {
    PERFORMANCE("Leistung"),
    BALANCED("Ausgewogen"),
    ECO("Akku sparen"),
}

/** Auswahl des Nutzers (AUTO = abhängig von Akku/Ladezustand/System-Energiesparmodus). */
enum class PowerChoice(val label: String) {
    AUTO("Automatisch"),
    PERFORMANCE("Leistung"),
    BALANCED("Ausgewogen"),
    ECO("Akku sparen"),
}

/**
 * Alle ressourcenrelevanten Stellschrauben an EINEM Ort. UI, Bildschirmschoner,
 * Netzwerk-Refresh und Wake-Word lesen ausschließlich dieses Profil.
 */
data class PowerProfile(
    val mode: PowerMode,
    val animationsEnabled: Boolean,
    /** Faktor für Animationsdauern (kürzer = weniger Frames). */
    val animationScale: Float,
    /** Inaktivität bis zum Bildschirmschoner. */
    val idleTimeoutMs: Long,
    /** Wechselintervall der Bildschirmschoner-Karten. */
    val screensaverRotationMs: Long,
    /** Aktualisierungsintervall für Wetter/Nachrichten. */
    val contentRefreshMs: Long,
    /** Dauerhaftes Mithören auf das Wake-Word (sonst nur Push-to-Talk). */
    val wakeWordAlwaysOn: Boolean,
    val keepScreenOn: Boolean,
    /** Sekundenanzeige = Recomposition jede Sekunde; sonst nur einmal pro Minute. */
    val showSeconds: Boolean,
    /** Helligkeit des Bildschirmschoners (dunkler spart auf OLED Strom). */
    val screensaverDim: Float,
)

object PowerProfiles {
    fun of(mode: PowerMode): PowerProfile = when (mode) {
        PowerMode.PERFORMANCE -> PowerProfile(
            mode = mode, animationsEnabled = true, animationScale = 1f,
            idleTimeoutMs = 60_000, screensaverRotationMs = 12_000, contentRefreshMs = 15 * 60_000L,
            wakeWordAlwaysOn = true, keepScreenOn = true, showSeconds = true, screensaverDim = 1f,
        )
        PowerMode.BALANCED -> PowerProfile(
            mode = mode, animationsEnabled = true, animationScale = 0.8f,
            idleTimeoutMs = 90_000, screensaverRotationMs = 18_000, contentRefreshMs = 30 * 60_000L,
            wakeWordAlwaysOn = true, keepScreenOn = true, showSeconds = false, screensaverDim = 0.85f,
        )
        PowerMode.ECO -> PowerProfile(
            mode = mode, animationsEnabled = false, animationScale = 0f,
            idleTimeoutMs = 45_000, screensaverRotationMs = 30_000, contentRefreshMs = 60 * 60_000L,
            wakeWordAlwaysOn = false, keepScreenOn = false, showSeconds = false, screensaverDim = 0.6f,
        )
    }
}

object PowerPolicy {
    const val LOW_BATTERY_PERCENT = 20

    /**
     * Explizite Nutzerwahl wird respektiert. Nur bei AUTO entscheidet der Gerätezustand:
     * System-Energiesparmodus oder Akku <= 20 % (nicht ladend) -> ECO, am Netzteil -> PERFORMANCE.
     */
    fun resolve(choice: PowerChoice, batteryPercent: Int?, charging: Boolean, systemPowerSave: Boolean): PowerMode =
        when (choice) {
            PowerChoice.PERFORMANCE -> PowerMode.PERFORMANCE
            PowerChoice.BALANCED -> PowerMode.BALANCED
            PowerChoice.ECO -> PowerMode.ECO
            PowerChoice.AUTO -> when {
                systemPowerSave -> PowerMode.ECO
                !charging && batteryPercent != null && batteryPercent <= LOW_BATTERY_PERCENT -> PowerMode.ECO
                charging -> PowerMode.PERFORMANCE
                else -> PowerMode.BALANCED
            }
        }
}
