# TolbaPrint Flutter Bridge Contract

Channel: `com.mtolba.printerhubpro/flutter_bridge`

This contract is the only source of runtime truth for Flutter screens.  
Flutter must render these payloads as-is, without synthetic capability/status inference.

## Core Methods

- `getBootstrap`
  - Returns: `printers[]`, `jobs[]`, `discovery`, `settings`, `preview`
- `getUiPrefs`
  - Returns persisted UI preferences map:
    - `hasSeenOnboarding: bool`
    - `simpleMode: bool`
- `setUiPrefs({hasSeenOnboarding?, simpleMode?})`
  - Persists UI preferences atomically in Android host storage
  - Returns updated preferences snapshot
- `getPrinters`
  - Returns: `PrinterSummary[]`
- `getJobs`
  - Returns: `JobSummary[]`
- `getDiscoveryState`
  - Returns: discovery snapshot map
- `getPrinterDetails(printerId)`
  - Returns: printer summary + network/diagnostics envelopes
- `getPrinterCapabilities(printerId)`
  - Returns: raw capability snapshot from repository truth

## Preview Pipeline Methods

- `pickPrintSource`
  - Launches Android document picker and persists read permission when available
  - Returns: `PreviewState`
- `getPreviewState`
  - Returns current `PreviewState`
- `getPreviewPageImage(page, maxWidth)`
  - Returns PNG bytes
  - Supported for:
    - parseable single PDF sources
    - single image sources
- `setPageRange(pageRange)`
  - Applies parsed selection for PDF sources with page selection
  - Returns updated `PreviewState`
- `togglePage(page)`
  - Toggles a PDF page in the selected set
  - Returns updated `PreviewState`
- `setPreviewRotation(rotationDegrees)`
  - Spec 9.1: stores the preview's rotation on the print-source session, clockwise in whole
    quarter turns (0/90/180/270). `submitPrintPlan` sends it as `PrintPayload.rotationDegrees`,
    so the pages that looked turned are the pages that print turned
  - Refused (`Rotation is unavailable for this source type.`) for a source that cannot carry a
    rotation: only a PDF can, since the direct path rewrites its own /Rotate
  - Returns updated `PreviewState`, which now carries `rotationDegrees` and `rotationSupported`

## Print Setup / Submission Methods

- `getPrintSetupState(printerId)`
  - Returns capability-driven setup options + support levels + defaults + catalog metadata
- `submitPrintPlan(...)`
  - Submits canonical print plan to repository transport
  - Returns:
    - `requestId`
    - `effectiveProtocol`
    - `executionPath`
    - `normalizedPageRange`
    - `selectedPages[]`
    - `optionHonoring{}`
    - `limitations[]`
    - `warnings[]`
    - `job` (when available)

## Job Lifecycle Control Methods

- `cancelJob(jobId, reason?)`
  - Cancels non-terminal jobs only
  - Returns updated `job`
- `retryJob(jobId)`
  - Allowed only when cached payload metadata matches requested historical job
  - Returns most recent mapped `job` snapshot

## Diagnostics Method

- `getPrinterDiagnostics(printerId)`
  - Returns:
    - user-facing message
    - likely cause
    - suggested steps
    - `domains[]` diagnostics (preview/network/permissions/protocol/printer/submission/tracking)
    - technical payload (endpoint/classification/evidence/job tracking)

## Status Normalization

Job states exposed to Flutter are normalized to:

- `queued`
- `submitted`
- `processing`
- `printing`
- `completed`
- `failed`
- `cancelled`
- `unknown`

No extra synthetic states should be introduced on the Flutter side.
## Reliability and secure print (patch 6k)

All results are maps with `ok` (bool) and, on failure, `error` (code string). All new, additive.

- `getEngineFlags()` -> `{ok, flags:{securePrintPin, securePrintRequiresIpp, securePrintPrinterSupportKnown:false, holdUntilJobRelease, interruptedSendChoice, pagesPrintedKnown:false, resumeFromPageOnlyForPdf, perPrinterSerialQueue}}`.
  The UI shows a PIN field only if `securePrintPin` is true AND the chosen protocol is IPP. `securePrintPrinterSupportKnown:false` means the engine cannot tell whether a given printer honours the PIN: say so in the UI.
- `setSecurePrint(requestTraceId, pin, holdUntil?, protocol)` -> `{ok:true}` or `{ok:false, error}` with `SECURE_PRINT_REQUIRES_IPP` (protocol is not `IPP`) or `INVALID_PIN_OR_HOLD` (PIN must be 1..255 printable ASCII; holdUntil a lowercase keyword such as `indefinite`). Call BEFORE the print call and put the SAME `requestTraceId` in the print payload. PIN is memory only, expires after 10 minutes. With a PIN set, the engine sends IPP only (no RAW/LPD fallback), so a failure is loud rather than printing without the PIN.
- `clearSecurePrint(requestTraceId)` -> `{ok:true}`. Call when the user cancels or the job ends.
- `setInterruptedSendDialogAvailable(enabled: bool)` -> `{ok:true}`. Call `true` once the choice dialog exists. While false (default) the old behaviour stays: first press refused, second press sends.
- `getInterruptedSends()` -> `{ok, items:[{submissionKey, printerId, attempt, updatedAtMs, detail, pagesPrintedKnown:false, interruptedAtPage:null}]}`. Show the dialog for each item. The engine does NOT know how many pages printed ("interrupted at page N of M" cannot be filled by the engine): ask the user to look at the printer and enter N. M comes from the UI's own document.
- `planResume(originalRange, totalPages?, startPage, isPdf)` -> `{ok, capability:"FROM_PAGE_POSSIBLE"|"RESEND_ALL_ONLY", plan:{type:"pageRange", range} | {type:"nothingLeft"} | {type:"unsupported", reason}}`. Non-PDF documents return `RESEND_ALL_ONLY`: show only "send everything again".
- `resolveInterruptedSend(submissionKey, choice:"resendAll"|"continueFromPage", page?)` -> `{ok}`.
  - Resend all: call this, then print the same request again (same submission key, so it proceeds). May duplicate pages already printed.
  - Continue from page N: call `planResume`, submit a NEW print with `plan.range` as its page range (a different range gives a different submission key), then call `resolveInterruptedSend(key, "continueFromPage", page: N)` to close the old entry. Do the print first: if the new print fails, leave the old entry pending.

### submitPrintPlan: secure-print trace id, and the interrupted-send error (patch 6l0)
- `submitPrintPlan` takes an optional `decisionId`: the `id` that `recordPrintDecision` returned. When it is sent, that exact decision is linked to this submission. When it is not, the engine links the newest unsubmitted decision for that printer recorded in the last ten minutes and logs that the link was a guess; an older decision is never linked. Send the id whenever the UI recorded a decision for this print.
- `submitPrintPlan` takes an optional `requestTraceId` argument. When it is non-blank it becomes the job's payload requestTraceId (and the canonical plan `requestId`), i.e. the id the PIN was registered under with `setSecurePrint`. When it is absent or blank a fresh id is generated as before. Send it only for secure print.
- When an earlier attempt of the same job may already have printed, `submitPrintPlan` RETURNS this map instead of submitting (it is not a channel error):
  `{submitted:false, error:"INTERRUPTED_SEND_DECISION_REQUIRED", submissionKey:<key>, message:<text>, pagesPrintedKnown:false, interruptedAtPage:null}`
  Show the choice dialog straight from this result (no `getInterruptedSends` poll needed): `resolveInterruptedSend(submissionKey, "resendAll")` then print again; or `planResume(...)`, submit a new print with that range, then `resolveInterruptedSend(submissionKey, "continueFromPage", page:N)`.
  `pagesPrintedKnown` is always false and `interruptedAtPage` always null: the engine does not know how many pages the printer took.

### Waiting prints lost on restart (patch 6l)
- `getLostWaitingJobs()` -> `{ok, items:[{id, submissionKey, printerId, kind, enqueuedAt}]}`. These prints were waiting behind another job when the app was killed. NOTHING was sent for them (no pages printed, no duplicate risk). Show "N prints were waiting and were not sent. Print them again." The engine keeps no document, so it cannot resend them for the user.
- `dismissLostWaitingJobs()` -> `{ok, dismissed:int}`. Call after the user has seen the notice.

### explainPrintDecision: which printer, which tray, and why (patch 7a1, spec 29/30/31/35)
- `explainPrintDecision(pages?, copies?, colorContent?, wantsDuplex?, mediaSize?, mediaType?, quality?, printerIds?)` -> `{ok, chosenPrinterId, chosenPrinterName, trayId, trayName, duplex, color, needsUserConfirmation, autoPickAllowed, confidence, explanation:[string], warnings:[{code,text,source}], eligible:[{printerId,name,score,reasons}], rejected:[{printerId,name,reasons}], snapshotFacts:[string]}`
- Read-only: it never sends anything. Call it on the confirm screen to show the plan and its reasons before the user presses print.
- `pages`, `colorContent`, `mediaSize`, `mediaType`, `quality` may be omitted: a missing value stays unknown and is shown as unknown, never guessed.
- `needsUserConfirmation:true` means the engine will not pick silently (tie between printers, missing tray, unconfirmed capability, stale state). `autoPickAllowed:false` with a chosen printer means "show the choice", not "blocked".
- The job is never moved to another printer automatically: `autoPickAllowed` is false whenever the top printer is busy, unless the user turned on the auto-switch policy.
- `explanation` is Arabic and already user-facing. `snapshotFacts` is the audit trail (source and age of each fact).

### Scanning on the printer's scanner (patches 16a, 16a6, 16a7)
- `scanOnePage(printerId, resolutionDpi?, colorMode?, paperSize?, useAdf?, duplex?)` -> `{available, ok, outputPath, contentType, bytes, pages, reason, dpiUsed, adjustedFrom, suggestedDpi}`. Every branch returns all ten keys.
- `dpiUsed` is the dpi the scanner was actually asked for. It is `0` when nothing was planned, which is what happens when the host checks fail first (`HOST_MISSING`, `HOST_NOT_ON_PRIVATE_NETWORK`) or the scanner did not answer.
- `adjustedFrom` is the dpi the user asked for, and is non-null only when a different one was used. Show it ("scanning at 300 instead of 600"); never quietly change the user's choice back.
- `suggestedDpi` is advice attached to a refusal: a dpi this scanner does offer. It is null when a refusal carries none, and it is never a value the scanner did not publish.
- The dpi is planned from the resolutions the scanner publishes for the input source the job uses (platen or ADF), not from a fixed list. A range is turned into the values both axes actually offer, so a scanner whose X and Y steps differ cannot be asked for a value only one axis offers.
- A scanner whose axes share no value is refused with `DPI_NOT_OFFERED_FOR_REGION` before any paper moves. That is a refusal, not "no range published": an unpublished range leaves the common values usable, an empty one does not.
- Keys are constants in `FlutterUiBridgeContract` (`ARG_DPI_USED`, `ARG_ADJUSTED_FROM`, `ARG_SUGGESTED_DPI`); the Dart reader is `ScanOnePageResult` in `tolba_bridge.dart`.
- `dpiUsed` is the scanner's resolution, not the PDF's. The PDF page size always comes from the plan (the region at the planned dpi), never from the decoded or sampled bitmap, so a page that was sampled down still fills the right paper size.

### Error codes

Stable strings, also constants in `FlutterUiBridgeContract.ErrorCodes`. Treat any code not in that object
as a bridge bug rather than something to match on.

`INVALID_REQUEST_TRACE_ID`, `SECURE_PRINT_CREDENTIALS_LOST`, `SECURE_PRINT_REQUIRES_IPP`,
`SECURE_PRINT_REQUIRES_TLS`, `SECURE_PRINT_UNSUPPORTED_BY_PRINTER`, `SECURE_PRINT_CAPABILITY_UNKNOWN`,
`JOB_HOLD_UNSUPPORTED`, `JOB_HOLD_CAPABILITY_UNKNOWN`, `INTERRUPTED_SEND_DECISION_REQUIRED`,
`JOB_LOCATION_OFF_DEVICE`, `ADF_NEEDS_JPEG`, `HOST_MISSING`, `EMPTY_DOCUMENT`, `OUTCOME_UNCERTAIN`.

Scan reasons (patches 16a, 16a4), in the `reason` of `scanOnePage` / `useScannedFile`:
`PAPER_SIZE_UNKNOWN`, `ADF_NOT_ADVERTISED`, `DUPLEX_REQUIRES_ADF`, `DUPLEX_NOT_ADVERTISED`,
`PAPER_SIZE_EXCEEDS_SCANNER`, `COLOR_MODE_NOT_SUPPORTED`, `FORMAT_NOT_SUPPORTED`, `NO_JOB_LOCATION`,
`NO_PAGES_RECEIVED`, `MULTIPAGE_NEEDS_JPEG`, `PDF_ASSEMBLY_FAILED`, `HOST_NOT_ON_PRIVATE_NETWORK`,
`SCAN_FAILED`, `DPI_NOT_OFFERED_FOR_REGION`, `REGION_TOO_LARGE`, `SCAN_TOO_LARGE`, `SCAN_TIMEOUT`,
`SCAN_CANCELLED`, `SCAN_DEVICE_STILL_WORKING`.

Scan refusals and stops, in a table because the UI has to act on them:

| code | when | what the UI does |
| --- | --- | --- |
| `DPI_NOT_OFFERED_FOR_REGION` | the scanner publishes no resolution for the region and the input source this job uses (the platen's and the feeder's ranges do not have to agree, and the two axes of one range may share no value) | offer the scanner's own resolutions from `getScannerCapabilities` and let the user pick; do not retry the same dpi |
| `REGION_TOO_LARGE` | the region is larger than the pixel budget at every dpi the scanner offers, so no scan of it can be decoded | ask for a smaller paper size; the scanner is not the problem |
| `SCAN_TOO_LARGE` | the scanner sent more bytes than one page may hold, about a byte per planned pixel and never under 32 MB (A4 at 300 dpi allows 32 MB, at 600 dpi about 35 MB, hard ceiling 64 MB), or more than one job (256 MB) may hold | tell the user the scanner sent too much data; do not retry the same settings |
| `SCAN_TIMEOUT` | the job ran past its budget (60 s plus 20 s a page, 15 min at most) | say the scanner stopped answering; offer to scan again |
| `SCAN_DEVICE_STILL_WORKING` | the scanner kept answering 409 (still working on the page) until the job's budget ran out, so it never handed the page over | say the scanner never finished the page; offer to scan again |
| `SCAN_CANCELLED` | the platform interrupted or cancelled the scan call; there is no cancel control in the UI yet, so this arrives when the app itself is stopping the work | nothing to show if the app is going away; otherwise offer to scan again |

Other results: `SETUP_STATE_UNAVAILABLE` (the print setup state could not be built),
`NOT_PENDING_OR_INVALID` (a one-shot pending item was already taken or never existed),
`UNSUPPORTED_FILE_TYPE` (the document reader cannot render the file), and `flutter_bridge_error` (the
Flutter side's own fallback when the platform call throws; lowercase in the Dart code on purpose).

`RESOLUTION_NOT_SUPPORTED` is deliberately absent: 16a4 deleted that refusal, because the dpi is now
planned from the scanner's own list before the plan is built. Pinning it would keep a dead code alive.

`fetchUrlForPrint` reasons (patch 52f): `CANCELLED`, `TIMEOUT`, `NETWORK_ERROR`, `FILE_TOO_LARGE`; the
`URL_*` and `HTTP_*` reasons carry their detail in the string and are not constants.

Undo window (patch 62a): `getUndoHoldState` returns `state` from `HELD`, `DISPATCHING`, `DISPATCHED`,
`CANCELLED`, `FAILED`, `UNKNOWN_HOLD`; `undoPrintHold` returns `outcome` from `CANCELLED`,
`ALREADY_DISPATCHED`, `UNKNOWN_HOLD`; a hold that failed while dispatching
carries failure code `DISPATCH_FAILED`, or `OUTCOME_UNCERTAIN` when the body reached the printer and the final answer was lost. `OUTCOME_UNCERTAIN` is not a failure and not a success: the job may have printed, so the UI must show the uncertain wording ("the print may have gone through - check the printer before sending again") and must not offer an automatic retry. On the immediate path the same code comes back from `submitPrintPlan` as `error: "OUTCOME_UNCERTAIN"` with `submitted:false` and `pagesPrintedKnown:false`. States are constants in `FlutterUiBridgeContract.UndoHoldState`. `FAILED_BEFORE_DISPATCH` is not pinned: state `FAILED` means a dispatch was attempted, so a job may have printed, and 62a needs a distinct `FAILED_AFTER_DISPATCH` outcome (or must surface `DISPATCH_FAILED` as the outcome) before that string can be pinned.

Decision-engine reason codes are a separate set and arrive in `warnings`/`changes`, not as errors.

### revalidatePrintDecision: re-check the shown plan before sending (patch 7b, spec 30.2)
- `revalidatePrintDecision(printerId, trayId?, trayName?, duplex?, color?, pages?, copies?, colorContent?, wantsDuplex?, mediaSize?, mediaType?, quality?, shownWarnings?, previouslyNeedsConfirmation?)` -> the same object `explainPrintDecision` returns, plus `{valid:bool, mustReaskUser:bool, changes:[{code,text,source}]}`.
- `shownWarnings` (patch 7b3) is the list of warnings the user already saw with the plan they confirmed, each as `{printerId, code}`. An entry without a `printerId` is ignored and its warning is shown again: an id-less code is never attributed to the printer the user just switched to. A code only counts as acknowledged for the printer it was shown for, so acknowledging `TRAY_LOW` on printer A does not silence printer B's own low tray. Omitting the list is treated as "nothing acknowledged" and re-asks: noisy, never a silent send. `previouslyNeedsConfirmation` is whether the plan the user confirmed already needed confirmation; omitting it can only cause one extra re-ask.
- Call it right before `submitPrintPlan`, with the values currently on the confirm screen. `valid:true` means nothing the user saw has changed and the print may go ahead. `mustReaskUser:true` means show `changes` and let the user confirm again; do not send silently.
- Codes: `PRINTER_CHANGED`, `TRAY_CHANGED`, `DUPLEX_CHANGED`, `COLOR_CHANGED`, `NO_PREVIOUS_DECISION`, plus any new material warning (`STATE_*`, `SUPPLY_LOW_*`, `TRAY_LOW`, `NO_MATCHING_TRAY`, `STALE_STATE`, `TRAY_LEVEL_UNKNOWN`, `PRINTER_OFFLINE`, `OUTPUT_BIN_FULL`, `OUTPUT_BIN_UNKNOWN`, `OUTPUT_AREA_ALMOST_FULL`). Warnings the user already saw are not repeated.
- Read-only: it never sends. The auto-switch policy stays off, so a printer that became busy is reported, not swapped.

### Interrupted send: choose the pages to send again (patch 6m)
- `planResume(originalRange?, totalPages?, startPage?, isPdf, pageSelection?)` gains `pageSelection`, a page list such as `"3-7, 9"` (Arabic-Indic digits and Arabic comma accepted). With it the plan is:
  `{ok:true, capability, plan:{type:"pageSelection", range:"3-7,9", pages:[3,4,5,6,7,9], outsideOriginalSelection:[...], totalPagesKnown:bool}}`
  or, when the selection cannot be used, `{ok:true, capability, plan:{type:"invalidSelection", reason}}` — show `reason`, do not submit.
  `outsideOriginalSelection` lists selected pages the original job never asked for: warn the user, because those pages were not part of the first attempt.
  Without `pageSelection` the old `startPage` behaviour is unchanged.
- `resolveInterruptedSend(submissionKey, choice:"pageSelection", pageSelection:"3-7,9", originalRange?, totalPages?)` closes the interrupted entry for that page list and returns `{ok:true}`; an unusable selection returns `{ok:false, error:"INVALID_SELECTION", reason}`.
- Order: plan -> submit the new job with `plan.range` as its page range -> `resolveInterruptedSend`. If the new print fails, leave the old entry pending.
- PDF only: for any other document `capability` stays `RESEND_ALL_ONLY` and the honest choice is the whole document again.

### verifyTrayForJob: paper and ink check around a manual tray choice (patch 7c, spec 31)
- `verifyTrayForJob(printerId, trayId?, pages?, copies?, colorContent?, wantsDuplex?, mediaSize?, mediaType?, quality?)` -> `{ok, compatible:bool, reasons:[{code,text,source}], warnings:[{code,text,source}], monochromeSuggestion?:{code,text,source}}`
- Call it when the user picks a tray by hand, before sending. `compatible:false` means the choice does not fit the job (size/type mismatch, tray not ready, tray unknown) and `reasons` says why; do not send with that tray.
- A media type that matches is labelled `TRAY_TYPE_DECLARED`: it is the printer's declared configuration, not proof of what paper is physically in the tray. Unreported size/type/level are warnings, never invented values.
- `monochromeSuggestion` appears only when the job asks for colour, a colour channel is under the low threshold, and black is fine. The engine never switches by itself: the document has colour, so the choice stays with the user.

### print decision trail: record and read back (patch 7f, spec 29)
- `recordPrintDecision(pages?, copies?, colorContent?, wantsDuplex?, mediaSize?, mediaType?, quality?, printerIds?, submissionKey?)` -> `{ok, id, createdAt}`. Call it right before `submitPrintPlan`: it recomputes the decision from current state, then stores it with the inputs it used. The row is written once and never rewritten: the only write after that insert is `submissionKey` going from NULL to a value, exactly once, when the submission it belongs to really goes out. Nothing is ever deleted.
- `printDecisionHistory(limit?, printerId?)` -> `{ok, items:[{id, printerId, printerName, createdAt, submissionKey, confidence, needsJson, decisionJson, schemaVersion}]}`, newest first, limit capped at 200. Read-only.
- `needsJson` and `decisionJson` are stored as written (schemaVersion 1): missing values are `null`, never filled in later.

