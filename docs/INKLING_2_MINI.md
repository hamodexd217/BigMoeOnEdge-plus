# Inkling 2 Mini: what this build contains and what is still unproven

Date: 2026-11-27. App version 0.7.1 (`versionCode` 21).

## Verdict

| Question | Answer |
|---|---|
| Does the source contain native Inkling 2 Mini support? | **Yes, compile-checked only.** Nine upstream llama.cpp changes were ported into the vendored tree. |
| Built with the NDK, loaded, or run? | **Reported working on a device** (text generation, Unsloth root file and Mainline_Support file) after two crash fixes, by the app's owner; the author could not build or run it. Vision, tool calls, the effort levels and long contexts have not been exercised. |
| Is MTP usable with Mini? | **No.** Mini ships a DSpark block drafter, not an MTP head. `SpecSource.MTP` is forced off for Inkling. |
| Is the original Inkling MTP sidecar usable with Mini? | **No.** It is arch `inkling` for the original Inkling. |
| Which GGUF? | Unsloth's `Mainline_Support/` files (rename `.gguf_file` to `.gguf`, or let Import do it) or ggml-org's: the layout the engine was written for. Unsloth's root files (arch `inkling2`) go through a compatibility loader that has **never seen a real file** (see section 1b). |

## Sources

- Model card, `config.json`, `chat_template.jinja` and file list of `thinkingmachines/Inkling-2-Mini` (commit `7a67ae23`).
- `unsloth/Inkling-2-Mini-GGUF` (root, `Mainline_Support/README.md`, `dspark/README.md`) and `meshllm/Inkling-MTP-BF16-GGUF-beta`.
- The nine upstream diffs supplied with the request: llama.cpp #32217, #32429, #32657, #32694, #32704, #32294, #32381, #32366, #32799.
- The vendored source in this ZIP.

## 1. What was missing and what was done

Before this change the tree had no Inkling code, and its Jinja engine could not render Inkling's template (checked: the original engine fails with "tojson sort_keys=true not implemented").

The supplied diffs target a newer llama.cpp than the vendored one. The vendored attention-mask code (`self_kq_mask`), KV-row plumbing, `common_chat_prompt` and mtmd layout (`clip.cpp`, not `mtmd-model.cpp`) are older, so the patches did not apply mechanically. They were applied to a scratch copy, every rejected or misplaced hunk was redone by hand against the vendored API, and each result was syntax-checked. The complete change is `patches/0007-inkling2-looped-moe-and-vision.patch` (34 files, relative to `third_party/llama.cpp`).

| Area | Upstream | Adaptation |
|---|---|---|
| Architectures `inkling2`, `inkling2_loop`, GGUF keys, tensors, hparams, quant exclusions, saver | #32217, #32694 | anchored inserts; arch lists extended; `graph_max_nodes` covers both |
| Text graph (`models/inkling2.cpp`, `inkling2-loop.cpp`) | #32217, #32429, #32657, #32694, #32704 | constructor takes `(model, params)` like the vendored models; mask members renamed; `build_conv_state_store` written from the vendored LFM2 recurrent-state pattern |
| Per-head relative-position bias attention | #32429 | new `llm_graph_input_mem_hybrid_iswa_rel` and `build_attn` overload; the per-head mask goes through flash attention (CPU flash attention already accepts a per-head mask) |
| Looped layers | #32694 | slots 24..47 reuse the stored weights of layers 6..17; each slot keeps its own KV and conv state |
| NVFP4 expert scales | #32657, #32704 | `post_arch_tensors` hook and scale pass |
| Tokenizer (`inkling2` pre-type, `ignore_merges`) | #32217, #32799 | as upstream |
| Jinja `tojson(sort_keys=true)` | #32366 | object branch rewritten for the vendored value code |
| Chat parser (reasoning, `<|content_invoke_tool_json|>` tool calls) | #32381, #32294 | PEG parser ported to the vendored API; media split done on the prompt string |
| Vision tower `inkling2v` (ViT + CLS + 2D RoPE + patch merge) | #32217, #32294 | ported into the vendored `clip.cpp` layout mirroring Muse Glimmer; `img_beg = "<|content_image|>"` |
| Not ported | CUDA kernels, converter/`gguf-py`, tests, docs | not needed to run a ready-made GGUF on Android |

## 1b. Unsloth root layout (compatibility loader)

A first test on a device loaded Unsloth's root-folder `linkl 2 mini q3.gguf` (arch `inkling2`) and failed. The engine now
reads that layout too, modelled on the description of unslothai/llama.cpp PR #395 and the row order of the mainline
converter (#32694):

- **Detection:** `general.architecture = inkling2` carrying `inkling2.loop.core_start`, `inkling2.loop.core_end`,
  `inkling2.num_loops` and `inkling2.loop.gate_rank` is built as the looped model in compatibility mode (arch stays
  `inkling2` so the file's own keys are read). A plain `inkling2` file is unchanged.
- **Metadata:** `block_count` and the per-layer arrays count layer visits (48). They are folded to the 24 stored layers by
  taking each layer's first visit (stored layer p reads visit p before the loop ends, p + (passes - 1) x core length after).
- **Tensors:** controls `blk.N.loop_{attn,k,v,mlp}_{down,gain,forget}.weight` are read into the q, k, v, ffn control
  fields with the mainline shapes; the two global queries `loop_res_query.weight` and `loop_kv_res_query.weight`
  (`[n_embd, 2 x core layers]`) are sliced per core layer in the converter's order `[q[2i], kv[2i], kv[2i+1], q[2i+1]]`.
- **Assumed, not seen:** the exact tensor names and `.weight` suffix, the shapes and types of these tensors, that the
  per-visit arrays are indexed as above, and that the loop is not variable. No file header was available. If a tensor is
  missing, the error names it and lists the tensors containing `loop` or `res_query` that the file really has, and the app
  now shows the engine's own message under its explanation, so the first failure on a real file shows what to correct.
- Nothing here was compiled beyond `-fsyntax-only`, and no logits were compared with the mainline layout.

## 1c. First device run: crash in the first decode (fixed)

The model file loaded, then the app aborted inside `llm_graph_input_out_ids::set_input` (`ggml_backend_buffer_is_host`).
The vendored `llama_context::process_ubatch` documents the cause: setting an input that the graph never uses crashes,
because an unused input is never allocated. Every vendored graph ends with `ggml_build_forward_expand(gf, cur)` on its
logits; the Inkling graph, taken from a newer upstream that expands outputs itself, did not. The whole output chain, and
with it `out_ids`, was missing from the graph. `build_output` now expands the logits. The graph node budget for the two
Inkling architectures was also raised (`max(n_tokens x 80, 96 x tensors)`), since the full graph has 48 layer visits.
This is the one crash seen so far; after it the graph has still never produced a token, so more may follow.

## 1c-2. Second device run: abort in `ggml_compute_forward_scale` (fixed)

With the first fix both the Mainline file and Unsloth's root file got through loading (the compatibility loader found
its tensors) and into the first real compute, then aborted in `ggml_compute_forward_scale`. Cause, from the source: the
SITU expert activation of the merged gate_up path calls `ggml_scale` on the gate and up halves, which are padded VIEWS
of one tensor. `ggml_scale` accepts padded rows when the graph is built, but the CPU kernel asserts a fully contiguous
input when it runs. Both halves are now copied (`ggml_cont`) when they are not contiguous. The same audit made the
graph cast the small tensors that feed CPU ops which only take F32 (the relative-bias table for `ggml_pad`, the conv
kernels for `ggml_ssm_conv`, the residual-mix queries, the clip scales) when a file stores them as F16 or BF16.
Other CPU asserts in the graph were checked by reading the kernels; nothing was executed, so further aborts are
possible. When one happens, the line that matters is the `Abort message:` line of the crash report, or the
`GGML_ASSERT ... failed` line in logcat.

## 1d. DSpark (speculative decoding with Mini's drafter)

**Not implemented.** The drafter's header was read (`Mainline_Supportdspark-Inkling-2-Mini-Q8_0.gguf_file`, 504 MB, 58
tensors):

- `general.architecture = dflash` (not a separate `dspark` arch), 3 blocks, embedding 2304, 24 heads / 8 KV heads of 128,
  FFN 9216, sliding-window pattern [true, false, true] (window 1025), `dflash.block_size = 8`,
  `dflash.target_layers = [5, 23, 41, 48]`, `dflash.has_markov_context = true`, final logit softcap 30, tokenizer `inkling2`.
- Tensors: per block `attn_q/k/v/output`, `attn_k_ctx`, `attn_v_ctx`, `attn_k_ctx_norm`, `ctx_mix` [4], `ctx_norm`,
  `ffn_gate/up/down`; global `joint_proj` [5120, 768], `markov_w1`, `markov_w2` (+ bias), `markov_ctx_mix`,
  `markov_ctx_norm`, `mask_embd` [2304, 7], `token_embd_norm`, `output_norm`. Q8_0 weights, BF16 markov tables.

This matches llama.cpp PR #32218 (it adds `has_markov_context`, `blk.N.ctx_mix`, `attn_k_ctx`, `markov_ctx_mix` ...). That PR is
a delta on top of an "RNN markov head" DSpark implementation (`joint_proj`, `mask_embd`, `src/models/dspark.cpp`,
`markov_head_type`, the `n_embd_state` batch rows, the matching DSpark driver in `common/speculative.cpp`) which the
vendored llama.cpp does **not** have: it only has the older DFlash-based markov head (`markov_w1/w2`, `conf_proj`). Checked
by search: no `joint_proj`, `mask_embd`, `embd_state` batch API for it, `dspark.cpp`, or `build_dspark_inp_block` in the tree,
and the PR's own hunks for `dflash.cpp` and `speculative.cpp` do not apply (4 of 8 hunks each fail). Porting the delta
alone would mean inventing the missing baseline, so it was not attempted.

Upstream source at the PR's commit (`9f57b445`) was then compared with the vendored tree. DSpark there is not a model file
plus a driver; it sits on a newer context layer that the vendored llama.cpp does not have:

- **Context/API:** paired contexts (`llama_context_params::ctx_other`, `llama_get_ctx_other`), `llama_set_embeddings_nextn`
  and its device buffer variants, `llama_set_ctx_state_src`, `llama_batch_ext_set_embd_state_row`,
  `llama_set_embeddings_layer_inp_dev`, `llama_supports_embd_row`, `llama_model_dflash_variant`. None of them exist in the
  vendored `llama.h` (`llama-context.cpp` has 8 mentions of `h_nextn` against 63 upstream).
- **Size of the gap:** about 1,200 differing lines in `llama-context.cpp`, 2,000 in `llama-graph.cpp`, 400 in
  `llama-batch.cpp`, 1,200 in `llama-model.cpp`, 1,450 in `models.h`, 1,560 in `common/speculative.cpp`, plus upstream's
  `dspark.cpp` (1,012 lines) and a refactored `dflash.cpp`.
- **App side:** the engine's speculation loop drives MTP; DSpark would need its own draft source, settings and JNI.

So DSpark means either replacing those layers (which carry this app's streaming hooks) or writing a separate simplified
drafter driver. Neither was attempted, because without a device to test on it could only be guessed at. Also worth
knowing before investing in it: verifying a block of 8 tokens makes the engine read the union of the experts those tokens
route to, so on a streamed model that is bound by flash reads it may not be faster than plain decoding. Measure the plain
streamed speed first. What this build does contain for it: the Inkling graphs publish the layer inputs by layer VISIT
(`t_layer_inp`, the drafter's `target_layers` [5, 23, 41, 48]).

## 1e. llama.cpp upgrade (experimental)

Sections 1 and 1b to 1d describe the hand port into the older snapshot, which is what the plain 0.7.1 build contains. The
experimental snapshot replaces that tree with upstream `9f57b445`: Inkling 2, the chat parser, the vision tower and the
DSpark drafter code are then upstream's own, and this app only adds the expert-ready hook, the stored-layer mapping API and
the Unsloth-layout loader (`patches/0007-llama-cpp-upgrade-9f57b445-additions.patch`). The hand-written pieces of section 1
(attention mask adaptation, `build_conv_state_store`, the contiguity and F32 workarounds) no longer exist in that snapshot.
It is unverified beyond syntax checks, and DSpark is not wired into the app yet (docs/NEXT_STEPS.md).

## 2. Streaming engine and the three loop passes

- The streaming engine finds layers from tensor names (`blk.<il>`) and graph-node names (`<node>-<il>`). Inkling's loop graph names nodes after the cache SLOT (0..47) while expert weights keep the stored layer's name (0..23). Left alone, slots 24..47 would look like layers without experts and streamed experts would not be made resident for them.
- Fix: llama exposes `llama_model_n_layer_phys()` / `llama_model_layer_phys()`; at model load the session installs a slot-to-stored-layer map (`bmoe::tensor_names::set_slot_map`), every node parser returns the stored layer, and per-layer engine state is sized by stored layers (24). Execution order is slots 0..17, 24..35, 36..47, 18..23, so the last executed layer is stored layer 23, as the "last layer" logic expects. A host unit test (`core/tests/tensor_names_test.cpp`, 9 new checks) runs and passes.
- Each stored layer of the core run is now seen three times per token. Making experts resident is driven by each node's own top-k, so it should not depend on order. Look-ahead, temporal prefetch and route-ahead assume one visit per layer and will be less accurate, so the planner keeps them off for looped models.
- Still open: the one-token cache floor (computed from the file's 24 layers, a token can demand up to 48 visits of reads), and whether streaming beats a resident load. O_DIRECT reads and alignment are per tensor and were not touched.

Memory (arithmetic from `config.json`, not measured): KV per token per layer visit with a 16-bit cache is 2 x 8 heads x 128 x 2 bytes = 4096 bytes (an upper bound; the app's q8_0 default is about half). 8 global visits (layers 5 and 23 once, 11 and 17 three times) cache the whole context; 40 sliding-window visits cache about 1024 + 512 tokens. Real KV: 304 MB at 2048 tokens, 752 MB at 16384. The old size-based guess for a 16 GB MoE was about 2.6 GB at 2048 and about 21 GB at 16384; on the unit-test phone profile it forced 2K context and a 0.5 GB cache, versus 16K and 2 GB with the real geometry. The exact path applies only when the header matches Mini (arch, 24 blocks, 128 experts, loop 6..18 x 3); other looped files use the size-based estimate scaled by the visit ratio.

Speed estimate: per-token work is scaled by 5.4 / 3.4 (model card effective versus active parameters) for Mini, by the layer-visit ratio otherwise, with no cross-pass expert reuse assumed.

AutoTuner policy for looped models: every tier keeps lossless settings (no top-k cut, cold-expert drop, substitution, look-ahead, route-ahead, prefetch prediction, speculation); tiers differ in context, cache and threads.

## 3. MTP / speculative decoding

- Mini's repo has a separate `mtp.safetensors` (636 MB): a 3-layer DSpark block drafter (block size 8, Markov head) reading hidden states of looped layer visits 5, 23, 41 and 48. Unsloth says `--mtp` / `draft-mtp` do not apply; it needs `--spec-type draft-dspark`, the unmerged llama.cpp PR #32218.
- This app's `SpecSource.MTP` drives the target's own nextn/MTP block, and a separate head file is accepted only for `qwen4exp`. The `inkling2_loop` tensor list has no nextn tensors.
- `meshllm/Inkling-MTP-BF16-GGUF-beta` is a sidecar for the original Inkling (arch `inkling`), ruled out by its model card and the arch mismatch (not opened tensor by tensor).

**Verdict: no compatible MTP for Mini.** `EngineController` turns speculation off for `inkling`, `inkling2` and `inkling2_loop` with a visible warning rather than failing the load. DSpark would need a new speculation source, the unmerged upstream PR and hidden-state taps at looped visits; not attempted.

## 4. Chat template, thinking, tools, vision

- Rendered on the host with the patched Jinja engine: tools with keys sorted, a tool-call round trip, image blocks, and effort `none` (renders 0) versus `high` (0.9). The template reads `reasoning_effort` (a name from `none` to `max`, or a number up to 0.99, default 0.9), raises on unknown values, and has no `enable_thinking`.
- Engine thinking control: the probe now measures whether `reasoning_effort` changes the render and reports a new mode `effort`. With thinking off the engine passes `reasoning_effort = "none"` through `chat_template_kwargs`; with thinking on the template default applies. This also works with tools. The model card says the minimum effort does not fully disable reasoning, so the switch means "least reasoning", not a guarantee. Since 0.7.1 the chat bar has an effort control (sliders icon, shown only when the loaded model's template reads an effort) with five levels: Low, Medium, High (the default, equal to the template's own 0.9), Extra high, Max. The choice is stored in the settings, sent with every generation request, validated (an unknown name becomes High and is never passed on to the template) and applied to the next turn; with Thinking off the engine asks for the template's lowest value instead, which is not a level the user picks. The API server does not take an effort per request.
- Tool calls and reasoning are parsed by the ported Inkling PEG parser; its behaviour on real model output is untested.
- Vision: the mmproj is a separate GGUF. Unsloth names theirs `mmproj-F16.gguf` etc. without the model name, so the app's pairing logic (which refuses to guess from a nameless projector) will not auto-pair it: attach it manually on the Models page.

## 5. App-side changes

`GgufInspector` reads `block_count` and loop keys in both layouts; `ModelFamilies` has the Inkling family (`verified = false`), the MTP verdict, load-error explanations (including the Unsloth-root layout) and Mini's exact KV geometry; `AutoTuner` is visit-aware; `EngineController` gates MTP; copy-import normalises `.gguf_file` to `.gguf`; the Auto screen shows a looped-model note; two strings are translated in 15 languages; new tests in `GgufInspectorTest`, `ModelFamiliesTest`, `AutoTunerTest` and `InklingCompatibilityTest`.

## 6. Verification status

Done here:
- Every changed or new llama.cpp, mtmd and engine source passes `g++ -std=c++17 -fsyntax-only` against the vendored headers.
- Host-run: the patched Jinja engine renders Inkling's template (the original fails); the slot-map unit test passes.
- Planner arithmetic mirrored in a script. The project's static feature verifier is unchanged (25 pass; the same 2 stale checks fail on the original ZIP).

**Not done, so not claimed:**
- Any Android/NDK or CMake build, linking, or running `libllama`. Syntax checking does not catch link errors or runtime behaviour.
- Loading a model or producing a token. Numerical correctness of the adapted graph (relative-position bias, loop gates, depth memory, NVFP4 scales) and parity with the reference are unverified.
- Kotlin compilation and JUnit tests (no Kotlin compiler or Gradle in the authoring environment).
- Whether the engine's expert-layout discovery accepts Inkling's expert tensors; the cache floor for three visits per layer.
- The Inkling chat parser and the `reasoning_effort` control on real model output; mtmd image preprocessing and encoder numerics.
- An upstream arch list that disables mixed prompt/generation batches for Inkling has no counterpart in the vendored tree; batching behaviour is untested.
- Legacy `inkling2` loop key names (from a PR description), translations (no native reviewer), the contents of `mtp.safetensors`.

First things to check on a device: load a Mainline_Support Q4 file with expert streaming, generate a short answer, compare with a resident load. If output is garbage, suspect the relative-position bias path and the NVFP4 scale pass first.
