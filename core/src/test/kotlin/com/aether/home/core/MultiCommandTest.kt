package com.aether.home.core

import com.aether.home.core.tools.MultiCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class MultiCommandTest {
    private val now = LocalDateTime.of(2026, 12, 11, 15, 0)
    private fun split(s: String, extra: (String) -> Boolean = { false }) = MultiCommand.split(s, "Computer", now, extra)

    @Test fun timerAndVolume() = assertEquals(
        listOf("Stell einen Timer auf fünf Minuten", "mach die Musik zwei Stufen leiser"),
        split("Stell einen Timer auf fünf Minuten und mach die Musik zwei Stufen leiser"),
    )

    @Test fun titleWithUndStaysTogether() {
        assertNull(split("Spiel Liebe und Musik"))
        assertNull(split("Spiel Liebe und Musik") { it.startsWith("Spiel", true) })
    }

    @Test fun titleKeptWhenFollowedByCommand() = assertEquals(
        listOf("spiel Liebe und Musik", "mach lauter"),
        split("spiel Liebe und Musik und mach lauter") { it.startsWith("spiel ") },
    )

    @Test fun shoppingListItemsStayTogether() = assertNull(split("Setz Milch und Eier auf die Einkaufsliste"))

    @Test fun combinedUpdateStaysOneCommand() = assertNull(split("Such nach Updates und installiere das Update"))

    @Test fun durationWithUndStaysTogether() = assertNull(split("Stell einen Timer auf 5 Minuten und 30 Sekunden"))

    @Test fun threeCommandsInOrder() = assertEquals(
        listOf("Mach lauter", "den Bildschirm heller", "stell einen Timer auf 10 Minuten"),
        split("Mach lauter und den Bildschirm heller und stell einen Timer auf 10 Minuten."),
    )

    @Test fun dannAsSeparator() = assertEquals(
        listOf("Mach das Radio aus", "stell einen Wecker auf 7 Uhr"),
        split("Mach das Radio aus, dann stell einen Wecker auf 7 Uhr"),
    )

    @Test fun incompleteQuestionIsNotSplit() = assertNull(split("Mach lauter und stell einen Timer"))

    @Test fun singleCommand() = assertNull(split("Mach die Musik leiser"))
}
