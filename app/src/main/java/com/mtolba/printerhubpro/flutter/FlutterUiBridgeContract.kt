package com.mtolba.printerhubpro.flutter

object FlutterUiBridgeContract {
    const val CHANNEL = "com.mtolba.printerhubpro/flutter_bridge"
    const val EVENT_CHANNEL = "com.mtolba.printerhubpro/events"

    const val METHOD_GET_BOOTSTRAP = "getBootstrap"
    const val METHOD_GET_PRINTERS = "getPrinters"
    const val METHOD_GET_JOBS = "getJobs"
    const val METHOD_GET_UI_PREFS = "getUiPrefs"
    const val METHOD_SET_UI_PREFS = "setUiPrefs"
    const val METHOD_GET_DISCOVERY_STATE = "getDiscoveryState"
    const val METHOD_GET_PRINTER_DETAILS = "getPrinterDetails"
    const val METHOD_GET_PRINTER_CAPABILITIES = "getPrinterCapabilities"
    const val METHOD_START_DISCOVERY = "startDiscovery"
    const val METHOD_STOP_DISCOVERY = "stopDiscovery"
    const val METHOD_PICK_PRINT_SOURCE = "pickPrintSource"
    const val METHOD_GET_PREVIEW_STATE = "getPreviewState"
    const val METHOD_GET_PREVIEW_PAGE_IMAGE = "getPreviewPageImage"
    const val METHOD_SET_PAGE_RANGE = "setPageRange"
    const val METHOD_TOGGLE_PAGE = "togglePage"
    const val METHOD_GET_PRINT_SETUP_STATE = "getPrintSetupState"
    const val METHOD_ESTIMATE_PRINT_COST = "estimatePrintCost"
    const val METHOD_SUBMIT_PRINT_PLAN = "submitPrintPlan"
    const val METHOD_CANCEL_JOB = "cancelJob"
    const val METHOD_RETRY_JOB = "retryJob"
    const val METHOD_GET_PRINTER_DIAGNOSTICS = "getPrinterDiagnostics"
    const val METHOD_GET_SCANNER_CAPABILITIES = "getScannerCapabilities"
    const val METHOD_SCAN_ONE_PAGE = "scanOnePage"
    const val METHOD_USE_SCANNED_FILE = "useScannedFile"
    // Spec 52 (52a): download one http(s) document for printing; then call useScannedFile with outputPath.
    // Phase 52f: optional "token" arg on fetchUrlForPrint enables progress events and cancelUrlFetch(token).
    const val METHOD_CANCEL_URL_FETCH = "cancelUrlFetch"
    const val EVENT_TYPE_URL_FETCH_PROGRESS = "url_fetch_progress"
    const val METHOD_FETCH_URL_FOR_PRINT = "fetchUrlForPrint"
    // Spec 52 (52b): link received from the share sheet / a browser "open with" (one-shot).
    const val METHOD_TAKE_PENDING_SHARED_LINK = "takePendingSharedLink"
    // Spec 50 (50b): suggest blank pages in the current print source (never removes any).
    const val METHOD_DETECT_BLANK_PAGES = "detectBlankPages"
    const val METHOD_GET_PREVIEW_SUMMARY = "getPreviewSummary"
    // Phase 62a: undo window. submitPrintPlan(holdSeconds>0) returns held=true + holdId.
    const val METHOD_UNDO_PRINT_HOLD = "undoPrintHold"
    const val METHOD_GET_UNDO_HOLD_STATE = "getUndoHoldState"
    const val METHOD_TAKE_DROPPED_UNDO_HOLDS = "takeDroppedUndoHolds"
    const val EVENT_TYPE_SHARED_LINK = "shared_link"
    const val METHOD_CAPTURE_CAMERA_SCAN = "captureCameraScan"
    // Phase 61a: platform document scanner (GMS). isDocumentScannerAvailable gates the entry point.
    const val METHOD_IS_DOCUMENT_SCANNER_AVAILABLE = "isDocumentScannerAvailable"
    const val METHOD_SCAN_DOCUMENT_WITH_CAMERA = "scanDocumentWithCamera"
    const val METHOD_SUBMIT_PRINT = "submitPrint"
    const val METHOD_OPEN_NATIVE_PRINT = "openNativePrint"
    const val METHOD_OPEN_PRINTER = "openPrinter"
    const val METHOD_SAVE_APP_SETTINGS = "saveAppSettings"
    const val METHOD_AI_HEALTH_CHECK = "aiHealthCheck"
    const val METHOD_AI_EXPLAIN_PRINTER = "aiExplainPrinter"
    const val METHOD_AI_CHAT = "aiChat"
    // Manual Add Printer "test connection": probe {host, port} over the Rust net core.
    const val METHOD_PROBE_HOST_ADDRESS = "probeHostAddress"

    const val EVENT_TYPE_JOBS_UPDATE = "jobs_update"
    const val EVENT_TYPE_PRINTERS_UPDATE = "printers_update"
    const val EVENT_TYPE_MONITORING_SNAPSHOT = "monitoring_snapshot"

    const val ARG_PRINTER_ID = "printerId"
    /** Print arguments. One constant, so a reader and a writer cannot drift on the spelling. */
    const val ARG_COPIES = "copies"
    const val ARG_PRINTER_IDS = "printerIds"
    const val ARG_JOB_ID = "jobId"
    const val ARG_FILE_URI = "fileUri"
    const val ARG_PAGE = "page"
    const val ARG_PAGE_RANGE = "pageRange"
    const val ARG_MAX_WIDTH = "maxWidth"
    const val ARG_MESSAGE = "message"
    const val ARG_HISTORY = "history"

    // probeHostAddress arguments: host is required (IP or hostname), port is
    // optional (0 or absent = auto: probe 631/9100/515), timeoutMs is optional
    // (default 1500).
    const val ARG_HOST = "host"
    const val ARG_PORT = "port"
    const val ARG_TIMEOUT_MS = "timeoutMs"

    // ---- Bridge Contract V2 (2026-11-04): new management methods (§2). ----
    const val METHOD_SAVE_MANUAL_PRINTER = "saveManualPrinter"
    const val METHOD_DELETE_PRINTER = "deletePrinter"
    const val METHOD_TOGGLE_FAVORITE = "toggleFavorite"
    const val METHOD_SET_DEFAULT_PRINTER = "setDefaultPrinter"
    const val METHOD_RESCAN_PRINTER = "rescanPrinter"
    const val METHOD_PRINT_TEST_PAGE = "printTestPage"
    const val METHOD_DELETE_JOB = "deleteJob"
    const val METHOD_CLEAR_JOBS = "clearJobs"
    const val METHOD_EXPORT_DATA = "exportData"
    const val METHOD_IMPORT_DATA = "importData"
    const val METHOD_SAVE_AI_API_KEY = "saveAiApiKey"
    const val METHOD_CLEAR_AI_API_KEY = "clearAiApiKey"
    const val METHOD_GET_AI_KEY_STATUS = "getAiKeyStatus"
    const val METHOD_SET_WEB_SERVICE_ENABLED = "setWebServiceEnabled"
    const val METHOD_GET_WEB_SERVICE_STATE = "getWebServiceState"
    // Printer Visual Intelligence: getPrinterVisualProfile → PVI_DESIGN.md §2 JSON.
    const val METHOD_GET_PRINTER_VISUAL_PROFILE = "getPrinterVisualProfile"

    // ---- Bridge Contract Wave 2 (docs/WAVE2_CONTRACT.md): new methods. ----
    // I-4 (§15): printer rename.
    const val METHOD_RENAME_PRINTER = "renamePrinter"
    // I-5 (§3): newest-first discovery history.
    const val METHOD_GET_DISCOVERY_HISTORY = "getDiscoveryHistory"
    // I-6 (§21): per-event notification toggles (master = eventNotificationsEnabled).
    const val METHOD_SET_NOTIFICATION_PREFS = "setNotificationPrefs"
    const val METHOD_GET_NOTIFICATION_PREFS = "getNotificationPrefs"
    // U-1 (§7): per-printer preset CRUD; apply revalidates via PresetValidator.
    const val METHOD_SAVE_PRINTER_PRESET = "savePrinterPreset"
    const val METHOD_GET_PRINTER_PRESETS = "getPrinterPresets"
    const val METHOD_DELETE_PRINTER_PRESET = "deletePrinterPreset"
    const val METHOD_APPLY_PRINTER_PRESET = "applyPrinterPreset"
    // Phase 2c: save/clear the printer login (HTTP auth) used at IPP submit time.
    const val METHOD_SAVE_PRINTER_CREDENTIALS = "savePrinterCredentials"

    // Spec §5.1: user-chosen printer photo (SAF picker) and revert to automatic image.
    const val METHOD_PICK_PRINTER_IMAGE = "pickPrinterImage"
    // Spec §29: write-once decision trail (record + read-only history).
    const val METHOD_RECORD_PRINT_DECISION = "recordPrintDecision"
    const val METHOD_PRINT_DECISION_HISTORY = "printDecisionHistory"
    const val METHOD_CLEAR_PRINTER_IMAGE = "clearPrinterImage"

    // Spec 43 / interrupted-send choice (docs: FLUTTER_BRIDGE_CONTRACT.md "Reliability and secure print").
    const val METHOD_GET_ENGINE_FLAGS = "getEngineFlags"
    const val METHOD_SET_SECURE_PRINT = "setSecurePrint"
    const val METHOD_CLEAR_SECURE_PRINT = "clearSecurePrint"
    const val METHOD_GET_INTERRUPTED_SENDS = "getInterruptedSends"
    const val METHOD_PLAN_RESUME = "planResume"
    const val METHOD_RESOLVE_INTERRUPTED_SEND = "resolveInterruptedSend"
    const val METHOD_SET_INTERRUPTED_DIALOG_AVAILABLE = "setInterruptedSendDialogAvailable"
    const val METHOD_GET_LOST_WAITING_JOBS = "getLostWaitingJobs"
    const val METHOD_DISMISS_LOST_WAITING_JOBS = "dismissLostWaitingJobs"
    // Spec §29/§30/§31/§35: explainable print decision (which printer, which tray, why).
    const val METHOD_EXPLAIN_PRINT_DECISION = "explainPrintDecision"
    // Spec §30.2: re-check the shown plan against fresh state before sending.
    const val METHOD_REVALIDATE_PRINT_DECISION = "revalidatePrintDecision"
    // Spec §31: re-check a hand-picked tray and offer a monochrome fallback.
    const val METHOD_VERIFY_TRAY_FOR_JOB = "verifyTrayForJob"

    /** 7b3: the warnings the user already saw with the confirmed plan, each with its printer. */
    const val ARG_SHOWN_WARNINGS = "shownWarnings"

    /** 7b3: whether the plan the user confirmed already needed confirmation. */
    const val ARG_PREVIOUSLY_NEEDS_CONFIRMATION = "previouslyNeedsConfirmation"
    const val ARG_REQUEST_TRACE_ID = "requestTraceId"
    const val ARG_PIN = "pin"
    const val ARG_HOLD_UNTIL = "holdUntil"
    const val ARG_SUBMISSION_KEY = "submissionKey"
    const val ARG_CHOICE = "choice"
    // ARG_PAGE is declared once, above, and shared by both the page-preview and resume calls.
    // A second identical const val here was a duplicate declaration: Kotlin refuses to compile it.
    const val ARG_ORIGINAL_RANGE = "originalRange"
    const val ARG_TOTAL_PAGES = "totalPages"
    const val ARG_START_PAGE = "startPage"
    const val ARG_PAGE_SELECTION = "pageSelection"
    const val ARG_IS_PDF = "isPdf"
    const val ARG_PAGES = "pages"
    const val ARG_COLOR_CONTENT = "colorContent"
    const val ARG_WANTS_DUPLEX = "wantsDuplex"
    const val ARG_MEDIA_SIZE = "mediaSize"
    const val ARG_MEDIA_TYPE = "mediaType"
    const val ARG_QUALITY = "quality"
    const val ARG_TRAY_ID = "trayId"
    const val ARG_TRAY_NAME = "trayName"
    const val ARG_DUPLEX = "duplex"
    const val ARG_COLOR = "color"
    const val ARG_LIMIT = "limit"

    // Spec 22/42 (4o2): TLS certificate pinning for a printer's IPPS endpoint.
    // All three take printerId. Pinning only ever happens on the explicit trust call.
    const val METHOD_GET_TLS_PIN_STATUS = "getTlsPinStatus"
    const val METHOD_TRUST_PRINTER_TLS_CERT = "trustPrinterTlsCertificate"
    const val METHOD_CLEAR_PRINTER_TLS_PIN = "clearPrinterTlsPin"

    // V2 arguments.
    const val ARG_NAME = "name"
    const val ARG_NOTES = "notes"
    const val ARG_PROTOCOL = "protocol"
    const val ARG_KIND = "kind"
    const val ARG_API_KEY = "apiKey"
    const val ARG_ENABLED = "enabled"
    const val ARG_LANGUAGE_CODE = "languageCode"

    // Wave 2 arguments (docs/WAVE2_CONTRACT.md).
    // renamePrinter: newName (non-blank, <= 80 chars — validated Kotlin-side).
    const val ARG_NEW_NAME = "newName"
    // savePrinterCredentials: authUser, authPassword (blank password + clear=true removes them).
    const val ARG_AUTH_USER = "authUser"
    const val ARG_AUTH_PASSWORD = "authPassword"
    const val ARG_CLEAR = "clear"
    // getDiscoveryHistory: limit (default 50, newest first).
    const val ARG_LIMIT = "limit"
    // setNotificationPrefs per-event toggles (keys mirror SettingsStore/DataStore).
    const val ARG_PRINTER_OFFLINE = "printerOffline"
    const val ARG_PAPER_OUT = "paperOut"
    const val ARG_TONER_LOW = "tonerLow"
    const val ARG_JOB_COMPLETED = "jobCompleted"
    // savePrinterPreset: preset map {name, protocol?, paperSource?, copies?,
    // orientation?, paperSize?, quality?, colorMode?, duplexMode?, mediaType?};
    // delete/apply identify the preset by its name.
    const val ARG_PRESET = "preset"
    const val ARG_PRESET_NAME = "presetName"
}
