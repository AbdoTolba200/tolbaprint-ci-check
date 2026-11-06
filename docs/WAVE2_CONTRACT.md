# Wave 2 Bridge Contract Deltas (design freeze for Agent C/Kotlin + Agent D/Flutter)

Base contract: `app/src/main/java/com/mtolba/printerhubpro/flutter/FlutterUiBridgeContract.kt` (44 methods) ↔ `flutter_ui/lib/src/bridge/tolba_bridge.dart`.
Both agents implement BOTH sides of the delta below; the lead verifies contract equality after the wave.

## New MethodChannel methods (name → request keys → response keys)
1. `renamePrinter` ← {printerId: String, newName: String} → {ok: Boolean, error?: String, printer?: printerMap}
   - Kotlin: PrinterRepository.renamePrinter(id, name) — updates `name` (and keep customName untouched semantics: rename updates display name; if customName was blank, set customName too so dedup doesn't lose it).
   - Dart: rename dialog in printer details menu + card menu.
2. `getDiscoveryHistory` ← {limit: Int (default 50)} → {records: [ {id, name, ip, method, discoveredAt, wasNew} ]} (from discovery_history table, newest first)
   - Kotlin: HistoryDao query + mapping. Dart: Discovery screen section "سجل الاكتشاف".
3. `setNotificationPrefs` ← {printerOffline: Boolean, paperOut: Boolean, tonerLow: Boolean, jobCompleted: Boolean} → {ok}
   - Kotlin: SettingsStore keys notifPrinterOffline/notifPaperOut/notifTonerLow/notifJobCompleted (defaults: printerOffline=false, others true-ish per current behavior: jobCompleted keeps existing eventNotificationsEnabled semantics — keep `eventNotificationsEnabled` as master switch, these are per-event gates ANDed with master).
   - Dart: Settings → Notifications section with 4 toggles.
4. `savePrinterPreset` ← {printerId: String, preset: {name, protocol?, paperSource?, copies?, orientation?, paperSize?, quality?, colorMode?, duplexMode?, mediaType?}} → {ok, presets}
5. `deletePrinterPreset` ← {printerId, presetName} → {ok, presets}
6. `applyPrinterPreset` ← {printerId, presetName} → {ok, adjusted: Boolean, adjustments: [String], preset} — validation via existing PresetValidator (R-PAPER-SIZE/R-SOURCE/R-COLOR/R-DUPLEX rules + R-UNKNOWN semantics).
   - Kotlin storage: DataStore key `printer_presets_<printerId>` = JSON array (no Room migration). Validator reused from printing/PresetValidator.kt.
   - Dart: Presets manager screen (create from current draft values on print_setup, list/apply/delete per printer) + entry points from printer details and print setup.
7. `aiSuggest` ← {printerId?: String, kind: "troubleshoot"|"suggest", message: String} → same shape as aiChat response
   - Kotlin: wire to existing AiService.suggest/troubleshoot with the same real snapshots used by aiChatWithPrinter (no fabricated data).
   - Dart: two action buttons/chips on AI assistant screen feeding chat history.
8. `stopDiscovery` (EXISTING) — new behavior: actually cancels in-flight scan; response {ok: Boolean, cancelled: Boolean}.
9. `submitPrintPlan` (EXISTING) — response EXTENDED with `plan`: {effective: {…final payload…}, honoring: [{option, state, source, reason}], limitations: [String], warnings: [String]} — exactly the CanonicalPrintPlan fields already computed in FlutterFrontendActivity.buildCanonicalPrintPlan; today they are computed then dropped.
10. `getWebServiceState` (EXISTING) — now includes `pairingCode` + `pairingExpiresAt` (Wave-1 Agent A adds Kotlin side) → Dart settings/web-service screen displays the code on-device.

## Discovery save-path validation (Kotlin, Agent C)
- In the Flutter save loop (FlutterFrontendActivity METHOD_START_DISCOVERY → repo.saveDiscoveredPrinter) and inside saveDiscoveredPrinter itself: reject devices where category=="Notice" OR ip is pseudo (10.255.x.y) OR ip=="0.0.0.0" — with a returned skipped count. Compose path: keep its existing filter.
- AndroidDiscoveryTools.toWifiDirectPrinter: remove fabricated `ippSupported = true` (set false + rawSupported false + healthSummary unchanged semantics). Wi-Fi Direct rows remain notices (non-printable) — honest.
- scanNow cancellation: add @Volatile cancel flag + `cancelDiscovery()` on PrinterRepository; probe loop checks between channels/hosts; METHOD_STOP_DISCOVERY calls it. Discovery UI Stop button already calls bridge stopDiscovery — verify Dart-side state reset (Agent D).

## Ink levels data path (Kotlin, Agent C)
- TruthfulStateEngine.applySnapshot / PrinterProfileEngine normalization: when Rust merge result contains consumable entries with real max+level (not sentinels), map to inkLevelsJson {"K":…,"C":…,"M":…,"Y":…} matching by consumable name keywords (black/cyan/magenta/yellow; toner/ink; waste/drum/maintenance EXCLUDED as today). Unknown colors stay -1. Unit test with a synthetic Rust merge JSON.

## Contract equality check (lead, post-wave)
grep METHOD_ count == 44 + 8 new = 52; every new METHOD handled in FlutterFrontendActivity; every new Dart wrapper has ≥1 UI call site or is covered by tests; flutter analyze clean.
