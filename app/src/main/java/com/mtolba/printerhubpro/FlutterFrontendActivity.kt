package com.mtolba.printerhubpro

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.location.LocationManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.provider.MediaStore
import android.provider.Settings
import android.os.IBinder
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.mtolba.printerhubpro.ai.AiKeyState
import com.mtolba.printerhubpro.core.PrintDecisionNames
import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeMapper
import com.mtolba.printerhubpro.flutter.ModelProfilesCatalog
import com.mtolba.printerhubpro.flutter.PrintSubmitResults
import com.mtolba.printerhubpro.flutter.PrinterVisualProfileBuilder
import com.mtolba.printerhubpro.flutter.ProbeHostAddressSupport
import com.mtolba.printerhubpro.printing.PageRangeRefusal
import com.mtolba.printerhubpro.printing.BusyNoticePayload
import com.mtolba.printerhubpro.printing.CostEstimationSwitch
import com.mtolba.printerhubpro.printing.RescanCapabilityRefresh
import com.mtolba.printerhubpro.printing.TraceIdRules
import com.mtolba.printerhubpro.printing.toWire
import com.mtolba.printerhubpro.data.JobRetentionRules
import com.mtolba.printerhubpro.data.ScanSettingsRules
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.endpointPortResolved
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.safeColorMode
import com.mtolba.printerhubpro.model.safeDuplexMode
import com.mtolba.printerhubpro.model.safeOrientation
import com.mtolba.printerhubpro.model.safePaperSize
import com.mtolba.printerhubpro.model.safePaperSource
import com.mtolba.printerhubpro.model.safeProtocol
import com.mtolba.printerhubpro.model.safeQuality
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.printing.CanonicalPreparedDocument
import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.PrintDecision
import com.mtolba.printerhubpro.printing.PrintDecisionRevalidation
import com.mtolba.printerhubpro.printing.OptionAvailability
import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.PrintCostEstimator
import com.mtolba.printerhubpro.core.UndoHoldRegistry
import com.mtolba.printerhubpro.printing.UnsupportedOfficeFormat
import com.mtolba.printerhubpro.printing.SubmitRefusalVocabulary
import com.mtolba.printerhubpro.printing.buildCanonicalPrintPlan
import com.mtolba.printerhubpro.printing.resolveCapabilityState
import com.mtolba.printerhubpro.printing.IppLayoutCapabilities
import com.mtolba.printerhubpro.printing.MarginPath
import com.mtolba.printerhubpro.printing.MarginPolicy
import com.mtolba.printerhubpro.repo.PrinterRepository
import com.mtolba.printerhubpro.service.LiveStatusMonitorService
import com.mtolba.printerhubpro.scan.ScannerCapabilityProbe
import com.mtolba.printerhubpro.scan.EslScanTransport
import com.mtolba.printerhubpro.testpage.TestPageGenerator
import com.mtolba.printerhubpro.testpage.TestPageVariant
import com.mtolba.printerhubpro.util.PrintDocumentHelper
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import com.mtolba.printerhubpro.camera.CopyChoice
import com.mtolba.printerhubpro.camera.CopyDocumentComposer
import com.mtolba.printerhubpro.camera.CopyJob
import com.mtolba.printerhubpro.camera.ModelConfirmGate
import com.mtolba.printerhubpro.camera.ReportedCopyCapabilities
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class FlutterFrontendActivity : FlutterActivity() {

    /** eSCL ports to try: 80 first; the IPP/raw/LPD port is never an eSCL port. */
    private fun esclPorts(endpointPort: Int): List<Int> =
        listOf(80, 8080, endpointPort).filter { it > 0 && it !in setOf(631, 9100, 515) }.distinct()

    private data class PrintSourceSession(
        val sourceUri: Uri,
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val isPdf: Boolean,
        val isImage: Boolean,
        val previewKind: String,
        val totalPages: Int,
        val pageSelectionSupported: Boolean,
        var selectedPages: Set<Int>,
        var pageRange: String,
        var validationError: String? = null,
        /**
         * Spec 9.1: the rotation the preview shows, clockwise in degrees (0/90/180/270). It lives
         * on the session so the job the user submits carries the same turn the preview drew.
         */
        var rotationDegrees: Int = 0,
        val formatNote: String = "",
        val userMessage: String,
        val technicalMessage: String,
        val selectedAt: Long = System.currentTimeMillis(),
        /** Row 7.2: the document's own facts as DocumentFactsPayload builds them; null values mean "could not tell". */
        var documentFacts: Map<String, Any?> = com.mtolba.printerhubpro.flutter.DocumentFactsPayload.from(null, null),
        /**
         * Spec 8.2/8.3: the laid-out text pages of a text-only format, for the preview only. Null for a
         * PDF, an image, or a file whose text could not be read. [totalPages] stays 0 for these sources,
         * so the job, the cost estimate and the page-range tools never see an estimated count.
         */
        val textLayout: com.mtolba.printerhubpro.printing.SourcePreviewLayout.PreviewLayout? = null,
        /** Spec 8.47: what this format needs from the system, named before the job starts. */
        val formatRequirements: List<String> = emptyList(),
        /** Spec 8.47: the requirements this phone does not meet, ready to show; empty when all are met. */
        val unmetRequirements: List<String> = emptyList(),
        /**
         * The key for the sentence this preview should show, or "" when the message is the device's own words.
         * The host stopped deciding which language a person reads in: the screen words the key, and this stays the
         * honest fallback for a build that does not know the key yet.
         */
        val userMessageKey: String = ""
    )

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repo: PrinterRepository by lazy { PrinterRepository(applicationContext) }

    /** 50.65: first-page images kept per job trace id, so they outlive the preview session. */
    private val thumbnailStore: com.mtolba.printerhubpro.flutter.JobThumbnailStore by lazy {
        com.mtolba.printerhubpro.flutter.JobThumbnailStore(File(filesDir, "job_thumbs"))
    }
    // Same DataStore file as the repository's store (one process-wide instance per file), so a separate handle is safe.
    private val numeralStore: com.mtolba.printerhubpro.data.SettingsStore by lazy { com.mtolba.printerhubpro.data.SettingsStore(applicationContext) }
    private val uiPrefs by lazy {
        applicationContext.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val knowledgeCatalog: PrinterKnowledgeCatalog by lazy {
        PrinterKnowledgeCatalog.load(applicationContext)
    }
    private val modelProfilesCatalog: ModelProfilesCatalog by lazy {
        ModelProfilesCatalog.load(applicationContext)
    }
    private val eventSerializationMutex = Mutex()
    private val usbGate: UsbPermissionGate by lazy { UsbPermissionGate(this) }

    /**
     * USB printers need a granted permission before any transport call. Call this only on the print
     * path, before the repository sends. LAN and Bluetooth printers return immediately. A grant just
     * made does NOT mean "resend": the call simply returns and the caller continues once. A refusal is
     * a typed error that carries the printer name, so the UI words it itself (no toast here).
     */
    private suspend fun ensureUsbReady(printer: com.mtolba.printerhubpro.model.PrinterDevice) {
        val isUsb = printer.connectionType.contains("USB", true) || printer.discoveryChannels.contains("USB", true)
        if (!isUsb) return
        val outcome = usbGate.ensure(printer)
        if (outcome.isReady) return
        throw com.mtolba.printerhubpro.flutter.UsbPermissionRefused(
            code = outcome.errorCode ?: "USB_PERMISSION_DENIED",
            printerName = printer.name
        )
    }

    private suspend fun ensureUsbReadyById(printerId: String) {
        val printer = repo.printers.first().firstOrNull { it.id == printerId } ?: return
        ensureUsbReady(printer)
    }

    private var liveMonitorService: LiveStatusMonitorService? = null
    private var eventSink: EventChannel.EventSink? = null

    /** Arrival-hold events (signals, state changes) to the Dart side. Posted to the UI thread; the sink may be gone. */
    private val arrivalHoldEmitter: (Map<String, Any?>) -> Unit = { event ->
        runOnUiThread { eventSink?.success(event) }
    }

    // Row 3.1: reader mode needs this Activity and only works in the foreground, so it is stopped in onPause.
    private val nfcTagListener: com.mtolba.printerhubpro.intake.NfcTagListener by lazy {
        com.mtolba.printerhubpro.intake.NfcTagListener(this) { tag ->
            eventSink?.success(
                mapOf(
                    "type" to "nfc_tag",
                    "data" to mapOf(
                        "uri" to tag.uri,
                        "text" to tag.text,
                        "mimeType" to tag.mimeType,
                        "recordsJson" to tag.recordsJson,
                    ),
                ),
            )
        }
    }

    private var pendingPickResult: MethodChannel.Result? = null
    private var pendingPrinterImageResult: MethodChannel.Result? = null
    private var pendingPrinterImageId: String? = null
    private var pendingCameraResult: MethodChannel.Result? = null
    private var pendingCameraUri: Uri? = null
    private var pendingCameraPermissionResult: MethodChannel.Result? = null

    /**
     * Spec 50.30: the one location answer waiting on the system dialog. The reason is shown in Dart
     * before this is set, so the system prompt only ever opens after the user has said why is fine.
     */
    private var pendingLocationPermissionResult: MethodChannel.Result? = null

    /** Spec 50.27: the place saved for each printer, so a distance survives the screen it was set on. */
    private val printerPlaces by lazy {
        com.mtolba.printerhubpro.data.PrinterPlaceStore(File(filesDir, "printer-places.tsv"))
    }
    // captureStillPhoto shares the permission + camera-intent path with captureCameraScan.
    // The call whose Result object is stored here wants a saved file, not a print session.
    private var pendingStillResult: MethodChannel.Result? = null
    private var pendingCameraFile: File? = null

    // V2 importData: SAF continuations keyed by requestCode (FlutterActivity is not a
    // ComponentActivity, so the legacy startActivityForResult/onActivityResult pair is used).
    private val pendingImportContinuations =
        mutableMapOf<Int, kotlinx.coroutines.CancellableContinuation<Uri?>>()

    private var printSourceSession: PrintSourceSession? = null
    private var lastPreviewFailure: String? = null
    /** Spec 8.48: true while the picker was opened to ADD a document to the job, not to replace the preview. */
    private var appendPickPending = false
    /** Spec 8.48-8.52: the multi-document job. The single-source session above is unchanged by it. */
    private val printJob = com.mtolba.printerhubpro.printing.PrintJobSession()
    // URI(s) forwarded from another Android app. They are consumed during the
    // first bootstrap on an IO dispatcher so the external share path enters
    // the same canonical Flutter print flow as an in-app pick.
    @Volatile private var pendingExternalUris: List<Uri> = emptyList()

    /**
     * 50.51: the launch a door asked for - a section, the last document, or a printer a tag or link named. One-shot,
     * like the shared URIs: it is cleared the moment it is delivered, so a recreate cannot reopen a screen the user
     * has left.
     */
    private val launchDoor = com.mtolba.printerhubpro.core.OneShotLaunch()

    /**
     * True while a tag's printer is being saved. The launch is held until the row exists, because the request carries
     * the saved printer's id and a launch delivered before the save would open the flow on no printer at all.
     */
    @Volatile private var tagSaveInFlight: Boolean = false
    /**
     * Set by Flutter at startup (setQuickPrintCardAvailable) when the share card is mounted. Off = the
     * old behaviour exactly: a shared file becomes the print source at bootstrap. On = the file waits
     * for confirmSharedFile or dismissSharedFile. Must be set before getBootstrap, or the old path wins.
     */
    @Volatile private var quickPrintCardAvailable: Boolean = false
    // Spec 52b: a shared/opened http(s) link waiting for Flutter to take it (one-shot).
    @Volatile private var pendingSharedLink: String? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as LiveStatusMonitorService.LocalBinder
            liveMonitorService = binder.getService()
            liveMonitorService?.setEventSink { event ->
                runOnUiThread { deliverEvent(event) }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            liveMonitorService?.setEventSink(null)
            liveMonitorService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // One-shot: a recreate (rotation) must not re-read the same shared file URIs.
        pendingExternalUris = com.mtolba.printerhubpro.core.LaunchDoor.onColdStart(savedInstanceState != null) {
            extractExternalUris(intent)
        } ?: emptyList()
        // A share that cold-started the app left no trace anywhere: the screen did not move and
        // nothing was logged, so "the share was dropped" and "the share never arrived" looked the
        // same from outside. Log what the launch intent carried the moment it is read.
        Log.i(SHARE_TAG, "launch intent action=" + (intent?.action ?: "none") +
            " type=" + (intent?.type ?: "none") +
            " uris=" + pendingExternalUris.size +
            (if (pendingExternalUris.isEmpty()) "" else " first=" + pendingExternalUris.first()))
        // Only a fresh launch reads the link; a recreate (rotation, theme) must not
        // re-announce a link the user already saw. The pending value is one-shot anyway.
        pendingSharedLink = com.mtolba.printerhubpro.core.LaunchDoor.onColdStart(savedInstanceState != null) {
            extractSharedLink(intent)
        }
        // 50.51: same one-shot rule as the share above - only a fresh launch reads what the door asked for.
        holdLaunchRequest(
            com.mtolba.printerhubpro.core.LaunchRequest.onColdStart(
                savedStatePresent = savedInstanceState != null,
                action = intent?.action,
                dataUri = intent?.data?.toString(),
                openSection = intent?.getStringExtra(com.mtolba.printerhubpro.core.OpenSection.EXTRA),
            )
        )
        launchDoor.peek()?.taggedPrinter?.let { tag -> saveTaggedPrinter(tag) }
        // Not at launch. A permission prompt on a cold start has no context: the user has not asked
        // for anything yet, so "don't allow" is the reasonable answer and notifications are then off
        // for good for a reason nobody understood. It is asked when a job is first submitted, where
        // the answer means something - see requestNotificationPermissionOnce's callers.
        // USB printing needs the user's permission per device; the gate owns the request and its receiver.
        usbGate.register()
        // Model catalog: background download or 30-day refresh, only when due. Never on the print path.
        com.mtolba.printerhubpro.core.catalog.OpenPrintingCatalogHolder.refreshInBackground(applicationContext)
    }

    /**
     * Android 13+ shows no notification (job done, printer offline, paper out,
     * toner low) without the POST_NOTIFICATIONS runtime permission. The Flutter
     * shell is the launcher and never asked for it (only the legacy Compose
     * MainActivity did). Ask once per install; if the user declines, the system
     * and Settings own any later change, so the app does not nag.
     */
    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        val prefs = getSharedPreferences("tolba_runtime_flags", Context.MODE_PRIVATE)
        if (prefs.getBoolean("notif_permission_asked", false)) return
        prefs.edit().putBoolean("notif_permission_asked", true).apply()
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            REQUEST_POST_NOTIFICATIONS
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 50.51: a door pressed while the app is open. Delivered now if Dart is listening, kept for onListen if not.
        holdLaunchRequest(
            com.mtolba.printerhubpro.core.LaunchRequest.onNewIntent(
                action = intent.action,
                dataUri = intent.data?.toString(),
                openSection = intent.getStringExtra(com.mtolba.printerhubpro.core.OpenSection.EXTRA),
            )
        )
        launchDoor.peek()?.taggedPrinter?.let { tag -> saveTaggedPrinter(tag) }
        flushPendingLaunch()
        pendingExternalUris = extractExternalUris(intent)
        Log.i(SHARE_TAG, "new intent action=" + intent.action + " type=" + (intent.type ?: "none") +
            " uris=" + pendingExternalUris.size)
        extractSharedLink(intent)?.let { link ->
            pendingSharedLink = link
            // Doorbell only: no URL in the event. Flutter must call takePendingSharedLink,
            // the single authority, so the event and the bootstrap can never both open a sheet.
            eventSink?.success(mapOf("type" to FlutterUiBridgeContract.EVENT_TYPE_SHARED_LINK))
        }
        // 51.52: the file stays pending and the card rings for it when it can. This used to call recreate()
        // when the card was not mounted yet, so that a fresh shell would consume the URI through bootstrap -
        // but a recreate re-enters onCreate with a saved state, LaunchDoor.onColdStart refuses to re-read the
        // intent by design, and takePendingSharedFile then answered "no file": the warm door dropped exactly
        // the share the cold door delivers. The doorbell below and at METHOD_SET_QUICK_PRINT_CARD_AVAILABLE
        // supersedes it - the URIs are pending either way, and a card that mounts late rings for them itself.
        when (com.mtolba.printerhubpro.core.SharedFileDoor.delivery(
            uriCount = pendingExternalUris.size,
            cardMounted = quickPrintCardAvailable,
            sinkPresent = eventSink != null,
        )) {
            com.mtolba.printerhubpro.core.SharedFileDelivery.RING_THE_BELL ->
                eventSink?.success(mapOf("type" to FlutterUiBridgeContract.EVENT_TYPE_SHARED_FILE))
            com.mtolba.printerhubpro.core.SharedFileDelivery.NOTHING,
            com.mtolba.printerhubpro.core.SharedFileDelivery.WAIT -> Unit
        }
    }

    /**
     * 50.51: deliver a pending "open this section" request exactly once, and only while Dart is listening.
     *
     * Emitting before Dart subscribes would drop the event and the shortcut would silently do nothing, which is the
     * defect this row exists to prevent. No sink means no delivery: the request stays pending for the next onListen.
     */
    /**
     * 51.61: the quick-print door asks the question the widget and the tile already ask, and it asks it when the
     * launch arrives - not when the widget built its PendingIntent. That intent is cached and carries a stale
     * answer by the time it is tapped, and a door that refuses on a stale answer is worse than one that does not
     * ask at all.
     *
     * The answer comes from QuickPrintDoor, which reads QuickPrintTile and nothing else, so the widget, the tile
     * and the door cannot disagree about the same printer. A store that cannot be read is ignorance, not
     * knowledge, and the door defers on it.
     *
     * Every other door is held as before: this changes nothing about them.
     */
    private fun holdLaunchRequest(request: com.mtolba.printerhubpro.core.LaunchRequest?) {
        if (request == null) return
        if (!request.quickPrintDoor) {
            launchDoor.hold(request)
            return
        }
        activityScope.launch {
            val printers = withContext(Dispatchers.IO) {
                runCatching { repo.printers.first() }.getOrNull()
            }
            val decision = if (printers == null) {
                com.mtolba.printerhubpro.tile.QuickPrintDoor.unreadable()
            } else {
                com.mtolba.printerhubpro.tile.QuickPrintDoor.decide(printers)
            }
            // 51.61: the decision is about one printer - the default one the tile and the widget speak for -
            // and the gate needs that printer's id to run and say why. The name was enough for the widget's
            // sentence and not for the shell, which is why this door could refuse with no state reason at all.
            val quickPrintPrinterId = printers?.firstOrNull { it.isDefault }?.id.orEmpty()
            launchDoor.hold(
                request.copy(
                    printerId = quickPrintPrinterId,
                    quickPrintAnswer = decision.answer.name,
                    quickPrintReason = decision.reason.name,
                    quickPrintPrinterName = decision.printerName,
                    quickPrintCondition = decision.condition,
                )
            )
            flushPendingLaunch()
        }
    }

    private fun flushPendingLaunch() {
        if (tagSaveInFlight) return
        // Take only after the sink is in hand. Reading the request first and then finding no sink drops it, which is
        // what this function's own comment has always claimed does not happen: a shortcut pressed before Dart
        // subscribes would deliver nothing and never be retried.
        val sink = eventSink ?: return
        val request = launchDoor.take() ?: return
        val data = HashMap<String, Any?>()
        request.section?.let { data["section"] = it }
        if (request.printLastDocument) data["printLastDocument"] = true
        if (request.printerId.isNotBlank()) data["printerId"] = request.printerId
        // 51.61: the quick-print door's answer, so the screen words the same decision the door made instead of
        // asking a second question of its own.
        if (request.quickPrintAnswer.isNotBlank()) {
            data["quickPrintAnswer"] = request.quickPrintAnswer
            data["quickPrintReason"] = request.quickPrintReason
            data["quickPrintPrinterName"] = request.quickPrintPrinterName
            if (request.quickPrintCondition.isNotBlank()) data["quickPrintCondition"] = request.quickPrintCondition
        }
        sink.success(
            mapOf(
                "type" to FlutterUiBridgeContract.EVENT_TYPE_LAUNCH_REQUEST,
                "data" to data,
            )
        )
    }

    /**
     * An NFC tag or a `tolbaprint://printer` link names a printer; it does not describe one. The row is saved with what
     * the tag said and nothing more ([com.mtolba.printerhubpro.printing.NfcTagRow] keeps the tag's own facts and
     * invents no capability), the request then carries the saved printer's id, and the probe that follows fills in
     * what the tag could not. The probe never holds the launch.
     */
    private fun saveTaggedPrinter(tag: com.mtolba.printerhubpro.core.TaggedPrinter) {
        tagSaveInFlight = true
        activityScope.launch {
            val saved = runCatching {
                withContext(Dispatchers.IO) {
                    val row = com.mtolba.printerhubpro.printing.NfcTagRow.from(
                        ip = tag.host,
                        name = tag.name,
                        channel = tag.channel,
                        endpoint = tag.endpoint,
                        source = tag.source,
                        // The tag reported no state: an empty line here is "nothing was read", which is the truth.
                        healthSummary = "",
                        statusDetails = "",
                    )
                    repo.savePrinter(row)
                    repo.printers.first().firstOrNull { it.ip == row.ip }
                }
            }.getOrNull()
            tagSaveInFlight = false
            if (saved != null) {
                launchDoor.update { it.copy(printerId = saved.id) }
                flushPendingLaunch()
                activityScope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val settings = repo.settings.first()
                            repo.testPrinter(saved, settings)
                        }
                    }
                }
            } else {
                // The printer could not be stored; the launch still opens the flow, on no printer, rather than
                // dropping the tap without a word.
                flushPendingLaunch()
            }
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        com.mtolba.printerhubpro.brain.ui.BrainUiAdapter.install(applicationContext, repo)
        com.mtolba.printerhubpro.faults.text.FaultDbAnswers.install(applicationContext, repo)
        MethodChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            FlutterUiBridgeContract.CHANNEL
        ).setMethodCallHandler(::handleMethodCall)

        EventChannel(
            flutterEngine.dartExecutor.binaryMessenger,
            FlutterUiBridgeContract.EVENT_CHANNEL
        ).setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                eventSink = events
                com.mtolba.printerhubpro.core.ArrivalHolds.get(applicationContext).emitter = arrivalHoldEmitter
                // 50.51: this is the first moment the sink can carry anything. A pending launch is delivered here,
                // never from configureFlutterEngine, where the sink is still null and the event would be dropped.
                flushPendingLaunch()
            }

            override fun onCancel(arguments: Any?) {
                eventSink = null
            }
        })
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(this, LiveStatusMonitorService::class.java)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onStop() {
        runCatching { unbindService(serviceConnection) }
        super.onStop()
    }

    /**
     * Bridge arguments as plain String keys. A memory method reads only kind, id, limit, offset and
     * confirm; anything else the UI sends is dropped here instead of reaching the store.
     */
    private fun memoryArgs(call: MethodCall): Map<String, Any?> {
        val raw = call.arguments as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<String, Any?>()
        for ((key, value) in raw) {
            if (key is String) out[key] = value
        }
        return out
    }

    private fun handleMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            FlutterUiBridgeContract.METHOD_GET_BOOTSTRAP -> respondAsync(result) {
                diagSource("getBootstrap:before-consume")
                consumeExternalSourceIfNeeded()
                diagSource("getBootstrap:after-consume")
                val printers = repo.printers.first()
                val jobs = repo.jobs.first()
                val settings = repo.settings.first()
                buildBootstrap(printers, jobs, settings)
            }

            FlutterUiBridgeContract.METHOD_GET_PRINTERS -> respondAsync(result) {
                repo.printers.first().map { printer ->
                    // Printer Visual Intelligence (spec §3): attach per-model hotspots.
                    FlutterUiBridgeMapper.printerSummary(printer).toMutableMap().apply {
                        put("hotspots", repo.visualHotspots(printer))
                        // Left out when nothing can be said; the UI reads a missing key as unknown.
                        repo.printerUsability(printer)?.let { put("usability", it.toBridgeMap()) }
                    }
                }
            }

            FlutterUiBridgeContract.METHOD_GET_JOBS -> respondAsync(result) {
                val settings = repo.settings.first()
                mapJobsWithRetryEligibility(repo.jobs.first(), settings)
            }

            FlutterUiBridgeContract.METHOD_GET_UI_PREFS -> {
                result.success(uiPrefsSnapshot())
            }

            FlutterUiBridgeContract.METHOD_SET_UI_PREFS -> {
                val hasSeenOnboarding = call.argument<Boolean>("hasSeenOnboarding")
                val simpleMode = call.argument<Boolean>("simpleMode")
                val languageCode = call.argument<String>(FlutterUiBridgeContract.ARG_LANGUAGE_CODE)
                uiPrefs.edit().apply {
                    if (hasSeenOnboarding != null) {
                        putBoolean(KEY_HAS_SEEN_ONBOARDING, hasSeenOnboarding)
                    }
                    if (simpleMode != null) {
                        putBoolean(KEY_SIMPLE_MODE, simpleMode)
                    }
                    // M1 (Bridge Contract V2): persist UI language so it survives restarts.
                    if (languageCode != null && languageCode.isNotBlank()) {
                        putString(KEY_LANGUAGE_CODE, languageCode)
                    }
                }.apply()
                result.success(uiPrefsSnapshot())
            }

            FlutterUiBridgeContract.METHOD_GET_DISCOVERY_STATE -> respondAsync(result) {
                val printers = repo.printers.first()
                val jobs = repo.jobs.first()
                val settings = repo.settings.first()
                discoverySnapshot(printers, jobs, settings)
            }

            FlutterUiBridgeContract.METHOD_GET_PRINTER_DETAILS -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("Printer not found")
                val summary = FlutterUiBridgeMapper.printerSummary(printer).toMutableMap().apply {
                    put("hotspots", repo.visualHotspots(printer))
                }
                summary["network"] = mapOf(
                    "host" to printer.endpointHost,
                    "port" to printer.endpointPort,
                    "path" to printer.endpointPath,
                    "classification" to printer.endpointClassification,
                    "reason" to printer.endpointReason
                )
                summary["diagnosticsRaw"] = printer.diagnosticsJson
                summary["capabilityTruth"] = printer.capabilityTruth
                summary
            }

            FlutterUiBridgeContract.METHOD_GET_PRINTER_CAPABILITIES -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("Printer not found")
                FlutterUiBridgeMapper.printerCapabilities(printer)
            }

            FlutterUiBridgeContract.METHOD_START_DISCOVERY -> respondAsync(result) {
                val settings = repo.settings.first()
                // Rescue fix: the Flutter-first host never asked for the runtime
                // permissions the optional channels need (the legacy Compose
                // MainActivity did). Ask now — this scan proceeds with whatever
                // is already granted; the next scan benefits from the grant.
                ensureDiscoveryRuntimePermissions()
                var scanErrorText: String? = null
                val (discovered, scanFailed) = runCatching { repo.scanNow(settings) to false }
                    .getOrElse { error ->
                        android.util.Log.e("FlutterFrontendActivity", "scanNow failed", error)
                        scanErrorText = error.message
                        emptyList<PrinterDevice>() to true
                    }
                // I-1 (spec §3): discovery notices / pseudo-IP rows are never saved.
                // saveDiscoveredPrinter itself re-validates defensively; the loop only
                // counts what was actually persisted and reports the skipped rows.
                var savedCount = 0
                var skippedNotices = 0
                val idsBeforeScan = repo.printers.first().map { it.id }.toSet()
                discovered.forEach { candidate ->
                    if (repo.saveDiscoveredPrinter(candidate)) {
                        savedCount += 1
                    } else {
                        skippedNotices += 1
                    }
                }
                // Which printer is default is one answer for both ways a printer arrives. It is asked
                // here, after the scan has written every row, and never inside the loop: a scan that
                // finds four printers must not leave whichever one answered last as the default.
                val savedIds = repo.printers.first().map { it.id }.filter { it !in idsBeforeScan }
                val adoptedDefault = if (savedCount > 0) repo.adoptDefaultIfNone(savedIds) else null
                discoveryStageRecords = finalizeDiscoveryStages(settings, discovered, scanFailed)
                val sweep = repo.lastSweepReport
                mapOf(
                    "savedCount" to savedCount,
                    "skippedNotices" to skippedNotices,
                    "defaultPrinterId" to adoptedDefault,
                    "scanFailed" to scanFailed,
                    // 42.4/H9: the sweep's own answer, so the UI never shows an empty network when the
                    // search was refused or stopped early.
                    "sweepRefused" to (sweep?.refused ?: false),
                    "sweepRefusalCode" to (sweep?.refusalCode ?: ""),
                    "sweepTruncated" to (sweep?.truncated ?: false),
                    "sweepHostsInRange" to (sweep?.hostsInRange ?: 0),
                    "sweepNotReached" to (sweep?.hostsNotReached ?: 0),
                    "discovery" to discoverySnapshot(
                        repo.printers.first(),
                        repo.jobs.first(),
                        settings,
                        scanFailed = scanFailed,
                        scanError = scanErrorText
                    )
                )
            }

            // I-2 (spec §3): stopDiscovery actually cancels the in-flight scan.
            FlutterUiBridgeContract.METHOD_STOP_DISCOVERY -> {
                val cancelled = repo.cancelDiscovery()
                result.success(mapOf("ok" to true, "cancelled" to cancelled))
            }

            FlutterUiBridgeContract.METHOD_PICK_PRINT_SOURCE -> pickPrintSource(result)

            // Spec 8.48-8.52: the job over several documents. These never write printSourceSession,
            // so the single-source preview keeps working exactly as it did.
            FlutterUiBridgeContract.METHOD_PICK_PRINT_SOURCE_APPEND -> {
                appendPickPending = true
                pickPrintSource(result)
            }

            FlutterUiBridgeContract.METHOD_GET_PRINT_JOB_STATE -> result.success(printJob.state())

            FlutterUiBridgeContract.METHOD_REMOVE_PRINT_SOURCE -> {
                val index = com.mtolba.printerhubpro.printing.PrintJobArgs.index(jobArgs(call))
                    ?: error("index is required")
                if (!printJob.remove(index)) error("No document at index $index")
                result.success(printJob.state())
            }

            FlutterUiBridgeContract.METHOD_MOVE_PRINT_SOURCE -> {
                val args = jobArgs(call)
                val from = com.mtolba.printerhubpro.printing.PrintJobArgs.index(
                    args,
                    com.mtolba.printerhubpro.printing.PrintJobArgs.FROM_INDEX
                ) ?: error("fromIndex is required")
                val to = com.mtolba.printerhubpro.printing.PrintJobArgs.index(
                    args,
                    com.mtolba.printerhubpro.printing.PrintJobArgs.TO_INDEX
                ) ?: error("toIndex is required")
                if (!printJob.move(from, to)) error("Cannot move document $from to $to")
                result.success(printJob.state())
            }

            FlutterUiBridgeContract.METHOD_SET_DOCUMENT_OPTIONS -> {
                val index = com.mtolba.printerhubpro.printing.PrintJobArgs.index(jobArgs(call))
                    ?: error("index is required")
                if (!printJob.setDocumentOptions(index, com.mtolba.printerhubpro.printing.PrintJobArgs.documentOptions(jobArgs(call)))) {
                    error("No document at index $index")
                }
                result.success(printJob.state())
            }

            FlutterUiBridgeContract.METHOD_SET_PRINT_JOB_OPTIONS -> {
                // Spec 8.52: the options every document without an override takes. The UI sends the
                // same numbers it submits, so the state it reads back is the state that prints.
                printJob.setJobOptions(
                    com.mtolba.printerhubpro.printing.PrintJobArgs.jobOptions(
                        jobArgs(call),
                        printJob.jobOptions()
                    )
                )
                result.success(printJob.state())
            }

            FlutterUiBridgeContract.METHOD_SUBMIT_PRINT_JOB -> respondAsync(result) {
                submitPrintJob(call)
            }

            // Spec 34.26: the picker asks the host what this path can do with a margin, rather than
            // deciding availability itself and then finding the payload disagrees with the screen.
            FlutterUiBridgeContract.METHOD_RESOLVE_MARGIN -> respondAsync(result) {
                resolveMargin(call)
            }

            FlutterUiBridgeContract.METHOD_GET_PREVIEW_STATE -> {
                diagSource("getPreviewState")
                result.success(previewStateMap(printSourceSession))
            }

            FlutterUiBridgeContract.METHOD_GET_PREVIEW_PAGE_IMAGE -> respondAsync(result) {
                val session = printSourceSession ?: error("No source selected")
                val page = call.argument<Int>(FlutterUiBridgeContract.ARG_PAGE) ?: 1
                val maxWidth = call.argument<Int>(FlutterUiBridgeContract.ARG_MAX_WIDTH) ?: 1024
                val bitmap = renderSourcePreviewBitmap(
                    session = session,
                    page = page,
                    maxWidthPx = maxWidth.coerceIn(320, 2048)
                )
                bitmapToPng(bitmap)
            }

            FlutterUiBridgeContract.METHOD_SET_PAGE_RANGE -> {
                val rangeText =
                    call.argument<String>(FlutterUiBridgeContract.ARG_PAGE_RANGE).orEmpty()
                val updated = updatePageRange(rangeText)
                result.success(previewStateMap(updated))
            }

            FlutterUiBridgeContract.METHOD_TOGGLE_PAGE -> {
                val page = call.argument<Int>(FlutterUiBridgeContract.ARG_PAGE)
                    ?: error("page is required")
                val updated = togglePageSelection(page)
                result.success(previewStateMap(updated))
            }

            FlutterUiBridgeContract.METHOD_SET_PREVIEW_ROTATION -> {
                val degrees = call.argument<Int>(FlutterUiBridgeContract.ARG_ROTATION_DEGREES)
                    ?: error("rotationDegrees is required")
                val updated = setPreviewRotation(degrees)
                result.success(previewStateMap(updated))
            }

            "getDocumentPlanReview" -> respondAsync(result) {
                val printerId = call.argument<String>("printerId") ?: error("printerId is required")
                val printer = repo.printers.first().firstOrNull { it.id == printerId } ?: error("PRINTER_NOT_FOUND")
                documentPlanReview(printer, printSourceSession, call.arguments as? Map<*, *> ?: emptyMap<Any, Any>())
            }

            FlutterUiBridgeContract.METHOD_GET_PRINT_SETUP_STATE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?.takeIf { it.isNotBlank() }
                    ?: error("printerId is required")
                buildPrintSetupState(printerId)
            }

            FlutterUiBridgeContract.METHOD_GET_BUSY_NOTICE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID).orEmpty()
                if (printerId.isBlank()) {
                    mapOf("ok" to false, "alternative" to null, "reasonAr" to null)
                } else {
                    val needs = JobNeeds(
                        finishing = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder.finishingToken(
                            call.argument<String>(FlutterUiBridgeContract.ARG_FINISHING)
                        ),
                        pages = call.argument<Int>(FlutterUiBridgeContract.ARG_PAGES)?.takeIf { it > 0 },
                        copies = (call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES) ?: 1).coerceIn(1, 999),
                        colorContent = call.argument<Boolean>(FlutterUiBridgeContract.ARG_COLOR_CONTENT),
                        wantsDuplex = call.argument<Boolean>(FlutterUiBridgeContract.ARG_WANTS_DUPLEX) ?: false,
                        mediaSize = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .mediaSizeToken(call.argument<String>(FlutterUiBridgeContract.ARG_MEDIA_SIZE)),
                        mediaType = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .mediaTypeOf(call.argument<String>(FlutterUiBridgeContract.ARG_MEDIA_TYPE).orEmpty())
                    )
                    BusyNoticePayload.of(repo.planPrintTarget(needs, userChosenPrinterId = printerId))
                }
            }

            FlutterUiBridgeContract.METHOD_ESTIMATE_PRINT_COST -> respondAsync(result) {
                // 18.1: the user's switch is authoritative, so a caller cannot get a price the user turned off.
                if (!CostEstimationSwitch.isOn(repo.settings.first())) {
                    return@respondAsync mapOf("available" to false, "reason" to "COST_ESTIMATION_OFF")
                }
                val estimate = PrintCostEstimator.estimate(
                    PrintCostEstimator.Input(
                        pages = call.argument<Int>("pages") ?: 0,
                        copies = call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES) ?: 1,
                        colorPages = call.argument<Int>("colorPages") ?: 0,
                        paperType = call.argument<String>(FlutterUiBridgeContract.ARG_PAPER_TYPE),
                        paperCostByType = call.argument<Map<*, *>>("paperCostByType")?.entries
                            ?.mapNotNull { (k, v) ->
                                val key = (k as? String)?.trim().orEmpty()
                                val price = (v as? Number)?.toDouble()
                                if (key.isEmpty() || price == null || !price.isFinite() || price < 0.0) null else key to price
                            }?.toMap().orEmpty(),
                        paperCostPerSheet = call.argument<Number>("paperCostPerSheet")?.toDouble(),
                        pageCost = call.argument<Number>("pageCost")?.toDouble(),
                        colorSurchargePerPage = call.argument<Number>("colorSurchargePerPage")?.toDouble(),
                        tonerCostPerPercent = call.argument<Number>("tonerCostPerPercent")?.toDouble(),
                        measuredTonerPercentPerPage = call.argument<Number>("measuredTonerPercentPerPage")?.toDouble(),
                        actualConsumptionMeasured = call.argument<Boolean>("actualConsumptionMeasured") == true,
                        currency = call.argument<String>("currency").orEmpty()
                    )
                )
                if (estimate == null) {
                    mapOf("available" to false, "reason" to "NO_USER_PRICE_OR_MEASURED_CONSUMPTION")
                } else {
                    mapOf(
                        "available" to true,
                        "currency" to estimate.currency,
                        "sheets" to estimate.sheets,
                        "total" to estimate.total,
                        "basis" to estimate.basis.name,
                        "breakdown" to estimate.breakdown,
                        "explanation" to estimate.explanation
                    )
                }
            }

            FlutterUiBridgeContract.METHOD_UNDO_PRINT_HOLD -> respondAsync(result) {
                val id = call.argument<String>("holdId").orEmpty()
                val outcome = UndoHoldRegistry.undo(applicationContext, id)
                mapOf("outcome" to outcome.name, "hold" to UndoHoldRegistry.state(id))
            }

            FlutterUiBridgeContract.METHOD_GET_UNDO_HOLD_STATE ->
                // 34.2: the hold's answer carries the journal's own stage for the job it dispatched, read
                // from the repository's journal under the key the dispatch recorded. One answer, so the
                // card follows the printer without a second channel or a second poller.
                result.success(
                    UndoHoldRegistry.state(call.argument<String>("holdId").orEmpty()) { key ->
                        repo.journalEntry(key)
                    }
                )

            FlutterUiBridgeContract.METHOD_TAKE_DROPPED_UNDO_HOLDS -> respondAsync(result) {
                UndoHoldRegistry.takeDropped(applicationContext)
            }

            // ---- Spec 50.32-50.37: hold a waiting job until a stated condition ----
            // The registry holds the job in the print queue, reports signals, and re-checks every claim. A
            // refusal says why in "code", and nothing here ever sends a job: only a release the registry
            // accepts lets the queue run it.
            FlutterUiBridgeContract.METHOD_HOLD_JOB_UNTIL_CONDITION -> respondAsync(result) {
                val at = call.argument<String>(FlutterUiBridgeContract.ARG_HOLD_AT)
                com.mtolba.printerhubpro.core.ArrivalHolds.get(applicationContext).create(
                    jobId = call.argument<String>(FlutterUiBridgeContract.ARG_JOB_ID).orEmpty(),
                    kind = call.argument<String>(FlutterUiBridgeContract.ARG_HOLD_KIND).orEmpty(),
                    value = call.argument<String>(FlutterUiBridgeContract.ARG_HOLD_VALUE).orEmpty(),
                    atMs = com.mtolba.printerhubpro.core.ArrivalHoldRegistry.parseIsoUtc(at),
                    timeoutMinutes = call.argument<Number>(FlutterUiBridgeContract.ARG_HOLD_TIMEOUT_MINUTES)?.toInt() ?: 0,
                    reason = call.argument<String>(FlutterUiBridgeContract.ARG_HOLD_REASON).orEmpty(),
                ).toMap()
            }

            FlutterUiBridgeContract.METHOD_RELEASE_HELD_JOB -> respondAsync(result) {
                com.mtolba.printerhubpro.core.ArrivalHolds.get(applicationContext).release(
                    holdId = call.argument<String>(FlutterUiBridgeContract.ARG_HOLD_ID).orEmpty(),
                    mode = call.argument<String>(FlutterUiBridgeContract.ARG_HOLD_MODE).orEmpty(),
                ).toMap()
            }

            FlutterUiBridgeContract.METHOD_CANCEL_HELD_JOB -> respondAsync(result) {
                com.mtolba.printerhubpro.core.ArrivalHolds.get(applicationContext).cancel(
                    call.argument<String>(FlutterUiBridgeContract.ARG_HOLD_ID).orEmpty()
                ).toMap()
            }

            FlutterUiBridgeContract.METHOD_GET_ARRIVAL_HOLDS -> respondAsync(result) {
                com.mtolba.printerhubpro.core.ArrivalHolds.get(applicationContext).getHolds()
            }

            FlutterUiBridgeContract.METHOD_TAKE_DROPPED_ARRIVAL_HOLDS -> respondAsync(result) {
                com.mtolba.printerhubpro.core.ArrivalHolds.get(applicationContext).takeDropped()
            }

            FlutterUiBridgeContract.METHOD_SUBMIT_PRINT_PLAN -> respondAsync(result) {
                // The first job is where a notification means something: "your print finished" is the
                // message this permission exists for. Asked here, once per install, never at launch.
                requestNotificationPermissionOnce()
                submitPrintPlan(call)
            }

            FlutterUiBridgeContract.METHOD_CANCEL_JOB -> respondAsync(result) {
                val jobId = call.argument<String>(FlutterUiBridgeContract.ARG_JOB_ID)
                    ?: error("jobId is required")
                val reason =
                    call.argument<String>("reason").orEmpty().ifBlank { "Cancelled by user" }
                val canceled = repo.cancelJob(jobId, reason).getOrThrow()
                val settings = repo.settings.first()
                val mapped = mapJobsWithRetryEligibility(listOf(canceled), settings).firstOrNull()
                mapOf(
                    "ok" to true,
                    "job" to (mapped ?: FlutterUiBridgeMapper.jobFullSummary(canceled))
                )
            }

            FlutterUiBridgeContract.METHOD_RETRY_JOB -> respondAsync(result) {
                val jobId = call.argument<String>(FlutterUiBridgeContract.ARG_JOB_ID)
                    ?: error("jobId is required")
                // A USB printer needs its permission before the retry sends, same as a first print.
                repo.jobs.first().firstOrNull { it.id == jobId }?.printerId?.let { ensureUsbReadyById(it) }
                val retry = repo.retryJob(jobId)
                val interrupted = retry.exceptionOrNull() as? com.mtolba.printerhubpro.printing.InterruptedSendException
                if (interrupted != null) {
                    // Nothing was sent. The UI shows the existing resume/resend choice for this key.
                    return@respondAsync PrintSubmitResults.interruptedSendDecisionRequired(interrupted.key, interrupted.message)
                        .toMutableMap().apply { put("ok", false) }
                }
                val deferred = retry.exceptionOrNull() as? com.mtolba.printerhubpro.printing.SendDeferredWhileHeld
                if (deferred != null) {
                    // Still waiting on its hold: nothing was sent, nothing failed, and the job keeps its place.
                    val settings = repo.settings.first()
                    return@respondAsync PrintSubmitResults.deferredWhileHeld(deferred.jobId).toMutableMap().apply {
                        put("job", mapJobsWithRetryEligibility(repo.jobs.first(), settings, limit = 1).firstOrNull())
                    }
                }
                retry.getOrThrow()
                val settings = repo.settings.first()
                val latestMapped = mapJobsWithRetryEligibility(repo.jobs.first(), settings, limit = 1).firstOrNull()
                mapOf(
                    "ok" to true,
                    "job" to latestMapped
                )
            }

            FlutterUiBridgeContract.METHOD_GET_FINISHED_PRINTS -> respondAsync(result) {
                val limit = call.argument<Int>(FlutterUiBridgeContract.ARG_LIMIT) ?: 20
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)?.takeIf { it.isNotBlank() }
                val fileType = call.argument<String>(FlutterUiBridgeContract.ARG_FILE_TYPE)?.takeIf { it.isNotBlank() }
                mapOf(
                    "ok" to true,
                    "prints" to com.mtolba.printerhubpro.printing.FinishedPrints
                        .list(repo.jobs.first(), printerId, fileType, limit)
                        .map { com.mtolba.printerhubpro.printing.FinishedPrints.toMap(it) }
                )
            }

            FlutterUiBridgeContract.METHOD_GET_LAST_SUCCESSFUL_SETTINGS -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)?.takeIf { it.isNotBlank() }
                    ?: error("printerId is required")
                val fileType = call.argument<String>(FlutterUiBridgeContract.ARG_FILE_TYPE)?.takeIf { it.isNotBlank() }
                    ?: error("fileType is required")
                val hit = com.mtolba.printerhubpro.printing.FinishedPrints.lastSuccessful(repo.jobs.first(), printerId, fileType)
                mapOf(
                    "ok" to true,
                    "found" to (hit != null),
                    "print" to hit?.let { com.mtolba.printerhubpro.printing.FinishedPrints.toMap(it) }
                )
            }

            FlutterUiBridgeContract.METHOD_GET_REPRINT_DECISION -> respondAsync(result) {
                val jobId = call.argument<String>(FlutterUiBridgeContract.ARG_JOB_ID)
                    ?: error("jobId is required")
                val job = repo.jobs.first().firstOrNull { it.id == jobId }
                    ?: return@respondAsync mapOf("ok" to false, "code" to com.mtolba.printerhubpro.flutter.ReprintGate.JOB_NOT_FOUND,
                        "message" to "No such job.")
                val decision = repo.reprintDecision(job)
                mapOf(
                    "ok" to true,
                    "allowed" to decision.allowed,
                    "needsConfirmation" to decision.needsConfirmation,
                    "reasonAr" to decision.reasonAr
                )
            }

            FlutterUiBridgeContract.METHOD_REPRINT_JOB -> respondAsync(result) {
                val gate = com.mtolba.printerhubpro.flutter.ReprintGate
                val jobId = call.argument<String>(FlutterUiBridgeContract.ARG_JOB_ID)
                    ?: error("jobId is required")
                val confirmed = call.argument<Boolean>(FlutterUiBridgeContract.ARG_CONFIRMED) == true
                val job = repo.jobs.first().firstOrNull { it.id == jobId }
                    ?: return@respondAsync mapOf("ok" to false, "code" to gate.JOB_NOT_FOUND, "message" to "No such job.")
                // 1. Cheap refusals first: nothing is probed or sent for them.
                gate.beforeProbe(repo.reprintDecision(job), confirmed)?.let {
                    return@respondAsync mapOf("ok" to false, "code" to it.code, "message" to it.message)
                }
                val printerId = job.printerId
                val printer = printerId?.let { id -> repo.printers.first().firstOrNull { it.id == id } }
                    ?: return@respondAsync mapOf("ok" to false, "code" to gate.PRINTER_NOT_FOUND,
                        "message" to "The printer of this job is no longer saved.", "printerId" to printerId)
                // A USB printer needs its permission before anything is sent, same as a first print.
                ensureUsbReadyById(printer.id)
                // 2. The printer's state NOW: a live lookup, then the stored result it just wrote. A failed lookup is "not read".
                val settings = repo.settings.first()
                val lookupOk = runCatching {
                    repo.testPrinter(printer, settings, saveResult = true, allowOnlineEnrichment = false)
                }.isSuccess
                val stateNow = if (lookupOk) repo.printers.first().firstOrNull { it.id == printer.id }?.onlineTruth else null
                gate.afterProbe(stateNow)?.let {
                    return@respondAsync mapOf("ok" to false, "code" to it.code, "message" to it.message,
                        "printerId" to printer.id, "printerState" to stateNow)
                }
                // 3. Send. The repository reprints the cached file of the last job (see the report: printer defaults apply).
                val sent = repo.reprintLastJob(repo.printers.first(), repo.settings.first())
                if (sent.isFailure) {
                    return@respondAsync mapOf("ok" to false, "code" to "REPRINT_FAILED",
                        "message" to (sent.exceptionOrNull()?.message ?: "Reprint failed."), "printerId" to printer.id)
                }
                val latestMapped = mapJobsWithRetryEligibility(repo.jobs.first(), repo.settings.first(), limit = 1).firstOrNull()
                mapOf("ok" to true, "job" to latestMapped)
            }

            FlutterUiBridgeContract.METHOD_GET_PRINTER_DIAGNOSTICS -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("Printer not found")
                diagnosticsSnapshot(printer)
            }

            FlutterUiBridgeContract.METHOD_GET_SCANNER_CAPABILITIES -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("Printer not found")
                val host = printer.endpointHost.ifBlank { printer.ip }
                val caps = ScannerCapabilityProbe.probeFirst(host, esclPorts(printer.endpointPort), timeoutMs = 1500)
                mapOf(
                    "available" to caps.available,
                    "protocol" to caps.protocol,
                    "sourceUrl" to caps.sourceUrl,
                    "resolutionsDpi" to caps.resolutionsDpi,
                    "colorModes" to caps.colorModes,
                    "pageSizes" to caps.pageSizes,
                    "flatbed" to caps.flatbed,
                    "adf" to caps.adf,
                    "duplex" to caps.duplex,
                    "reason" to caps.reason,
                    "colorModeTokens" to caps.colorModeTokens,
                    "supportedFormats" to caps.supportedFormats,
                    "adfDuplexer" to caps.adfDuplexer,
                    "feederCapacity" to caps.feederCapacity,
                    "platenMaxWidth" to caps.platenMaxWidth,
                    "platenMaxHeight" to caps.platenMaxHeight,
                    "adfMaxWidth" to caps.adfMaxWidth,
                    "adfMaxHeight" to caps.adfMaxHeight
                )
            }

            FlutterUiBridgeContract.METHOD_SCAN_ONE_PAGE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("Printer not found")
                val host = printer.endpointHost.ifBlank { printer.ip }
                val ports = esclPorts(printer.endpointPort)
                // Phase 16: re-probe so the scan only asks for what the scanner advertises.
                val caps = ScannerCapabilityProbe.probeFirst(host, ports, timeoutMs = 1500)
                if (!caps.available) {
                    // 16a7: the same map the scan itself builds, so the UI never sees a key missing
                    // just because the probe failed first.
                    return@respondAsync com.mtolba.printerhubpro.scan.DocumentResult(
                        available = false,
                        ok = false,
                        reason = caps.reason
                    ).toBridgeMap()
                }
                val port = Regex(":(\\d+)/").find(caps.sourceUrl)?.groupValues?.get(1)?.toIntOrNull() ?: ports.first()
                // 16a16: the scan's stop, made real. The flag is set when this bridge job is cancelled,
                // which is what the screen going away or the activity stopping does, and the copy loop
                // checks it per 16 KB chunk. Before this the call passed no `cancelled` at all, so it was
                // `{ false }` and a blocking socket read could not be stopped.
                val scanStop = com.mtolba.printerhubpro.scan.ScanCancellation.flagFor(
                    kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                        ?: error("a scan must run inside a coroutine, or it cannot be stopped")
                )
                // 16a10: an interrupted or cancelled scan call is its own answer, not a bridge error.
                val scan = try {
                    EslScanTransport.scanDocument(
                    host = host,
                    port = port,
                    outputDir = File(cacheDir, "scans"),
                    request = com.mtolba.printerhubpro.scan.EslScanPlan.Request(
                        // A chosen default and a request for the scan geometry, not a reported scanner capability.
                        paperSize = call.argument<String>("paperSize") ?: "A4",
                        useAdf = call.argument<Boolean>("useAdf") == true,
                        duplex = call.argument<Boolean>("duplex") == true,
                        resolutionDpi = call.argument<Int>("resolutionDpi") ?: 300,
                        colorMode = call.argument<String>("colorMode") ?: "RGB24"
                    ),
                    caps = caps,
                    cancelled = { scanStop.get() }
                    )
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@respondAsync com.mtolba.printerhubpro.scan.DocumentResult(
                        available = true,
                        ok = false,
                        reason = FlutterUiBridgeContract.ErrorCodes.SCAN_CANCELLED
                    ).toBridgeMap()
                } catch (cancelled: java.util.concurrent.CancellationException) {
                    // 16a11: only a scan that was stopped on purpose is SCAN_CANCELLED. If the coroutine
                    // itself is no longer active, this is a real cancellation and must propagate.
                    val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                    if (job != null && !job.isActive) throw cancelled
                    return@respondAsync com.mtolba.printerhubpro.scan.DocumentResult(
                        available = true,
                        ok = false,
                        reason = FlutterUiBridgeContract.ErrorCodes.SCAN_CANCELLED
                    ).toBridgeMap()
                }
                // One builder for every scan result: dpiUsed, adjustedFrom and suggestedDpi always
                // arrive, whatever branch produced the result. A scan that really produced a file is
                // renamed to the rules' scan name, and the name travels with it so the UI never has to
                // show a random id.
                val named = com.mtolba.printerhubpro.brain.ScanNaming.renameScanned(scan.outputPath)
                scan.copy(outputPath = named).toBridgeMap() +
                    ("fileName" to com.mtolba.printerhubpro.brain.ScanNaming.fileNameOf(named))
            }

            FlutterUiBridgeContract.METHOD_DETECT_BLANK_PAGES -> respondAsync(result) {
                blankPagesMap(printSourceSession)
            }

            // Row 43.1: accounting defaults per printer. The PIN is never here: spec 43 keeps it per job.
            FlutterUiBridgeContract.METHOD_GET_PRINTER_ACCOUNTING -> respondAsync(result) {
                val id = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                val d = com.mtolba.printerhubpro.printing.PrinterAccountingDefaults.forPrinter(id)
                mapOf(
                    "printerId" to id,
                    "accountId" to (d?.accountId ?: ""),
                    "accountingUserId" to (d?.accountingUserId ?: ""),
                    "hasDefaults" to (d != null)
                )
            }

            FlutterUiBridgeContract.METHOD_SET_PRINTER_ACCOUNTING -> respondAsync(result) {
                val id = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                val account = call.argument<String>(FlutterUiBridgeContract.ARG_ACCOUNT_ID) ?: ""
                val user = call.argument<String>(FlutterUiBridgeContract.ARG_ACCOUNTING_USER_ID) ?: ""
                val err = com.mtolba.printerhubpro.printing.PrinterAccountingDefaults.put(id, account, user)
                mapOf("ok" to (err == null), "error" to err)
            }

            FlutterUiBridgeContract.METHOD_GET_PREVIEW_SUMMARY -> respondAsync(result) {
                val session = printSourceSession
                val pages = session?.let { it.selectedPages.size.takeIf { n -> n > 0 } ?: it.totalPages.takeIf { n -> n > 0 } }
                val copies = call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES) ?: 1
                val estimateMap: Map<String, Any?> = if (session == null) {
                    mapOf("available" to false, "reason" to "NO_SOURCE")
                } else if (pages == null) {
                    mapOf("available" to false, "reason" to "PAGE_COUNT_UNKNOWN")
                } else if (!CostEstimationSwitch.isOn(repo.settings.first())) {
                    mapOf("available" to false, "reason" to "COST_ESTIMATION_OFF")
                } else {
                    val e = PrintCostEstimator.estimate(
                        PrintCostEstimator.Input(
                            pages = pages,
                            copies = copies,
                            colorPages = call.argument<Int>("colorPages") ?: 0,
                            paperType = call.argument<String>(FlutterUiBridgeContract.ARG_PAPER_TYPE),
                            paperCostByType = call.argument<Map<*, *>>("paperCostByType")?.entries
                                ?.mapNotNull { (k, v) ->
                                    val key = (k as? String)?.trim().orEmpty()
                                    val price = (v as? Number)?.toDouble()
                                    if (key.isEmpty() || price == null || !price.isFinite() || price < 0.0) null else key to price
                                }?.toMap().orEmpty(),
                            paperCostPerSheet = call.argument<Number>("paperCostPerSheet")?.toDouble(),
                            pageCost = call.argument<Number>("pageCost")?.toDouble(),
                            colorSurchargePerPage = call.argument<Number>("colorSurchargePerPage")?.toDouble(),
                            tonerCostPerPercent = call.argument<Number>("tonerCostPerPercent")?.toDouble(),
                            measuredTonerPercentPerPage = call.argument<Number>("measuredTonerPercentPerPage")?.toDouble(),
                            actualConsumptionMeasured = call.argument<Boolean>("actualConsumptionMeasured") == true,
                            currency = call.argument<String>("currency").orEmpty()
                        )
                    )
                    if (e == null) {
                        mapOf("available" to false, "reason" to "NO_USER_PRICE_OR_MEASURED_CONSUMPTION")
                    } else mapOf(
                        "available" to true, "currency" to e.currency,
                        // sheets: pages x copies is not a sheet count (duplex, odd pages); engine fills it.
                        "sheets" to null,
                        "total" to e.total, "basis" to e.basis.name,
                        "breakdown" to e.breakdown, "explanation" to e.explanation
                    )
                }
                mapOf(
                    "sourceId" to (session?.let { sourceIdOf(it) } ?: ""),
                    "hasSource" to (session != null),
                    // null = unknown, never 0
                    "totalPages" to session?.totalPages?.takeIf { it > 0 },
                    "selectedPagesCount" to session?.selectedPages?.size?.takeIf { it > 0 },
                    "sizeBytes" to session?.sizeBytes?.takeIf { it >= 0 },
                    "estimate" to (estimateMap + ESTIMATOR_FACTS_UNKNOWN),
                    "blankPages" to blankPagesMap(session)
                )
            }

            // Row 3.1: Android print services installed on the phone. No API lists their printers.
            "listPrintServices" -> respondAsync(result) {
                com.mtolba.printerhubpro.intake.PrintServiceDirectory.list(applicationContext).map { it.toMap() }
            }

            "openPrintServiceAddPrinters" -> {
                val pkg = call.argument<String>("packageName").orEmpty()
                result.success(
                    com.mtolba.printerhubpro.intake.PrintServiceDirectory.open(this, pkg),
                )
            }

            // Row 3.1: NFC tag reading. Answer is a code: LISTENING, NO_NFC_HARDWARE or NFC_DISABLED.
            "startNfcTagListening" -> result.success(
                mapOf("status" to nfcTagListener.start()),
            )

            "stopNfcTagListening" -> {
                nfcTagListener.stop()
                result.success(mapOf("status" to "STOPPED"))
            }

            FlutterUiBridgeContract.METHOD_SET_QUICK_PRINT_CARD_AVAILABLE -> {
                quickPrintCardAvailable = call.argument<Boolean>(FlutterUiBridgeContract.ARG_ENABLED) ?: false
                // A file that arrived before the card was ready rings the doorbell now.
                if (quickPrintCardAvailable && pendingExternalUris.isNotEmpty()) {
                    eventSink?.success(mapOf("type" to FlutterUiBridgeContract.EVENT_TYPE_SHARED_FILE))
                }
                result.success(mapOf("ok" to true, "enabled" to quickPrintCardAvailable))
            }

            FlutterUiBridgeContract.METHOD_VALIDATE_PRINT_SETTINGS -> respondAsync(result) { validatePrintSettings(call) }

            FlutterUiBridgeContract.METHOD_GET_PRINT_PRESETS -> respondAsync(result) { getPrintPresets(call) }

            FlutterUiBridgeContract.METHOD_GET_PRESET_ADJUSTMENTS_FOR_JOB -> respondAsync(result) {
                val jobId = call.argument<String>(FlutterUiBridgeContract.ARG_JOB_ID)
                    ?.takeIf { it.isNotBlank() } ?: error("jobId is required")
                com.mtolba.printerhubpro.flutter.PrintPresetsPayload.jobAdjustments(
                    jobId, repo.presetAdjustmentsForJob(jobId)
                )
            }

            FlutterUiBridgeContract.METHOD_TAKE_PENDING_SHARED_FILE -> respondAsync(result) {
                val uris = pendingExternalUris
                val first = uris.firstOrNull()
                // The card-available flag gates the doorbell above, never this answer. A share that
                // launched the app asks this question before the share card has ever been mounted,
                // so gating the answer on that flag told Flutter "no file" on every cold start: the
                // app came up on Home and the shared document was gone with no card and no message.
                // printer-sim run 38 measured it - SEND at 19:36:31, process 12232 up at +3s290ms,
                // the preview wait's own dump showing Home, 4 minutes of nothing after that.
                Log.i(SHARE_TAG, "takePendingSharedFile: pending=" + uris.size +
                    " cardMounted=" + quickPrintCardAvailable +
                    " answering=" + (if (first == null) "none" else "file"))
                if (first == null) {
                    com.mtolba.printerhubpro.flutter.SharedFilePayload.of(0, null, null, null, null, null, null)
                } else {
                    // A content:// URI the app cannot read used to throw straight out of here. The
                    // channel error made Flutter read it as "no file", so a share that cold-started
                    // the app vanished with no card and no message. Report it as a share that is
                    // waiting but unreadable instead, so the UI can say what happened.
                    try {
                        val meta = PrintDocumentHelper.readFileMeta(applicationContext, first)
                        val verdict = com.mtolba.printerhubpro.printing.SourceFormatPolicy.classify(meta.displayName, meta.mimeType)
                        // 50.34: the page count is read here, on the pass that already reads the name,
                        // so the confirm card has the number before the file is opened. A PDF or an
                        // image is counted; anything whose count depends on layout says so instead.
                        val pages = com.mtolba.printerhubpro.printing.SharedFilePages.read(
                            applicationContext, first, meta.displayName, meta.mimeType
                        )
                        com.mtolba.printerhubpro.flutter.SharedFilePayload.of(
                            uris.size, meta.displayName, meta.mimeType, meta.sizeBytes,
                            verdict.status.name, verdict.label, verdict.note,
                            pages.count, pages.status, pages.note
                        )
                    } catch (error: Throwable) {
                        mapOf(
                            "hasFile" to false,
                            "count" to uris.size,
                            "fileName" to (first.lastPathSegment?.substringAfterLast('/') ?: ""),
                            "note" to "SHARED_FILE_READ_FAILED: " + error.javaClass.simpleName
                        )
                    }
                }
            }

            FlutterUiBridgeContract.METHOD_CONFIRM_SHARED_FILE -> respondAsync(result) {
                // The waiting file is cleared only after preparation succeeds (PendingSharedFileConfirm),
                // so a failed confirm can be retried or dismissed.
                com.mtolba.printerhubpro.flutter.PendingSharedFileConfirm.confirm(
                    waiting = { pendingExternalUris },
                    clear = { done -> pendingExternalUris = pendingExternalUris.filterNot { it in done } },
                    prepare = { uri ->
                        val session = try {
                            preparePrintSourceSession(uri)
                        } catch (error: Throwable) {
                            printSourceSession = null
                            lastPreviewFailure = error.message ?: "Failed to prepare shared source"
                            throw error
                        }
                        printSourceSession = session
                        lastPreviewFailure = null
                        previewStateMap(session)
                    }
                )
            }

            FlutterUiBridgeContract.METHOD_DISMISS_SHARED_FILE -> {
                pendingExternalUris = emptyList()
                result.success(mapOf("ok" to true))
            }

            FlutterUiBridgeContract.METHOD_TAKE_PENDING_SHARED_LINK -> {
                val link = pendingSharedLink
                pendingSharedLink = null
                result.success(link.orEmpty())
            }

            // Row 52.23: extracted article text -> PDF in the link cache; the Flutter side then
            // calls useScannedFile with the returned path. Literal name: not in FlutterUiBridgeContract.
            // 52.19b: the call's own page settings (marginMm, fontPt, pageWidthMm - the names
            // estimateArticlePages already uses) are read here and carried into the render. Before this the
            // op took the text alone, so every article was laid out on A4 whatever the person had chosen.
            "renderArticleToPdf" -> respondAsync(result) {
                @Suppress("UNCHECKED_CAST")
                val args = (call.arguments as? Map<String, *>) ?: emptyMap<String, Any?>()
                com.mtolba.printerhubpro.printing.ArticleRenderBridge.handle(args) { request ->
                    val rendered = com.mtolba.printerhubpro.printing.ArticlePdfRenderer.render(
                        request,
                        File(cacheDir, "scans/links"),
                        com.mtolba.printerhubpro.printing.BundledPdfTypeface.load(applicationContext)
                    )
                    com.mtolba.printerhubpro.printing.ArticleRenderReply(
                        rendered.file.absolutePath,
                        rendered.pages
                    )
                }
            }

            FlutterUiBridgeContract.METHOD_CANCEL_URL_FETCH -> {
                val token = call.argument<String>("token").orEmpty()
                val flag = urlFetchCancel[token]
                flag?.set(true)
                result.success(mapOf("found" to (flag != null)))
            }

            FlutterUiBridgeContract.METHOD_FETCH_URL_FOR_PRINT -> respondAsync(result) {
                val url = call.argument<String>("url").orEmpty()
                // Optional token: without it the call behaves exactly as before (no events, no cancel).
                val token = call.argument<String>("token")?.takeIf { it.isNotBlank() }
                val cancelFlag = token?.let { java.util.concurrent.atomic.AtomicBoolean(false).also { f -> urlFetchCancel[it] = f } }
                val r = try {
                    com.mtolba.printerhubpro.network.UrlPrintFetcher.fetch(
                        url,
                        File(cacheDir, "scans/links"),
                        onProgress = if (token == null) null else { bytes, total ->
                            runOnUiThread {
                                eventSink?.success(
                                    mapOf(
                                        "type" to FlutterUiBridgeContract.EVENT_TYPE_URL_FETCH_PROGRESS,
                                        "token" to token,
                                        "bytes" to bytes,
                                        "total" to total // null = server did not say; never 0
                                    )
                                )
                            }
                        },
                        isCancelled = { cancelFlag?.get() == true }
                    )
                } finally {
                    token?.let { urlFetchCancel.remove(it) }
                }
                mapOf(
                    "ok" to r.ok,
                    "reason" to r.reason,
                    "outputPath" to r.outputPath,
                    "contentType" to r.contentType,
                    "bytes" to r.bytes,
                    "finalUrl" to r.finalUrl,
                    "insecure" to r.insecure
                )
            }

            FlutterUiBridgeContract.METHOD_USE_SCANNED_FILE -> respondAsync(result) {
                val path = call.argument<String>("outputPath")?.trim().orEmpty()
                val file = File(path)
                if (!file.isFile || file.length() <= 0L) error("Scanned file is missing or empty")
                val uri = FileProvider.getUriForFile(
                    applicationContext,
                    "${applicationContext.packageName}.fileprovider",
                    file
                )
                val session = preparePrintSourceSession(uri)
                printSourceSession = session
                previewStateMap(session)
            }

            // Row 50.2: reuse the last printed document. Only the last file job is kept (the repo says so),
            // and only if the file is still there. A missing file is an answer, not a session.
            FlutterUiBridgeContract.METHOD_USE_LAST_DOCUMENT -> respondAsync(result) {
                val path = repo.settings.first().lastJobFilePath?.trim().orEmpty()
                if (path.isEmpty()) {
                    return@respondAsync mapOf("ok" to false, "code" to "LAST_DOCUMENT_NONE",
                        "message" to "No previous document is recorded.")
                }
                val file = File(path)
                if (!file.isFile || file.length() <= 0L) {
                    return@respondAsync mapOf("ok" to false, "code" to "LAST_DOCUMENT_MISSING",
                        "message" to "The last printed file is no longer on this device.")
                }
                val uri = runCatching {
                    FileProvider.getUriForFile(applicationContext, "${applicationContext.packageName}.fileprovider", file)
                }.getOrNull() ?: return@respondAsync mapOf("ok" to false, "code" to "LAST_DOCUMENT_NOT_SERVABLE",
                    "message" to "The last printed file cannot be opened from its saved location.")
                val session = preparePrintSourceSession(uri)
                printSourceSession = session
                previewStateMap(session) + mapOf("ok" to true)
            }

            FlutterUiBridgeContract.METHOD_CAPTURE_CAMERA_SCAN -> captureCameraScan(result)

            FlutterUiBridgeContract.METHOD_CAPTURE_STILL_PHOTO -> captureStillPhoto(result)

            FlutterUiBridgeContract.METHOD_READ_SCREEN_TEXT -> readScreenText(call, result)

            FlutterUiBridgeContract.METHOD_IS_DOCUMENT_SCANNER_AVAILABLE ->
                result.success(isDocumentScannerAvailable())

            FlutterUiBridgeContract.METHOD_SCAN_DOCUMENT_WITH_CAMERA -> scanDocumentWithCamera(result)

            FlutterUiBridgeContract.METHOD_REBUILD_SCAN_PDF_FROM_PAGES -> rebuildScanPdfFromPages(call, result)

            FlutterUiBridgeContract.METHOD_DISCARD_SCAN_PAGES -> discardScanPages(call, result)

            // Backward-compatible bridge call used by older Flutter screens.
            FlutterUiBridgeContract.METHOD_SUBMIT_PRINT -> respondAsync(result) {
                val printerId = call.argument<String>("printerId") ?: error("printerId is required")
                val filePath = call.argument<String>("filePath") ?: error("filePath is required")
                val copies = call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES) ?: 1
                val pageRange = call.argument<String>("pageRange") ?: "All"
                val traceId = "FLUTTER_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
                ensureUsbReadyById(printerId)
                repo.submitPrint(printerId, filePath, copies, pageRange, traceId).getOrThrow()
                val transport = repo.transportFor(traceId)
                mapOf(
                    "ok" to true,
                    "traceId" to traceId,
                    "transportEncrypted" to transport["transportEncrypted"],
                    "transportNote" to transport["transportNote"]
                )
            }

            FlutterUiBridgeContract.METHOD_SUBMIT_COPY_PAGES -> respondAsync(result) {
                val printerId = call.argument<String>("printerId") ?: error("printerId is required")
                val pagePaths = call.argument<List<String>>("pagePaths").orEmpty()
                val choice = CopyChoice(
                    copies = call.argument<Int>("copies") ?: 1,
                    paperSize = call.argument<String>("paperSize")?.takeIf { it.isNotBlank() },
                    colorMode = call.argument<String>("colorMode")?.takeIf { it.isNotBlank() },
                    duplex = call.argument<Boolean>("duplex") ?: false
                )
                // What the printer itself reported. Anything it did not report stays null here, and the set
                // then refuses that option instead of the app offering it and the printer ignoring it.
                val caps = ReportedCopyCapabilities(
                    paperSizes = call.argument<List<String>>("paperSizes"),
                    colorModes = call.argument<List<String>>("colorModes"),
                    duplexSupported = call.argument<Boolean>("duplexSupported"),
                    maxCopies = call.argument<Int>("maxCopies")
                )
                when (val decision = CopyJob.decide(pagePaths, choice, caps)) {
                    is CopyJob.Decision.Refused -> mapOf("ok" to false, "error" to decision.code)
                    is CopyJob.Decision.Accepted -> {
                        ensureUsbReadyById(printerId)
                        val out = File(File(cacheDir, "copies"), "copy-${System.currentTimeMillis()}.pdf")
                        val paperUsed = CopyDocumentComposer.paperSizeUsed(decision.choice.paperSize)
                        if (!CopyDocumentComposer.compose(decision.pages, decision.choice.paperSize, out)) {
                            mapOf("ok" to false, "error" to "COPY_PAGES_UNREADABLE")
                        } else {
                            val traceId =
                                "FLUTTER_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
                            // Every setting this screen offers travels with the job: the overrides sit on
                            // top of the stored preset and go through the same canonical plan, so the paper
                            // size, colour, duplex, quality and media type the printer receives are the ones
                            // the user chose here, not the preset's.
                            val overrides = com.mtolba.printerhubpro.printing.PrintJobOverrides(
                                paperSize = copyPaperSize(decision.choice.paperSize),
                                colorMode = copyColorMode(decision.choice.colorMode),
                                duplexMode = if (decision.choice.duplex) DuplexMode.DUPLEX_LONG else DuplexMode.SIMPLEX,
                                quality = copyQuality(call.argument<String>("quality")),
                                mediaType = call.argument<String>("mediaType")?.takeIf { it.isNotBlank() }
                            )
                            repo.submitPrint(
                                printerId,
                                out.absolutePath,
                                decision.choice.copies,
                                "All",
                                traceId,
                                overrides
                            ).getOrThrow()
                            val transport = repo.transportFor(traceId)
                            mapOf(
                                "ok" to true,
                                "traceId" to traceId,
                                "pageCount" to decision.pages.size,
                                "paperSizeUsed" to paperUsed,
                                "transportEncrypted" to transport["transportEncrypted"],
                                "transportNote" to transport["transportNote"]
                            )
                        }
                    }
                }
            }

            FlutterUiBridgeContract.METHOD_SAVE_APP_SETTINGS -> respondAsync(result) {
                val aiProviderId = call.argument<String>("aiProviderId")
                val aiEnabled = call.argument<Boolean>("aiEnabled")
                val ippJobPollingEnabled = call.argument<Boolean>("ippJobPollingEnabled")
                val ippAllowSelfSignedTls = call.argument<Boolean>("ippAllowSelfSignedTls")
                val eventNotificationsEnabled = call.argument<Boolean>("eventNotificationsEnabled")
                val darkMode = call.argument<Boolean>("darkMode")
                // Row 50.79: the theme as a choice, not only as a boolean. Absent means "not sent".
                val themeMode = call.argument<String>("themeMode")
                val snmpEnabled = call.argument<Boolean>("snmpEnabled")
                val snmpCommunity = call.argument<String>("snmpCommunity")
                val lanDiscoveryEnabled = call.argument<Boolean>("lanDiscoveryEnabled")
                val mdnsEnabled = call.argument<Boolean>("mdnsEnabled")
                val vendorFallbackEnabled = call.argument<Boolean>("vendorFallbackEnabled")
                val suggestionsEnabled = call.argument<Boolean>("suggestionsEnabled")
                val useLastSettings = call.argument<Boolean>("useLastSettings")
                val saveRecentFiles = call.argument<Boolean>("saveRecentFiles")
                val privacyLogEnabled = call.argument<Boolean>("privacyLogEnabled")
                val securityLockEnabled = call.argument<Boolean>("securityLockEnabled")
                val foregroundFriendlyTasks = call.argument<Boolean>("foregroundFriendlyTasks")
                val quickTextTemplate = call.argument<String>("quickTextTemplate")
                val costCurrency = call.argument<String>("costCurrency")
                val paperCostPerSheet = call.argument<Double>("paperCostPerSheet")
                val pageCost = call.argument<Double>("pageCost")
                val colorSurchargePerPage = call.argument<Double>("colorSurchargePerPage")
                val tonerCostPerPercent = call.argument<Double>("tonerCostPerPercent")
                // 18.1: absent means "not sent", which must not flip the user's switch; false is a real off.
                val costEstimationEnabled = call.argument<Boolean>("costEstimationEnabled")
                val paperCostByType = call.argument<Map<*, *>>("paperCostByType")?.entries
                    ?.mapNotNull { (k, v) ->
                        val key = (k as? String)?.trim().orEmpty()
                        val price = (v as? Number)?.toDouble()
                        if (key.isEmpty() || price == null || !price.isFinite() || price < 0.0) null else key to price
                    }?.toMap()
                val defaultSubnet = call.argument<String>("defaultSubnet")
                val scanStart = call.argument<Int>("scanStart")
                val scanEnd = call.argument<Int>("scanEnd")
                val scanTimeoutMs = call.argument<Int>("timeoutMs")
                val jobRetentionDays = call.argument<Int>("jobRetentionDays")
                // Absent means "not sent": it must not change the stored value. The port is clamped here
                // as well as in repo.startLocalWebService, so the snapshot never reports a port the service did not use.
                val advancedWebFingerprint = call.argument<Boolean>("advancedWebFingerprint")
                val localWebServicePort = call.argument<Int>("localWebServicePort")
                val localWebServicePairingRequired = call.argument<Boolean>("localWebServicePairingRequired")
                val current = repo.settings.first()
                val updated = ScanSettingsRules.apply(current, defaultSubnet, scanStart, scanEnd, scanTimeoutMs)
                    .copy(jobRetentionDays = JobRetentionRules.apply(current.jobRetentionDays, jobRetentionDays)).copy(
                    aiProviderId = aiProviderId ?: current.aiProviderId,
                    aiEnabled = aiEnabled ?: current.aiEnabled,
                    ippJobPollingEnabled = ippJobPollingEnabled ?: current.ippJobPollingEnabled,
                    ippAllowSelfSignedTls = ippAllowSelfSignedTls ?: current.ippAllowSelfSignedTls,
                    eventNotificationsEnabled = eventNotificationsEnabled ?: current.eventNotificationsEnabled,
                    darkMode = themeMode?.let {
                        com.mtolba.printerhubpro.data.ThemeModeSetting.isDark(it)
                    } ?: darkMode ?: current.darkMode,
                    themeMode = themeMode?.let {
                        com.mtolba.printerhubpro.data.ThemeModeSetting.normalized(it)
                    } ?: current.themeMode,
                    snmpEnabled = snmpEnabled ?: current.snmpEnabled,
                    snmpCommunity = snmpCommunity?.ifBlank { current.snmpCommunity } ?: current.snmpCommunity,
                    lanDiscoveryEnabled = lanDiscoveryEnabled ?: current.lanDiscoveryEnabled,
                    mdnsEnabled = mdnsEnabled ?: current.mdnsEnabled,
                    vendorFallbackEnabled = vendorFallbackEnabled ?: current.vendorFallbackEnabled,
                    suggestionsEnabled = suggestionsEnabled ?: current.suggestionsEnabled,
                    useLastSettings = useLastSettings ?: current.useLastSettings,
                    saveRecentFiles = saveRecentFiles ?: current.saveRecentFiles,
                    privacyLogEnabled = privacyLogEnabled ?: current.privacyLogEnabled,
                    securityLockEnabled = securityLockEnabled ?: current.securityLockEnabled,
                    foregroundFriendlyTasks = foregroundFriendlyTasks ?: current.foregroundFriendlyTasks,
                    quickTextTemplate = quickTextTemplate?.ifBlank { current.quickTextTemplate } ?: current.quickTextTemplate,
                    costCurrency = costCurrency ?: current.costCurrency,
                    paperCostPerSheet = paperCostPerSheet ?: current.paperCostPerSheet,
                    pageCost = pageCost ?: current.pageCost,
                    colorSurchargePerPage = colorSurchargePerPage ?: current.colorSurchargePerPage,
                    tonerCostPerPercent = tonerCostPerPercent ?: current.tonerCostPerPercent,
                    costEstimationEnabled = costEstimationEnabled ?: current.costEstimationEnabled,
                    paperCostByType = paperCostByType ?: current.paperCostByType,
                    advancedWebFingerprint = advancedWebFingerprint ?: current.advancedWebFingerprint,
                    localWebServicePort = localWebServicePort?.coerceIn(1025, 65535) ?: current.localWebServicePort,
                    localWebServicePairingRequired = localWebServicePairingRequired ?: current.localWebServicePairingRequired
                )
                repo.saveSettings(updated)
                // If the prune refuses, the choice is put back so the screen reports it was not kept.
                val kept = if (updated.jobRetentionDays != current.jobRetentionDays && repo.pruneJobsByRetention() < 0) {
                    repo.saveSettings(updated.copy(jobRetentionDays = current.jobRetentionDays))
                    updated.copy(jobRetentionDays = current.jobRetentionDays)
                } else {
                    updated
                }
                FlutterUiBridgeMapper.settingsSnapshot(kept, webService = webServiceStateMap())
            }

            FlutterUiBridgeContract.METHOD_AI_HEALTH_CHECK -> respondAsync(result) {
                val snapshot = repo.runAiHealthCheck()
                mapOf(
                    "enabled" to snapshot.enabled,
                    "optedIn" to snapshot.optedIn,
                    "providerId" to snapshot.providerId,
                    "hasApiKey" to snapshot.hasApiKey,
                    "healthy" to snapshot.healthy,
                    "available" to snapshot.available,
                    "reason" to snapshot.reason,
                    "lastCheckedAt" to snapshot.lastCheckedAt
                )
            }

            FlutterUiBridgeContract.METHOD_AI_EXPLAIN_PRINTER -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("Printer not found")
                val response = repo.aiExplainPrinter(printer).getOrThrow()
                mapOf(
                    "summary" to response.summary,
                    "confirmedFacts" to response.confirmedFacts.map { aiFactMap(it) },
                    "inferredPossibilities" to response.inferredPossibilities.map { aiFactMap(it) },
                    "unknowns" to response.unknowns,
                    "recommendations" to response.recommendations,
                    "caution" to response.caution,
                    "providerId" to response.providerId,
                    "traceId" to response.traceId,
                    "latencyMs" to response.latencyMs
                )
            }

            // Manual Add Printer "test connection": validate synchronously so a bad
            // host yields a specific error code, then probe off the main thread via
            // respondAsync (Dispatchers.IO).
            FlutterUiBridgeContract.METHOD_PROBE_HOST_ADDRESS -> {
                val host = call.argument<String>(FlutterUiBridgeContract.ARG_HOST)?.trim().orEmpty()
                if (host.isEmpty()) {
                    result.error(
                        "invalid_host",
                        "probeHostAddress requires a non-empty 'host' argument (IP or hostname)",
                        null
                    )
                } else {
                    val requestedPort = call.argument<Int>(FlutterUiBridgeContract.ARG_PORT) ?: 0
                    val timeoutMs = (call.argument<Int>(FlutterUiBridgeContract.ARG_TIMEOUT_MS)
                        ?: ProbeHostAddressSupport.DEFAULT_TIMEOUT_MS)
                        .coerceIn(100, 10_000)
                    respondAsync(result) {
                        // One interface list per request, built once and handed to both probes, so
                        // the two cannot disagree about where they may leave. Empty when the
                        // platform gave nothing: the engine reads that as "we could not tell".
                        val interfacesJson = runCatching {
                            com.mtolba.printerhubpro.network.NetworkInterfaceFacts.toJson(
                                com.mtolba.printerhubpro.network.NetworkInterfaceFacts.read(
                                    this@FlutterFrontendActivity
                                )
                            )
                        }.getOrDefault("")
                        ProbeHostAddressSupport.buildResponse(
                            host = host,
                            requestedPort = requestedPort,
                            probeHost = {
                                RustNetBridge.probeHost(
                                    host,
                                    ProbeHostAddressSupport.HOST_PROBE_PROFILE,
                                    timeoutMs,
                                    interfacesJson
                                )
                            },
                            probePorts = { ports ->
                                RustNetBridge.adaptiveProbeMany(host, ports, timeoutMs)
                            }
                        )
                    }
                }
            }

            FlutterUiBridgeContract.METHOD_AI_CHAT -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                val message = call.argument<String>(FlutterUiBridgeContract.ARG_MESSAGE)?.trim().orEmpty()
                if (message.isBlank()) error("message is required")
                val printer = printerId?.takeIf { it.isNotBlank() }?.let { id ->
                    repo.printers.first().firstOrNull { it.id == id }
                }
                val historyRaw: List<*>? = call.argument(FlutterUiBridgeContract.ARG_HISTORY)
                val history = (historyRaw ?: emptyList<Any>())
                    .mapNotNull { item ->
                        (item as? Map<*, *>)?.let { entry ->
                            com.mtolba.printerhubpro.ai.AiChatMessage(
                                role = entry["role"]?.toString().orEmpty().ifBlank { "user" },
                                text = entry["text"]?.toString().orEmpty(),
                                timestamp = (entry["timestamp"] as? Number)?.toLong()
                                    ?: System.currentTimeMillis()
                            )
                        }
                    }
                val response = repo.aiChatWithPrinter(printer, message, history).getOrThrow()
                mapOf(
                    "answer" to response.answer,
                    "providerId" to response.providerId,
                    "traceId" to response.traceId,
                    "latencyMs" to response.latencyMs
                )
            }

            // ---- Bridge Contract V2 §2: printer/job management methods ----

            FlutterUiBridgeContract.METHOD_SAVE_MANUAL_PRINTER -> respondAsync(result) {
                val name = call.argument<String>(FlutterUiBridgeContract.ARG_NAME)?.trim().orEmpty()
                val host = call.argument<String>(FlutterUiBridgeContract.ARG_HOST)?.trim().orEmpty()
                if (name.isBlank()) error("name is required")
                if (host.isBlank()) error("host is required")
                val port = call.argument<Int>(FlutterUiBridgeContract.ARG_PORT) ?: 0
                val protocol = call.argument<String>(FlutterUiBridgeContract.ARG_PROTOCOL)?.trim().orEmpty()
                val notes = call.argument<String>(FlutterUiBridgeContract.ARG_NOTES).orEmpty()
                // IPPS is IPP over TLS: PrinterProtocol cannot carry it (safeProtocol maps
                // anything outside AUTO/RAW/IPP/LPD to AUTO, which is how an IPPS entry used
                // to be saved as AUTO and never attempt TLS). Keep the protocol as IPP and
                // the TLS fact in endpointProtocolGuess, which resolvedIppUrl() reads for
                // the https scheme and port 443.
                val choice = com.mtolba.printerhubpro.model.ManualProtocolChoice.fromInput(protocol)
                val printer = PrinterDevice(
                    name = name,
                    ip = host,
                    notes = notes,
                    connectionType = "يدوي",
                    endpointHost = host,
                    endpointPort = port.coerceAtLeast(0).takeIf { it > 0 } ?: choice.endpointPort,
                    defaultProtocol = choice.defaultProtocol,
                    endpointProtocolGuess = choice.endpointProtocolGuess
                )
                // Reuses repo.saveDiscoveredPrinter so PrinterProfileEngine enrichment runs.
                repo.saveDiscoveredPrinter(printer)
                val saved = repo.printers.first().firstOrNull { it.ip == host }
                    ?: error("PRINTER_SAVE_FAILED")
                // A person who adds their only printer and then shares a file has already said which
                // printer they mean; asking again on the share card is the app being pedantic at the
                // moment they want to print. So a save makes its printer the default ONLY when nothing
                // is default yet: a default the user chose stays default, and a second save never
                // steals it. One rule for both ways a printer arrives - typed here, or found by a scan
                // - so it lives in the repository and this is the call, not a second copy of it.
                repo.adoptDefaultIfNone(listOf(saved.id))
                // 50.27, the missing half: the printer's own profile holds the two things the printers row has no
                // column for - the room or role in the person's words, and a photo of the spot. Both travel with
                // this save and are written here, in the same call that stored the printer, so a printer is never
                // saved without them and a second call cannot fail after the printer exists. Empty means the person
                // left it out, which the writer reads as "keep what is stored" rather than as a cleared value.
                com.mtolba.printerhubpro.data.PrinterProfileWriter(
                    dao = com.mtolba.printerhubpro.data.AppDatabase.get(applicationContext).printerProfileDao(),
                    photoDir = File(cacheDir, "printer_photos")
                ).save(
                    printerId = saved.id,
                    note = notes.ifBlank { null },
                    roomOrRole = call.argument<String>(FlutterUiBridgeContract.ARG_ROOM_OR_ROLE),
                    placePhotoSource = call.argument<String>(FlutterUiBridgeContract.ARG_PLACE_PHOTO_PATH)
                )
                val stored = repo.printers.first().firstOrNull { it.id == saved.id } ?: saved
                mapOf(
                    "ok" to true,
                    "printer" to FlutterUiBridgeMapper.printerSummary(stored).toMutableMap().apply {
                        put("hotspots", repo.visualHotspots(stored))
                    }
                )
            }

            FlutterUiBridgeContract.METHOD_DELETE_PRINTER -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("PRINTER_NOT_FOUND")
                repo.deletePrinter(printerId)
                mapOf("ok" to true)
            }

            FlutterUiBridgeContract.METHOD_TOGGLE_FAVORITE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("PRINTER_NOT_FOUND")
                repo.toggleFavorite(printerId)
                val updated = repo.printers.first().firstOrNull { it.id == printerId }
                mapOf("ok" to true, "isFavorite" to (updated?.isFavorite ?: false))
            }

            FlutterUiBridgeContract.METHOD_BIND_PRINTER_MODEL -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val modelName = call.argument<String>("modelName").orEmpty()
                val modelKey = call.argument<String>("modelProfileKey").orEmpty()
                // 52.11: the screen sends the candidates it displayed, and only one of them can be confirmed.
                // Without this the host binds any name it is handed, which is the state this row was in.
                val shown = call.argument<List<Map<String, Any?>>>("candidates").orEmpty().mapNotNull { m ->
                    val id = m["modelId"]?.toString()?.trim().orEmpty()
                    if (id.isEmpty()) {
                        null
                    } else {
                        ModelConfirmGate.Shown(
                            modelId = id,
                            name = m["name"]?.toString()?.takeIf { it.isNotBlank() } ?: id,
                            confidence = (m["confidence"] as? Number)?.toFloat() ?: 0f,
                            imageId = m["imageId"]?.toString()?.takeIf { it.isNotBlank() },
                            imageIsExactModel = m["imageIsExactModel"] as? Boolean ?: false
                        )
                    }
                }
                when (val decision = ModelConfirmGate.confirm(printerId, modelName.trim(), shown)) {
                    // 51.57: the reason is a CODE and the sentence is the screen's. This used to answer with an Arabic
                    // sentence written here, which an English screen printed after its own English words.
                    ModelConfirmGate.Outcome.NothingWasShown -> mapOf(
                        "ok" to false,
                        "error" to "MODEL_CONFIRM_REQUIRED"
                    )
                    ModelConfirmGate.Outcome.NotACandidate -> mapOf(
                        "ok" to false,
                        "error" to "MODEL_NOT_A_CANDIDATE"
                    )
                    is ModelConfirmGate.Outcome.Linked -> when (
                        val r = repo.bindPrinterModel(decision.deviceId, decision.modelId, modelKey)
                    ) {
                        is com.mtolba.printerhubpro.repo.ModelBindResult.Bound -> mapOf(
                            "ok" to true,
                            "boundModel" to r.device.catalogModelName,
                        )
                        is com.mtolba.printerhubpro.repo.ModelBindResult.Failed -> mapOf(
                            "ok" to false,
                            // 51.57: the code is the answer. The binder's own sentence stays inside the app, because
                            // a sentence composed on this side is in this side's language, not the screen's.
                            "error" to r.code,
                        )
                    }
                }
            }

            FlutterUiBridgeContract.METHOD_SET_DEFAULT_PRINTER -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("PRINTER_NOT_FOUND")
                repo.setDefaultPrinter(printerId)
                mapOf("ok" to true)
            }

            FlutterUiBridgeContract.METHOD_RESCAN_PRINTER -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("PRINTER_NOT_FOUND")
                val settings = repo.settings.first()
                repo.rescanPrinter(printer, settings)
                // The user asked about this printer, so ask the printer itself as well. It is skipped while a job for
                // this printer is in flight, and a failed query is reported in the reply instead of failing the rescan.
                val capabilityRefresh = RescanCapabilityRefresh.run(repo, printerId)
                val updated = repo.printers.first().firstOrNull { it.id == printerId } ?: printer
                mapOf(
                    "ok" to true,
                    "printer" to FlutterUiBridgeMapper.printerSummary(updated).toMutableMap().apply {
                        put("hotspots", repo.visualHotspots(updated))
                    },
                    "capabilityRefresh" to capabilityRefresh.toBridgeMap()
                )
            }

            FlutterUiBridgeContract.METHOD_PRINT_TEST_PAGE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("PRINTER_NOT_FOUND")
                ensureUsbReady(printer)
                repo.printTestPage(printer, repo.settings.first()).getOrThrow()
                // The repository records the job synchronously; report the newest job row
                // for this printer as the test-page job. No fabricated job ids.
                val jobId = repo.jobs.first()
                    .filter { it.printerId == printer.id }
                    .maxByOrNull { it.createdAt }
                    ?.id
                    .orEmpty()
                mapOf(
                    "ok" to true,
                    "jobId" to jobId,
                    "message" to "Test page submitted to ${printer.customName.ifBlank { printer.name }}."
                )
            }

            FlutterUiBridgeContract.METHOD_DELETE_JOB -> respondAsync(result) {
                val jobId = call.argument<String>(FlutterUiBridgeContract.ARG_JOB_ID)
                    ?: error("jobId is required")
                val doomed = repo.jobs.first().firstOrNull { it.id == jobId } ?: error("JOB_NOT_FOUND")
                repo.deleteJob(jobId)
                // 50.65: the job's thumbnail goes with it. The job is already gone, so a file that will not
                // delete does not fail the call; it is reported in the result instead of dropped.
                val thumbRemoved = thumbnailStore.delete(doomed.traceId)
                mapOf(
                    "ok" to true,
                    "thumbnailRemoved" to thumbRemoved.isSuccess,
                    "thumbnailError" to thumbRemoved.exceptionOrNull()?.message
                )
            }

            FlutterUiBridgeContract.METHOD_GET_JOB_GROUP_STATUS -> respondAsync(result) {
                val submissionKey = call.argument<String>(FlutterUiBridgeContract.ARG_SUBMISSION_KEY)
                    ?.trim().orEmpty()
                if (submissionKey.isBlank()) error("submissionKey is required")
                val status = repo.jobGroupStatus(submissionKey)
                    ?: return@respondAsync mapOf(
                        "ok" to false,
                        "available" to true,
                        "reason" to "JOB_NOT_SPLIT"
                    )
                mapOf(
                    "ok" to true,
                    "available" to true,
                    "groupKey" to status.groupKey,
                    "finished" to status.finished,
                    "parts" to status.parts.map { part ->
                        mapOf(
                            "printerId" to part.printerId,
                            "partIndex" to part.partIndex,
                            "stage" to part.stage.name,
                            // The plan's size, so a part whose plan was never recorded reports no
                            // counts instead of a zero the user would read as "already printed".
                            "totalUnits" to part.progress.totalUnits,
                            "confirmedUnits" to part.progress.lastConfirmedUnit,
                            "uncertainUnits" to part.progress.uncertainUnits,
                            "remainingUnits" to part.progress.remainingUnits
                        )
                    }
                )
            }

            FlutterUiBridgeContract.METHOD_CLEAR_JOBS -> respondAsync(result) {
                val deleted = repo.jobs.first().size
                repo.clearJobs()
                // 50.65: clear-all also clears the whole thumbnail folder, orphans included.
                val thumbsRemoved = thumbnailStore.deleteAll()
                mapOf(
                    "ok" to true,
                    "deleted" to deleted,
                    "thumbnailsRemoved" to thumbsRemoved.isSuccess,
                    "thumbnailError" to thumbsRemoved.exceptionOrNull()?.message
                )
            }

            FlutterUiBridgeContract.METHOD_EXPORT_DATA -> respondAsync(result) {
                val kind = call.argument<String>(FlutterUiBridgeContract.ARG_KIND)?.trim().orEmpty()
                exportData(kind)
            }

            FlutterUiBridgeContract.METHOD_IMPORT_DATA -> respondAsync(result) {
                val kind = call.argument<String>(FlutterUiBridgeContract.ARG_KIND)?.trim().orEmpty()
                importData(kind)
            }

            // ---- Bridge Contract V2 §2: AI key management ----

            FlutterUiBridgeContract.METHOD_SAVE_AI_API_KEY -> respondAsync(result) {
                val apiKey = call.argument<String>(FlutterUiBridgeContract.ARG_API_KEY)?.trim().orEmpty()
                if (apiKey.isBlank()) error("apiKey is required")
                val settings = repo.settings.first()
                val providerId = settings.aiProviderId.trim()
                repo.saveAiApiKey(providerId, apiKey).getOrThrow()
                mapOf("ok" to true, "providerId" to providerId)
            }

            FlutterUiBridgeContract.METHOD_GET_CLOUD_CONSENT_STATUS -> respondAsync(result) {
                cloudConsentBridge().status()
            }

            FlutterUiBridgeContract.METHOD_GRANT_CLOUD_CONSENT -> respondAsync(result) {
                cloudConsentBridge().grant(
                    call.argument<String>(FlutterUiBridgeContract.ARG_CONSENT_PROVIDER_ID),
                    call.argument<Number>(FlutterUiBridgeContract.ARG_CONSENT_VERSION)?.toInt()
                )
            }

            FlutterUiBridgeContract.METHOD_REVOKE_CLOUD_CONSENT -> respondAsync(result) {
                cloudConsentBridge().revoke(repo.settings.first().aiProviderId)
            }

            FlutterUiBridgeContract.METHOD_CLEAR_AI_API_KEY -> respondAsync(result) {
                val settings = repo.settings.first()
                val providerId = settings.aiProviderId.trim()
                repo.clearAiApiKey(providerId).getOrThrow()
                mapOf("ok" to true, "providerId" to providerId)
            }

            FlutterUiBridgeContract.METHOD_GET_AI_KEY_STATUS -> respondAsync(result) {
                val settings = repo.settings.first()
                val providerId = settings.aiProviderId.trim()
                val hasKey = repo.hasAiApiKey(providerId)
                // Present, Absent or Unreadable: "unreadable" is its own state, because the user
                // can only fix that one by clearing and typing the key again.
                val keyState = when (repo.cloudKeyState(providerId)) {
                    is AiKeyState.Present -> "PRESENT"
                    AiKeyState.Absent -> "ABSENT"
                    AiKeyState.Unreadable -> "UNREADABLE"
                }
                val payload = mutableMapOf<String, Any?>(
                    "ok" to true,
                    "hasKey" to hasKey,
                    "keyState" to keyState,
                    "providerId" to providerId
                )
                if (hasKey) {
                    payload["maskedPreview"] = repo.aiMaskedKeyPreview(providerId)
                }
                payload
            }

            // ---- Bridge Contract V2 §2: local web service ----

            FlutterUiBridgeContract.METHOD_SET_WEB_SERVICE_ENABLED -> respondAsync(result) {
                val enabled = call.argument<Boolean>(FlutterUiBridgeContract.ARG_ENABLED)
                    ?: error("enabled is required")
                val current = repo.settings.first()
                // repo.saveSettings starts/stops the LocalWebServiceBackend itself.
                repo.saveSettings(current.copy(localWebServiceEnabled = enabled))
                // The reply is what the service says about itself now. When that cannot be read, the old
                // map answered "off" and the screen flipped the switch back on a read that never happened;
                // an answer we do not have is reported as one we do not have.
                runCatching { repo.localWebServiceState() }.getOrNull()
                    ?: return@respondAsync mapOf(
                        "ok" to false,
                        "error" to "WEB_SERVICE_STATE_UNAVAILABLE",
                        "message" to "The service was asked to turn ${if (enabled) "on" else "off"} but did not report its state."
                    )
                mapOf("ok" to true, "webService" to webServiceStateMap())
            }

            FlutterUiBridgeContract.METHOD_GET_WEB_SERVICE_STATE -> respondAsync(result) {
                val base = webServiceStateMap()
                // S-4 (spec §22 add): the pairing code is shown ON-DEVICE only —
                // the HTTP endpoint /api/pair/start no longer returns it, so this
                // bridge mapping is the sole channel to the settings screen.
                // Empty while the service is not running (no usable code then).
                val state = runCatching { repo.localWebServiceState() }.getOrNull()
                val running = state?.running == true
                base + mapOf(
                    "pairingCode" to (if (running) state?.pairingCode.orEmpty() else ""),
                    "pairingExpiresAt" to (if (running) state?.pairingExpiresAt ?: 0L else 0L)
                )
            }

            // ---- PVI (PVI_DESIGN.md §2): fused visual profile ----

            FlutterUiBridgeContract.METHOD_GET_PRINTER_VISUAL_PROFILE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                if (printer == null) {
                    mapOf(
                        "ok" to false,
                        "printerId" to printerId,
                        "error" to "PRINTER_NOT_FOUND"
                    )
                } else {
                    // Phase 4g: ask the device itself for an icon first (IPP
                    // printer-icons / web-UI favicon); the builder falls back
                    // to the catalog/online image and then the user's photo.
                    val deviceIconCandidates = runCatching {
                        repo.probePrinterDeviceIconCandidates(printer)
                    }.getOrElse { emptyList() }
                    PrinterVisualProfileBuilder.build(
                        context = applicationContext,
                        printer = printer,
                        knowledgeCatalog = knowledgeCatalog,
                        profilesCatalog = modelProfilesCatalog,
                        deviceIconCandidates = deviceIconCandidates
                    )
                }
            }

            // ---- Branded Test Page (TolbaPrint Intelligent Printer Test &
            // Diagnostic Report). Additive V2-style methods; image resolution
            // reuses PrinterVisualProfileBuilder, submission reuses the CANONICAL
            // repo.submitPrint → buildCanonicalPrintPlan → submitCanonicalPrintPlan
            // path (submission guard + job tracking + truthful states apply).

            // ---- Bridge Contract Wave 2 (docs/WAVE2_CONTRACT.md) ----

            // I-4 (§15): rename a saved printer.
            FlutterUiBridgeContract.METHOD_RENAME_PRINTER -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val newName = call.argument<String>(FlutterUiBridgeContract.ARG_NEW_NAME).orEmpty()
                val updated = runCatching { repo.renamePrinter(printerId, newName) }.getOrElse { error ->
                    return@respondAsync mapOf("ok" to false, "error" to (error.message ?: "RENAME_FAILED"))
                }
                mapOf(
                    "ok" to true,
                    "printer" to FlutterUiBridgeMapper.printerSummary(updated).toMutableMap().apply {
                        put("hotspots", repo.visualHotspots(updated))
                    }
                )
            }

            // ---- Engine flags, secure print, interrupted-send choice (patch 6k) ----
            FlutterUiBridgeContract.METHOD_GET_ENGINE_FLAGS -> respondAsync(result) {
                mapOf(
                    "ok" to true,
                    "flags" to mapOf(
                        "securePrintPin" to true,
                        "securePrintRequiresIpp" to true,
                        // Whether a given printer honours job-password is NOT known to the engine.
                        "securePrintPrinterSupportKnown" to false,
                        "holdUntilJobRelease" to true,
                        "interruptedSendChoice" to true,
                        "pagesPrintedKnown" to false,
                        "resumeFromPageOnlyForPdf" to true,
                        "perPrinterSerialQueue" to true
                    )
                )
            }

            // ---- Spec 50.26-50.31: printer places and the device location they are measured from ----
            FlutterUiBridgeContract.METHOD_GET_PRINTER_PLACES -> respondAsync(result) {
                mapOf(
                    "ok" to true,
                    "places" to printerPlaces.all().values.map { placeMap(it) }
                )
            }

            FlutterUiBridgeContract.METHOD_SET_PRINTER_PLACE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID).orEmpty()
                if (printerId.isBlank()) {
                    return@respondAsync mapOf("ok" to false, "error" to "PRINTER_ID_REQUIRED")
                }
                val lat = call.argument<Double>(FlutterUiBridgeContract.ARG_LAT)
                val lon = call.argument<Double>(FlutterUiBridgeContract.ARG_LON)
                if (lat == null || lon == null) {
                    return@respondAsync mapOf("ok" to false, "error" to "PLACE_COORDINATES_REQUIRED")
                }
                val place = com.mtolba.printerhubpro.data.PrinterPlace(
                    printerId = printerId,
                    lat = lat,
                    lon = lon,
                    label = call.argument<String>(FlutterUiBridgeContract.ARG_PLACE_LABEL)
                )
                if (!printerPlaces.put(place)) {
                    // A coordinate that is not a place is refused here rather than stored as one and
                    // turned into a distance the user would believe.
                    return@respondAsync mapOf("ok" to false, "error" to "NOT_A_PLACE")
                }
                mapOf("ok" to true, "place" to placeMap(printerPlaces.get(printerId) ?: place))
            }

            FlutterUiBridgeContract.METHOD_CLEAR_PRINTER_PLACE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID).orEmpty()
                if (printerId.isBlank()) {
                    return@respondAsync mapOf("ok" to false, "error" to "PRINTER_ID_REQUIRED")
                }
                mapOf("ok" to printerPlaces.clear(printerId))
            }

            // Not respondAsync: the answer can only come from the system dialog, so it is resumed in
            // onRequestPermissionsResult rather than produced here.
            FlutterUiBridgeContract.METHOD_REQUEST_LOCATION_PERMISSION -> {
                if (hasLocationPermission()) {
                    result.success(mapOf("ok" to true, "granted" to true))
                } else if (pendingLocationPermissionResult != null) {
                    result.success(mapOf("ok" to false, "granted" to false, "error" to "ALREADY_ASKING"))
                } else {
                    pendingLocationPermissionResult = result
                    runOnUiThread {
                        ActivityCompat.requestPermissions(
                            this,
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            ),
                            REQUEST_LOCATION_PERMISSION
                        )
                    }
                }
            }

            FlutterUiBridgeContract.METHOD_GET_DEVICE_LOCATION -> respondAsync(result) { deviceLocationMap() }

            FlutterUiBridgeContract.METHOD_SET_SECURE_PRINT -> respondAsync(result) {
                val traceId = call.argument<String>(FlutterUiBridgeContract.ARG_REQUEST_TRACE_ID).orEmpty()
                val pin = call.argument<String>(FlutterUiBridgeContract.ARG_PIN).orEmpty()
                val hold = call.argument<String>(FlutterUiBridgeContract.ARG_HOLD_UNTIL).orEmpty()
                val protocol = runCatching {
                    PrinterProtocol.valueOf(call.argument<String>(FlutterUiBridgeContract.ARG_PROTOCOL).orEmpty().uppercase())
                }.getOrDefault(PrinterProtocol.AUTO)
                // 51.87: the intent travels with the values, so a hold the printer refused - or a
                // decision still open - still reaches the submit gate as a held job instead of an
                // ordinary print. Absent from an older screen means false, which is the old behaviour.
                val holdRequested = call.argument<Boolean>(FlutterUiBridgeContract.ARG_HOLD_REQUESTED) ?: false
                val error = repo.setSecurePrint(traceId, pin, hold, protocol, holdRequested)
                if (error == null) mapOf("ok" to true) else mapOf("ok" to false, "error" to error)
            }

            FlutterUiBridgeContract.METHOD_CLEAR_SECURE_PRINT -> respondAsync(result) {
                repo.clearSecurePrint(call.argument<String>(FlutterUiBridgeContract.ARG_REQUEST_TRACE_ID).orEmpty())
                mapOf("ok" to true)
            }

            // The offer, not the send: the confirm screen asks this before it shows a PIN field, so a
            // printer that never announced job-password never gets a field it cannot honour.
            FlutterUiBridgeContract.METHOD_SECURE_PRINT_OFFER -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID).orEmpty()
                if (printerId.isBlank()) {
                    return@respondAsync mapOf("ok" to false, "error" to "PRINTER_ID_REQUIRED")
                }
                val offer = repo.securePrintOffer(printerId)
                mapOf(
                    "ok" to true,
                    "state" to offer.state,
                    "maxPinLength" to offer.maxPinLength,
                    "holdSupported" to offer.holdSupported
                )
            }

            // The transport a job will use, before the user commits. transportEncrypted is null when it
            // cannot be known; the UI shows that as unknown, never as a guess.
            FlutterUiBridgeContract.METHOD_GET_TRANSPORT_PREVIEW -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID).orEmpty()
                if (printerId.isBlank()) {
                    return@respondAsync mapOf("ok" to false, "error" to "PRINTER_ID_REQUIRED")
                }
                val requested = safeProtocol(call.argument<String>(FlutterUiBridgeContract.ARG_PROTOCOL))
                val traceId = call.argument<String>(FlutterUiBridgeContract.ARG_REQUEST_TRACE_ID).orEmpty()
                val preview = repo.transportPreview(printerId, requested, traceId)
                    ?: return@respondAsync mapOf("ok" to false, "error" to "PRINTER_NOT_FOUND")
                // Unknown keys are left out, never sent empty.
                buildMap<String, Any> {
                    put("ok", true)
                    put("requested", preview.requested.name)
                    put("resolved", preview.resolved.name)
                    put("sequence", preview.sequence.map { it.name })
                    preview.transportEncrypted?.let { put("transportEncrypted", it) }
                    put("fallbackAllowed", preview.fallbackAllowed)
                    preview.reason?.let { put("reason", it.name) }
                }
            }

            FlutterUiBridgeContract.METHOD_GET_LOST_WAITING_JOBS -> respondAsync(result) {
                mapOf(
                    "ok" to true,
                    "items" to repo.lostWaitingJobs().map {
                        mapOf(
                            "id" to it.id, "submissionKey" to it.submissionKey, "printerId" to it.printerId,
                            "kind" to it.kind, "enqueuedAt" to it.enqueuedAt
                        )
                    }
                )
            }

            FlutterUiBridgeContract.METHOD_DISMISS_LOST_WAITING_JOBS -> respondAsync(result) {
                mapOf("ok" to true, "dismissed" to repo.dismissLostWaitingJobs())
            }

            FlutterUiBridgeContract.METHOD_EXPLAIN_PRINT_DECISION -> respondAsync(result) {
                val needs = JobNeeds(
                    finishing = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder.finishingToken(
                        call.argument<String>(FlutterUiBridgeContract.ARG_FINISHING)
                    ),
                    pages = call.argument<Int>(FlutterUiBridgeContract.ARG_PAGES)?.takeIf { it > 0 },
                    copies = (call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES) ?: 1).coerceIn(1, 999),
                    colorContent = call.argument<Boolean>(FlutterUiBridgeContract.ARG_COLOR_CONTENT),
                    wantsDuplex = call.argument<Boolean>(FlutterUiBridgeContract.ARG_WANTS_DUPLEX) ?: false,
                    mediaSize = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .mediaSizeToken(call.argument<String>(FlutterUiBridgeContract.ARG_MEDIA_SIZE)),
                    mediaType = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .mediaTypeOf(call.argument<String>(FlutterUiBridgeContract.ARG_MEDIA_TYPE).orEmpty()),
                    quality = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .qualityToken(call.argument<String>(FlutterUiBridgeContract.ARG_QUALITY))
                )
                val printerIds = call.argument<List<String>>(FlutterUiBridgeContract.ARG_PRINTER_IDS)
                printDecisionMap(repo.decidePrintTarget(needs, printerIds))
            }

            FlutterUiBridgeContract.METHOD_REVALIDATE_PRINT_DECISION -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID).orEmpty()
                if (printerId.isBlank()) error("printerId is required")
                val needs = JobNeeds(
                    finishing = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder.finishingToken(
                        call.argument<String>(FlutterUiBridgeContract.ARG_FINISHING)
                    ),
                    pages = call.argument<Int>(FlutterUiBridgeContract.ARG_PAGES)?.takeIf { it > 0 },
                    copies = (call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES) ?: 1).coerceIn(1, 999),
                    colorContent = call.argument<Boolean>(FlutterUiBridgeContract.ARG_COLOR_CONTENT),
                    wantsDuplex = call.argument<Boolean>(FlutterUiBridgeContract.ARG_WANTS_DUPLEX) ?: false,
                    mediaSize = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .mediaSizeToken(call.argument<String>(FlutterUiBridgeContract.ARG_MEDIA_SIZE)),
                    mediaType = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .mediaTypeOf(call.argument<String>(FlutterUiBridgeContract.ARG_MEDIA_TYPE).orEmpty()),
                    quality = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .qualityToken(call.argument<String>(FlutterUiBridgeContract.ARG_QUALITY))
                )
                // The decision the user is looking at, rebuilt from the fields the UI holds, then
                // re-checked against the printer's current stored state (spec §30.2).
                val previous = PrintDecisionRevalidation.fromUi(
                    printerId = printerId,
                    // The Dart side sends no name on this call: it sends an id and the engine holds
                    // the rest. Reading only "name" left the name null and put a hole in every
                    // message that interpolated it. Bridge name when one arrives, else the stored
                    // printer, else the id - never blank.
                    printerName = PrintDecisionNames.resolve(
                        call.argument<String>(FlutterUiBridgeContract.ARG_NAME),
                        runCatching { repo.getPrinter(printerId)?.name }.getOrNull(),
                        printerId
                    ),
                    trayId = call.argument<String>(FlutterUiBridgeContract.ARG_TRAY_ID),
                    trayName = call.argument<String>(FlutterUiBridgeContract.ARG_TRAY_NAME),
                    duplex = call.argument<Boolean>(FlutterUiBridgeContract.ARG_DUPLEX) ?: false,
                    color = call.argument<Boolean>(FlutterUiBridgeContract.ARG_COLOR) ?: false,
                    // 7b3: without these the previous side is always empty and a persistent warning
                    // re-asks forever. Absent reads as "nothing acknowledged", which re-asks.
                    // call.arguments is Any?: cast once here rather than passing an Any? into a
                    // Map<*, *> parameter, which does not compile.
                    shownWarnings = PrintDecisionRevalidation.RevalidationArgs.shownWarnings(
                        (call.arguments as? Map<*, *>).orEmpty()
                    ),
                    previouslyNeedsConfirmation = PrintDecisionRevalidation.RevalidationArgs.previouslyNeedsConfirmation(
                        (call.arguments as? Map<*, *>).orEmpty()
                    )
                )
                val fresh = repo.decidePrintTarget(needs, listOf(printerId))
                val revalidation = PrintDecisionRevalidation.compare(previous, fresh)
                printDecisionMap(fresh) + mapOf(
                    "valid" to revalidation.valid,
                    "mustReaskUser" to revalidation.mustReaskUser,
                    "changes" to revalidation.changes.map {
                        // 50.97: both sentences travel, so an English screen shows the engine's English
                        // instead of its Arabic. The code names the cause; the sentence stays the
                        // engine's own.
                        mapOf("code" to it.code, "text" to it.textAr, "textEn" to it.textEn, "source" to it.source)
                    }
                )
            }

            FlutterUiBridgeContract.METHOD_GET_INTERRUPTED_SENDS -> respondAsync(result) {
                // Spec 34: what the record can actually say about the jobs that were in flight.
                //
                // This used to answer with pagesPrintedKnown=false and interruptedAtPage=null under
                // the comment "the engine cannot know how many pages came out". That was true when it
                // was written and it is false for every job that recorded a plan: the checkpoint
                // carries confirmed units, units that may already be on paper, and units still to go.
                // Reporting a flat false threw all three away and told the UI to ask the user a
                // question the record could answer - and it read the same as "nothing printed", which
                // is a different answer from "we cannot tell you".
                //
                // So the report goes through as it comes: units stay null when no plan was recorded,
                // and pagesPrintedKnown says only what is true - that a confirmed count exists.
                val report = repo.interruptedAtStart()
                mapOf(
                    "ok" to true,
                    "items" to report.items.map { item ->
                        mapOf(
                            "submissionKey" to item.key,
                            "printerId" to item.printerId,
                            "attempt" to item.attempt,
                            "updatedAtMs" to item.recordedAtMs,
                            "detail" to item.recordedDetail,
                            // The state names what the evidence supports, so the UI does not have to
                            // infer it from three nullable numbers.
                            "state" to item.state.name,
                            // TERMINAL covers both COMPLETED and FAILED, so the state on its own cannot
                            // say which of the two happened. The stage goes through unchanged - not
                            // mapped onto another value, not substituted when there is none - so the UI
                            // can say which terminal outcome the record holds, and say nothing when the
                            // job is not terminal.
                            "stage" to item.stage.name,
                            // True only when a plan was recorded. False is not "nothing printed"; the
                            // units below are null in that case and the UI must say it cannot tell.
                            "pagesPrintedKnown" to (item.confirmedUnits != null),
                            "confirmedUnits" to item.confirmedUnits,
                            "uncertainUnits" to item.uncertainUnits,
                            "remainingUnits" to item.remainingUnits,
                            "totalUnits" to item.totalUnits,
                            // A single page number cannot be derived from unit counts, and inventing
                            // one would be the same lie in a different field. Null stays null.
                            "interruptedAtPage" to null
                        )
                    },
                    // Counts the UI would otherwise compute from a list it may render lazily.
                    "needsAttentionCount" to report.needsAttentionCount,
                    "unmeasuredCount" to report.unmeasuredCount
                )
            }

            FlutterUiBridgeContract.METHOD_PLAN_RESUME -> respondAsync(result) {
                val isPdf = call.argument<Boolean>(FlutterUiBridgeContract.ARG_IS_PDF) ?: false
                val capability = com.mtolba.printerhubpro.printing.ResumePlanner.capability(isPdf)
                if (capability == com.mtolba.printerhubpro.printing.ResumeCapability.RESEND_ALL_ONLY) {
                    return@respondAsync mapOf(
                        "ok" to true, "capability" to capability.name,
                        "plan" to mapOf("type" to "unsupported", "reason" to "Only PDFs can continue from a page.")
                    )
                }
                val originalRange = call.argument<String>(FlutterUiBridgeContract.ARG_ORIGINAL_RANGE).orEmpty()
                val totalPages = call.argument<Int>(FlutterUiBridgeContract.ARG_TOTAL_PAGES)
                val selection = call.argument<String>(FlutterUiBridgeContract.ARG_PAGE_SELECTION).orEmpty()
                if (selection.isNotBlank()) {
                    // Page list ("3-7, 9"): validated against the document, never guessed.
                    val selectionPlan = com.mtolba.printerhubpro.printing.planResumeSelection(
                        originalRange = originalRange,
                        totalPages = totalPages,
                        selection = selection
                    )
                    return@respondAsync mapOf(
                        "ok" to true,
                        "capability" to capability.name,
                        "plan" to if (selectionPlan.ok) {
                            mapOf(
                                "type" to "pageSelection",
                                "range" to selectionPlan.range,
                                "pages" to selectionPlan.pages,
                                "outsideOriginalSelection" to selectionPlan.outsideOriginalSelection,
                                "totalPagesKnown" to selectionPlan.totalPagesKnown
                            )
                        } else {
                            mapOf("type" to "invalidSelection", "reason" to (selectionPlan.error ?: ""))
                        }
                    )
                }
                val plan = com.mtolba.printerhubpro.printing.planContinueFrom(
                    originalRange,
                    totalPages,
                    call.argument<Int>(FlutterUiBridgeContract.ARG_START_PAGE) ?: 0
                )
                mapOf(
                    "ok" to true,
                    "capability" to capability.name,
                    "plan" to when (plan) {
                        is com.mtolba.printerhubpro.printing.ResumePlan.PageRange -> mapOf("type" to "pageRange", "range" to plan.range)
                        is com.mtolba.printerhubpro.printing.ResumePlan.NothingLeft -> mapOf("type" to "nothingLeft")
                        is com.mtolba.printerhubpro.printing.ResumePlan.Unsupported -> mapOf("type" to "unsupported", "reason" to plan.reason)
                    }
                )
            }

            FlutterUiBridgeContract.METHOD_RESOLVE_INTERRUPTED_SEND -> respondAsync(result) {
                val key = call.argument<String>(FlutterUiBridgeContract.ARG_SUBMISSION_KEY).orEmpty()
                val choice = when (call.argument<String>(FlutterUiBridgeContract.ARG_CHOICE)) {
                    "resendAll" -> com.mtolba.printerhubpro.printing.InterruptedChoice.ResendAll
                    "continueFromPage" -> com.mtolba.printerhubpro.printing.InterruptedChoice.ContinueFromPage(
                        call.argument<Int>(FlutterUiBridgeContract.ARG_PAGE) ?: 0
                    )
                    "pageSelection" -> {
                        val selectionPlan = com.mtolba.printerhubpro.printing.planResumeSelection(
                            originalRange = call.argument<String>(FlutterUiBridgeContract.ARG_ORIGINAL_RANGE).orEmpty(),
                            totalPages = call.argument<Int>(FlutterUiBridgeContract.ARG_TOTAL_PAGES),
                            selection = call.argument<String>(FlutterUiBridgeContract.ARG_PAGE_SELECTION).orEmpty()
                        )
                        if (!selectionPlan.ok) {
                            return@respondAsync mapOf(
                                "ok" to false,
                                "error" to "INVALID_SELECTION",
                                "reason" to (selectionPlan.error ?: "")
                            )
                        }
                        com.mtolba.printerhubpro.printing.InterruptedChoice.PageSelection(selectionPlan.range!!)
                    }
                    else -> return@respondAsync mapOf("ok" to false, "error" to "UNKNOWN_CHOICE")
                }
                if (repo.resolveInterruptedSend(key, choice)) mapOf("ok" to true)
                else mapOf("ok" to false, "error" to "NOT_PENDING_OR_INVALID")
            }

            FlutterUiBridgeContract.METHOD_VERIFY_TRAY_FOR_JOB -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID).orEmpty()
                if (printerId.isBlank()) error("printerId is required")
                val needs = JobNeeds(
                    finishing = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder.finishingToken(
                        call.argument<String>(FlutterUiBridgeContract.ARG_FINISHING)
                    ),
                    pages = call.argument<Int>(FlutterUiBridgeContract.ARG_PAGES)?.takeIf { it > 0 },
                    copies = (call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES) ?: 1).coerceIn(1, 999),
                    colorContent = call.argument<Boolean>(FlutterUiBridgeContract.ARG_COLOR_CONTENT),
                    wantsDuplex = call.argument<Boolean>(FlutterUiBridgeContract.ARG_WANTS_DUPLEX) ?: false,
                    mediaSize = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .mediaSizeToken(call.argument<String>(FlutterUiBridgeContract.ARG_MEDIA_SIZE)),
                    mediaType = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .mediaTypeOf(call.argument<String>(FlutterUiBridgeContract.ARG_MEDIA_TYPE).orEmpty()),
                    quality = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .qualityToken(call.argument<String>(FlutterUiBridgeContract.ARG_QUALITY))
                )
                val (verification, mono) = repo.verifyTrayForJob(
                    printerId = printerId,
                    trayId = call.argument<String>(FlutterUiBridgeContract.ARG_TRAY_ID),
                    needs = needs
                )
                mapOf(
                    "ok" to true,
                    "compatible" to verification.compatible,
                    "reasons" to verification.reasons.map {
                        mapOf("code" to it.code, "text" to it.textAr, "source" to it.source)
                    },
                    "warnings" to verification.warnings.map {
                        mapOf("code" to it.code, "text" to it.textAr, "source" to it.source)
                    },
                    "monochromeSuggestion" to mono?.let {
                        mapOf("code" to it.code, "text" to it.textAr, "source" to it.source)
                    }
                )
            }

            FlutterUiBridgeContract.METHOD_RECORD_PRINT_DECISION -> respondAsync(result) {
                val needs = JobNeeds(
                    finishing = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder.finishingToken(
                        call.argument<String>(FlutterUiBridgeContract.ARG_FINISHING)
                    ),
                    pages = call.argument<Int>(FlutterUiBridgeContract.ARG_PAGES)?.takeIf { it > 0 },
                    copies = (call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES) ?: 1).coerceIn(1, 999),
                    colorContent = call.argument<Boolean>(FlutterUiBridgeContract.ARG_COLOR_CONTENT),
                    wantsDuplex = call.argument<Boolean>(FlutterUiBridgeContract.ARG_WANTS_DUPLEX) ?: false,
                    mediaSize = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .mediaSizeToken(call.argument<String>(FlutterUiBridgeContract.ARG_MEDIA_SIZE)),
                    mediaType = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .mediaTypeOf(call.argument<String>(FlutterUiBridgeContract.ARG_MEDIA_TYPE).orEmpty()),
                    quality = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder
                        .qualityToken(call.argument<String>(FlutterUiBridgeContract.ARG_QUALITY)),
                    selectedPages = call.argument<Int>(FlutterUiBridgeContract.ARG_SELECTED_PAGES)?.takeIf { it > 0 }
                )
                // Row 50.25: the page decision travels with the decision record - the range the job will
                // carry, and the blank pages the scan found for THIS source. The scan is the one the screen
                // already ran; a source that was never scanned records null rather than an empty list.
                val decisionSession = printSourceSession
                val scannedForRecord = decisionSession?.let { s ->
                    lastBlankScan?.takeIf { it.first == sourceIdOf(s) }?.second
                }
                val record = repo.recordPrintDecision(
                    needs = needs,
                    printerIds = call.argument<List<String>>(FlutterUiBridgeContract.ARG_PRINTER_IDS),
                    submissionKey = call.argument<String>(FlutterUiBridgeContract.ARG_SUBMISSION_KEY),
                    pageRange = decisionSession?.pageRange,
                    blankPages = scannedForRecord
                )
                mapOf("ok" to true, "id" to record.id, "createdAt" to record.createdAt)
            }

            FlutterUiBridgeContract.METHOD_PRINT_DECISION_HISTORY -> respondAsync(result) {
                val items = repo.printDecisionHistory(
                    limit = call.argument<Int>(FlutterUiBridgeContract.ARG_LIMIT) ?: 50,
                    printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                )
                mapOf(
                    "ok" to true,
                    "items" to items.map {
                        mapOf(
                            "id" to it.id,
                            "printerId" to it.printerId,
                            "printerName" to it.printerName,
                            "createdAt" to it.createdAt,
                            "submissionKey" to it.submissionKey,
                            "confidence" to it.confidence,
                            "needsJson" to it.needsJson,
                            "decisionJson" to it.decisionJson,
                            "schemaVersion" to it.schemaVersion
                        )
                    }
                )
            }

            FlutterUiBridgeContract.METHOD_SET_INTERRUPTED_DIALOG_AVAILABLE -> respondAsync(result) {
                repo.setInterruptedSendDialogAvailable(call.argument<Boolean>(FlutterUiBridgeContract.ARG_ENABLED) ?: false)
                mapOf("ok" to true)
            }

            // Phase 2c: save/clear the printer login used for IPP auth.
            FlutterUiBridgeContract.METHOD_SAVE_PRINTER_CREDENTIALS -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val user = call.argument<String>(FlutterUiBridgeContract.ARG_AUTH_USER).orEmpty()
                val password = call.argument<String>(FlutterUiBridgeContract.ARG_AUTH_PASSWORD).orEmpty()
                val clear = call.argument<Boolean>(FlutterUiBridgeContract.ARG_CLEAR) ?: false
                val updated = runCatching { repo.savePrinterCredentials(printerId, user, password, clear) }
                    .getOrElse { error ->
                        return@respondAsync mapOf("ok" to false, "error" to (error.message ?: "CREDENTIALS_SAVE_FAILED"))
                    }
                mapOf(
                    "ok" to true,
                    "printer" to FlutterUiBridgeMapper.printerSummary(updated).toMutableMap().apply {
                        put("hotspots", repo.visualHotspots(updated))
                    }
                )
            }

            // Spec §5.1: user-chosen printer photo.
            FlutterUiBridgeContract.METHOD_PICK_PRINTER_IMAGE -> {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                if (printerId.isNullOrBlank()) {
                    result.error("bad_args", "printerId is required", null)
                } else {
                    pickPrinterImage(printerId, result)
                }
            }

            FlutterUiBridgeContract.METHOD_CLEAR_PRINTER_IMAGE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                PrinterVisualProfileBuilder.clearUserImage(applicationContext, printerId)
                mapOf("ok" to true)
        }

            // Spec 22/42 (4o2): TLS pin status / explicit trust / clear.
            FlutterUiBridgeContract.METHOD_GET_TLS_PIN_STATUS -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                repo.tlsPinStatusById(printerId)
            }

            FlutterUiBridgeContract.METHOD_TRUST_PRINTER_TLS_CERT -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                // The fingerprint the user was shown; the pin is refused if the printer no longer presents it.
                val shown = call.argument<String>(FlutterUiBridgeContract.ARG_FINGERPRINT).orEmpty()
                repo.trustTlsCertificateById(printerId, shown)
            }

            FlutterUiBridgeContract.METHOD_CLEAR_PRINTER_TLS_PIN -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                repo.clearTlsPinById(printerId)
            }

            FlutterUiBridgeContract.METHOD_GET_NETWORK_TRUST -> respondAsync(result) {
                repo.getNetworkTrust()
            }

            FlutterUiBridgeContract.METHOD_CONFIRM_TRUSTED_NETWORK -> respondAsync(result) {
                val networkId = call.argument<String>("networkId") ?: error("networkId is required")
                repo.confirmTrustedNetwork(networkId)
            }

            FlutterUiBridgeContract.METHOD_ACKNOWLEDGE_SCAN_NOTICE -> respondAsync(result) {
                repo.acknowledgeScanNotice()
            }

            FlutterUiBridgeContract.METHOD_GET_RECOVERY_PLAN -> respondAsync(result) {
                val originalKey = call.argument<String>("originalKey") ?: error("originalKey is required")
                // 50.45: the printer the user picked on the reroute card, when there is one. It narrows the plan to
                // that printer and never widens it; the payload echoes it back so the card can say whether the plan
                // honoured the pick or came back with no target.
                val preferredTargetPrinterId = call.argument<String>(
                    FlutterUiBridgeContract.ARG_PREFERRED_TARGET_PRINTER_ID
                )
                com.mtolba.printerhubpro.flutter.RecoveryPlanPayload.of(
                    repo.recoveryPlanFor(originalKey, preferredTargetPrinterId = preferredTargetPrinterId),
                    repo.recoveryEvidenceGaps(originalKey),
                    preferredTargetPrinterId = preferredTargetPrinterId
                )
            }

            // 34.25 answer path: the screen's answer to a plan it showed. The repository rebuilds the plan at this
            // moment and refuses with PLAN_CHANGED when it now names a different printer than the screen displayed,
            // so the answer is never applied to a plan that moved. A decline is recorded and sends nothing; only an
            // approval continues the job. RecoveryAnswerRequest keeps the refusal code for the screen.
            FlutterUiBridgeContract.METHOD_ANSWER_RECOVERY_PLAN -> respondAsync(result) {
                val settings = repo.settings.first()
                com.mtolba.printerhubpro.flutter.RecoveryAnswerRequest.run(
                    originalKey = call.argument<String>("originalKey"),
                    approved = call.argument<Boolean>("approved"),
                    expectedTargetPrinterId = call.argument<String>("expectedTargetPrinterId"),
                    answer = { key, decision, expected ->
                        repo.answerRecoveryPlan(key, decision, expected, settings)
                    },
                    refusal = { e -> (e as? com.mtolba.printerhubpro.repo.PrinterRepository.RecoveryPartRefused)?.code }
                )
            }

            // 50.45 resend-unconfirmed: the one path that sends pages the printer never confirmed. The repository
            // rebuilds the plan, refuses when it has no unconfirmed units or when the target moved, grants the one-shot
            // approval the send itself consumes, and builds the part from the unconfirmed units alone.
            // UncertainResendRequest holds the explicit gate and keeps the refusal code for the screen.
            FlutterUiBridgeContract.METHOD_RESEND_UNCERTAIN_UNITS -> respondAsync(result) {
                val settings = repo.settings.first()
                com.mtolba.printerhubpro.flutter.UncertainResendRequest.run(
                    originalKey = call.argument<String>("originalKey"),
                    expectedTargetPrinterId = call.argument<String>("expectedTargetPrinterId"),
                    explicit = call.argument<Boolean>("explicit"),
                    resend = { key, expected ->
                        repo.resendUncertainUnits(key, expected, settings)
                    },
                    refusal = { e -> (e as? com.mtolba.printerhubpro.repo.PrinterRepository.RecoveryPartRefused)?.code }
                )
            }

            // 8.30-8.32 office note: the sentence the screen shows is the host's own route decision,
            // never the screen's reading of an extension list. Same resolution as the send, so the
            // promise and the job cannot drift apart.
            FlutterUiBridgeContract.METHOD_OFFICE_ROUTE_NOTE -> respondAsync(result) {
                repo.officeRouteNote(
                    fileName = call.argument<String>("fileName").orEmpty(),
                    printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                )
            }

            // 33.1/33.2/33.3: the rows come from the process-wide queue and its one scheduler (QueueRuntime), so the
            // estimates are the scheduler's and the operations this path cannot honour are named. The percentage
            // still comes from the repository's own rows, the one place that computes it.
            FlutterUiBridgeContract.METHOD_GET_QUEUE_ROWS -> respondAsync(result) {
                val names = repo.printers.first().associate { it.id to it.name }
                val queue = com.mtolba.printerhubpro.repo.PrintJobQueueHolder.queue
                val jobs = queue.snapshot()
                com.mtolba.printerhubpro.printing.QueueRuntime.queueRowsPayload(
                    jobs = jobs,
                    printerNames = names,
                    percents = com.mtolba.printerhubpro.printing.QueueRuntime.percentsFrom(repo.queueRows()),
                    nowMs = System.currentTimeMillis(),
                    holds = com.mtolba.printerhubpro.printing.QueueRuntime.holdsFor(queue, jobs),
                    jobHolds = queue.jobHoldReasons()
                )
            }

            // Spec 33.1: the user holds one waiting job, or releases one they held. The reason is required
            // by the queue, so a held job always carries one; a job that is not waiting refuses rather than
            // reporting a hold it did not take.
            FlutterUiBridgeContract.METHOD_HOLD_PRINT_JOB -> respondAsync(result) {
                val jobId = call.argument<String>(FlutterUiBridgeContract.ARG_JOB_ID).orEmpty()
                val reason = call.argument<String>(FlutterUiBridgeContract.ARG_HOLD_REASON).orEmpty()
                val queue = com.mtolba.printerhubpro.repo.PrintJobQueueHolder.queue
                mapOf("ok" to queue.holdJob(jobId, reason))
            }

            FlutterUiBridgeContract.METHOD_RELEASE_PRINT_JOB -> respondAsync(result) {
                val jobId = call.argument<String>(FlutterUiBridgeContract.ARG_JOB_ID).orEmpty()
                val queue = com.mtolba.printerhubpro.repo.PrintJobQueueHolder.queue
                mapOf("ok" to queue.releaseJob(jobId))
            }

            // 33.5: what the last health pass said, or ok=false NOT_MEASURED_YET when none has run. Never "healthy" by absence.
            FlutterUiBridgeContract.METHOD_GET_QUEUE_HEALTH -> respondAsync(result) {
                com.mtolba.printerhubpro.printing.QueueRuntime.healthPayload()
            }

            // 33.4: read-only suggestion. Printer snapshots come from the one builder, PrintDecisionInputs.snapshot;
            // needs come from the journal checkpoint, and a job without them is reported, not guessed.
            FlutterUiBridgeContract.METHOD_GET_QUEUE_DISTRIBUTION -> respondAsync(result) {
                val waiting = com.mtolba.printerhubpro.repo.PrintJobQueueHolder.queue.snapshot()
                    .filter { it.state == com.mtolba.printerhubpro.printing.QueuedJobState.QUEUED }
                val snapshots = repo.printers.first().map { com.mtolba.printerhubpro.printing.PrintDecisionInputs.snapshot(it) }
                com.mtolba.printerhubpro.printing.QueueRuntime.distributionPayload(
                    waiting = waiting,
                    printers = snapshots,
                    needsByJob = repo.recordedNeedsFor(waiting.map { it.id })
                )
            }

            FlutterUiBridgeContract.METHOD_GET_PROFESSIONAL_PRINT_OPTIONS -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                com.mtolba.printerhubpro.flutter.ProfessionalPrintOptions.response(repo.getPrinter(printerId))
            }

            FlutterUiBridgeContract.METHOD_GET_PRINTER_PLAINTEXT_ALLOWANCE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                repo.getPrinterPlaintextAllowance(printerId)
            }

            FlutterUiBridgeContract.METHOD_SET_PRINTER_PLAINTEXT_ALLOWANCE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val allow = call.argument<Boolean>("allowUnencryptedPrinting") ?: error("allowUnencryptedPrinting is required")
                repo.setPrinterPlaintextAllowance(printerId, allow)
            }

            FlutterUiBridgeContract.METHOD_GET_FROZEN_PRINTERS -> respondAsync(result) { repo.getFrozenPrinters() }

            // B7 batch 5/7 (written, not compiled, not run). Every row carries the verdict its own stored
            // profile was classified with, so the panel can offer the evidence behind it. A profile with
            // nothing stored yields a row without one: the stored band or the user's correction, verify, never print.
            "getDeviceClassifications" -> respondAsync(result) {
                // repo.printers excludes devices classified as not-a-printer; allDevices excludes nothing, so the
                // user can still see such a device and undo the correction. Needs D27's allDevices flow.
                val rows = repo.allDevices.first().map { p ->
                    com.mtolba.printerhubpro.flutter.FingerprintBridgeShapes.classificationRow(
                        printerId = p.id,
                        name = p.customName.ifBlank { p.name },
                        ip = p.ip,
                        diagnosticsJson = p.diagnosticsJson,
                        kindOverride = p.kindOverride,
                        kindOverrideAtMs = p.kindOverrideAt,
                        verdict = com.mtolba.printerhubpro.core.DiscoveryFingerprint.storedVerdict(p.diagnosticsJson),
                        ignored = p.ignored
                    )
                }
                mapOf("devices" to rows, "count" to rows.size)
            }

            // Reads the stored profile back into the verdict it was classified with and returns the evidence
            // behind it. A profile with nothing to explain answers null, and the UI says "no stored evidence"
            // instead of inventing one.
            "getClassificationExplanation" -> respondAsync(result) {
                val id = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                val verdict = repo.getPrinter(id)
                    ?.let { com.mtolba.printerhubpro.core.DiscoveryFingerprint.storedVerdict(it.diagnosticsJson) }
                if (verdict == null || verdict.evidence.isEmpty()) null
                else com.mtolba.printerhubpro.flutter.FingerprintBridgeShapes.explanationPayload(id, verdict)
            }

            // Needs repo.upsertPrinterRaw(PrinterDevice): a plain DAO upsert, which B7 says must not go
            // through savePrinter. That repo method does not exist yet; B4 owns PrinterRepository.
            "setDeviceIgnored" -> respondAsync(result) {
                val id = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                val ignored = call.argument<Boolean>("ignored") ?: error("ignored is required")
                val row = repo.getPrinter(id) ?: error("Printer not found")
                repo.upsertPrinterRaw(com.mtolba.printerhubpro.core.PrinterStateEdits.withIgnored(row, ignored))
                com.mtolba.printerhubpro.flutter.FingerprintBridgeShapes.ignoredPayload(id, ignored)
            }

            // The repository owns the rule and returns the whole reply map (printerId, accepted, kindLabel, band,
            // correctedAtMs, validLabels, error). Needs D27's repo.setDeviceCorrection.
            "setDeviceCorrection" -> respondAsync(result) {
                val id = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                val label = call.argument<String>("kindLabel").orEmpty()
                repo.setDeviceCorrection(id, label)
            }

            // 51.15: the verify button. Dart sends only the printer id, so the port comes from the stored row (its own
            // endpoint port, else 631) and the timeout is one bounded attempt; the repository clamps it again. Without this
            // branch the call fell through to "not implemented", the Dart read null, and the panel always said
            // verification is unavailable. The repository's reply is returned as it is: only `proven` says a printer answered.
            com.mtolba.printerhubpro.flutter.FingerprintBridgeShapes.METHOD_VERIFY_DEVICE -> respondAsync(result) {
                val id = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                val row = repo.getPrinter(id) ?: error("Printer not found")
                val port = row.endpointPortResolved().takeIf { it > 0 } ?: 631
                repo.verifyDevice(id, port, 1500)
            }

            // Reply {printerId, accepted, model, error} comes from the repository. Needs D27's repo.setDeviceManualModel.
            "setDeviceManualModel" -> respondAsync(result) {
                val id = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                val model = call.argument<String>("model") ?: error("model is required")
                repo.setDeviceManualModel(id, model)
            }

            // Catalog data for one printer, always labelled as catalog data. Reads disk only; see CatalogBridgeShapes.
            "getCatalogProfile" -> respondAsync(result) {
                val id = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                val row = repo.getPrinter(id) ?: error("Printer not found")
                val catalog = com.mtolba.printerhubpro.core.catalog.OpenPrintingCatalogHolder.get(applicationContext)
                com.mtolba.printerhubpro.flutter.CatalogBridgeShapes.payload(
                    catalog.lookup(
                        com.mtolba.printerhubpro.flutter.CatalogBridgeShapes.inputsFrom(row),
                        com.mtolba.printerhubpro.flutter.CatalogBridgeShapes.observedFrom(row)
                    )
                )
            }

            // Which catalog answers lookups on this phone, for the provenance card
            // (flutter_ui/lib/src/models/catalog_info.dart). Facts and nulls: a count the app does not know
            // is null, and the card says nothing rather than "0 models". Disk only, never the network.
            "getCatalogInfo" -> respondAsync(result) {
                com.mtolba.printerhubpro.core.catalog.CatalogInfoPayload.toMap(
                    com.mtolba.printerhubpro.core.catalog.OpenPrintingCatalogHolder.get(applicationContext).info()
                )
            }

            // 46.2 / model from photo: the models this app's bundled catalog carries, so the label
            // matcher can look a photographed label up without a network call. A read that fails is
            // ok=false with catalog_read_failed, never an empty list: Dart has to tell "the catalog
            // would not load" apart from "the catalog has nothing that matches".
            "getCatalogModels" -> respondAsync(result) {
                runCatching {
                    knowledgeCatalog.allModels().map { model ->
                        mapOf(
                            "vendor" to model.vendor,
                            "model" to model.canonicalName,
                            "aliases" to model.aliases
                        )
                    }
                }.fold(
                    onSuccess = { models -> mapOf("ok" to true, "models" to models) },
                    onFailure = { error ->
                        android.util.Log.w(
                            "FlutterFrontendActivity",
                            "getCatalogModels failed: ${error.message ?: error.javaClass.simpleName}"
                        )
                        mapOf("ok" to false, "errorCode" to "catalog_read_failed")
                    }
                )
            }

            "getDerivedIdentity", "getDerivedIdentityExplanation" -> respondAsync(result) {
                val id = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                val row = repo.getPrinter(id) ?: error("Printer not found")
                com.mtolba.printerhubpro.flutter.DeviceIdentityBridgeShapes.payload(call.method, row)
            }

            // B4 batch 9a. Needs B4 batch 9a applied: exportTlsDecisions() is in that patch.
            "exportTlsDecisions" -> respondAsync(result) { repo.exportTlsDecisions() }

            // B4's CredentialVault is private inside PrinterRepository; the repository exposes the count
            // through credentialPlaintextFallbackCount (PrinterRepository.kt:2118).
            "getSecuritySummary" -> respondAsync(result) {
                mapOf("ok" to true, "plaintextFallbackCount" to repo.credentialPlaintextFallbackCount())
            }

            // B5 batch 6: JobCentre.details prints a missing fact as "not recorded" with recorded=false.
            "getJobDetails" -> respondAsync(result) {
                val jobId = call.argument<String>("jobId") ?: error("jobId is required")
                val job = repo.jobs.first().firstOrNull { it.id == jobId || it.traceId == jobId }
                    ?: return@respondAsync mapOf("ok" to false, "error" to "JOB_NOT_FOUND")
                mapOf(
                    "ok" to true,
                    "lines" to com.mtolba.printerhubpro.printing.JobCentre.details(job).map {
                        mapOf("label" to it.label, "value" to it.value, "recorded" to it.recorded)
                    },
                    "copyLines" to repo.jobCopyDetails(job).map {
                        mapOf("label" to it.label, "value" to it.value, "recorded" to it.recorded)
                    },
                    // 11.1: what the printer confirmed per copy, page by page, from the journal
                    // record. Absent when the job has no record - the reading then says "not
                    // recorded" rather than a list of zeros.
                    "copyProgressLines" to repo.jobCopyProgress(job).map {
                        mapOf("label" to it.label, "value" to it.value, "recorded" to it.recorded)
                    }
                )
            }

            FlutterUiBridgeContract.METHOD_FREEZE_PRINTER_SENDS -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                repo.freezePrinterSends(printerId, call.argument<String>("reason").orEmpty())
            }

            FlutterUiBridgeContract.METHOD_UNFREEZE_PRINTER_SENDS -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                repo.unfreezePrinterSends(printerId)
            }

            FlutterUiBridgeContract.METHOD_LINK_REPLACEMENT_JOB -> respondAsync(result) {
                repo.linkReplacementJob(
                    call.argument<String>("originalJobId") ?: error("originalJobId is required"),
                    call.argument<String>("replacementJobId") ?: error("replacementJobId is required"),
                    call.argument<String>("fromPrinterId") ?: error("fromPrinterId is required"),
                    call.argument<String>("toPrinterId") ?: error("toPrinterId is required")
                )
            }

            FlutterUiBridgeContract.METHOD_REPLACEMENT_JOBS_FOR -> respondAsync(result) {
                repo.replacementJobsFor(call.argument<String>("originalJobId") ?: error("originalJobId is required"))
            }

            FlutterUiBridgeContract.METHOD_PRINT_THERMAL -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                ensureUsbReadyById(printerId)
                repo.printThermal(
                    printerId = printerId,
                    kind = call.argument<String>("kind").orEmpty(),
                    text = call.argument<String>("text").orEmpty(),
                    copies = (call.argument<Int>("copies") ?: 1).coerceIn(1, 99),
                    rollWidthMm = call.argument<Int>("rollWidthMm") ?: 58,
                    autoCut = call.argument<Boolean>("autoCut") ?: false,
                    labelWidthMm = call.argument<Int>("labelWidthMm") ?: 0,
                    labelHeightMm = call.argument<Int>("labelHeightMm") ?: 0
                )
            }

            FlutterUiBridgeContract.METHOD_PRINT_THERMAL_FILE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID) ?: error("printerId is required")
                ensureUsbReadyById(printerId)
                // 44.1/44.2: the screen hands back the sourceId it was given, never a path and never a
                // URI. The session it names is the one the preview was drawn from, so a job cannot be
                // sent for a document the person is no longer looking at. A file that is not raw ZPL
                // or EPL is refused by PrinterRepository.printThermalFile, unchanged - the screen
                // words that refusal rather than converting the file.
                val sourceId = call.argument<String>(FlutterUiBridgeContract.ARG_SOURCE_ID).orEmpty()
                val session = printSourceSession
                    ?: return@respondAsync mapOf("ok" to false, "error" to "NO_SOURCE")
                if (sourceId.isNotBlank() && sourceIdOf(session) != sourceId) {
                    return@respondAsync mapOf("ok" to false, "error" to "SOURCE_CHANGED")
                }
                val copy = thermalSourceCopy(session)
                    ?: return@respondAsync mapOf("ok" to false, "error" to "SOURCE_UNREADABLE")
                try {
                    repo.printThermalFile(printerId, copy.first.absolutePath)
                } finally {
                    if (copy.second) copy.first.delete()
                }
            }

            // 44.3: the approximate preview. Pure: it opens no socket and needs no printer row, so the
            // screen can redraw it on every keystroke, and every answer carries the warning that the
            // printer draws its own font.
            FlutterUiBridgeContract.METHOD_THERMAL_PREVIEW -> respondAsync(result) {
                com.mtolba.printerhubpro.network.ThermalPrint.previewReply(
                    kind = call.argument<String>(FlutterUiBridgeContract.ARG_THERMAL_KIND).orEmpty(),
                    text = call.argument<String>(FlutterUiBridgeContract.ARG_THERMAL_TEXT).orEmpty(),
                    rollWidthMm = call.argument<Int>(FlutterUiBridgeContract.ARG_ROLL_WIDTH_MM) ?: 58,
                    labelWidthMm = call.argument<Int>(FlutterUiBridgeContract.ARG_LABEL_WIDTH_MM) ?: 0,
                    labelHeightMm = call.argument<Int>(FlutterUiBridgeContract.ARG_LABEL_HEIGHT_MM) ?: 0
                )
            }

            // 43.1/43.4: the description has to come from the printer's own Get-Printer-Attributes
            // answer, so the screen cannot claim a held release or accounting fields the printer
            // never declared. The booleans the caller used to send were the screen describing itself.
            FlutterUiBridgeContract.METHOD_DESCRIBE_RELEASE -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val o = repo.describeRelease(
                    printerId = printerId,
                    holdForRelease = call.argument<Boolean>("holdForRelease") ?: false,
                    accountingRequired = call.argument<Boolean>("accountingRequired") ?: false,
                    pin = call.argument<String>("pin") ?: "",
                    accountId = call.argument<String>("accountId") ?: "",
                    accountingUserId = call.argument<String>("accountingUserId") ?: ""
                )
                if (o == null) mapOf("ok" to false, "error" to "PRINTER_NOT_SAVED")
                else mapOf(
                    "ok" to true,
                    // 51.87: one hold field, three states, absent when the job is not held at all.
                    "hold" to o.hold?.wire,
                    "missing" to o.missing.map { it.name },
                    "message" to o.message,
                    "declaredByPrinter" to true,
                    // 43.2: the keyword to send as job-hold-until, empty when the printer never
                    // listed "indefinite". 51.87: whether a secure job must be refused outright is no
                    // longer a second key - it is "hold": "refused", with "message" as the cause.
                    "holdUntil" to o.holdUntil,
                    "passwordSupported" to o.printerSupportsPassword
                )
            }

            // 43.2: the printer's own held queue. Every open asks the printer, so the screen cannot
            // show a stale list; the state it returns is one of four, and an empty list is only ever
            // the printer's own answer.
            FlutterUiBridgeContract.METHOD_PRINTER_HELD_JOBS -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val screen = repo.printerHeldJobs(printerId)
                if (screen == null) mapOf("ok" to false, "error" to "PRINTER_NOT_SAVED")
                else mapOf(
                    "ok" to true,
                    "state" to screen.view.state.name,
                    "declaresRelease" to screen.declaresRelease,
                    "passwordSupported" to screen.passwordSupported,
                    "reason" to screen.view.reason,
                    "jobs" to screen.view.rows.map { row ->
                        mapOf(
                            "ippJobId" to row.jobId,
                            "name" to row.jobName,
                            "user" to row.user,
                            "holdUntil" to row.holdUntil,
                            "reasons" to row.reasons,
                            "sizeKOctets" to row.sizeKOctets
                        )
                    }
                )
            }

            // 43.2: release one job the printer is holding. A refusal (plain ipp://, an untrusted
            // certificate, a wrong PIN) comes back with the engine's reason and nothing is claimed.
            FlutterUiBridgeContract.METHOD_RELEASE_PRINTER_HELD_JOB -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val ippJobId = call.argument<Int>(FlutterUiBridgeContract.ARG_IPP_JOB_ID)
                    ?: error("ippJobId is required")
                if (ippJobId <= 0) error("ippJobId must be a printer job id")
                val pin = call.argument<String>(FlutterUiBridgeContract.ARG_PIN).orEmpty()
                val answer = repo.releasePrinterHeldJob(printerId, ippJobId, pin)
                    ?: return@respondAsync mapOf("ok" to false, "error" to "PRINTER_NOT_SAVED")
                mapOf(
                    "ok" to answer.ok,
                    "reason" to answer.reason,
                    "classification" to answer.classification,
                    "ippStatusCode" to answer.ippStatusCode,
                    "ippStatusText" to answer.ippStatusText
                )
            }

            // Row 52.23: the article reader's fetch. Network stays below the Dart layer (row2.7),
            // so the rules that decide what may be fetched live in UrlPrintFetcher.
            FlutterUiBridgeContract.METHOD_FETCH_ARTICLE_HTML -> respondAsync(result) {
                val url = call.argument<String>("url").orEmpty()
                val r = com.mtolba.printerhubpro.network.UrlPrintFetcher.fetchHtml(url)
                mapOf(
                    "ok" to r.ok,
                    "reason" to r.reason,
                    "html" to r.html,
                    "finalUrl" to r.finalUrl,
                    "status" to r.status
                )
            }

            // I-5 (§3): newest-first discovery history.
            FlutterUiBridgeContract.METHOD_GET_DISCOVERY_HISTORY -> respondAsync(result) {
                val limit = call.argument<Int>(FlutterUiBridgeContract.ARG_LIMIT) ?: 50
                mapOf(
                    "ok" to true,
                    "records" to repo.discoveryHistory(limit)
                )
            }

            FlutterUiBridgeContract.METHOD_GET_NUMERAL_STYLE -> respondAsync(result) {
                mapOf("ok" to true, "numeralStyle" to numeralStore.numeralStyleOnce())
            }

            FlutterUiBridgeContract.METHOD_SET_NUMERAL_STYLE -> respondAsync(result) {
                val clear = call.argument<Boolean>(FlutterUiBridgeContract.ARG_CLEAR) == true
                val raw = call.argument<String>(FlutterUiBridgeContract.ARG_NUMERAL_STYLE)
                if (clear) {
                    numeralStore.saveNumeralStyle(null)
                } else {
                    val style = com.mtolba.printerhubpro.flutter.NumeralStyle.parse(raw)
                        ?: return@respondAsync mapOf(
                            "ok" to false,
                            "code" to "INVALID_NUMERAL_STYLE",
                            "message" to "numeralStyle must be one of ${com.mtolba.printerhubpro.flutter.NumeralStyle.ALL.joinToString()}, or clear=true.",
                            "allowed" to com.mtolba.printerhubpro.flutter.NumeralStyle.ALL
                        )
                    numeralStore.saveNumeralStyle(style)
                }
                // Read back from storage, so the answer is what is persisted, not what was asked.
                mapOf("ok" to true, "numeralStyle" to numeralStore.numeralStyleOnce())
            }

            // I-6 (§21): per-event notification toggles (master switch is
            // eventNotificationsEnabled via saveAppSettings).
            FlutterUiBridgeContract.METHOD_GET_NOTIFICATION_PREFS -> respondAsync(result) {
                val current = repo.notificationPrefsOnce()
                mapOf(
                    "ok" to true,
                    "prefs" to com.mtolba.printerhubpro.flutter.NotificationPrefsPayload.toMap(current)
                )
            }

            FlutterUiBridgeContract.METHOD_SET_NOTIFICATION_PREFS -> respondAsync(result) {
                val current = repo.notificationPrefsOnce()
                val updated = com.mtolba.printerhubpro.flutter.NotificationPrefsPayload.merge(current) { key ->
                    call.argument<Boolean>(key)
                }
                repo.saveNotificationPrefs(updated)
                mapOf(
                    "ok" to true,
                    "prefs" to com.mtolba.printerhubpro.flutter.NotificationPrefsPayload.toMap(updated)
                )
            }

            // U-1 (§7): per-printer preset storage + validator-backed application.
            FlutterUiBridgeContract.METHOD_GET_PRINTER_PRESETS -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val presets = runCatching { repo.printerPresets(printerId) }.getOrElse { error ->
                    return@respondAsync mapOf("ok" to false, "error" to (error.message ?: "PRESET_LIST_FAILED"))
                }
                mapOf(
                    "ok" to true,
                    "presets" to presets.map(::presetToMap)
                )
            }
            FlutterUiBridgeContract.METHOD_SAVE_PRINTER_PRESET -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val presetMap = call.argument<Map<*, *>>(FlutterUiBridgeContract.ARG_PRESET)
                    ?: error("preset is required")
                val preset = presetFromMap(presetMap)
                val presets = runCatching { repo.savePrinterPreset(printerId, preset) }.getOrElse { error ->
                    return@respondAsync mapOf("ok" to false, "error" to (error.message ?: "PRESET_SAVE_FAILED"))
                }
                mapOf(
                    "ok" to true,
                    "presets" to presets.map(::presetToMap)
                )
            }

            FlutterUiBridgeContract.METHOD_DELETE_PRINTER_PRESET -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val presetName = call.argument<String>(FlutterUiBridgeContract.ARG_PRESET_NAME).orEmpty()
                val presets = runCatching { repo.deletePrinterPreset(printerId, presetName) }.getOrElse { error ->
                    return@respondAsync mapOf("ok" to false, "error" to (error.message ?: "PRESET_DELETE_FAILED"))
                }
                mapOf(
                    "ok" to true,
                    "presets" to presets.map(::presetToMap)
                )
            }

            FlutterUiBridgeContract.METHOD_APPLY_PRINTER_PRESET -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val presetName = call.argument<String>(FlutterUiBridgeContract.ARG_PRESET_NAME).orEmpty()
                val application = runCatching { repo.applyPrinterPreset(printerId, presetName) }.getOrElse { error ->
                    return@respondAsync mapOf(
                        "ok" to false,
                        "adjusted" to false,
                        "adjustments" to emptyList<String>(),
                        "error" to (error.message ?: "PRESET_APPLY_FAILED")
                    )
                }
                mapOf(
                    "ok" to application.ok,
                    "adjusted" to application.adjusted,
                    "adjustments" to application.adjustments,
                    "reasons" to application.reasons,
                    "error" to application.error,
                    "preset" to application.preset?.let(::presetToMap),
                    "resolved" to application.resolved?.let { resolved ->
                        mapOf(
                            "protocol" to resolved.protocol.name,
                            "paperSource" to resolved.paperSource.name,
                            "paperSize" to resolved.paperSize.name,
                            "quality" to resolved.quality.name,
                            "colorMode" to resolved.colorMode.name,
                            "duplexMode" to resolved.duplexMode.name,
                            "margins" to resolved.margins
                        )
                    }
                )
            }

            "generateTestPagePreview" -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val variant = TestPageVariant.parse(call.argument<String>("variant"))
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("PRINTER_NOT_FOUND")
                // The report's job-history section reads the app's own log
                // (print_jobs) for THIS printer; a read failure means the
                // section renders "Not reported", never fabricated history.
                val printerJobs = runCatching {
                    repo.jobs.first().filter { it.printerId == printer.id }
                }.getOrNull()
                val generated = TestPageGenerator.generateWithPreview(
                    context = applicationContext,
                    printer = printer,
                    variant = variant,
                    appVersion = appVersionName(),
                    knowledgeCatalog = knowledgeCatalog,
                    profilesCatalog = modelProfilesCatalog,
                    recentJobs = printerJobs
                )
                mapOf(
                    "ok" to true,
                    "bytes" to generated.previewPngBytes,
                    "pageCount" to generated.pageCount,
                    "filePath" to generated.pdfFile.absolutePath,
                    "printerName" to generated.printerName,
                    "isColor" to generated.isColorRender,
                    "imageSource" to generated.imageSource,
                    "variant" to variant.name.lowercase(Locale.US)
                )
            }

            "printBrandedTestPage" -> respondAsync(result) {
                val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
                    ?: error("printerId is required")
                val variant = TestPageVariant.parse(call.argument<String>("variant"))
                val copies = (call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES) ?: 1).coerceIn(1, 999)
                val printer = repo.printers.first().firstOrNull { it.id == printerId }
                    ?: error("PRINTER_NOT_FOUND")
                val printerJobs = runCatching {
                    repo.jobs.first().filter { it.printerId == printer.id }
                }.getOrNull()
                val generated = TestPageGenerator.generatePdfOnly(
                    context = applicationContext,
                    printer = printer,
                    variant = variant,
                    appVersion = appVersionName(),
                    knowledgeCatalog = knowledgeCatalog,
                    profilesCatalog = modelProfilesCatalog,
                    recentJobs = printerJobs
                )
                // The generated PDF is submitted through the SAME canonical path as
                // normal documents (guarded, job-tracked, truthful states). No
                // parallel submission mechanism is created here.
                val traceId = "FLUTTER_TESTPAGE_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}"
                ensureUsbReady(printer)
                repo.submitPrint(printer.id, generated.pdfFile.absolutePath, copies, "All", traceId).getOrThrow()
                val job = repo.jobs.first().firstOrNull { it.traceId == traceId }
                    ?: repo.jobs.first()
                        .filter { it.printerId == printer.id }
                        .maxByOrNull { it.createdAt }
                mapOf(
                    "ok" to true,
                    "jobId" to (job?.id ?: ""),
                    "requestId" to traceId,
                    "filePath" to generated.pdfFile.absolutePath,
                    "message" to "Test page submitted to ${printer.customName.ifBlank { printer.name }}."
                )
            }

            // ---- Suggestions and saved suggestions (brain UI seam) ----
            in com.mtolba.printerhubpro.brain.ui.BrainUiBridge.METHODS -> respondAsync(result) {
                com.mtolba.printerhubpro.brain.ui.BrainUiBridge.handle(
                    call.method,
                    call.arguments as? Map<*, *> ?: emptyMap<Any, Any>()
                )
            }

            // ---- Memory data controls (T3): stats, list, delete, reset, export ----
            // The reply is the JSON string MemoryDataApi builds: counts, enum kinds and ids, never free
            // text from a document. A reset needs confirm = true, which the UI asks for first.
            in com.mtolba.printerhubpro.brain.memory.MemoryDataApi.METHODS -> respondAsync(result) {
                com.mtolba.printerhubpro.brain.memory.BrainMemoryFactory.get(applicationContext)
                    .dataApi.handle(call.method, memoryArgs(call))
            }

            else -> result.notImplemented()
        }
    }

    // ---- Phase 61a: platform document scanner (ML Kit via Google Play services) ----
    private var pendingDocScanResult: MethodChannel.Result? = null
    private val urlFetchCancel = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicBoolean>()

    /** True only when Google Play services is usable. Without it the UI hides the entry point. */
    private fun isDocumentScannerAvailable(): Boolean = runCatching {
        com.google.android.gms.common.GoogleApiAvailability.getInstance()
            .isGooglePlayServicesAvailable(this) == com.google.android.gms.common.ConnectionResult.SUCCESS
    }.getOrDefault(false)

    private fun docScanReply(code: String): Map<String, Any?> = mapOf("ok" to false, "reason" to code)

    private fun scanDocumentWithCamera(result: MethodChannel.Result) {
        if (pendingDocScanResult != null) {
            result.success(docScanReply("SCAN_IN_PROGRESS")); return
        }
        if (!isDocumentScannerAvailable()) {
            result.success(docScanReply("SCANNER_UNAVAILABLE")); return
        }
        // One place decides how the scanner is configured (camera/DocScannerOptions), and this is its
        // only caller, so what that file asks for is what the scanner is asked for.
        val options = com.mtolba.printerhubpro.camera.DocScannerOptions.build()
        pendingDocScanResult = result
        com.google.mlkit.vision.documentscanner.GmsDocumentScanning.getClient(options)
            .getStartScanIntent(this)
            .addOnSuccessListener { sender ->
                try {
                    @Suppress("DEPRECATION")
                    startIntentSenderForResult(sender, REQUEST_DOCUMENT_SCAN, null, 0, 0, 0)
                } catch (_: Throwable) {
                    pendingDocScanResult?.success(docScanReply("SCANNER_UNAVAILABLE"))
                    pendingDocScanResult = null
                }
            }
            .addOnFailureListener {
                pendingDocScanResult?.success(docScanReply("SCANNER_UNAVAILABLE"))
                pendingDocScanResult = null
            }
    }

    private fun handleDocumentScanResult(resultCode: Int, data: Intent?) {
        val result = pendingDocScanResult ?: return
        pendingDocScanResult = null
        if (resultCode != Activity.RESULT_OK) {
            result.success(docScanReply("SCAN_CANCELLED")); return
        }
        val scan = com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
            .fromActivityResultIntent(data)
        val pdf = scan?.pdf
        if (pdf == null) {
            result.success(docScanReply("SCAN_FAILED")); return
        }
        activityScope.launch(Dispatchers.IO) {
            val reply: Map<String, Any?> = runCatching {
                // Copy into cache/scans so FileProvider can serve it (the only served dirs are scans/ and exports/).
                // Named the way the rules name a scan, so two scans on the same day never overwrite each other.
                val scansDir = File(cacheDir, "scans")
                val out = File(
                    scansDir,
                    com.mtolba.printerhubpro.brain.ScanNaming.next(
                        scansDir,
                        com.mtolba.printerhubpro.brain.DocKind.TEXT_DOCUMENT,
                        System.currentTimeMillis(),
                        "pdf"
                    )
                )
                out.parentFile?.mkdirs()
                contentResolver.openInputStream(pdf.uri)?.use { input ->
                    out.outputStream().use { input.copyTo(it) }
                } ?: error("unreadable")
                if (out.length() <= 0L) error("empty")
                // The pages themselves: the delete card works on these files, and the PDF above is only
                // rebuilt when one of them is removed. No page list means no delete card, and a partial
                // list would be a document with a page missing - so a page that cannot be copied fails
                // the whole scan rather than shortening the list.
                val pageNames = try {
                    copyScanPages(scan, scansDir)
                } catch (t: Throwable) {
                    out.delete()
                    throw t
                }
                if (pageNames.size != pdf.pageCount) {
                    android.util.Log.w(
                        "DocScan",
                        "scanner reported ${pdf.pageCount} PDF pages and ${pageNames.size} page images; " +
                            "the list drives delete, the PDF prints"
                    )
                }
                val uri = FileProvider.getUriForFile(applicationContext, "${applicationContext.packageName}.fileprovider", out)
                val session = preparePrintSourceSession(uri)
                printSourceSession = session
                mapOf(
                    "ok" to true,
                    "reason" to "OK",
                    "outputPath" to out.absolutePath,
                    "fileName" to out.name,
                    "pageCount" to pdf.pageCount,
                    "pages" to pageNames.mapIndexed { index, name -> mapOf("fileName" to name, "number" to index + 1) },
                    "preview" to previewStateMap(session)
                )
            }.getOrElse {
                android.util.Log.w("DocScan", "scan result failed: ${it.javaClass.simpleName}")
                docScanReply("SCAN_FAILED")
            }
            withContext(Dispatchers.Main) { result.success(reply) }
        }
    }

    /**
     * Copies each scanned page's own image into cache/scans and returns the file names, in page order.
     *
     * Throws when any page cannot be copied: a short list would be a document with a page missing, and a
     * document with a page missing reads as a complete one. Each page's own `imageUri` is read here on
     * purpose - Google's sample reads `pages.get(0)` inside its loop, which copies page one once per page
     * and passes any check that only counts files.
     */
    private fun copyScanPages(
        scan: com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult?,
        scansDir: File
    ): List<String> {
        val pages = scan?.pages
        if (pages.isNullOrEmpty()) error("the scanner reported no page images")
        val written = mutableListOf<String>()
        try {
            pages.forEach { page ->
                val name = com.mtolba.printerhubpro.brain.ScanNaming.next(
                    scansDir,
                    com.mtolba.printerhubpro.brain.DocKind.TEXT_DOCUMENT,
                    System.currentTimeMillis(),
                    "jpg"
                )
                val out = File(scansDir, name)
                out.parentFile?.mkdirs()
                contentResolver.openInputStream(page.imageUri)?.use { input ->
                    out.outputStream().use { input.copyTo(it) }
                } ?: error("unreadable page")
                if (out.length() <= 0L) error("empty page")
                written += name
            }
        } catch (t: Throwable) {
            // Half a document is worse than none: the pages copied so far go with the failure.
            written.forEach { File(scansDir, it).delete() }
            throw t
        }
        return written
    }

    /**
     * The scan's pages, in the order the person kept them, composed into one PDF that becomes the print
     * source. Same reply shape as the scan itself, so the confirm screen and the copies stepper are the
     * same ones and nothing downstream knows a rebuild happened.
     *
     * Only ever called when a page was actually removed: an untouched scan prints the scanner's own PDF
     * byte for byte, so print quality never changes for someone who did not edit. The platform's own
     * PdfDocument does the composing, which needs no dependency and no PDF library.
     */
    private fun rebuildScanPdfFromPages(call: MethodCall, result: MethodChannel.Result) {
        val scansDir = File(cacheDir, "scans").canonicalFile
        val names = (call.argument<List<*>>(FlutterUiBridgeContract.ARG_SCAN_FILE_NAMES) ?: emptyList<Any?>())
            .mapNotNull { (it as? String)?.trim()?.takeIf { name -> name.isNotEmpty() } }
        if (names.isEmpty()) {
            result.success(docScanReply("REBUILD_INVALID")); return
        }
        // Only files this app wrote, directly inside scans/. A name that resolves anywhere else, or
        // names nothing, is REBUILD_INVALID rather than a read.
        val pages = com.mtolba.printerhubpro.camera.ScanPageFiles.resolveAll(scansDir, names)
        if (pages == null) {
            result.success(docScanReply("REBUILD_INVALID")); return
        }
        activityScope.launch(Dispatchers.IO) {
            val reply: Map<String, Any?> = runCatching {
                val document = android.graphics.pdf.PdfDocument()
                try {
                    pages.forEachIndexed { index, file ->
                        val bitmap = android.graphics.BitmapFactory.decodeFile(file.absolutePath)
                            ?: error("unreadable page ${file.name}")
                        try {
                            // Page size in points at 300 dpi (px * 72 / 300): the scan keeps its own
                            // aspect ratio and the engine scales it to the paper. A page size in pixels
                            // would ask for a page hundreds of inches wide.
                            val width = (bitmap.width * 72f / 300f).toInt().coerceAtLeast(1)
                            val height = (bitmap.height * 72f / 300f).toInt().coerceAtLeast(1)
                            val page = document.startPage(
                                android.graphics.pdf.PdfDocument.PageInfo.Builder(width, height, index + 1).create()
                            )
                            page.canvas.drawBitmap(
                                bitmap,
                                0f,
                                0f,
                                android.graphics.Paint().apply { isFilterBitmap = true }
                            )
                            document.finishPage(page)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                    val out = File(
                        scansDir,
                        com.mtolba.printerhubpro.brain.ScanNaming.next(
                            scansDir,
                            com.mtolba.printerhubpro.brain.DocKind.TEXT_DOCUMENT,
                            System.currentTimeMillis(),
                            "pdf"
                        )
                    )
                    out.parentFile?.mkdirs()
                    out.outputStream().use { document.writeTo(it) }
                    if (out.length() <= 0L) error("empty")
                    val uri = FileProvider.getUriForFile(
                        applicationContext,
                        "${applicationContext.packageName}.fileprovider",
                        out
                    )
                    val session = preparePrintSourceSession(uri)
                    printSourceSession = session
                    // The page files existed for this rebuild and the print source is a PDF now. Deleted
                    // after the PDF is written and readable, so a failed rebuild leaves them for a retry.
                    pages.forEach { it.delete() }
                    mapOf(
                        "ok" to true,
                        "reason" to "OK",
                        "outputPath" to out.absolutePath,
                        "fileName" to out.name,
                        "pageCount" to pages.size,
                        "preview" to previewStateMap(session)
                    )
                } finally {
                    document.close()
                }
            }.getOrElse {
                android.util.Log.w("DocScan", "scan rebuild failed: ${it.javaClass.simpleName}")
                docScanReply("REBUILD_FAILED")
            }
            withContext(Dispatchers.Main) { result.success(reply) }
        }
    }

    /**
     * Deletes the scanner's page files. Silent by design: they are cache files under the app's own scans
     * folder, so a delete that fails costs nothing a person has to fix, and the reply is always success.
     *
     * The names come one by one, never a directory, and each must resolve directly inside scans/: the
     * same guard as the rebuild, so this cannot be asked to remove a file the flow did not write.
     */
    private fun discardScanPages(call: MethodCall, result: MethodChannel.Result) {
        val scansDir = File(cacheDir, "scans").canonicalFile
        val names = (call.argument<List<*>>(FlutterUiBridgeContract.ARG_SCAN_FILE_NAMES) ?: emptyList<Any?>())
            .mapNotNull { (it as? String)?.trim()?.takeIf { name -> name.isNotEmpty() } }
        activityScope.launch(Dispatchers.IO) {
            com.mtolba.printerhubpro.camera.ScanPageFiles.resolveExisting(scansDir, names)
                .forEach { runCatching { it.delete() } }
            withContext(Dispatchers.Main) { result.success(null) }
        }
    }

    /**
     * Asks for the camera permission on the tap that takes the photo, so the
     * system dialog arrives with the user's own intent behind it. Asking at app
     * start got denied because nothing on screen explained it. A grant goes on
     * to the capture intent; a denial answers with its own code so the UI can
     * offer the file picker instead of dead-ending.
     */
    /** 52.26: the copy form's tokens as the payload's own values. Unknown or absent stays null, never a guess. */
    private fun copyPaperSize(name: String?): PaperSize? = when (name?.trim()?.uppercase()) {
        "A4" -> PaperSize.A4
        "A5" -> PaperSize.A5
        "LETTER" -> PaperSize.LETTER
        "LEGAL" -> PaperSize.LEGAL
        else -> null
    }

    private fun copyColorMode(name: String?): ColorMode? = when (name?.trim()?.uppercase()) {
        "MONO", "MONOCHROME", "GREYSCALE", "GRAYSCALE", "BW" -> ColorMode.MONO
        "COLOR", "COLOUR", "RGB" -> ColorMode.COLOR
        else -> null
    }

    private fun copyQuality(name: String?): PrintQuality? = when (name?.trim()?.uppercase()) {
        "DRAFT" -> PrintQuality.DRAFT
        "NORMAL" -> PrintQuality.NORMAL
        "HIGH", "BEST" -> PrintQuality.HIGH
        else -> null
    }

    private fun captureCameraScan(result: MethodChannel.Result) {
        if (pendingCameraResult != null || pendingCameraPermissionResult != null) {
            result.error("camera_in_progress", "A camera capture is already in progress.", null)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            if (cameraPermissionPermanentlyDenied()) {
                // A "don't ask again" denial cannot show a dialog any more, so a
                // repeat request would silently do nothing. Point at the app's
                // own permission page instead of looping the request.
                android.util.Log.w(
                    "CameraCapture",
                    "CAMERA permanently denied; sending the user to app permission settings"
                )
                result.error(
                    "camera_permission_denied_permanently",
                    "Camera permission is turned off for this app in system settings.",
                    null
                )
                openAppPermissionSettings()
                return
            }
            pendingCameraPermissionResult = result
            getSharedPreferences("tolba_runtime_flags", Context.MODE_PRIVATE)
                .edit().putBoolean("camera_permission_asked", true).apply()
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                REQUEST_CAMERA_PERMISSION
            )
            return
        }
        launchCameraCapture(result)
    }

    /**
     * True when the permission was asked before and Android will no longer show
     * the dialog: not granted, the rationale is gone, and the ask already
     * happened. Before the first ask the flag is false, so the request goes out.
     */
    private fun cameraPermissionPermanentlyDenied(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) return false
        val asked = getSharedPreferences("tolba_runtime_flags", Context.MODE_PRIVATE)
            .getBoolean("camera_permission_asked", false)
        if (!asked) return false
        return !ActivityCompat.shouldShowRequestPermissionRationale(
            this,
            Manifest.permission.CAMERA
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LOCATION_PERMISSION) {
            val pending = pendingLocationPermissionResult ?: return
            pendingLocationPermissionResult = null
            // Either grant is enough: a coarse fix is a real place to measure from, and the estimate
            // the UI shows already says it is an estimate.
            val granted = grantResults.any { it == PackageManager.PERMISSION_GRANTED }
            pending.success(mapOf("ok" to granted, "granted" to granted))
            return
        }
        if (requestCode != REQUEST_CAMERA_PERMISSION) return
        val result = pendingCameraPermissionResult ?: return
        pendingCameraPermissionResult = null
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchCameraCapture(result)
            return
        }
        if (cameraPermissionPermanentlyDenied()) {
            android.util.Log.w(
                "CameraCapture",
                "CAMERA denied with don't-ask-again; capture not started"
            )
            result.error(
                "camera_permission_denied_permanently",
                "Camera permission is turned off for this app in system settings.",
                null
            )
            openAppPermissionSettings()
        } else {
            android.util.Log.w(
                "CameraCapture",
                "CAMERA permission denied by the user; capture not started"
            )
            result.error("camera_permission_denied", "Camera permission was denied.", null)
        }
    }

    private fun openAppPermissionSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        } catch (error: Throwable) {
            android.util.Log.w(
                "CameraCapture",
                "could not open app permission settings: ${error.javaClass.simpleName}"
            )
        }
    }

    private fun launchCameraCapture(result: MethodChannel.Result) {
        if (pendingCameraResult != null) {
            result.error("camera_in_progress", "A camera capture is already in progress.", null)
            return
        }
        val scansDir = File(cacheDir, "scans")
        val output = File(
            scansDir,
            com.mtolba.printerhubpro.brain.ScanNaming.next(
                scansDir,
                com.mtolba.printerhubpro.brain.DocKind.PHOTO,
                System.currentTimeMillis(),
                "jpg"
            )
        )
        output.parentFile?.mkdirs()
        val authority = "${applicationContext.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(applicationContext, authority, output)
        pendingCameraResult = result
        pendingCameraUri = uri
        pendingCameraFile = output
        try {
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(intent, REQUEST_CAMERA_SCAN)
        } catch (error: ActivityNotFoundException) {
            pendingCameraResult = null
            pendingCameraUri = null
            android.util.Log.w(
                "CameraCapture",
                "no installed activity handles ACTION_IMAGE_CAPTURE"
            )
            result.error("camera_unavailable", "No camera application is available.", error.message)
        } catch (error: SecurityException) {
            // The system refused the capture intent itself: a permission or
            // provider problem, not a missing camera app.
            pendingCameraResult = null
            pendingCameraUri = null
            android.util.Log.e(
                "CameraCapture",
                "capture intent rejected: ${error.javaClass.simpleName}",
                error
            )
            result.error(
                "camera_failed",
                error.message ?: "The camera app was not allowed to open.",
                null
            )
        } catch (error: Throwable) {
            pendingCameraResult = null
            pendingCameraUri = null
            android.util.Log.e(
                "CameraCapture",
                "opening the camera failed: ${error.javaClass.simpleName}",
                error
            )
            result.error("camera_failed", error.message ?: "Failed to open camera", null)
        }
    }

    /**
     * One photo as a file (spec 52.3). Same permission request and capture intent as
     * captureCameraScan, but the answer is {ok, path, fileName, width, height, byteSize}
     * and nothing is prepared for printing. Errors carry the same codes as captureCameraScan.
     */
    private fun captureStillPhoto(result: MethodChannel.Result) {
        if (pendingCameraResult != null || pendingCameraPermissionResult != null) {
            result.error("camera_in_progress", "A camera capture is already in progress.", null)
            return
        }
        pendingStillResult = result
        captureCameraScan(result)
    }

    private val screenTextReader by lazy { com.mtolba.printerhubpro.camera.ScreenTextReader() }

    /**
     * Reads text from a saved still (the screen crop). Only files directly under cache/scans are
     * accepted. Answers {ok, outcome[, text, lines]} or {ok:false, errorCode}; a failure is never
     * reported as "no text".
     */
    private fun readScreenText(call: MethodCall, result: MethodChannel.Result) {
        val fail = com.mtolba.printerhubpro.camera.ScreenTextRules::failure
        val file = runCatching { call.argument<String>("path")?.let { File(it).canonicalFile } }.getOrNull()
        val scans = File(cacheDir, "scans").canonicalFile
        if (file == null || !file.isFile || file.parentFile != scans) {
            result.success(fail("ocr_bad_path")); return
        }
        activityScope.launch(Dispatchers.IO) {
            val bitmap = runCatching { android.graphics.BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (bitmap == null) {
                    result.success(fail("ocr_bad_image"))
                } else {
                    screenTextReader.read(bitmap) { answer ->
                        bitmap.recycle()
                        result.success(answer)
                    }
                }
            }
        }
    }

    private fun finishStillPhoto(result: MethodChannel.Result, file: File) {
        activityScope.launch(Dispatchers.IO) {
            val saved = runCatching { com.mtolba.printerhubpro.camera.StillPhoto.normalize(file) }
            withContext(Dispatchers.Main) {
                saved.onSuccess { s ->
                    result.success(
                        mapOf(
                            "ok" to true,
                            "path" to file.absolutePath,
                            "fileName" to file.name,
                            "width" to s.width,
                            "height" to s.height,
                            "byteSize" to s.byteSize
                        )
                    )
                }.onFailure {
                    android.util.Log.w("CameraCapture", "still photo unreadable: ${it.javaClass.simpleName}")
                    file.delete()
                    result.error("camera_failed", "The photo could not be read back.", null)
                }
            }
        }
    }

    private fun handleCameraResult(resultCode: Int) {
        val result = pendingCameraResult ?: return
        val uri = pendingCameraUri
        val still = result === pendingStillResult
        val stillFile = pendingCameraFile
        pendingCameraResult = null
        pendingCameraUri = null
        pendingStillResult = null
        pendingCameraFile = null
        if (still && resultCode == Activity.RESULT_OK && stillFile != null) {
            finishStillPhoto(result, stillFile)
            return
        }
        if (still) stillFile?.delete()
        if (resultCode != Activity.RESULT_OK || uri == null) {
            android.util.Log.w(
                "CameraCapture",
                "capture finished with no image: resultCode=$resultCode uri=${if (uri == null) "none" else "set"}"
            )
            result.error("camera_cancelled", "Camera capture was cancelled.", null)
            return
        }
        respondAsync(result) {
            val session = preparePrintSourceSession(uri)
            printSourceSession = session
            previewStateMap(session)
        }
    }

    private fun pickPrintSource(result: MethodChannel.Result) {
        if (pendingPickResult != null) {
            result.error(
                "pick_in_progress",
                "A document pick request is already in progress.",
                null
            )
            return
        }
        pendingPickResult = result
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf(
                        "application/pdf",
                        "image/*",
                        "text/plain",
                        "application/octet-stream"
                    )
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(
                Intent.createChooser(intent, "Select print source"),
                REQUEST_PICK_PRINT_SOURCE
            )
        } catch (error: ActivityNotFoundException) {
            pendingPickResult = null
            result.error(
                "picker_unavailable",
                "No document picker is available on this device.",
                error.message
            )
        } catch (error: Throwable) {
            pendingPickResult = null
            result.error(
                "picker_failed",
                error.message ?: "Failed to open document picker",
                null
            )
        }
    }

    private fun pickPrinterImage(printerId: String, result: MethodChannel.Result) {
        if (pendingPrinterImageResult != null) {
            result.error("pick_in_progress", "A photo pick is already in progress.", null)
            return
        }
        pendingPrinterImageResult = result
        pendingPrinterImageId = printerId
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(intent, REQUEST_PICK_PRINTER_IMAGE)
        } catch (error: Throwable) {
            pendingPrinterImageResult = null
            pendingPrinterImageId = null
            result.error("picker_failed", error.message ?: "Failed to open the photo picker", null)
        }
    }

    private fun handlePickedPrinterImage(uri: Uri?) {
        val result = pendingPrinterImageResult ?: return
        val printerId = pendingPrinterImageId
        pendingPrinterImageResult = null
        pendingPrinterImageId = null
        if (uri == null || printerId == null) {
            result.success(mapOf("ok" to false, "cancelled" to true))
            return
        }
        respondAsync(result) {
            val failure = PrinterVisualProfileBuilder.saveUserImage(applicationContext, printerId, uri)
            if (failure == null) mapOf("ok" to true) else mapOf("ok" to false, "error" to failure)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_PRINTER_IMAGE) {
            handlePickedPrinterImage(if (resultCode == Activity.RESULT_OK) data?.data else null)
            return
        }
        if (requestCode == REQUEST_PICK_PRINT_SOURCE) {
            if (resultCode != Activity.RESULT_OK) {
                handlePickedDocument(null)
                return
            }
            handlePickedDocument(data?.data)
            return
        }
        if (requestCode == REQUEST_CAMERA_SCAN) {
            handleCameraResult(resultCode)
            return
        }
        if (requestCode == REQUEST_DOCUMENT_SCAN) {
            handleDocumentScanResult(resultCode, data)
            return
        }
        // V2 importData: resume the waiting continuation for this requestCode.
        val importContinuation = pendingImportContinuations.remove(requestCode)
        if (importContinuation != null) {
            val uri = if (resultCode == Activity.RESULT_OK) data?.data else null
            importContinuation.resumeWith(Result.success(uri))
        }
    }

    /**
     * Spec 8.48/8.51: sends the job's documents one after another, in the order the user arranged them.
     *
     * Sequential, never merged: merging would change what comes out of the printer, and a failed merge
     * is one wrong document instead of three right ones. The first document that does not print stops
     * the run, the ones after it are recorded as not attempted, and the answer says what printed and
     * what did not. The single-document submit path above is unchanged.
     */
    /**
     * Spec 34.26: what this job's path can honestly do with [requestedMm].
     *
     * The path is resolved exactly as the send resolves it - a blank, absent or AUTO protocol becomes
     * the printer's own, through the same safeProtocol/resolveRequestedProtocol pair submitPrintPlan
     * uses - because a preview that resolves the path differently from the send describes a job that
     * will not print. The Flutter print path is DIRECT_BACKEND (submitPrintPlan hard-wires it), so the
     * framework path is not reachable from here; it is still answered honestly for the callers that
     * are not the Flutter flow.
     */
    private suspend fun resolveMargin(call: MethodCall): Map<String, Any?> {
        val printerId = call.argument<String>("printerId").orEmpty()
        val printer = repo.printers.first().firstOrNull { it.id == printerId }
            ?: return mapOf("ok" to false, "error" to "PRINTER_NOT_FOUND", "printerId" to printerId)
        val requested = (call.argument<Any>("requestedMm") as? Number)?.toInt()?.coerceAtLeast(0)
        val resolved = printer.resolveRequestedProtocol(safeProtocol(call.argument<String>("protocol")))
        val path = MarginPolicy.pathFor(resolved)
        // 34.26: the control speaks millimetres, the printer advertises hundredths, and the conversion
        // happens here - exactly once - so every number below is the printer's own unit.
        val answer = MarginPolicy.describe(
            path,
            com.mtolba.printerhubpro.printing.Margins.stored(printer.capabilitiesJson).values,
            requested?.let { com.mtolba.printerhubpro.printing.MarginValues.hundredthsOf(it.toDouble()) }
        )
        return mapOf(
            "ok" to true,
            "printerId" to printer.id,
            "protocol" to resolved.name,
            "path" to answer.path.name,
            "canCarry" to answer.canCarry,
            "printerMinMarginMm" to answer.printerMinMarginMm,
            "limitSource" to answer.limitSource?.name,
            "requestedMm" to answer.requestedMm,
            "appliedMm" to answer.appliedMm,
            // 34.26: the exact numbers, and the values the printer advertised, so the control can be
            // built from the printer's own set rather than from one number it happens to state.
            "requestedHundredthsOfMm" to answer.requestedHundredths,
            "appliedHundredthsOfMm" to answer.appliedHundredths,
            "offeredHundredthsOfMm" to answer.offeredHundredths,
            "marginUnit" to com.mtolba.printerhubpro.printing.MarginValues.UNIT,
            "clamped" to answer.clamped,
            "noteAr" to answer.noteAr,
            "noteEn" to answer.noteEn,
            "absentCollapsesToZero" to answer.absentCollapsesToZero
        )
    }

    private suspend fun submitPrintJob(call: MethodCall): Map<String, Any?> {
        if (printJob.size() == 0) error("EMPTY_JOB: no document in the job")
        // The call carries the job-wide options. They are kept on the session as well, so a document
        // without an override resolves against the same numbers, and the state handed back says so.
        val jobArguments = jobArgs(call)
        printJob.setJobOptions(
            com.mtolba.printerhubpro.printing.PrintJobArgs.jobOptions(
                jobArguments,
                printJob.jobOptions()
            )
        )
        var lastJobId = ""
        val summary = com.mtolba.printerhubpro.printing.PrintJobRunner.run(printJob) { index, document ->
            val session = preparePrintSourceSession(Uri.parse(document.uri))
            // Spec 8.52: this document's own overrides, and only those, laid over the job's arguments.
            val documentCall = MethodCall(
                call.method,
                com.mtolba.printerhubpro.printing.PrintJobArgs.withDocumentOptions(
                    jobArguments,
                    printJob.overridesOf(index)
                )
            )
            // Spec 8.52: this document's own page range, and the whole document only when it has none.
            // Before this the job always submitted "All", so a range set for one document was dropped.
            val answer = submitPrintPlan(
                documentCall,
                session,
                pageRangeOverride = com.mtolba.printerhubpro.printing.PrintJobArgs.rangeOf(
                    printJob.effectiveOptions(index)
                )
            )
            val job = answer["job"]
            val jobId = (job as? Map<*, *>)?.get("id")?.toString().orEmpty()
            if (jobId.isNotBlank()) lastJobId = jobId
            outcomeOf(answer)
        }
        return printJob.state() + mapOf(
            "stoppedAtIndex" to summary.stoppedAtIndex,
            "stoppedAtFileName" to summary.stoppedAtFileName,
            "stoppedReason" to summary.reason,
            // The outcome the run stopped at, on its own. It used to be a word prefixed to the reason.
            "stoppedOutcome" to (summary.stoppedOutcome?.name ?: ""),
            // A refusal the printer named travels as its code and keyword, so the screen words the reason
            // instead of printing the failure text. Empty when the failure named nothing.
            "stoppedCode" to summary.stoppedCode,
            "stoppedKeyword" to summary.stoppedKeyword,
            "complete" to summary.complete,
            // The last document the run sent: what the live monitor opens, when there is one.
            "lastJobId" to lastJobId
        )
    }

    /**
     * What one document's submit answer means. Anything that came back without `submitted = true` and
     * without `held = true` is uncertain, never "not printed": the paper may already be out.
     */
    private fun outcomeOf(
        result: Map<String, Any?>
    ): Pair<com.mtolba.printerhubpro.printing.Outcome, String> = when {
        result["submitted"] == true -> com.mtolba.printerhubpro.printing.Outcome.PRINTED to ""
        result["held"] == true -> com.mtolba.printerhubpro.printing.Outcome.HELD to
            result["holdId"]?.toString().orEmpty()
        else -> com.mtolba.printerhubpro.printing.Outcome.UNCERTAIN to
            (result["error"]?.toString() ?: result["failureCode"]?.toString().orEmpty())
                .ifBlank { "NOT_CONFIRMED" }
    }

    /** The raw argument map a job method received; the parsing itself lives in PrintJobArgs. */
    @Suppress("UNCHECKED_CAST")
    private fun jobArgs(call: MethodCall): Map<String, *> =
        call.arguments as? Map<String, *> ?: emptyMap<String, Any?>()

    private fun handlePickedDocument(uri: Uri?) {
        val result = pendingPickResult ?: return
        pendingPickResult = null
        if (uri == null) {
            result.error("pick_cancelled", "Document selection was cancelled.", null)
            return
        }
        // Read on the main thread, before the pick response is built, so a failed append pick cannot
        // leave the next pick appending by accident.
        val appendToJob = appendPickPending
        appendPickPending = false
        // Metadata query + PdfRenderer page counting is disk I/O; keep it off
        // the main thread so the preview response never freezes the UI.
        respondAsync(result) {
            try {
                val session = preparePrintSourceSession(uri)
                // Spec 8.48: an append pick adds to the job and answers with the job state. The
                // single-source session is deliberately left alone here.
                if (appendToJob) {
                    // The job's first document is the one the single-source flow already holds: adding a
                    // second document must not leave it behind, or the job would print only the new file.
                    val first = printSourceSession
                    if (printJob.size() == 0 && first != null) printJob.add(jobDocumentOf(first))
                    printJob.add(jobDocumentOf(session))
                    return@respondAsync printJob.state()
                }
                // A different first document is a different job: the documents picked for the previous
                // one do not belong to it.
                printJob.clear()
                printSourceSession = session
                lastPreviewFailure = null
                previewStateMap(session)
            } catch (error: Throwable) {
                // A failed append leaves the preview where it was: the document the user already chose
                // is still the one the preview and the single-document submit read.
                if (!appendToJob) {
                    printSourceSession = null
                    lastPreviewFailure = error.message ?: "Failed to prepare source preview"
                }
                throw error
            }
        }
    }

    /** One prepared source as a job document (spec 8.48). */
    private fun jobDocumentOf(
        session: PrintSourceSession
    ): com.mtolba.printerhubpro.printing.PrintJobSession.Document =
        com.mtolba.printerhubpro.printing.PrintJobSession.Document(
            uri = session.sourceUri.toString(),
            displayName = session.displayName,
            mimeType = session.mimeType,
            sizeBytes = session.sizeBytes,
            pageCount = session.textLayout?.pageCount ?: session.totalPages,
            textOnly = !session.isPdf && !session.isImage
        )

    /**
     * 44.1/44.2: the print source as a file the repository can read, and whether the caller owns the
     * copy. A file:// source is used where it lies; anything else - a share-sheet content:// above
     * all - is copied into the cache, because the thermal path hands the repository a path and the
     * host is where URI handling belongs. Null means the source could not be read at all, which is a
     * named refusal rather than an empty send.
     */
    private fun thermalSourceCopy(session: PrintSourceSession): Pair<File, Boolean>? {
        val uri = session.sourceUri
        if (uri.scheme == "file") {
            val direct = uri.path?.let { File(it) }
            if (direct != null && direct.isFile) return direct to false
        }
        val dir = File(cacheDir, "thermal").apply { mkdirs() }
        val extension = session.displayName.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.take(12)
        val copy = File(dir, if (extension.isEmpty()) "source" else "source.$extension")
        val copied = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                copy.outputStream().use { output -> input.copyTo(output) }
            }
        }.getOrNull() ?: return null
        if (copied <= 0L) return null
        return copy to true
    }

    private fun preparePrintSourceSession(originalUri: Uri): PrintSourceSession {
        runCatching {
            contentResolver.takePersistableUriPermission(
                originalUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        var uri = originalUri
        var meta = PrintDocumentHelper.readFileMeta(applicationContext, originalUri)
        // Spec 52b2: any file type may arrive (share sheet, open-with), and the policy names what
        // each one gets. There is no refusal here: SourceFormatPolicy.classify returns PRINTABLE,
        // PRINTABLE_TEXT_ONLY or NEEDS_CONVERSION and never UNSUPPORTED, so a gate that refused
        // "the rest" was a gate that could not fire.
        val verdict = com.mtolba.printerhubpro.printing.SourceFormatPolicy.classify(
            meta.displayName, meta.mimeType
        )
        if (verdict.status == com.mtolba.printerhubpro.printing.SourceFormatPolicy.Status.NEEDS_CONVERSION) {
            // HEIC/HEIF/AVIF photo: print a JPEG made on the device. The FileProvider serves
            // cache/scans/, so the converted file lives in cache/scans/converted/.
            val converted = com.mtolba.printerhubpro.printing.HeicToJpegConverter.convert(
                applicationContext, originalUri, File(cacheDir, "scans/converted")
            )
            val file = converted.file
            if (!converted.ok || file == null) {
                // 50.85: a key, not a key glued to an English label and an Arabic clause. Dart received all
                // three and had no way to word them, so an English screen showed an Arabic sentence. The
                // label and the converter's own reason go to the log; the screen words the key.
                android.util.Log.w(
                    "FlutterFrontendActivity",
                    "source format not converted: ${verdict.label} / ${converted.reason}"
                )
                error("SOURCE_FORMAT_NOT_CONVERTIBLE")
            }
            uri = FileProvider.getUriForFile(
                applicationContext,
                "${applicationContext.packageName}.fileprovider",
                file
            )
            val baseName = meta.displayName.substringBeforeLast('.', meta.displayName).ifBlank { "image" }
            meta = PrintDocumentHelper.FileMeta(
                displayName = "$baseName.jpg",
                mimeType = "image/jpeg",
                sizeBytes = file.length()
            )
        }
        val isPdf = PrintDocumentHelper.isPdf(meta)
        val isImage = PrintDocumentHelper.isImage(meta)
        val totalPages =
            when {
                isPdf -> PrintDocumentHelper.getPdfPageCount(applicationContext, uri) ?: 0
                isImage -> 1
                else -> 0
            }
        val supportsSelection = isPdf && totalPages > 0
        val selectedPages = if (supportsSelection) (1..totalPages).toSet() else emptySet()
        val previewKind = when {
            supportsSelection -> "pdf_single"
            isPdf -> "pdf_unavailable"
            isImage -> "image_single"
            else -> "file_summary"
        }
        val userMessage = when {
            supportsSelection -> "Real PDF preview is ready. You can select exact pages."
            isPdf -> "PDF detected, but page parsing is unavailable for this source."
            isImage -> "Image preview is ready. This source is submitted as a single-page print payload."
            else -> "Preview rendering is unavailable for this file type. Full file can still be submitted."
        }
        val technicalMessage = when {
            supportsSelection -> "PdfRenderer pageCount=$totalPages"
            isPdf -> "PdfRenderer returned pageCount <= 0 or descriptor was unreadable."
            isImage -> "Bitmap decode path active for image mime=${meta.mimeType.ifBlank { "image/*" }}"
            else -> "Non-PDF source: ${meta.mimeType.ifBlank { "application/octet-stream" }}"
        }
        // Row 7.2: read the document's own facts once per source. Every caller of this function runs
        // inside respondAsync (IO), so the PdfRenderer colour sampling never blocks the main thread.
        // A failed read leaves the facts as "not readable" and does not fail the pick.
        // The kind comes from the file's own first bytes first (a misnamed file shows what it is), then name and mime.
        val factsHead = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(512)
                val read = input.read(buffer)
                if (read > 0) buffer.copyOf(read) else ByteArray(0)
            }
        }.getOrNull() ?: ByteArray(0)
        val factsPlan = com.mtolba.printerhubpro.printing.DocumentTypeRouter.plan(meta.displayName, meta.mimeType, factsHead)
        val factsKind = factsPlan.kind.name
        // Spec 8.47: a requirement this phone does not meet is named now, when the file is picked,
        // instead of surfacing later as a failed print.
        val formatRequirements = com.mtolba.printerhubpro.printing.FormatRequirements.requirementsFor(factsPlan.kind)
        val unmetRequirements = com.mtolba.printerhubpro.printing.FormatRequirements.unmetOn(
            factsPlan.kind,
            android.os.Build.VERSION.SDK_INT
        )
        val unmetSuffix = if (unmetRequirements.isEmpty()) "" else " " + unmetRequirements.joinToString(" ")
        val documentFacts = com.mtolba.printerhubpro.flutter.DocumentFactsPayload.from(
            runCatching {
                com.mtolba.printerhubpro.printing.DocumentFactsReader.read(applicationContext, uri, meta.displayName, meta.mimeType)
            }.getOrNull(),
            factsKind
        )
        // Spec 8.2/8.3: a text-only format gets real laid-out pages for the preview, from the same
        // text, splitter and line metrics as the print write. A failure keeps the file summary and
        // records its reason in the technical message; it never invents a page count.
        val textPreview = if (!isPdf && !isImage) buildTextPreviewLayout(uri, meta) else null
        val textLayout = textPreview?.takeIf { it.ok }
        return PrintSourceSession(
            sourceUri = uri,
            displayName = meta.displayName,
            mimeType = meta.mimeType.ifBlank { "application/octet-stream" },
            sizeBytes = meta.sizeBytes,
            isPdf = isPdf,
            isImage = isImage,
            previewKind = if (textLayout != null) "text_pages" else previewKind,
            totalPages = totalPages,
            pageSelectionSupported = supportsSelection,
            selectedPages = selectedPages,
            pageRange = "All",
            formatNote = verdict.note,
            userMessageKey = when {
                // The text-page sentence carries its own page count and has no keyed form yet, so the
                // screen shows the host's own words rather than a key that would drop the number.
                textLayout != null -> ""
                supportsSelection -> "preview.pdfReady"
                isPdf -> "preview.pdfPageParseUnavailable"
                isImage -> "preview.imageReady"
                else -> "preview.typeUnavailable"
            },
            userMessage = (if (textLayout != null) {
                "معاينة النص جاهزة: ${textLayout.pageCount} صفحة على ورق A4 بلا هوامش. " +
                    "تُعرض نصوص المستند فقط، أما خطوط الملف الأصلي وجداوله وصوره فلا تظهر، " +
                    "وقد يتغير عدد الصفحات حسب الورق المختار عند الطباعة."
            } else {
                userMessage
            }) + unmetSuffix,
            technicalMessage = if (textLayout != null) {
                "Text pages: ${textLayout.pageCount} (SourcePreviewLayout.previewLayout, 595x842 pt, no margins)"
            } else if (textPreview != null && textPreview.reason != com.mtolba.printerhubpro.printing.SourcePreviewLayout.PreviewLayout.NOT_A_TEXT_ROUTE) {
                "$technicalMessage; text preview unavailable: ${textPreview.reason}"
            } else {
                technicalMessage
            },
            documentFacts = documentFacts,
            textLayout = textLayout,
            formatRequirements = formatRequirements,
            unmetRequirements = unmetRequirements
        )
    }

    /**
     * Spec 8.2/8.3: copies the source into the cache (keeping its extension, which the router reads)
     * and asks the print adapter how many text pages it makes. A file over the extraction cap, or one
     * that cannot be copied, answers a failed layout with the reason.
     */
    private fun buildTextPreviewLayout(
        uri: Uri,
        meta: PrintDocumentHelper.FileMeta
    ): com.mtolba.printerhubpro.printing.SourcePreviewLayout.PreviewLayout {
        fun failed(reason: String) =
            com.mtolba.printerhubpro.printing.SourcePreviewLayout.PreviewLayout.failed(reason)
        if (meta.sizeBytes > TEXT_PREVIEW_MAX_BYTES) {
            return failed("الملف أكبر من ${TEXT_PREVIEW_MAX_BYTES / (1024 * 1024)} ميغابايت، ولا يمكن قراءة نصه على الهاتف.")
        }
        val extension = meta.displayName.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.take(12)
        val dir = File(cacheDir, "preview_text").apply { mkdirs() }
        val copy = File(dir, if (extension.isEmpty()) "source" else "source.$extension")
        return try {
            val copied = contentResolver.openInputStream(uri)?.use { input ->
                copy.outputStream().use { output -> input.copyTo(output) }
            } ?: return failed(
                com.mtolba.printerhubpro.printing.ExtractFailureCodes.SOURCE_UNREADABLE
            )
            if (copied > TEXT_PREVIEW_MAX_BYTES) {
                failed(com.mtolba.printerhubpro.printing.ExtractFailureCodes.SOURCE_TOO_LARGE_FOR_TEXT)
            } else {
                com.mtolba.printerhubpro.printing.SourcePreviewLayout(copy).previewLayout()
            }
        } catch (error: Exception) {
            android.util.Log.w(
                "FlutterFrontendActivity",
                "text preview failed: ${error.message ?: error.javaClass.simpleName}"
            )
            failed(com.mtolba.printerhubpro.printing.ExtractFailureCodes.SOURCE_UNREADABLE)
        } finally {
            copy.delete()
        }
    }

    /** Spec 52b: http(s) link from ACTION_SEND text, or ACTION_VIEW of an http(s) document URL. */
    private fun extractSharedLink(incoming: Intent?): String? {
        if (incoming == null) return null
        return when (incoming.action) {
            Intent.ACTION_SEND -> {
                if (incoming.type?.startsWith("text/") != true) return null
                val text = incoming.getStringExtra(Intent.EXTRA_TEXT)
                com.mtolba.printerhubpro.network.SharedLinkParser.firstLink(text)
            }
            Intent.ACTION_VIEW -> {
                val data = incoming.data?.toString()
                if (data != null && (data.startsWith("http://", true) || data.startsWith("https://", true))) {
                    com.mtolba.printerhubpro.network.SharedLinkParser.firstLink(data)
                } else null
            }
            else -> null
        }
    }

    private fun extractExternalUris(incoming: Intent?): List<Uri> {
        if (incoming == null) return emptyList()
        // Debug-only test seam (printer-sim). The share URI is not always readable in CI: the
        // emulator's MediaStore takes no row from the shell on API 29+, and a file:// path outside the
        // app's own storage is not readable under scoped storage. This extra hands the activity a path
        // inside its OWN external files dir, which it can read without a provider, so the print path
        // can still be exercised. It is not the share: a run that takes this route proves nothing
        // about the content:// intake, and the harness records the share as red when it uses it.
        com.mtolba.printerhubpro.intake.ShareTestSeam.pathOrNull(
            incoming.getStringExtra(com.mtolba.printerhubpro.intake.ShareTestSeam.EXTRA),
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        )?.let { return listOf(Uri.fromFile(it)) }
        val clipUris = incoming.clipData?.let { clip ->
            (0 until clip.itemCount).mapNotNull { index -> clip.getItemAt(index).uri }
        }.orEmpty()
        val raw = when (incoming.action) {
            Intent.ACTION_VIEW -> listOfNotNull(incoming.data).ifEmpty { clipUris }
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) {
                    incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                }
            )
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                (incoming.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty() + clipUris).distinct()
            }
            else -> emptyList()
        }.ifEmpty { clipUris }
        // http(s) links are handled by extractSharedLink, never opened as a document. Filter the
        // WHOLE result (data, EXTRA_STREAM and ClipData), not just one source.
        return raw.filterNot {
            it.scheme.equals("http", true) || it.scheme.equals("https", true)
        }
    }

    private fun consumeExternalSourceIfNeeded() {
        // The share card is mounted: the file waits for the user's confirm instead of becoming the source.
        if (quickPrintCardAvailable) return
        val uri = pendingExternalUris.firstOrNull() ?: return
        pendingExternalUris = emptyList()
        val session = runCatching { preparePrintSourceSession(uri) }.getOrElse { error ->
            printSourceSession = null
            lastPreviewFailure = error.message ?: "Failed to prepare shared source"
            diagSource("consumeExternalSource:prepare-failed")
            throw error
        }
        printSourceSession = session
        lastPreviewFailure = null
        diagSource("consumeExternalSource:prepared")
    }

    /**
     * Stable contract for the engine estimator's facts. NOT computed here: the engine team owns
     * filling these when its estimator lands. Until then every key is null = unknown (never 0,
     * never false, never an empty list, because those would claim a fact we do not have).
     * Types when known: impressions Int, sheets Int, duplexAssumed Bool, lastSheetSingleSided Bool,
     * pagesUnknown Bool, mixedPageSizes List<String>, scannedPages Int, colourContent Bool,
     * warnings List<String> (codes). "sheets" is also always null here.
     */
    private val ESTIMATOR_FACTS_UNKNOWN: Map<String, Any?> = mapOf(
        "impressions" to null, "sheets" to null, "duplexAssumed" to null, "lastSheetSingleSided" to null,
        "pagesUnknown" to null, "mixedPageSizes" to null, "scannedPages" to null,
        "colourContent" to null, "warnings" to null
    )

    /**
     * Row 50.25: the last blank-page scan, keyed by the source it was taken from.
     *
     * The decision record needs the scan, and scanning again at record time would re-read the whole document
     * for a bookkeeping row. The scan that the screen already asked for is kept here and reused only while it
     * belongs to the source on screen; a different source leaves it behind, so a stale list can never be
     * written against another document.
     */
    private var lastBlankScan: Pair<String, List<Int>>? = null

    private fun blankPagesMap(session: PrintSourceSession?): Map<String, Any?> {
        if (session == null) {
            return mapOf("ok" to false, "reason" to "NO_SOURCE", "blankPages" to emptyList<Int>(), "sourceId" to "")
        }
        val r = com.mtolba.printerhubpro.core.BlankPageDetector.scan(
            contentResolver, session.sourceUri, session.isPdf, session.isImage
        )
        if (r.ok) lastBlankScan = sourceIdOf(session) to r.blankPages
        return mapOf(
            "ok" to r.ok,
            "reason" to r.reason,
            "scanned" to r.scanned,
            "blankPages" to r.blankPages,
            "complete" to r.complete,
            // Same id as previewStateMap.sourceId: drop this result if they differ.
            "sourceId" to sourceIdOf(session)
        )
    }

    /** Identity of the selected print source; changes whenever the user picks another file. */
    private fun sourceIdOf(session: PrintSourceSession): String =
        "${session.selectedAt}:${session.sourceUri.toString().hashCode()}"

    /**
     * Debug-only trace of the print-source session.
     *
     * printer-sim run 48188171842: the preview showed a shared PDF with canSubmit true, and the
     * printer-selection screen two taps later reported hasSource false - a shared document with no
     * route to printing. This line is how the harness sees the moment the app loses it, without a
     * debugger: every answer that carries the session writes where it was asked and what it held.
     * Release builds write nothing.
     */
    private fun diagSource(where: String) {
        val debuggable = (applicationInfo.flags and
            android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        Log.i(
            "TolbaPreviewDiag",
            "$where hasSource=${printSourceSession != null} pending=${pendingExternalUris.size} " +
                "failure=${lastPreviewFailure ?: "none"}"
        )
    }

    private fun previewStateMap(session: PrintSourceSession?): Map<String, Any?> {
        if (session == null) {
            return mapOf(
                "hasSource" to false,
                "previewKind" to "none",
                "fileName" to "",
                "mimeType" to "",
                "sizeBytes" to -1L,
                "pageSelectionSupported" to false,
                "totalPages" to 0,
                "pagesAreEstimate" to false,
                "selectedPages" to emptyList<Int>(),
                "selectedPagesCount" to 0,
                "pageRange" to "All",
                "canSubmit" to false,
                "previewAvailable" to false,
                "rotationDegrees" to 0,
                "rotationSupported" to false,
                "userMessage" to "No source selected yet.",
                "userMessageKey" to "",
                "technicalMessage" to "Pick a file using pickPrintSource.",
                "documentFacts" to com.mtolba.printerhubpro.flutter.DocumentFactsPayload.from(null, null)
            )
        }
        val selectedPages = session.selectedPages.toList().sorted()
        // 9.1: the gate reads the pages the user actually picked, so an empty pick stays unsendable. Its
        // sheet figures are for ONE copy, single-sided: the preview does not know the job's copies or duplex,
        // and the confirm step's own estimate is the one that prices the job.
        val selectionGate = com.mtolba.printerhubpro.document.PrintSelectionGate.summarize(
            com.mtolba.printerhubpro.document.PageSelection.Pages(selectedPages),
            session.totalPages,
            1,
            false
        ).let { gate ->
            if (session.pageSelectionSupported) gate
            else gate.copy(canSend = true, blockReason = null)
        }
        return mapOf(
            "hasSource" to true,
            "previewKind" to session.previewKind,
            "fileName" to session.displayName,
            "mimeType" to session.mimeType,
            "sizeBytes" to session.sizeBytes,
            "pageSelectionSupported" to session.pageSelectionSupported,
            // A text source shows its laid-out page count here only; session.totalPages stays 0 for the job.
            "totalPages" to (session.textLayout?.pageCount ?: session.totalPages),
            "pagesAreEstimate" to (session.textLayout != null),
            "selectedPages" to selectedPages,
            "selectedPagesCount" to selectedPages.size,
            "pageRange" to session.pageRange,
            // 9.1: one place decides whether these pages may be sent, and it names why not.
            "canSubmit" to selectionGate.canSend,
            "planPages" to selectionGate.planPages,
            "selectionBlockReason" to selectionGate.blockReason,
            "plannedImpressions" to selectionGate.estimate?.impressions,
            "plannedSheets" to selectionGate.estimate?.sheets,
            "previewAvailable" to (session.pageSelectionSupported || session.isImage || session.textLayout != null),
            "rotationDegrees" to session.rotationDegrees,
            "rotationSupported" to rotationSupported(session),
            "error" to session.validationError,
            // Honest limitation for text-only formats (TXT, DOCX); "" when none.
            "formatNote" to session.formatNote,
            // Spec 8.47: the system requirement per format, and the ones this phone fails.
            "formatRequirements" to session.formatRequirements,
            "unmetRequirements" to session.unmetRequirements,
            "sourceId" to sourceIdOf(session),
            "userMessage" to session.userMessage,
            // The key the screen words; "" means this message is the host's own words.
            "userMessageKey" to session.userMessageKey,
            "technicalMessage" to session.technicalMessage,
            "selectedAt" to session.selectedAt,
            "documentFacts" to session.documentFacts
        )
    }

    /**
     * Spec 9.1: the direct path ships the user's own bytes, and only a PDF can carry a rotation in
     * them (PdfPageRotator rewrites the page's own /Rotate). An image or another format is refused
     * at send time, so the preview offers no control the job could not keep.
     */
    private fun rotationSupported(session: PrintSourceSession): Boolean = session.isPdf

    /**
     * Spec 9.1: rotation is a print setting, not a display trick. The value is kept on the
     * print-source session so [submitPrintPlan] sends it with the plan; the direct path rewrites
     * the PDF's /Rotate from it and refuses a format that cannot carry one.
     */
    private fun setPreviewRotation(degrees: Int): PrintSourceSession {
        val session = printSourceSession ?: error("No source selected")
        if (!rotationSupported(session)) {
            error("Rotation is unavailable for this source type.")
        }
        session.rotationDegrees = com.mtolba.printerhubpro.printing.PageRotation.payloadDegrees(degrees)
        printSourceSession = session
        return session
    }

    private fun updatePageRange(rangeText: String): PrintSourceSession {
        val session = printSourceSession ?: error("No source selected")
        if (!session.pageSelectionSupported) {
            session.validationError = "Page-range selection is available only for parseable single PDF sources."
            printSourceSession = session
            return session
        }
        val parsed = PrintDocumentHelper.parsePageRange(rangeText, session.totalPages)
        parsed.error?.let {
            session.validationError = it
            printSourceSession = session
            return session
        }
        session.selectedPages = parsed.pages
        session.pageRange = PrintDocumentHelper.compressPagesToRange(
            parsed.pages,
            session.totalPages
        ).ifBlank { "All" }
        session.validationError = if (session.selectedPages.isEmpty()) {
            "Select at least one page."
        } else {
            null
        }
        printSourceSession = session
        return session
    }

    private fun togglePageSelection(page: Int): PrintSourceSession {
        val session = printSourceSession ?: error("No source selected")
        if (!session.pageSelectionSupported) {
            error("Page selection is unavailable for this source type.")
        }
        if (page !in 1..session.totalPages) {
            error("Page $page is outside the available range 1..${session.totalPages}")
        }
        val updated = session.selectedPages.toMutableSet()
        if (!updated.add(page)) {
            updated.remove(page)
        }
        session.selectedPages = updated
        session.pageRange = PrintDocumentHelper.compressPagesToRange(updated, session.totalPages)
            .ifBlank { "All" }
        session.validationError = if (updated.isEmpty()) "Select at least one page." else null
        printSourceSession = session
        return session
    }

    /** Rows 32.5/32.7: uses only this document and the selected printer's reported lists. */
    private fun documentPlanReview(
        printer: PrinterDevice,
        session: PrintSourceSession?,
        draft: Map<*, *>
    ): Map<String, Any?> {
        fun chosen(key: String): String? = draft[key]?.toString()?.trim()
            ?.takeUnless { it.isEmpty() || it.uppercase() in setOf("AUTO", "UNKNOWN") }
        val colour = when (chosen("colorMode")?.uppercase()) {
            "COLOR", "COLOUR" -> com.mtolba.printerhubpro.printing.PrintColour.COLOUR
            "MONO", "MONOCHROME" -> com.mtolba.printerhubpro.printing.PrintColour.MONO
            else -> null
        }
        val quality = chosen("quality")?.let { name ->
            com.mtolba.printerhubpro.printing.PrintQuality.entries.firstOrNull { it.name == name.uppercase() }
        }
        val settings = com.mtolba.printerhubpro.printing.PrintSettings(
            printerName = printer.customName.ifBlank { printer.name },
            trayName = chosen("paperSource"), mediaSize = chosen("paperSize"),
            mediaType = chosen("mediaType"), colour = colour, quality = quality,
            duplex = chosen("duplexMode")?.uppercase() in setOf("DUPLEX_LONG", "DUPLEX_SHORT"),
            // 32.7 / 749: the finishing the user asked for, when they asked for one. Blank is "no
            // finishing": nothing is chosen for them, and the plan's التشطيب line says "بدون" for a
            // reason rather than because the app never looked.
            finishing = chosen("finishing"),
            copies = (draft["copies"] as? Number)?.toInt() ?: 1,
            selectedPages = session?.selectedPages?.takeIf { it.isNotEmpty() }?.sorted(),
            // 32.3: the margin and the scaling the user picked, when they picked one. A null here is
            // "not chosen" and the plan says so; it is never reported as a chosen zero.
            marginHundredthsOfMm = (draft["marginMillimetres"] as? Number)?.toInt()
                ?.let { com.mtolba.printerhubpro.printing.MarginValues.hundredthsOf(it.toDouble()) },
            scaling = chosen("scalingMode")
        )
        val reported = printer.capabilityTruth.uppercase() in setOf("AVAILABLE", "LIMITED")
        fun list(raw: String): List<String>? = if (!reported) null else
            raw.split(',').map { it.trim() }.filter { it.isNotEmpty() && it.uppercase() !in setOf("AUTO", "UNKNOWN") }
                .takeIf { it.isNotEmpty() }
        val sizes = list(printer.supportedPaperSizes)
        val colours = list(printer.supportedColorModes)
        val duplexes = list(printer.supportedDuplexModes)
        // 6.28-6.33 / 32.5 / 34.11: the finishings the printer itself reported, so a request for one is
        // allowed on a printer that reported it and refused on one that reported its list without it.
        // A printer that reported no finishing leaves this null, and null refuses nothing.
        val finishings = com.mtolba.printerhubpro.printing.PrintDecisionInputs
            .reportedFinishings(printer.capabilitiesJson)
            .takeIf { it.isNotEmpty() }
        val caps = com.mtolba.printerhubpro.printing.PrinterCaps(
            mediaSizes = sizes,
            colour = colours?.let { values -> values.any { it.uppercase() in setOf("COLOR", "COLOUR") } },
            duplex = duplexes?.let { values -> values.any { it.uppercase() in setOf("DUPLEX_LONG", "DUPLEX_SHORT") } },
            // 34.11: the whole reported set, not a Boolean about stapling: the confirm sheet shows
            // the name that was asked for and the check compares that name against this set.
            finishings = finishings?.map { it.trim().lowercase() }?.toSet()
        )
        val facts = com.mtolba.printerhubpro.printing.DocumentFacts(
            totalPages = session?.totalPages?.takeIf { it > 0 },
            selectedPages = settings.selectedPages,
            pageSizes = (session?.documentFacts?.get("pageSizes") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
        )
        return com.mtolba.printerhubpro.flutter.DocumentPlanReview.build(settings, caps, facts)
    }

    private suspend fun buildPrintSetupState(printerId: String?): Map<String, Any?> {
        val printers = repo.printers.first()
        val stored = printerId
            ?.takeIf { it.isNotBlank() }
            ?.let { selectedId -> printers.firstOrNull { it.id == selectedId } }
            ?: error("PRINTER_NOT_FOUND")
        // 8.39/6.19: the pages-per-sheet choices below are what this printer itself reported, and a printer
        // that was never asked is asked here, once. An empty picker is a request the user never gets to
        // make, and that is how the n-up request stopped reaching the printer.
        val printer = repo.learnNumberUpEvidence(stored)
        val session = printSourceSession
        val hasPdfSelection = session?.pageSelectionSupported == true
        val capabilityState = resolveCapabilityState(
            printer = printer,
            protocol = printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol)),
            hasPdfPageSelection = hasPdfSelection
        )
        val summary = FlutterUiBridgeMapper.printerSummary(printer)
        val warnings = mutableListOf<String>()
        warnings += capabilityState.support.unsupportedReasons()
        if (session == null) {
            warnings += "No source selected yet."
        }
        session?.validationError?.let { warnings += it }
        if (session != null && session.isPdf && session.totalPages <= 0) {
            warnings += "PDF page parsing is unavailable; page-level selection cannot be guaranteed."
        }

        fun <T> enumOptions(values: List<T>, id: (T) -> String, label: (T) -> String): List<Map<String, Any?>> {
            return values.map { value ->
                mapOf(
                    "id" to id(value),
                    "label" to label(value)
                )
            }
        }

        return mapOf(
            "printerId" to printer.id,
            "printerDisplayName" to printer.customName.ifBlank { printer.name },
            "capabilityTruth" to capabilityState.truth.name,
            "capabilitySource" to capabilityState.source,
            "fileName" to (session?.displayName ?: ""),
            "mimeType" to (session?.mimeType ?: ""),
            "pageCount" to (session?.totalPages ?: 0),
            "pageRange" to (session?.pageRange ?: "All"),
            "selectedPages" to (session?.selectedPages?.toList()?.sorted() ?: emptyList<Int>()),
            "supportsPageSelection" to hasPdfSelection,
            "protocolOptions" to enumOptions(
                capabilityState.protocolOptions,
                { it.name },
                { it.label }
            ),
            "paperSizes" to enumOptions(capabilityState.paperSizes, { it.name }, { it.label }),
            "colorModes" to enumOptions(capabilityState.colorModes, { it.name }, { it.label }),
            "duplexModes" to enumOptions(
                // Row 7.2: the printer's own list, narrowed by what the document needs (a one-page document is not offered two-sided).
                com.mtolba.printerhubpro.printing.CommonPrintOptions.duplexFor(
                    capabilityState.duplexModes,
                    { it.name },
                    session?.documentFacts?.get("duplexRelevant") as? Boolean
                ),
                { it.name },
                { it.label }
            ),
            "qualities" to enumOptions(capabilityState.qualities, { it.name }, { it.label }),
            // 34.26.b: the output orders this printer reported, from page-delivery-supported. An empty list
            // is the honest answer for a printer whose connection cannot express output order (RAW, LPD, PJL),
            // and the setup step says that in words instead of offering a choice that would do nothing.
            "pageDeliveryOptions" to com.mtolba.printerhubpro.printing.PrintDecisionInputs
                .reportedPageDeliveries(printer.capabilitiesJson)
                .map { keyword -> mapOf("id" to keyword, "label" to keyword) },
            // 34.11: the finishings this printer reported, in the app's own vocabulary, so the setup
            // step offers what the device said it can do. A printer that reported none gives an
            // empty list, and the step then shows no finishing control.
            "finishings" to com.mtolba.printerhubpro.printing.PrintDecisionInputs
                .reportedFinishings(printer.capabilitiesJson)
                .map { name ->
                    mapOf(
                        "id" to name,
                        "label" to com.mtolba.printerhubpro.printing.PrintPlanBuilder.finishingLabel(name)
                    )
                },
            // 6.13-6.18: the choices are what this printer reported, and each one carries the
            // media-source keyword itself as its id, so the user's pick needs no translation later.
            // The automatic choice keeps the screen's own "AUTO" id: an empty id is what the
            // dropdown reads as "nothing selected", and the screen translates that one entry's
            // label per locale. It never reaches the wire - PaperSourceCatalog.resolve maps it to
            // no choice, which is what sends no media-source attribute at all.
            "inputTrays" to com.mtolba.printerhubpro.printing.PaperSourceCatalog
                .choices(printer.capabilitiesJson, printer.supportedPaperSources)
                .map { mapOf("id" to it.wire.ifEmpty { "AUTO" }, "label" to it.label) },
            "orientations" to enumOptions(
                PageOrientation.entries,
                { it.name },
                { it.label }
            ),
            "mediaTypes" to capabilityState.mediaTypes.map {
                mapOf(
                    "id" to it,
                    "label" to it
                )
            },
            // 6.20: the scaling modes this printer reported, in the engine's own vocabulary
            // ("fit", "actual"). Empty means it reported none, so the setup step offers no picker
            // at all rather than three modes nobody named.
            "scalingModes" to (
                com.mtolba.printerhubpro.printing.IppLayoutCapabilities
                    .storedScalings(printer.capabilitiesJson)?.sorted() ?: emptyList()
                ),
            // 6.19: the n-up values this printer advertised, in the order it reported them. Empty means it
            // said nothing - the picker then offers nothing rather than a control that says "not supported",
            // because silence is not a refusal. The availability below says which of the two it is.
            "pagesPerSheetModes" to (
                com.mtolba.printerhubpro.printing.IppLayoutCapabilities
                    .storedNumberUp(printer.capabilitiesJson) ?: emptyList()
                ),
            "pagesPerSheetAvailability" to com.mtolba.printerhubpro.printing.IppLayoutCapabilities
                .numberUpAvailability(printer.capabilitiesJson).name,
            // 6.34: the copies range this printer itself reported, so the setup field can hold what
            // the printer accepts instead of the app's own 1..999. Null at either end means the
            // printer said nothing there, and the Dart side then keeps its own bound - silence is
            // not a bound and the app must not invent one.
            "copiesMin" to com.mtolba.printerhubpro.printing.JobSettingLimits
                .fromCapabilities(printer.capabilitiesJson).copiesMin,
            "copiesMax" to com.mtolba.printerhubpro.printing.JobSettingLimits
                .fromCapabilities(printer.capabilitiesJson).copiesMax,
            // 6.27: what the printer said about collation - true, false, or null when it never listed
            // the attribute. The screen needs the three states to say, before the person sends, that the
            // copies will not come out collated: with the answer absent, collateWordFor sends no word
            // and the device decides the order, so a silent screen would be the app not saying what it
            // knows it did not do.
            "collationSupported" to com.mtolba.printerhubpro.printing.IppLayoutCapabilities
                .storedCollationSupported(printer.capabilitiesJson),
            "support" to mapOf(
                "copies" to optionAvailability(capabilityState.support.copies),
                "paperSize" to optionAvailability(capabilityState.support.paperSize),
                "tray" to optionAvailability(capabilityState.support.tray),
                "duplex" to optionAvailability(capabilityState.support.duplex),
                "color" to optionAvailability(capabilityState.support.color),
                "quality" to optionAvailability(capabilityState.support.quality),
                "scaling" to optionAvailability(capabilityState.support.scaling),
                "margins" to optionAvailability(capabilityState.support.margins),
                "pageRange" to optionAvailability(capabilityState.support.pageRange)
            ),
            // The transport a job will use. Left out when it cannot be said; a non-AUTO default protocol is the
            // user's pick (the only writer besides backup restore is the manual-add form).
            "transport" to repo.transportDecision(
                printer = printer,
                requested = safeProtocol(printer.defaultProtocol),
                requestedByUser = safeProtocol(printer.defaultProtocol) != PrinterProtocol.AUTO
            )?.toBridgeMap(),
            "defaults" to mapOf(
                "protocol" to safeProtocol(printer.defaultProtocol).name,
                "copies" to printer.defaultCopies.coerceIn(1, 999),
                "orientation" to safeOrientation(printer.defaultOrientation).name,
                // A stored device default only counts when the printer listed that size; a stored
                // "A4" cannot be told from the old built-in default, so it is not treated as a pick.
                "paperSize" to safePaperSize(printer.defaultPaperSize)
                    .takeIf { it in capabilityState.paperSizes && it != PaperSize.UNKNOWN }
                    .let { it ?: PaperSize.UNKNOWN }.name,
                // The list above is keyed by keyword, so the current value is the keyword too -
                // and the automatic source is the screen's own "AUTO", never an empty id.
                "paperSource" to com.mtolba.printerhubpro.printing.PaperSourceCatalog
                    .wire(safePaperSource(printer.defaultPaperSource)).ifEmpty { "AUTO" },
                "quality" to safeQuality(printer.defaultQuality)
                    .takeIf { it in capabilityState.qualities && it != PrintQuality.UNKNOWN }
                    .let { it ?: PrintQuality.UNKNOWN }.name,
                "colorMode" to safeColorMode(printer.defaultColorMode).name,
                "duplexMode" to safeDuplexMode(printer.defaultDuplexMode).name,
                "scalingMode" to "",
                "mediaType" to "Auto"
            ),
            "catalog" to mapOf(
                // Absent is unknown, not a plausible answer: no match type and no confidence, never "generic_fallback"
                // and never 55%. The mapper always sends both keys, so this is the shape a caller with no summary
                // gets, not a value anybody measured.
                "matchType" to (summary["catalogMatchType"] ?: "unresolved"),
                "matchConfidence" to (summary["catalogMatchConfidence"] ?: 0.0),
                "displayLabel" to (summary["catalogDisplayLabel"] ?: printer.name),
                "imageAssetKey" to (summary["imageAssetKey"] ?: "generic"),
                "imageUrl" to (summary["imageUrl"] ?: "")
            ),
            "warnings" to warnings.distinct(),
            "canSubmit" to (
                session != null &&
                    session.validationError == null &&
                    capabilityState.allowsSubmission
            )
        )
    }

    private fun optionAvailability(value: OptionAvailability): String {
        return value.name.lowercase(Locale.US)
    }

    /** U-1: bridge preset map → PrinterPreset (tolerant: absent/blank optional fields stay blank). */
    private fun presetFromMap(map: Map<*, *>): com.mtolba.printerhubpro.data.PrinterPreset {
        val name = map["name"]?.toString().orEmpty().trim()
        if (name.isBlank()) error("preset.name is required")
        return com.mtolba.printerhubpro.data.PrinterPreset(
            name = name,
            protocol = map["protocol"]?.toString().orEmpty(),
            paperSource = map["paperSource"]?.toString().orEmpty(),
            copies = (map["copies"] as? Number)?.toInt() ?: 0,
            orientation = map["orientation"]?.toString().orEmpty(),
            paperSize = map["paperSize"]?.toString().orEmpty(),
            quality = map["quality"]?.toString().orEmpty(),
            colorMode = map["colorMode"]?.toString().orEmpty(),
            duplexMode = map["duplexMode"]?.toString().orEmpty(),
            mediaType = map["mediaType"]?.toString().orEmpty()
        )
    }

    /** U-1: PrinterPreset → bridge map (keys mirror docs/WAVE2_CONTRACT.md preset schema). */
    private fun presetToMap(preset: com.mtolba.printerhubpro.data.PrinterPreset): Map<String, Any?> {
        return mapOf(
            "name" to preset.name,
            "protocol" to preset.protocol,
            "paperSource" to preset.paperSource,
            "copies" to preset.copies,
            "orientation" to preset.orientation,
            "paperSize" to preset.paperSize,
            "quality" to preset.quality,
            "colorMode" to preset.colorMode,
            "duplexMode" to preset.duplexMode,
            "mediaType" to preset.mediaType
        )
    }

    /**
     * Spec 7.1/7.2: validate-before-send. Needs printerId, copies, pagesPerSheet and collate from the UI;
     * a missing one is reported, never defaulted. The validator covers only those three settings and the
     * response says so (checkedFields / notCheckedFields). Written, not compiled, not run; needs D's
     * repo.checkJobSettings (apply after D).
     */
    private suspend fun validatePrintSettings(call: MethodCall): Map<String, Any?> {
        val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
        val copies = call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES)
        val perSheet = call.argument<Int>(FlutterUiBridgeContract.ARG_PAGES_PER_SHEET)
        val collate = call.argument<Boolean>(FlutterUiBridgeContract.ARG_COLLATE)
        // pagesPerSheet is NOT required: nobody picking a value is the ordinary case, and 1 is this
        // vocabulary's "no n-up" (PrintPayload.toJobSettingsRequest applies the same rule). Run
        // 48209415241 reported a null pagesPerSheet as a missing argument, the host answered "not
        // checked", and the setup screen then refused to open the confirmation for a healthy printer.
        val missing = buildList {
            if (printerId.isNullOrBlank()) add(FlutterUiBridgeContract.ARG_PRINTER_ID)
            if (copies == null) add(FlutterUiBridgeContract.ARG_COPIES)
            if (collate == null) add(FlutterUiBridgeContract.ARG_COLLATE)
        }
        if (missing.isNotEmpty()) return com.mtolba.printerhubpro.flutter.PrintPresetsPayload.missingArguments(missing)
        val settings = com.mtolba.printerhubpro.printing.jobSettingsFromValidationCall(copies, perSheet, collate)
            ?: return com.mtolba.printerhubpro.flutter.PrintPresetsPayload.missingArguments(missing)
        val check = repo.checkJobSettings(printerId!!, settings)
        val P = com.mtolba.printerhubpro.flutter.PrintPresetsPayload
        return when (check) {
            is com.mtolba.printerhubpro.repo.JobSettingsCheck.PrinterUnknown ->
                P.validation(com.mtolba.printerhubpro.flutter.PrintPresetsPayload.CheckState.PRINTER_UNKNOWN, emptyList())
            is com.mtolba.printerhubpro.repo.JobSettingsCheck.NoLimitsReported ->
                P.validation(com.mtolba.printerhubpro.flutter.PrintPresetsPayload.CheckState.NO_LIMITS_REPORTED, emptyList())
            is com.mtolba.printerhubpro.repo.JobSettingsCheck.Checked ->
                P.validation(com.mtolba.printerhubpro.flutter.PrintPresetsPayload.CheckState.CHECKED, check.violations)
        }
    }

    /**
     * Spec 7.4: the six named presets for one printer, from NamedPresets (unchanged), each checked against
     * what this printer reports. A printer that reported nothing gives applicable = null. The custom preset
     * is exposed as storedPresets (batch 20): the repository's own stored presets, unconverted.
     */
    private suspend fun getPrintPresets(call: MethodCall): Map<String, Any?> {
        val printerId = call.argument<String>(FlutterUiBridgeContract.ARG_PRINTER_ID)
            ?: error("printerId is required")
        val printer = repo.printers.first().firstOrNull { it.id == printerId }
            ?: error("Printer not found")
        val limits = com.mtolba.printerhubpro.printing.JobSettingLimits.fromCapabilities(printer.capabilitiesJson)
        val support = com.mtolba.printerhubpro.flutter.PrintPresetsPayload.supportFrom(
            paperSizes = printer.supportedPaperSizes, qualities = printer.supportedQualities,
            colorModes = printer.supportedColorModes, duplexModes = printer.supportedDuplexModes,
            resolutions = printer.supportedResolutions, mediaTypes = printer.supportedMediaTypes,
            paperSources = printer.supportedPaperSources,
            copiesMin = limits.copiesMin, copiesMax = limits.copiesMax,
            // 6.19: only what this printer advertised. Empty when it said nothing.
            pagesPerSheet = com.mtolba.printerhubpro.printing.IppLayoutCapabilities
                .storedNumberUp(printer.capabilitiesJson)?.toSet() ?: emptySet(),
            // 6.20: the blob itself, so a rule that needs more than the token strings above reads it there.
            capabilitiesJson = printer.capabilitiesJson,
            // 6.27: the collation answer, so a collate request is refused on a printer that said it
            // cannot collate. Null when it never listed the attribute, and null refuses nothing.
            collationSupported = com.mtolba.printerhubpro.printing.IppLayoutCapabilities
                .storedCollationSupported(printer.capabilitiesJson)
        )
        val stamp = com.mtolba.printerhubpro.printing.PresetCapabilityStamp.of(
            com.mtolba.printerhubpro.printing.PrinterCapabilityStrings(
                paperSources = printer.supportedPaperSources, paperSizes = printer.supportedPaperSizes,
                colorModes = printer.supportedColorModes, duplexModes = printer.supportedDuplexModes
            )
        )
        // Custom (7.4): the user's stored presets, validated by the repository itself. Raw store values
        // are passed through; nothing is converted. Empty stamp = NOT_RECORDED.
        val stored = repo.printerPresets(printerId).map { p ->
            val applied = repo.applyPrinterPreset(printerId, p.name)
            com.mtolba.printerhubpro.flutter.PrintPresetsPayload.StoredPresetView(
                name = p.name, protocol = p.protocol, paperSource = p.paperSource, copies = p.copies,
                orientation = p.orientation, paperSize = p.paperSize, quality = p.quality,
                colorMode = p.colorMode, duplexMode = p.duplexMode, mediaType = p.mediaType,
                stampCheck = com.mtolba.printerhubpro.printing.PresetCapabilityStamp.check(p.capabilityStamp, stamp),
                ok = applied.ok, adjusted = applied.adjusted, adjustments = applied.adjustments,
                reasons = applied.reasons, error = applied.error
            )
        }
        return com.mtolba.printerhubpro.flutter.PrintPresetsPayload.presets(support, stamp, stored = stored)
    }

    private suspend fun submitPrintPlan(
        call: MethodCall,
        source: PrintSourceSession? = printSourceSession,
        pageRangeOverride: String? = null
    ): Map<String, Any?> {
        // 37.2: the tap is parsed by the handler object, which is the code a JVM test calls. The rules did
        // not move, they left this function.
        val submitRequest = com.mtolba.printerhubpro.flutter.PrintSubmitRequest.parse(call)
        val printerId = submitRequest.printerId
        val printer = repo.printers.first().firstOrNull { it.id == printerId }
            ?: error("Printer not found")
        ensureUsbReady(printer)
        val submitCapabilityState = resolveCapabilityState(
            printer = printer,
            protocol = printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol)),
            hasPdfPageSelection = source?.pageSelectionSupported == true
        )
        // A printer that answered and reported nothing prints with its own defaults; only explicit
        // negative evidence refuses. See CapabilityState.allowsSubmission.
        if (!submitCapabilityState.allowsSubmission) {
            error("CAPABILITIES_UNSUPPORTED: the printer reports it cannot print")
        }
        // Spec 8.48: a job sends each of its documents through this same path. The session is the
        // document being sent, which is the single-source session unless a job supplied its own.
        val session = source ?: error("No source selected")

        // A job prints whole documents: it must never inherit the single-source preview's range and
        // apply it to every document. Per-document ranges are a separate row.
        val requestedRange = pageRangeOverride
            ?: call.argument<String>(FlutterUiBridgeContract.ARG_PAGE_RANGE).orEmpty()
        // Spec 8.47: the requirement the pick named is checked again here, in the same words, so a
        // file cannot go out on a phone that cannot honour it.
        com.mtolba.printerhubpro.printing.SubmitRequirementGate.refusal(session.unmetRequirements)
            ?.let { error(it) }
        val (selectedPages, normalizedRange) = resolveSelectionForSubmit(session, requestedRange)
        session.selectedPages = selectedPages
        session.pageRange = normalizedRange
        session.validationError = null
        // No write-back here: on the single-source path the session passed in already is this one, and
        // a job document must not replace it.

        val selectedProtocol = safeProtocol(call.argument<String>("protocol"))
        // Spec 34.26: the margin the user asked for, as a tri-state. Absent keeps the job's value,
        // present-and-null clears it, a number sets it, and 0 is a real edge-to-edge request.
        // containsKey rather than a nullable read: the codec keeps a key whose value is null, and that
        // is precisely how a cleared margin is said.
        val submitArgs = call.arguments as? Map<*, *> ?: emptyMap<Any, Any>()
        val marginSpecified = submitArgs.containsKey(com.mtolba.printerhubpro.printing.PrintJobArgs.MARGIN_MILLIMETRES)
        val requestedMarginMm = if (!marginSpecified) null else
            (submitArgs[com.mtolba.printerhubpro.printing.PrintJobArgs.MARGIN_MILLIMETRES] as? Number)
                ?.toInt()?.coerceAtLeast(0)
        // The path is resolved the way the send resolves it, so the number that goes out is the number
        // the screen was told about. A path that cannot carry a margin sends nothing rather than zero.
        val marginPath = MarginPolicy.pathFor(printer.resolveRequestedProtocol(selectedProtocol))
        val marginAnswer = if (requestedMarginMm == null) null else MarginPolicy.describe(
            marginPath,
            com.mtolba.printerhubpro.printing.Margins.stored(printer.capabilitiesJson).values,
            com.mtolba.printerhubpro.printing.MarginValues.hundredthsOf(requestedMarginMm.toDouble())
        )
        val appliedMarginHundredths = marginAnswer?.takeIf { it.canCarry }?.appliedHundredths
        // Spec 6.19: n-up travels only when the printer advertised the value the user picked. A printer
        // that said nothing about number-up gets no attribute at all rather than a guess - the same rule
        // the picker follows, so the job cannot ask for something the screen never offered.
        // The value comes from this call when the caller sent one, and otherwise from the job's own
        // options - which is where setPrintJobOptions put it. Both paths carry it, so either one alone is
        // enough, and the answer says which one it came from rather than leaving the screen to guess.
        val perSheetFromCall = call.argument<Int>(com.mtolba.printerhubpro.printing.PrintJobArgs.PAGES_PER_SHEET)
        val perSheetFromJob = printJob.jobOptions().pagesPerSheet
        val perSheetSource = when {
            perSheetFromCall != null -> "CALL"
            perSheetFromJob > 1 -> "JOB_OPTIONS"
            else -> null
        }
        val requestedPerSheet = (perSheetFromCall ?: perSheetFromJob).takeIf { it > 1 }
        val appliedPerSheet = requestedPerSheet?.takeIf { wanted ->
            com.mtolba.printerhubpro.printing.IppLayoutCapabilities
                .storedNumberUp(printer.capabilitiesJson)?.contains(wanted) == true
        }
        val copies = (call.argument<Int>(FlutterUiBridgeContract.ARG_COPIES) ?: 1).coerceIn(1, 999)
        // 6.13-6.18: the picker sends the media-source keyword. Resolving it through the catalog is
        // the only way it becomes a payload field, and a value that names no source the app knows is
        // no choice rather than the nearest enum value.
        val chosenPaperSource = com.mtolba.printerhubpro.printing.PaperSourceCatalog.resolve(
            call.argument<String>("paperSource"),
            printer.capabilitiesJson,
            printer.supportedPaperSources
        )
        val payload = PrintPayload(
            protocol = selectedProtocol,
            paperSource = safePaperSource(call.argument<String>("paperSource")),
            paperSourceWire = chosenPaperSource?.wire.orEmpty(),
            copies = copies,
            orientation = safeOrientation(call.argument<String>("orientation")),
            // Blank when the sheet never asked: an absent argument is not a portrait choice, and
            // safeOrientation's PORTRAIT fallback is the setup default, not a decision.
            orientationWire = PageOrientation.entries
                .firstOrNull { it.name == call.argument<String>("orientation") }?.name.orEmpty(),
            paperSize = safePaperSize(call.argument<String>("paperSize")),
            quality = safeQuality(call.argument<String>("quality")),
            colorMode = safeColorMode(call.argument<String>("colorMode")),
            duplexMode = safeDuplexMode(call.argument<String>("duplexMode")),
            margins = "Normal",
            marginHundredthsOfMm = appliedMarginHundredths,
            // 34.26.b: the output order the sheet chose, kept only when it is one of the three keywords and one
            // the printer advertised. Blank is the printer's own default, which is what an untouched sheet sends.
            pageDeliveryWire = com.mtolba.printerhubpro.printing.PageDelivery.chosen(
                call.argument<String>("outputOrder"),
                com.mtolba.printerhubpro.printing.PageDelivery.reported(printer.capabilitiesJson),
            ),
            pagesPerSheet = appliedPerSheet,
            pageRange = normalizedRange,
            scalingMode = call.argument<String>("scalingMode").orEmpty(),
            mediaType = call.argument<String>("mediaType").orEmpty().ifBlank { "Auto" },
            // 34.11 / 813: the finishing the sheet asked for, through the same normaliser the rest of
            // the app uses. Absent is nobody asked; it is never "no finishing allowed".
            finishing = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder.finishingToken(
                call.argument<String>(FlutterUiBridgeContract.ARG_FINISHING)
            ),
            // Secure print: the UI registers a PIN under a requestTraceId and must send the SAME
            // id here, or the PIN never attaches to this job. Every other print keeps a fresh id.
            // 37.2: the id the handler parsed is the id the plan carries, so the journey logged at the
            // channel is the journey the repository and the transport write under.
            requestTraceId = submitRequest.requestTraceId,
            // Spec 9.1: the rotation the preview showed travels with the job, so the pages that
            // looked turned on screen are the pages that come out turned.
            rotationDegrees = session.rotationDegrees,
            borderless = call.argument<Boolean>("borderless") == true
        )

        // 6l0: a UI-supplied trace id is a lookup key (secure-print PINs are registered under it),
        // so an unusable one is refused, never rewritten or truncated: rewriting it would orphan
        // the PIN silently. Blank means "generate one", which the handler already did - and this is the
        // same value the plan carries, so the two can no longer disagree when the UI sent none.
        val suppliedTraceId = submitRequest.requestTraceId
        if (suppliedTraceId.isNotBlank() && !TraceIdRules.isValid(suppliedTraceId)) {
            return mapOf(
                "submitted" to false,
                "error" to "INVALID_REQUEST_TRACE_ID",
                "message" to "معرّف الطلب غير صالح: المسموح من 1 إلى 64 حرفًا من A-Z و a-z و 0-9 و _ و - فقط."
            )
        }

        // 7f9: the decision the user approved, as returned by recordPrintDecision. Sending it makes the
        // link exact instead of a recency guess. Optional: a UI that does not send it still prints, and the
        // engine falls back to the newest unsubmitted decision from the last ten minutes.
        val decisionId = call.argument<String>(FlutterUiBridgeContract.ARG_DECISION_ID)
            ?.takeIf { it.isNotBlank() }

        // 30.2 stage B: the human's answer to this plan, and what the decision he was shown said about it.
        // Both go on the plan; nothing here decides them, and an absent answer reads false so a path that
        // forgets is refused rather than sent.
        val planConfirmed = call.argument<Boolean>(FlutterUiBridgeContract.ARG_PLAN_CONFIRMED) == true
        val planNeedsConfirmation =
            call.argument<Boolean>(FlutterUiBridgeContract.ARG_PLAN_NEEDS_CONFIRMATION) == true

        // 38.21: the answer the screen recorded to the office text-route question. Null when Dart did not send
        // it, which is not false and is no longer a fallback: absent means the app has no answer to send, and
        // the engine refuses a text route that carries no answer (50.91). The screen always sends a real
        // boolean, so the asking path is unaffected.
        val officeTextApproved =
            call.argument<Boolean>(FlutterUiBridgeContract.ARG_OFFICE_TEXT_APPROVED)

        val review = documentPlanReview(printer, session, call.arguments as? Map<*, *> ?: emptyMap<Any, Any>())
        // 32.5: the refusal the review already decided is the refusal the send answers with, rather than a
        // second decision made here from the same list. It names every blocking finding and no warning, so
        // a low-toner note cannot read as the reason a job was stopped.
        // 32.5: the review hands back the refusal as a reason key plus a param map, so this reads the map
        // rather than a sentence and names every blocking finding the map carries, in its own order.
        val planRefusal = review["refusal"] as? Map<*, *>
        if (planRefusal != null) {
            val refusalReason = planRefusal["reason"] as? String ?: SubmitRefusalVocabulary.REASON
            val refusalParams = (planRefusal["params"] as? Map<*, *>)
                ?.entries?.mapNotNull { (k, v) -> (k as? String)?.let { it to (v as? String ?: "") } }
                ?.toMap()
                .orEmpty()
            val refusalCodes = SubmitRefusalVocabulary.codesIn(refusalParams)
            // The review carries no sentence of its own: 51.69 removed it, and DocumentPlanReviewTest
            // asserts the key is absent in every case, so reading it here would always fall through and
            // only tell the next reader that the gate still sends one. The refusal names every blocking
            // finding itself, so a person reads a reason and its codes rather than going out bare.
            val refusalText = if (refusalCodes.isEmpty()) refusalReason
                else "$refusalReason: ${refusalCodes.joinToString(" | ")}"
            return mapOf("submitted" to false, "error" to "PRINT_SETTINGS_INCOMPATIBLE", "review" to review,
                "message" to refusalText)
        }

        val needsFiltering = session.pageSelectionSupported &&
            selectedPages.isNotEmpty() &&
            !(selectedPages.size == session.totalPages && (1..session.totalPages).all { it in selectedPages })

        val prepared = if (needsFiltering) {
            PrintDocumentHelper.createFilteredPdfFile(
                context = applicationContext,
                sourceUri = session.sourceUri,
                selectedPages = selectedPages
            ) ?: error("Failed to materialize selected pages from PDF.")
        } else {
            PrintDocumentHelper.PreparedPrintFile(
                displayName = session.displayName,
                mimeType = session.mimeType,
                sizeBytes = session.sizeBytes,
                sourceUri = session.sourceUri,
                pageCount = session.totalPages.takeIf { it > 0 }
            )
        }

        val preparedDoc = CanonicalPreparedDocument.fromPreparedFile(
            prepared,
            fromPageFiltering = needsFiltering
        )
        val executionPath = PrintExecutionPath.DIRECT_BACKEND
        val plan = buildCanonicalPrintPlan(
            printer = printer,
            selectedProtocol = selectedProtocol,
            requestedPayload = payload,
            executionPath = executionPath,
            sourceUris = listOf(session.sourceUri),
            selectedPages = selectedPages,
            totalPages = session.totalPages,
            pageRangeText = normalizedRange,
            preparedDocuments = listOf(preparedDoc),
            requestId = payload.requestTraceId,
            neededConfirmation = planNeedsConfirmation,
            confirmed = planConfirmed
        )

        // Spec 32/34: what the job needs, written next to it. Nulls stay null; apply after D's `needs` parameter.
        @Suppress("UNCHECKED_CAST")
        val factSizes = (session.documentFacts["pageSizes"] as? List<*>)?.filterIsInstance<String>()
        val sizesWithUnknown = factSizes?.let {
            if (session.documentFacts["pageSizesIncludeUnknown"] == true) it + com.mtolba.printerhubpro.printing.UNKNOWN_PAGE_SIZE else it
        }
        val jobNeeds = com.mtolba.printerhubpro.printing.PrintJobNeedsBuilder.record(
            payload, session.totalPages, selectedPages.size, sizesWithUnknown
        )

        // Phase 62a: optional undo window. Default 0 = unchanged immediate dispatch.
        val holdSeconds = (call.argument<Int>("holdSeconds") ?: 0).coerceIn(0, 30)
        fun cleanupTemp() {
            prepared.tempFile?.let { temp ->
                if (needsFiltering && temp.exists()) {
                    runCatching { temp.delete() }
                }
            }
        }
        // 50.65: render the first selected page now, while the session is certainly still this one, and keep
        // it only once the send has gone through. A render or save failure never blocks the print, but it is
        // recorded under the job's id, so history says "failed" and not "none".
        // A source that is neither a PDF nor an image has no page to render, so renderSourcePreviewBitmap throws.
        // That is recorded as a failure ("couldn't load preview"), not as "none": the job did have a first page
        // we could not draw, and a row saying "no preview saved" would claim we never tried.
        val thumbnailRender = runCatching {
            bitmapToPng(renderSourcePreviewBitmap(session, selectedPages.minOrNull() ?: 1, 160))
        }
        fun persistThumbnail() {
            val png = thumbnailRender.getOrNull()
            if (png == null) {
                thumbnailStore.recordFailure(
                    plan.requestId,
                    "RENDER_FAILED: " + (thumbnailRender.exceptionOrNull()?.message ?: "no image")
                )
                return
            }
            val saved = thumbnailStore.save(plan.requestId, png)
            if (saved.isFailure) {
                thumbnailStore.recordFailure(
                    plan.requestId,
                    "SAVE_FAILED: " + (saved.exceptionOrNull()?.message ?: "unknown")
                )
            }
        }
        if (holdSeconds > 0) {
            val holdId = "HOLD_${plan.requestId}"
            // Set by the dispatch lambda when the send may have happened. The temp copy is then kept:
            // a resend submits the prepared files (submitCanonicalPrintPlan -> preparedFilesForSubmit),
            // so deleting the temp would leave the user nothing to resend.
            var sendMayHaveHappened = false
            UndoHoldRegistry.hold(
                context = applicationContext,
                holdId = holdId,
                label = session.displayName,
                printerName = printer.customName.ifBlank { printer.name },
                delayMs = holdSeconds * 1000L,
                onCancel = {
                    cleanupTemp()
                    // 50.13: the line first, so it exists even if the coroutine below never runs, and under
                    // the plan's own request trace id - the id the held submit was recorded under - so a
                    // reader following one journey sees the submit and the reason it stopped.
                    com.mtolba.printerhubpro.printing.UndoCancelJourney.record(plan.requestId, printer.id, holdId)
                    // 50.9: the cancel that wins writes the record. Nothing was submitted - the send is
                    // inside the dispatch lambda, which the timer reaches only if it wins first - so the
                    // row says CANCELED and never FAILED. A second, idempotent tap never gets here, so one
                    // tap writes one row, and the undo registry's own prune never touches this table.
                    val cancelledLabel = printer.customName.ifBlank { printer.name }
                    val cancelledHost = printer.endpointHost.ifBlank { printer.ip }
                    val cancelledProtocol = payload.protocol.name
                    val cancelledDocument = session.displayName
                    activityScope.launch {
                        runCatching {
                            repo.recordCancelledHold(
                                printerName = cancelledLabel,
                                printerIp = cancelledHost,
                                documentName = cancelledDocument,
                                protocolUsed = cancelledProtocol,
                                printerId = printer.id,
                                traceId = plan.requestId
                            )
                        }
                    }
                },
                dispatch = {
                    try {
                        repo.submitCanonicalPrintPlan(
                            printer, plan, decisionId = decisionId, needs = jobNeeds,
                            officeTextApproved = officeTextApproved,
                            onSubmissionKey = { key -> UndoHoldRegistry.recordSubmissionKey(holdId, key) }
                        ).getOrThrow()
                        persistThumbnail()
                        // The file that was really submitted, so history records its kind (not the last suggestion's).
                        com.mtolba.printerhubpro.brain.ui.BrainUiAdapter.notifyPrintSucceeded(
                            printer.id,
                            payload,
                            session.displayName,
                            session.mimeType,
                            session.totalPages
                        )
                        com.mtolba.printerhubpro.core.UndoDispatchResult.success()
                    } catch (uncertain: com.mtolba.printerhubpro.printing.PrintOutcomeUncertainException) {
                        sendMayHaveHappened = true
                        // 62e: the body reached the printer and the answer was lost. Its own code, so
                        // the UI shows "uncertain" instead of a plain dispatch failure, and nothing is
                        // retried by itself.
                        com.mtolba.printerhubpro.core.UndoDispatchResult.failed(
                            FlutterUiBridgeContract.ErrorCodes.OUTCOME_UNCERTAIN
                        )
                    } catch (interrupted: com.mtolba.printerhubpro.printing.InterruptedSendException) {
                        sendMayHaveHappened = true
                        // An earlier attempt of this exact print may already have printed. Carried back
                        // as the result, so getUndoHoldState hands the UI the same choice it gets on the
                        // non-held path instead of a bare failure.
                        com.mtolba.printerhubpro.core.UndoDispatchResult.failed(
                            FlutterUiBridgeContract.ErrorCodes.INTERRUPTED_SEND_DECISION_REQUIRED,
                            interrupted.key
                        )
                    } catch (error: Throwable) {
                        // A typed refusal keeps its code (nothing was sent); anything else stays DISPATCH_FAILED.
                        val typed = com.mtolba.printerhubpro.flutter.BridgeErrors.codeOf(error)
                        com.mtolba.printerhubpro.core.UndoDispatchResult.failed(
                            if (typed == com.mtolba.printerhubpro.flutter.BridgeErrors.GENERIC) "DISPATCH_FAILED" else typed,
                            // 38.21: the sentence belongs in the field a screen may render. failureKey is an
                            // opaque key that resolveInterruptedSend owns, so it stays empty on this path.
                            // A refused plan carries its own reasons - the recheck names the setting that
                            // changed - and the card shows them: "the job was not accepted" with nothing to
                            // act on is what the screen said at the refusal in gate run 48218091749.
                            message = (error as? com.mtolba.printerhubpro.printing.PrintDecisionChangedException)
                                ?.userMessage
                                ?: error.message.orEmpty().take(300),
                            // 51.71: the same reasons in English, so an English screen keeps the specific
                            // reason instead of falling back to a generic sentence for the code.
                            messageEn = (error as? com.mtolba.printerhubpro.printing.PrintDecisionChangedException)
                                ?.userMessageEn
                                .orEmpty()
                        )
                    } finally {
                        if (!sendMayHaveHappened) cleanupTemp()
                    }
                },
                onFailed = { failedHoldId, failureCode ->
                    runOnUiThread {
                        eventSink?.success(
                            mapOf(
                                "type" to FlutterUiBridgeContract.EVENT_TYPE_UNDO_HOLD_FAILED,
                                "holdId" to failedHoldId,
                                "failureCode" to failureCode
                            )
                        )
                    }
                }
            )
            return mapOf(
                "submitted" to false,
                "held" to true,
                "holdId" to holdId,
                "holdSeconds" to holdSeconds,
                "requestId" to plan.requestId,
                "normalizedPageRange" to normalizedRange,
                "selectedPages" to selectedPages.toList().sorted()
            )
        }

        // Same rule as the held path: the temp copy survives whenever the send may have happened.
        var sendMayHaveHappened = false
        try {
            repo.submitCanonicalPrintPlan(
                printer, plan, decisionId = decisionId, needs = jobNeeds,
                officeTextApproved = officeTextApproved
            ).getOrThrow()
            persistThumbnail()
            // The file that was really submitted, so history records its kind (not the last suggestion's).
            com.mtolba.printerhubpro.brain.ui.BrainUiAdapter.notifyPrintSucceeded(
                printer.id,
                payload,
                session.displayName,
                session.mimeType,
                session.totalPages
            )
        } catch (uncertain: com.mtolba.printerhubpro.printing.PrintOutcomeUncertainException) {
            // 62e: the body reached the printer and the final answer was lost. Returned as its own
            // result so the UI can say the outcome is unknown; nothing is retried automatically.
            sendMayHaveHappened = true
            lastPreviewFailure = uncertain.message
            return PrintSubmitResults.outcomeUncertain(uncertain.message)
        } catch (interrupted: com.mtolba.printerhubpro.printing.InterruptedSendException) {
            // An earlier attempt of this exact print may already have printed. Returned, not thrown:
            // the UI shows the choice dialog from this result and does not poll getInterruptedSends.
            sendMayHaveHappened = true
            lastPreviewFailure = interrupted.message
            return PrintSubmitResults.interruptedSendDecisionRequired(interrupted.key, interrupted.message)
        } catch (error: Throwable) {
            lastPreviewFailure = error.message
            throw error
        } finally {
            if (!sendMayHaveHappened) cleanupTemp()
        }

        val latestJobs = repo.jobs.first()
        // This submission's own row, or nothing. The newest row in the table is not evidence about this job:
        // handing it over would let the live monitor watch a different job, and a wrong job that looks
        // finished is worse than no job at all. The screen already falls back to the request id, which is
        // this submission's own identifier.
        val submittedJob = latestJobs.firstOrNull { it.traceId == plan.requestId }

        // B4's per-request transport record: whether the document went out encrypted and, when it was
        // sent unencrypted by the user's own choice, the note. Null keys stay null; the UI shows nothing for them.
        val transport = repo.transportFor(plan.requestId)
        return mapOf(
            "submitted" to true,
            "requestId" to plan.requestId,
            "transportEncrypted" to transport["transportEncrypted"],
            "transportNote" to transport["transportNote"],
            "normalizedPageRange" to normalizedRange,
            "selectedPages" to selectedPages.toList().sorted(),
            "effectiveProtocol" to plan.selectedProtocol.name,
            "executionPath" to executionPath.name,
            // Spec 34.26: what was asked for, what will print, and where the limit came from, so the
            // screen states what happened instead of echoing the number the user typed.
            "marginRequestedMm" to marginAnswer?.requestedMm,
            "marginAppliedMm" to marginAnswer?.takeIf { it.canCarry }?.appliedMm,
            // 34.26: the exact numbers too, in the printer's own unit, so a caller can state 8.47 mm
            // rather than the whole-millimetre view of it.
            "marginAppliedHundredthsOfMm" to appliedMarginHundredths,
            "marginClamped" to (marginAnswer?.clamped ?: false),
            "marginLimitSource" to marginAnswer?.limitSource?.name,
            "marginNoteAr" to (marginAnswer?.noteAr ?: ""),
            "marginNoteEn" to (marginAnswer?.noteEn ?: ""),
            // 6.19: what the job asked for and what it will actually send. A value the printer did not
            // advertise is not sent, and the answer says so instead of leaving the screen to assume.
            "pagesPerSheetRequested" to requestedPerSheet,
            "pagesPerSheetApplied" to appliedPerSheet,
            "pagesPerSheetSource" to perSheetSource,
            "limitations" to plan.limitations,
            "warnings" to plan.warnings,
            "optionHonoring" to mapOf(
                "copies" to plan.honoring.copies,
                "paperSize" to plan.honoring.paperSize,
                "tray" to plan.honoring.tray,
                "duplex" to plan.honoring.duplex,
                "color" to plan.honoring.color,
                "quality" to plan.honoring.quality,
                "scaling" to plan.honoring.scaling,
                "pageRange" to plan.honoring.pageRange
            ),
            // U-3 (spec §10): the canonical plan the printer will actually honor —
            // the same CanonicalPrintPlan fields already computed above, now carried
            // to the confirm screen instead of being dropped.
            "plan" to mapOf(
                "effective" to effectivePayloadMap(plan.effectivePayload),
                "honoring" to honoringEntries(plan),
                "limitations" to plan.limitations,
                "warnings" to plan.warnings
            ),
            "job" to submittedJob?.let(FlutterUiBridgeMapper::jobFullSummary)
        )
    }

    /** U-3: the effective (enforced) payload values as a renderable map — mirrors the buildPrintSetupState "defaults" mapping. */
    private fun effectivePayloadMap(payload: PrintPayload): Map<String, Any?> {
        return mapOf(
            "protocol" to payload.protocol.name,
            "copies" to payload.copies,
            "orientation" to payload.orientation.name,
            "paperSize" to payload.paperSize.name,
            "paperSource" to payload.paperSource.name,
            "quality" to payload.quality.name,
            "colorMode" to payload.colorMode.name,
            "duplexMode" to payload.duplexMode.name,
            "scalingMode" to payload.scalingMode,
            "mediaType" to payload.mediaType,
            "pageRange" to payload.pageRange,
            "margins" to payload.margins
        )
    }

    /**
     * U-3: per-option honoring rows {option, state, source, reason} built ONLY from
     * the already-computed CanonicalPrintPlan fields — state from plan.honoring,
     * source (capability evidence) from plan.support via the same optionAvailability
     * mapper used by getPrintSetupState, reason from the plan's own limitation line
     * for that option (empty when none). No logic is recomputed here.
     */
    private fun honoringEntries(plan: com.mtolba.printerhubpro.printing.CanonicalPrintPlan): List<Map<String, Any?>> {
        val limitationForOption = mapOf(
            "copies" to "النسخ",
            "tray" to "الدرج",
            "paperSize" to "مقاس الورق",
            "quality" to "الجودة",
            "color" to "الألوان",
            "duplex" to "الوجهين",
            "pageRange" to "نطاق الصفحات"
        )
        val rows = listOf(
            "copies" to plan.honoring.copies,
            "paperSize" to plan.honoring.paperSize,
            "tray" to plan.honoring.tray,
            "duplex" to plan.honoring.duplex,
            "color" to plan.honoring.color,
            "quality" to plan.honoring.quality,
            "scaling" to plan.honoring.scaling,
            "pageRange" to plan.honoring.pageRange
        )
        val availability = mapOf(
            "copies" to plan.support.copies,
            "paperSize" to plan.support.paperSize,
            "tray" to plan.support.tray,
            "duplex" to plan.support.duplex,
            "color" to plan.support.color,
            "quality" to plan.support.quality,
            "scaling" to plan.support.scaling,
            "pageRange" to plan.support.pageRange
        )
        return rows.map { (option, honored) ->
            val keyword = limitationForOption[option]
            val reason = if (honored || keyword == null) {
                ""
            } else {
                plan.limitations.firstOrNull { it.contains(keyword) }.orEmpty()
            }
            mapOf(
                "option" to option,
                "state" to if (honored) "honored" else "not_guaranteed",
                "source" to optionAvailability(availability.getValue(option)),
                "reason" to reason
            )
        }
    }

    private fun resolveSelectionForSubmit(
        session: PrintSourceSession,
        requestedRangeRaw: String
    ): Pair<Set<Int>, String> {
        if (!session.pageSelectionSupported) {
            return emptySet<Int>() to "All"
        }
        val candidate = requestedRangeRaw.trim().ifBlank { session.pageRange.ifBlank { "All" } }
        val parsed = PrintDocumentHelper.parsePageRange(candidate, session.totalPages)
        PageRangeRefusal.throwIfRefused(parsed)
        val normalized = PrintDocumentHelper.compressPagesToRange(parsed.pages, session.totalPages)
            .ifBlank { "All" }
        return parsed.pages to normalized
    }

    private fun renderSourcePreviewBitmap(
        session: PrintSourceSession,
        page: Int,
        maxWidthPx: Int
    ): Bitmap {
        if (session.pageSelectionSupported) {
            return PrintDocumentHelper.renderPdfThumbnail(
                context = applicationContext,
                uri = session.sourceUri,
                pageNumber = page,
                maxWidthPx = maxWidthPx
            ) ?: error("Failed to render preview page $page")
        }
        if (session.isImage) {
            if (page != 1) {
                error("Image sources expose a single preview page.")
            }
            val decoded = contentResolver.openInputStream(session.sourceUri)?.use { input ->
                BitmapFactory.decodeStream(input)
            } ?: error("Failed to decode image source for preview.")
            if (decoded.width <= 0 || decoded.height <= 0) {
                decoded.recycle()
                error("Decoded image has invalid dimensions.")
            }
            val targetWidth = maxWidthPx.coerceIn(320, 2048)
            if (decoded.width <= targetWidth) {
                return decoded
            }
            val scaledHeight = max((decoded.height * (targetWidth.toDouble() / decoded.width.toDouble())).toInt(), 1)
            val scaled = Bitmap.createScaledBitmap(decoded, targetWidth, scaledHeight, true)
            if (scaled !== decoded) {
                decoded.recycle()
            }
            return scaled
        }
        session.textLayout?.let { layout ->
            return com.mtolba.printerhubpro.printing.TextPagePreview.render(layout, page, maxWidthPx)
        }
        error("Preview image is unavailable for this source type.")
    }

    private suspend fun diagnosticsSnapshot(printer: com.mtolba.printerhubpro.model.PrinterDevice): Map<String, Any?> {
        val onlineState = printer.onlineTruth.ifBlank { printer.status }
        val latestJob = repo.jobs.first()
            .filter { it.printerId == printer.id }
            .maxByOrNull { it.createdAt }
        val userMessage = when {
            onlineState.contains("OFFLINE", true) ->
                "Printer appears offline. Check power, network cable/Wi-Fi, and endpoint availability."
            onlineState.contains("BUSY", true) ->
                "Printer is currently busy. Wait until the active task completes, then retry."
            printer.lastStatusDetails.isNotBlank() ->
                printer.lastStatusDetails
            else ->
                "No critical runtime issue reported. If print fails, run discovery refresh and verify protocol support."
        }
        val userMessageKey = when {
            onlineState.contains("OFFLINE", true) -> "diagnostics.offline"
            onlineState.contains("BUSY", true) -> "diagnostics.busy"
            // The device's own status text is not a sentence this build words.
            printer.lastStatusDetails.isNotBlank() -> ""
            else -> "diagnostics.noIssue"
        }
        // The steps and their keys come from one function so the two lists cannot fall out of step: the
        // sentence is the English this has always sent, the key names the condition and Dart words it in
        // the language on screen. An Arabic device used to get four English instructions from here.
        val suggested = com.mtolba.printerhubpro.core.DiagnosticsSuggestedSteps.forPrinter(
            endpointPort = printer.endpointPort,
            capabilityTruth = printer.capabilityTruth,
            tonerStatus = printer.tonerStatus,
            paperStatus = printer.paperStatus
        )
        val suggestedSteps = suggested.map { it.sentence }
        val suggestedStepKeys = suggested.map { it.key }

        val session = printSourceSession
        val hasPersistedReadPermission = session?.let { current ->
            contentResolver.persistedUriPermissions.any { permission ->
                permission.uri == current.sourceUri && permission.isReadPermission
            }
        }

        val domains = mutableListOf<Map<String, Any?>>()
        domains += mapOf(
            "domain" to "preview",
            "status" to when {
                lastPreviewFailure?.isNotBlank() == true -> "error"
                session == null -> "warning"
                session.pageSelectionSupported || session.isImage || session.textLayout != null -> "ok"
                else -> "warning"
            },
            "summary" to when {
                lastPreviewFailure?.isNotBlank() == true -> "Preview parsing/rendering failed."
                session == null -> "No print source selected."
                session.pageSelectionSupported -> "Real PDF preview and page selection are active."
                session.isImage -> "Real image preview is active."
                session.textLayout != null -> "Text-page preview is active (the document's text only, estimated on A4)."
                else -> "No render preview for this file type."
            },
            "technical" to (session?.technicalMessage ?: "No preview session")
        )
        domains += mapOf(
            "domain" to "network",
            "status" to when {
                onlineState.contains("OFFLINE", true) || printer.endpointPort <= 0 -> "error"
                onlineState.contains("BUSY", true) -> "warning"
                else -> "ok"
            },
            "summary" to when {
                printer.endpointPort <= 0 -> "No endpoint port is resolved for this device."
                onlineState.contains("OFFLINE", true) -> "Printer is offline or unreachable."
                onlineState.contains("BUSY", true) -> "Printer is reachable but currently busy."
                else -> "Network endpoint is reachable."
            },
            "technical" to "${printer.endpointHost}:${printer.endpointPort}${printer.endpointPath}"
        )
        domains += mapOf(
            "domain" to "permissions",
            "status" to when {
                session == null -> "unknown"
                hasPersistedReadPermission == true -> "ok"
                hasPersistedReadPermission == false -> "warning"
                else -> "unknown"
            },
            "summary" to when {
                session == null -> "No source URI to evaluate permissions."
                hasPersistedReadPermission == true -> "Read permission for the selected source is persisted."
                else -> "Persisted URI permission was not confirmed; source may become unreadable after process restart."
            },
            "technical" to (session?.sourceUri?.toString() ?: "")
        )
        domains += mapOf(
            "domain" to "protocol",
            "status" to when {
                printer.endpointClassification.contains("NotPrinter", true) -> "error"
                printer.capabilityTruth.equals("UNKNOWN", true) -> "warning"
                else -> "ok"
            },
            "summary" to when {
                printer.endpointClassification.contains("NotPrinter", true) ->
                    "Endpoint classification says this host is not a confirmed printer."
                printer.capabilityTruth.equals("UNKNOWN", true) ->
                    "Capabilities are not fully confirmed yet."
                else -> "Protocol evidence and capability truth are available."
            },
            "technical" to "${printer.endpointClassification} | ${printer.endpointReason}"
        )
        domains += mapOf(
            "domain" to "printer",
            "status" to when {
                printer.paperStatus.contains("empty", true) || printer.tonerStatus.contains("empty", true) -> "error"
                printer.paperStatus.contains("low", true) || printer.tonerStatus.contains("low", true) -> "warning"
                else -> "ok"
            },
            "summary" to "Paper=${printer.paperStatus.ifBlank { "unknown" }} | Toner=${printer.tonerStatus.ifBlank { "unknown" }}",
            "technical" to printer.lastStatusDetails
        )
        domains += mapOf(
            "domain" to "submission",
            "status" to when {
                latestJob == null -> "unknown"
                latestJob.lifecycleState.equals(JobStatus.FAILED.name, true) -> "error"
                latestJob.lifecycleState.equals(JobStatus.CANCELED.name, true) -> "warning"
                latestJob.lifecycleState.equals(JobStatus.COMPLETED.name, true) ||
                    latestJob.status.equals(JobStatus.SUCCESS.name, true) -> "ok"
                else -> "info"
            },
            "summary" to when {
                latestJob == null -> "No historical submission for this printer yet."
                else -> "Latest job state: ${latestJob.lifecycleState.ifBlank { latestJob.status }}"
            },
            "technical" to (latestJob?.message ?: "")
        )
        domains += mapOf(
            "domain" to "tracking",
            "status" to if (printer.jobTrackingJson.isBlank() || printer.jobTrackingJson == "{}") "unknown" else "ok",
            "summary" to if (printer.jobTrackingJson.isBlank() || printer.jobTrackingJson == "{}") {
                "No live tracking payload is currently stored."
            } else {
                "Live tracking payload is present."
            },
            "technical" to printer.jobTrackingJson
        )

        // Rows 12.2-12.5: separate tests, run on the IO dispatcher, each with its own status and source.
        val separateTests = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.mtolba.printerhubpro.intake.PrinterTestRunner().run(
                com.mtolba.printerhubpro.intake.PrinterTestInput(
                    host = printer.endpointHost.ifBlank { printer.ip },
                    identityKnown = printer.endpointClassification.isNotBlank() &&
                        !printer.endpointClassification.contains("unknown", true),
                    capabilityTruth = printer.capabilityTruth,
                    suppliesReported = printer.tonerStatus.isNotBlank() && !printer.tonerStatus.equals("unknown", true),
                    traysReported = printer.paperStatus.isNotBlank() && !printer.paperStatus.equals("unknown", true),
                    storedAtMs = 0L, // no stored-at time is recorded, so the screen says so instead of showing now
                ),
            ).map { it.toMap() }
        }

        // 51.45: why the identity check failed, in the words the person reads. The probe record already
        // stores the identity code and IdentityReadFromDiagnostics reads it out of this same row, so this
        // is the one call that was missing - not new data. Both sentences come from Kotlin because the
        // seven are already written in both languages there; a key per sentence would put them in Dart a
        // second time. Both are empty for every other outcome, and the row that reads them renders
        // nothing when they are, because an empty row with a title is worse than no row.
        val identitySentences = com.mtolba.printerhubpro.core.identity.IdentityReadFromDiagnostics
            .sentencePair(printer.diagnosticsJson, printer.endpointPort.takeIf { it > 0 } ?: 9100)

        return mapOf(
            "printerId" to printer.id,
            "userMessage" to userMessage,
            "userMessageKey" to userMessageKey,
            // Named fields, because the reader answers Arabic first and a swap here would put an
            // English sentence on an Arabic screen with nothing looking wrong in a log.
            "identitySentence" to identitySentences.english,
            "identitySentenceAr" to identitySentences.arabic,
            "tests" to separateTests,
            "likelyCause" to printer.healthSummary.ifBlank { "Unknown" },
            "suggestedSteps" to suggestedSteps,
            // Parallel to suggestedSteps, same length by construction: one key per step, naming the
            // condition rather than the sentence.
            "suggestedStepKeys" to suggestedStepKeys,
            "domains" to domains,
            "previewContext" to mapOf(
                "selectedSource" to (printSourceSession?.displayName ?: ""),
                "lastPreviewFailure" to (lastPreviewFailure ?: "")
            ),
            "technical" to mapOf(
                "onlineTruth" to printer.onlineTruth,
                "reachabilityTruth" to printer.reachabilityTruth,
                "capabilityTruth" to printer.capabilityTruth,
                "endpointHost" to printer.endpointHost,
                "endpointPort" to printer.endpointPort,
                "endpointPath" to printer.endpointPath,
                "endpointClassification" to printer.endpointClassification,
                "endpointReason" to printer.endpointReason,
                "compatibilityNotes" to printer.compatibilityNotes,
                "evidence" to printer.compatibilityNotes
                    .split('|')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .take(20),
                "diagnosticsJson" to printer.diagnosticsJson,
                "jobTrackingJson" to printer.jobTrackingJson,
                "latestJob" to latestJob?.let(FlutterUiBridgeMapper::jobFullSummary)
            )
        )
    }

    private fun bitmapToPng(bitmap: Bitmap): ByteArray {
        ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            bitmap.recycle()
            return output.toByteArray()
        }
    }

    private fun aiFactMap(fact: com.mtolba.printerhubpro.ai.AiFact): Map<String, Any?> = mapOf(
        "key" to fact.key,
        "value" to fact.value,
        "classification" to fact.classification.name,
        "source" to fact.source
    )

    /** One shape for both print-decision methods, so the UI parses the same object everywhere. */
    private fun printDecisionMap(decision: PrintDecision): Map<String, Any?> = mapOf(
        "ok" to true,
        "chosenPrinterId" to decision.chosenPrinterId,
        "chosenPrinterName" to decision.chosenPrinterName,
        "trayId" to decision.tray.trayId,
        "trayName" to decision.tray.trayName,
        "duplex" to decision.duplex,
        "color" to decision.color,
        "needsUserConfirmation" to decision.needsUserConfirmation,
        "autoPickAllowed" to decision.autoPickAllowed,
        "confidence" to decision.confidence.name,
        // 34.26: the margin. null means the user asked for none, which is not zero; marginLimitSource
        // names where the LIMIT came from and never who chose the value.
        "requestedMarginMm" to decision.requestedMarginMm,
        "appliedMarginMm" to decision.appliedMarginMm,
        "marginLimitSource" to decision.marginLimitSource,
        "marginClamped" to decision.marginClamped,
        "marginNote" to decision.marginNote,
        "marginNoteEn" to decision.marginNoteEn,
        "explanation" to decision.explanation,
        // 50.97: both sentences travel. The code stays the machine key; the panel picks the
        // sentence for the current locale and falls back to the Arabic when there is no English.
        "warnings" to decision.warnings.map {
            mapOf("code" to it.code, "text" to it.textAr, "textEn" to it.textEn, "source" to it.source)
        },
        "eligible" to decision.eligible.map {
            mapOf(
                "printerId" to it.printerId,
                "name" to it.displayName,
                "score" to it.score,
                // Same shape as the rejected printers: code, params and both sentences, so one
                // parser on the Dart side reads both lists.
                "reasons" to it.reasons.map { reason -> reason.toWire() },
                // 36.6: how the score was made; empty list when the engine reports no weights. Needs E14's PrinterEvaluation.weights.
                "weights" to it.weights.map { w ->
                    mapOf("dimension" to w.dimension, "weight" to w.weight, "points" to w.points)
                }
            )
        },
        "rejected" to decision.rejected.map {
            mapOf(
                "printerId" to it.printerId,
                "name" to it.displayName,
                // 50.96: the code and the values its sentence needs travel with the sentence, so the
                // screen can word the refusal in the language it is showing. The text stays for a
                // screen that does not know the code, and for the surfaces that only show text.
                // 50.97: both sentences travel with it, so the screen does not have to translate.
                "reasons" to it.blockers.map { blocker -> blocker.toWire() }
            )
        },
        "snapshotFacts" to decision.snapshotFacts
    )


    private fun cloudConsentBridge() = com.mtolba.printerhubpro.brain.consent.CloudConsentBridge(
        store = repo.cloudConsent,
        saveConsent = { id -> repo.grantCloudConsent(id) },
        clearKeyAndConsent = { id -> repo.clearAiApiKey(id).isSuccess }
    )

    private fun respondAsync(
        result: MethodChannel.Result,
        block: suspend () -> Any?
    ) {
        activityScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { block() }
            }.onSuccess(result::success)
                .onFailure { error ->
                    // The code keeps the refusal's identity; the message always travels with it.
                    result.error(
                        com.mtolba.printerhubpro.flutter.BridgeErrors.codeOf(error),
                        error.message ?: "Unknown Flutter bridge error",
                        // A refusal's structured facts, when it has any: the USB printer, an Office wording
                        // key, a job settings params map. One function owns the shape, so no case can swallow
                        // another and no second lane has to edit this line to add one.
                        com.mtolba.printerhubpro.flutter.BridgeErrors.detailsFor(error)
                    )
                }
        }
    }

    /**
     * V2 exportData: writes the requested export under getExternalFilesDir("exports")
     * (falls back to cacheDir/exports), then fires the ACTION_SEND share sheet through
     * the manifest FileProvider. Share failure never fails the export itself — the
     * absolute path is still returned.
     */
    private suspend fun exportData(kind: String): Map<String, Any?> {
        val settings = repo.settings.first()
        val printers = repo.printers.first()
        val jobs = repo.jobs.first()
        val (content, fileName, mime) = when (kind) {
            "printersJson" -> Triple(
                repo.exportPrintersJson(printers),
                exportFileName("printers", "json"),
                "application/json"
            )
            "jobsCsv" -> Triple(repo.exportJobsCsv(jobs), exportFileName("jobs", "csv"), "text/csv")
            "jobsJson" -> Triple(
                repo.exportJobsJson(jobs),
                exportFileName("jobs", "json"),
                "application/json"
            )
            "jobsHtml" -> Triple(
                repo.exportJobsHtmlReport(jobs),
                exportFileName("jobs_report", "html"),
                "text/html"
            )
            "settingsJson" -> Triple(
                repo.exportSettingsJson(settings),
                exportFileName("settings", "json"),
                "application/json"
            )
            "profilesJson" -> Triple(
                repo.exportProfilesJson(printers),
                exportFileName("profiles", "json"),
                "application/json"
            )
            "backup" -> Triple(
                repo.exportBackup(printers, jobs, settings),
                exportFileName("backup", "json"),
                "application/json"
            )
            else -> error("UNKNOWN_EXPORT_KIND")
        }
        val dir = getExternalFilesDir("exports")
            ?: File(cacheDir, "exports").apply { mkdirs() }
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, fileName)
        withContext(Dispatchers.IO) { file.writeText(content) }
        // The export the user can reach is the one that left the app. The file is written either way, but a
        // chooser that never opened means nothing was handed over, and saying "ok" here made the screen show
        // "exported" over an app-private path nobody can open.
        val shared = withContext(Dispatchers.Main) { shareExportedFile(file, mime) }
        if (!shared) {
            return mapOf(
                "ok" to false,
                "error" to "EXPORT_SHARE_UNAVAILABLE",
                "message" to "The file was written but no app could take it: ${file.name}",
                "path" to file.absolutePath
            )
        }
        return mapOf("ok" to true, "path" to file.absolutePath)
    }

    private fun exportFileName(base: String, ext: String): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            .format(System.currentTimeMillis())
        return "tolba_${base}_$stamp.$ext"
    }

    /**
     * Hands [file] to the system share sheet. Returns false when no chooser could be opened, so the caller
     * reports that instead of an export the user never received. The failure is also logged, because a
     * FileProvider or manifest problem behind it is not something the screen can name.
     */
    private fun shareExportedFile(file: File, mime: String): Boolean = runCatching {
        val authority = "${applicationContext.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(applicationContext, authority, file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share TolbaPrint export"))
    }.onFailure { error ->
        Log.w("TolbaPrintExport", "share chooser unavailable for ${file.name}", error)
    }.isSuccess

    /**
     * V2 importData: SAF ACTION_OPEN_DOCUMENT through the legacy
     * startActivityForResult (FlutterActivity is not a ComponentActivity, so
     * rememberLauncherForActivityResult is unavailable). The result is delivered to a
     * pending continuation keyed by requestCode.
     */
    private suspend fun importData(kind: String): Map<String, Any?> {
        val requestCode = when (kind) {
            "printersJson" -> REQUEST_IMPORT_PRINTERS_JSON
            "backup" -> REQUEST_IMPORT_BACKUP
            "settingsJson" -> REQUEST_IMPORT_SETTINGS_JSON
            else -> error("UNKNOWN_IMPORT_KIND")
        }
        if (pendingImportContinuations.containsKey(requestCode)) {
            error("IMPORT_ALREADY_IN_PROGRESS")
        }
        // The SAF picker must be launched on the UI thread; onActivityResult resumes
        // the continuation with the picked Uri (or null when cancelled).
        val uri = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Uri?> { continuation ->
                pendingImportContinuations[requestCode] = continuation
                continuation.invokeOnCancellation { pendingImportContinuations.remove(requestCode) }
                try {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivityForResult(
                        Intent.createChooser(intent, "Select TolbaPrint import file"),
                        requestCode
                    )
                } catch (error: ActivityNotFoundException) {
                    pendingImportContinuations.remove(requestCode)
                    continuation.resumeWith(
                        Result.failure(
                            IllegalStateException("IMPORT_PICKER_UNAVAILABLE: no document picker on this device")
                        )
                    )
                } catch (error: Throwable) {
                    pendingImportContinuations.remove(requestCode)
                    continuation.resumeWith(Result.failure(error))
                }
            }
        }
        // Backing out of the picker is a decision, not a failure: the user chose nothing.
        // It returns a cancelled result the screen ignores, so no error copy is produced
        // for something the user did on purpose.
        if (uri == null) return mapOf("ok" to false, "cancelled" to true)
        // The bound covers the file READ only, never the apply. The read completes before
        // anything is written, so a timeout here cannot land mid-import. The apply stays
        // unbounded on purpose: restoreSettingsJson validates fully and then writes once,
        // while importPrintersJson and restoreBackup write row by row, so a bound there
        // could stop halfway with rows already stored.
        val text = withTimeoutOrNull(IMPORT_READ_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        stream.bufferedReader().readText()
                    }
                }.getOrNull()
            }
        }
        if (text == null) error("IMPORT_READ_TIMEOUT")
        if (text.isBlank()) error("IMPORT_READ_FAILED")
        return when (kind) {
            "printersJson" -> {
                val count = runCatching { repo.importPrintersJson(text) }
                    .getOrElse {
                        Log.w("TolbaPrintImport", "IMPORT_PARSE_FAILED kind=" + kind, it)
                        error("IMPORT_PARSE_FAILED: ${it.message ?: "invalid file"}")
                    }
                mapOf("ok" to true, "importedPrinters" to count)
            }
            "settingsJson" -> {
                runCatching { repo.restoreSettingsJson(text) }
                    .getOrElse {
                        Log.w("TolbaPrintImport", "IMPORT_PARSE_FAILED kind=" + kind, it)
                        error("IMPORT_PARSE_FAILED: ${it.message ?: "invalid file"}")
                    }
                mapOf("ok" to true, "importedSettings" to true)
            }
            else -> {
                val counts = runCatching { repo.restoreBackup(text) }
                    .getOrElse {
                        Log.w("TolbaPrintImport", "IMPORT_PARSE_FAILED kind=" + kind, it)
                        error("IMPORT_PARSE_FAILED: ${it.message ?: "invalid file"}")
                    }
                mapOf(
                    "ok" to true,
                    "importedPrinters" to counts.first,
                    "importedJobs" to counts.second
                )
            }
        }
    }

    private fun buildBootstrap(
        printers: List<com.mtolba.printerhubpro.model.PrinterDevice>,
        jobs: List<PrintJob>,
        settings: AppSettings
    ): Map<String, Any?> {
        return mapOf(
            "printers" to printers.map { printer ->
                // Printer Visual Intelligence (spec §3): hotspots ride with every state snapshot.
                FlutterUiBridgeMapper.printerSummary(printer).toMutableMap().apply {
                    put("hotspots", repo.visualHotspots(printer))
                }
            },
            "jobs" to mapJobsWithRetryEligibility(jobs, settings, limit = 20),
            "discovery" to discoverySnapshot(printers, jobs, settings),
            // M6 (Bridge Contract V2): webService state hydrates WebServiceVm in native mode too.
            "settings" to FlutterUiBridgeMapper.settingsSnapshot(
                settings,
                webService = webServiceStateMap()
            ),
            "preview" to previewStateMap(printSourceSession),
            "appVersion" to appVersionName()
        )
    }

    private fun appVersionName(): String {
        return runCatching {
            applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0).versionName
        }.getOrNull().orEmpty()
    }

    private fun uiPrefsSnapshot(): Map<String, Any> {
        return mapOf(
            "hasSeenOnboarding" to uiPrefs.getBoolean(KEY_HAS_SEEN_ONBOARDING, false),
            "simpleMode" to uiPrefs.getBoolean(KEY_SIMPLE_MODE, true),
            // Blank means the user never picked a language. The Dart side then
            // follows the device locale instead of forcing Arabic on everyone.
            "languageCode" to uiPrefs.getString(KEY_LANGUAGE_CODE, null).orEmpty()
        )
    }

    /**
     * M5 (Bridge Contract V2): the `jobs_update` EventChannel payload must carry the
     * same `mapJobsWithRetryEligibility` output as the poll path. The service emits
     * flattened summaries without settings context, so we re-map the authoritative
     * jobs from the repository before delivering.
     */
    private fun deliverEvent(event: Map<String, Any?>) {
        if (event["type"] != FlutterUiBridgeContract.EVENT_TYPE_JOBS_UPDATE) {
            eventSink?.success(event)
            return
        }
        activityScope.launch {
            val payload = runCatching {
                withContext(Dispatchers.IO) {
                    val jobs = repo.jobs.first()
                    val settings = repo.settings.first()
                    mapJobsWithRetryEligibility(jobs, settings)
                }
            }.getOrElse {
                // If the repository read fails, deliver the original event unchanged
                // rather than dropping the notification.
                event["jobs"]
            }
            eventSerializationMutex.withLock {
                eventSink?.success(
                    if (payload != null) {
                        event.toMutableMap().apply { put("jobs", payload) }
                    } else {
                        event
                    }
                )
            }
        }
    }

    private fun mapJobsWithRetryEligibility(
        jobs: List<PrintJob>,
        settings: AppSettings,
        limit: Int? = null
    ): List<Map<String, Any?>> {
        val ordered = jobs.sortedByDescending { it.createdAt }
        val visible = limit?.let { ordered.take(it) } ?: ordered
        // One small file read for the whole list. Every caller runs inside respondAsync / the
        // deliverEvent withContext(Dispatchers.IO) block, so this is already off the main thread.
        val gateOf = repo.retryGateResolver()
        return visible.mapIndexed { index, job ->
            FlutterUiBridgeMapper.jobFullSummary(job).toMutableMap().apply {
                this["canRetry"] = canRetryJob(job, settings, gateOf)
                // 50.65: absent key = this job never had a thumbnail recorded; 'thumbnail' = the PNG bytes;
                // 'thumbnailError' = we tried and could not keep or read it. Only the newest rows carry the
                // bytes, so a full jobs_update event does not read every image file.
                if (index < THUMBNAIL_ROWS) {
                    when (val t = thumbnailStore.read(job.traceId)) {
                        is com.mtolba.printerhubpro.flutter.JobThumbnailStore.Read.Saved -> this["thumbnail"] = t.bytes
                        is com.mtolba.printerhubpro.flutter.JobThumbnailStore.Read.Failed -> this["thumbnailError"] = t.reason
                        com.mtolba.printerhubpro.flutter.JobThumbnailStore.Read.None -> Unit
                    }
                } else if (thumbnailStore.hasImage(job.traceId)) {
                    // An image exists but this row is past the window, so its bytes were not read. Say that,
                    // never "none saved": 'thumbnailNotLoaded' is a true statement about this row.
                    this["thumbnailNotLoaded"] = true
                } else {
                    // Small text file at most; no image bytes are read here.
                    (thumbnailStore.read(job.traceId) as? com.mtolba.printerhubpro.flutter.JobThumbnailStore.Read.Failed)
                        ?.let { this["thumbnailError"] = it.reason }
                }
            }
        }
    }

    private fun canRetryJob(job: PrintJob, settings: AppSettings, gateOf: (String?) -> com.mtolba.printerhubpro.printing.RetryGate): Boolean {
        val lifecycle = job.lifecycleState.ifBlank { job.status }.uppercase(Locale.US)
        if (lifecycle !in setOf(JobStatus.FAILED.name, JobStatus.CANCELED.name)) {
            return false
        }
        val jobPrinterId = job.printerId ?: return false
        val lastPrinterId = settings.lastJobPrinterId ?: return false
        val lastProtocol = settings.lastJobProtocol ?: return false
        val lastDocumentName = settings.lastJobDocumentName ?: return false
        if (lastPrinterId.isBlank() || lastProtocol.isBlank() || lastDocumentName.isBlank()) {
            return false
        }
        if (jobPrinterId != lastPrinterId) return false
        // Same rule as PrinterRepository.retryJob: a send the printer acknowledged (or that is still
        // running) must not offer retry. An uncertain one stays enabled so the choice dialog can open.
        val gate = gateOf(jobPrinterId)
        if (gate is com.mtolba.printerhubpro.printing.RetryGate.Blocked ||
            gate is com.mtolba.printerhubpro.printing.RetryGate.CacheMismatch) return false
        if (!lastProtocol.equals(job.protocolUsed, ignoreCase = true)) return false
        if (!lastDocumentName.equals(job.documentName, ignoreCase = false)) return false
        return when (settings.lastJobType) {
            "file" -> settings.lastJobFilePath?.let { path ->
                val file = File(path)
                file.exists() && file.isFile && file.length() > 0
            } == true
            "text" -> settings.quickTextTemplate.isNotBlank()
            else -> false
        }
    }

    /**
     * M3 (Bridge Contract V2): real scanNow pipeline stages. States:
     * pending (not run yet this session), completed/failed (after a real scan),
     * skipped (channel disabled in settings). Device counts are attributed from the
     * discovered devices' discoveryChannels evidence — never invented, and no
     * "running" ticks are emitted for the synchronous scan.
     */
    private data class DiscoveryStageRecord(
        val id: String,
        val label: String,
        val channel: String?,
        var state: String,
        var deviceCount: Int
    )

    private var discoveryStageRecords: List<DiscoveryStageRecord> = emptyList()

    private fun buildDiscoveryStages(settings: AppSettings, discovered: List<PrinterDevice>): List<DiscoveryStageRecord> {
        val records = mutableListOf<DiscoveryStageRecord>()
        val channelDefs = listOf(
            "subnet-scan" to ("LAN" to settings.lanDiscoveryEnabled),
            "mdns" to ("MDNS" to settings.mdnsEnabled),
            "wifi-direct" to ("WIFI_DIRECT" to settings.wifiDirectEnabled),
            "bluetooth" to ("BLUETOOTH" to settings.bluetoothDiscoveryEnabled),
            "usb" to ("USB" to settings.usbDiscoveryEnabled)
        )
        channelDefs.forEach { (id, def) ->
            val (channel, enabled) = def
            records += DiscoveryStageRecord(
                id = id,
                label = channel,
                channel = channel,
                state = if (enabled) "pending" else "skipped",
                deviceCount = 0
            )
        }
        records += DiscoveryStageRecord("adaptive-hardening", "adaptive", null, "pending", 0)
        records += DiscoveryStageRecord("identity-enrichment", "identity", null, "pending", 0)
        return records
    }

    private fun stageDeviceCount(discovered: List<PrinterDevice>, channel: String): Int {
        return discovered.count { device ->
            device.discoveryChannels.split(',')
                .map { it.trim().uppercase(Locale.US) }
                .contains(channel.uppercase(Locale.US))
        }
    }

    private fun finalizeDiscoveryStages(
        settings: AppSettings,
        discovered: List<PrinterDevice>,
        scanFailed: Boolean
    ): List<DiscoveryStageRecord> {
        val records = buildDiscoveryStages(settings, discovered)
        records.forEach { record ->
            val channel = record.channel
            when {
                record.state == "skipped" -> Unit
                channel != null -> {
                    record.deviceCount = stageDeviceCount(discovered, channel)
                    record.state = if (scanFailed) "failed" else "completed"
                }
                else -> {
                    // Adaptive hardening and identity enrichment process every discovered
                    // candidate (see PrinterRepository.scanNow).
                    record.deviceCount = discovered.size
                    record.state = if (scanFailed) "failed" else "completed"
                }
            }
        }
        return records
    }

    private fun stagesPayload(records: List<DiscoveryStageRecord>): List<Map<String, Any?>> {
        return records.map { stage ->
            mapOf(
                "id" to stage.id,
                "label" to stage.label,
                "state" to stage.state,
                "detail" to "",
                "deviceCount" to stage.deviceCount
            )
        }
    }

    /** M6 (Bridge Contract V2): LocalWebServiceBackend state for Flutter hydration. */
    private fun webServiceStateMap(): Map<String, Any?> {
        val state = runCatching { repo.localWebServiceState() }.getOrElse {
            return mapOf(
                "enabled" to false,
                "running" to false,
                "url" to "",
                "port" to 0
            )
        }
        val url = if (state.running) {
            runCatching { repo.localWebConsoleHintUrl(state.port) }.getOrElse { "" }
        } else {
            ""
        }
        return mapOf(
            "enabled" to state.enabled,
            "running" to state.running,
            "url" to url,
            "port" to state.port
        )
    }

    private fun discoverySnapshot(
        printers: List<com.mtolba.printerhubpro.model.PrinterDevice>,
        jobs: List<PrintJob>,
        settings: AppSettings,
        // Set only by startDiscovery, right after its scan finished; null for every other caller.
        scanFailed: Boolean? = null,
        scanError: String? = null
    ): Map<String, Any?> {
        val onlineCount = printers.count { it.onlineTruth.equals("ONLINE", ignoreCase = true) }
        val activeJobs = jobs.count {
            !it.lifecycleState.equals("COMPLETED", true) &&
                !it.status.equals("SUCCESS", true) &&
                !it.lifecycleState.equals("FAILED", true) &&
                !it.lifecycleState.equals("CANCELED", true)
        }
        val lastSuccess = jobs.maxByOrNull { it.createdAt }?.takeIf { it.status.equals("SUCCESS", true) }
        val message = when {
            printers.isEmpty() -> "لا توجد طابعات محفوظة بعد — ابدأ بالاكتشاف."
            onlineCount > 0 -> "$onlineCount من ${printers.size} طابعة متصلة الآن."
            else -> "${printers.size} طابعة محفوظة — لا يوجد اتصال مؤكد حالياً."
        }
        val timeline = buildList {
            add(if (printers.isEmpty()) "لم يتم حفظ طابعات بعد" else "طابعات محفوظة: ${printers.size} (متصلة: $onlineCount)")
            add(if (jobs.isEmpty()) "لا توجد مهام طباعة بعد" else "مهام مسجلة: ${jobs.size} (نشطة الآن: $activeJobs)")
            if (lastSuccess != null) {
                add("آخر نجاح: ${lastSuccess.documentName} على ${lastSuccess.printerName}")
            }
            add(
                if (settings.localWebServiceEnabled) {
                    "خدمة الويب المحلية تعمل على المنفذ ${settings.localWebServicePort}"
                } else {
                    "خدمة الويب المحلية متوقفة"
                }
            )
        }
        return mapOf(
            "phase" to if (printers.isEmpty()) "idle" else "connected",
            "scannedCount" to printers.size,
            "candidateCount" to printers.size,
            "confirmedCount" to onlineCount,
            "currentTarget" to printers.firstOrNull()?.ip.orEmpty(),
            "message" to message,
            // Stable code for the UI to translate; `message` stays for now (Arabic prose). Detail is a failure diagnostic only.
            "messageKey" to com.mtolba.printerhubpro.flutter.DiscoveryMessage.key(printers.size, onlineCount, scanFailed),
            "messageDetail" to com.mtolba.printerhubpro.flutter.DiscoveryMessage.detail(scanFailed, scanError),
            "timeline" to timeline,
            // A2: what the last sweep covered, or null when no sweep has run this session.
            "coverage" to FlutterUiBridgeMapper.sweepCoveragePayload(repo.lastSweepReport),
            // M3: real scanNow pipeline stages (pending before the first scan of the session).
            "stages" to stagesPayload(
                discoveryStageRecords.ifEmpty { buildDiscoveryStages(settings, printers) }
            )
        )
    }

    override fun onPause() {
        nfcTagListener.stop()
        super.onPause()
    }

    override fun onDestroy() {
        pendingPickResult?.error(
            "activity_destroyed",
            "Activity destroyed before completing document pick request.",
            null
        )
        pendingPickResult = null
        pendingImportContinuations.values.toList().forEach { continuation ->
            continuation.resumeWith(
                Result.failure(IllegalStateException("Activity destroyed before import selection completed."))
            )
        }
        pendingImportContinuations.clear()
        usbGate.unregister()
        com.mtolba.printerhubpro.core.ArrivalHolds.get(applicationContext).detachEmitter(arrivalHoldEmitter)
        activityScope.cancel()
        super.onDestroy()
    }

    companion object {
        /** One tag for every share-intake line, so `adb logcat -s TolbaShare` answers a share question. */
        private const val SHARE_TAG = "TolbaShare"
        /** 50.65: how many of the newest job rows carry their thumbnail bytes in a jobs payload. */
        private const val THUMBNAIL_ROWS = 30
        private const val REQUEST_PICK_PRINT_SOURCE = 42017
        private const val REQUEST_POST_NOTIFICATIONS = 42022
        private const val REQUEST_CAMERA_SCAN = 42021
        private const val REQUEST_CAMERA_PERMISSION = 42040
        // A permission result and an activity result are separate namespaces,
        // but sharing 42022 with REQUEST_POST_NOTIFICATIONS left the two flows
        // indistinguishable to any reader, and one stray onActivityResult branch
        // away from a real mix-up. Each flow gets its own code.
        private const val REQUEST_PICK_PRINTER_IMAGE = 42023
        private const val IMPORT_READ_TIMEOUT_MS = 15_000L
        private const val REQUEST_IMPORT_PRINTERS_JSON = 42018
        private const val REQUEST_IMPORT_BACKUP = 42019
        private const val REQUEST_IMPORT_SETTINGS_JSON = 42024
        private const val REQUEST_IMPORT_PRINTER_PROFILES_JSON = 42025
        private const val REQUEST_DISCOVERY_PERMISSIONS = 42020
        private const val REQUEST_LOCATION_PERMISSION = 42060
        private const val REQUEST_DOCUMENT_SCAN = 42030
        private const val UI_PREFS_NAME = "flutter_ui_prefs"
        /** Same cap as the print adapter's text extraction (64 MB). */
        private const val TEXT_PREVIEW_MAX_BYTES = 64L * 1024 * 1024
        private const val KEY_HAS_SEEN_ONBOARDING = "has_seen_onboarding"
        private const val KEY_SIMPLE_MODE = "simple_mode"
        private const val KEY_LANGUAGE_CODE = "language_code"
    }

    /**
     * Rescue fix: request the runtime permissions the optional discovery
     * channels need (Wi-Fi Direct needs fine location + nearby devices,
     * Bluetooth scanning needs BLUETOOTH_SCAN on 31+). Fire-and-forget: the
     * current scan proceeds with already-granted permissions; the system
     * dialog lands while it runs and the next scan picks the grants up.
     * Channels without grants keep producing their honest "requires
     * permissions" discovery notices (no fabricated results).
     *
     * Known gap, kept as designed: the grant result is never read, so a user who
     * declines gets those channels saying "requires permissions" with nothing
     * explaining what was asked or how to change it. The capabilities involved
     * are location (ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION), Bluetooth
     * (BLUETOOTH_SCAN, BLUETOOTH_CONNECT) and nearby Wi-Fi
     * (NEARBY_WIFI_DEVICES).
     */
    /** Spec 50.30: either location grant lets a distance be measured; nothing is asked before the reason. */
    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun placeMap(place: com.mtolba.printerhubpro.data.PrinterPlace): Map<String, Any?> = mapOf(
        "printerId" to place.printerId,
        "lat" to place.lat,
        "lon" to place.lon,
        "label" to place.label
    )

    /**
     * Spec 50.28: the fix a distance is measured from, or the reason there is none.
     *
     * The last known fix is used rather than a fresh request: this answers a screen that is already
     * open, and a one-shot update could take minutes indoors. It is reported with its own age
     * ([atMs] and [accuracyM]) so the UI can say how rough the estimate is instead of implying a
     * precision the phone did not give. Nothing is cached here and nothing is written: the place is
     * the user's, the fix is the phone's.
     */
    private fun deviceLocationMap(): Map<String, Any?> {
        if (!hasLocationPermission()) {
            return mapOf("ok" to false, "code" to "location_permission_denied")
        }
        val manager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return mapOf("ok" to false, "code" to "location_unavailable")
        val best = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        ).mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
            ?: return mapOf("ok" to false, "code" to "location_unavailable")
        return mapOf(
            "ok" to true,
            "lat" to best.latitude,
            "lon" to best.longitude,
            "accuracyM" to best.accuracy.toDouble(),
            "atMs" to best.time
        )
    }

    private fun ensureDiscoveryRuntimePermissions() {
        val wanted = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        if (Build.VERSION.SDK_INT >= 31) {
            wanted += Manifest.permission.BLUETOOTH_SCAN
            wanted += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= 33) {
            wanted += Manifest.permission.NEARBY_WIFI_DEVICES
        }
        val missing = wanted.distinct().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            // This runs inside respondAsync (Dispatchers.IO) — requestPermissions
            // must be called from the UI thread or it silently does nothing.
            runOnUiThread {
                ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQUEST_DISCOVERY_PERMISSIONS)
            }
        }
    }
}
