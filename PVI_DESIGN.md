# TolbaPrint — Printer Visual Intelligence (Wave 5) Design Contract

> Execution reference for the flagship feature. Static model knowledge lives in
> `app/src/main/assets/printer_models/model_profiles.json` (schema v1, 11 profiles, 59 components —
> seed shipped 2026-11-04). This document is the contract between Kotlin backend and Flutter UI.

## 1. Data flow

```
adaptive_probe (Rust)          → identity hints (vendor/model tokens, IPP make-and-model)
PrinterKnowledgeCatalog        → vendor + model alias match (existing)
model_profiles.json (NEW)      → per-model components: identity, colorHex, partNumber,
                                 optional approximate hotspots, dataQuality
Rust merge (SNMP+IPP+PJL)      → LIVE levels/states per component (the ONLY source of values)
OnlinePrinterIdentityResolver  → image URL for the exact model (existing DDG pipeline)
────────────────────────────────────────────────────────────────────────────────
getPrinterVisualProfile(printerId) → fused VisualProfile JSON to Flutter
```

Fusion rule: a component is shown when **profile knowledge OR live telemetry** knows it.
Level/status always come from telemetry; name/position/color come from the profile.
If a live consumable has no profile entry, it is still shown (list-only, telemetry-named).
If a profile component has no live telemetry, it renders with status = `NOT_REPORTED`.
**Never** fill level from the profile. The profile carries no numbers except static
capacities (capacitySheets / capacityPages) which are spec-sheet facts, clearly labeled.

## 2. Bridge contract — `getPrinterVisualProfile`

Channel: `com.mtolba.printerhubpro/flutter_bridge`. Args: `{ "printerId": String }`.
Response (all keys camelCase):

```jsonc
{
  "ok": true,
  "printerId": "...",
  "generatedAt": 1699000000000,          // epoch ms of fusion
  "image": {
    "localPath": "...|null",             // cached file (survives restart) - preferred
    "remoteUrl": "...|null",             // only if no cached copy yet
    "source": "official|trusted|user|representative|none",
    "matchConfidence": 0.0,              // model-match confidence, 0..1; null if unmatched
    "isVerifiedModel": false,            // true only for exact-model official image
    "isRepresentative": true,            // true for generic class render (UI must badge it)
    "label": "HP LaserJet Pro M404dn"    // caption shown under the image
  },
  "modelProfile": {
    "id": "hp-laserjet-pro-m404dn",
    "matched": true,
    "matchMethod": "alias|catalog|family",
    "layoutQuality": "approximate|none", // UI shows "موضع تقريبي" badge when approximate
    "dataQuality": "documented|regional|generic"
  },
  "components": [
    {
      "id": "toner-black",
      "type": "toner|ink|inkTank|drum|wasteToner|wasteInk|fuser|maintenanceKit|transferBelt|imagingUnit|developerUnit|tray|multipurposeTray|manualFeed|outputBin|adf|mediaRoll|ribbon|printhead",
      "name": "Black Toner",
      "colorChannel": "black|cyan|magenta|yellow|photoBlack|gray|lightCyan|lightMagenta|none",
      "colorHex": "#141414|null",
      "partNumber": "CF258A (58A) / CF258X (58X)|null",
      "hotspot": {"x": 0.5, "y": 0.42}|null,   // null → component LIST only (no fake dot)
      "dataQuality": "documented|regional|generic",
      "notes": "...|null",
      "live": {                              // ABSENT entirely when nothing was probed
        "status": "OK|LOW|EMPTY|UNKNOWN|NOT_REPORTED|UNSUPPORTED",
        "level": 62|null,                    // percent ONLY when the printer reported it
        "capacitySheets": 250|null,          // live-reported capacity wins over profile spec
        "source": "SNMP|IPP|PJL",
        "lastUpdated": 1699000000000
      }
    }
  ]
}
```

Failure: `{ "ok": false, "printerId": "...", "error": "..." }` — UI renders the generic
class render + whatever telemetry `getPrinters` already carries, never a blank crash.

## 3. Ink channels upgrade (backend prerequisite)

`inkLevelsJson` today is a fixed `{"K":-1,"C":-1,"M":-1,"Y":-1}` map (PrinterRepository.kt:662,4497)
— it cannot express Photo Black / Gray / Light Cyan / named consumables. Rust `merge.rs`
already produces rich `MergedConsumable { name, state, level_percent, source }`. Work items:

1. Kotlin: build `inkLevelsJson` v2 as `{"version":2,"channels":[{channel,colorChannel,level|sentinel(-1/-2/-3 as today),status,source}], "consumables":[{name,type,status,level|sentinel,source}]}` from the Rust merge payload. Keep writing the legacy K/C/M/Y keys alongside for one release (Compose/TestLab readers).
2. Rust already exposes consumables in its merge JSON — verify field names consumed by `TruthfulStateEngine.mergeFromRust` and pass them through instead of collapsing.
3. Never map sentinel -1/-2/-3 to 0 or 100 anywhere in the v2 builder.

## 4. Image resolution pipeline (priority order, spec §3.1 Phase 3)

1. **official** — exact-model image from vendor source (OnlinePrinterIdentityResolver hits DDG → vendor page → product image; keep existing `scoreResolution`).
2. **trusted** — exact-model image from a reputable non-vendor source.
3. **user** — user-picked photo (SAF), stored in app files dir; wins over 1-2 when set (explicitly user-verified).
4. **representative** — bundled generic class render keyed by `family` (laser mono MFP, inkjet MFP, ink tank, label thermal…), badged "صورة تمثيلية".

Persistence (Room v10, additive migration 9→10, real migration — no destructive fallback for this change):
`imageLocalPath TEXT`, `imageSource TEXT`, `imageMatchConfidence REAL`, `imageVerified INTEGER`,
`imageResolvedAt INTEGER`. Cache downloads to `filesDir/printer_images/<printerId>.<ext>` —
offline must always show the cached copy. Never present a near-model image as the model.

## 5. Flutter flagship screen (rebuild `printer_details_screen.dart`)

- Hero: identity block (image thumb, manufacturer, model, connection chip, IP, last update) + Refresh.
- Visual canvas: InteractiveViewer; image; hotspots + callout lines ONLY for components with
  `hotspot != null`; tap → component bottom sheet. Badge "موضع تقريبي" when layoutQuality=approximate.
- Component bottom sheet: name, icon/color swatch, status chip, level (real value or
  Unknown/Not Reported), unit/capacity, source, confidence?, lastUpdated, notes, partNumber,
  dataQuality badge; Advanced Mode reveals raw technical payload.
- Ink/toner section: per-channel cards (real colorHex), fill bars only for live-reported levels.
- Trays section: per-tray cards + mini tray diagram; fill only when live quantity known;
  states Paper Available / Empty (confirmed) / Unknown / Not Reported / Tray Open.
- Component list (for hotspot=null components) below the canvas — always visible, grouped.
- Everything reads from the cached profile (offline-safe); Refresh re-fuses in background.

## 6. Truthfulness gates (acceptance)

- No percent rendered unless a probe reported it; -1/-2/-3 → Unknown/Not Reported.
- No hotspot without profile position; layoutQuality=none → list-only (iR2425 seed).
- Representative image always badged; near-model images never shown as the model.
- dataQuality badges (documented/regional/generic) visible in the bottom sheet.
