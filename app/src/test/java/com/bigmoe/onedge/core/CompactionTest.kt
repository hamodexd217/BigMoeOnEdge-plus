package com.bigmoe.onedge.core

import com.bigmoe.onedge.data.local.entity.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactionTest {

    private fun m(id: String, role: MessageRole, content: String = id) = HistoryMessage(id, role, content)

    @Test
    fun summaryRoundTripsThroughItsStoredForm() {
        val stored = Compaction.encode("abc-1", "  hello\nworld ")
        assertEquals(Compaction.Stored("abc-1", "hello\nworld"), Compaction.decode(stored))
        assertNull(Compaction.decode("an ordinary message"))
        assertNull(Compaction.decode("bmoe-summary upto=\ntext"))
    }

    @Test
    fun resolveSendsTheSummaryAndOnlyTheMessagesAfterWhatItCovers() {
        val stored = listOf(
            m("u1", MessageRole.USER), m("a1", MessageRole.ASSISTANT),
            m("u2", MessageRole.USER), m("a2", MessageRole.ASSISTANT),
            m("s1", MessageRole.SUMMARY, Compaction.encode("a1", "S1 text")),
            m("u3", MessageRole.USER)
        )
        val r = Compaction.resolve(stored)
        assertEquals("S1 text", r.summary)
        assertEquals(listOf("u2", "a2", "u3"), r.history.map { it.id })
    }

    @Test
    fun withoutASummaryEverythingIsSent() {
        val r = Compaction.resolve(listOf(m("u1", MessageRole.USER), m("a1", MessageRole.ASSISTANT)))
        assertEquals("", r.summary)
        assertEquals(2, r.history.size)
    }

    @Test
    fun aSummaryWhoseCoveredMessageIsGoneFallsBackToTheOlderOne() {
        val stored = listOf(
            m("u1", MessageRole.USER), m("a1", MessageRole.ASSISTANT),
            m("s1", MessageRole.SUMMARY, Compaction.encode("u1", "older")),
            m("u2", MessageRole.USER),
            m("s2", MessageRole.SUMMARY, Compaction.encode("gone", "broken")),
            m("a2", MessageRole.ASSISTANT)
        )
        val r = Compaction.resolve(stored)
        assertEquals("older", r.summary)
        assertEquals(listOf("a1", "u2", "a2"), r.history.map { it.id })
    }

    @Test
    fun theNewestSummaryWinsAndOlderSummariesAreNeverSent() {
        val stored = listOf(
            m("u1", MessageRole.USER), m("a1", MessageRole.ASSISTANT),
            m("s1", MessageRole.SUMMARY, Compaction.encode("a1", "one")),
            m("u2", MessageRole.USER), m("a2", MessageRole.ASSISTANT),
            m("s2", MessageRole.SUMMARY, Compaction.encode("a2", "two")),
            m("u3", MessageRole.USER)
        )
        val r = Compaction.resolve(stored)
        assertEquals("two", r.summary)
        assertEquals(listOf("u3"), r.history.map { it.id })
    }

    @Test
    fun aSummaryNamingAMessageAfterItselfIsIgnored() {
        val stored = listOf(m("s1", MessageRole.SUMMARY, Compaction.encode("u1", "x")), m("u1", MessageRole.USER))
        assertEquals("", Compaction.resolve(stored).summary)
    }

    @Test
    fun compactionStartsOnlyAbovePercentOfContextAndOnlyInABigEnoughContext() {
        assertTrue(Compaction.needed(2500, 4096, 60))
        assertFalse(Compaction.needed(2400, 4096, 60))
        assertFalse(Compaction.needed(1000, 1024, 40))
        // the share is clamped to 40..70
        assertEquals(3000 > 4096 * 70 / 100, Compaction.needed(3000, 4096, 99))
    }

    private fun turn(role: String, chars: Int) = ChatTurn(role, "x".repeat(chars))

    @Test
    fun theCutLandsOnAUserMessageAndKeepsTheNewestTurnsThatFit() {
        val turns = (0 until 8).map { turn(if (it % 2 == 0) ChatTurn.USER else ChatTurn.ASSISTANT, 3000) }
        val roles = (0 until 8).map { if (it % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT }
        val cut = Compaction.splitIndex(turns, roles, 8192)
        assertEquals(6, cut)
        assertEquals(MessageRole.USER, roles[cut])
        assertEquals(0, Compaction.splitIndex(turns, emptyList(), 8192))
    }

    @Test
    fun aCutNeverSeparatesAUserMessageFromItsContextOrToolResult() {
        val roles = listOf(
            MessageRole.USER, MessageRole.CONTEXT, MessageRole.ASSISTANT, MessageRole.USER,
            MessageRole.TOOL, MessageRole.ASSISTANT, MessageRole.USER, MessageRole.ASSISTANT
        )
        val turns = roles.map { turn(if (it == MessageRole.ASSISTANT) ChatTurn.ASSISTANT else ChatTurn.USER, 3000) }
        val cut = Compaction.splitIndex(turns, roles, 8192)
        assertTrue(cut == roles.size || roles[cut] == MessageRole.USER)
    }

    @Test
    fun whenTheRunningTurnAloneIsTooBigAllStoredHistoryIsFolded() {
        val roles = (0 until 8).map { if (it % 2 == 0) MessageRole.USER else MessageRole.ASSISTANT }
        val turns = roles.map { turn(if (it == MessageRole.USER) ChatTurn.USER else ChatTurn.ASSISTANT, 3000) } +
            listOf(turn(ChatTurn.USER, 30000), turn(ChatTurn.ASSISTANT, 30000))
        assertEquals(8, Compaction.splitIndex(turns, roles, 8192))
    }

    @Test
    fun tinyStretchesAreNotWorthASummary() {
        val turns = listOf(ChatTurn(ChatTurn.USER, "hi"), ChatTurn(ChatTurn.ASSISTANT, "hello"))
        assertFalse(Compaction.worthFolding(turns, 2))
        assertFalse(Compaction.worthFolding(turns, 0))
    }

    @Test
    fun cleanSummaryDropsReasoningAndRejectsUnusableAnswers() {
        assertEquals("The user wants a login page in Kotlin.", Compaction.cleanSummary("<think>plan</think>The user wants a login page in Kotlin.", 4096))
        assertNull(Compaction.cleanSummary("<think>still thinking about it and more of it", 4096))
        assertNull(Compaction.cleanSummary("ok", 4096))
        assertEquals("The user asked about gradle builds and CI.", Compaction.cleanSummary("Summary: The user asked about gradle builds and CI.", 4096))
        assertEquals(Compaction.summaryTokens(4096) * 5, Compaction.cleanSummary("a".repeat(100_000), 4096)!!.length)
    }

    @Test
    fun theSummarizerRequestMentionsAnEarlierSummaryOnlyWhenThereIsOne() {
        assertTrue(Compaction.summaryPrompt("PREV", 100).contains("<earlier_summary>\nPREV"))
        assertFalse(Compaction.summaryPrompt("", 100).contains("earlier_summary"))
    }


    // ---------------------------------------------------------------- 0.7.2: the summarizer must always see the conversation

    private fun turn(role: String, text: String) = ChatTurn(role, text)

    @Test
    fun transcriptFitsItsBudgetAndKeepsTheUsersRequestWhole() {
        val request = "code a random game, 2d, great sound effects"
        val turns = listOf(turn(ChatTurn.USER, request), turn(ChatTurn.ASSISTANT, "fun beep() {\n  gain.gain.setValueAt\n}\n".repeat(900)))
        val text = Compaction.buildTranscript(turns, 600)
        assertTrue("estimate ${ContextPlanner.estimateTokens(text)} must fit 600", ContextPlanner.estimateTokens(text) <= 600)
        assertTrue(text.startsWith("User: $request"))
        assertTrue(text.contains("Assistant: "))
        assertTrue("the long reply is cut in the middle", text.contains("[...]"))
    }

    @Test
    fun transcriptKeepsEverythingWhenItFits() {
        val turns = listOf(turn(ChatTurn.USER, "hi there"), turn(ChatTurn.ASSISTANT, "hello, how can I help?"), turn(ChatTurn.USER, "tell me about gradle"))
        assertEquals("User: hi there\n\nAssistant: hello, how can I help?\n\nUser: tell me about gradle", Compaction.buildTranscript(turns, 2000))
        assertEquals("", Compaction.buildTranscript(emptyList(), 2000))
    }

    @Test
    fun aHugeMessageCannotSqueezeOutTheShortOnes() {
        val turns = listOf(
            turn(ChatTurn.USER, "first request"), turn(ChatTurn.ASSISTANT, "x".repeat(50_000)),
            turn(ChatTurn.USER, "second request"), turn(ChatTurn.ASSISTANT, "y".repeat(50_000))
        )
        val text = Compaction.buildTranscript(turns, 500)
        assertTrue(text.contains("User: first request"))
        assertTrue(text.contains("User: second request"))
        assertTrue(ContextPlanner.estimateTokens(text) <= 500)
    }

    @Test
    fun transcriptBudgetStaysUsableInASmallContext() {
        // The device case: n_ctx 2000, a 250-token summary, about 170 tokens of instruction.
        val budget = Compaction.transcriptBudget(2000, 40, 170, Compaction.summaryTokens(2000))
        assertTrue("budget $budget", budget in 800..1300)
        assertTrue(Compaction.transcriptBudget(1536, 40, 170, 192) >= 160)
        assertEquals(160, Compaction.transcriptBudget(100, 40, 170, 192)) // never below a floor
    }

    @Test
    fun summaryRequestPutsTheConversationBeforeTheInstruction() {
        val r = Compaction.summaryRequest("User: hi", "", 100)
        assertTrue(r.startsWith("<conversation>\nUser: hi\n</conversation>\n\nSummarize the conversation above"))
        assertTrue(Compaction.summaryRequest("User: hi", "OLD", 100).contains("<earlier_summary>\nOLD"))
    }

    // the text the device produced, from the screenshot: the instruction played back
    private val echoedInstruction = "The user requested a faithful, compact summary of the conversation for continuation by another assistant. " +
        "The summary must include user goals, constraints, decisions, facts. The assistant must not answer or continue the conversation itself."

    @Test
    fun aSummaryThatIsTheInstructionPlayedBackIsRejected() {
        assertTrue(Compaction.echoesInstruction(echoedInstruction))
        assertNull(Compaction.acceptSummary(echoedInstruction, 2000, "code a random game"))
        assertFalse(Compaction.echoesInstruction("The user wants a 2D game with sound effects; the reply stopped inside beep()."))
        assertEquals(
            "The user wants a 2D game with sound effects.",
            Compaction.acceptSummary("The user wants a 2D game with sound effects.", 2000, "code a random game")
        )
    }

    @Test
    fun faithfulnessIsMildButCatchesASummaryOfSomethingElse() {
        val source = "please build a gradle plugin that publishes artifacts to a private repository, with signing, versioning and changelog generation"
        assertTrue(Compaction.looksFaithful("They asked for a gradle plugin that publishes artifacts.", source))
        assertFalse("shares nothing with a long enough source", Compaction.looksFaithful("Greetings were exchanged and weather discussed.", source))
        assertTrue("a short source cannot tell", Compaction.looksFaithful("Greetings were exchanged.", "hi hello"))
        assertTrue("another language is not punished by a tiny source", Compaction.looksFaithful("El usuario saludo.", "hola amigo"))
    }

    @Test
    fun lastReplyTailIsTheEndOfAnAssistantTurnOnly() {
        val reply = ChatTurn(ChatTurn.ASSISTANT, "a".repeat(2000) + "THE END")
        val tail = Compaction.lastReplyTail(listOf(turn(ChatTurn.USER, "q"), reply), 300)
        assertTrue(tail.startsWith("[...]") && tail.endsWith("THE END") && tail.length <= 305)
        assertEquals("", Compaction.lastReplyTail(listOf(reply, turn(ChatTurn.USER, "q")), 300))
        assertEquals("short", Compaction.lastReplyTail(listOf(turn(ChatTurn.ASSISTANT, "short")), 300))
        assertEquals("", Compaction.lastReplyTail(emptyList(), 300))
        assertEquals(1200, Compaction.tailChars(100_000))
        assertEquals(300, Compaction.tailChars(1000))
    }

    @Test
    fun withLastReplyTailAppendsTheVerbatimEnd() {
        val folded = listOf(turn(ChatTurn.USER, "make a game"), turn(ChatTurn.ASSISTANT, "x".repeat(3000) + "gain.gain.setValueAt"))
        val out = Compaction.withLastReplyTail("They want a game.", folded, 2000)
        assertTrue(out.startsWith("They want a game."))
        assertTrue(out.contains("ended with (verbatim)"))
        assertTrue(out.endsWith("gain.gain.setValueAt"))
        assertEquals("S", Compaction.withLastReplyTail("S", listOf(turn(ChatTurn.USER, "q")), 2000))
    }

    @Test
    fun fallbackSummaryNamesTheRequestAndTheEndOfTheLastReply() {
        val folded = listOf(
            turn(ChatTurn.USER, "code a random game with great sound"),
            turn(ChatTurn.ASSISTANT, "here is the code " + "z".repeat(2500) + "oscillator.stop(ctx.currentTime"),
        )
        val s = Compaction.fallbackSummary(folded, "", 2000)
        assertTrue(s.startsWith("Automatic notes"))
        assertTrue(s.contains("The user first asked: code a random game with great sound"))
        assertTrue(s.endsWith("oscillator.stop(ctx.currentTime"))
        assertTrue(Compaction.fallbackSummary(folded, "EARLIER SUMMARY", 2000).contains("EARLIER SUMMARY"))
        assertTrue("never empty", Compaction.fallbackSummary(emptyList(), "", 2000).isNotEmpty())
    }
}
