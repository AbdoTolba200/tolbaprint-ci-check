# ADR 0001: Where the Local Personal Learning Engine lives

Status: Proposed. The owner approved the Phase 0 path ("موافق", 2 Dec 2026) and this ADR records the detail for review.

## Context

The spec asks for a standalone Local Personal Learning Engine and forbids duplicating existing functions. Phase 0 found that the engine largely exists:

- `brain/memory/PhraseLearning.kt` learns, on the device, which settings the user ends up with after typing a phrase. It writes only from the user's final confirmed choice, never from a model answer, and every proposal passes the print gate.
- `brain/memory/LearningStore.kt` holds examples, glossary, preference priors, cache, past prints and audit, with PII cleaning, caps, and user list/delete/reset/export.
- `brain/memory/room/BrainMemoryDatabase.kt` is a separate Room database, `tolbaprint_brain.db`, version 1, excluded from backup and device transfer.
- `brain/memory/LearningControls.kt` provides a user switch and a kill switch.
- Flutter has `memory_screen.dart` and the bridge methods `memoryStats`, `memoryList`, `memoryDelete`, `memoryReset`, `memoryPhrases`, `memorySetLearning`.

Gaps against the spec: learning is scoped per printer id, not per user; there is no user vocabulary or dialect profile; no per-item confidence beyond quality and accept/reject counts; no learning-event log; no sync metadata; the memory database is not encrypted; and `PhraseCleaner` keeps only a closed vocabulary (see ADR 0002).

## Proposed decision

Evolve the existing package. Add new code beside it in `brain/memory/personal/` and store it in the same `tolbaprint_brain.db`, version 2, with a real Room `Migration` 1 to 2.

Reason: this keeps one learning memory, keeps the existing user controls and gate wiring, and avoids a second engine that would have to be kept consistent with the first.

## Boundaries

- Rust is not touched. It has no language or learning code and no reason to gain any.
- `AppDatabase` (`tolbaprint.db`, version 12) is not touched. It holds printer credentials and jobs.
- The router order (rules, then on-device model, then cloud) and the print gate are not changed.
- No existing function is deleted. Existing tables stay as they are; v2 only adds tables.
- Typed request text still never reaches the cloud.

## Consequences and open points

- The brain database currently uses `fallbackToDestructiveMigration`. That was reasonable for rebuildable data. Once it holds confirmed personal terms it is not. Proposed: version 2 ships with a real Migration, and destructive fallback is removed in the same change. Needs the owner's review because it changes an existing policy line.
- Encryption: the database is plain Room today. Whether to add SQLCipher (a new dependency) or encrypt only the term columns with an Android Keystore key is undecided. This ADR does not decide it. It must be decided before Phase 2 code.
- Hot files that any later code must touch with minimal hunks: `FlutterFrontendActivity.kt` (one registration line), `tolba_bridge.dart`, `app/build.gradle` (only if a later phase adds a dependency; none is planned in Phase 1). See `docs/ai/CONFLICT_MAP.md` for the collision rules already in force.
- Local table design is in `docs/ai/LOCAL_SCHEMA_V2.md`. The cloud side (contributions, model manifest) is in ADR 0003 and never holds a copy of this memory.

## Continuity without an account (ADR 0004)

There are no accounts and no per-user cloud copy, so the brain database is the only copy of what the app learned, and it is excluded from backup and device transfer. A local export and import file is the only continuity path. Its contents and round-trip rule are in ADR 0004. It reads and writes the v2 tables, so the v2 design must not make any of those tables hard to export (no data only derivable from elsewhere, no opaque blobs besides embeddings, which are recomputed).

## The model file that ships with this engine (owner decision 3)

Decision (owner, 2 Dec 2026): the shipped model is the one currently being produced by a Kaggle run. It is a LoRA on Jais-3 0.9B, the same base already in the app, merged and quantized to Q4_K_M. **That run is still in progress (fine-tuned evaluation first, then GGUF export). Nothing is delivered. Nothing below records it as delivered.**

Status of this subsection: Proposed. These are conditions and a record format, not facts about a finished artifact.

### What must be true before it replaces the current assets file

1. **The quantized file is what was evaluated.** The merged model and the Q4_K_M GGUF can behave differently. The gates below are run on the final Q4_K_M file, not on the adapter or the unquantized merge.
2. **Same prompt layout.** The training data used PROMPT_CONTRACT v2: the system text in `LocalTextInterpreter.SYSTEM` and the one `current:` line plus one `request:` line. The record must state the contract version and the hash of that system text. A mismatch means do not ship; the code comment says any layout change needs retraining.
3. **Held-out evaluation.** The evaluation set (`tools/ai-eval/tolbaprint_eval120.jsonl`, `tolbaprint_eval_v2.jsonl`) must not appear in the training data. State how that was checked (the spec forbids test data in training).
4. **Gates from `docs/ai/memory-eval-protocol.md`:** overall at least 85%, Egyptian at least 80%, at least 10 points over rules-only, p95 job time at most 4 s on a real device. Also no accuracy drop against the current base model on the same set, and zero answers that bypass the print gate.
5. **Real device checks:** loads and answers on the target arm64 phone; memory use acceptable; `scripts/llm/bench_device.sh` results recorded; 16 KB page-size check passes on the built APK.
6. **Integrity:** the file's SHA-256 and size are recorded, and the Gradle staging step verifies them. The build's built-in table knows only the published base files, so the new file needs `-PllmModelSha256` and Gradle must fail without it. (From `docs/AI_RUNTIME.md`.)
7. **Rollback:** the previous assets file and its record stay available. Replacing the model is one reversible change, and the model state shown in the app (`ModelState`) still falls back to rules-only if the file fails verification.
8. **The owner approves it** after seeing the eval numbers. Nothing ships automatically.

### Where weights live

The GGUF is about 0.67 GB and does not belong in git. `docs/ai/CONFLICT_MAP.md` already says to prefer Git LFS or a release-time download, as a decision for the owner. That decision is still open. Candidates are a GitHub Release asset or a private storage location; neither was checked in Phase 1. Whatever is chosen, the repo holds only the record below plus the SHA-256, never the weights. Supabase Storage on the Free plan is a poor fit (1 GB storage, 5 GB egress per month; see ADR 0003). The cloud `model_release` manifest (ADR 0003) points at this record by `model_id` and SHA-256.

### Provenance record (committed to git, no weights)

Proposed file: `docs/ai/model/MODEL_RECORD.md` (or `.json`), one per shipped model, with every field filled from the run's real outputs. Fields not yet known stay `TBD`, not guessed.

```
model_id:            <name and version, e.g. tolbaprint-jais3-0.9b-lora-vN>
status:              <in-training | evaluated | approved | shipped | withdrawn>
base_model:          IFM/Jais-3-0.9B, source URL, revision, base file SHA-256
adapter:             LoRA, rank, alpha, target modules, adapter file SHA-256
training_data:       dataset version id, row count, content SHA-256, generator script and commit
prompt_contract:     v2, SHA-256 of the system text, grammar version
merge:               tool and version, merged file SHA-256
quantization:        Q4_K_M, llama.cpp tag/commit used (pinned b11454 = 4625240...), output SHA-256, size in bytes
eval:                eval set names and SHA-256, held-out check, per-group accuracy, rules-only baseline, base-model baseline, gate results, date
device_bench:        phone model, load ms, p95 job ms, peak RAM, date
training_run:        platform (Kaggle), notebook or script reference, run id, date
approved_by:         owner, date
replaces:            previous model_id and file SHA-256
weights_location:    where the 0.67 GB file is stored (not git)
```

Open: the run is not finished, so no record exists. The first entry is created only after the evaluation and the GGUF export complete.
