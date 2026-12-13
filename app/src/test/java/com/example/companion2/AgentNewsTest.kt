package com.example.companion2

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentNewsTest {
    private fun news(kind: String, message: String = "", source: String = "") =
        AgentEvent(1, kind, message, source, "")

    @After
    fun clear() {
        AgentNews.takeAll()
    }

    @Test
    fun oneThingSaysWhoAndWhat() {
        assertEquals("Codex a terminé : All 42 tests pass.", AgentNews.spoken(listOf(news("done", "All 42 tests pass.", "Codex")), false))
        assertEquals("Cursor a besoin de toi : Which database?", AgentNews.spoken(listOf(news("needs_input", "Which database?", "Cursor")), false))
        assertEquals("Codex a terminé : Shipped!", AgentNews.spoken(listOf(news("done", "Shipped!", "Codex")), false))
        assertEquals("Codex a terminé : Tests pass.", AgentNews.spoken(listOf(news("done", "Tests pass", "Codex")), false))
        assertEquals("Ton agent a rencontré un problème.", AgentNews.spoken(listOf(news("failed")), false))
        assertEquals("Pendant ton absence : Antigravity a terminé.", AgentNews.spoken(listOf(news("done", source = "Antigravity")), true))
    }

    @Test
    fun severalPutWhatNeedsYouFirst() {
        val said = AgentNews.spoken(
            listOf(
                news("done", "Refactor finished", "Codex"),
                news("info", "FYI", "Script"),
                news("needs_input", "Pick a name", "Cursor"),
                news("failed", "Deploy failed", "CI")
            ),
            true
        )
        assertTrue(said, said.startsWith("Pendant ton absence : Cursor a besoin de toi : Pick a name."))
        assertTrue(said, said.contains("CI a rencontré un problème."))
        assertTrue(said, said.contains("Codex a terminé."))
        assertTrue(said, said.endsWith("Et 1 autres."))
        assertFalse(said, said.contains("Refactor finished"))
    }

    @Test
    fun needsYouGlowsUntilTold() {
        assertFalse(AgentNews.needsYou())
        AgentNews.add(news("done"))
        assertFalse(AgentNews.needsYou())
        AgentNews.add(news("needs_input", "Which one?"))
        assertTrue(AgentNews.needsYou())
        assertEquals(2, AgentNews.count())
        assertTrue(AgentNews.firstWaitingSince > 0)
        assertEquals(2, AgentNews.takeAll().size)
        assertFalse(AgentNews.needsYou())
        assertEquals(0, AgentNews.count())
        assertEquals(0L, AgentNews.firstWaitingSince)
    }

    @Test
    fun keepsAtMostTwenty() {
        repeat(25) { AgentNews.add(news("info", "n$it")) }
        val kept = AgentNews.takeAll()
        assertEquals(20, kept.size)
        assertEquals("n5", kept.first().message)
    }
}
