# Next steps (hand-off)

State of this snapshot: the 0.7.1 app (Inkling 2 Mini, five-level reasoning effort) on an **experimental llama.cpp upgrade**
(upstream `9f57b445`). The plain 0.7.1 build, which has the hand-ported engine, is the known-good fallback. Nothing in this
snapshot has been built with the NDK or run. Read docs/INKLING_2_MINI.md first (1d and 1e especially).

## 1. Verify the upgrade (before anything else)
_Added in this pass: the hook registry entry and the parser-prompt tokenization (CHANGELOG, Fixed). Overlap is now really on by default: if the first device run misbehaves, switch it off first._
- Build the APK (GitHub Actions); expect possible link errors. Things most likely to need fixing: symbols the app's CMake or
  `core/` still expects, the `ggml-cpu` expert-ready hook (patches/0002 and 0007), the `common_batch` mirror in
  `session.cpp` (`to_common_batch`), `gen_in` token feeding for the chat parser.
- Regression check on the other families (Qwen, LFM2/3, Flint) and on MTP: the engine's speculation code moved to a newer API.
- Inkling 2 Mini: both GGUF layouts (Mainline_Support and Unsloth root) must still load; vision, tools, effort levels untested.

## 2. DSpark (WIRED in this snapshot, never run; see docs/dspark.md)
_Status: implemented as described below plus a per-request speed guard; nothing was run. Next: build, load the drafter, read the `bmoe: DSpark check` lines in the log, tune `SpecConfig::dspark_*`._
- The drafter `Mainline_Supportdspark-Inkling-2-Mini-Q8_0.gguf` is arch `dflash`, `has_markov_context = true`,
  `target_layers [5, 23, 41, 48]`, block size 8 (header facts in docs/INKLING_2_MINI.md 1d).
- Upstream creates the drafter like this (`common/speculative.cpp`, `common_speculative_init_result`): load the draft model,
  create its context with `ctx_other = target context`, then `common_params_speculative` with type
  `COMMON_SPECULATIVE_TYPE_DRAFT_DSPARK`, `draft.ctx_tgt / ctx_dft`. The engine already does the same for a separate MTP head
  (`Session::open`, around the `common_params_speculative sp` block); reuse that shape.
- To add: `DraftSource::dspark` in `core/include/bmoe/config.h` + JNI parse, `SpecSource.DSPARK` in Kotlin (about 15 places
  special-case `SpecSource.MTP`: grep it), the draft-file picker, settings text, tests. Keep it OFF by default and OFF when slower.
- Caveat to measure first: verifying 8 tokens reads the union of their experts, so on a flash-bound streamed model it may not
  beat plain decoding.

## 3. Smart tool routing (IMPLEMENTED in this snapshot, never compiled; see docs/tool-routing.md)
Goal: in the existing Tool access menu / Tools settings, a switch "Smart tool routing" so the system prompt lists only tool
NAMES by group and the model loads what it needs; the model can enable tools itself.
- `tools/ToolRouting.kt`: `LOAD_TOOLS_NAME = "load_tools"` and `LoadToolsTool(manager)` (argument `tools`: comma-separated tool
  names or group names files/code/web/utilities/external).
- `ToolManager`: split `getToolsDescriptionPrompt` into `appendToolDescription` + `appendRules` (output unchanged), add
  `@Volatile var routingAvailable`, `getToolsRoutingPrompt(names)` (groups with names only + the call-format rules) and
  `loadTools(request)` (returns the full descriptions of the loaded tools, or an error listing the available names).
- Keep the system prompt STABLE and deliver the loaded descriptions as the tool result (append-only), so the KV prefix is
  reused and prefill stays cheap. Any enabled tool may still be called without loading it.
- `AgentController`: when the switch is on and at least two tools are enabled, add `load_tools` to the enabled names and use the
  routing prompt. `AppContainer`: register `LoadToolsTool(this)`.
- Setting `toolRoutingEnabled` (EngineSettings + datastore + ChatViewModel + ChatInputBar row + ChatScreen + SettingsScreen
  SwitchRow), strings through `tr(...)` in all 15 `assets/i18n` tables, unit tests (catalog has names not descriptions, group
  names, unknown names, cannot load tools that are not enabled).

## 4. Check for updates (IMPLEMENTED in this snapshot, never compiled; credit to "BigMoeOnEdge snap" is in the UI hint, docs and changelog; see docs/update-check.md)
- Settings row "Check for updates": GET `https://api.github.com/repos/hamodexd217/BigMoeOnEdge-plus/releases/latest` off the
  main thread, read `tag_name`, `html_url`, the `.apk` asset's `browser_download_url`; compare with the installed
  `versionName` (numeric semver compare, ignore a leading `v`); show "up to date" or "update available" with a Download
  button that opens the asset or release page. Handle no network, rate limit and no release without crashing. No background polling.
- Credit, required by the project owner: say in the UI hint, the docs and the changelog that this feature was taken from the
  owner's fork, "BigMoeOnEdge snap" (a fork of the owner's BigMoeOnEdge project).
- Unit-test the version comparison and the JSON parsing.

## Rules that applied so far
Do not claim builds or runs that did not happen; document what is unverified; every new UI string via `tr("...")` with
translations in all 15 language tables (the localization test requires each translated source text to exist in the code);
tests follow the existing conventions; update CHANGELOG.md, docs/STATUS.md and the docs.
