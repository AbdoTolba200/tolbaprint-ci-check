# Wave 3 Contract Freeze — Print Composition (Agent E) & PDF Workspace (Agent F)

## A. Canonical print-plan additions (Agent E owns Kotlin plan fields; Flutter gating lands in Wave 4 H)
New fields on the print payload/canonical plan (Kotlin `printing/PrintFlowModels.kt` PrintPayload + `CanonicalPrintPlan` passthrough; Dart side mirrors in `flutter_ui/lib/src/bridge/tolba_bridge.dart` submit payload map):
- `pagesPerSheet: Int` (1|2|4|6|9|16; default 1)
- `pageOrder: String` ("normal"|"odd"|"even"|"reverse"; default "normal")
- `watermarkText: String` ("" = off), `watermarkStyle: String` ("diagonal"|"horizontal", default "diagonal"), `watermarkOpacity: Float` (0.05..0.5, default 0.18)
- `marginsMode: String` ("none"|"normal"|"narrow"|"wide"|"custom", default "normal" — replaces the dead hardcoded "Normal"), `customMarginMm: Float` (default 10f, used only when custom)
- `booklet: Boolean` (default false; requires pagesPerSheet==2 layout semantics + imposition ordering)
Implementation rule: N-up/booklet/watermark/margins/pageOrder are SOFTWARE composition (Kotlin PDF pipeline) — they must be applied in the composed PDF, never sent as IPP attributes except where IPP has a real attribute (`print-scaling` stays; do NOT invent number-up IPP attrs).
Composition entry point (Agent F shares this): extend `util/PrintDocumentHelper.kt` with
  `createComposedPrintFile(context, sourceUriOrBytes, options: CompositionOptions): ComposedOutput`
  where `CompositionOptions(pages: List<Int> /*ordered, 1-based*/, pagesPerSheet, booklet, watermark…, marginsMode, customMarginMm, rotationByPage: Map<Int,Int>)` and `ComposedOutput(file, pageCount, composed: Boolean)`.
  - n>1: render source pages (RENDER_MODE_FOR_PRINT) into n-up grid cells on A4/Letter sheet (orientation auto: landscape for 2-up side-by-side; keep page aspect, fit-in-cell, center, uniform gutters, blank cell for exhausted pages).
  - booklet: impose for saddle-stitch (last,first,second,second-last…), each imposed sheet holds 2 logical pages rotated 90° when landscape sheet chosen; document honestly in output meta that duplex long-edge is required for correct booklet folding (set plan duplex suggestion, not silent override).
  - watermark: drawn on each composed page via PdfDocument Canvas with the given opacity/rotation.
  - margins: content drawn into inset rect (white margin), never scales up beyond fit.
  - pageOrder: transform the ordered page list before composition (odd/even/reverse).
  - Quality: composition is rasterizing for PDF sources — keep a per-page scale target ≥ 2.0x device density, cap bitmap memory; document trade-off in code + docs (vector-preserving path = future pdfium-based work, honest ledger note).
  - Memory: reuse a single PdfDocument; recycle bitmaps; max concurrent bitmaps bounded (e.g. pagesPerSheet+1).

## B. PDF workspace additions (Agent F)
Session model (Kotlin `FlutterFrontendActivity.kt` PrintSourceSession extension + Dart):
- `printSourceSession` gains `documents: List<DocumentEntry>` (id, uri, name, kind, pageCount, selectedPages, rotationByPage) replacing the single-doc fields **additively**: keep legacy single-doc getters working during migration (deprecated wrappers delegate to documents[0]).
- New/changed bridge methods:
  - `pickPrintSource` — add `multi: true` request flag → returns {documents: [...]} (uses EXTRA_ALLOW_MULTIPLE when multi=true; images/PDF only for multi).
  - `addDocuments` ← {uris: [String]} → {documents} (session append; validates kind).
  - `removeDocument` ← {documentId} → {documents, totalPages}.
  - `moveDocument` ← {documentId, toIndex} → {documents}.
  - `setDocumentSelection` ← {documentId, selectedPages:[Int]} → {documents} (per-doc page selection).
  - `setPageRotation` ← {documentId, pageIndex, degrees: 0|90|180|270} → {documents, previewUrl?} — rotation applied at render/compose time (F-1), NOT by mutating the PDF.
  - `getPreviewPageImage` ← extended {documentId, pageIndex, maxWidth} → same image payload.
  - `submitPrintPlan` — payload gains `documents: [{id, selectedPages, rotation}]`; single-doc path unchanged shape for compatibility.
- Preview memory cache (F-2): LruCache keyed (documentId, pageIndex, widthBucket) with ≤ 32MB byte budget in the Kotlin host; thumbnails served from cache before re-render.
- Merge (F-4): `merged=true` option in submit → composed output concatenates selected pages of all documents in session order (via CompositionOptions per-doc pass, one PdfDocument).
- Rotation UI (Dart, minimal): rotate button on preview page card cycling 90° steps; shows current angle badge.
- Multi-doc UI (Dart, minimal): document strip (chips) above preview thumbnails with add/remove/reorder (drag handle or up/down buttons — simple, accessible); total page count = Σ selected pages; per-doc selection preserved when switching chips.

## C. Non-goals this wave (honest ledger rows)
- Vector-preserving PDF manipulation (no pdfium native dependency added this wave).
- Annotations/text-search on PDF (PdfRenderer cannot extract text) → stays NOT COMPLETE with evidence.
- PPTX/DOCX/XLSX renderers → Wave 5 (Agent I).
- Flutter advanced-settings UI for the new options → Wave 4 (Agent H) with the gating rules already fixed here.

## D. Cross-agent rules
- Agent E owns: PrintDocumentHelper composition core + PrintFlowModels/TransportOwnership plan fields + Kotlin tests. May read but NOT edit FlutterFrontendActivity session code; expose CompositionOptions as the only seam.
- Agent F owns: PrintSourceSession/FlutterFrontendActivity bridge surface + preview cache + Dart bridge + preview screen UI + tests. Uses CompositionOptions from E via the frozen signature above (if E hasn't landed the file yet, F codes against this contract and marks compile-dependency TODO for the lead).
- Lead integrates the seam post-wave and runs the full regression.
