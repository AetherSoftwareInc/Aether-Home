package com.aether.home.core.screensaver

import kotlin.random.Random

/** Die 20 Karten des Bildschirmschoners. */
enum class ScreensaverTab(val title: String, val requiresNetwork: Boolean = false) {
    CLOCK("Uhrzeit"),
    DATE("Datum"),
    WEATHER_NOW("Wetter", requiresNetwork = true),
    WEATHER_FORECAST("Vorhersage", requiresNetwork = true),
    SUN_TIMES("Sonne", requiresNetwork = true),
    NEWS_TOP("Schlagzeile", requiresNetwork = true),
    NEWS_BRIEFING("Nachrichten", requiresNetwork = true),
    NOW_PLAYING("Läuft gerade"),
    MUSIC_PICK("Musik-Empfehlung"),
    PODCAST_PICK("Hör-Tipp"),
    QUOTE("Zitat"),
    TIP("Aether-Tipp"),
    FUN_FACT("Wusstest du?"),
    SYSTEM_STATUS("System"),
    NETWORK_STATUS("Netzwerk"),
    POWER_MODE("Energiemodus"),
    WORLD_CLOCK("Weltzeit"),
    MOON_PHASE("Mondphase"),
    FOCUS_BREATH("Atempause"),
    YEAR_PROGRESS("Jahresfortschritt"),
}

enum class CardLayout { CENTERED, HERO_LEFT, SPLIT, CORNER }

enum class Decoration { NONE, GLOW, UNDERLINE, FRAME }

/**
 * Subtile, aber erkennbare Variation einer Karte. Bewusst enge Wertebereiche:
 * Farbton ±18°, Position ±25 %/±20 % (zugleich Burn-in-Schutz), Größe ±4 %.
 */
data class TabVariation(
    val layout: CardLayout,
    val decoration: Decoration,
    val hueShift: Float,
    val biasX: Float,
    val biasY: Float,
    val scale: Float,
    val cornerRadiusDp: Int,
)

data class ScreensaverSlot(
    /** Fortlaufende Nummer – eindeutiger Schlüssel für Übergangsanimationen. */
    val index: Long,
    /** Durchlauf (alle 20 Karten = 1 Durchlauf). */
    val cycle: Int,
    val tab: ScreensaverTab,
    val variation: TabVariation,
)

/**
 * Plant die Kartenfolge:
 *  - Jeder Durchlauf zeigt jede (verfügbare) Karte genau einmal, in neu gemischter Reihenfolge.
 *  - Zwei Durchläufe beginnen nie mit der Karte, mit der der vorige endete.
 *  - Jede Karte sieht in jedem Durchlauf anders aus als im vorigen (Layout ODER Dekoration).
 *  - Deterministisch über [seed] – reproduzierbar testbar.
 */
class ScreensaverScheduler(
    private val tabs: List<ScreensaverTab> = ScreensaverTab.entries,
    private val seed: Long = 0L,
) {
    init {
        require(tabs.isNotEmpty()) { "Mindestens eine Karte nötig" }
    }

    private var lastTab: ScreensaverTab? = null
    private val lastVariation = HashMap<ScreensaverTab, TabVariation>()
    private var cycle = 0
    private var order: List<ScreensaverTab> = shuffled(0)
    private var position = 0
    private var index = 0L

    fun next(isAvailable: (ScreensaverTab) -> Boolean = { true }): ScreensaverSlot {
        repeat(tabs.size * 2) {
            if (position >= order.size) {
                cycle++
                order = shuffled(cycle)
                position = 0
            }
            val tab = order[position++]
            if (isAvailable(tab)) return emit(tab)
        }
        // Nichts verfügbar (z. B. offline und nur Online-Karten konfiguriert): Uhr geht immer.
        return emit(ScreensaverTab.CLOCK)
    }

    private fun emit(tab: ScreensaverTab): ScreensaverSlot {
        val variation = variationFor(tab)
        lastVariation[tab] = variation
        lastTab = tab
        return ScreensaverSlot(index++, cycle, tab, variation)
    }

    private fun shuffled(c: Int): List<ScreensaverTab> {
        val list = tabs.shuffled(Random(seed + c * 7_919L)).toMutableList()
        if (list.size > 1 && list.first() == lastTab) {
            list[0] = list[1].also { list[1] = list[0] }
        }
        return list
    }

    private fun variationFor(tab: ScreensaverTab): TabVariation {
        val rnd = Random(seed * 31 + cycle * 1_000_003L + tab.ordinal)
        val prev = lastVariation[tab]
        var v = randomVariation(rnd)
        var tries = 0
        while (prev != null && v.layout == prev.layout && v.decoration == prev.decoration && tries++ < 8) {
            v = randomVariation(rnd)
        }
        if (prev != null && v.layout == prev.layout && v.decoration == prev.decoration) {
            v = v.copy(layout = CardLayout.entries[(prev.layout.ordinal + 1) % CardLayout.entries.size])
        }
        return v
    }

    private fun randomVariation(rnd: Random) = TabVariation(
        layout = CardLayout.entries[rnd.nextInt(CardLayout.entries.size)],
        decoration = Decoration.entries[rnd.nextInt(Decoration.entries.size)],
        hueShift = rnd.nextDouble(-18.0, 18.0).toFloat(),
        biasX = rnd.nextDouble(-0.25, 0.25).toFloat(),
        biasY = rnd.nextDouble(-0.2, 0.2).toFloat(),
        scale = rnd.nextDouble(0.96, 1.04).toFloat(),
        cornerRadiusDp = CORNER_RADII[rnd.nextInt(CORNER_RADII.size)],
    )

    private companion object {
        val CORNER_RADII = intArrayOf(20, 24, 28, 32)
    }
}
