package com.aether.home.core.tools

import com.aether.home.core.connectors.StoreSearch
import kotlin.random.Random

object TableGames {
    fun reply(text: String, random: Random = Random.Default): String? =
        when (StoreSearch.fold(text).removePrefix("bitte ").removeSuffix(" bitte")) {
            "wuerfle", "wuerfel", "wuerfle einmal", "wuerfel einmal", "wirf einen wuerfel" ->
                "Ich habe eine ${random.nextInt(1, 7)} gewürfelt."
            "wirf eine muenze", "wirf die muenze", "kopf oder zahl" ->
                if (random.nextBoolean()) "Kopf." else "Zahl."
            else -> null
        }
}
