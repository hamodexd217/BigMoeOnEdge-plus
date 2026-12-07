package com.bigmoe.onedge.core

import com.bigmoe.onedge.data.local.datastore.EngineSettings
import com.bigmoe.onedge.data.local.entity.MessageRole
import com.bigmoe.onedge.tools.ToolManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class AgentCompactionTest {

    private class RecordingSink : MessageSink {
        val saved = ArrayList<NewMessage>()
        override suspend fun save(message: NewMessage): String {
            saved.add(message)
            return "id${saved.size}"
        }
    }

    private class Env(scope: TestScope) {
        val fake = FakeEngineBackend() // reports n_ctx = 4096
        val engine = EngineController({ fake }, UnconfinedTestDispatcher(scope.testScheduler))
        val agent = AgentController(engine, ToolManager())
        val sink = RecordingSink()
    }

    private suspend fun env(scope: TestScope): Env {
        val e = Env(scope)
        e.engine.loadModel(File.createTempFile("m", ".gguf").apply { deleteOnExit() }.path, testLoadConfig())
        return e
    }

    private val filler = "word ".repeat(300) // about 500 estimated tokens per message

    private fun longHistory() = (1..12).flatMap {
        listOf(
            HistoryMessage("u$it", MessageRole.USER, "q$it $filler"),
            HistoryMessage("a$it", MessageRole.ASSISTANT, "r$it $filler")
        )
    }

    private val summaryTokens = listOf("The user asked many ", "questions about gradle.")
    private val summaryText = "The user asked many questions about gradle."

    @Test
    fun aLongChatIsSummarizedBeforeTheAnswerAndTheSummaryIsSaved() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(tokens = summaryTokens))
        e.fake.script.add(ScriptedTurn(tokens = listOf("done")))
        val events = e.agent.runAgentLoop(AgentRequest("s1", longHistory(), "next question", EngineSettings()), e.sink).toList()

        assertEquals(2, e.fake.calls.size)
        assertEquals(Compaction.SUMMARIZER_SYSTEM, e.fake.calls[0].system)
        assertTrue(e.fake.calls[1].system.contains(summaryText))
        assertTrue("the old messages must not be replayed", e.fake.calls[1].history.size < 24)
        assertTrue(e.fake.calls[1].clearKv)
        assertEquals("next question", e.fake.calls[1].prompt)

        assertEquals(listOf(MessageRole.SUMMARY, MessageRole.ASSISTANT), e.sink.saved.map { it.role })
        val stored = Compaction.decode(e.sink.saved[0].content)!!
        assertEquals(summaryText, stored.text)
        assertTrue(longHistory().any { it.id == stored.uptoId })
        assertTrue(events.any { it is AgentEvent.Compacting })
        assertTrue(events.filterIsInstance<AgentEvent.Compacted>().single().messages > 0)
        assertEquals("done", events.filterIsInstance<AgentEvent.Text>().joinToString("") { it.delta })
    }

    @Test
    fun nothingIsSummarizedWhenTheSettingIsOff() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(tokens = listOf("done")))
        e.agent.runAgentLoop(AgentRequest("s1", longHistory(), "next", EngineSettings(autoCompactEnabled = false)), e.sink).toList()
        assertEquals(1, e.fake.calls.size)
        assertEquals(listOf(MessageRole.ASSISTANT), e.sink.saved.map { it.role })
        assertFalse(e.fake.calls[0].system.contains("summarized"))
    }

    @Test
    fun aShortChatIsLeftAlone() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(tokens = listOf("done")))
        val hist = listOf(HistoryMessage("u1", MessageRole.USER, "hi"), HistoryMessage("a1", MessageRole.ASSISTANT, "hello"))
        e.agent.runAgentLoop(AgentRequest("s1", hist, "more", EngineSettings()), e.sink).toList()
        assertEquals(1, e.fake.calls.size)
    }

    @Test
    fun aStoredSummaryReplacesTheMessagesItCovers() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(tokens = listOf("ok")))
        val hist = listOf(
            HistoryMessage("u1", MessageRole.USER, "old question"),
            HistoryMessage("a1", MessageRole.ASSISTANT, "old answer"),
            HistoryMessage("s1", MessageRole.SUMMARY, Compaction.encode("a1", "OLD SUMMARY TEXT")),
            HistoryMessage("u2", MessageRole.USER, "newer question"),
            HistoryMessage("a2", MessageRole.ASSISTANT, "newer answer")
        )
        e.agent.runAgentLoop(AgentRequest("s1", hist, "now", EngineSettings()), e.sink).toList()
        val call = e.fake.calls.single()
        assertTrue(call.system.contains("OLD SUMMARY TEXT"))
        assertEquals(listOf(ChatTurn("user", "newer question"), ChatTurn("assistant", "newer answer")), call.history)
    }

    @Test
    fun aFailedSummaryDoesNotStopTheTurnAndTheAppWritesItsOwnNotes() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(ok = false, error = "boom"))
        e.fake.script.add(ScriptedTurn(tokens = listOf("still answered")))
        val events = e.agent.runAgentLoop(AgentRequest("s1", longHistory(), "next", EngineSettings()), e.sink).toList()
        assertEquals(listOf(MessageRole.SUMMARY, MessageRole.ASSISTANT), e.sink.saved.map { it.role })
        assertTrue(Compaction.decode(e.sink.saved[0].content)!!.text.startsWith("Automatic notes"))
        assertTrue(e.fake.calls[1].system.contains("Automatic notes"))
        assertEquals("still answered", events.filterIsInstance<AgentEvent.Text>().joinToString("") { it.delta })
        assertTrue(events.filterIsInstance<AgentEvent.Compacted>().single().messages > 0)
    }

    @Test
    fun aSummaryThatPlaysTheInstructionBackIsReplacedByTheAppsOwnNotes() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(tokens = listOf("The user requested a faithful, compact summary of the conversation for continuation by another assistant. ", "The assistant must not answer or continue the conversation itself.")))
        e.fake.script.add(ScriptedTurn(tokens = listOf("ok")))
        e.agent.runAgentLoop(AgentRequest("s1", longHistory(), "next", EngineSettings()), e.sink).toList()
        val stored = Compaction.decode(e.sink.saved[0].content)!!.text
        assertTrue(stored, stored.startsWith("Automatic notes"))
        assertFalse(stored.contains("must not answer or continue"))
    }

    @Test
    fun theOldMessagesGoIntoTheSummarizersPromptNotItsHistory() = runTest {
        // Regression (device, n_ctx 2000): as history they were dropped whole by the planner and the model summarized the instruction.
        val e = env(this)
        e.fake.script.add(ScriptedTurn(tokens = summaryTokens))
        e.fake.script.add(ScriptedTurn(tokens = listOf("done")))
        e.agent.runAgentLoop(AgentRequest("s1", longHistory(), "next question", EngineSettings()), e.sink).toList()
        val call = e.fake.calls[0]
        assertTrue("history must be empty", call.history.isEmpty())
        assertTrue(call.prompt.startsWith("<conversation>\nUser: q1 "))
        assertTrue(call.prompt.contains("Summarize the conversation above"))
        assertFalse("thinking is off for the summary", call.think)
    }

    @Test
    fun aLongAnswerThatFilledTheContextIsFoldedRightAfterItNotOnTheNextMessage() = runTest {
        // The device case: one answer filled a 2,000-token context; the summary used to start only when the user said "continue".
        val e = env(this)
        val answerEnd = "oscillator.stop(ctx.currentTime"
        e.fake.script.add(ScriptedTurn(tokens = listOf("here is the game ", "x".repeat(2000), answerEnd), stats = GenerationStats(nGenerated = 900, nPast = 3900)))
        e.fake.script.add(ScriptedTurn(tokens = listOf("The user wants a game with sound; the reply stopped inside the audio code.")))
        val events = e.agent.runAgentLoop(AgentRequest("s1", emptyList(), "code a random game with great sound", EngineSettings()), e.sink).toList()

        assertEquals("one answer, one summary", 2, e.fake.calls.size)
        assertEquals(Compaction.SUMMARIZER_SYSTEM, e.fake.calls[1].system)
        assertTrue(e.fake.calls[1].prompt.contains("User: code a random game with great sound"))
        assertTrue(e.fake.calls[1].prompt.contains("Assistant: here is the game"))
        assertEquals(listOf(MessageRole.ASSISTANT, MessageRole.SUMMARY), e.sink.saved.map { it.role })
        val stored = Compaction.decode(e.sink.saved[1].content)!!
        assertEquals("the summary covers the assistant message just saved", "id1", stored.uptoId)
        assertTrue(stored.text.contains("The user wants a game"))
        assertTrue("the exact end of the reply is kept for \"continue\"", stored.text.endsWith(answerEnd))
        val order = events.map { it::class.simpleName }
        assertTrue(order.indexOf("Compacting") > order.indexOf("MessageSaved"))
        assertEquals("Done", order.last())
    }

    @Test
    fun noPostTurnCompactionWhenTheContextHasRoom() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(tokens = listOf("short answer"), stats = GenerationStats(nGenerated = 5, nPast = 300)))
        e.agent.runAgentLoop(AgentRequest("s1", emptyList(), "hi", EngineSettings()), e.sink).toList()
        assertEquals(1, e.fake.calls.size)
        assertEquals(listOf(MessageRole.ASSISTANT), e.sink.saved.map { it.role })
    }

    @Test
    fun noPostTurnCompactionWhenTheSettingIsOff() = runTest {
        val e = env(this)
        e.fake.script.add(ScriptedTurn(tokens = listOf("x".repeat(3000)), stats = GenerationStats(nGenerated = 900, nPast = 3900)))
        e.agent.runAgentLoop(AgentRequest("s1", emptyList(), "hi", EngineSettings(autoCompactEnabled = false)), e.sink).toList()
        assertEquals(1, e.fake.calls.size)
    }
}
