# Qwen4 support

Status 2026-12-04: **implemented as a backport, never built with the NDK and never run on the device.** The first attempt (the plain
experimental build) failed to load a Qwen4 GGUF; the error text was not available, so the cause below comes from reading the sources.

## What was wrong
The official Qwen4-35B-A3B GGUFs declare the architecture `qwen4exp` (the same name as the Qwen3.8-Flash-Next preview), which the vendored
llama.cpp (upstream 9f57b445) has. They also declare a **new tokenizer pre-type, `qwen4`**. The vendored `llama-vocab.cpp` throws
`unknown pre-tokenizer type: 'qwen4'` for any value it does not know, so the load fails before a single tensor is read. That is the most likely
cause of "it didn't work"; it is not confirmed against your log.

## What was done (patches/0008, applied in this ZIP)
Compared the vendored tree with the upstream `llama.cpp-1.1.1` you sent (ggml 1.2.0, AUTHORS dated 2026-12-04) and took only what Qwen4 needs:

| Change | Where | Why |
|---|---|---|
| `qwen4` pre-type: Qwen3.5 regex, `ignore_merges`, no space cleaning | `src/llama-vocab.cpp` | stops the load error above; tiktoken-style tokenization |
| PLE conv kernel accepted as `[kernel, 1, channels]` or `[kernel, channels]` | `src/models/qwen4exp.cpp` | the final files store the 3-D form, the preview the 2-D one; same bytes, the graph keeps its 2-D view |
| 40 layers = type 35B.A3B; no division by zero experts | `src/models/qwen4exp.cpp` | naming and a guard |
| plain gated FFN for a layer with no experts | `src/models/qwen4exp.cpp` | a dense Qwen4 variant (not needed for the 35B-A3B MoE) |
| compact reasoning `<think>...</think>`, `<|im_start|>tool\n` role | `common/parsers/qwen3-coder.cpp` | reasoning is separated from the answer instead of leaking into it; tool results keep their markers |

Not taken on purpose: 1.1.1's recurrent-state replay, its per-tensor-scale API changes and its PEG-parser rewrite (a larger upstream move), and
anything that would replace the Unsloth-layout Inkling 2 loader of patch 0007: **a full swap to 1.1.1 would have broken the Inkling 2 Mini that
works on your tablet.** The vision tower is an unmodified Qwen3-VL ViT in upstream's converter, so the existing projector path applies; the MTP
sidecar is the 1-layer head the engine's detached-head path already expects (arch `qwen4exp`).

## What is checked and what is not
- Checked on a host: the three changed files compile (`g++ -fsyntax-only`), the patch applies cleanly to the original files (dry run).
- **Not checked:** that a real Qwen4 GGUF now loads, tokenizes, generates, or fits in the tablet's memory; the parser change at run time (it needs a
  template render); vision with the Qwen4 `mmproj`; the MTP sidecar; expert streaming with this model's tensor layout.

## Using it
1. Add `Qwen4-35B-A3B-Q4_K_M.gguf` (about 36 GB; roughly 22 GB resident per the model card) on the Models page. Optionally attach
   `mtp-Qwen4-35B-A3B-Q4_K_M.gguf` and choose Guess ahead -> Model's own head (MTP) with the separate draft. For vision add the `mmproj`.
2. If the load still fails, the red line under "Loaded" (or the engine log) names the failure. Send that text.

## Known gaps, next steps
- **Thinking effort levels.** The Qwen4 template honours `enable_thinking`, so the app's thinking on/off works, but its `reasoning_effort` levels
  (`off`, `low`, `high`, `xhigh`; any other value makes the template raise) are not reachable: the engine only sends an effort for templates that
  ignore `enable_thinking`. Adding it means a second probe in `thinking_control.cpp` and an effort list per template.
- Qwen4's sampling recommendations are on the model card; the app does not change sampling per model.
- A real rebase onto upstream 1.1.1 (more fixes, `rs_replay`) is a separate, larger job: it must re-apply patches 0001-0007 including the Inkling
  legacy-layout loader onto a tree that no longer has those tensors.
