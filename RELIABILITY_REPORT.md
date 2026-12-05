# TolbaPrint — Print Reliability Report

Scope: single-owner copies/page-range per transport, duplicate-submission prevention,
cancel honesty, truthful state model, payload hygiene. All line numbers refer to the
current tree. Verify: `gradlew :app:compileDebugKotlin -x buildRustCore` + `:app:testDebugUnitTest`
→ **BUILD SUCCESSFUL, 185 tests, 0 failures / 0 errors** (39 new).

## 1. Ownership matrix (exactly one owner per path)

Codified as production code in `app/src/main/java/com/mtolba/printerhubpro/printing/TransportOwnership.kt`
(the doc-comment table there is the normative copy of this matrix).

| # | Path | Copies owner (evidence) | Page-range owner (evidence) |
|---|------|------------------------|------------------------------|
| 1 | **IPP** (Rust `nativeIppPrintJob`) | IPP `copies` job attribute, encoded once (Rust `native/printer_core/src/ipp.rs` `build_print_job_request` ~L790; repo `sendIppPrintJob` → `ippCopiesDecision` PrinterRepository.kt:3639, options `toIppJobOptions` → `buildIppJobAttributePlan` ~L4034). Per-copy fallback fires ONLY on demonstrable non-support: printer reported `copies-supported` AND rejects the requested count (PrinterRepository.kt:3639, `resolveIppCopiesSupport` ~L3705); fallback jobs are separate `copies=1` submissions (L3282/L3488) — never compounding. | Pre-filtered PDF when materialized (`fromPageFiltering`), else IPP `page-ranges` attribute. Dedup rule: `effectivePageRange()` TransportOwnership.kt + applied in `submitCanonicalPrintPlan` PrinterRepository.kt:1808 — a pre-filtered document forces `pageRange="All"` so the attribute is never encoded on top. Rust encodes `page-ranges` only for non-"All" tokens (ipp.rs `parse_page_ranges` ~L900). |
| 2 | **RAW 9100** (PJL/PCL framing) | Framing repetition: payload repeated exactly `copies` times, each frame opens `@PJL SET COPIES=1` (`PrinterNetworkTools.frameRawJobPayload`/`buildPjlPrefix` PrinterNetworkTools.kt:1129/1115; text path sends full payload → framing repeats L3211; file path repeats at repo loop L3523 with `copies=1` payload so framing stays 1×). | Pre-filtered PDF only — RAW has no range attribute; `payload.pageRange` is never consumed by RAW. |
| 3 | **LPD** | One LPD job per copy, repo loop (PrinterRepository.kt:3218 text / 3530 file); `sendLpdBytes` frames nothing. | Pre-filtered PDF only. |
| 4 | **USB / BT (SPP)** | Framing repetition with `@PJL SET COPIES=1` per frame; repetition owned by the repo loop with cancel checkpoints (text L3146-3166 USB / L3177-3191 BT; file L3410-3423 / L3427-3441), each `sendUsbBytes`/`sendBluetoothBytes` call carries `payload.copy(copies=1)`. | Pre-filtered PDF only. |
| 5a | **Android framework** (`TolbaPrintDocumentAdapter` + `AndroidPrintDispatcher`) | Framework spooler: `enforceCanonicalPayload` normalizes `copies→1` for `ANDROID_FRAMEWORK` (PrintFlowModels.kt:629-643), transport never applies more. | `TolbaPrintDocumentAdapter.onWrite(PageRange[])` (TolbaPrintDocumentAdapter.kt:57-138); `attributesFromPayload` ignores `pageRange` — no re-application. |
| 5b | **Android PrintService** (`TolbaPrintPrintService` → `submitCanonicalPrintPlan`) | TolbaPrint transport (IPP attribute / framing), copies = `PrintServiceMapping.clampCopies(printJob.info.copies)` (TolbaPrintPrintService.kt:123). | Framework spool PDF is already laid out; plan carries `pageRange="All"` (TolbaPrintPrintService.kt:74, 121-137) so no attribute is encoded. |

Key files: printing/TransportOwnership.kt (new), printing/PrintFlowModels.kt,
repo/PrinterRepository.kt, network/PrinterNetworkTools.kt (read-only, audited),
native/printer_core/src/ipp.rs (read-only, audited), printing/TolbaPrintDocumentAdapter.kt.

## 2. Duplicate-submission prevention (B)

- **Every entry point is guarded**: `printText`, `printPreparedFiles`, `printFiles` all run inside `runWithSubmissionGuard` (PrinterRepository.kt:1746/1930/2047), which covers `printTestPage`, `printDiagnosticReport`, `quickPrintText`, `reprintLastJob` (text → printText, file → canonical plan), `printText/Files/PreparedFilesToFavorites`, `submitCanonicalPrintPlan` (UI + PrintService + Flutter + web console `submitPrint`).
- **Guard extracted to tested production code**: `printing/PrintSubmissionGuard.kt` (new); repository delegates (PrinterRepository.kt:185, 2867). Concurrent duplicate ⇒ rejected with no second payload; success blocks the same key 7 s; **failures are never recorded as success**, so a timeout mutates nothing and nothing resubmits automatically.
- **No phantom queued state**: `markQueued` moved inside the guard (only admitted submissions queue) — L1749, L1933, L2050.
- **Unique ids end-to-end**: `requestId` prefixes (UI_PRINT-/PRINTSERVICE_/FLUTTER_/TEXT/PREPARED_FILES/REPRINT) + UUID rows; native IPP call key adds document SHA-1 + endpoint + copies (L3505) with its own active/recent window.
- **No unbounded retry**: protocol fallback list is finite; IPP Print-Job limited to ONE endpoint candidate (L3830); uncertain outcomes never retried.
- Re-open/Activity-recreation: nothing auto-resubmits — all submissions are user-action driven; covered by `PrintSubmissionGuardTest.activity_recreation_simulation...`.

## 3. Cancel (C)

- Cancel-signal registry in `core/JobTrackingEngine.kt` (`requestCancel/isCancelRequested/throwIfCancelRequested`); `cancelJob` accepts the cancel locally FIRST (PrinterRepository.kt:2379) and records `CANCEL_REQUESTED` (L2380), then attempts real IPP Cancel-Job (existing, unchanged semantics via `JobCancelMessages`).
- **Every per-copy/chunk push checks the signal**: USB/BT/LPD/RAW repeats + IPP fallback-copy loops in `sendTextByProtocol`/`sendFileByProtocol` (L3131-3532) throw `PrintJobCanceledSignal` (printing/PrintSubmissionSignals.kt) BEFORE the next write. Mid-write abort of the current frame is structurally impossible from Kotlin (the Rust/USB write is atomic from our side) — documented honestly.
- Aborted sends record an honest CANCELED row via new `registerCanceled` (L2789) with `JobCancelMessages` truth (non-IPP ⇒ "local cancel only"), never FAILED.
- Non-IPP cancel stays honest local-marking (JobCancelMessages unchanged).

## 4. Truthful state model (D)

`JobTrackingEngine.kt` extended (nothing renamed; Flutter vocabulary preserved — `flutter/FlutterUiBridgeMapper.kt` untouched):
- Coarse states unchanged: QUEUED/SUBMITTED/SPOOLING("processing")/PRINTING/COMPLETED/FAILED/CANCELED/PENDING("unknown").
- Fine stage carried in `statusSource` (extend-only): `CLIENT, TRANSPORT_SENDING, TRANSPORT_ACCEPTED, PRINTER_ACCEPTED, ESTIMATED, TRANSPORT_DELIVERED, PRINTER, PRINTER_INFERENCE, CANCEL_REQUESTED, USER, UNKNOWN` — Flutter receives `statusSource` verbatim; Transport Accepted maps to `submitted`, never "printed".
- New marks: `markPreparing`/`markRendering` (client-side facts), `markTransportAccepted`, `markPrinterAccepted` (IPP job-id = verifiable acceptance, still SUBMITTED), `markCancelRequested`, `markStatusUnavailable` (uncertain ⇒ non-terminal unknown, estimate=true), `markEstimatedSubmitted`, `markTransportDeliveredEstimate`, `markCompletedByInference` (purged⇒completed, estimate=true; used by IPP polling PrinterRepository.kt:1305).
- **Completed requires evidence**: IPP job-state (mapper, truthfulEstimate=false), purged inference (estimate=true), or transport delivery explicitly flagged `truthfulEstimate=true` with a "protocol X cannot confirm printing" message (L2635). Time-estimator can no longer fabricate completion — elapsed jobs stay at 95 % estimate with an honest "cannot verify" note (L1447); the sub-5 s estimate is now flagged estimate=true (L1409).
- Uncertain IPP/LPD outcomes ⇒ `PrintOutcomeUncertainException` (L3265/L3471/L3230) ⇒ `registerUncertainOutcome` (L2851): row stays PENDING/unknown, never auto-retried.

## 5. Payload hygiene (E)

- `TransportPayloadLimits` (TransportOwnership.kt): empty payload refused; per-transport caps — BT 8 MiB, USB 32 MiB, network (IPP/RAW/LPD) 64 MiB — checked BEFORE any connection, including framing multiplication (bytes × copies) for repeat transports; clear error (size, limit, split hint). Wired into both send paths (L3145-3245, L3371).
- Non-compatible bytes: DOCX→text conversion or open refusal, `.doc`/OO formats refused (unchanged, L3110-3140); no diagnostic bytes ever enter the document payload (diagnostics travel in `diagnosticLog` columns only — audited).
- **No silent whole-document resend**: `TransportFallbackPolicy` (printing/PrintSubmissionGuard.kt) — fallback only on provably pre-send failures (Connect/UnknownHost/NoRoute); **SocketTimeout no longer triggers fallback** (data may have been flushed), and uncertain outcomes/cancels never fall back. Repo delegates (L3066).

## 6. Test list (new, 39 tests — all in app/src/test)

- `printing/PrintOwnershipMatrixTest` (11): range×copies math (2-3×1 ⇒ pages 2,3 once; 2-3×2 ⇒ two pages twice, owner once; 1 page×3; range 1-5 closed), IPP attribute plan (copies once, no page-ranges when pre-filtered, "All"/"الكل" ⇒ no attribute), IPP copies decision (fallback only on demonstrable non-support; silent endpoint never compounds), framing count == sanitized copies (PJL COPIES=1 contract), framework copies→1 + limitation, PrintService copies/range contract, RAW/LPD copies ownership.
- `printing/PrintSubmissionGuardTest` (8): concurrent duplicate ⇒ 1 payload; recent-success block; failure frees key only for explicit retry; timeout ⇒ no fallback/no resend; pre-send failures may fall back; uncertain/cancel never fallback; Activity-recreation duplicate event blocked while original active; window expiry allows deliberate resubmission.
- `printing/TransportPayloadHygieneTest` (5): empty refused, BT cap, framing multiplication checked, network cap message, sane ordering.
- `core/JobLifecycleCancelTest` (12): cancel signal blocks later pushes (throws before write), per-trace scoping, CancelRequested→Cancelled transition, truthful CANCELED rows, Transport/Printer Accepted never completed, preparing/rendering facts, completed-evidence rule, unknown stays non-terminal, estimates flagged, Flutter vocabulary preserved, apply() row consistency.
- `service/PrintServicePlanConsistencyTest` (3): spool plan keeps transport copies + "All" range + dialog overrides, clamp band 1..999, unique trace ids (+ `IppJobStateMapperEvidence` 3 tests: state 9 = direct evidence, 7/8 truthful terminal, purged inference always estimate).
Existing suites unchanged and green (IppJobStateMapperTest, JobCancelMessagesTest, SubmissionGuardStressTest, AppDatabaseMigrationTest, PageSelectionLogicTest, …). No existing test contradicted a fix.

## 7. NOT TESTED (honest)

- **Real-hardware E2E** (no physical printer in CI): copies attribute honoring on a real IPP printer; @PJL SET COPIES=1 + framing repetition on real RAW/USB/BT hardware; whether silent-attribute printers actually duplicate or drop copies (undetectable by design). Manual E2E steps: (1) IPP printer, print 10-page PDF range 2-3 ×2 → expect exactly 4 sheets; (2) RAW printer, text ×3 → expect 3 copies, one PJL frame each; (3) start a 5-copy USB job, cancel mid-send → confirm current copy finishes, no further copies; (4) block IPP response mid-Print-Job (firewall) → job shows Unknown, reprinting requires explicit user action; (5) system print dialog → TolbaPrint PrintService, 2 copies → 2 copies, spool pages only.
- Rust bridge internals (nativeIppPrintJob encoding) — covered by code audit of ipp.rs, not executed here (cargo not installed; prebuilt .so untouched).
- Flutter rendering of new `statusSource` values (flutter_ui is another agent's territory) — mapper passthrough verified, UI visuals not.
- Process-death (kill during send) persistence of the cancel registry — in-memory by design; rows stay truthful, no auto-resubmission exists.
- Multi-printer favorites fan-out under real concurrency beyond the guard's per-printer+payload keys (per-target keys are distinct by design).
