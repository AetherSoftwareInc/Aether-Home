package com.aether.home.core.media

import com.aether.home.core.connectors.StoreSearch

enum class MediaVolumeCommand(val direction: String, val feedback: String) {
    LOUDER("up", "Lauter."),
    QUIETER("down", "Leiser.");

    data class Request(val command: MediaVolumeCommand, val steps: Int = 1)

    companion object {
        private val numbers = listOf("ein", "zwei", "drei", "vier", "fuenf", "sechs", "sieben", "acht", "neun", "zehn")
        private val steps = Regex("(?:^| )(?:um )?(10|[1-9]|eins?|${numbers.joinToString("|")}) stufen?(?= |$)")

        private val phrase = Regex(
            "(?:bitte )?(?:mach(?:e)? |stell(?:e)? )?" +
                "(?:(?:die |den )?(?:musik|medienlautstaerke|lautstaerke|ton|spotify) )?" +
                "(?:etwas |ein bisschen )?(lauter|laut|leiser|leise)(?: machen| stellen)?(?: bitte)?",
        )
        private val turn = Regex("(?:(?:dreh(?:e)? )?(?:die |den )?(?:lautstaerke|ton|musik) )(hoch|runter)(?: bitte)?")

        fun parse(input: String, wakeWord: String): MediaVolumeCommand? = parseRequest(input, wakeWord)?.command

        fun parseRequest(input: String, wakeWord: String): Request? {
            val normalized = StoreSearch.fold(input).removePrefix(StoreSearch.fold(wakeWord) + " ")
            val count = steps.find(normalized)
            val direction = count?.let { normalized.replaceRange(it.range, " ").trim().replace("  ", " ") } ?: normalized
            val action = (phrase.matchEntire(direction) ?: turn.matchEntire(direction))?.groupValues?.get(1)
            val command = when (action) {
                "laut", "lauter", "hoch" -> LOUDER
                "leise", "leiser", "runter" -> QUIETER
                else -> return null
            }
            val amount = count?.groupValues?.get(1)?.removeSuffix("s")
            return Request(command, amount?.toIntOrNull() ?: (numbers.indexOf(amount) + 1).coerceAtLeast(1))
        }
    }
}
