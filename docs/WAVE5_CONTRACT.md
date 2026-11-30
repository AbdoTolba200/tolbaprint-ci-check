# Wave 5 Contract — Office Renderers & Image Workspace (Agent I)

## Constraints
- NO new heavy third-party dependencies. Office parsing uses built-in ZIP + XML streaming (org.xmlpull / javax.xml) — the same pattern as the existing DocxTextExtractor. Rendering targets android.graphics.pdf.PdfDocument via android.graphics.text / Paint layout (same as the framework text path).
- Fidelity is best-effort and HONESTLY documented per format (ledger + in-app "بدون تنسيق كامل" notice where applicable). Never claim full fidelity.

## O-1 DOCX structured rendering (upgrade DocxTextExtractor)
- New `printing/DocxRenderer.kt`: parse word/document.xml + styles.xml + numbering basics:
  - paragraphs w/ runs: bold/italic/underline/size/color/font-family (from run properties + style inheritance one level), alignment (jc), headings (pStyle Heading1..6 → size scale), lists (numPr bullet/number prefix), page breaks (w:br type=page), simple tables (w:tbl: rows/cells, cell borders as ruled lines, merged spans best-effort), embedded images (word/media/* via relationships r:embed → decode & draw inline, max page width), headers/footers (first-page text line, best-effort), margins from sect/pgMar.
  - Pagination: A4/Letter from sect pgSz (fallback A4), flow layout engine measuring text via Paint, page breaks honored.
- Output: printable PDF bytes (drawn into PdfDocument) replacing the plain-text path when renderer succeeds; fallback to legacy text path on parse failure (honest log + user note "تم استخدام تنسيق مبسّط").
- Supported-types gate updated: DOCX accepted by the picker MIME list too.
- Tests: build small fixture .docx in test resources (zip built in-test), assert heading sizes/bold/table rows/image extraction/pagination counts.

## O-2 XLSX renderer
- New `printing/XlsxRenderer.kt`: parse xl/workbook.xml (sheet names/ids) + xl/worksheets/sheetN.xml + sharedStrings:
  - Sheet selection (bridge passes selected sheet names), cell values (numbers/dates basic/strings/formula cached values via <v>), basic number formats, column widths for text truncation, grid rendering with ruled table, repeated header row per page option.
  - Print area (defined name _xlnm.Print_Table / Print_Area) honored when present; orientation/scaling from sheetPr/pageSetup (pageSetup orientation + fitToWidth scale) with UI overrides winning.
  - Rows→pages flow; row-repeat (print titles) best-effort.
- Tests: fixture .xlsx in-test; assert sheet parse, cell values, print-area bounds, page count.

## O-3 PPTX renderer
- New `printing/PptxRenderer.kt`: parse ppt/presentation.xml (slide size, sldIdLst) + slides/slideN.xml + rels + notes? (skip notes):
  - Text boxes (a:p/a:r runs with size/bold/color from a:rPr), simple shapes rendered as outlines/rect fills (a:prstGeom rect/roundRect/ellipse), slide background color fill if solid, images via rels.
  - One slide = one PDF page at slide aspect scaled to paper; selection + N-up handout via Wave-3 CompositionOptions(pagesPerSheet) on the slide-page output.
- Tests: fixture .pptx; assert slide count, text extraction/render markers.

## O-4 Image workspace
- Kotlin `printing/ImageComposer.kt` + session support:
  - rotate (90° steps, applied at compose), crop (rect fraction 0..1), fit/fill for page (fill = scale-to-cover + center-crop), brightness/contrast? NO — out of scope.
  - Multi-image session already lands in Wave 3 (documents list); images compose into PDF pages (one image/page, fit per user choice, paper size honored), quality = JPEG 92 encode for embedded bitmaps.
  - HEIC: attempt BitmapFactory decode (device codec) at pick time; decode failure → honest per-file error "جهازك لا يدعم فك ترميز HEIC" (no silent skip).
- Tests: compose math (rotation/crop/fit-fill geometry) unit tests; HEIC path guarded test on JVM = skipped-decode branch.

## O-5 TXT options
- Payload additions (bridge + models): txtFontSize: Int (default 12), txtFontFamily: String ("sans"|"serif"|"mono", default "sans"), txtEncoding: String ("utf-8"|"windows-1256"|"iso-8859-1", default "utf-8") — encoding used when reading bytes to text for framework path; margins already via Wave-3 composition.
- Tests: encoding decode path (windows-1256 Arabic sample), font size affects pagination.

## Bridge deltas (summary; Agent I implements both sides if Wave-4 D-side didn't already add generic paths)
- submitPrintPlan payload += per-doc {documentId, rotationDegrees?, cropRect?, fitMode?, sheetSelection? (xlsx), slideSelection? (pptx)} and txt options above.
- Unsupported-format gate (UnsupportedOfficeFormat.kt) narrows to truly-unsupported (remove xlsx/pptx once renderers ship; keep .doc/.odp/.ods/.odt/.rtf refusals honest).
