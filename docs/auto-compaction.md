# Automatic conversation compaction (0.7.0, reworked in 0.7.2)

> **0.7.2 changes** are in the last section ("What went wrong on the device"); the flow below is the 0.7.0 one.

## What it does
When the next engine round would pass a set share of the context (default 60%, choose 40–70% in Settings → Context),
the loaded model summarizes the oldest messages and the chat goes on from `summary + newest messages`. Without it the
engine's replay trimming (`ContextPlanner.prepare`) drops the oldest turns without a trace.

## Flow (`AgentController.runAgentLoop`)
1. `Compaction.resolve(request.history)`: the newest usable SUMMARY message decides what is sent. Messages up to the
   one it names are not sent; the summary text goes at the end of the system prompt.
2. Before every round (and once before the web-search query step) `compactIfNeeded()`:
   - size = chat's last measured context + estimate of the new prompt when known (`AgentRequest.contextUsedHint`, then
     the engine's `nPast` after each round), else a text-length estimate (`ContextPlanner.estimateTokens`, ~3 bytes/token,
     about a third high for English);
   - over the threshold, context >= 1,536 tokens, `Compaction.splitIndex` finds the cut: the newest turns that fit 25% of
     the context stay; the tail starts at a USER message so a message is never parted from its attached file text or tool
     result; only stored history is folded, never turns of the round that is running;
   - at least ~300 tokens must be folded, otherwise nothing is done.
3. `summarize()`: hidden generation (`think=false`, `max tokens = ctx/8` clamped 192..1024, each folded message clipped to
   4,000 characters). The previous summary is passed in so one summary always covers everything.
4. The result is saved as `MessageRole.SUMMARY` with content `bmoe-summary upto=<last covered message id>\n<text>`,
   `turns` and the system prompt are rebuilt, the engine replays once (its state key changed).

## Why it is stored this way
- No schema change: the role column is text; the covered message id is in the content. `Converters` already maps unknown
  roles to USER, so an older build would show the card text as a user bubble, nothing worse.
- The summary sits where it happened. Editing a user message removes everything after it (`ConversationEdit`), including
  summaries made later; if a summary names a message that no longer exists, `resolve` falls back to the older one, or to
  the whole chat.
- Exports show the summary text without the header (`ConversationExportFormatter`).

## Limits
- One summary pass per check; if the folded part alone does not fit the context, the engine's replay budget trims the
  oldest of it inside the summarizer call.
- Pictures from folded messages are not kept (a replay is text anyway).
- A model that spends all `max tokens` thinking gives no usable answer; compaction is then skipped for that turn.
- The HTTP API (`server/`) is stateless and untouched. "Choose" mode (scored options) still sends the full stored chat.
- Not compiled/run on a device yet; see CHANGELOG "How this was checked".

## What went wrong on the device (0.7.2 rework)
Seen in screenshots, Qwen3.6-35B-A3B with a **2,000-token context**: one long answer filled the context (1,992 / 2,000), and the
summary only started on the user's next message ("continue from where you stopped"); and the "summary" that was stored was the
summarizer's own instruction ("The user requested a faithful, compact summary ..."), so the chat lost its start.

1. **Cause of the empty summary.** The old messages were passed to the summarizer as chat *history*. `ContextPlanner.prepare` drops
   the oldest whole turns of a history that does not fit its budget; with a small context it dropped the user's request and the long
   answer, and the model saw only the instruction. **Now the old messages go into the prompt** (`Compaction.buildTranscript`):
   `<conversation> User: ... Assistant: ... </conversation>` followed by the request, cut to a computed budget
   (`transcriptBudget`) by filling from the shortest message up, so a huge code listing cannot squeeze out the user's request and
   every message keeps its beginning and end. The history is empty, so nothing downstream can drop it.
2. **A bad summary is no longer stored.** `Compaction.acceptSummary` rejects a summary that plays the instruction back
   (two of its tell-tale phrases) or, once the folded text has enough distinct words, shares none of them. Then, and when the model
   failed, `Compaction.fallbackSummary` writes plain automatic notes: what the user first asked, the later requests, and the
   verbatim end of the last assistant message. Only a user Stop does nothing.
3. **"Continue" keeps working.** When every older turn is folded, the exact end of the last assistant message
   (`withLastReplyTail`, about 7 % of the context, 300 to 1,200 characters) is appended to the summary.
4. **When it runs.** Besides before a round, **right after a turn that left the context past the threshold** (`compactIfNeeded(afterTurn = true)`):
   a long answer that filled a small context is folded while the person reads, and the in-turn messages (prompt, answer, tool
   results) may be folded too (the summary names the id of the last one it covers).
5. Thinking stays off for the summary and its length is capped as before.

Tests: `CompactionTest` (transcript, budget, echo and faithfulness checks, fallback, tail), `AgentCompactionTest` (the summarizer
gets the conversation in its prompt and an empty history; post-turn compaction; own notes after a failure or an echoed instruction;
nothing when the context has room or the setting is off). **Never run** (no Kotlin toolchain here); the budget arithmetic was
checked with a Python port: for n_ctx 2,000 the summarizer prompt is about 1,400 tokens plus 250 for the answer.
