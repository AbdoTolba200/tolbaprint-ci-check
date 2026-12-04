# Area F status by spec row

Honest state per row after batch 6. "written, not compiled, not run" means no compiler or test runner has touched it. No row is closed.

| Row | State | Evidence |
|---|---|---|
| 0.1 | principle, no row-specific test possible | architecture statement; see 2.x tests and CI gates |
| 0.2 | principle, no row-specific test possible | architecture statement; see 2.x tests and CI gates |
| 0.3 | principle, no row-specific test possible | architecture statement; see 2.x tests and CI gates |
| 0.4 | partial | existing tests by name: TruthfulStateEngineInkLevelsTest, InkLevelsJsonV2Test, PrintSupplyForecastTest, PrintDecisionEngineTest (not read, not run) |
| 0.5 | partial | existing tests by name: TruthfulStateEngineInkLevelsTest, InkLevelsJsonV2Test, PrintSupplyForecastTest, PrintDecisionEngineTest (not read, not run) |
| 0.6 | written, not compiled, not run | Row2_1FlutterLauncherTest.row2_7_flutterCodeOpensNoSocketsOrHttpClients |
| 0.7 | principle, no row-specific test possible | architecture statement; see 2.x tests and CI gates |
| 2.1 | written, not compiled, not run | Row2_1FlutterLauncherTest.row2_1_theLauncherActivityIsFlutterFrontendActivity |
| 2.2 | not written | no test added; matrix notes name the files, nothing re-read |
| 2.3 | written, not compiled, not run | Row2_1FlutterLauncherTest.row2_7_flutterCodeOpensNoSocketsOrHttpClients |
| 2.4 | not written | no test added; matrix notes name the files, nothing re-read |
| 2.5 | not written | no test added; matrix notes name the files, nothing re-read |
| 2.6 | not written | no test added; matrix notes name the files, nothing re-read |
| 2.7 | written, not compiled, not run | Row2_1FlutterLauncherTest.row2_7_flutterCodeOpensNoSocketsOrHttpClients |
| 8.1 | partial, unchanged | docs/DOCUMENT_CONVERSION.md states what is text-only |
| 8.14 | not implemented | formatting-preserving conversion, slide preview and per-document options need an engine choice: docs/DOCUMENT_CONVERSION.md |
| 8.25 | not implemented | formatting-preserving conversion, slide preview and per-document options need an engine choice: docs/DOCUMENT_CONVERSION.md |
| 8.30 | not implemented | formatting-preserving conversion, slide preview and per-document options need an engine choice: docs/DOCUMENT_CONVERSION.md |
| 8.37 | not implemented | formatting-preserving conversion, slide preview and per-document options need an engine choice: docs/DOCUMENT_CONVERSION.md |
| 8.39 | not implemented | formatting-preserving conversion, slide preview and per-document options need an engine choice: docs/DOCUMENT_CONVERSION.md |
| 8.41 | not implemented | formatting-preserving conversion, slide preview and per-document options need an engine choice: docs/DOCUMENT_CONVERSION.md |
| 8.47 | requirements written | docs/DOCUMENT_CONVERSION.md lists the requirements; merging multiple files not implemented |
| 8.52 | not implemented | formatting-preserving conversion, slide preview and per-document options need an engine choice: docs/DOCUMENT_CONVERSION.md |
| 12.1 | not started | diagnostics screens live outside my files; not read |
| 12.2 | not started | diagnostics screens live outside my files; not read |
| 12.3 | not started | diagnostics screens live outside my files; not read |
| 12.4 | not started | diagnostics screens live outside my files; not read |
| 12.5 | not started | diagnostics screens live outside my files; not read |
| 13.1 | not started | AI assistant, not read |
| 13.2 | not started | AI assistant, not read |
| 13.3 | not started | AI assistant, not read |
| 13.4 | not started | AI assistant, not read |
| 16.1 | not started this batch | existing EslScanPlanTest, EslScanTransportTest, ScanPaperSizesTest, ScannerCapabilityProbeTest not run; camera-scan reorder/delete/crop gaps from the matrix remain |
| 16.2 | not started this batch | existing EslScanPlanTest, EslScanTransportTest, ScanPaperSizesTest, ScannerCapabilityProbeTest not run; camera-scan reorder/delete/crop gaps from the matrix remain |
| 16.3 | not started this batch | existing EslScanPlanTest, EslScanTransportTest, ScanPaperSizesTest, ScannerCapabilityProbeTest not run; camera-scan reorder/delete/crop gaps from the matrix remain |
| 17.1 | out of scope | V2 per docs/RELEASE_SCOPE.md |
| 23.1 | written, not compiled, not run | batches 3 and 5: release.yml, inspect-release-contents.sh, Row23_1NoCommittedSigningTest; keystore is the owner's |
| 24.1 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 24.2 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 24.13 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 24.17 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 24.20 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 24.32 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 24.33 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 24.34 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 24.35 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 24.36 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 24.37 | see docs/TEST_MATRIX.md | batch 5; 24.35 satisfied by nothing; 24.36 is a blank plan |
| 28.5 | instruction, not code | applies to how work is run |
| 28.6 | instruction, not code | limits are stated in docs/TEST_MATRIX.md, docs/ACCEPTANCE_HARNESS.md and docs/DOCUMENT_CONVERSION.md |
| 38.1 | partial | per-row tests below |
| 38.2 | not written | printer selection is Flutter UI; Row38_17 (batch 2) covers the controller |
| 38.3 | written, not compiled, not run | Row38_3CapabilityMatchingTest |
| 38.4 | written, not compiled, not run | Row38_4BusyPrinterTest |
| 38.5 | written, not compiled, not run | Row38_5TraySelectionTest (engine side); Row38_18 for manual re-verification |
| 38.6 | unchanged | PrintSupplyForecastTest by name; not run |
| 38.7 | not written | needs PageFacts and PrintJobNeedsBuilder read first |
| 38.8 | written, not compiled, not run | Row38_8ProgressSemanticsTest |
| 38.11 | not written | 38.11 and 38.12 need PrintRecoveryPlanner paths read; batch 2 Row38_19 covers confirmed-page recovery |
| 38.12 | not written | 38.11 and 38.12 need PrintRecoveryPlanner paths read; batch 2 Row38_19 covers confirmed-page recovery |
| 38.13 | written, not compiled, not run | Row38_13CrashRecoveryTest (JVM half); phone restart is hardware |
| 38.15 | written, not compiled, not run | Row38_15AuditabilityTest (in-memory record only) |
| 38.16 | batch 2 and 4 | Row38_16 to Row38_23; 38.23 satisfied by nothing |
| 38.17 | batch 2 and 4 | Row38_16 to Row38_23; 38.23 satisfied by nothing |
| 38.18 | batch 2 and 4 | Row38_16 to Row38_23; 38.23 satisfied by nothing |
| 38.19 | batch 2 and 4 | Row38_16 to Row38_23; 38.23 satisfied by nothing |
| 38.20 | batch 2 and 4 | Row38_16 to Row38_23; 38.23 satisfied by nothing |
| 38.21 | batch 2 and 4 | Row38_16 to Row38_23; 38.23 satisfied by nothing |
| 38.22 | batch 2 and 4 | Row38_16 to Row38_23; 38.23 satisfied by nothing |
| 38.23 | batch 2 and 4 | Row38_16 to Row38_23; 38.23 satisfied by nothing |
| 40.1 | written (document) | docs/RELEASE_SCOPE.md |
| 40.2 | written (document) | docs/RELEASE_SCOPE.md |
| 40.3 | written (document) | docs/RELEASE_SCOPE.md |
| 40.4 | written (document) | docs/RELEASE_SCOPE.md |
| 40.5 | written (document) | docs/RELEASE_SCOPE.md |
| 40.6 | written (document) | docs/RELEASE_SCOPE.md |
| 44.1 | written, not compiled, not run | Row44ThermalPrintTest |
| 44.2 | partial | Row44ThermalPrintTest covers the ZPL/EPL passthrough detection, label editor sizes and the ESC/POS byte builder (written, not compiled, not run). The full sentence also asks for ESC-POS over Bluetooth, USB and LAN port 9100: the delivery over each transport was not read or tested, so it is not claimed |
| 44.3 | written, not compiled, not run | Row44ThermalPrintTest |
| 44.4 | not run | needs two real devices; test is @Ignore |
| 48.1 | written (document) | docs/DONE_DEFINITION.md |
| 48.2 | written (document) | docs/DONE_DEFINITION.md |
| 48.3 | written (document) | docs/DONE_DEFINITION.md |
| 48.4 | this file | table is generated from the rows I worked; it is not enforced by a test |

## Batch 7 additions
- 38.7: Row38_7DocumentAnalysisTest. Written, not compiled, not run. Partial: no real multi-page file is opened.
- 38.11: Row38_11UncertainOriginalJobTest. Written, not compiled, not run. Partial: no live status query before classification (34.24).
- 38.12: Row38_12AlternativePrinterTest. Written, not compiled, not run. Partial: no real second make.
- 16.1-16.3, 12.1-12.5, 13.x: not started.
