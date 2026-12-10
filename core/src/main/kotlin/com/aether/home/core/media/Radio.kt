package com.aether.home.core.media

import com.aether.home.core.connectors.StoreSearch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/* ════════════════════════════════════════════════════════════════════════════════════════
 * PHASE 3 – RADIO: Sprachbefehle, Senderdaten (radio-browser.info, frei & ohne Konto) und
 * Auswahl des passendsten Senders. Reines Kotlin, unit-getestet.
 * ════════════════════════════════════════════════════════════════════════════════════════ */

@Serializable
data class RadioStation(
    @SerialName("stationuuid") val id: String,
    val name: String,
    @SerialName("url_resolved") val url: String = "",
    val favicon: String = "",
    val tags: String = "",
    @SerialName("countrycode") val country: String = "",
    val codec: String = "",
    val bitrate: Int = 0,
    @SerialName("clickcount") val clicks: Int = 0,
    @SerialName("lastcheckok") val lastCheckOk: Int = 1,
) {
    val playable: Boolean get() = url.startsWith("http") && lastCheckOk == 1
}

object RadioBrowser {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    /** Spiegelserver der freien Radio-Datenbank (der erste erreichbare wird genutzt). */
    val servers = listOf("de1.api.radio-browser.info", "de2.api.radio-browser.info", "fi1.api.radio-browser.info", "all.api.radio-browser.info")

    fun parse(raw: String): List<RadioStation> =
        runCatching { json.decodeFromString<List<RadioStation>>(raw) }.getOrDefault(emptyList()).filter { it.playable }

    fun searchPath(name: String, limit: Int = 20): String =
        "/json/stations/search?name=${java.net.URLEncoder.encode(name, "UTF-8")}&limit=$limit&hidebroken=true&order=clickcount&reverse=true"

    fun topPath(country: String = "DE", limit: Int = 40): String =
        "/json/stations/search?countrycode=$country&limit=$limit&hidebroken=true&order=clickcount&reverse=true"
}

/** Bekannte Schreibweisen, wie Spracherkennung sie liefert -> Suchbegriff für die Datenbank. */
object StationAliases {
    private val map = linkedMapOf(
        "einslive" to "1LIVE", "eins live" to "1LIVE", "1 live" to "1LIVE", "1live" to "1LIVE",
        "wdr zwei" to "WDR 2", "wdr 2" to "WDR 2", "wdr4" to "WDR 4", "wdr vier" to "WDR 4",
        "swr drei" to "SWR3", "swr 3" to "SWR3", "swr3" to "SWR3",
        "ndr zwei" to "NDR 2", "ndr 2" to "NDR 2", "n joy" to "N-JOY", "njoy" to "N-JOY",
        "bayern drei" to "Bayern 3", "bayern 3" to "Bayern 3", "bayern eins" to "Bayern 1", "bayern 1" to "Bayern 1",
        "hr drei" to "hr3", "hr 3" to "hr3", "hr3" to "hr3",
        "radio eins" to "radioeins", "radioeins" to "radioeins", "fritz" to "Fritz",
        "mdr jump" to "MDR JUMP", "jump" to "MDR JUMP", "antenne bayern" to "ANTENNE BAYERN",
        "deutschlandfunk kultur" to "Deutschlandfunk Kultur", "deutschlandfunk nova" to "Deutschlandfunk Nova",
        "deutschlandfunk" to "Deutschlandfunk", "dlf" to "Deutschlandfunk",
        "radio bob" to "RADIO BOB!", "bigfm" to "bigFM", "big fm" to "bigFM", "energy" to "ENERGY",
        "klassik radio" to "Klassik Radio", "rockantenne" to "ROCK ANTENNE", "rock antenne" to "ROCK ANTENNE",
        "sunshine live" to "sunshine live", "kiss fm" to "KISS FM", "radio hamburg" to "Radio Hamburg",
        "ffn" to "radio ffn", "ffh" to "HIT RADIO FFH", "youfm" to "YOU FM", "you fm" to "YOU FM",
    )

    /** Liefert den Datenbank-Namen, wenn im Text ein bekannter Sender vorkommt. */
    fun find(text: String): String? {
        val f = " " + StoreSearch.fold(text) + " "
        return map.entries.firstOrNull { " ${StoreSearch.fold(it.key)} " in f }?.value
    }
}

sealed interface RadioCommand {
    /** [query] null = letzten Sender fortsetzen. */
    data class Play(val query: String?) : RadioCommand
    data object Stop : RadioCommand
    data object WhatsPlaying : RadioCommand
    data object Favorite : RadioCommand
}

object RadioParser {
    private val radioWord = Regex("\\b(radio|radiosender|sender|webradio|internetradio)\\b")
    private val playWord = Regex("\\b(spiel|spiele|spielen|starte|start|mach|schalte|schalt|hoeren|hoer|oeffne|an|einschalten)\\b")
    private val stopWord = Regex("\\b(aus|stopp|stop|beenden|beende|ausschalten|ausmachen)\\b")

    /**
     * Erkennt Radio-Befehle. Allgemeines „Spiel X“ (Lieder, Künstler) bleibt beim Musik-Konnektor –
     * hier nur, wenn „Radio/Sender“ vorkommt oder ein bekannter Sender genannt wird.
     */
    fun parse(input: String): RadioCommand? {
        val f = " " + StoreSearch.fold(input) + " "
        if (Regex("\\b(welches lied|welcher song|wer singt|was ist das fuer ein (lied|song))\\b").containsMatchIn(f) ||
            f.trim() in setOf("was laeuft", "was laeuft gerade", "was laeuft da", "was laeuft hier", "was laeuft im radio", "was spielt gerade", "was spielt da", "was hoere ich gerade")
        ) return RadioCommand.WhatsPlaying
        val known = StationAliases.find(input)
        val mentionsRadio = radioWord.containsMatchIn(f)
        if (!mentionsRadio && known == null) return null
        if (mentionsRadio && Regex("\\b(favorit\\w*|merken|merk dir)\\b").containsMatchIn(f)) return RadioCommand.Favorite
        if (stopWord.containsMatchIn(f) && known == null) return RadioCommand.Stop
        if (known != null) return RadioCommand.Play(known)
        // „Spiel Radio Hamburg“ / „Radio Paradiso an“ / „Spiel den Sender Klassik Radio“
        val name = input.trim().trimEnd('.', '!', '?')
            .replace(Regex("(?i)\\b(bitte|spiel|spiele|spielen|starte|start|mach|schalte|schalt|auf|ein|einen|eine|an|einschalten|den|die|das|sender|radiosender|webradio|internetradio|im|mal|hören|hoeren|öffne|oeffne)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()
        val withoutRadio = name.replace(Regex("(?i)^radio$"), "").trim()
        return if (withoutRadio.isBlank()) RadioCommand.Play(null)
        else RadioCommand.Play(if (name.contains("radio", true) && name.split(' ').size > 1) name else withoutRadio)
    }
}

object StationMatcher {
    /**
     * Wählt den passendsten Sender: Namensähnlichkeit vor Beliebtheit; bevorzugt [country] und gute Bitrate.
     */
    fun best(query: String, stations: List<RadioStation>, country: String = "DE"): RadioStation? {
        if (stations.isEmpty()) return null
        val q = StoreSearch.fold(query).replace(" ", "")
        return stations.filter { it.playable }.maxByOrNull { s ->
            val n = StoreSearch.fold(s.name).replace(" ", "")
            val nameScore = when {
                n == q -> 100.0
                n.startsWith(q) -> 70.0 - (n.length - q.length).coerceAtMost(30)
                q in n -> 50.0 - (n.length - q.length).coerceAtMost(30) * 0.5
                else -> 0.0
            }
            nameScore + (if (s.country.equals(country, true)) 15 else 0) +
                kotlin.math.ln(1.0 + s.clicks) * 2 + (if (s.bitrate >= 96) 3 else 0)
        }
    }
}
