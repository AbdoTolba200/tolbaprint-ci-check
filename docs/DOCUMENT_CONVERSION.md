# Document conversion: what is real and what an external engine would need (rows 8.1, 8.30, 8.37, 8.39, 8.47)

## What the app does today

From printing/SourceFormatPolicy.kt (per the matrix note on row 8.1; not re-read for this file):
PDF and images go through as documents. DOCX, XLSX and PPTX are read for their text only
(Kind.SHEET and Kind.SLIDES map to TEXT_EXTRACT) and the format policy states the loss for each
format. Fonts, layout, formulas, slide design and images inside those files are not preserved.

## What is not implemented

- Layout-preserving conversion of DOCX, XLSX or PPTX to PDF (rows 8.25, 8.30).
- Slide preview and several slides per sheet for PPTX (rows 8.37, 8.39).
- Per-document options inside a multi-file job (row 8.52) and merging multiple files (row 8.47).

## Requirements for a layout-preserving path (row 8.47 asks for them to be stated)

Android has no built-in Office renderer. Exactly one of these is needed, and each has a cost:

| Option | Needs | Cost and limit |
|---|---|---|
| On-device converter library | a library that lays out Office files (for example a LibreOffice build or a commercial SDK) bundled in the APK | large APK growth; the 40 MiB per ABI budget (docs/PERFORMANCE_BUDGET.md) is likely exceeded; licence review |
| Conversion service | a server running a converter, and the user's consent to upload the document | the document leaves the phone; needs hosting, auth and a privacy statement; offline use impossible |
| Hand off to an installed Office app | the Android Print Framework path from that app | depends on the user having one; the app only receives what that app prints |
| Text extraction (today) | nothing | loses formatting; must keep saying so in the UI |

No option was chosen. That is a product decision (size, privacy, licence), not one the spec settles.
Until it is made, the honest behavior is the current one: say what is lost, and do not claim
format-preserving support.
