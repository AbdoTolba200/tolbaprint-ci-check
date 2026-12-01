# Cross-team review checklist (use on every patch from teams 1 to 5)

For each patch: list files touched, then answer every line. Any "no" goes back to the owning team through the parent.
1. Freeze: touches nothing on integration-engine, integration-ui, main, spike-engine; patch is a file in git format; `git apply --check` passes on the chain tip; ends with exactly one newline; does not edit `.github/workflows/ci.yml` triggers.
2. Seams: uses the published names only (package `com.mtolba.printerhubpro.brain`, BrainRequest, BrainResult, BrainMeta, BrainSource, DecisionProvider, BrainRouter, SuggestionGate, ConsentStore, MemoryStore). A new seam is defined minimally and listed in that team's README.
3. Hot files (see CONFLICT_MAP.md): new files preferred; edits to a hot file are small, additive, and listed.
4. Validator bypass: any path that shows or applies a suggestion without `SuggestionGate`; any path from `brain/` to submit/queue/dispatch; any place a model string is used as a raw setting instead of a closed enum.
5. Privacy: request/response text in logs, `AiAuditLogger` reuse (it hashes prompts), file names/printer names/IPs/document text in any cloud payload, key outside Keystore, plaintext fallback when Keystore fails, new store missing from both backup rule files.
6. Consent: cloud call possible without key, consent, network or eligibility; consent version/time not stored; revoke does not stop cloud use at once.
7. UI wording: "AI", "assistant", "model", "GPT" outside the cloud key screen; hard-coded strings; Arabic not marked for native review; blocking spinner on the print screen.
8. Failure: provider timeout, exception, malformed JSON, out-of-vocabulary answer, cancelled coroutine: silent fallback to rules.
9. Build: default build unchanged; `-PenableLlm` only; arm64-only applies to the LLM variant, not the normal build (`verifyRustCoreLibs` requires three ABIs today); NDK r28+; llama.cpp tag pinned, not a branch.
10. Tests: each rule above has a test; tests that need Android are labelled CI-only; the team says what it ran.
11. Names: no reference to `decidePrintTarget` (not found in the code), `revalidatePrintDecision` as a Kotlin function (it is a bridge method), or a root-level FLUTTER_BRIDGE_CONTRACT.md (it lives under `app/src/main/java/com/mtolba/printerhubpro/flutter/`).
