package com.bigmoe.onedge.core

import com.bigmoe.onedge.data.local.datastore.EngineSettings
import com.bigmoe.onedge.data.local.entity.MessageRole
import com.bigmoe.onedge.tools.ToolManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The five thinking levels as a cap on reasoning, for models whose template takes no effort. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentThinkingLevelTest {

    private class RecordingSink : MessageSink {
        val saved = ArrayList<NewMessage>()
        override suspend fun save(message: NewMessage): String { saved.add(message); return "id${saved.size}" }
    }

    private class Env(scope: TestScope, thinkControl: String) {
        val fake = FakeEngineBackend(
            mapOf("arch" to "fake", "n_ctx" to "8192", "n_expert_used" to "8", "load_seconds" to "1.0", "think_control" to thinkControl)
        )
        val engine = EngineController({ fake }, UnconfinedTestDispatcher(scope.testScheduler))
        val agent = AgentController(engine, ToolManager())
        val sink = RecordingSink()
    }

    private suspend fun env(scope: TestScope, thinkControl: String = "template"): Env {
        val e = Env(scope, thinkControl)
        e.engine.loadModel(File.createTempFile("m", ".gguf").apply { deleteOnExit() }.path, testLoadConfig())
        return e
    }

    private val thought = "x".repeat(100) // one scripted reasoning delta; 20 of them are 2,000 characters
    private val longThought = List(20) { thought }

    private fun settings(level: String) = EngineSettings(thinkingEnabled = true, thinkingLevel = level, autoCompactEnabled = false)

    @Test
    fun aLowLevelCutsTheReasoningAndAnswersInASecondPassWithThinkingOff() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(reasoningTokens = longThought, tokens = listOf("never reached")))
        e.fake.script.add(ScriptedTurn(tokens = listOf("final ", "answer")))
        val events = e.agent.runAgentLoop(AgentRequest("s1", emptyList(), "why is the sky blue", settings("low")), e.sink).toList()

        assertEquals(2, e.fake.calls.size)
        assertTrue("the first pass thinks", e.fake.calls[0].think)
        assertFalse("the second pass does not", e.fake.calls[1].think)
        assertEquals("why is the sky blue", e.fake.calls[0].prompt)
        assertTrue(e.fake.calls[1].prompt.startsWith("why is the sky blue\n\n[Your reasoning hit its length limit"))
        assertTrue("the end of the reasoning is handed back", e.fake.calls[1].prompt.endsWith(thought))
        assertTrue(events.any { it is AgentEvent.Notice && it.text == AgentController.NOTE_THINKING_CUT })

        val saved = e.sink.saved.single()
        assertEquals(MessageRole.ASSISTANT, saved.role)
        assertEquals("final answer", saved.content)
        val kept = saved.reasoning
        assertNotNull(kept)
        // Low is 256 tokens = 768 characters by the estimate: the delta that crossed it is the last one kept.
        assertTrue("kept ${kept!!.length} chars", kept.length in 769..900)
        assertEquals("final answer", events.filterIsInstance<AgentEvent.Text>().joinToString("") { it.delta })
    }

    @Test
    fun maxHasNoCap() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(reasoningTokens = longThought, tokens = listOf("answer")))
        val events = e.agent.runAgentLoop(AgentRequest("s1", emptyList(), "q", settings("max")), e.sink).toList()
        assertEquals(1, e.fake.calls.size)
        assertEquals(2000, e.sink.saved.single().reasoning!!.length)
        assertFalse(events.any { it is AgentEvent.Notice && it.text == AgentController.NOTE_THINKING_CUT })
    }

    @Test
    fun reasoningShorterThanTheCapIsLeftAlone() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(reasoningTokens = listOf("short reasoning"), tokens = listOf("answer")))
        e.agent.runAgentLoop(AgentRequest("s1", emptyList(), "q", settings("low")), e.sink).toList()
        assertEquals(1, e.fake.calls.size)
        assertEquals("answer", e.sink.saved.single().content)
    }

    @Test
    fun thinkingOffMeansNoCapAndNoThinking() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(tokens = listOf("answer")))
        e.agent.runAgentLoop(AgentRequest("s1", emptyList(), "q", EngineSettings(thinkingEnabled = false, thinkingLevel = "low", autoCompactEnabled = false)), e.sink).toList()
        assertEquals(1, e.fake.calls.size)
        assertFalse(e.fake.calls[0].think)
    }

    @Test
    fun aModelThatTakesAnEffortGetsItThroughTheTemplateNotACap() = runTest {
        val e = env(this, thinkControl = "effort")
        e.fake.script.add(ScriptedTurn(reasoningTokens = longThought, tokens = listOf("answer")))
        e.agent.runAgentLoop(AgentRequest("s1", emptyList(), "q", settings("low")), e.sink).toList()
        assertEquals("no second pass", 1, e.fake.calls.size)
    }

    @Test
    fun aModelThatCannotStopThinkingIsNotCut() = runTest {
        val e = env(this, thinkControl = "none")
        e.fake.script.add(ScriptedTurn(reasoningTokens = longThought, tokens = listOf("answer")))
        e.agent.runAgentLoop(AgentRequest("s1", emptyList(), "q", settings("low")), e.sink).toList()
        assertEquals(1, e.fake.calls.size)
    }

    @Test
    fun theUsersStopIsNotMistakenForACut() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(reasoningTokens = listOf("thinking"), blockUntilStopped = true))
        val job = launchAgent(e, settings("low"))
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { e.fake.started.await(5, java.util.concurrent.TimeUnit.SECONDS) }
        e.agent.requestStop()
        job.join()
        assertEquals("no second pass after Stop", 1, e.fake.calls.size)
    }

    private fun launchAgent(e: Env, s: EngineSettings) =
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            e.agent.runAgentLoop(AgentRequest("s1", emptyList(), "q", s), e.sink).toList()
        }
}
