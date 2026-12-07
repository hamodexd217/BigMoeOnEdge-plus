package com.bigmoe.onedge.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReasoningEffortTest {

    @Test
    fun levelsAreLowestFirstAndMatchTheTemplateNames() {
        assertEquals(listOf("low", "medium", "high", "xhigh", "max"), ReasoningEffort.LEVELS)
        assertEquals("high", ReasoningEffort.DEFAULT)
        assertTrue(ReasoningEffort.DEFAULT in ReasoningEffort.LEVELS)
    }

    @Test
    fun knownLevelsAreKeptInLowerCase() {
        for (level in ReasoningEffort.LEVELS) assertEquals(level, ReasoningEffort.normalize(level))
        assertEquals("high", ReasoningEffort.normalize("  HIGH "))
        assertEquals("xhigh", ReasoningEffort.normalize("XHigh"))
    }

    @Test
    fun unknownOrMissingLevelsFallBackToHigh() {
        // The template raises on a name it does not know, so an unknown value must never be passed on. "none" and "minimal"
        // are not levels the user can pick (thinking off asks for the lowest inside the engine).
        for (bad in listOf(null, "", "bogus", "0.5", "none", "minimal")) {
            assertEquals(bad.toString(), ReasoningEffort.DEFAULT, ReasoningEffort.normalize(bad))
        }
    }

    @Test
    fun aGenerationRequestDefaultsToHigh() {
        val r = GenerationRequest(
            system = "", history = emptyList(), prompt = "hi", expectedKey = "k", maxTokens = 16, think = true
        )
        assertEquals("high", r.reasoningEffort)
    }

    @Test
    fun theControllerHandsTheNormalizedEffortToTheEngineBeforeEveryGeneration() = runTest {
        val fake = FakeEngineBackend()
        val c = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        val f = java.io.File.createTempFile("model", ".gguf").apply { deleteOnExit() }
        c.loadModel(f.path, testLoadConfig())

        fun request(effort: String) = GenerationRequest(
            system = "", history = emptyList(), prompt = "hi", expectedKey = "k", maxTokens = 16, think = true, reasoningEffort = effort
        )
        fake.script.add(ScriptedTurn(tokens = listOf("a")))
        c.generate(request("  MAX ")).toList()
        fake.script.add(ScriptedTurn(tokens = listOf("b")))
        c.generate(request("bogus")).toList()
        fake.script.add(ScriptedTurn(tokens = listOf("c")))
        c.generate(request("")).toList()
        // an unknown or empty name is never passed on; it becomes High
        assertEquals(listOf("max", "high", "high"), fake.efforts)
    }


    // ---------------------------------------------------------------- thinking length for models without an effort

    @Test
    fun thinkingLevelsAreTheSameFiveNamesAndDefaultToMax() {
        assertEquals("max", ReasoningEffort.MAX)
        assertEquals("max", ReasoningEffort.normalizeThinkingLevel(null))
        assertEquals("max", ReasoningEffort.normalizeThinkingLevel("nonsense"))
        for (level in ReasoningEffort.LEVELS) assertEquals(level, ReasoningEffort.normalizeThinkingLevel(level))
        assertEquals("low", ReasoningEffort.normalizeThinkingLevel("  LOW "))
    }

    @Test
    fun budgetsGrowWithTheLevelAndOnlyMaxIsUnlimited() {
        val budgets = ReasoningEffort.LEVELS.map { ReasoningEffort.thinkingBudgetTokens(it) }
        assertEquals(listOf(256, 768, 2048, 6144, 0), budgets)
        assertEquals(0, ReasoningEffort.thinkingBudgetTokens(null))
        assertEquals(768, ReasoningEffort.thinkingBudgetChars("low"))
    }

    @Test
    fun cutNoteKeepsTheEndOfTheReasoningAndOrdersTheAnswer() {
        val note = ReasoningEffort.cutNote("start " + "m".repeat(5000) + " THE CONCLUSION")
        assertTrue(note.startsWith("\n\n[Your reasoning hit its length limit"))
        assertTrue(note.endsWith("THE CONCLUSION"))
        assertFalse(note.contains("start "))
        assertTrue(note.length < ReasoningEffort.CUT_NOTE_CHARS + 300)
        assertTrue(ReasoningEffort.cutNote("short").endsWith("short"))
    }
}
