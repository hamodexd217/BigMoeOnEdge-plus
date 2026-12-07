# DSpark (experimental, off by default)

DSpark is upstream llama.cpp's block drafter for Inkling 2 Mini: a second GGUF (arch `dflash`, `has_markov_context`,
`target_layers [5, 23, 41, 48]`, block size 8; header facts in docs/INKLING_2_MINI.md 1d) proposes up to 8 tokens at once from the
target's layer inputs, and the target verifies them in one pass. This build wires it into the engine and the app.

## Use
1. **Models**: attach the drafter GGUF to the Inkling 2 Mini record (file name must contain `dspark` or an MTP marker, for example
   `dspark-Inkling-2-Mini-drafter.gguf`, so it is not listed as a model).
2. **Settings → Engine performance → Advanced → Speculation and routing → Guess ahead → Drafter model (DSpark)**, then reload.
3. Default stays **Off**. DSpark forces greedy decoding (temperature 0) like every guess-ahead source.
Without an attached drafter, the load turns guess-ahead off and says so. A drafter that fails to load falls back to plain decoding
with the reason in the load warning.

## Off when slower
Verifying 8 tokens reads the union of their experts, so on a flash-bound streamed model it can lose to plain decoding. The engine
therefore times it itself, per request (`Session::generate`, constants in `SpecConfig::dspark_*`):
1. the first 6 steps draft nothing (a plain decode that still feeds the drafter; the first step is cold and not counted),
2. the next 8 steps draft normally,
3. it keeps drafting only if wall time per confirmed token while drafting is below **97 %** of the plain decode time per token
   (`SpecConfig::dspark_wins`, unit-tested). Otherwise it stops drafting for the rest of the request and stops feeding the drafter.
4. After **2 requests in a row** that lost, it stays off until the model is loaded again. A request that wins resets the count.
A drafter whose KV fell behind (it stopped mid-request) is not used again until the next request that starts from an empty KV.
A request shorter than the probe simply never leaves it. The decision is printed to the engine log (`bmoe: DSpark check: ...`);
it is not shown in the UI yet.

## How it is wired
- Native: `DraftSource::dspark` (`core/include/bmoe/config.h`; the drafter path reuses `SpecConfig::mtp_head`), JNI source code 3,
  `config.cpp` validation (needs the drafter path, `mtp_head` is allowed for DSpark), `Session::open` loads the drafter on the host,
  checks `general.architecture == dflash`, the DSpark variant, that its target layers exist in the target and that the vocabulary size
  matches, creates its context like upstream's `common_speculative_init_result` (`ctx_other` = target, F16 KV, outputs sized for a
  block), and calls `common_speculative_init` with `COMMON_SPECULATIVE_TYPE_DRAFT_DSPARK` inside a try/catch (it can throw).
  The decode loop is the MTP loop; only the probe above is DSpark-specific. NPU prefill and DSpark are refused together.
- Kotlin: `SpecSource.DSPARK`, `SpecSource.usesDraftFile`, `EngineController` (no drafter -> off with a warning; drafter failure ->
  plain decoding), the settings choice and hints, the Models page summary, `ModelManager.isDraftName`.
- Tests: `core/tests/dspark_guard_test.cpp` (guard decision and config rules; built and run on the host), `core/DsparkWiringTest.kt`
  (not run).

## Found on the device
The first device run (Inkling 2 Mini, `inkling2_loop`, 24 stored layers, 48 slots) refused the drafter because its target layer 41 was compared
with the stored-layer count. Layer ids count inputs of the unrolled stack, 0 to `llama_model_n_layer()` inclusive (id == slot count is the output
of the last layer); fixed in `Session::open` via `SpecConfig::dspark_layer_id_ok`.

## Not verified (everything that needs the device)
Never built with the NDK, never loaded or run with a real drafter. In particular unchecked: that the drafter's layer inputs are
produced by the target when it runs the streaming engine; the `process` call after acceptance with `1 + accepted` rows (the MTP
protocol) being right for DSpark; `process` asserting that a batch is not wider than the target's `n_batch` in device-row mode;
whether the 97 % margin and the probe lengths are sensible on the tablet; the interaction with expert streaming memory
(the drafter is mmap'd and adds to RAM use); the not-wired parts: per-request temperature (greedy only), the API server's
reporting of DSpark, auto-tune candidates.
