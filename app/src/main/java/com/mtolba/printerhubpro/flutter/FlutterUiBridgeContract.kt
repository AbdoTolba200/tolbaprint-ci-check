package com.mtolba.printerhubpro.flutter

object FlutterUiBridgeContract {
    const val CHANNEL = "com.mtolba.printerhubpro/flutter_bridge"
    const val EVENT_CHANNEL = "com.mtolba.printerhubpro/events"

    const val METHOD_GET_BOOTSTRAP = "getBootstrap"
    const val METHOD_GET_PRINTERS = "getPrinters"
    const val METHOD_GET_JOBS = "getJobs"

    /** 36.4: the recorded parts of a job split across printers, keyed by its submission key. */
    const val METHOD_GET_JOB_GROUP_STATUS = "getJobGroupStatus"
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
    // Spec 8.48-8.52: the multi-document job. Additive: none of these replaces or mutates the
    // single-source preview session, which the preview, page selection and submit still read.
    const val METHOD_PICK_PRINT_SOURCE_APPEND = "pickPrintSourceAppend"
    const val METHOD_GET_PRINT_JOB_STATE = "getPrintJobState"
    const val METHOD_REMOVE_PRINT_SOURCE = "removePrintSource"
    const val METHOD_MOVE_PRINT_SOURCE = "movePrintSource"
    const val METHOD_SET_DOCUMENT_OPTIONS = "setDocumentOptions"
    // Spec 8.52: the options every document without an override takes. Without this the job's own
    // options could only stay at their defaults, and the state the UI reads would show numbers that
    // are not the ones that print.
    const val METHOD_SET_PRINT_JOB_OPTIONS = "setPrintJobOptions"
    // Spec 34.26: the read call. resolveMargin(printerId, protocol?, requestedMm?) -> what this path
    // can do with a margin, in both languages, from the same rule that clamps the payload. The screen
    // states this instead of deciding availability itself.
    const val METHOD_RESOLVE_MARGIN = "resolveMargin"
    // Spec 8.48/8.51: sends the job's documents in order and answers with what printed and what did not.
    const val METHOD_SUBMIT_PRINT_JOB = "submitPrintJob"
    // Spec 9.1: the preview's rotate control. The value lives on the print-source session and
    // travels with the plan, so the turn the user sees is the turn the job carries.
    const val METHOD_SET_PREVIEW_ROTATION = "setPreviewRotation"
    const val METHOD_GET_PRINT_SETUP_STATE = "getPrintSetupState"
    /**
     * Spec 18.1: the optional cost estimate for a job the user is confirming. Args: pages, copies,
     * colorPages, paperType, paperCostByType, paperCostPerSheet, pageCost, colorSurchargePerPage, tonerCostPerPercent,
     * measuredTonerPercentPerPage, actualConsumptionMeasured, currency.
     *
     * [ARG_PAPER_TYPE] is the paper type this job will print on, as the printer reported it. It is what
     * lets a price the user entered for that type be used instead of the generic sheet price; with no
     * price for the type the estimate falls back to the generic one and never borrows another type's.
     * [ARG_PAPER_COST_BY_TYPE] carries the user's per-type prices; the print screen sends them only when the
     * user's cost switch is on.
     */
    const val METHOD_ESTIMATE_PRINT_COST = "estimatePrintCost"
    /**
     * Spec 38.4: the busy-printer notice for the job being confirmed. Args: printerId, pages, copies,
     * colorContent, wantsDuplex, mediaSize, mediaType. Reply {ok, alternative: {printerId, displayName,
     * textAr, expectedWaitMs, switchAutomatically} | null, reasonAr}. Both absent when the printer is not busy.
     */
    const val METHOD_GET_BUSY_NOTICE = "getBusyNotice"
    const val METHOD_SUBMIT_PRINT_PLAN = "submitPrintPlan"
    const val METHOD_CANCEL_JOB = "cancelJob"
    const val METHOD_RETRY_JOB = "retryJob"
    // One-tap reprint from history. getReprintDecision(jobId) -> {ok, allowed, needsConfirmation, reasonAr} (no probe, nothing sent).
    // reprintJob(jobId, confirmed=false) -> {ok:true, job} or {ok:false, code, message, printerId?, printerState?}; see ReprintGate for the codes.
    const val METHOD_GET_REPRINT_DECISION = "getReprintDecision"
    // Finished prints (printer-confirmed only; see FinishedPrints). getFinishedPrints(limit=20, printerId?, fileType?) -> {ok, prints:[...]};
    // getLastSuccessfulSettings(printerId, fileType) -> {ok, found, print?} where print is one getFinishedPrints entry.
    const val METHOD_GET_FINISHED_PRINTS = "getFinishedPrints"
    const val METHOD_GET_LAST_SUCCESSFUL_SETTINGS = "getLastSuccessfulSettings"
    const val ARG_FILE_TYPE = "fileType"
    const val METHOD_REPRINT_JOB = "reprintJob"
    const val ARG_CONFIRMED = "confirmed"
    const val METHOD_GET_PRINTER_DIAGNOSTICS = "getPrinterDiagnostics"
    const val METHOD_GET_SCANNER_CAPABILITIES = "getScannerCapabilities"
    const val METHOD_SCAN_ONE_PAGE = "scanOnePage"
    const val METHOD_USE_SCANNED_FILE = "useScannedFile"
    /** Row 50.2: rebuild the print source from the last printed file, if it still exists. */
    const val METHOD_USE_LAST_DOCUMENT = "useLastDocument"
    // Spec 52 (52a): download one http(s) document for printing; then call useScannedFile with outputPath.
    // Phase 52f: optional "token" arg on fetchUrlForPrint enables progress events and cancelUrlFetch(token).
    const val METHOD_CANCEL_URL_FETCH = "cancelUrlFetch"
    const val EVENT_TYPE_URL_FETCH_PROGRESS = "url_fetch_progress"
    // 62c/62d: a held print failed after its window closed. Carries holdId and failureCode, so a paused
    // UI is told about an interrupted send instead of polling getUndoHoldState.
    const val EVENT_TYPE_UNDO_HOLD_FAILED = "undo_hold_failed"
    const val METHOD_FETCH_URL_FOR_PRINT = "fetchUrlForPrint"
    // Spec 52 (52b): link received from the share sheet / a browser "open with" (one-shot).
    const val METHOD_TAKE_PENDING_SHARED_LINK = "takePendingSharedLink"
    // Spec 50 (50b): suggest blank pages in the current print source (never removes any).
    const val METHOD_DETECT_BLANK_PAGES = "detectBlankPages"
    // Row 43.1: per-printer accounting defaults. The PIN is never here; spec 43 keeps it per job.
    const val METHOD_GET_PRINTER_ACCOUNTING = "getPrinterAccountingDefaults"
    const val METHOD_SET_PRINTER_ACCOUNTING = "setPrinterAccountingDefaults"
    const val ARG_ACCOUNT_ID = "accountId"
    const val ARG_ACCOUNTING_USER_ID = "accountingUserId"
    const val METHOD_GET_PREVIEW_SUMMARY = "getPreviewSummary"
    // Phase 62a: undo window. submitPrintPlan(holdSeconds>0) returns held=true + holdId.
    const val METHOD_UNDO_PRINT_HOLD = "undoPrintHold"
    const val METHOD_GET_UNDO_HOLD_STATE = "getUndoHoldState"
    const val METHOD_TAKE_DROPPED_UNDO_HOLDS = "takeDroppedUndoHolds"
    const val EVENT_TYPE_SHARED_LINK = "shared_link"
    /**
     * Doorbell only, like shared_link: no file data in the event. Sent only when the Dart side told the
     * host the share card is mounted (setQuickPrintCardAvailable true). Flutter then calls
     * takePendingSharedFile, then confirmSharedFile or dismissSharedFile.
     */
    const val EVENT_TYPE_SHARED_FILE = "shared_file"

    /**
     * 50.51: a door asked for something. Payload: {"section"?: "<AppSection name>", "printLastDocument"?: true,
     * "printerId"?: "<saved printer id>"}. Sent once, only when Dart is listening, and never re-sent after a recreate.
     * Every entry point the app publishes arrives here - the tile, the widget, the launcher shortcuts, the
     * tolbaprint://printer link and an NFC tag - so there is one request shape and one flow it can open.
     */
    const val EVENT_TYPE_LAUNCH_REQUEST = "launch_request"
    const val METHOD_SET_QUICK_PRINT_CARD_AVAILABLE = "setQuickPrintCardAvailable"
    const val METHOD_TAKE_PENDING_SHARED_FILE = "takePendingSharedFile"
    const val METHOD_CONFIRM_SHARED_FILE = "confirmSharedFile"
    const val METHOD_DISMISS_SHARED_FILE = "dismissSharedFile"
    const val METHOD_CAPTURE_CAMERA_SCAN = "captureCameraScan"
    /** Spec 52.3: one photo saved as a file, no print session. See StillPhoto / still_photo.dart. */
    const val METHOD_CAPTURE_STILL_PHOTO = "captureStillPhoto"
    /** Spec 52.3: read text from a saved crop (arg: path under cache/scans). See ScreenTextReader / screen_read.dart. */
    const val METHOD_READ_SCREEN_TEXT = "readScreenText"
    /** Spec 7.1/7.2: validate-before-send. Args printerId, copies, pagesPerSheet, collate (all required: none is defaulted). */
    const val METHOD_VALIDATE_PRINT_SETTINGS = "validatePrintSettings"
    /** Spec 7.4: the six named presets for a printer, each checked against its current capabilities. Arg printerId. */
    const val METHOD_GET_PRINT_PRESETS = "getPrintPresets"
    /** Read-only. Arg jobId. Reply {jobId, recorded, adjustments: [{field, from, to, reason}] | null}. */
    const val METHOD_GET_PRESET_ADJUSTMENTS_FOR_JOB = "getPresetAdjustmentsForJob"
    const val ARG_PAGES_PER_SHEET = "pagesPerSheet"
    const val ARG_COLLATE = "collate"
    /** Print arguments. One constant, so a reader and a writer cannot drift on the spelling. */
    const val ARG_COPIES = "copies"
    /** Spec 18.1: the job's paper type, as reported by the printer. Absent means the type is unknown. */
    const val ARG_PAPER_TYPE = "paperType"
    /** Spec 18.1: the user's price per sheet by paper type, as a map of type name to price. */
    const val ARG_PAPER_COST_BY_TYPE = "paperCostByType"

    /**
     * The stable codes the UI may receive, in one place.
     *
     * They were scattered across patches with no list anywhere, so the UI team had to read Kotlin to
     * find out what it could be handed. The codes here are the stable ones: a code in this object is
     * not renamed without changing this object too, and the test next to it fails if one drifts.
     *
     * Not every string a call returns is here, and that is deliberate. Reasons that carry their detail
     * in the string itself (`URL_*`, `HTTP_*` from the 52f fetcher) are patterns, not codes. Some codes
     * are per method: `CANCELLED` means a cancelled fetch from `fetchUrlForPrint` and a hold that was
     * undone from `undoPrintHold`, and the two are separate constants for that reason.
     *
     * Where each code comes out is noted beside it. The scan reasons travel in the `reason` field of
     * the scan results; the fetch reasons in the `reason` field of `fetchUrlForPrint`; the undo strings
     * in `state`, `outcome` and `failureCode` of the 62a results.
     */
    object ErrorCodes {
        const val INVALID_REQUEST_TRACE_ID = "INVALID_REQUEST_TRACE_ID"
        const val SECURE_PRINT_CREDENTIALS_LOST = "SECURE_PRINT_CREDENTIALS_LOST"
        const val SECURE_PRINT_REQUIRES_IPP = "SECURE_PRINT_REQUIRES_IPP"
        const val SECURE_PRINT_REQUIRES_TLS = "SECURE_PRINT_REQUIRES_TLS"
        const val SECURE_PRINT_UNSUPPORTED_BY_PRINTER = "SECURE_PRINT_UNSUPPORTED_BY_PRINTER"
        const val SECURE_PRINT_CAPABILITY_UNKNOWN = "SECURE_PRINT_CAPABILITY_UNKNOWN"
        const val JOB_HOLD_UNSUPPORTED = "JOB_HOLD_UNSUPPORTED"
        const val JOB_HOLD_CAPABILITY_UNKNOWN = "JOB_HOLD_CAPABILITY_UNKNOWN"
        const val INTERRUPTED_SEND_DECISION_REQUIRED = "INTERRUPTED_SEND_DECISION_REQUIRED"
        const val JOB_LOCATION_OFF_DEVICE = "JOB_LOCATION_OFF_DEVICE"
        const val ADF_NEEDS_JPEG = "ADF_NEEDS_JPEG"
        const val HOST_MISSING = "HOST_MISSING"
        const val EMPTY_DOCUMENT = "EMPTY_DOCUMENT"

        // 16a, 16a4: scanning refuses at plan time, in the "reason" of scanOnePage / useScannedFile.
        const val PAPER_SIZE_UNKNOWN = "PAPER_SIZE_UNKNOWN"
        const val ADF_NOT_ADVERTISED = "ADF_NOT_ADVERTISED"
        const val DUPLEX_REQUIRES_ADF = "DUPLEX_REQUIRES_ADF"
        const val DUPLEX_NOT_ADVERTISED = "DUPLEX_NOT_ADVERTISED"
        const val PAPER_SIZE_EXCEEDS_SCANNER = "PAPER_SIZE_EXCEEDS_SCANNER"
        const val COLOR_MODE_NOT_SUPPORTED = "COLOR_MODE_NOT_SUPPORTED"
        const val FORMAT_NOT_SUPPORTED = "FORMAT_NOT_SUPPORTED"
        const val NO_JOB_LOCATION = "NO_JOB_LOCATION"
        const val NO_PAGES_RECEIVED = "NO_PAGES_RECEIVED"
        const val MULTIPAGE_NEEDS_JPEG = "MULTIPAGE_NEEDS_JPEG"
        const val PDF_ASSEMBLY_FAILED = "PDF_ASSEMBLY_FAILED"
        const val HOST_NOT_ON_PRIVATE_NETWORK = "HOST_NOT_ON_PRIVATE_NETWORK"
        const val SCAN_FAILED = "SCAN_FAILED"
        // 16a4: the region fits but this scanner offers no dpi that does; and the region does not fit
        // even at the lowest dpi. Both refuse before any paper moves.
        const val DPI_NOT_OFFERED_FOR_REGION = "DPI_NOT_OFFERED_FOR_REGION"
        // 16a9: the scan stopped itself rather than the device failing.
        const val SCAN_TOO_LARGE = "SCAN_TOO_LARGE"
        const val SCAN_TIMEOUT = "SCAN_TIMEOUT"
        // 16a16: the device answered 409, "still working", until the deadline passed. The scan did not
        // fail, it never finished, and the sentence the user reads says so.
        const val SCAN_DEVICE_STILL_WORKING = "SCAN_DEVICE_STILL_WORKING"
        const val SCAN_CANCELLED = "SCAN_CANCELLED"
        const val REGION_TOO_LARGE = "REGION_TOO_LARGE"

        // Other bridge results. SETUP_STATE_UNAVAILABLE: the print setup state could not be built.
        // NOT_PENDING_OR_INVALID: a one-shot pending item was already taken or never existed.
        // UNSUPPORTED_FILE_TYPE: the document reader cannot render this file. flutter_bridge_error is
        // the Flutter side's own fallback when the platform call throws; it is lowercase in the Dart
        // code and is pinned here with that spelling on purpose.
        const val SETUP_STATE_UNAVAILABLE = "SETUP_STATE_UNAVAILABLE"
        const val NOT_PENDING_OR_INVALID = "NOT_PENDING_OR_INVALID"
        const val UNSUPPORTED_FILE_TYPE = "UNSUPPORTED_FILE_TYPE"
        const val FLUTTER_BRIDGE_ERROR = "flutter_bridge_error"

        // 52f: fetchUrlForPrint result "reason". CANCELLED, TIMEOUT and NETWORK_ERROR are the three 52f
        // added; FILE_TOO_LARGE already existed. URL_* and HTTP_* reasons carry the detail in the
        // string itself, so they are patterns rather than constants.
        const val FETCH_CANCELLED = "CANCELLED"
        const val FETCH_TIMEOUT = "TIMEOUT"
        const val FETCH_NETWORK_ERROR = "NETWORK_ERROR"
        const val FETCH_FILE_TOO_LARGE = "FILE_TOO_LARGE"

        // 62a: undoPrintHold result "outcome". FAILED_BEFORE_DISPATCH is deliberately not here: state
        // FAILED means a dispatch was attempted, so a job may have printed, and pinning a code that
        // says "before dispatch" would be a claim the registry cannot make. 62a needs a distinct
        // FAILED_AFTER_DISPATCH outcome, or to surface DISPATCH_FAILED as the outcome, before that
        // string is pinned.
        const val UNDO_ALREADY_DISPATCHED = "ALREADY_DISPATCHED"
        const val UNDO_UNKNOWN_HOLD = "UNKNOWN_HOLD"
        // 62a: a hold that failed while dispatching carries this failure code.
        const val DISPATCH_FAILED = "DISPATCH_FAILED"
        // 62e: the body reached the printer and the final answer was lost. Not a failure and not a
        // success: the job may have printed, so nothing is retried automatically.
        const val OUTCOME_UNCERTAIN = "OUTCOME_UNCERTAIN"
    }

    /**
     * 62a: the state strings getUndoHoldState returns. Kept out of ErrorCodes because they say where a
     * hold is, not what went wrong. CANCELLED appears in both vocabularies on purpose: as a state it
     * means the hold was undone, as an outcome it means nothing was ever sent.
     */
    object UndoHoldState {
        const val HELD = "HELD"
        const val DISPATCHING = "DISPATCHING"
        const val DISPATCHED = "DISPATCHED"
        const val CANCELLED = "CANCELLED"
        const val FAILED = "FAILED"
        const val UNKNOWN_HOLD = "UNKNOWN_HOLD"
    }
    // ---- Spec 50.32-50.37: "print when I arrive" ----
    // The app states one condition (a Wi-Fi network, a place, or a clock time).
    // The host reports the signals it can see; the app decides and claims the
    // send, so a held job never moves on a guess. The kind and state strings are
    // the Dart HoldKind and HoldStatus enum names, spelled once here so neither
    // side invents its own.
    const val METHOD_HOLD_JOB_UNTIL_CONDITION = "holdJobUntilCondition"
    const val METHOD_RELEASE_HELD_JOB = "releaseHeldJob"
    const val METHOD_CANCEL_HELD_JOB = "cancelHeldJob"

    /** Host to app, on the events channel: a signal the app's held condition may match. */
    const val EVENT_TYPE_HOLD_SIGNAL = "hold_signal"

    const val ARG_HOLD_ID = "holdId"
    const val ARG_HOLD_KIND = "holdKind"
    const val ARG_HOLD_VALUE = "holdValue"
    const val ARG_HOLD_AT = "holdAt"
    const val ARG_HOLD_TIMEOUT_MINUTES = "holdTimeoutMinutes"
    /** Required on a release; never defaulted. See [HoldModes]. */
    const val ARG_HOLD_MODE = "holdMode"
    const val METHOD_GET_ARRIVAL_HOLDS = "getArrivalHolds"
    const val METHOD_TAKE_DROPPED_ARRIVAL_HOLDS = "takeDroppedArrivalHolds"

    /** Host to app: a hold changed state (needsDecision, dropped) or its network name became readable or not. */
    const val EVENT_TYPE_HOLD_STATE = "hold_state"

    object HoldModes {
        /** The app saw the stated condition. The host re-checks it before releasing, and refuses after the deadline. */
        const val CONDITION_MET = "condition_met"

        /** The user answered the expiry question with "send now". Allowed only once the deadline has passed. */
        const val SEND_NOW = "send_now"
    }

    object HoldKinds {
        const val NETWORK = "network"
        const val PLACE = "place"
        const val TIME = "time"
    }

    object HoldStates {
        const val WAITING = "waiting"
        const val SENDING = "sending"
        const val NEEDS_DECISION = "needsDecision"
        const val CANCELED = "canceled"
        const val SENT = "sent"
    }

    // Phase 61a: platform document scanner (GMS). isDocumentScannerAvailable gates the entry point.
    const val METHOD_IS_DOCUMENT_SCANNER_AVAILABLE = "isDocumentScannerAvailable"
    const val METHOD_SCAN_DOCUMENT_WITH_CAMERA = "scanDocumentWithCamera"
    // The delete half of the same flow: the scanner's own page files, and the PDF rebuilt from the
    // pages a person kept. The host wrote those files, so it is the only thing that can remove them.
    const val METHOD_REBUILD_SCAN_PDF_FROM_PAGES = "rebuildScanPdfFromPages"
    const val METHOD_DISCARD_SCAN_PAGES = "discardScanPages"
    /** Both take the scanner's page file names, in the order they are shown. */
    const val ARG_SCAN_FILE_NAMES = "fileNames"
    const val METHOD_SUBMIT_PRINT = "submitPrint"
    const val METHOD_SUBMIT_COPY_PAGES = "submitCopyPages"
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
    const val ARG_PRINTER_IDS = "printerIds"
    const val ARG_JOB_ID = "jobId"

    // Spec 33.1: a job the user holds and releases. The hold is only ever set by these two calls, so a
    // job is never held unless a person asked for it.
    const val METHOD_HOLD_PRINT_JOB = "holdPrintJob"
    const val METHOD_RELEASE_PRINT_JOB = "releasePrintJob"
    const val ARG_HOLD_REASON = "holdReason"
    const val ARG_FILE_URI = "fileUri"
    const val ARG_PAGE = "page"
    const val ARG_INDEX = "index"
    const val ARG_FROM_INDEX = "fromIndex"
    const val ARG_TO_INDEX = "toIndex"
    const val ARG_PAGE_RANGE = "pageRange"
    const val ARG_ROTATION_DEGREES = "rotationDegrees"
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
    const val METHOD_BIND_PRINTER_MODEL = "bindPrinterModel"
    const val METHOD_RESCAN_PRINTER = "rescanPrinter"
    const val METHOD_PRINT_TEST_PAGE = "printTestPage"
    const val METHOD_DELETE_JOB = "deleteJob"
    const val METHOD_CLEAR_JOBS = "clearJobs"
    const val METHOD_EXPORT_DATA = "exportData"
    const val METHOD_IMPORT_DATA = "importData"
    const val METHOD_SAVE_AI_API_KEY = "saveAiApiKey"
    const val METHOD_CLEAR_AI_API_KEY = "clearAiApiKey"
    const val METHOD_GET_AI_KEY_STATUS = "getAiKeyStatus"
    const val METHOD_GET_CLOUD_CONSENT_STATUS = "getCloudConsentStatus"
    const val METHOD_GRANT_CLOUD_CONSENT = "grantCloudConsent"
    const val METHOD_REVOKE_CLOUD_CONSENT = "revokeCloudConsent"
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
    // Numeral style (chapter 12): getNumeralStyle -> {ok, numeralStyle: "western"|"arabicIndic"|null}; setNumeralStyle(numeralStyle | clear=true).
    const val METHOD_GET_NUMERAL_STYLE = "getNumeralStyle"
    const val METHOD_SET_NUMERAL_STYLE = "setNumeralStyle"
    const val ARG_NUMERAL_STYLE = "numeralStyle"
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
    // Spec 50.26-50.31: where a printer stands, and the device location the distance is measured from.
    // The place is the user's own: it is saved only after they set it, and it is what makes a distance
    // survive a restart instead of living for one screen.
    const val METHOD_GET_PRINTER_PLACES = "getPrinterPlaces"
    const val METHOD_SET_PRINTER_PLACE = "setPrinterPlace"
    const val METHOD_CLEAR_PRINTER_PLACE = "clearPrinterPlace"
    const val METHOD_REQUEST_LOCATION_PERMISSION = "requestLocationPermission"
    const val METHOD_GET_DEVICE_LOCATION = "getDeviceLocation"
    const val ARG_LAT = "lat"
    const val ARG_LON = "lon"
    const val ARG_PLACE_LABEL = "placeLabel"

    const val METHOD_GET_ENGINE_FLAGS = "getEngineFlags"
    const val METHOD_SET_SECURE_PRINT = "setSecurePrint"
    const val METHOD_CLEAR_SECURE_PRINT = "clearSecurePrint"
    // What the PRINTER says about a print PIN, so the field is offered only when it can be honoured.
    const val METHOD_SECURE_PRINT_OFFER = "securePrintOffer"
    // 43.2: the printer's OWN held queue and the release of one job in it. Not the app's queue holds
    // (METHOD_HOLD_PRINT_JOB / METHOD_RELEASE_PRINT_JOB, which hold a job this app has not sent yet)
    // and not the undo-window release (METHOD_UNDO_PRINT_HOLD), and not an arrival hold's release
    // (METHOD_RELEASE_HELD_JOB, which releases a job held until a condition). Those never read the printer's list.
    const val METHOD_PRINTER_HELD_JOBS = "printerHeldJobs"
    const val METHOD_RELEASE_PRINTER_HELD_JOB = "releasePrinterHeldJob"
    /** The printer's own job id from its Get-Jobs answer. ARG_JOB_ID is this app's row id. */
    const val ARG_IPP_JOB_ID = "ippJobId"
    // What a job will do before it is sent: first transport, encrypted or not, and what follows.
    // Args: printerId, protocol (the setting, AUTO allowed), requestTraceId (optional, for secure print).
    const val METHOD_GET_TRANSPORT_PREVIEW = "getTransportPreview"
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
    /**
     * 30.2 stage B: whether the user's own gesture submitted this plan, and whether the decision he was
     * shown said it needed one. Sent on submitPrintPlan, put on the plan by the host, and checked by the
     * submission guard - which refuses a plan that needed confirmation and carries no answer.
     */
    const val ARG_PLAN_CONFIRMED = "planConfirmed"
    const val ARG_PLAN_NEEDS_CONFIRMATION = "planNeedsConfirmation"
    /**
     * 38.21: the answer the screen recorded to the office text-route question. Null when the argument is
     * absent, which is not the same as false and is no longer a fallback: absent means the app has no answer
     * to send, and the engine refuses a text route that carries no answer (50.91).
     */
    const val ARG_OFFICE_TEXT_APPROVED = "officeTextApproved"
    const val ARG_REQUEST_TRACE_ID = "requestTraceId"
    const val ARG_PIN = "pin"
    const val ARG_HOLD_UNTIL = "holdUntil"

    /** 51.87: the person asked for a held job, whatever credentials survived. See SecurePrintStore.declareHold. */
    const val ARG_HOLD_REQUESTED = "holdRequested"
    const val ARG_SUBMISSION_KEY = "submissionKey"

    /** 7f9: the decision id `recordPrintDecision` returned, so a submission links to that exact decision. */
    const val ARG_DECISION_ID = "decisionId"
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
    /**
     * 34.11 / 813: the finishing the job asks for, in the capability vocabulary ("staple", "punch"...).
     * Absent means nobody asked for finishing; it never means "no finishing allowed".
     */
    const val ARG_FINISHING = "finishing"
    /** 50.25: how many pages the user kept after the waste check; the total is ARG_PAGES. */
    const val ARG_SELECTED_PAGES = "selectedPages"
    const val ARG_TRAY_ID = "trayId"
    const val ARG_TRAY_NAME = "trayName"
    const val ARG_DUPLEX = "duplex"
    const val ARG_COLOR = "color"
    const val ARG_LIMIT = "limit"

    // 16a7: the scan result keys that say which dpi the scan really used. dpiUsed is 0 when nothing
    // was planned; adjustedFrom is non-null only when a different dpi was used; suggestedDpi is
    // advice carried by a refusal. Same literals as DocumentResult.KEY_*.
    const val ARG_DPI_USED = "dpiUsed"
    const val ARG_ADJUSTED_FROM = "adjustedFrom"
    const val ARG_SUGGESTED_DPI = "suggestedDpi"

    // Spec 22/42 (4o2): TLS certificate pinning for a printer's IPPS endpoint.
    // All three take printerId. Pinning only ever happens on the explicit trust call, which also takes
    // ARG_FINGERPRINT: the fingerprint the user compared in the dialog, refused when blank.
    const val METHOD_GET_TLS_PIN_STATUS = "getTlsPinStatus"
    const val METHOD_TRUST_PRINTER_TLS_CERT = "trustPrinterTlsCertificate"
    const val METHOD_CLEAR_PRINTER_TLS_PIN = "clearPrinterTlsPin"

    /** The certificate fingerprint the user was shown. Read only by the trust call. */
    const val ARG_FINGERPRINT = "fingerprint"

    // B4 network trust and per-printer plaintext choice. Results are B4's repo maps, unchanged.
    const val METHOD_GET_NETWORK_TRUST = "getNetworkTrust"
    const val METHOD_CONFIRM_TRUSTED_NETWORK = "confirmTrustedNetwork"

    /** 42.4: the UI showed the scan notice and the user continued. The sweep is refused until this arrives. */
    const val METHOD_ACKNOWLEDGE_SCAN_NOTICE = "acknowledgeScanNotice"
    const val METHOD_GET_PRINTER_PLAINTEXT_ALLOWANCE = "getPrinterPlaintextAllowance"
    /** Spec 19.14: getProfessionalPrintOptions(printerId) -> {ok, options:[{key,label,values,reported}]}. */
    const val METHOD_GET_PROFESSIONAL_PRINT_OPTIONS = "getProfessionalPrintOptions"
    /** Spec 33.1: getQueueRows() -> {ok, rows:[{id, printerId, state, priority, percent?, progressSource, printerFrozen, frozenReason?}]}. */
    const val METHOD_GET_QUEUE_ROWS = "getQueueRows"
    const val METHOD_GET_QUEUE_HEALTH = "getQueueHealth"
    const val METHOD_GET_QUEUE_DISTRIBUTION = "getQueueDistribution"
    /** Spec 34: getRecoveryPlan(originalKey) -> {ok, plan:{...}, evidenceGaps:[String]}; ok=false + error when no plan can be built. */
    const val METHOD_GET_RECOVERY_PLAN = "getRecoveryPlan"
    /**
     * Spec 34.25: answerRecoveryPlan(originalKey, approved, expectedTargetPrinterId?) -> {ok:true} or
     * {ok:false, code, message}. The answer is recorded on the job's checkpoint; an approval continues the job on the
     * printer the screen showed and a decline sends nothing. The plan is rebuilt at answer time, so a screen holding a
     * stale plan is refused with PLAN_CHANGED instead of acting on it. This is the only path that starts a part: it
     * records the answer on the checkpoint and then calls startRecoveryPart itself, so nothing can send a part without
     * the user's answer in the journal. There is deliberately no separate start method on this bridge - one existed and
     * was removed (see the commit that deleted METHOD_START_RECOVERY_PART): it sent with no recorded approval.
     */
    const val METHOD_ANSWER_RECOVERY_PLAN = "answerRecoveryPlan"
    /**
     * Spec 50.45: resendUncertainUnits(originalKey, expectedTargetPrinterId?, explicit) -> {ok:true} or
     * {ok:false, code, message}. The only path that sends pages the printer never confirmed, and it sends exactly those
     * pages - never the confirmed ones, and never the safe remainder as a fallback. The host refuses unless the caller
     * says explicit=true, so a control that merely exists on screen cannot send: the second confirmation is a fact the
     * host checks, not a step the screen is trusted to remember.
     */
    const val METHOD_RESEND_UNCERTAIN_UNITS = "resendUncertainUnits"
    /**
     * Spec 8.30-8.32: officeRouteNote(fileName, printerId) -> {ok:true, route, note, protocol} or
     * {ok:false, code:"PRINTER_NOT_SELECTED", route:"NOT_OFFICE", note:""}. The host makes the decision
     * (OfficePrintPlan.route, the same one the send takes) and hands back its own sentence; the screen
     * prints [note] verbatim and composes nothing from extension lists of its own.
     */
    const val METHOD_OFFICE_ROUTE_NOTE = "officeRouteNote"

    const val METHOD_SET_PRINTER_PLAINTEXT_ALLOWANCE = "setPrinterPlaintextAllowance"

    // B4 batch 6b/7: send freeze, replacement links, thermal passthrough, release description.
    const val METHOD_GET_FROZEN_PRINTERS = "getFrozenPrinters"
    const val METHOD_FREEZE_PRINTER_SENDS = "freezePrinterSends"
    const val METHOD_UNFREEZE_PRINTER_SENDS = "unfreezePrinterSends"
    const val METHOD_LINK_REPLACEMENT_JOB = "linkReplacementJob"
    const val METHOD_REPLACEMENT_JOBS_FOR = "replacementJobsFor"
    const val METHOD_PRINT_THERMAL = "printThermal"
    const val METHOD_PRINT_THERMAL_FILE = "printThermalFile"

    /**
     * 44.1/44.2: how the app already refers to a print source. The thermal file route hands this back
     * rather than a path or a URI, so no screen ever has to know what a content:// is - the host
     * resolves it to the session and the session to its bytes.
     */
    const val ARG_SOURCE_ID = "sourceId"

    /**
     * Spec 44.3: the approximate thermal preview. Args: kind, text, rollWidthMm, labelWidthMm,
     * labelHeightMm. Answers {ok, language, lines, overflowLines, widthDots, heightDots, columns,
     * capacity, warning} or {ok:false, code:"UNKNOWN_KIND"|"LABEL_SIZE_REQUIRED", warning}. Every
     * answer carries the warning that the printer draws its own font.
     */
    const val METHOD_THERMAL_PREVIEW = "thermalPreview"
    const val ARG_THERMAL_KIND = "kind"
    const val ARG_THERMAL_TEXT = "text"
    const val ARG_ROLL_WIDTH_MM = "rollWidthMm"
    const val ARG_LABEL_WIDTH_MM = "labelWidthMm"
    const val ARG_LABEL_HEIGHT_MM = "labelHeightMm"
    const val METHOD_DESCRIBE_RELEASE = "describeRelease"
    const val METHOD_FETCH_ARTICLE_HTML = "fetchArticleHtml"

    // V2 arguments.
    const val ARG_NAME = "name"
    const val ARG_NOTES = "notes"
    const val ARG_PROTOCOL = "protocol"
    /** Row 50.27: the room or role the user typed, and the photo path the camera wrote, for the profile. */
    const val ARG_ROOM_OR_ROLE = "roomOrRole"
    const val ARG_PLACE_PHOTO_PATH = "placePhotoPath"
    const val ARG_KIND = "kind"
    const val ARG_API_KEY = "apiKey"
    const val ARG_CONSENT_PROVIDER_ID = "providerId"
    const val ARG_CONSENT_VERSION = "version"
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
    // setNotificationPrefs per-event toggles (keys mirror SettingsStore/DataStore).
    const val ARG_PRINTER_OFFLINE = "printerOffline"
    const val ARG_PAPER_OUT = "paperOut"
    const val ARG_TONER_LOW = "tonerLow"
    const val ARG_JOB_COMPLETED = "jobCompleted"
    const val ARG_JOB_ACCEPTED = "jobAccepted"
    const val ARG_JOB_STARTED = "jobStarted"
    const val ARG_JOB_FAILED = "jobFailed"
    // savePrinterPreset: preset map {name, protocol?, paperSource?, copies?,
    // orientation?, paperSize?, quality?, colorMode?, duplexMode?, mediaType?};
    // delete/apply identify the preset by its name.
    const val ARG_PRESET = "preset"
    const val ARG_PRESET_NAME = "presetName"
    // 50.45: getRecoveryPlan's optional preferredTargetPrinterId - the printer the user picked on the reroute
    // card. When present the plan is narrowed to that printer and to nothing else: an unmet preference comes back
    // as a plan with no target and its reasons, never as a continuation on a different printer.
    const val ARG_PREFERRED_TARGET_PRINTER_ID = "preferredTargetPrinterId"
    // Suggestion layer methods live in brain.ui.BrainUiBridge (one source of truth).
}
