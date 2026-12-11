package com.aether.home.core.media

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Lautstärke-Rechnungen ohne Android, damit sie testbar sind.
 *
 * Android-Lautstärkestufen sind schon ungefähr gleich große dB-Schritte. Darum werden Stufen linear
 * verändert, der Gain eines MediaPlayers (linearer Faktor) dagegen exponentiell.
 */
object VolumeMath {
    /** Bezugsgröße: übliche Anzahl Medienstufen. Geräte mit feineren Stufen (Samsung, manche Bluetooth-Boxen) werden umgerechnet. */
    const val REFERENCE_STEPS = 15

    /** „Eine Stufe leiser“ soll überall gleich viel bewirken: bei 150 feinen Stufen sind das 10. */
    fun scaledSteps(steps: Int, maxIndex: Int): Int =
        if (maxIndex <= REFERENCE_STEPS) steps.coerceAtLeast(1)
        else (steps * maxIndex.toFloat() / REFERENCE_STEPS).roundToInt().coerceAtLeast(1)

    /** Zielstufe nach [steps] Stufen, immer innerhalb 0..[maxIndex]. */
    fun stepTarget(current: Int, maxIndex: Int, steps: Int, up: Boolean): Int =
        (current + if (up) steps else -steps).coerceIn(0, maxIndex.coerceAtLeast(0))

    /** Prozent auf Stufe; alles über 0 % bleibt hörbar (mindestens Stufe 1). */
    fun percentToIndex(percent: Int, maxIndex: Int): Int = when {
        percent <= 0 || maxIndex <= 0 -> 0
        else -> (maxIndex * percent / 100f).roundToInt().coerceIn(1, maxIndex)
    }

    /**
     * Weckrampe auf Stream-Stufen (z. B. Spotify): linear von [startIndex] bis zur Zielstufe aus [target] (0..1).
     * [t] ist der Fortschritt 0..1. Steigt nie über das Ziel und fällt nie unter [startIndex].
     */
    fun rampIndex(t: Float, maxIndex: Int, target: Float, startIndex: Int = 1): Int {
        val goal = percentToIndex((target * 100).roundToInt(), maxIndex).coerceAtLeast(startIndex)
        val p = t.coerceIn(0f, 1f)
        return (startIndex + (goal - startIndex) * p).roundToInt().coerceIn(startIndex, goal)
    }

    /** Weckrampe für den Player-Gain: von etwa -36 dB exponentiell bis 0 dB (klingt gleichmäßig lauter). */
    fun rampGain(t: Float): Float = 0.016f.pow(1f - t.coerceIn(0f, 1f))
}
