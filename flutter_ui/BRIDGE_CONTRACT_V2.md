# TolbaPrint Bridge Contract V2 (2026-11-04)

Single source of truth for the Wave-1 wiring work. Both the Kotlin agent and the Dart agent implement EXACTLY this. The Flutter Visual Profile contract is PVI_DESIGN.md §2 (repo root) — this file adds method names and payload fixes only.

Channel (unchanged): MethodChannel `com.mtolba.printerhubpro/flutter_bridge`, EventChannel `com.mtolba.printerhubpro/events`.

## 1. Payload fixes (Kotlin side, no new methods)

- **M1 language persistence**: `setUiPrefs` persists `languageCode` (SharedPreferences `flutter_ui_prefs`), `uiPrefsSnapshot` returns `languageCode` (`"ar"|"en"`). Flutter `AppSettingsVm.fromMap` must read it and must NOT reset to `'ar'` when absent (keep last value).
- **M2 recommendedAction / statusHint**: `FlutterUiBridgeMapper.printerSummary` produces `recommendedAction` (non-empty string when there is a actionable condition, empty otherwise) and `statusHint` for every printer, derived from the SAME truth data used by `LocalWebServiceBackend` smartRecommendation (truth enums, inkLevelsJson sentinels, trayStatusJson, lastSeen staleness, responseTimeMs). Empty string = no alert (do NOT synthesize).
- **M3 discovery stages**: `getDiscoveryState` result gains `stages: [ {id, label, state, detail, deviceCount} ]` where `state ∈ pending|running|completed|failed|skipped`. Stages reflect the REAL scanNow pipeline (subnet scan, mDNS, wifi-direct, bluetooth, usb, adaptive hardening, identity enrichment). After completion every stage is completed/failed/skipped with deviceCount; never emit fabricated "running" ticks for a synchronous scan.
- **M5 canRetry parity**: the `jobs_update` EventChannel payload must run the same `mapJobsWithRetryEligibility` used by the poll path.
- **M6 web service hydration**: `settingsSnapshot` and `getBootstrap` include `webService: {enabled, running, url, port}` (from LocalWebServiceBackend state). Dart hydrates WebServiceVm from it in native mode too.
- **isFavorite / isDefault / lastSeenMs / recommendedAction already flow in printerSummary** — verify `isFavorite`,`isDefault` are present and true from Room flags.

## 2. New MethodChannel methods (name → args → result)

All results use `ok: Boolean` + payload, or `ok:false, error: String` (English stable code, e.g. `"PRINTER_NOT_FOUND"`). Kotlin reuses existing PrinterRepository public functions — no repository rewrites.

| Method | Args | Result | Kotlin source |
|---|---|---|---|
| `saveManualPrinter` | `{name, host, port?, protocol?, notes?}` | `{ok, printer}` (printerSummary shape) | build minimal PrinterDevice → `repo.saveDiscoveredPrinter(...)` so identity/profile enrichment runs |
| `deletePrinter` | `{printerId}` | `{ok}` | `repo.deletePrinter` |
| `toggleFavorite` | `{printerId}` | `{ok, isFavorite}` | `repo.toggleFavorite` |
| `setDefaultPrinter` | `{printerId}` | `{ok}` | `repo.setDefaultPrinter` |
| `rescanPrinter` | `{printerId}` | `{ok, printer}` | `repo.rescanPrinter` |
| `printTestPage` | `{printerId}` | `{ok, jobId?, message}` | `repo.printTestPage` |
| `deleteJob` | `{jobId}` | `{ok}` | `repo.deleteJob` |
| `clearJobs` | `{}` | `{ok, deleted}` | `repo.clearJobs` |
| `exportData` | `{kind: printersJson\|jobsCsv\|jobsJson\|jobsHtml\|backup}` | `{ok, path}` — writes under `context.getExternalFilesDir("exports")` (fall back cacheDir), then fire ACTION_SEND share sheet if a FileProvider exists in the manifest; otherwise just return path | repo export functions with a `Uri.fromFile(file)` |
| `importData` | `{kind: printersJson\|backup}` | `{ok, importedPrinters, importedJobs?}` — SAF ACTION_OPEN_DOCUMENT via `startActivityForResult` | `repo.importPrintersJson` / `repo.restoreBackup` |
| `saveAiApiKey` | `{apiKey}` | `{ok}` | `repo.saveAiApiKey` |
| `clearAiApiKey` | `{}` | `{ok}` | `repo.clearAiApiKey` |
| `getAiKeyStatus` | `{}` | `{ok, hasKey, maskedPreview?, providerId}` | `repo.hasAiApiKey/aiMaskedKeyPreview` + settings |
| `setWebServiceEnabled` | `{enabled}` | `{ok, webService}` | `repo.saveSettings(mapOf("localWebServiceEnabled" to enabled))` + start/stop |
| `getWebServiceState` | `{}` | `{ok, webService}` | backend state |
| `stopDiscovery` | `{}` | `{ok}` | existing handler (keep; Dart now actually calls it to reset UI state) |
| `getPrinterVisualProfile` | `{printerId}` | PVI_DESIGN.md §2 JSON — see §3 below | new code in flutter/ package |

## 3. Visual Profile implementation notes (Kotlin)

- New file(s) under `app/src/main/java/com/mtolba/printerhubpro/flutter/` (e.g. `PrinterVisualProfileBuilder.kt`, `ModelProfilesCatalog.kt`). DO NOT touch PrinterRepository, Models.kt, AppDatabase, or Rust.
- Load `assets/printer_models/model_profiles.json` (11 profiles / 59 components) with a tolerant parser; match printer → profile via PrinterKnowledgeCatalog bestModelMatch/aliases; `matchMethod: alias|catalog|family`, `layoutQuality` from profile.
- Fuse components: profile knowledge (name/type/colorHex/hotspot/partNumber/dataQuality) + live telemetry (inkLevelsJson channels, trayStatusJson, consumables truth) per PVI_DESIGN fusion rule. Live block absent entirely when nothing probed. Never fill levels from profile. Sentinels -1/-2/-3 stay UNKNOWN/NOT_REPORTED.
- Image: use catalogImageUrl / resolver URL; download once to `filesDir/printer_images/<printerId>.<ext>` (6s timeout, size guard); persist registry in SharedPreferences `pvi_image_registry` as JSON `{printerId: {path, source, matchConfidence, isVerifiedModel, resolvedAt}}`; offline → registry/cache wins; `source: official|trusted|user|representative|none`. If no confirmed image: `image.source = "none"`, `remoteUrl` may still carry the candidate.
- Response keys exactly per PVI_DESIGN §2 (`ok, printerId, generatedAt, image{...}, modelProfile{...}, components[...].live{...}`). Failure: `{ok:false, printerId, error}`.

## 4. Dart side additions (tolba_bridge.dart + app_models.dart)

- Client methods for every method in §2 with typed VMs; new `VisualProfileVm` aligned to §3 keys (existing Pvi VMs in app_models.dart may be reshaped — they are currently unreferenced).
- Remove synthetic "Selected X" alert injection in `selectPrinter` (tolba_bridge.dart:561-574).
- `printerById` returns `null` on unknown id (no silent `printers.first`); callers handle null.
- Web mapper `_printerFromWebMap` maps `inkLevelsJson`, `trayStatusJson`, `isFavorite`, `isDefault`, `recommendedAction` when present.
- Alerts derivation: use `recommendedAction` for ALL printers (drop the first-6 cap); map alert severity from condition type.
- `AppSettingsVm` gains `webService` + `languageCode` persistence semantics (M1).
- Discovery VMs parse `stages` (M3).

## 5. Ownership boundaries (no file conflicts)

- **Kotlin agent**: `app/src/main/java/com/mtolba/printerhubpro/flutter/**`, `app/src/main/AndroidManifest.xml` (only if FileProvider must be added), new assets loader files. Never: Rust, PrinterRepository, Models.kt, MainActivity, Compose UI.
- **Dart bridge agent**: `flutter_ui/lib/src/bridge/tolba_bridge.dart`, `flutter_ui/lib/src/models/app_models.dart`, tests for both.
- **Design agent**: `flutter_ui/lib/src/theme/**`, `flutter_ui/lib/src/widgets/{premium_widgets,metric_card,status_chip,section_header,timeline_card,diagnostic_row}.dart`, `flutter_ui/lib/l10n/*.arb`. Additive widget APIs only.
- **Screen agents**: own only their cluster's screen files (assigned individually); `printer_visual_panel.dart` + `supplies_panel.dart` + `printer_card.dart` belong to their screen agents.

## 6. Rules

- Honest data only: no fabricated percentages, no -1→0, no 100% defaults, no fake progress. `Unknown`/`Not Reported` are first-class display states.
- Arabic is the primary UX language; English must stay coherent. Arabic copy quality is part of acceptance.
- Do not rename existing channel methods or existing VM field names consumed by current screens.
- Windows environment; verify with `cmd //c "gradlew.bat :app:compileDebugKotlin"` (repo root) and `flutter analyze` / `flutter test` (flutter_ui dir).
