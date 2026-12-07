package com.bigmoe.onedge.tools

import org.json.JSONArray
import org.json.JSONObject

/** Name of the tool the model uses to turn other tools on and off (Smart tool routing). */
const val MANAGE_TOOLS_NAME = "manage_tools"

/** Name of the hidden tool that lets the model give the chat a title. */
const val SET_CHAT_TITLE_NAME = "set_chat_title"

/** Tools that belong to no switch group and are not listed in Settings: always allowed, never gated. */
val HIDDEN_TOOL_NAMES: Set<String> = setOf(MANAGE_TOOLS_NAME, SET_CHAT_TITLE_NAME, UI_HELP_NAME)

/**
 * Smart tool routing (Settings -> Tools, or the tools menu in the chat). With the switch on, every tool starts OFF and the
 * system prompt carries only a short summary of each group; the model calls this tool to turn what it needs ON (the result is
 * the tool's description, so the system prompt never changes and the cached prompt prefix stays valid) and OFF again when it
 * is done. It cannot turn on a tool the user switched off. See docs/tool-routing.md.
 */
class ManageToolsTool(private val manager: ToolManager) : Tool {
    override val name = MANAGE_TOOLS_NAME
    override val description = "Turn tools on or off. enable: get how a tool works and use it. disable: when you are done with it."
    override val parametersSchema: JSONObject = toolSchema(
        listOf(
            Triple("action", "string", "enable, disable or list"),
            Triple("tools", "string", "Tool names or group names (files, code, web, utilities, external), comma separated")
        ),
        listOf("action")
    )
    override val category = ToolCategory.ROUTING

    override fun describe(arguments: JSONObject): String {
        val verb = arguments.optString("action").trim().lowercase()
        val what = requested(arguments).take(60)
        return when {
            verb.startsWith("dis") || verb == "off" || verb == "unload" || verb == "turn_off" -> "Turning off: $what"
            verb == "list" || verb == "status" -> "Checking which tools are on"
            what.isBlank() -> "Turning on tools"
            else -> "Turning on: $what"
        }
    }

    override suspend fun execute(arguments: JSONObject): String =
        manager.manageTools(arguments.optString("action").ifBlank { "enable" }, requested(arguments))

    /** The model sometimes sends an array (`["read_file","edit_lines"]`) instead of a string: accept both. */
    private fun requested(arguments: JSONObject): String {
        val raw = arguments.opt("tools")
        return when (raw) {
            is JSONArray -> (0 until raw.length()).joinToString(",") { raw.optString(it) }
            null, JSONObject.NULL -> arguments.optString("names")
            else -> raw.toString()
        }
    }
}

/** The hidden set_chat_title tool: the model names the conversation. Needs no switch and is never listed in Settings. */
class SetChatTitleTool(private val manager: ToolManager) : Tool {
    override val name = SET_CHAT_TITLE_NAME
    override val description = "Give this chat a short title (at most 6 words) that says what it is about."
    override val parametersSchema: JSONObject = toolSchema(
        listOf(Triple("title", "string", "The new title, at most 6 words, no quotes")),
        listOf("title")
    )
    override val category = ToolCategory.ROUTING

    override fun describe(arguments: JSONObject): String = "Naming the chat: " + arguments.optString("title").trim().take(50)

    override suspend fun execute(arguments: JSONObject): String = manager.setChatTitle(arguments.optString("title"))
}
