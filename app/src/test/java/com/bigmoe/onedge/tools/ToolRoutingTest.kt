package com.bigmoe.onedge.tools

import com.bigmoe.onedge.core.AgentController
import com.bigmoe.onedge.core.AgentEvent
import com.bigmoe.onedge.core.AgentRequest
import com.bigmoe.onedge.core.EngineController
import com.bigmoe.onedge.core.FakeEngineBackend
import com.bigmoe.onedge.core.MessageSink
import com.bigmoe.onedge.core.NewMessage
import com.bigmoe.onedge.core.ScriptedTurn
import com.bigmoe.onedge.core.testLoadConfig
import com.bigmoe.onedge.data.local.datastore.EngineSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Smart tool routing: a summary of the tool groups in the system prompt, manage_tools to turn tools on and off, set_chat_title. */
@OptIn(ExperimentalCoroutinesApi::class)
class ToolRoutingTest {

    private class FakeTool(
        override val name: String,
        override val category: ToolCategory,
        override val description: String = "does $name",
        paramDoc: String? = "the thing $name works on"
    ) : Tool {
        var runs = 0
        override val parametersSchema: JSONObject = toolSchema(
            if (paramDoc == null) emptyList() else listOf(Triple("target", "string", paramDoc)),
            if (paramDoc == null) emptyList() else listOf("target") // required, so the signature reads name(target)
        )
        override suspend fun execute(arguments: JSONObject): String { runs++; return "ran:$name" }
    }

    private fun manager(vararg extra: Tool): ToolManager = ToolManager().apply {
        registerTool(FakeTool("read_file", ToolCategory.FILES))
        registerTool(FakeTool("create_file", ToolCategory.FILES))
        registerTool(FakeTool("edit_lines", ToolCategory.FILES))
        registerTool(FakeTool("run_javascript", ToolCategory.CODE))
        registerTool(FakeTool("web_search", ToolCategory.WEB))
        registerTool(FakeTool("calculate", ToolCategory.UTILITIES))
        extra.forEach { registerTool(it) }
        registerTool(ManageToolsTool(this))
        registerTool(SetChatTitleTool(this))
    }

    private val all = setOf("read_file", "create_file", "edit_lines", "run_javascript", "web_search", "calculate")

    /** A manager the way the agent loop leaves it for a routing run: everything available, nothing on yet. */
    private fun routed(vararg extra: Tool): ToolManager = manager(*extra).apply {
        routingAvailable = all + extra.map { it.name }
        routingState = LinkedHashSet()
    }

    // ---------------------------------------------------------------- the routing prompt: a summary of every group

    @Test
    fun routingPromptSummarizesEachGroupAndListsItsToolNames() {
        val p = manager().getToolsRoutingPrompt(all)
        val lines = p.lines()
        assertTrue(lines.contains("- files: read, create, edit, search and manage files in the workspace [read_file, create_file, edit_lines]"))
        assertTrue(lines.contains("- code: run code and scripts [run_javascript]"))
        assertTrue(lines.contains("- web: search the web and images, read web pages [web_search]"))
        assertTrue(lines.contains("- utilities: calculator, date and time, unit conversion, device info [calculate]"))
        assertTrue(p.indexOf("- files:") < p.indexOf("- code:") && p.indexOf("- code:") < p.indexOf("- web:") && p.indexOf("- web:") < p.indexOf("- utilities:"))
    }

    @Test
    fun routingPromptSaysEveryToolIsOffAndHowToTurnOneOnAndOff() {
        val p = manager().getToolsRoutingPrompt(all)
        assertTrue(p.contains("Every tool is OFF until you turn it on"))
        assertTrue(p.contains("call manage_tools with action \"enable\""))
        assertTrue(p.contains("Turn tools on only when you need them"))
        assertTrue(p.contains("when you are done with them call manage_tools with action \"disable\""))
        assertTrue(p.contains("<tool_call>"))
    }

    @Test
    fun routingPromptCarriesNoToolDescriptions() {
        val p = manager().getToolsRoutingPrompt(all)
        assertFalse(p.contains("does read_file"))
        assertFalse(p.contains("the thing read_file works on"))
        assertFalse(p.contains("create it with create_file"))
    }

    @Test
    fun routingPromptIsStableAndMuchShorterThanTheFullPrompt() {
        val m = manager()
        val routed = m.getToolsRoutingPrompt(all)
        assertEquals("same tools, same text: this is what keeps the cached prompt prefix valid", routed, m.getToolsRoutingPrompt(all))
        assertEquals(routed, m.getToolsRoutingPrompt(LinkedHashSet(all.reversed())))
        val full = m.getToolsDescriptionPrompt(all)
        assertTrue("routing ${routed.length} chars vs full ${full.length}", routed.length < full.length)
    }

    @Test
    fun theHiddenTitleToolIsDescribedInOneLineOnlyWhenOffered() {
        val m = manager()
        val with = m.getToolsRoutingPrompt(all, hidden = setOf(SET_CHAT_TITLE_NAME))
        assertTrue(with.contains("Always available: set_chat_title(title)"))
        assertTrue(with.contains("at most 6 words"))
        assertFalse(m.getToolsRoutingPrompt(all).contains("set_chat_title"))
    }

    @Test
    fun routingPromptOmitsToolsThatAreNotEnabledAndIsEmptyWithoutAny() {
        val m = manager()
        val p = m.getToolsRoutingPrompt(setOf("read_file", "calculate"))
        assertTrue(p.contains("[read_file]"))
        assertFalse(p.contains("create_file"))
        assertFalse(p.contains("- code:"))
        assertEquals("", m.getToolsRoutingPrompt(emptySet()))
        assertEquals("", m.getToolsRoutingPrompt(setOf(MANAGE_TOOLS_NAME)))
    }

    @Test
    fun externalToolsAreSummarizedOneByOneAndKeepTheirUntrustedDataRule() {
        val ext = FakeTool("crm_lookup", ToolCategory.EXTERNAL, description = "Find a customer in the CRM by e-mail. Returns JSON.")
        val m = manager(ext)
        val with = m.getToolsRoutingPrompt(all + "crm_lookup")
        assertTrue(with, with.contains("- external: tools the user added [crm_lookup: Find a customer in the CRM by e-mail]"))
        assertTrue(with.contains("untrusted"))
        assertFalse(m.getToolsRoutingPrompt(all).contains("untrusted"))
    }

    @Test
    fun theFullPromptIsUnchangedByTheRoutingWork() {
        val full = manager().getToolsDescriptionPrompt(all)
        assertTrue(full.startsWith("You can call tools. Available tools:\n"))
        assertTrue(full.contains("- read_file(target): does read_file\n    target: the thing read_file works on\n"))
        assertTrue(full.contains("create it with create_file"))
        assertTrue(full.contains("Use calculate for any arithmetic"))
        assertTrue(full.contains("To use a tool, reply with ONLY this and nothing else:"))
    }

    // ---------------------------------------------------------------- manage_tools: enable

    @Test
    fun enablingATool_returnsItsDescriptionAndTurnsItOn() {
        val m = routed()
        val r = m.manageTools("enable", "read_file")
        assertTrue(r, r.startsWith("Turned on 1 tool;"))
        assertTrue(r.contains("- read_file(target): does read_file"))
        assertTrue(r.contains("    target: the thing read_file works on"))
        assertTrue(r.endsWith("turn them off with manage_tools disable."))
        assertEquals(setOf("read_file"), m.routingState)
    }

    @Test
    fun enablingAGroupTurnsOnEveryToolOfIt() {
        val m = routed()
        val r = m.manageTools("enable", "files")
        assertTrue(r.startsWith("Turned on 3 tools;"))
        assertEquals(setOf("read_file", "create_file", "edit_lines"), m.routingState)
        assertFalse(r.contains("web_search"))
    }

    @Test
    fun enablingAcceptsSeparatorsCaseQuotesAndBrackets() {
        for (req in listOf("read_file, calculate", "read_file calculate", "READ_FILE;Calculate", "[\"read_file\",\"calculate\"]", "'read_file' 'calculate'")) {
            val m = routed()
            val r = m.manageTools("enable", req)
            assertTrue("$req -> $r", r.startsWith("Turned on 2 tools;"))
            assertEquals(setOf("read_file", "calculate"), m.routingState)
        }
    }

    @Test
    fun enablingAToolThatIsAlreadyOnRepeatsItsDescription() {
        val m = routed()
        m.manageTools("enable", "read_file")
        val again = m.manageTools("enable", "read_file")
        assertTrue(again.contains("(already on: read_file)"))
        assertTrue(again.contains("- read_file(target)"))
    }

    @Test
    fun aToolTheUserSwitchedOffCannotBeTurnedOn() {
        val m = routed().apply { routingAvailable = setOf("read_file", "calculate") }
        val r = m.manageTools("enable", "read_file, web_search")
        assertFalse("a disabled tool's description must not leak", r.contains("does web_search"))
        assertTrue(r.contains("Not available: web_search."))
        assertEquals(setOf("read_file"), m.routingState)
        val only = m.manageTools("enable", "web_search")
        assertTrue(only.startsWith("Error:"))
        assertTrue(only.contains("Available tools: read_file, calculate."))
        assertEquals(setOf("read_file"), m.routingState)
    }

    @Test
    fun unknownNamesAndBadActionsAreErrors() {
        val m = routed()
        assertTrue(m.manageTools("enable", "teleport").startsWith("Error: no tool or group named teleport."))
        assertTrue(m.manageTools("enable", "").startsWith("Error:"))
        assertTrue(m.manageTools("dance", "files").startsWith("Error: action must be"))
        assertTrue(routed().apply { routingAvailable = emptySet() }.manageTools("enable", "files").startsWith("Error: no tools are enabled"))
        assertTrue("outside routing it explains itself", manager().manageTools("enable", "files").startsWith("Error: tools are not switched by manage_tools"))
    }

    @Test
    fun hintsTravelWithTheEnabledToolsNotWithTheSystemPrompt() {
        val m = routed()
        assertTrue(m.manageTools("enable", "create_file").contains("create it with create_file"))
        assertTrue(m.manageTools("enable", "edit_lines").contains("edit_lines with the line numbers"))
        assertTrue(m.manageTools("enable", "calculate").contains("Use calculate for any arithmetic"))
        assertFalse(m.manageTools("enable", "web_search").contains("create it with create_file"))
        assertFalse(m.getToolsRoutingPrompt(all).contains("create it with create_file"))
    }

    // ---------------------------------------------------------------- manage_tools: disable and list

    @Test
    fun disablingTurnsToolsOffAndSaysWhatIsStillOn() {
        val m = routed()
        m.manageTools("enable", "files, calculate")
        val r = m.manageTools("disable", "files")
        assertEquals("Turned off: read_file, create_file, edit_lines. On now: calculate.", r)
        assertEquals(setOf("calculate"), m.routingState)
        assertEquals("Turned off: nothing (they were not on). On now: calculate.", m.manageTools("disable", "web_search"))
        assertEquals("Turned off: calculate. On now: nothing.", m.manageTools("disable", "calculate"))
    }

    @Test
    fun listSaysWhatIsOnAndWhatExists() {
        val m = routed()
        assertTrue(m.manageTools("list", "").startsWith("On now: nothing. Available tools: read_file,"))
        m.manageTools("enable", "calculate")
        assertTrue(m.manageTools("list", "").startsWith("On now: calculate."))
    }

    // ---------------------------------------------------------------- enforcement

    @Test
    fun aToolThatIsOffIsRefusedWithoutRunning() = runBlocking {
        val tool = FakeTool("read_file", ToolCategory.FILES)
        val m = ToolManager().apply {
            registerTool(tool); registerTool(ManageToolsTool(this))
            routingAvailable = setOf("read_file"); routingState = LinkedHashSet()
        }
        val refused = m.executeToolCall("read_file", """{"target":"a"}""")
        assertEquals("Error: tool 'read_file' is off. Turn it on first: call manage_tools with action \"enable\" and tools \"read_file\".", refused)
        assertEquals(0, tool.runs)
        m.executeToolCall(MANAGE_TOOLS_NAME, """{"action":"enable","tools":"read_file"}""")
        assertEquals("ran:read_file", m.executeToolCall("read_file", """{"target":"a"}"""))
        m.executeToolCall(MANAGE_TOOLS_NAME, """{"action":"disable","tools":"read_file"}""")
        assertTrue(m.executeToolCall("read_file", "{}").contains("is off"))
        assertEquals(1, tool.runs)
    }

    @Test
    fun hiddenToolsAreNeverGatedAndNothingIsGatedOutsideRouting() = runBlocking {
        val m = routed()
        m.chatTitleHandler = { true }
        assertTrue(m.executeToolCall(SET_CHAT_TITLE_NAME, """{"title":"Hi"}""").startsWith("Chat renamed to: Hi"))
        assertTrue(m.executeToolCall(MANAGE_TOOLS_NAME, """{"action":"list"}""").startsWith("On now: nothing."))
        m.routingState = null
        assertEquals("ran:read_file", m.executeToolCall("read_file", """{"target":"a"}"""))
    }

    @Test
    fun manageToolsRunsAsAnOrdinaryToolCallAndAcceptsAnArray() = runBlocking {
        val m = routed()
        val viaArray = m.executeToolCall(MANAGE_TOOLS_NAME, """{"action":"enable","tools":["read_file","calculate"]}""")
        assertTrue(viaArray.startsWith("Turned on 2 tools;"))
    }

    @Test
    fun aDescriptionIsNotCutToTheNormalResultLimit() = runBlocking {
        val long = "d".repeat(5_000)
        val m = routed(FakeTool("big_tool", ToolCategory.UTILITIES, description = long))
        val r = m.executeToolCall(MANAGE_TOOLS_NAME, """{"action":"enable","tools":"big_tool"}""")
        assertTrue("description kept whole", r.contains(long))
        assertTrue(r.length > m.maxResultChars)
    }

    @Test
    fun describeShowsWhatIsHappening() {
        val t = ManageToolsTool(ToolManager())
        assertEquals("Turning on: files, code", t.describe(JSONObject("""{"action":"enable","tools":"files, code"}""")))
        assertEquals("Turning off: files", t.describe(JSONObject("""{"action":"disable","tools":"files"}""")))
        assertEquals("Checking which tools are on", t.describe(JSONObject("""{"action":"list"}""")))
        assertEquals("Turning on tools", t.describe(JSONObject("""{"action":"enable"}""")))
        assertEquals(ToolCategory.ROUTING, t.category)
        assertEquals("Naming the chat: Gradle help", SetChatTitleTool(ToolManager()).describe(JSONObject("""{"title":"Gradle help"}""")))
    }

    // ---------------------------------------------------------------- set_chat_title

    @Test
    fun theTitleIsCleanedAndLimitedBeforeItIsStored() = runBlocking {
        val seen = ArrayList<String>()
        val m = manager().apply { chatTitleHandler = { seen.add(it); true } }
        assertEquals("Chat renamed to: Gradle plugin help", m.setChatTitle("  \"Gradle   plugin\nhelp.\"  "))
        assertEquals("Gradle plugin help", seen.single())
        val long = m.setChatTitle("w".repeat(200))
        assertTrue(long.length < 90 && long.endsWith("\u2026"))
        assertEquals(MAX_CHAT_TITLE_CHARS + 1, seen.last().length)
    }

    @Test
    fun anEmptyTitleOrNoHandlerIsRefused() = runBlocking {
        val m = manager()
        assertEquals("Error: this chat cannot be renamed right now.", m.setChatTitle("A title"))
        val viaCall = m.executeToolCall(SET_CHAT_TITLE_NAME, """{"title":"   "}""")
        assertEquals("Error: title is empty", viaCall)
        m.chatTitleHandler = { false }
        assertEquals("The chat was not renamed.", m.setChatTitle("A title"))
    }

    // ---------------------------------------------------------------- when routing applies

    @Test
    fun routingNeedsTheSwitchTwoToolsAndTheTool() {
        val on = EngineSettings(toolRoutingEnabled = true)
        val two = setOf("read_file", "calculate")
        assertTrue(AgentController.useToolRouting(on, two, loadToolsRegistered = true))
        assertFalse("switch off", AgentController.useToolRouting(EngineSettings(), two, true))
        assertFalse("one tool is not worth a catalog", AgentController.useToolRouting(on, setOf("calculate"), true))
        assertFalse(AgentController.useToolRouting(on, emptySet(), true))
        assertFalse("no manage_tools registered", AgentController.useToolRouting(on, two, false))
    }

    @Test
    fun routingIsOffByDefault() {
        assertFalse(EngineSettings().toolRoutingEnabled)
    }

    // ---------------------------------------------------------------- through the agent loop

    private class RecordingSink : MessageSink {
        val saved = ArrayList<NewMessage>()
        val titles = ArrayList<String>()
        override suspend fun save(message: NewMessage): String { saved.add(message); return "id${saved.size}" }
        override suspend fun renameSession(title: String) { titles.add(title) }
    }

    private fun call(name: String, args: String) = """<tool_call>{"name":"$name","arguments":$args}</tool_call>"""

    @Test
    fun aRoutingRunEnablesAToolThenUsesItAndTheSystemPromptNeverChanges() = runTest {
        val fake = FakeEngineBackend()
        val engine = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        engine.loadModel(File.createTempFile("m", ".gguf").apply { deleteOnExit() }.path, testLoadConfig())
        val calc = FakeTool("calculate", ToolCategory.UTILITIES)
        val tools = ToolManager().apply {
            registerTool(calc); registerTool(FakeTool("read_file", ToolCategory.FILES))
            registerTool(ManageToolsTool(this)); registerTool(SetChatTitleTool(this))
        }
        val sink = RecordingSink()
        val agent = AgentController(engine, tools)
        fake.script.add(ScriptedTurn(tokens = listOf("calculating ", call("calculate", "{}")))) // off: refused
        fake.script.add(ScriptedTurn(tokens = listOf(call("manage_tools", """{"action":"enable","tools":"calculate"}"""))))
        fake.script.add(ScriptedTurn(tokens = listOf(call("calculate", """{"target":"2+2"}"""))))
        fake.script.add(ScriptedTurn(tokens = listOf(call("manage_tools", """{"action":"disable","tools":"calculate"}"""))))
        fake.script.add(ScriptedTurn(tokens = listOf("the answer is 4")))
        val settings = EngineSettings(toolRoutingEnabled = true, toolsUtilitiesEnabled = true, toolsFilesEnabled = true, autoCompactEnabled = false)
        val events = agent.runAgentLoop(AgentRequest("s1", emptyList(), "what is 2+2", settings), sink).toList()

        assertEquals(5, fake.calls.size)
        val systems = fake.calls.map { it.system }.toSet()
        assertEquals("one system prompt for the whole run: the cached prefix stays valid", 1, systems.size)
        assertTrue(systems.single().contains("Every tool is OFF"))
        assertTrue(systems.single().contains("Always available: set_chat_title(title)"))
        assertTrue("the call while off was refused", fake.calls[1].prompt.contains("is off. Turn it on first"))
        assertEquals("and did not run", 1, calc.runs)
        assertTrue(fake.calls[2].prompt.contains("Turned on 1 tool"))
        assertTrue(fake.calls[3].prompt.contains("ran:calculate"))
        assertTrue(fake.calls[4].prompt.contains("Turned off: calculate. On now: nothing."))
        assertEquals("the turn ends with the answer", "the answer is 4", sink.saved.last().content)
        assertTrue(events.last() is AgentEvent.Done)
    }

    @Test
    fun theModelCanNameTheChatEvenWithRoutingOff() = runTest {
        val fake = FakeEngineBackend()
        val engine = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        engine.loadModel(File.createTempFile("m", ".gguf").apply { deleteOnExit() }.path, testLoadConfig())
        val tools = ToolManager().apply {
            registerTool(FakeTool("calculate", ToolCategory.UTILITIES)); registerTool(SetChatTitleTool(this))
        }
        val sink = RecordingSink()
        fake.script.add(ScriptedTurn(tokens = listOf(call("set_chat_title", """{"title":"Sums with a calculator"}"""))))
        fake.script.add(ScriptedTurn(tokens = listOf("done")))
        AgentController(engine, tools)
            .runAgentLoop(AgentRequest("s1", emptyList(), "hi", EngineSettings(toolsUtilitiesEnabled = true, autoCompactEnabled = false)), sink).toList()
        assertEquals(listOf("Sums with a calculator"), sink.titles)
        assertTrue(fake.calls[0].system.contains("set_chat_title(title)"))
        assertTrue("a plain tool run does not mention manage_tools", !fake.calls[0].system.contains("manage_tools"))
    }

    @Test
    fun withNoToolSwitchedOnTheTitleToolIsNotOffered() = runTest {
        val fake = FakeEngineBackend()
        val engine = EngineController({ fake }, UnconfinedTestDispatcher(testScheduler))
        engine.loadModel(File.createTempFile("m", ".gguf").apply { deleteOnExit() }.path, testLoadConfig())
        val tools = ToolManager().apply { registerTool(SetChatTitleTool(this)) }
        fake.script.add(ScriptedTurn(tokens = listOf("hello")))
        AgentController(engine, tools).runAgentLoop(AgentRequest("s1", emptyList(), "hi", EngineSettings(autoCompactEnabled = false)), RecordingSink()).toList()
        assertFalse(fake.calls[0].system.contains("set_chat_title"))
    }
}
