package com.aether.home.core.screensaver

import kotlin.math.PI
import kotlin.math.cos

/** Lokale Mondphasen-Berechnung – kein Netzwerk nötig. Genauigkeit ca. ±0,5 Tage. */
object MoonPhase {
    private const val SYNODIC_MONTH_DAYS = 29.530588853
    /** Referenz-Neumond: 2000-01-06T18:14:00Z */
    private const val REFERENCE_NEW_MOON_MS = 947_182_440_000L

    /** [waxing] = zunehmend (die rechte Seite ist beleuchtet) – daraus zeichnet die UI den Mond selbst. */
    data class Info(val ageDays: Double, val illumination: Double, val name: String, val waxing: Boolean)

    private val names = listOf(
        "Neumond", "Zunehmende Sichel", "Erstes Viertel", "Zunehmender Mond",
        "Vollmond", "Abnehmender Mond", "Letztes Viertel", "Abnehmende Sichel",
    )

    fun at(epochMs: Long): Info {
        val days = (epochMs - REFERENCE_NEW_MOON_MS) / 86_400_000.0
        val age = ((days % SYNODIC_MONTH_DAYS) + SYNODIC_MONTH_DAYS) % SYNODIC_MONTH_DAYS
        val illumination = (1 - cos(2 * PI * age / SYNODIC_MONTH_DAYS)) / 2
        val idx = ((age / SYNODIC_MONTH_DAYS * 8) + 0.5).toInt() % 8
        return Info(age, illumination, names[idx], age < SYNODIC_MONTH_DAYS / 2)
    }
}
