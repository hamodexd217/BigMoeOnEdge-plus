# Thinking levels (five levels, every model)

Low, Medium, High, Extra high, Max. The menu is next to the thinking (lightbulb) button in the chat; it appears for every model that
can switch thinking on and off, not only for templates that read an effort.

## Two kinds of model
1. **The template takes an effort** (Inkling: `ThinkControl::Effort`): the level is sent as `reasoning_effort`, as before
   (`reasoningEffort`, default High).
2. **Everything else** (Qwen3.x and most templates: `ThinkControl::Template`): the level is a **cap on the reasoning**, a new setting
   `thinkingLevel` (default **Max = no cap**, so nothing changes until you choose a lower level). Caps, in reasoning tokens by the app's
   conservative estimate (bytes / 3; real tokens run about a quarter further): Low 256, Medium 768, High 2,048, Extra high 6,144, Max none.
   A model that cannot switch thinking off (`none`) is not capped.

## How the cap works (`AgentController`, an app-level cap, not an engine one)
1. The first pass thinks as usual. When the reasoning text passes the cap, the app stops that generation (the engine rolls the turn back).
2. The answer is a **second generation with thinking off**, and its prompt ends with the last ~400 tokens of the cut reasoning and the order
   to answer now (`ReasoningEffort.cutNote`), so the work is not thrown away. The saved message keeps the reasoning and the answer; a
   notice says the limit was reached.
3. The engine then holds a prompt with the cut reasoning in it, so its saved state is dropped (`invalidateState`) and the next turn replays
   the stored messages. The user pressing Stop is never mistaken for a cap.

## Limits, said plainly
- The second pass re-reads the prompt: at the tablet's prefill speed (about 10 tokens/s) the added reasoning excerpt costs tens of seconds.
  Real in-place budget forcing (injecting the end-of-thinking tag into the running generation, as llama.cpp's reasoning-budget sampler does)
  needs engine changes and was not done; with Guess ahead on it would also need care.
- A level is a ceiling, not a target: the model may think less.
- Qwen4's own `reasoning_effort` values (`low`, `high`, `xhigh`) are still not sent (docs/QWEN4.md); its levels use the cap.

Tests: `ReasoningEffortTest` (names, defaults, budgets, cut note), `AgentThinkingLevelTest` (scripted reasoning: cut and second pass,
Max, short reasoning, thinking off, effort model, no-switch model, Stop). Never run.
