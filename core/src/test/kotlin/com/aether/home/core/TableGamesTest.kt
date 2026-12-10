package com.aether.home.core

import com.aether.home.core.tools.TableGames
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TableGamesTest {
    @Test fun rollsDiceAndFlipsCoins() {
        val random = Random(231)
        repeat(30) {
            assertTrue(TableGames.reply("Würfle bitte!", random)!!.matches(Regex("Ich habe eine [1-6] gewürfelt[.]")))
            assertTrue(TableGames.reply("Wirf eine Münze", random) in setOf("Kopf.", "Zahl."))
        }
        assertNull(TableGames.reply("Erklär mir, wie ich eine Münze werfe"))
    }
}
