# PRINTSERVICE_ICON_REPORT — TolbaPrint as a System Print Service + Official App Icon

Date: 2026-11-05. Scope: `app/src/main/java/com/mtolba/printerhubpro/service/**`, `app/src/main/res/**`,
`AndroidManifest.xml`, `tools/*.ps1`. Verified: `:app:processDebugResources`,
`:app:compileDebugKotlin`, `:app:testDebugUnitTest` → **BUILD SUCCESSFUL — 244 tests, 0 failures, 0 errors** (22 suites).

## 1. PrintService audit (Mission A)

The service was already substantially implemented (Phase 9). This pass **audited it against the
ownership matrix in RELIABILITY_REPORT.md row 5b, verified every honesty rule, fixed the test
suite so it compiles and passes, and made the icon pipeline reproducible**. No production-behavior
regressions were found; no changes to read-only territory (`PrinterRepository`, `printing/**`,
`native/**`) were needed — the service consumes only existing public APIs
(`repo.printers` Flow, `db.printerDao().getAllOnce()/getById`, `buildCanonicalPlanForPrintService`,
`submitCanonicalPrintPlan`).

### Verified implementation (already present, unchanged)

| Requirement | Where |
|---|---|
| Destinations via `PrinterDiscoverySession` (`addPrinters`/`removePrinters`; framework has no `updatePrinters` — adding an already-added printer updates it) | `TolbaPrintPrintService.kt:72-74` (session), `:415-443` (diff → framework) |
| Real printer names, never the app name (customName > discovered name > ip) | `PrintServiceMapping.kt:119-121` `displayPrinterName`, used by `toSessionSnapshot` `:206-234`; tested in `PrinterSessionSnapshotTest.kt:63-93` |
| Freshness: repo `printers` Flow (Room observeAll) → 500 ms debounce + conflate + distinctUntilChanged → diff into session | `TolbaPrintPrintService.kt:238-251` `observePrinterSnapshots`, `:384-404` observation loop |
| Diff add/update/remove (last-wins dedupe, blank ids dropped) | `PrinterSessionModel.kt:47-85` `PrinterSessionDiffer.diff` |
| Honest availability: offline/unreachable/never-verified → `UNAVAILABLE`; stale `lastSeen` (> 10 min) → `UNAVAILABLE` even if truth tokens claim online; verified → `IDLE`/`BUSY`; `ACTIVE` never fabricated | `PrintServiceMapping.kt:144-158` `sessionPrinterStatusToken`, `:128-135` `isLastSeenStale`, `:277-285` `printerStatusToken` |
| Capabilities only from persisted snapshot (`supportedPaperSizes/ColorModes/DuplexModes/Resolutions`); COLOR only for explicit token (AUTO ≠ proof); documented minimal fallback (A4+Letter, 300 DPI, mono) | `PrintServiceMapping.kt:237-270`; framework conversion `TolbaPrintPrintService.kt:254-313` `toFrameworkPrinter` |
| Inclusion: every saved non-ignored printer with a usable name is exposed (offline ones greyed out, not hidden) | `PrintServiceMapping.kt:98-113` `includePrinterInSession` |
| Branding: service `android:label` = `@string/print_service_label` = **TolbaPrint** (`values/strings.xml:8`; Arabic: "خدمة طباعة TolbaPrint"); service `android:icon` = `@mipmap/ic_launcher` = the NEW icon | `AndroidManifest.xml:59-71`, `:64` |
| Settings activity: `tolbaprint_printservice.xml` meta-data declares `settingsActivity`/`addPrintersActivity`/`advancedPrintOptionsActivity` = `com.mtolba.printerhubpro.MainActivity` (exists in manifest, exported) — kept, no dishonest omission | `app/src/main/res/xml/tolbaprint_printservice.xml` |
| Disabled/unbound gracefully: session `onDestroy` cancels Flow collection and clears `lastOffered`; service `onDestroy` cancels `ioScope`; framework discards advertised printers when the service is disabled/unbound | `TolbaPrintPrintService.kt:84-87`, `:375-381` |
| Printing from external apps: spool → temp PDF → `buildCanonicalPlanForPrintService` → `submitCanonicalPrintPlan`; dialog attributes (color/duplex/media) mapped by `PrintServiceMapping.mapFramework*` | `TolbaPrintPrintService.kt:95-174` `handleQueuedJob` |
| Ownership matrix row 5b aligned: **copies owner = TolbaPrint transport**, `copies = clampCopies(printJob.info.copies)` (`TolbaPrintPrintService.kt:142`); **page-range owner = framework spool** (already laid out) — plan normalized with `pageRangeText = "All"` inside `buildCanonicalPlanForPrintService` (`PrinterRepository.kt:1856`, read-only, verified). Note: the mission paraphrase "framework spooler owns copies" matches matrix row 5a (in-app `ANDROID_FRAMEWORK` path); row 5b (this PrintService) is implemented exactly as the normative matrix specifies. | see RELIABILITY_REPORT.md §1 rows 5a/5b |
| "Discovered + saved printers": no live scan in the session by design — every printer TolbaPrint discovers ends up saved in the repository, which the session observes (documented in `TolbaPrintPrintService.kt:325-343`) | — |

`LiveStatusMonitorService` needed **no changes**: printer state changes land in Room and surface
through `repo.printers`, which the discovery session already observes.

### Fixed this session (test suite was red — never ran green before)

- `app/src/test/java/com/mtolba/printerhubpro/service/PrinterSessionSnapshotTest.kt` — `onlinePrinter`
  helper was missing the `modelHint` parameter (compile error); added and forwarded to `PrinterDevice`.
- `app/src/test/java/com/mtolba/printerhubpro/service/PrinterSessionDifferTest.kt`:
  - missing `import org.junit.Assert.assertFalse` (compile error);
  - 3 failing tests were **test-data bugs, not production bugs**: the offline scenarios left
    `reachabilityTruth = "REACHABLE"` (helper default), so the truthful status correctly stayed `IDLE`
    (a reachable host is honestly idle) and the differ saw no change. Fixed by modeling genuinely
    offline printers (`UNREACHABLE` + `OFFLINE` + `lastPingOk=false`);
  - `duplicate ids…` asserted dedupe on the 1:1 `snapshotList` map instead of on the differ — the
    dedupe happens inside `PrinterSessionDiffer.diff` (last one wins); assertion corrected.

## 2. Icon resource map (Mission B)

Source: `C:\Users\Administrator\Downloads\أيقونة طابعة ثلاثية الأبعاد نيون.png` — 1254×1254, 24bpp RGB
(opaque; edge average sampled `#FDFDFD`). Regenerated deterministically with
`tools/resize_launcher_icons.ps1` (PowerShell System.Drawing, HighQualityBicubic; kept outside `app/`),
audited by `tools/audit_launcher_icons.ps1` → **AUDIT FAILURES: 0**. No `.webp` collisions existed
(none found; the script removes any on future runs).

| Resource | mdpi | hdpi | xhdpi | xxhdpi | xxxhdpi |
|---|---|---|---|---|---|
| `ic_launcher.png` (full-bleed) | 48 | 72 | 96 | 144 | 192 |
| `ic_launcher_round.png` | 48 | 72 | 96 | 144 | 192 |
| `ic_launcher_foreground.png` (108 dp canvas, artwork ≈62 % centered) | 108 | 162 | 216 | 324 | 432 |

Adaptive (API 26+; minSdk is 24, so the PNGs above cover 24–25): `mipmap-anydpi-v26/ic_launcher.xml`
and `ic_launcher_round.xml` → `<background @color/ic_launcher_background>` + `<foreground
@mipmap/ic_launcher_foreground>`. Background `#FDFDFD` in `values/colors.xml:41` — sampled from the
PNG edge (`#FDFDFD` average, `#FCFCFC` corner). The icon is opaque with its own background; no
transparency conversion was attempted.

Manifest wiring verified: app `android:icon="@mipmap/ic_launcher"` + `android:roundIcon="@mipmap/ic_launcher_round"`
(`AndroidManifest.xml:27-28`); print service `android:icon="@mipmap/ic_launcher"` (`:64`).

Branding asset: `app/src/main/assets/branding/tolbaprint_logo.png` already existed and is
**checksum-identical** to the source (sha256 `8c6c20ef…7a17cc` both) — kept unmodified, original
1254 px PNG unmodified.

## 3. Test results tail

```
> Task :app:testDebugUnitTest
BUILD SUCCESSFUL in 25s
suites=22 tests=244 failures=0 errors=0
> Task :app:compileDebugKotlin   BUILD SUCCESSFUL in 30s
> Task :app:processDebugResources  BUILD SUCCESSFUL in 11m 6s
```

New/fixed suites feeding this total: `service/PrinterSessionDifferTest` (13), `PrinterSessionSnapshotTest` (18),
`PrintServiceMappingTest` (14), `PrintServicePlanConsistencyTest` (+ `IppJobStateMapperEvidence` 3).

## 4. NOT TESTED (honest)

No device/emulator was run in this pass. Everything below is compile/unit-test verified only:

1. **Real external-app print dialog** (needs a physical device/emulator). Manual steps:
   1. `gradlew :app:assembleDebug -x buildRustCore`, install the APK on an API 24+ device.
   2. Device **Settings → Printing (Connected devices / Printing) → TolbaPrint** → enable. Expect the
      TolbaPrint entry (icon = new neon printer icon, label "TolbaPrint"); tapping its gear opens the app.
   3. Open **Chrome → ⋮ → Print** (or any PDF reader's Print): saved TolbaPrint printers appear under the
      **TolbaPrint** provider header with their **real names**; offline/unreachable saved printers are
      visible but **greyed out (UNAVAILABLE)**; verified-online ones are selectable (IDLE/BUSY).
   4. Select a verified printer, set **2 copies** and a page range (e.g. 2-3), print a 4-page PDF:
      expect the spool to contain the framework-laid-out pages (range applied once by the framework) and
      the transport to apply 2 copies (IPP `copies` attribute / PJL framing) — 4 sheets for a 2-page range.
   5. While the dialog is open, add/remove/rename a printer in TolbaPrint (or wait for a state change):
      the destination list updates within ≈0.5 s (debounced diff) with no duplicates or stale entries.
   6. Turn TolbaPrint **off** in Settings → Printing: every TolbaPrint destination disappears from other
      apps' dialogs; re-enabling restores them.
2. **Adaptive icon rendering** (mask shape, circle/round variants, themed icons on OEM launchers) —
   needs a real launcher; only resource wiring + dimensions are verified.
3. **Real-hardware copies honoring** from the PrintService path (IPP attribute on a real printer,
   `@PJL SET COPIES=1` framing on real RAW/USB/BT hardware) — inherited NOT-TESTED from
   RELIABILITY_REPORT.md §7; the 2-copies manual E2E above is the exact device step.
4. Live color/duplex option behavior in the dialog for an UNAVAILABLE printer (framework disables the
   whole destination; capability matrix for it is built but never offered — not device-verified).

---

# ICON V2 — full launcher icon pipeline rebuild (2026-11-05)

The user **rejected** the ICON V1 pipeline: its adaptive foreground canvas was filled with the white
edge color sampled from the source margins (`#FDFDFD`), producing an unintended white background, and
the artwork was padded/scaled-down instead of being used full-bleed. V2 rebuilds everything from the
source artwork `C:\Users\Administrator\Downloads\أيقونة طابعة ثلاثية الأبعاد نيون.png`
(1254×1254, 24bpp) via a working copy at `tools/icon_work/src_icon.png` (ASCII name; Arabic path kept
out of PowerShell).

## 1. Source analysis (measured, not assumed)

LockBits pixel scans (`tools/icon_v2_analyze.ps1`, `tools/icon_v2_edge.ps1`):

- Squircle artwork bounds: **x[61..1183], y[69..1193] → 1123×1125** (essentially square).
- Neutral gray drop shadow below y≈1194 (runs to y≈1244) — excluded from every crop.
- Edge transitions verified at mid rows/cols (white → saturated blue/purple within 1–2 px).
- Foreground subject (printer + wifi arcs + paper + CMY sheet) content bbox: **x[278..940], y[180..900]**;
  swirls are decorative and cross the cutout edges, so they are faded by the feather (no hard seams).

## 2. Layer map

| Layer | Source region | Technique |
|---|---|---|
| Legacy `ic_launcher.png` | squircle crop (full-bleed, **no** white margins) | flood-fill white-margin removal from all border seeds (tol. min≥236 or neutral-light), 3 px edge decontamination (light blend pixels pushed semi-transparent), 2×3×3 alpha box blur, 32bpp ARGB |
| Legacy `ic_launcher_round.png` | same master | + analytic circle mask (radius = w/2, 1.4 px AA ramp) multiplied into alpha |
| Adaptive background `ic_launcher_background.png` | generated | per-pixel diagonal gradient **#078EFA (top-leading) → #AD89EB (bottom-trailing)** + subtle deeper-blue radial glow (#045BD2-ish, exp falloff, ≤30%) behind center; fills canvas edge-to-edge, zero white |
| Adaptive foreground `ic_launcher_foreground.png` | cutout crop (278−72, 180−72) size 806×864 | scaled so core content max radial = **33% of canvas (66% diameter, inside the 72dp visible circle)**, centered; rounded-rect feather mask (radius 14%, **fade band = 72 px source margin ≈ 10% edge fade**), swirl fragments fade out, content bbox stays alpha=1 |
| Monochrome `ic_launcher_monochrome.png` | same geometry as foreground | luminance-based alpha: `a=(lum−40)/215`, RGB forced white; dark body → transparent, bright paper/wifi/stripes → opaque (API 33 Themed Icons) |

## 3. Files written / replaced

- `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/`: `ic_launcher.png` (48/72/96/144/192),
  `ic_launcher_round.png` (same sizes), `ic_launcher_background.png` + `ic_launcher_foreground.png` +
  `ic_launcher_monochrome.png` (108/162/216/324/432). No `.webp` collisions existed; generator deletes
  any if they appear.
- `mipmap-anydpi-v26/ic_launcher.xml` + `ic_launcher_round.xml`: `<background @mipmap/ic_launcher_background>`,
  `<foreground @mipmap/ic_launcher_foreground>`, **new `<monochrome @mipmap/ic_launcher_monochrome>`**
  (ignored below API 33 — fine with minSdk 24).
- `values/colors.xml`: `ic_launcher_background` fallback **#FDFDFD → #1E6FF2** (mid-gradient tone, no white).
- `AndroidManifest.xml`: unchanged — already `android:icon="@mipmap/ic_launcher"`,
  `roundIcon="@mipmap/ic_launcher_round"`, service icon `@mipmap/ic_launcher` (verified by audit).
- `flutter_ui/.android/app/src/main/res/mipmap-{mdpi..xxxhdpi}/ic_launcher.png` (+`ic_launcher_round.png`):
  new squares copied over the default Flutter icon.
- Previews (512 px, deliverables for user inspection): `docs/icon_previews/preview_circle.png`,
  `preview_rounded.png` (r=16%), `preview_squircle.png` (superellipse n=5), `preview_themed.png`
  (monochrome over gradient), `preview_legacy.png` — all mask composites of bg+fg over the central
  72/108 viewport.
- Scripts: `tools/icon_v2_analyze.ps1`, `tools/icon_v2_edge.ps1`, `tools/icon_v2_probe.ps1`,
  `tools/icon_v2_generate.ps1`, `tools/audit_icons_v2.ps1`; scratch in `tools/icon_work/`.

## 4. Audit (tools/audit_icons_v2.ps1)

10 sections, all green: legacy dims/32bpp/corner transparency/white-ring scan; background
**zero** pure-white pixels + saturated corners; foreground corner alpha=0 + core radial ≈66%
diameter (35.4→36.2 px @48, 142.4 px @432) + nothing opaque beyond central 78%; monochrome
white-purity + safe-zone radial; XML background/foreground/monochrome wiring; non-white color
fallback; manifest refs; no webp; 5 previews @512; 5 flutter_ui densities. Tail:

```
ok  : ic_launcher_round.xml background+foreground+monochrome wired
ok  : ic_launcher_background color #1E6FF2
ok  : manifest icon/roundIcon refs verified
ok  : no ic_launcher*.webp in res
ok  : preview preview_legacy.png 512px
ok  : flutter_ui mipmap-mdpi 48px
AUDIT V2 FAILURES: 0  WARNINGS: 0
```

Builds: `:app:processDebugResources -x buildRustCore` → **BUILD SUCCESSFUL**;
`:app:compileDebugKotlin -x buildRustCore` → **BUILD SUCCESSFUL**.

## 5. NOT TESTED (honest)

Resource wiring, dimensions and pixel properties are machine-verified; **on-device launcher rendering
is not** (needs the phone/emulator — none attached in this pass):

1. Actual mask rendering per launcher (Pixel circle, Samsung squircle, OEM rounded squares) and
   per-density scaling of the legacy squares on real devices.
2. Themed/monochrome icon tinting on an API 33+ launcher (tag ignored below 33 by design).
3. Pre-launcher density selection on the physical phone.
   Manual check: `gradlew :app:assembleDebug -x buildRustCore` → install → verify home/app drawer
   icon (no white edges, printer artwork visible in all four mask shapes), long-press → themed icon
   appears (Android 13+), Settings → Printing → TolbaPrint header icon, and
   `flutter_ui/.android` module standalone run shows the same icon. Compare against
   `docs/icon_previews/*.png`.

## ICON V2.1 seam fix (2026-11-05, refinement round)

The V2 previews showed a faint rectangular seam around the foreground cutout: the artwork interior
(deep navy + swirls) is darker than the flat brand gradient, so the feathered crop edge stayed
perceptible. Fixes in `tools/icon_v2_generate.ps1`, everything regenerated:

1. **Background now locally matches the artwork.** The squircle interior (white/shadow-free art
   master, corners composited over the gradient) is binned down to 24 px and bilinearly upscaled back
   to full canvas (deterministic LockBits area-average + bilinear — a huge, seam-free blur; replaces a
   GDI+ chained-resize path that intermittently threw "Parameter is not valid"). That field is blended
   **70% over the unchanged #078EFA→#AD89EB brand gradient** (brand feel kept, edge hues matched:
   deep blue center, cyan/pink glow hints). Background still has **zero** pure-white pixels.
2. **Foreground feather widened 72 → 176 source px** (~10% → ~17% of the crop; the safe-zone-mandated
   content scale makes 176 px the widest band that keeps the wifi tip fully opaque — the tip sits
   176 px from the canvas top). The enlarged cutout crop now reaches outside the squircle, so it gets
   its own white/shadow flood removal (min≥165 & near-neutral, stronger lightness decontamination).
   Safe-zone scale re-tuned 0.330 → 0.312 radial fraction (content max diameter ≈ 69–71% of canvas,
   still inside the 66–72% band; the earlier 0.320 setting hit exactly 72.0% at mdpi after pixel
   rounding).
3. All 5 densities regenerated (legacy squares byte-path unchanged), all 5 previews regenerated,
   `tools/audit_icons_v2.ps1` re-run: **AUDIT V2 FAILURES: 0 WARNINGS: 0** (foreground core radial
   69.0–70.7% diameter across densities; background zero-white; corner alpha clean).
4. `:app:processDebugResources -x buildRustCore` → **BUILD SUCCESSFUL** (14m 23s).
