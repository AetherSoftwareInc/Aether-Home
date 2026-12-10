package com.aether.home.core.media

import com.aether.home.core.connectors.StoreSearch

object NowPlayingQuestion {
    private val question = Regex(
        "(?:wie heis{1,2}t (?:das lied|der song|der titel|das stueck)(?: gerade)?|" +
            "welche(?:s|r) (?:lied|song|titel|stueck) (?:laeuft(?: gerade)?|spielt(?: gerade)?)|" +
            "was (?:laeuft|spielt)(?: da)?(?: gerade)?(?: da)?(?: auf spotify)?|was hoere ich(?: gerade)?|" +
            "wer singt (?:das|dieses lied)(?: gerade)?)",
    )

    private val recognize = Regex(
        "(?:bitte )?(?:erkenn(?:e)?|identifizier(?:e)?|find(?:e)? heraus) (?:mal )?(?:dieses|das|den|diesen) (?:lied|song|titel|stueck|musik)(?: hier)?(?: bitte)?|" +
            "(?:hoer(?:e)?|hor) (?:mal )?(?:zu|hin) (?:und sag mir |was das fuer ein )?(?:welches lied|was das (?:ist|fuer ein lied ist)|lied ist)(?: das ist)?",
    )

    /** Ausdrücklicher Erkennungsbefehl: geht direkt ans Mikrofon (auch für Musik von einem anderen Gerät). */
    fun asksToRecognize(input: String, wakeWord: String): Boolean =
        recognize.matches(StoreSearch.fold(input).removePrefix(StoreSearch.fold(wakeWord) + " "))

    fun matches(input: String, wakeWord: String): Boolean =
        question.matches(StoreSearch.fold(input).removePrefix(StoreSearch.fold(wakeWord) + " "))
}
