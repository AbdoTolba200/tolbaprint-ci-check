# On-device decision model runtime (Team 2)

Scope: load and run Jais 3 0.9B (Q4_K_M) with llama.cpp inside the app. Nothing here is visible to
the user, and nothing here can submit a print. Routing, validators, memory and consent belong to
other teams (package `com.mtolba.printerhubpro.brain`, owned by Team 1).

## Switch

Everything is off unless Gradle gets `-PenableLlm=true`. Default CI is unchanged (three ABIs, no
CMake, no model).

With `-PenableLlm=true`:

- `splits.abi` and `rustAbis` both shrink to `arm64-v8a` (the Rust check `verifyRustCoreLibs` would
  fail if only one of them changed).
- `app/src/main/cpp/CMakeLists.txt` builds `libtolba_llm.so` plus llama.cpp, pinned to tag `b11454`
  (commit `4625240437c6821ee5c2da99e12d4817c6a8f07f`). CMake fetches that commit; use
  `-DTOLBA_LLAMA_SRC=/path` for an offline checkout.
- `-PllmModelFile=/abs/Jais-3-0.9B-Q4_K_M.gguf` stages the model. Gradle checks SHA-256 against the
  published value (or `-PllmModelSha256=`), writes `assets/llm/<file>` and `assets/llm/model.properties`
  under `build/generated/llm-assets`, and marks `.gguf` as `noCompress`. Without the flag the app is
  built without a model and runs rules-only.

Published SHA-256 (IFM/Jais-3-0.9B-GGUF, read from the Hugging Face API on 2026-12-01):

| file | bytes | sha256 |
|---|---:|---|
| Jais-3-0.9B-Q4_K_M.gguf | 666,192,384 | e56a4b769c397a1fd2620cf1eec94513debb1664092d0dfad4af01083c2ac3b0 |
| Jais-3-0.9B-Q5_K_M.gguf | 773,491,200 | abab8767bf0e8caf760f93e38ffbd29503966f55145c184972c22f8535717a29 |
| Jais-3-0.9B-Q8_0.gguf | 1,148,622,336 | ed11c37aa79b4bc705af064a4077d514898ed54eaac507d3b423df0a2316769e |

## Kotlin side (`brain/local`)

| piece | job |
|---|---|
| `ModelState` | `Absent / Loading / Ready / Failed(reason)` |
| `ModelLocation` | where the bytes live. `AssetModelLocation` (APK) and `FileModelLocation` today; a Play AI pack or downloader is one more class |
| `ModelInstaller` | first-run copy to `files/models`, streaming SHA-256, atomic rename, marker file. Later starts check length + marker only; `verifyFull()` re-hashes |
| `LlmEngine`, `LlamaEngine`, `LlamaJni` | engine interface, JNI implementation, native entry points (UTF-8 bytes in and out) |
| `LocalModelRuntime` | load on a background thread, one job at a time, never queues (`Busy`), per-job budget, cancel, stuck detection, `unloadIfIdle()` for memory pressure |
| `JaisPrompt`, `Gbnf` | prompt layout with thinking closed, and enum-only JSON grammars. Grammar values are restricted to `[A-Za-z0-9_.-]` so data can never alter a grammar |
| `FlatJson` | strict reader for the one answer shape the model may produce: a flat object of plain strings, small integers and string arrays. No escapes, no duplicates, no trailing text |
| `BrainTaskCodec` | Team 1's `TaskCodec`: builds the prompt and grammar for SuggestSettings, ExplainFault and ClassifyDocument, and decodes the answer back into `BrainResult`. NameScan is not a model job and abstains. Up to four past answers of the same task go into the prompt, dropped one by one until the prompt fits 5000 characters |
| `LocalModelProvider` | adapter to Team 1's `DecisionProvider`, on top of `BrainTaskCodec`. Every failure path abstains (null) |
| `LocalTextInterpreter` | Team 1's `LocalTextProvider`: reads a short request (Arabic, Egyptian or English) on the device and returns settings. The prompt is byte for byte the fine-tuned model's training layout (short system text, one `current:` line, one `request:` line, no few-shot, no printer, document or OCR lines; OCR text is not sent). The words are sanitized and never logged; the answer is enum names only plus a copy count. Changing the prompt requires retraining |
| `LocalModelFactory` | builds the runtime from a `Context` |

Call `runtime.startLoad()` once from `Application.onCreate` (it does nothing on the caller thread)
and call `runtime.unloadIfIdle()` from `onTrimMemory(TRIM_MEMORY_RUNNING_CRITICAL)` or higher.

Free-text input that stays on the device (an Egyptian Arabic request, an OCR snippet) goes through
`LocalTextInterpreter`, which sanitizes it with `JaisPrompt.sanitizeFreeText(text, maxChars)` before
`JaisPrompt.build`. Nothing in that path stores, logs or returns the words, and `LocalTask` and the
engine's request/result types redact themselves in `toString`. The context is capped at 4096 tokens;
the native layer refuses a prompt that, with `maxNewTokens`, would not fit (`CONTEXT_FULL`, which
becomes `LocalOutcome.Error`, so the router uses rules).

## Shrinking

`app/proguard-rules.pro` keeps `com.mtolba.printerhubpro.brain.local.LlamaJni`: native code looks it
up by name, so R8 must not rename or remove it.

## Native side (`app/src/main/cpp`)

- `tolba_llm_core.*`: engine without JNI. Load model, one context (n_ctx at most 4096), tokenize with
  special tokens parsed, **prepend BOS explicitly** (the Jais GGUF has `add_bos=false` but its template
  starts with `bos_token`), prefill in 512-token batches, greedy sampling behind a GBNF grammar,
  stop on EOG (`<|ifm|im_end|>` is flagged EOG in the GGUF), on a closed top-level JSON object, on the
  token cap, on the deadline, or on cancel. The deadline and cancel also interrupt prefill through
  llama.cpp's abort callback.
- `tolba_llm_jni.cpp`: JNI shim, exceptions never cross it.
- Logging: only a no-op log callback is installed. No prompt or output text is written anywhere.
- CPU variants: `GGML_BACKEND_DL=ON` and `GGML_CPU_ALL_VARIANTS=ON`, so the right NEON/dotprod/i8mm
  variant is chosen at run time and one APK works on old and new arm64 phones. Backends load from
  `applicationInfo.nativeLibraryDir`, which is why the existing `useLegacyPackaging = true` matters:
  keep it, otherwise the `libggml-cpu-*.so` files are not extracted and the model fails to load.

## Thinking off

Jais 3's chat template always opens a reasoning block after `assistant` and has no "off" value; the
cheapest is `think_faster`. We write an empty closed `think_faster` block ourselves (the form the
template uses for earlier assistant turns without reasoning) and let the grammar force the answer.
Checked on the host with the real Q4_K_M file: valid JSON, clean stop. Not measured: how accuracy
compares with letting it think. The eval set decides that.

## 16 KB page size

NDK r28 links 16 KB aligned by default; CMake also sets `-Wl,-z,max-page-size=16384` and
`ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`. Prove it on the real output:

```
python3 scripts/llm/check_elf_16kb.py app/build/outputs/apk/release/*.apk
zipalign -c -P 16 -v 4 app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

## Benchmark

`scripts/llm/bench_device.sh` (see the header for the 3 steps). It builds `tolba_llm_cli`, runs the
same prompts and grammar for Q4_K_M, Q5_K_M and Q8_0, and `summarize_bench.py` prints a table:
load ms, prefill tok/s, decode tok/s, p95 job ms (gate: 4000), peak RAM (VmHWM).

## Known limits

- Three ABIs are dropped when `-PenableLlm=true`. The model asset is not ABI specific; with
  `splits.abi` Gradle would copy it into every split, so one ABI keeps the APK at one copy.
- A 0.67 GB asset makes the APK about 0.7 GB larger and the first run copies it (about 1.3 GB of
  storage while both exist; the check needs size + 64 MB free).
- `LocalModelRuntime` frees the model only on request. Android may kill the process under pressure;
  the next start reloads it.
