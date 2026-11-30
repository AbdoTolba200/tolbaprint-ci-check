# Wave 4 Contract — External Intents Unification (Agent G) & Diagnostics/UX Sweep (Agent H)

## G-1 External intents → Flutter workspace (Kotlin + manifest)
- Route ACTION_SEND / ACTION_SEND_MULTIPLE / ACTION_VIEW (content|file) / QUICK_PRINT from `MainActivity` to `FlutterFrontendActivity`:
  - Preferred: move the intent-filters from `.MainActivity` to `.FlutterFrontendActivity` in AndroidManifest.xml (keep MainActivity reachable via its own launcher-disabled form OR keep a redirect activity). Decision frozen: MOVE the SEND/SEND_MULTIPLE/VIEW/NDEF filters to FlutterFrontendActivity; MainActivity keeps only its internal entry (no longer exported for share). QUICK_PRINT widget/shortcut targets switch to FlutterFrontendActivity with the same extra names.
  - FlutterFrontendActivity gains `handleIncomingIntent(intent)` in onCreate/onNewIntent: parse EXTRA_STREAM / EXTRA_STREAM list / data URI → `preparePrintSourceSession` (multi via the Wave-3 session model) → navigate to the preview section (setSection via prefs/bootstrap hint key "pendingExternalUris").
  - NFC deep link `tolbaprint://printer` handling moves with the filter (parse → save → navigate to printer details).
  - Legacy Compose MainActivity stays for the web-console "open printer web interface" and any deep links that specifically target screens (history/saved) — those open the Flutter equivalents instead where they exist; the "قريباً" placeholder screens (HISTORY/SAVED_PRINTERS/ADD_PRINTER) get removed from MainActivity's reachable set (they route to Flutter sections).
- Tests: Robolectric intent-parse tests (SEND single/multiple, VIEW, NFC link, QUICK_PRINT extra).

## G-2 Live diagnostics runner (Kotlin + Dart)
- New `diagnostics/DiagnosticsRunner.kt`: executes named tests sequentially per printer with per-test records {name, status(healthy|warning|critical|unknown), durationMs, detail, failureReason, timestamp}:
  reachability(tcpProbe) · ports(tcpProbe candidate set) · dns(resolve host) · ipp(getPrinterAttributes when endpoint supports) · snmp(probe when enabled) · pjl(probe when RAW) · raw(passive port evidence) · lpd(probe differential) · identity(analyzeIdentity) · capabilities(merge) · supplies(snmp) · trays(snmp). Each test independent, continue-on-failure, total budget ~30s.
- Persist run to diagnostics_history (existing table) with kind="LIVE_RUN".
- Bridge: `runDiagnostics` {printerId} → {tests: [...], overall: healthy|warning|critical|unknown, startedAt, durationMs}; Dart diagnostics screen gains "تشغيل فحص كامل" button rendering per-test rows (name/status/duration/reason) + keeps existing domain snapshot below.
- Unknown ≠ Critical preserved; classification reuses existing taxonomies.

## H-1/H-2 UX & settings sweep (Dart + small Kotlin)
- Remove/replace dead controls sweep (grep onPressed empty, placeholder screens).
- Web-interface open: printer details action "فتح واجهة الويب" → url_launcher? NO new dependency — use existing pattern: copy URL + toast OR open via Android intent ACTION_VIEW through a tiny bridge method `openUrl` {url} → Activity.startActivity(Intent.ACTION_VIEW, Uri). Implement `openUrl` bridge (Kotlin) + details menu item (Dart).
- Job retention: SettingsStore key jobRetentionDays (default 30, options 7/30/90/365); prune applied in repo init/monitor (delete print_jobs older than N days — reuse HistoryDao prune patterns); Settings UI dropdown; `METHOD_SAVE_APP_SETTINGS` already generic.
- Standalone routes: add "Capabilities"/"Supplies" as secondary destinations ONLY if trivial (they already exist as tabs — decision: skip standalone screens; record in ledger as satisfied-by-tabs).
