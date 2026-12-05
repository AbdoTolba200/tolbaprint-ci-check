TolbaPrint Stage 4
==================

What was actually added in this stage:
- Printer details tabs: Overview / Capabilities / Web / Jobs / Notes / Health
- Home now shows recent files, recent discovered printers, current/default printer, and network summary
- Jobs export now supports CSV + JSON + printable HTML report
- Print screen now includes:
  - file-type presets (Text / PDF / Image)
  - preview metadata section
  - direct print + favorites multi-target actions
  - richer payload fields: page range + scaling mode
- Settings now store:
  - recent files JSON
  - recent settings JSON
  - per-file-type presets
  - preview / auto-rotate / framework toggles
- Printer model expanded with:
  - vendor profile
  - compatibility notes
  - smart recommendation
  - media types
  - resolutions
  - toner / paper status placeholders
- Repository improvements:
  - exportJobsJson()
  - exportJobsHtmlReport()
  - buildPrinterCardText()
  - rescanPrinter()
  - printTextToFavorites() / printFilesToFavorites()
  - smarter fallback order by vendor
  - recent files/settings retention in DataStore

Still not fully completed as native deep integrations:
- full Android Print Framework implementation with PrintDocumentAdapter
- true PDF renderer / crop / merge UI
- widget / launcher shortcut / QR code image generation
- real encrypted credential storage instead of local plain Room fields
- full background foreground-service workflow for long jobs
