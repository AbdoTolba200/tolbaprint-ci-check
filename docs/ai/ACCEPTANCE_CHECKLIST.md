# AI layer: acceptance checklist for the four review stages

Mark each line with evidence (CI run link, file and line, screenshot, measurement). A line without evidence is not done.

## Stage 1. Code vs spec
- [ ] Package `com.mtolba.printerhubpro.brain` has the agreed seam names (BrainRequest sealed, BrainResult, DecisionProvider, BrainRouter, RulesProvider, LocalModelProvider, CloudProvider, MemoryStore, ConsentStore, SuggestionGate). Team 1 published list matches the code.
- [ ] Router order rules, then model, then cloud; cloud only with key + consent + network + eligible task.
- [ ] Every result passes the gate that wraps PresetValidator.validate and enforceCanonicalPayload before it reaches the UI; revalidation (bridge method revalidatePrintDecision) still runs before submit and is unchanged.
- [ ] No code path from `brain/` to submit/queue/dispatch classes (test exists and passes).
- [ ] Request types contain only enums, numbers, ids. No free text reaches the cloud.
- [ ] Prompts and responses are not logged or hashed into the audit log. `AiAuditLogger` not reused for brain calls.
- [ ] Key in Keystore only, fails closed. Consent screen stores consent version and time; revocable.
- [ ] Memory store: tables mem_example, glossary, pref_prior, cache, audit; caps 5,000 / 10 MB; PII cleaning; list, delete, reset; cloud answers stored only after validation and user accept; learning is memory not weights.
- [ ] Backup excludes for every new store (DB, wal, shm, models dir, consent file), in both `backup_rules.xml` and `data_extraction_rules.xml` (cloud-backup and device-transfer).
- [ ] Runtime: llama.cpp pinned (b11454 or newer), arm64-v8a only for the LLM build, NDK r28+, 16 KB aligned, thinking off, context cap 4096, time budget, constrained output; model asset stored uncompressed, SHA-256 verified before use; model location behind an interface.
- [ ] Default (non-LLM) build is unchanged: still three ABIs, rules-only works with no model file.
- [ ] Freeze respected: patch list touches no ref named integration-engine, integration-ui, main, spike-engine; each patch passes `git apply --check` on the chain tip and ends with one newline.
- [ ] UI wording: no "AI", "assistant", "model", "GPT" in user-visible strings except the cloud key screen. Arabic strings flagged for native review.

## Stage 2. Interactive UI
- [ ] Suggested defaults appear preselected on the print screen with a plain line ("based on your last prints"); the user can change every value; nothing submits by itself.
- [ ] Fault explanation shows fixed localized text chosen by label; no generated Arabic prose.
- [ ] No suggestion screen blocks or delays the print screen; UI shows rules answer immediately, upgrades only if a better answer arrives in budget (or never; decide with the user).
- [ ] Arabic (RTL) and English, text scale 200%, TalkBack read-through, reduce-motion on.
- [ ] Cloud key screen: consent text (what is sent, to whom, optional, revocable), accept, revoke, remove key, status. The only place that names AI.
- [ ] Memory management screen: list, delete one, reset all, with counts; wording plain.
- [ ] Airplane mode, no model file, corrupted model, low storage: app behaves, no error dialogs about the model.

## Stage 3. Functional verification
- [ ] CI: existing `TolbaPrint CI` green; `TolbaPrint AI layer` green with the LLM variant on (alignment check and hash check ran, not skipped).
- [ ] Eval: 120-item run for rules-only, Jais Q4_K_M and Gemma, grammar on; raw-format run grammar off; JSON score files attached.
- [ ] Gates (user): overall >= 85%, Egyptian >= 80%, beats rules-only by 10 points (see TEST_PLAN.md known problem, agree the exact form first), p95 <= 4 s on the target phone.
- [ ] Gates (design report): MSA >= 85, EN >= 90, T1 >= 95, T2 >= 80, T3 >= 85, T4 >= 95, consistency >= 85, raw validity >= 90, RAM <= 1.5 GB.
- [ ] Learning regression: eval rerun after memory updates, no drop above 2 points.
- [ ] Privacy tests from TEST_PLAN section 4 pass (network capture, backup, logs, injection, tampered model).
- [ ] Print flow regression: existing print-flow tests pass untouched; an end-to-end print with a suggestion accepted and with it overridden both submit what the user confirmed.

## Stage 4. Acceptance
- [ ] Everything above has evidence attached; open items listed with owner.
- [ ] Items only CI or a phone can verify were verified there, not assumed.
- [ ] User confirms: model choice (Jais vs Gemma by the report decision table), whether the 0.67 GB model goes into git (LFS or CI download), the "beats rules" gate form, and native review of the Arabic strings.
- [ ] Freeze lifted by the user; integration order from CONFLICT_MAP.md followed; chain-owned contract file gets one pointer line to BRAIN_BRIDGE_CONTRACT.md.
