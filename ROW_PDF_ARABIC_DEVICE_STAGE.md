# PDF Arabic: what CI proves and what the device stage must prove

Both PDF renderers (article and branded test page) now take the bundled OFL Cairo
face instead of the system default, and a missing asset is a packaging error
rather than a silent fallback.

CI proves: the font is packaged with its licence, both callers pass it, every
text paint in the test-page renderer uses it, the file carries a `cmap` with
Arabic coverage, and a real native canvas renders Arabic with that face into
`arabic-render-sample.png` (artifact `arabic-render-review`).

CI cannot prove the PDF container. `android.graphics.pdf.PdfDocument` cannot be
instantiated under Robolectric (`startPage` throws "document is closed"), and the
emulator rig stays off, so no PDF is produced in CI.

## Device-stage checks (scheduled, not hoped for)

Run these in the build-and-real-printer stage that follows the code work:

1. Generate an article PDF from a real article screen and open it on the device:
   Arabic letters joined, right-to-left order, no boxes, no reversed words.
2. Print that PDF to a real printer and read the paper: the Arabic on paper
   matches the screen.
3. Generate the branded test page, open it on the device, and confirm its Arabic
   sections and the footer line render joined.
4. Print the branded test page and confirm the same on paper.
5. Record the printer model, the protocol used and a photo or scan of each sheet
   in the row note. A page that prints but with disconnected letters is a fail.

Until step 1-5 are recorded, the row is "font wired, container unverified".

## Recovery part to a real printer (rows 34.19 / 36.4)

CI proves the chain up to the send entry: the screen answers the plan, the repository builds the
part and starts it, the part joins the original job's group, and a frozen target refuses it at
admitSend (`RecoveryReachTest`). What CI cannot do is make a real part, because building one counts
the source's pages with `android.graphics.pdf.PdfRenderer` (`PrinterRepository.kt:8219`), and
Robolectric 4.13 ships no shadow for it, so the JVM run stops at PREPARE_FAILED.

The device-stage pass condition, to be run in the build-and-real-printer stage:

1. Take a job that stopped part way, answer its recovery plan with approve, on a phone with a real
   PDF behind it, while the plan's target printer is frozen through the freeze action.
2. The call comes back as `PrinterSendsFrozenRefused` for that target printer - the send entry's own
   refusal, not a screen message and not a mock's counter.
3. Unfreeze, approve again, and confirm the part prints on the target printer, that it is journaled
   as part 1 of the original's group, and that the original job's own record still reads with its
   original printer, stage and needs.

Until step 1-3 are recorded, the recovery row is covered to the harness limit, not proven end to end.

## Live-frame page edges on the camera copy (row 52.25)

`PageCleanup.correction` takes the page's four corners and the app's camera copy applies it to every
captured page before composing the PDF, but nothing detects those corners on a live frame yet:
`Row52_25AutoCropPerspectiveLightingTest.edgesDetectedOnRealFrame` is `@Ignore` for that reason. Until
it runs, a captured page is corrected as framed (whole frame, paper level stretched to white) and is
never cropped to a guess.

Device-stage checks:

1. Point the camera copy at a page on a desk under ordinary room light and confirm the detected quad
   hugs the paper, not the desk edge.
2. Capture three pages of one document in a row and confirm each page is flattened to its own edges
   and none is cropped inside the text.
3. Print the composed document and confirm the paper is white and the text still reads (the white
   point stretch must not clip thin strokes).

Until 1-3 are recorded, the fallback's geometry is wired and unverified on a real frame.

## Office files to a real printer (rows 8.30 / 8.31 / 8.32)

CI proves the decision (`OfficePrintPlanTest`, nine cases on real zips) and it proves the bytes:
`native/printer_core/tests/ipp_office_wire.rs` compiles the real core in-process and checks from the
device's own log that an xlsx job leaves with the xlsx MIME and its original bytes unchanged, hash for
hash, and that the text route to the same device sends text/plain with the text's hash.

What CI cannot prove: the join between the Kotlin plan and the Rust engine is proven by the plan tests
plus a source guard, not end to end, and nothing proves that a printer which accepts an Office MIME
renders it properly. Only a real printer that advertises the type can answer that.

Device-stage checks:

1. Print an XLSX and a DOCX to a printer whose document-format-supported really lists those MIMEs, and
   record on paper what the printer made of them - the sheet grid, the document's paragraphs, or
   something else. "The printer accepted it" is not the check; the sheet is.
2. Print the same two files to a printer that does not advertise them, and confirm the text route runs,
   the job message says what was lost, and the paper shows the extracted text.
3. Record the model, the advertised formats read from the printer, and a photo of each sheet.

Until 1-3 are recorded, the office route is wired and proven on the wire, not on paper.
