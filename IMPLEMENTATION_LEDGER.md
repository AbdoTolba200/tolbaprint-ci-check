# TolbaPrint — Implementation Requirements Ledger
**Baseline:** post-audit 2026-11-06 (git commit "Baseline: pre-implementation state"). Baseline tests (executed 2026-11-06, this machine): Rust cargo test 188/188 · Flutter flutter test 184/184 + analyze clean (2 info) · Kotlin :app:testDebugUnitTest 244/244.
**Statuses:** BASE = baseline classification from audit (VC/P/N/IN/B) → Final status: VERIFIED COMPLETE (impl+test evidence) / IMPLEMENTED — FIELD VALIDATION REQUIRED / BLOCKED — EXTERNAL INPUT REQUIRED / NOT COMPLETE.
**Waves:** W1 Security(A)+PrintPayload(B) · W2 DataPaths(C)+FlutterUX(D) · W3 PrintComposition(E)+PdfWorkspace(F) · W4 Intents/Notifications(G)+UI-wiring(H) · W5 Office/Image(I)+Regression · W6 Release(J).

## Wave 1 — P0 security & print correctness
| ID | Spec ref | Requirement | Base | Owner | Acceptance | Final |
|---|---|---|---|---|---|---|
| S-1 | §22 | Printer credentials encrypted (AndroidKeyStore AES-GCM), lazy migration of plaintext, no data loss | N | A | No plaintext password at rest after save path; legacy rows re-encrypt on write; unavailable-keystore fallback documented; unit tests | VERIFIED COMPLETE — CredentialVault.kt (injectable cipher, enc:v1), savePrinter boundary encryption, CredentialVaultTest 10 |
| S-2 | §22 | Exports/backups redact credentials; logs never print passwords | N | A | exportBackup JSON contains no decryptable/plaintext password; restore of legacy backup still works; tests | VERIFIED COMPLETE — toJson(includeSecrets=false) default + secretsRedacted marker + ExportRedactionTest 7 |
| S-3 | §22 | Backup/device-transfer exclusion (dataExtractionRules + fullBackupContent) | N | A | Manifest references rules XML; DB+sensitive prefs excluded; build succeeds | VERIFIED COMPLETE — data_extraction_rules.xml + backup_rules.xml + manifest attrs |
| S-4 | §22(add) | `/api/pair/start` never returns pairing code to unauthenticated callers; rate-limited; code shown on-device only | N | A | Unauthenticated pair/start response contains no secret; authorized flow still issues sessions; security tests | VERIFIED COMPLETE — endpoint returns rotation metadata only; 5/60s rate limit; diagnostics-trace leak closed; PairingSecurityTest 5 (real sockets); webconsole panel updated |
| S-5 | §25-1 | No destructive-migration shortcut; unknown migrations fail loudly, data preserved | P | A | fallbackToDestructiveMigration removed; 8→9 migration test still passes; rationale documented | VERIFIED COMPLETE — AppDatabase fail-loud policy + KDoc; AppDatabaseMigrationTest green |
| P-1 | §10 | RAW framing never declares PCL for PDF payloads; MIME-aware framing; binary integrity preserved | BROKEN | B | Wire test: PDF payload frame contains no `ENTER LANGUAGE=PCL`; text keeps PCL path; USB/BT share builder; exact-byte tests | VERIFIED COMPLETE — DocumentLanguage byte-sniff (%PDF- per ISO 32000-1), PDF/UNKNOWN get no language declaration, RawFramingTest 10 exact-byte tests; USB/BT inherit via shared builder |
| P-2 | §7,§10 | `orientation-requested` encoded in IPP job attributes (3=landscape/4=portrait per RFC 8011 mapping) | N | B | ipp_wire test asserts enum attr present when orientation set; absent when AUTO | VERIFIED COMPLETE — ipp.rs orientation_requested_enum (3/4, reverse omitted+note), wired through RustNetBridge+TransportOwnership+toIppJobOptions; ipp_wire tests |
| P-3 | §7 | `media-type` keyword transmitted in IPP when user selects non-auto | N | B | ipp_wire test asserts keyword; UI mapping in TransportOwnership; toIppJobOptions wired by lead | VERIFIED COMPLETE — PWG 5100.13 keyword mapping (stationery/photographic/labels/envelope/transparency/stationery-heavy), Auto→omit; lead integrated toIppJobOptions hop |
| P-4 | §10 | Collation semantics documented + enforced by construction (per-copy framed segments = collated output) | P | B | Ownership-matrix test updated with collation-by-construction assertion/comment | VERIFIED COMPLETE — TransportOwnership KDoc + PrintOwnershipMatrixTest assertion (3 segments/3 UEL/3×SET COPIES=1; IPP delegates per RFC 8011) |

## Wave 2 — data-path & UX integration
| ID | Spec ref | Requirement | Base | Owner | Acceptance | Final |
|---|---|---|---|---|---|---|
| I-1 | §3 | Notices/pseudo-IP never saved as printers; fabricated `ippSupported=true` removed from Wi-Fi Direct peers | N(broken) | C | Save path rejects category=Notice / non-routable addresses; Flutter test: list contains no pseudo-IP; P2P rows carry no protocol claims | |
| I-2 | §3 | `stopDiscovery` actually cancels an in-flight scan | N | C | Cancel flag propagates into scanNow loop; bridge returns cancelled status; widget test | |
| I-3 | §5.3 | SNMP per-consumable readings populate `inkLevelsJson` (K/C/M/Y) when real data exists; sentinels otherwise | N | C | Merge apply writes parsed consumables into inkLevelsJson; unit test with synthetic SNMP merge result; UI shows real values when present | |
| I-4 | §15 | Printer rename op + UI (details/card) | N | C+D | Bridge method + repo op + dialog; test | |
| I-5 | §3 | Discovery history visible (bridge + screen section) | P | C+D | getDiscoveryHistory bridge + UI list; dedup respected | |
| I-6 | §21 | Offline/paper-out/toner-low notifications + per-event notification toggles | P | C | Notification posting on monitor-cycle state transitions; SettingsStore per-event keys; UI toggles; tests | |
| U-1 | §7 | Presets: Flutter manager screen (create/save/apply/delete per printer) over existing columns+validator | P | D | New screen + bridge CRUD; validator applied on apply; widget tests | |
| U-2 | §13 | AI provider parity: Flutter exposes all 11 catalog providers | P | D | settings list == Kotlin catalog (11); test | |
| U-3 | §10 | Print confirmation displays enforced canonical plan (honoring/limitations/warnings), not the draft | P | C+D | submitPrintPlan response carries plan; confirm screen renders it; widget test | |
| U-4 | §13 | AI suggest/troubleshoot actions bridged & reachable | P | C+D | Bridge methods + chat-screen actions; real data snapshots; tests | |

## Wave 3 — print composition & PDF workspace
| ID | Spec ref | Requirement | Base | Owner | Acceptance | Final |
|---|---|---|---|---|---|---|
| A-1 | §7,add §2.2 | N-up 1/2/4/6/9/16 via software composition; ordering/portrait-landscape/spacing correct | N | E | Compositor unit tests produce expected page counts/geometry per n; plan field; UI gate; end-to-end filtered output | |
| A-2 | §7,add | Real margins setting (offset applied in composition); plan+UI | N | E | Test: margins applied to composed output geometry | |
| A-3 | add §2.2 | Watermark (text, position/opacity) rendered in composition | N | E | Test: watermark draw path; disabled by default; UI control | |
| A-4 | add | Odd/even-only + reverse order + custom order via page-list transform | N | E | Page transform tests; plan fields; UI | |
| A-5 | add | Booklet imposition (basic saddle-stitch ordering) | N | E | Ordering test (e.g. 8pp → [8,1,2,7…]); honest quality note | |
| A-6 | add | Borderless/poster: honest capability mapping or documented NOT COMPLETE | N | E | Ledger row with evidence either way | |
| F-1 | §9,add | PDF workspace: rotation (stored per page, applied to output) | N | F | Rotation honored in filtered/composed output; UI control; tests | |
| F-2 | §9 | Thumbnail memory cache (LruCache) in Flutter preview path; bounded | P | F | Cache hit path test; memory bound documented | |
| F-3 | add §1.3 | Multi-document session: import several, reorder, remove, per-doc & shared settings, total pages | N | F | Session model + picker multi-select + UI; E2E test with 2 PDFs | |
| F-4 | add | PDF merge & split (subset) via composition; reorder pages | N | F | Unit tests on produced page sequences | |

## Wave 4 — intents, diagnostics, notifications UI
| ID | Spec ref | Requirement | Base | Owner | Acceptance | Final |
|---|---|---|---|---|---|---|
| G-1 | §14 | External SEND/SEND_MULTIPLE/VIEW/QUICK_PRINT route into the Flutter workspace (legacy Compose demoted/removed from the path) | P | G | Manifest/intent routing to FlutterFrontendActivity; URIs enter document session; instrumented-style test (Robolectric) | |
| G-2 | §12 | Diagnostics: live per-test execution with name/status/duration/reason/timestamps; DNS + RAW + LPD tests added | P | G | Test runner produces per-test records; screen renders them; Unknown≠Critical preserved | |
| H-1 | §19 | Dead control sweep: every remaining no-op removed or implemented; web-interface open in Flutter; capabilities/supplies standalone routes if trivial | P | H | grep audits clean; tests | |
| H-2 | §20 | Job-retention setting + data management completeness | P | H | Retention key + pruning applied to print_jobs; setting UI; test | |

## Wave 5 — office/image formats
| ID | Spec ref | Requirement | Base | Owner | Acceptance | Final |
|---|---|---|---|---|---|---|
| O-1 | §8 | DOCX structured rendering (headings/paragraphs/tables/text styles → print PDF); fidelity limits documented | P | I | Renderer converts sample docs; layout preserved to documented extent; tests | |
| O-2 | §8 | XLSX rendering: sheets, selection, print area/orientation/scaling honored | N | I | Sheet parse+render tests; print path produces pages | |
| O-3 | §8 | PPTX rendering: slide preview/selection, basic layout preservation; N-up handout via A-1 | N | I | Slide render tests; honest fidelity note | |
| O-4 | §8 | Image workspace: crop/rotate/fit-fill/multi-image; HEIC honest device-codec handling | N | I | Compose/rotate tests; multi-image session prints | |
| O-5 | §8 | TXT options (font size/encoding/margins) | P | I | Options render into print path; tests | |

## Wave 6 — release
| ID | Spec ref | Requirement | Base | Owner | Acceptance | Final |
|---|---|---|---|---|---|---|
| R-1 | §23 | Release signing config via env/keystore.properties (no secrets committed); real signing requires owner key | N | J | Config wired + docs; BLOCKED-external-input row if no key provided | |
| R-2 | §23 | CI pipeline (GitHub Actions: analyze+tests+assembleDebug+bundleRelease w/ secrets placeholders) | N | J | Workflow file committed; local simulation documented | |
| R-3 | §24 | Full regression: cargo/gradle/flutter suites green after all waves; count deltas explained | — | J | Exact numbers recorded | |
| R-4 | §24 | Field-validation procedure + compatibility matrix (documented; physical execution requires hardware) | N | J | Procedure committed; BLOCKED rows listed | |
| R-5 | — | Final delivery report + ledger finalized with one honest status per requirement | — | J | Report delivered | |

## Standing rules for all agents
- Max 2 active agents (platform-enforced anyway). No file outside your assigned scope. Match existing code style (Arabic user-facing strings, existing naming).
- Every change ships with tests in the appropriate suite (Rust/Kotlin/Flutter) — all suites must stay green.
- No mocks, no fake success, no dead controls, no swallowed exceptions, no invented capability claims.
- Do not touch files owned by the other active agent. Leave precise integration TODOs for the lead instead.
- Record: changed files, exact commands run, test results.
