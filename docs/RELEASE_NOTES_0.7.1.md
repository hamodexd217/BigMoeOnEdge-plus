## BigMoeOnEdge+ 0.7.1 — Inkling 2 Mini, reasoning effort

`versionCode` 21. Built on the 0.7.0 engine (upstream BigMoeOnEdge 0.39.0 streaming and I/O stack).

**New**
- Thinking Machines **Inkling 2 Mini** runs: the looped layers, relative-position attention, vision tower, chat parser and
  chat template were ported into the vendored llama.cpp. Both Unsloth's root-folder GGUF and the `Mainline_Support`
  files load. Details and limits: `docs/INKLING_2_MINI.md`.
- **Reasoning effort** (chat bar, sliders icon, only for models that offer it): Low, Medium, High (the default), Extra high, Max.
- `.gguf_file` files (Unsloth `Mainline_Support`) are imported as `.gguf`.
- `tools/gguf_header_dump.py` prints a GGUF's metadata and tensor list without reading the weights.

**Known limits**
- No MTP for Inkling 2 Mini (its drafter is DSpark, not wired yet); MTP is switched off for it.
- Vision, tool calling and the effort levels have not been exercised on a device.
- Thinking "off" asks for the lowest effort; the model may still think a little.
- The API server does not take an effort per request.
