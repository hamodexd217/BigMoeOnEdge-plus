package com.bigmoe.onedge.ui

import com.bigmoe.onedge.ui.chat.NativeUiParser
import com.bigmoe.onedge.ui.chat.starString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The variants added in 0.7.2 and the streaming read of a half-written card. */
class NativeUiVariantsParseTest {

    @Test
    fun tableKeepsColumnsAndPadsOrTrimsRowsToThem() {
        val spec = NativeUiParser.parse(
            """{"type":"table","title":"T","table":{"columns":["Planet","Moons"],"rows":[["Earth","1"],["Mars"],{"Planet":"Jupiter","Moons":"95"},[]]}}"""
        )!!
        val t = spec.table!!
        assertEquals(listOf("Planet", "Moons"), t.columns)
        assertEquals(listOf(listOf("Earth", "1"), listOf("Mars", ""), listOf("Jupiter", "95")), t.rows)
    }

    @Test
    fun tableAcceptsColumnsAndRowsOnTheRootToo() {
        val spec = NativeUiParser.parse("""{"type":"table","title":"T","columns":["A","B"],"rows":[["1","2"]]}""")!!
        assertEquals(listOf(listOf("1", "2")), spec.table!!.rows)
        assertNull("rows of arrays are not comparison rows", spec.comparison)
    }

    @Test
    fun stepsAndChecklistTakeObjectsOrPlainStrings() {
        val spec = NativeUiParser.parse(
            """{"type":"rich","title":"T","steps":[{"title":"Boil","detail":"95 C","done":true},"Steep"],"checklist":[{"text":"Passport","done":true},"Charger",{"text":""}]}"""
        )!!
        assertEquals(2, spec.steps.size)
        assertTrue(spec.steps[0].done && spec.steps[0].detail == "95 C")
        assertEquals("Steep", spec.steps[1].title)
        assertEquals(listOf("Passport", "Charger"), spec.checklist.map { it.text })
        assertTrue(spec.checklist[0].done && !spec.checklist[1].done)
    }

    @Test
    fun quizAnswerCanBeAnIndexALetterOrTheOptionText() {
        fun answer(a: String) = NativeUiParser.parse(
            """{"type":"quiz","title":"T","quiz":{"question":"Q?","options":["Lyon","Paris","Nice"],"answer":$a,"explanation":"E"}}"""
        )!!.quiz!!.answer
        assertEquals(1, answer("1"))
        assertEquals(1, answer("\"B\""))
        assertEquals(1, answer("\"paris\""))
        assertEquals(-1, answer("7"))
        assertEquals(-1, answer("\"nothing\""))
    }

    @Test
    fun aQuizNeedsAQuestionAndTwoOptions() {
        assertNull(NativeUiParser.parse("""{"type":"quiz","title":"T","quiz":{"question":"Q?","options":["only"]}}"""))
        assertNull(NativeUiParser.parse("""{"type":"quiz","title":"T","quiz":{"question":"","options":["a","b"]}}"""))
    }

    @Test
    fun prosConsFaqFactsCalloutsRatingsAndBoard() {
        val spec = NativeUiParser.parse(
            """{"type":"rich","title":"T",
               "proscons":{"pros":["Quiet","Cheap"],"cons":["Slow"]},
               "faq":[{"q":"How long?","a":"30 days."},{"q":"","a":"x"}],
               "facts":[{"label":"Height","value":"8,849 m"},{"label":"","value":"x"}],
               "callouts":[{"tone":"WARNING","title":"Back up","text":"This erases the disk."}],
               "ratings":[{"label":"Battery","score":9,"note":"All day"},{"label":"Screen","score":"x"}],
               "board":[{"title":"To do","items":["Login",{"text":"Search"}]},{"title":"","items":["x"]}]}"""
        )!!
        assertEquals(listOf("Quiet", "Cheap"), spec.proscons!!.pros)
        assertEquals(listOf("Slow"), spec.proscons!!.cons)
        assertEquals(1, spec.faq.size)
        assertEquals("How long?", spec.faq[0].question)
        assertEquals(1, spec.facts.size)
        assertEquals("warning", spec.callouts.single().tone)
        assertEquals("a score above 5 is clamped", 5.0, spec.ratings.single().score, 0.0)
        assertEquals(listOf("Login", "Search"), spec.board.single().items)
        assertEquals(1, spec.board.size)
    }

    @Test
    fun aPlainJsonBlockWithANewTypeIsRecognisedAsACard() {
        assertTrue(NativeUiParser.looksLikeSpec("""{"type":"steps","title":"T","steps":["a"]}"""))
        assertFalse(NativeUiParser.looksLikeSpec("""{"type":"unknown","title":"T","steps":["a"]}"""))
        assertFalse(NativeUiParser.looksLikeSpec("""{"name":"ordinary json","steps":["a"]}"""))
    }

    @Test
    fun starsRoundToWholeStars() {
        assertEquals("\u2605\u2605\u2605\u2605\u2606", starString(3.6))
        assertEquals("\u2606\u2606\u2606\u2606\u2606", starString(0.0))
        assertEquals("\u2605\u2605\u2605\u2605\u2605", starString(99.0))
    }

    // ---------------------------------------------------------------- streaming: whole items only

    @Test
    fun truncationCutsBackToTheLastCompleteElement() {
        assertEquals(
            """{"type":"steps","title":"T","steps":[{"title":"A"}""",
            NativeUiParser.truncateToComplete("""{"type":"steps","title":"T","steps":[{"title":"A"},{"title":"B"""")
        )
        assertEquals("""{"title":"Hi"""", NativeUiParser.truncateToComplete("""{"title":"Hi","steps":[{"ti"""))
        assertEquals("", NativeUiParser.truncateToComplete("""{"title":"Hi""""))
        assertEquals("", NativeUiParser.truncateToComplete(""))
    }

    @Test
    fun commasBracesAndQuotesInsideStringsAreNotBoundaries() {
        assertEquals("", NativeUiParser.truncateToComplete("""{"a":"x, y} z"""))
        assertEquals("", NativeUiParser.truncateToComplete("""{"a":"say \"hi, there} ok"""))
        val whole = """{"type":"steps","title":"T","steps":[{"title":"a, b} c"}"""
        assertEquals(whole, NativeUiParser.truncateToComplete(whole + ""","""))
    }

    @Test
    fun aCompleteBlockIsKeptWhole() {
        val json = """{"type":"steps","title":"T","steps":[{"title":"A"}]}"""
        assertEquals(json, NativeUiParser.truncateToComplete(json))
    }

    @Test
    fun theCardGrowsByWholeItemsAsTheTextArrives() {
        val full = """{"type":"steps","title":"Make tea","steps":[{"title":"Boil water","detail":"95 C"},{"title":"Steep","detail":"3 minutes"},{"title":"Pour"}]}"""
        var last = 0
        var sawPartial = false
        for (n in 1..full.length) {
            val spec = NativeUiParser.parseStreaming(full.substring(0, n))
            val count = spec?.steps?.size ?: 0
            assertTrue("never goes backwards at $n", count >= last)
            spec?.steps?.forEach { assertTrue("no half-written title: '${it.title}'", it.title in setOf("Boil water", "Steep", "Pour")) }
            if (count in 1..2) sawPartial = true
            last = count
        }
        assertEquals(3, last)
        assertTrue("it passed through partial states", sawPartial)
        assertEquals("the closed block parses the same", 3, NativeUiParser.parse(full)!!.steps.size)
    }

    @Test
    fun nothingIsDrawnBeforeTheFirstWholeItem() {
        assertNull(NativeUiParser.parseStreaming("""{"type":"steps","title":"Make tea","steps":[{"title":"Boi"""))
        assertNull(NativeUiParser.parseStreaming(""))
        assertNotNull(NativeUiParser.parseStreaming("""{"type":"steps","title":"Make tea","steps":[{"title":"Boil"},{"ti"""))
    }
}
