# Test matrix for spec rows 23.1, 24.x and 41.x

Written against branch consolidated-2026-12-02 (d36eb4b). Nothing here was compiled or run.
"Exists" means a file with that name is in the tree; I read the names and, for the rows
marked "read", the code. I did not read every test body and a file existing says nothing
about it passing. The earlier matrix line "test folders with no file and no function" is out
of date for this tree: the folders listed below contain files. It is still true that nothing
has run on a real printer.

Evidence tiers are those of `tools/printer-sim/TESTPLAN.md` (E0 plan, E1 compiles, E2 unit,
E3s in-process wire, E3h harness over sockets, E4 real printer). No row below is E4.

## Counts found in the tree

- Rust: `#[test]` in src: ipp.rs 58, ipp_extractor.rs 54, snmp.rs 24, merge.rs 18, protocol_detector.rs 10,
  adaptive_probe.rs 10, models.rs 10, label.rs 9, ppd_extractor.rs 9, plus smaller modules;
  identity.rs and pjl.rs have none in src. Integration files in native/printer_core/tests:
  ipp_wire, ipp_sim_test, printer_sim_wire, raw_wire, lpd_wire, protocol_detector_wire,
  adaptive_probe_wire, jni_export_contract.
- Kotlin: 237 files under app/src/test (JVM). app/src/androidTest did not exist before batch 2.
- Flutter: 68 files in flutter_ui/test. No flutter_ui/integration_test directory.
- Simulator: tools/printer-sim (Python, 26 scenarios), tools/sim (emulator step files, 15 files in steps/,
  fake_adb mock), native/printer_core/tests/support/ipp_sim.rs (Rust fixture).

## 23.1 release build

| Item | State |
|---|---|
| Debug APK | built by ci.yml (`assembleDebug`); not run by me |
| Release APK, ABI splits | app/build.gradle release block and `splits.abi`; `.github/workflows/apk-size.yml` is added and would fail above 40 MiB, but has never run in CI: not enforced |
| AAB | no workflow builds it: there is no release.yml in the tree. Not written |
| Release signing | env-driven in app/build.gradle (TOLBAPRINT_KEYSTORE_PASSWORD, TOLBAPRINT_KEY_ALIAS, TOLBAPRINT_KEY_PASSWORD are the three names Row23_1 checks). No release pipeline exists and no keystore decision has been made: that is the owner's. Nothing signs a release |
| No fake keystore, no fixed signing data | `Row23_1NoCommittedSigningTest` (JVM): no .jks/.keystore/.p12/.pfx in the repo, no literal signing values in app/build.gradle. Written, not run |
| Versioning | versionCode 6, versionName "3.0-final", hand-edited in app/build.gradle. No automatic bump |
| Size and contents (Flutter, Rust, native libs) | `scripts/inspect-release-contents.sh` lists .so files, flutter_assets bytes, largest entries, and fails if libprinter_core.so, libflutter.so or flutter_assets are missing. Written, not run. No size has been measured |

Status of 23.1: partly written, not run. No release workflow, no signing pipeline; blocked on the owner for the keystore decision.

## 24.1 / 24.2 Rust tests

| Topic in the spec | Where it is (exists, not run) | Gap |
|---|---|---|
| IPP | ipp.rs (58 tests), tests/ipp_wire.rs, ipp_sim_test.rs, printer_sim_wire.rs | |
| SNMP | snmp.rs (24, includes `a_cut_short_walk_does_not_invent_the_rows_it_never_saw`) | no Rust test file drives the Python SNMP simulator |
| PJL | capabilities/pjl_extractor.rs (7), tests/protocol_detector_wire.rs | pjl.rs has no tests of its own |
| Printer identity | no `#[test]` in identity.rs; Kotlin side has DiscoveryIdentityMergeTest, MacOuiTableTest | Rust identity tests not found |
| Capability parsing | capabilities/ipp_extractor.rs (54), http_extractor, ppd_extractor, snmp_extractor | |
| Supplies and tray mapping | snmp.rs (tray and consumable mappers), models.rs | |
| Status aggregation | merge.rs (18) | |
| Job submission | tests/ipp_wire.rs, raw_wire.rs, lpd_wire.rs | |
| Error handling | ipp_wire (refused, dropped, slow response), raw_wire (refused port), adaptive_probe_wire (closed, sleeping) | |

## 24.13 / 24.17 Kotlin tests

| Topic | Where | Gap |
|---|---|---|
| MethodChannel | app/src/test/.../flutter/BridgeErrorCodesTest, PrintSubmitResultsTest, UndoCodeCrossCheckTest, ProbeHostAddressSupportTest | no test drives a real MethodChannel call |
| PrintService | printing/PrintServiceMappingTest, PrintServicePlanConsistencyTest; `Row24_34ExternalIntakeTest` (androidTest) checks the declaration | binding by the real framework not tested |
| Document intents | network/SharedLinkParserTest, UrlPrintFetcherTest, `Row24_34ExternalIntakeTest` | |
| Notifications | repo/PrinterAlertTransitionsTest | no test posts or reads a real notification |
| USB / Bluetooth | none found by name or content grep in app/src/test | not implemented as tests |
| NFC | printing/NfcTagRowTest | tag read on a device not tested |
| Lifecycle | core/JobLifecycleCancelTest (job lifecycle, not Android Lifecycle) | no Android lifecycle test |
| Permissions | no test named for it | not implemented as tests |

## 24.20 Flutter widget tests

Exists by file name: navigation (navigation_destinations_test), printer details and capability
rendering (capabilities_panel_state_test, capabilities_panel_i18n_test, printer_visual_panel_test,
pvi_screen_test), print settings (print_presets_test, print_flow_test), document preview
(preview_known_state_test), page selection (interrupted_page_selection_test), jobs
(lost_waiting_jobs_test), settings (settings_cluster_test), design system (design_system_test,
which matched a dark-theme grep). Grep found 20 files that use an Arabic locale or RTL direction.
Not found: a test file for empty states by name, and a test that renders both light and dark
themes on every screen. State management: no dedicated test found by name.

## 24.32 full journey

Pieces exist; the chain does not.

- Discovery to capabilities to send to status, on a simulated device over real sockets:
  tests/printer_sim_wire.rs (`a_real_print_job_is_accepted_and_the_device_logs_it`, with polling to completed).
- Through the UI on an emulator: tools/sim/steps (healthy.sh, file-preview.sh, print-options.sh, queue-duplicate.sh,
  recovery-after-kill.sh and others) driven by `tools/sim/drive-app.sh`; per tools/sim/COVERAGE.md none of the batch 2
  steps has been run.
- No single test runs discovery, model identification, capabilities, image, supplies, document pick, preview,
  page selection, settings, send, result in one path. Not implemented. Status: not run.

## 24.34 external app through the Android Print Framework

`Row24_34ExternalIntakeTest` (androidTest, emulator): SEND and VIEW for application/pdf resolve to the
app, the print service is declared with BIND_PRINT_SERVICE. Written, not run. The test that a document
from another app prints is `@Ignore`d and needs a device and a printer.

## 24.35 "Universal"

Satisfied by nothing. The claim needs printers of different makes, and no printer of any make has been
tested. Do not use the word until the 24.36 table has real rows.

## 24.36 / 24.37 physical test plan (a plan, no results)

Fill one row per real printer. A blank result stays "not tested".

| Make | Class (color laser / mono laser / inkjet / MFP) | Model | Firmware | Protocols seen | Discovery | Identify | Capabilities | Supplies | Trays | Print | Date | Result |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| HP | | | | | | | | | | | | not tested |
| Canon | | | | | | | | | | | | not tested |
| Epson | | | | | | | | | | | | not tested |
| Brother | | | | | | | | | | | | not tested |
| Kyocera | | | | | | | | | | | | not tested |
| Xerox | | | | | | | | | | | | not tested |

Coverage rule: at least one row per make and at least one printer of each class before anyone writes
"Universal". The acceptance-criteria list that follows 24.37 in the spec (the 19 "must prove" lines,
the Print Pipeline Reliability section, and the extra verification list) is owned by the rows
38.x/B0 harness and the print-engine builders; this file adds no result for any of those lines.

## 41 printer simulator and fixtures

| Row | What the spec asks | What exists | Gap |
|---|---|---|---|
| 41.1 / 41.2 | test protocols and errors without a device | tools/printer-sim (Python: IPP, SNMP v1/v2c/v3, LPD, RAW, mDNS, 26 scenarios), tests/support/ipp_sim.rs, tools/sim mock | the earlier line "no SNMP simulator" is wrong for the tree: tools/printer-sim/tolbaprint_sim/snmp.py exists. What is true: no Rust test drives it |
| 41.3 | fake IPP and SNMP servers inside Rust tests, recorded real-device responses as reference files, pcap for failures | fake IPP server in Rust (support/ipp_sim.rs); Python sim over sockets from printer_sim_wire.rs | recorded real-device responses: none (no real device was ever captured). pcap files: none. SNMP server in Rust tests: none |
| 41.4 | six mandatory cases | see below | see below |
| 41.5 | full journey in CI with no printer | printer-sim.yml has `wire`, `emulator-smoke`, `scenarios` jobs; the `scenarios` job is red until step files exist | per tools/sim/COVERAGE.md the UI steps were never run, so the journey is not proven in CI |

41.4 cases:

| Case | Where |
|---|---|
| Printer without IPP | scenarios `lpd-only`, `raw-no-pjl` (tools/printer-sim) |
| Open port, no protocol | scenario `answers-nothing` (silent on 631, 515, 9100, SNMP); tests/protocol_detector_wire.rs `silent_port_receives_no_pjl_and_no_ipp_post` |
| Partial SNMP reply | unit only: snmp.rs `a_cut_short_walk_does_not_invent_the_rows_it_never_saw`. The Python SNMP sim has modes answer, silent, closed: no truncated-reply mode. Not implemented in the simulator |
| Expired TLS certificate | not implemented. Only a self-signed cert exists (scenario `self-signed-tls`, tests/support/tls, valid 10 years). An expired cert would need a new fixture |
| Disconnect during send | scenarios `disappears-mid-job`, Rust sim `drop-mid-job`; tests ipp_sim_test `connection_drops_mid_job`, ipp_wire `dropped_response_after_full_request_body_is_uncertain` |
| Job accepted, no paper confirmation | partly: scenario `jobs-held` holds jobs; no scenario accepts a job and then reports nothing about output. Printing from the app always ends "accepted", never "printed", which is covered by the 38.22 and Progress Semantics tests |

## What would close the gaps (not done)

1. A truncated-reply mode in the Python SNMP simulator plus a Rust wire test using it.
2. An expired-certificate fixture and a TLS refusal test beside the self-signed one.
3. Capture real Get-Printer-Attributes, Device ID and SNMP walks from at least one real printer into
   native/printer_core/tests/fixtures and test the parsers against them.
4. Run printer-sim.yml and read the `scenarios` job red lines before trusting any UI step.
5. Fill the 24.36 table on real printers.
