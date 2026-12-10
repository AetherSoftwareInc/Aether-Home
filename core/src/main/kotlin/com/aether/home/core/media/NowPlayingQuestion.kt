package com.aether.home.core.media

import com.aether.home.core.connectors.StoreSearch

object NowPlayingQuestion {
    private val question = Regex(
        "(?:wie heis{1,2}t (?:das lied|der song|der titel|das stueck)(?: gerade)?|" +
            "welche(?:s|r) (?:lied|song|titel|stueck) (?:laeuft(?: gerade)?|spielt(?: gerade)?)|" +
            "was (?:laeuft|spielt)(?: gerade)?(?: auf spotify)?|was hoere ich(?: gerade)?|" +
            "wer singt (?:das|dieses lied)(?: gerade)?)",
    )

    fun matches(input: String, wakeWord: String): Boolean =
        question.matches(StoreSearch.fold(input).removePrefix(StoreSearch.fold(wakeWord) + " "))
}
