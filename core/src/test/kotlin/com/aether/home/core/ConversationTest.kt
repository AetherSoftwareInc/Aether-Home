package com.aether.home.core

import com.aether.home.core.ai.ChatTemplate
import com.aether.home.core.ai.CommandExtractor
import com.aether.home.core.ai.ConversationEnd
import com.aether.home.core.ai.FollowUpResolver
import com.aether.home.core.ai.HistoryWindow
import com.aether.home.core.ai.LocalModel
import com.aether.home.core.ai.ModelAdvisor
import com.aether.home.core.ai.ModelCatalog
import com.aether.home.core.ai.SentenceStream
import com.aether.home.core.ai.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.aether.home.core.ai.ModelTier
import org.junit.Test
import java.io.File

class ConversationTest {

    @Test fun followUps() {
        assertEquals("Wie wird das Wetter morgen in Hamburg?", FollowUpResolver.resolve("und morgen?", "Wie wird das Wetter heute in Hamburg?"))
        assertEquals("Wie wird das Wetter in Hamburg morgen?", FollowUpResolver.resolve("Und morgen?", "Wie wird das Wetter in Hamburg"))
        assertEquals("Wie wird das Wetter heute in München?", FollowUpResolver.resolve("und in München?", "Wie wird das Wetter heute in Hamburg?"))
        assertEquals("Wie wird das Wetter in München?", FollowUpResolver.resolve("Was ist mit München?", "Wie wird das Wetter?"))
        assertEquals("Wie spät ist es?", FollowUpResolver.resolve("Wie spät ist es?", "Wie wird das Wetter?"))
        assertEquals("und morgen?", FollowUpResolver.resolve("und morgen?", null))
        assertTrue(FollowUpResolver.resolve("und warum?", "Ist der Himmel blau").contains("Ist der Himmel blau"))
        assertFalse(FollowUpResolver.isFollowUp("Setz Milch auf die Einkaufsliste"))
    }

    @Test fun conversationEnd() {
        assertTrue(ConversationEnd.isEnd("Danke, das war's"))
        assertTrue(ConversationEnd.isEnd("Tschüss"))
        assertTrue(ConversationEnd.isEnd("nein danke"))
        assertFalse(ConversationEnd.isEnd("Wie wird das Wetter morgen?"))
    }

    @Test fun templates() {
        val turns = listOf(Turn(true, "Hallo"), Turn(false, "Hi!"), Turn(true, "Wie geht's?"))
        val g = ChatTemplate.GEMMA.format("SYS", turns)
        assertTrue(g.startsWith("<start_of_turn>user\nSYS\n\nHallo<end_of_turn>"))
        assertTrue(g.endsWith("<start_of_turn>model\n"))
        val q = ChatTemplate.CHATML.format("SYS", turns)
        assertTrue(q.startsWith("<|im_start|>system\nSYS<|im_end|>"))
        assertTrue(q.endsWith("<|im_start|>assistant\n"))
        assertEquals("Hallo du.", ChatTemplate.CHATML.clean("Hallo du.<|im_end|>"))
        assertEquals(ChatTemplate.GEMMA, ChatTemplate.parse("gemma"))
    }

    @Test fun historyWindow() {
        val turns = (1..20).map { Turn(it % 2 == 1, "Nachricht $it ".repeat(10)) }
        val fit = HistoryWindow.fit(turns, maxChars = 600)
        assertTrue(fit.first().user)
        assertTrue(fit.sumOf { it.text.length } <= 700)
        assertEquals(turns.last(), fit.last())
    }

    @Test fun commands() {
        val e = CommandExtractor.extract("<befehl>Timer 10 Minuten</befehl>")
        assertEquals("Timer 10 Minuten", e.command)
        assertEquals("", e.speech)
        val n = CommandExtractor.extract("Gern! Das Wetter ist schön.")
        assertNull(n.command)
        assertTrue(CommandExtractor.hasOpenTag("Okay <befehl>Timer 1"))
        assertFalse(CommandExtractor.hasOpenTag("Okay <befehl>Timer</befehl>"))
    }

    @Test fun sentenceStream() {
        val s = SentenceStream()
        assertEquals(emptyList<String>(), s.feed("Heute ist der 3. Dez"))
        assertEquals(listOf("Heute ist der 3. Dezember."), s.feed("Heute ist der 3. Dezember. Es wird"))
        assertEquals(listOf("Es wird sonnig!"), s.feed("Heute ist der 3. Dezember. Es wird sonnig! Bis"))
        assertEquals("Bis bald", s.finish("Heute ist der 3. Dezember. Es wird sonnig! Bis bald"))
    }

    @Test fun modelCatalog() {
        val dir = System.getProperty("aether.storeDir")
        val raw = File(dir, "models.json").readText()
        val catalog = ModelCatalog.parse(raw)
        assertNotNull(catalog)
        assertTrue(catalog!!.models.size >= 2)
        catalog.models.forEach { m ->
            assertTrue(m.url.startsWith("https://"))
            assertTrue(m.isGguf)
            assertNotNull(m.modelTier)
            ChatTemplate.parse(m.template)
        }
        // Je Stufe genau ein Modell
        assertEquals(ModelTier.entries.toSet(), catalog.models.mapNotNull { it.modelTier }.toSet())
        assertEquals("eco", ModelAdvisor.recommend(3600, catalog.models, 8)!!.tier)
        assertEquals("pro", ModelAdvisor.recommend(7600, catalog.models, 8)!!.tier)
        val small = LocalModel("s", "S", "", "https://x", "s.task", 500, 2.0)
        val big = LocalModel("b", "B", "", "https://x", "b.task", 1600, 5.5)
        assertEquals(small, ModelAdvisor.recommend(4 * 1024, listOf(small, big)))
        assertEquals(big, ModelAdvisor.recommend(8 * 1024, listOf(small, big)))
        assertEquals(small, ModelAdvisor.recommend(1024, listOf(small, big)))
    }
}
