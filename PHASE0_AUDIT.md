# TolbaPrint — Phase 0 Repository Audit (2026-10-30)
Baseline audit per Master Spec §25 Phase 0 and §27 start-of-work reports. Evidence-based: every claim below is verified against the current code (multiple audit sessions 2026-10-25 → 2026-10-30, plus targeted greps today).

---

## 1. Architecture Map (actual, verified)

```
┌────────────────────────────── Android App ──────────────────────────────┐
│                                                                          │
│  FlutterFrontendActivity (MAIN/LAUNCHER)                                 │
│   └─ Flutter UI (flutter_ui/, Arabic RTL) ── MethodChannel flutter_bridge│
│        ├── Compose MainActivity (secondary: share/view intents, widget)  │
│        └── flutter_ui_web build → LAN console (LocalWebService :18737)   │
│                                                                          │
│  Service layer (shared by BOTH UIs — single source of truth)             │
│   ├── PrinterRepository (~3.6k lines: submission, dedup guards, tracking)│
│   ├── RuntimeCoreOrchestrator (probe merge) + TruthfulStateEngine        │
│   ├── JobTrackingEngine (in-memory) + IppJobStateMapper (pure, tested)   │
│   ├── SettingsStore (DataStore) + AppDatabase (Room v8, 2 entities)      │
│   └── Services: PrintTaskService, LiveStatusMonitorService               │
│                                                                          │
│  Rust engine (libprinter_core.so, 17 JNI exports via RustNetBridge)      │
│   ├── IPP 1.1: Print-Job, Get-Printer-Attributes, Get-Job-Attributes,    │
│   │            Cancel-Job — TLS verified vs webpki-roots (opt-out flag)  │
│   ├── SNMPv1 (BER), PJL, LPD, TCP probe/send, identity, merge.rs         │
│   └── Discovery helpers (ping sweep/port scan — Java side drives flows)  │
└──────────────────────────────────────────────────────────────────────────┘
```

Layer discipline: Flutter/Compose never speak protocols; Rust never owns app state. ✓ (matches spec §2)

## 2. Current Feature Matrix (implemented + verified)

| Area | Status | Evidence |
|---|---|---|
| Discovery: LAN subnet scan + protocol probe (safe: no IPP→9100/515) | ✅ | RustNetBridge, RuntimeCoreOrchestrator gate |
| Discovery: manual IP/host, saved/favorite/default printers, dedup guards | ✅ | PrinterRepository (4-layer dedup) |
| Discovery: USB / Bluetooth / NFC / Wi-Fi Direct settings | ✅ wired to logic files (3–4 each) — hardware verification pending |
| Discovery: **mDNS** | ⚠️ STUB (audit finding; NsdManager not implemented) |
| Identity: vendor/model/serial/firmware hints, catalog image URL + profile | ✅ | identity.rs + catalog columns + PrinterDetails UI |
| Capabilities: paper sizes/sources/qualities/color/duplex/resolutions/media | ✅ columns + Get-Printer-Attributes extraction; **Confidence per-attribute: partial** (capabilityTruth global only) |
| Supplies/Trays truthful mapping (no fake %, -1/-2/-3 = unknown) | ✅ snmp.rs map_tray_state + merge.rs (Phase 1 fix) |
| Visual printer intelligence: model image, catalog label, truth chips | ✅ Flutter printer_details; **interactive hotspots on device image: ✗** |
| Print engine: IPP/IPPS/RAW/LPD + protocol fallback + duplicate protection | ✅ PrinterRepository fallbackSequence + guards |
| Job lifecycle honesty: acceptance ≠ completion; Get-Job-Attributes polling 8s; truthful RFC-8011 mapping; Cancel-Job real | ✅ (Phases 2–3 done; cargo 62/62, Kotlin 36/36) |
| Documents: PDF (preview/page-select/range — LruCache, off-main-thread), images, TXT | ✅ PreviewScreen + PrintDocumentHelper |
| Documents: DOCX → plain text (truthful "بدون تنسيق" note), .doc refused honestly | ✅ DocxTextExtractor (7 tests) — **fidelity conversion: ✗** |
| Presets: per-printer defaults + preset name | ✅ columns; validation-on-capability-change: partial |
| Diagnostics: probe ladder + status details + diagnostics screen | ✅ TestLab/Diagnostics screens; **per-test history table: ✗** |
| AI service: 11 providers + health/explain/chat (backend ready) | ⚠️ **ZERO call sites from any UI — dead switch** |
| Android integration: share/view intents, QUICK_PRINT widget, deep links | ✅ manifest (aapt-verified) |
| Android **PrintService** (appear in system print dialog) | ❌ NOT IMPLEMENTED |
| Notifications: progress during tasks | ✅ PrintTaskService; **completion/offline/toner event channels: ✗** |
| Settings: DataStore + Flutter toggles (IPP polling/TLS/AI provider) | ✅; Compose has ~25 settings vs Flutter 8 (asymmetry) |
| Export/Import printers | ⚠️ Compose only |
| Scan center (eSCL/camera) | ❌ architecture placeholder only |
| Cost estimation | ❌ |
| Cloud/remote print | ❌ (spec: later stage) |
| Release: unsigned APKs (3 ABIs) built; **no keystore/AAB/CI** | ⚠️ |

Tests: Rust 62/62 · Kotlin 36/36 (audit-time) → **90/90** after waves 1–2 (mDNS +20, PrintService +13, plus 17 history + others) · flutter analyze 0 errors. Build provenance verified 3/3 ABIs (debug + release).

## 3. Missing Features Matrix (spec §25 phase → gap)

> UPDATED 2026-10-30 late evening — implementation waves landed after the initial audit. Remaining gaps listed first.

- **P3 Visual details**: interactive component hotspots on the device image ✗ (image + catalog label + truth chips done).
- **P5 Settings**: pages-per-sheet/margins/borderless/finishing (collate/staple/punch/booklet) ✗; preset re-validation → in flight (Phase 4/5 wave).
- **P6 Documents**: DOCX fidelity (real conversion — currently text-only with honest note) ✗.
- **P11**: Scan center ✗ · Cost estimation ✗ · Cloud ✗ (later phases per spec §17).
- **P12 Release**: signing/AAB/CI ✗ (owner must supply keystore); physical printer validation ✗ (owner will test on device).
- **Export/Import from Flutter** ✗ (Compose only).
- ~~P1 Data model~~ ✅ DONE: Room v9 + real MIGRATION_8_9 — job_events / supplies_history / diagnostics_history / discovery_history + HistoryDao + 30-day prune; migration SQL verified exact-match vs kapt schema (9/9). Runtime upgrade on a device still owner-verified.
- ~~P2 mDNS~~ ✅ DONE: real NsdManager channel (5 service types, cross-type merge, TXT→endpoint, cancellation-safe; discovery ≠ confirmation). OTA behavior owner-verified.
- ~~P9 PrintService~~ ✅ DONE: TolbaPrintPrintService — honest saved-printer listing (eligible/reachable only), truthful capabilities, spool→submitPrint→complete/fail; replaced an older non-honest implementation. Dialog visibility owner-verified.
- ~~P10 AI wiring~~ ✅ DONE: aiHealthCheck/aiExplainPrinter/aiChat bridge methods + AI Assistant screen (health state, printer-scoped explanation with confirmed/inferred/unknowns/recommendations/caution, chat with history). Dead switch eliminated.
- ~~P10 Notifications~~ ✅ DONE (job events): eventNotificationsEnabled setting + channels + truthful completed-vs-accepted wording; printer offline/toner alerts ⚠ still open (needs printer-state transition tracking).
- ~~P8 Flutter settings asymmetry~~ ✅ narrowed: 12 more backend-wired toggles in Flutter settings (SNMP/LAN/mDNS/vendor-fallback/ask-before-print/last-settings/recent-files/foreground/privacy-log/security-lock) + theme now persists via darkMode + dashboard stats row & empty states per §19.
- ~~P6 Office gating~~ ✅: XLSX/XLS/XLSM/PPTX/PPT/ODT/ODS/ODP/RTF refused with clear Arabic reasons (no silent garbage pages); TXT/PDF/images/DOCX→text supported.

## 4. Database Schema Review

- ~~Room v8, destructive fallback only~~ → **Room v9 with real MIGRATION_8_9** (additive only — job_events, supplies_history, diagnostics_history, discovery_history + indices), `HistoryDao` (insert/observe/getByPrinter/prune-30d), recording hooks in PrinterRepository (job transitions, diagnostics + supplies snapshots on saveResult=true, discovery dedupe 60s). Destructive fallback kept only as last-resort net for pre-8 dev installs. R1 mitigated.
- `printers`: 93 columns (identity/capabilities/truth/catalog/defaults/auth) — wide but functional; JSON columns hold snapshots; history now normalized in the new tables.
- `print_jobs`: 22 columns incl. truthful tracking fields; full lifecycle now recorded in job_events.

## 5. Risk Register (top items)

| # | Risk | Impact | Mitigation |
|---|---|---|---|
| R1 | Destructive migration fallback | User data loss on schema change | Add real migrations; narrow fallback |
| R2 | AI dead switch | Spec violation §13; user distrust | Wire real AI screen (Phase 10) or hide |
| R3 | mDNS stub | Missing Bonjour-only printers | NsdManager implementation (Phase 2) |
| R4 | In-memory job tracking | Process death freezes rows | Persist tracking (job_events) — Phase 1 |
| R5 | Emulator blocked (nested virt.) | No on-screen UI verification | Physical device testing (Phase 12) |
| R6 | No keystore | Release not installable | Owner-provided signing (Phase 12) |
| R7 | DOCX text-only | Fidelity loss vs spec §8 | Honest note now; conversion engine later |
| R8 | Unverified hardware claims | Overclaiming | All protocol evidence = automated tests only, labeled |

## 6. Implementation Plan (spec-ordered, reusing completed work)

Spec phases 7 (print engine) and parts of 1/2/4/5/8 are substantially DONE (see matrix). Remaining execution order:

1. **Phase 1 (NOW)**: Room v9 — job_events / supplies_history / diagnostics_history / discovery_history + DAOs + recording hooks (job lifecycle events from poller, supplies/tray/diagnostics snapshots on probe) + migration + tests.
2. **Phase 2**: real mDNS (NsdManager → DiscoveryCoreEngine), discovery history recording.
3. **Phase 10-pull-forward (user-facing honesty)**: AI Assistant screen wired to existing backend + Notification channels for job completion/offline/toner (uses job_events).
4. **Phase 4/5**: per-attribute capability confidence + preset re-validation.
5. **Phase 8**: empty states, hotspot visual details, settings consolidation into Flutter.
6. **Phase 9**: PrintService.
7. **Phase 6 remainder**: XLSX/PPTX honest gating + fidelity path decision.
8. **Phase 11/12**: scan architecture, cost estimation, signing/AAB/CI, physical QA.
