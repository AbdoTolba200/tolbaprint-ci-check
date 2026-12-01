Phase 61a: phone as scanner (platform document scanner)

NOT BUILT AND NOT RUN. This patch was written without compiling or testing. CI is the compile check.
Commands: cargo test (native/printer_core, unchanged), flutter test (flutter_ui), ./gradlew testDebugUnitTest, ./gradlew assembleDebug.
NEEDS A DEVICE: the scanner UI, edge detection and perspective correction are Google's, only seen on a phone with Google Play services.

What it does
- isDocumentScannerAvailable(): true only when Google Play services is usable. If false the UI must HIDE the entry point (no worse fallback is shipped).
- scanDocumentWithCamera(): opens the Google document scanner (camera only, gallery import off, up to 10 pages, PDF result). The PDF is copied to cache/scans/ (the only dir FileProvider serves besides exports/) and becomes the current print source. Result codes: OK, SCANNER_UNAVAILABLE, SCAN_CANCELLED, SCAN_IN_PROGRESS, SCAN_FAILED.

Honest limits (use this wording in the UI)
- Quality is the phone camera's, not a scanner's: no "scanner quality" claim.
- Dark or low-contrast pages and glare can fail edge detection.
- The first use may make Google Play services download the scanner module (needs internet once).
- Dependency: com.google.android.gms:play-services-mlkit-document-scanner:16.0.0-beta1. The version was chosen from memory and could not be checked here; if CI cannot resolve it, bump to the current release.
- The Play services scanner may need a Play Store data-safety note; check at release.
