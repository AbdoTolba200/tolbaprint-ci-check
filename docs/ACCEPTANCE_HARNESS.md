# Device acceptance harness (spec 38.16-38.23)

One instrumented test class per clause under
`app/src/androidTest/java/com/mtolba/printerhubpro/acceptance/`, each named for its row.
Every class has a hermetic part that runs on any emulator against the real classes, and -
where the clause is about hardware - a hardware part marked `@Ignore` with the device
requirement named in the annotation. A test that needs hardware is written, not run, until
someone un-ignores it on that hardware.

Current status of every row below: see the generated matrix page. This document describes the
harness, not its state, and a status sentence here would be wrong within a day.

## What runs, and what a green build covers

CI runs `:app:testDebugUnitTest`, which is the JVM suite. It does not run `androidTest`: there is
no `connectedAndroidTest` step and no emulator job. So a green build means the JVM suite is green
and nothing more, and no row whose only evidence is an `androidTest` can become verified by waiting.

Nine of the eighteen `@Test` methods here are hardware-only and carry an `@Ignore` naming the device
requirement. They close when the owner runs them on his own phone, and they are listed here so a
missing verification reads as "not run yet" rather than as a gap nobody noticed:
`aDocumentFromAnotherAppPrintsThroughTheFramework` (24.34),
`flutterKotlinAndRustShareOneIdAfterARealPrint` (38.16),
`tappingADiscoveredPrinterTransitionsTheUiOnHardware` (38.17),
`realPrinterTraysAreRecordedWithTheirSourceAndGuarded` (38.18),
`aRealInterruptedJobResumesWithoutReprintingConfirmedPages` (38.19),
`aRealJobReportsStateAtCopyAndPageLevel` (38.20),
`conversionGateMatchesTheActualDevice` (38.21),
`aRealRawJobNeverClaimsPrinterEvidence` (38.22),
`acceptanceMatrixRunsOnTheNamedDeviceSet` (38.23).

The other nine need the Android framework but not hardware, so they are candidates for Robolectric
in the existing JVM CI: the three 24.34 entry-point and permission assertions, 38.16's
`oneTraceIdTiesTrackingEngineToRoomJobRowAndStateLog`, 38.17's
`selectingAPrinterReallyTransitionsTheSetupState`, 38.18's
`manualTrayIsChosenAgainstDocumentedConstraints`, 38.21's
`conversionIsNamedAndAnnouncedBeforeItHappens`, and 38.22's
`plaintextTransportsAreShownAsPlaintextWithTheReason` and
`deliveryWithoutPrinterEvidenceIsShownAsUnconfirmedNeverPrinted`. Moving them is not done yet.

Skip survey: 3 Dart `skip:` and 24 Kotlin `@Ignore` against roughly 4,090 test methods. Under one
percent, so the rule is "check the annotation", not "distrust the tests" - but they cluster in the
rows most likely to be claimed done, which is where a false closed would hide.

## 38.16 - unified job identity and state log across Flutter, Kotlin and Rust

Test: `Row38_16UnifiedJobIdentityTest`.
Hermetic part: one trace id passing `TraceIdRules` ties `JobTrackingEngine` to the Room
`print_jobs` row and the persisted `job_events` state log.
Hardware observation: print a 2-page PDF from the Flutter UI on a real IPP printer. The
newest `print_jobs` row's `traceId` is the id on every `job_events` row for that job and
appears in the submit-path checkpoint journal (`files/job_checkpoints.json`). One id, three
layers, no parallel numbering.

## 38.17 - a real transition on printer selection

Test: `Row38_17SelectionTransitionTest`.
Hermetic part: `PrintFlowController.selectPrinter` moves the setup state to the chosen
printer (recomputed capability state), follows a second selection, and clears on null.
Hardware observation: on a physical device with a discovered printer, tap the printer card.
The setup screen opens for that printer, showing its live capabilities; backing out and
tapping another printer switches the screen's content. A dead tap or stale content fails.

## 38.18 - tray and settings chosen against documented constraints

Test: `Row38_18TrayConstraintsTest`.
Hermetic part: `PaperSelectionGuard.verifyManualTray` accepts a tray whose declared size and
type match the job, refuses a declared mismatch with `TRAY_SIZE_MISMATCH`, and refuses a tray
the printer never reported with `TRAY_UNKNOWN`.
Hardware observation: on a printer that declares two trays with different paper sizes (its
own web page or spec sheet is the documentation), the setup screen offers exactly those
trays; picking the tray whose declared size contradicts the job blocks the send with the
named reason before any bytes move.

## 38.19 - confirmed vs unconfirmed after a fault, no reprint of the confirmed

Test: `Row38_19FaultConfirmedPagesTest` (hardware, androidTest) and `Row38_19ConfirmedPagesPlannerTest` (JVM, src/test; PrinterSnapshot is internal to the module).
Hermetic part: `PrintRecoveryPlanner.plan` with a complete job-bound record (pages 0-2
CONFIRMED, 3-4 SUBMITTED, 5 NOT_STARTED) puts only page 5 in the resend set, keeps the
confirmed out of it, reports the submitted pages as unknown with `duplicateRisk`, and leaves
the decision to the user.
Hardware observation: print 6 pages, cut printer power mid-job, restore it, reopen the app.
The journal shows the job as uncertain with a cause; the offered resume contains only pages
the printer never confirmed; the reprinted stack contains no duplicate of a confirmed page.

## 38.20 - copy state at copy and page level

Test: `Row38_20CopyPageStateTest` (hardware, androidTest) and `Row38_20CopyPageStatePlannerTest` (JVM, src/test).
Hermetic part: `JobProgress` unit arithmetic (2 copies x 3 pages = 6 units; copy/page
round-trip; uncertain = submitted minus confirmed; remaining = total minus confirmed) and
per-copy accounting in the recovery planner (copy 0 complete, copy 1 untouched, resend only
copy 1).
Hardware observation: print 2 copies of a 3-page document on a printer with page-level IPP
reporting. The job screen advances at copy and page granularity (copy 2 page 1 of 3), not
one blurred percentage; an interruption at copy 2 resumes copy 2 only.

## 38.21 - automatic conversion only under user policy

Test: `Row38_21AutoConversionPolicyTest`.
Hermetic part: a HEIC photo classifies as NEEDS_CONVERSION carrying the exact conversion
note; the API-26 requirement is named and reported unmet below it; `FormatClaims` never
claims a format whole that loses something.
Hardware observation: pick a HEIC photo on a physical device. Before committing, the confirm
screen shows the conversion note (quality loss, EXIF removed, not an identical copy); on a
device below API 26 without a decoder the requirement is named instead of failing mid-print.
Conversion runs only after the user commits with that note in view.

## 38.22 - protocol limits documented and shown

Test: `Row38_22ProtocolLimitsShownTest`.
Hermetic part: a RAW-only preview resolves with `transportEncrypted == false` and the
decision carries `ONLY_OFFERED`; a transport-delivered estimate stays `UNKNOWN` (flagged as
an estimate), never `COMPLETED`.
Hardware observation: print the same page to a RAW-9100-only printer and to an IPP printer.
The IPP job reaches a printer-evidenced state; the RAW job shows "result unconfirmed" and
its stored row never carries printer-evidenced completion.

## 38.23 - tested on multiple real devices

Test: `Row38_23RealDeviceMatrixTest` (every test `@Ignore`; there is no emulator half).
**38.23 is satisfied by nothing until something prints on a real printer.** Those are the
words, and the doc does not soften them.

Named device set (to be filled when the devices exist; a named set is part of the clause):

| # | Device | Role | Named? |
|---|---|---|---|
| 1 | (printer, vendor A, IPP-capable) | discovery, identity, IPP job-state rows | not yet |
| 2 | (printer, vendor B, different vendor; RAW-9100 acceptable) | plaintext-transport and unconfirmed-delivery rows | not yet |
| 3 | (physical Android phone, mid-range) | performance-budget measurements (spec 47.2) | not yet |

Scenario list per device: the hardware observations of 38.16-38.22 above, then the spec 47.2
measurement commands in `docs/PERFORMANCE_BUDGET.md`. Each run appends one row per target to
the 47.5 report table with device model, Android version, date, measured value, pass/fail.

Gate: the un-ignored test refuses to pass unless the device holds at least two recorded
printers and at least one job reached a printer-evidenced completed state.
