# Source and build status

Date: 2026-11-24

## Current source snapshot: 0.7.1 (`versionCode` 21): the 0.7.0 engine plus Inkling 2 Mini support and reasoning effort

The 0.7.0 engine (upstream BigMoeOnEdge 0.39.0 streaming/I/O stack) is kept. Inkling 2 Mini support was ported into the
vendored llama.cpp and the app (`patches/0007-inkling2-looped-moe-and-vision.patch`, `docs/INKLING_2_MINI.md`). **It has
been compile-checked on a host only: not built with the NDK, not loaded, not run.**

| Check | Result |
|---|---|
| Every changed/new llama.cpp, mtmd and engine source (`g++ -std=c++17 -fsyntax-only`, vendored headers) | 0 errors |
| Patched Jinja engine on Inkling's real template (tools, tool call round trip, image, effort none/high) | renders as expected; the original engine fails on `sort_keys` |
| `core/tests/tensor_names_test.cpp` (slot-to-stored-layer map, 9 new checks) | passes on the host |
| `bash scripts/verify-requested-features.sh` | 25 passed, 2 failed; the same 2 fail on the unmodified ZIP (stale "Custom settings" / "Glass" patterns) |
| Planner arithmetic for the looped-model tests | mirrored in a script; matches the test expectations |
| Kotlin edits | bracket-balance check only |
| First device run (reported by the user): model loaded, abort in the first decode; cause found in source and fixed (unexpanded logits) | the fix itself is not re-tested on a device |
| Device reports (from the app's owner): both Inkling 2 Mini GGUF layouts load and generate text after the two fixes | not independently checked; vision, tools, effort levels untested |
| Reasoning effort control (chat bar, `effort` think-control mode, JNI/session/settings plumbing) | native files syntax-checked, new Kotlin tests not run |
| **DSpark speculation** | **not implemented**: needs a newer context layer (paired contexts, device state rows) than the vendored llama.cpp has; measured against upstream `9f57b445`, see docs/INKLING_2_MINI.md 1d |
| **Kotlin compile, JUnit tests, Gradle build** | **not run** (no Kotlin compiler or Gradle available) |

The pre-existing 0.6.5 checks below are kept for history.

---


## Current source snapshot: 0.6.5 (`versionCode` 19)

This ZIP contains the updated Android source. It is not a prebuilt APK. Version 0.6.5 collects everything done since
0.6.0 (see `CHANGELOG.md` and `docs/RELEASE_NOTES_0.6.5.md`). `versionCode` is 19 so a build of this release installs
over any of the intermediate test builds.

### Checks made while writing this source

| Check | Result |
|---|---|
| `bash scripts/verify-requested-features.sh` | 27 static integration checks passed (three stale source patterns were corrected in the script) |
| Host `g++ -fsyntax-only` | passed for `lfm3.cpp`, `lfm3vl.cpp`, `clip.cpp`, `mtmd.cpp`, `mtmd-image.cpp`, `llama-arch.cpp`, `llama-model.cpp`, `llama-quant.cpp`, `session.cpp`, `config.cpp`, `prefill_path.cpp` |
| LFM3 chat template | rendered correctly by the vendored Jinja engine (image placeholder, reasoning, tools, tool results, thinking on/off) |
| Kotlin edits | bracket-balance check |

The Gradle build, the unit tests, model loading (LFM3 / LFM3-VL, Flint), the NPU path, the database migration 4→5, the in-app browser and MCP against a real server are exercised by building and running the app on a device.
