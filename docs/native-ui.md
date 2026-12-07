# Native UI cards (0.7.2)

The model draws a card by writing one fenced ```bmoe-ui block of compact JSON (or a ```json block whose `type` names a variant). The app
renders it natively (Compose), never HTML.

## Small prompt, one prompt per variant
- **System prompt**: only an index, about 870 characters (about 220 tokens, against about 590 for the old all-in-one hint): the rule (one
  short sentence, then one block; plain text for normal chat, code and maths), the names of the 19 variants with two or three words where the
  name does not say it all, and "call `ui_help` with a variant's name before you write one you have not used in this chat".
  Source: `NativeUiVariants.INDEX`, `tools/NativeUiGuide.kt`.
- **Each variant has its own prompt** (`NativeUiVariant`: summary, exact fields, limits, one tiny valid example). The hidden `ui_help(variant)`
  tool returns the prompts of up to three variants. A chat that never draws a card pays for the index only; the first card of a kind costs one
  short extra round.
- Variants: dashboard, comparison, table, chart, steps, checklist, quiz, proscons, faq, facts, callouts, ratings, board, timeline, slides,
  cards, list, choices, rich. New in 0.7.2: table, steps, checklist, quiz (tap an option to see if it is right), proscons, faq (expands),
  facts, callouts (info / success / warning / danger), ratings (stars), board (kanban columns). `rich` mixes any of the fields.
- The parser's list of types is `NativeUiVariants.IDS`, so the prompt and the parser cannot drift apart; `NativeUiGuideTest` parses every
  variant's example as a card of its own type.

## Cards appear item by item while the model writes
- `NativeUiParser.truncateToComplete` cuts the half-written block back to its last complete element (after a closed `}` or `]`, or at a
  comma outside a string); `parseStreaming` parses that. Half-typed items and half-typed strings are never shown.
- `MessageBody` re-reads the streaming block every ~48 characters and draws it (dedicated `bmoe-ui` fence only; a plain ```json block is
  recognised once it is closed). Each item enters with `AppearIn` (fade and grow) keyed by its position, so items already there do not
  move or blink; ticked boxes, opened answers and picked quiz options are kept by position.

## Files
`tools/NativeUiGuide.kt`, `ui/chat/NativeUiComponents.kt` (parser, streaming helpers, spec), `ui/chat/NativeUiMore.kt` (the new views and
`AppearIn`), `ui/chat/MessageBody.kt`, `core/AgentController.kt`. Tests: `ui/NativeUiVariantsParseTest.kt`, `tools/NativeUiGuideTest.kt`,
`ui/NativeUiParserTest.kt` (unchanged, still the old variants).

## Not verified
Never compiled; no card was ever drawn. The JSON of every example was checked with a script, and the streaming cut was reasoned through, but
the Compose code (layout, animation) is blind. How well a small model picks a variant and writes the exact fields is untested.
