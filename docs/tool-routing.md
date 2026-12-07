# Smart tool routing (rewritten for 0.7.2)

Switch: **Settings -> Tools -> Smart tool routing**, and the same row in the tools menu of the chat. Off by default.

## What it does
Without it, the system prompt carries the full description of every enabled tool, on every request. With it on, **every tool starts
OFF** and the system prompt holds only a **summary of each tool group** with its tool names:

```
You can call tools. Every tool is OFF until you turn it on, and you only see how a tool works once you have.
Tool groups:
- files: read, create, edit, search and manage files in the workspace [list_files, read_file, ...]
- code: run code and scripts [run_javascript]
- web: search the web and images, read web pages [web_search, ...]
- utilities: calculator, date and time, unit conversion, device info [calculate, ...]
To use a tool, first call manage_tools with action "enable" and the tool or group names ... Turn tools on only when you need them,
and when you are done with them call manage_tools with action "disable" so they stay out of the way.
Always available: set_chat_title(title): name this chat in at most 6 words ...
```

The model turns tools on and off itself with the hidden **`manage_tools`** tool: `action` = `enable` | `disable` | `list`, `tools` = tool
names and/or the group names `files`, `code`, `web`, `utilities`, `external` (commas, spaces or semicolons; a JSON array works too).
`enable` returns the same description text the full prompt would have had for those tools plus the usage hints that belong to them
(it arrives as a tool result, so it is **appended** to the conversation); enabling a tool that is already on repeats its description,
which doubles as a reminder after old messages were summarized away.

## It is enforced, not just advised
- `ToolManager.routingState` is the set of tools that are ON in this chat (kept per chat while the app runs). A call to a tool that
  is not in it is **refused without running**: `Error: tool 'x' is off. Turn it on first: call manage_tools ...`.
- The model can only turn on tools the **user switched on** (`routingAvailable`); `manage_tools` never widens what the user allowed.
  A tool the user disabled is reported as "Not available" and its description is never returned.
- Applies only when the switch is on, **at least two** tools are enabled and `manage_tools` is registered
  (`AgentController.useToolRouting`); otherwise the normal full prompt is used, unchanged, and nothing is gated.
- The system prompt is **identical in every request** (fixed group order, tools in registration order), so the cached prompt
  prefix stays valid whatever the model turns on or off. Cost: one extra short round the first time a tool is used in a chat.
- The rule that results of external tools are untrusted data stays in the system prompt; external tools are listed one by one with
  their first-sentence summary.
- A `manage_tools` result is not cut to the normal tool-result limit; it is capped at 16,000 characters.

## Hidden tools (no switch, not in Settings)
- **`set_chat_title(title)`**: the model names the chat (at most 6 words, cleaned, 60 characters). Available whenever any tool is
  in play, with routing on or off. It renames through `MessageSink.renameSession` -> `ChatRepository.updateSessionTitle`.
- **`ui_help(variant)`**: the exact fields of a Native UI card variant (docs/native-ui.md), available when Native UI cards are on.
- `manage_tools` itself, only in routing mode.
All are category `ROUTING`: never gated, never listed in the catalog.

## Files
`tools/ToolRouting.kt` (`ManageToolsTool`, `SetChatTitleTool`, `HIDDEN_TOOL_NAMES`), `tools/ToolManager.kt` (`getToolsRoutingPrompt`,
`manageTools`, `setChatTitle`, the gate in `executeToolCall`, `GROUP_SUMMARY`), `core/AgentController.kt` (per-chat state,
hidden tools), `di/AppContainer.kt`, `EngineSettings.toolRoutingEnabled` (`tool_routing`). Tests: `tools/ToolRoutingTest.kt`
(prompt, enable/disable/list, enforcement, title tool, and agent-loop runs with a scripted engine).

## Not verified
Never compiled and the tests never run (no Kotlin compiler or Gradle in the sandbox). How well a given model follows the
enable/use/disable protocol is untested; the loop guard that stops identical repeated calls applies to `manage_tools` like to any tool.
