# AI layer: conflict map against the main chain

Status: side track. Nothing here is applied. Freeze: integration-engine, integration-ui, main, spike-engine are not touched.
Checked on 2026-12-01 by reading files at ref `integration-engine` (read by path through the GitHub API).

## What was verified, what was not
- Verified in the real files: the contract file lives at `app/src/main/java/com/mtolba/printerhubpro/flutter/FLUTTER_BRIDGE_CONTRACT.md` (NOT at the repo root). It already documents patches 6k, 6l0, 6l, 7a1, 7b, 6m, 7c, 7f, 16a, 16a6, 16a7, so those are already in `integration-engine`.
- Verified: `app/build.gradle` has `splits.abi` for armeabi-v7a, arm64-v8a, x86_64; `verifyRustCoreLibs` fails the build if `libprinter_core.so` is missing for any of those three ABIs; `packaging.jniLibs.useLegacyPackaging = true`; `ndkVersion '28.2.13676358'`; no cmake/externalNativeBuild block; no `enableLlm` property.
- Verified: 65 PRs exist (`gh` list). All are stacked on each other (eng-6a ... eng-7b, ui-1 ... ui-20, phase4o/4o2). Only PR 1 targets `main`. No PR, branch name or PR body contains `16a14`, `7f9`, `ui-32`, `ui-33` or `6k0b`. Those four are NOT visible to this team. Their file lists are unknown, so the rows below for them are risk by pattern, not by diff. Ask the main team for `git diff --stat` of each before any AI patch is applied.
- Not verified: contents of the 11 files in `printing/` that were not read, the Flutter files, `MainActivity`/`FlutterFrontendActivity` (bridge registration).

## Hot files (where an AI patch and the chain can collide)
| File | Who else edits it | Risk | How the AI patches avoid it |
|---|---|---|---|
| `.../flutter/FLUTTER_BRIDGE_CONTRACT.md` | every bridge patch appends a `### method (patch N)` section at the tail (7b, 6m, 7c, 7f, 16a*). 16a14, 7f9, 6k0b very likely append too | HIGH. Append at EOF always conflicts. The file as returned by the API ends with a blank line (`\n\n`), so an EOF hunk is also fragile | All AI contract text goes in NEW file `docs/ai/BRAIN_BRIDGE_CONTRACT.md`. After the freeze lifts, add one pointer line to the chain file |
| `app/build.gradle` | any dependency or packaging change | HIGH for the arm64-only requirement: `splits.abi` and `rustAbis` list three ABIs and `verifyRustCoreLibs` requires all three | Team 2 patch must gate on `-PenableLlm` (abi list and `rustAbis` both read one variable), default stays the three ABIs. Do not drop armeabi-v7a/x86_64 for the normal build |
| `app/src/main/res/xml/backup_rules.xml`, `data_extraction_rules.xml` | security patches | MEDIUM, small hunks, adjacent lines | Add excludes in a patch that only inserts lines before the closing tags. Needed excludes: Brain memory DB (+ `-wal`, `-shm`), `files/models`, consent prefs file, any cache dir. The model (0.67 GB) must also be excluded, it would eat the cloud backup quota |
| `.../flutter/FlutterUiBridgeContract.kt`, `FlutterUiBridgeMapper.kt`, activity method switch | every new bridge method | HIGH | AI bridge handlers in a new file `flutter/BrainBridgeHandlers.kt`; one registration line added last |
| `.../printing/PrintFlowController.kt` (435 lines) | UI/print-flow patches (ui-32/33, 6k0b unknown) | MEDIUM | Hook is two new public methods appended inside the class, near `buildCanonicalPlan`. Rebase this one patch last |
| `data/AppDatabase.kt` and `app/schemas/*.json` | any Room entity or migration | HIGH (schema version bump collides) | Memory store must be its own SQLite/Room database file, never an entity in `AppDatabase` |
| `flutter_ui/lib/l10n/app_en.arb`, `app_ar.arb`, generated `app_localizations*.dart` | every UI patch with strings (ui-1 ... ui-20 are i18n heavy) | HIGH | Team 5 keeps AI-feature strings in a separate hand-written file until the chain settles, then moves them. Generated Dart must be regenerated after the merge, never hand merged |
| `flutter_ui/lib/src/bridge/*`, `screens/*settings*` | UI chain | MEDIUM | New files for the brain bridge client and the key/consent screen; settings tile is one added line |
| `.github/workflows/ci.yml` | CI fixes by the main team | NONE | Not touched. New file `.github/workflows/ai-llm.yml` |
| `docs/*` | none seen | LOW | New files only under `docs/ai/` |

## Names in the brief that do not exist as written
- `enforceCanonicalPayload`: it is a function called at `PrintFlowController.kt:341` (inside `effectivePlan`). Its definition is not in `PrintFlowController.kt`, `PresetValidator.kt` or `PrintDecisionEngine.kt`; find it before wiring the gate (probably `PrintFlowModels.kt`, not read).
- `revalidatePrintDecision`: it is a BRIDGE METHOD (contract section 7b), implemented by `PrintDecisionRevalidation.fromUi(...)` and `.compare(previous, fresh)`. It is not a Kotlin function with that name.
- `decidePrintTarget`: no such symbol in the files read. The engine entry point is `PrintDecisionEngine.decide(...)` (line 71). Treat `decidePrintTarget` as a Flutter/Dart or older name until found.
- `PresetValidator.validate(...)` takes 11 STRING arguments (protocol, paperSource, paperSize, quality, colorMode, duplexMode, margins, and four `supported*` strings), not typed enums. `PrintFlowGate` must convert `SettingsChoice` to those strings and back.
- `AiAuditLogger.logRequest` writes a SHA-256 of the prompt and its length. The spec says prompts are not written to the audit log. Brain code must not reuse this logger; a hash of a short structured prompt is guessable. Reuse only `DiagnosticsEngine` with fixed fields (task id, source, outcome, latency).
- Existing cloud key store `tolbaprint_ai_secure.xml` (EncryptedSharedPreferences) is already excluded from backup. Consent store should live in the same excluded file or a new file added to the excludes.

## Integration order (after the freeze is lifted and CI is green on the chain)
1. Pure Kotlin, no wiring, no behavior change: `brain/` seam types and `RulesProvider` (Team 1), `MemoryStore` impl in its own DB (Team 3), consent store (Team 4). Needs only `ai/SmartAdvisor.kt` and `printing/PresetValidator.kt` as they are.
2. `docs/ai/*`, `tools/ai-eval`, `tools/ai-ci`, `.github/workflows/ai-llm.yml` (this team). New files only, cannot conflict.
3. Backup rule excludes (small hunks). Rebase on the chain tip.
4. `app/build.gradle` `-PenableLlm` + CMake + llama.cpp pin (Team 2). Default build unchanged. Run the new workflow.
5. `PrintFlowGate` adapter and the two `PrintFlowController` methods. Rebase on whatever the chain did to that file.
6. Bridge handlers + one registration line, then Flutter files, then arb keys.
7. Model asset (`assets/models/*.gguf` + `docs/ai/model.sha256`). Last, because it is 0.67 GB and a git object that cannot be undone cheaply. Prefer Git LFS or a release-time download step in CI. Decision for the user.

Rule for every patch: `git apply --check` on a clean checkout of the chain tip at apply time; the patch must touch only files listed in its README; end of file is one newline.
