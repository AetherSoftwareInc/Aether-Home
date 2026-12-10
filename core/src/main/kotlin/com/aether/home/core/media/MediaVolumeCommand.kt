package com.aether.home.core.media

import com.aether.home.core.connectors.StoreSearch

enum class MediaVolumeCommand(val direction: String, val feedback: String) {
    LOUDER("up", "Lauter."),
    QUIETER("down", "Leiser.");

    companion object {
        private val phrase = Regex(
            "(?:bitte )?(?:mach(?:e)? |stell(?:e)? )?" +
                "(?:(?:die |den )?(?:musik|medienlautstaerke|lautstaerke|ton|spotify) )?" +
                "(?:etwas |ein bisschen )?(lauter|laut|leiser|leise)(?: machen| stellen)?(?: bitte)?",
        )
        private val turn = Regex("(?:(?:dreh(?:e)? )?(?:die |den )?(?:lautstaerke|ton|musik) )(hoch|runter)(?: bitte)?")

        fun parse(input: String, wakeWord: String): MediaVolumeCommand? {
            val normalized = StoreSearch.fold(input).removePrefix(StoreSearch.fold(wakeWord) + " ")
            val action = (phrase.matchEntire(normalized) ?: turn.matchEntire(normalized))?.groupValues?.get(1)
            return when (action) {
                "laut", "lauter", "hoch" -> LOUDER
                "leise", "leiser", "runter" -> QUIETER
                else -> null
            }
        }
    }
}
