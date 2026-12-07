package com.bigmoe.onedge.tools

import com.bigmoe.onedge.ui.chat.NativeUiParser
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Native UI: a small index in the system prompt, each variant's own prompt on request (ui_help). */
class NativeUiGuideTest {

    @Test
    fun theIndexNamesEveryVariantAndStaysSmall() {
        val index = NativeUiVariants.INDEX
        for (v in NativeUiVariants.ALL) assertTrue("${v.id} is in the index", Regex("\\b${v.id}\\b").containsMatchIn(index.substringAfter("Variants: ")))
        assertTrue("index is ${index.length} chars", index.length < 1150)
        assertTrue(index.contains("```bmoe-ui"))
        assertTrue(index.contains("call ui_help"))
        assertTrue("the index carries no field lists", !index.contains("\"metrics\""))
    }

    @Test
    fun everyVariantsExampleIsAValidCardOfThatType() {
        for (v in NativeUiVariants.ALL) {
            val spec = NativeUiParser.parse(v.example, requireType = true)
            assertNotNull("example of ${v.id} must parse", spec)
            assertEquals(v.id, JSONObject(v.example).getString("type"))
        }
        assertEquals("the parser knows exactly the variants the guide offers", NativeUiVariants.IDS, NativeUiVariants.ALL.map { it.id }.toSet())
    }

    @Test
    fun aVariantsPromptHasItsFieldsLimitsAndExample() {
        val p = NativeUiVariants.find("table")!!.prompt
        assertTrue(p.startsWith("bmoe-ui variant \"table\" - rows and columns of data."))
        assertTrue(p.contains("Fields: \"table\":{\"columns\""))
        assertTrue(p.contains("Limits: 6 columns, 20 rows"))
        assertTrue(p.contains("```bmoe-ui\n{\"type\":\"table\""))
    }

    @Test
    fun looseNamesFindTheRightVariant() {
        assertEquals("comparison", NativeUiVariants.find("Compare")!!.id)
        assertEquals("proscons", NativeUiVariants.find("pros_cons")!!.id)
        assertEquals("board", NativeUiVariants.find("kanban")!!.id)
        assertEquals("checklist", NativeUiVariants.find("todo")!!.id)
        assertEquals("steps", NativeUiVariants.find(" STEPS ")!!.id)
        assertNull(NativeUiVariants.find("hologram"))
    }

    @Test
    fun uiHelpReturnsThePromptsAskedFor() = runBlocking {
        val tool = UiHelpTool()
        val one = tool.execute(JSONObject("""{"variant":"quiz"}"""))
        assertTrue(one.contains("variant \"quiz\"") && one.contains("Write the block now"))
        val two = tool.execute(JSONObject("""{"variant":"steps, faq"}"""))
        assertTrue(two.contains("variant \"steps\"") && two.contains("variant \"faq\""))
        val mixed = tool.execute(JSONObject("""{"variant":"table, hologram"}"""))
        assertTrue(mixed.contains("variant \"table\"") && mixed.contains("No variant named hologram."))
    }

    @Test
    fun uiHelpAtMostThreeAtOnceAndErrorsListTheNames() = runBlocking {
        val tool = UiHelpTool()
        val many = tool.execute(JSONObject("""{"variant":"table,steps,faq,facts,board"}"""))
        assertEquals(3, Regex("variant \"").findAll(many).count())
        val none = tool.execute(JSONObject("""{"variant":"hologram"}"""))
        assertTrue(none.startsWith("Error: no variant named hologram. Variants: "))
        assertTrue(tool.execute(JSONObject("{}")).startsWith("Error: say which variant."))
    }

    @Test
    fun uiHelpIsHiddenAndNeverGated() = runBlocking {
        assertEquals(ToolCategory.ROUTING, UiHelpTool().category)
        assertTrue(UI_HELP_NAME in HIDDEN_TOOL_NAMES)
        val m = ToolManager().apply { registerTool(UiHelpTool()); routingState = LinkedHashSet() }
        assertTrue(m.executeToolCall(UI_HELP_NAME, """{"variant":"table"}""").contains("variant \"table\""))
        assertEquals("Reading the card guide: table", UiHelpTool().describe(JSONObject("""{"variant":"table"}""")))
    }
}
