package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.printing.withStoredVerdictIfMissing
import com.mtolba.printerhubpro.printing.JobSettingLimits
import com.mtolba.printerhubpro.printing.JobSettingsRefused
import com.mtolba.printerhubpro.printing.DocumentUnreadable
import com.mtolba.printerhubpro.printing.DocumentIdentity
import com.mtolba.printerhubpro.printing.DocumentSendPolicy
import com.mtolba.printerhubpro.printing.isAppRefusal
import com.mtolba.printerhubpro.printing.OfficeRefused
import com.mtolba.printerhubpro.printing.PrintRefused
import com.mtolba.printerhubpro.printing.NoDocumentToSendRefused
import com.mtolba.printerhubpro.printing.IppLayoutCapabilities
import com.mtolba.printerhubpro.printing.HeldJobsView
import com.mtolba.printerhubpro.printing.JobSettingsRequest
import com.mtolba.printerhubpro.printing.JobSettingsValidator
import com.mtolba.printerhubpro.printing.toJobSettingsRequest
import com.mtolba.printerhubpro.printing.JobSettingViolation
import android.Manifest
import android.content.Context
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.pdf.PdfRenderer
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import com.mtolba.printerhubpro.ai.*
import com.mtolba.printerhubpro.core.DiagnosticsEngine
import com.mtolba.printerhubpro.core.DiscoveryCoreEngine
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.core.IppJobStateMapper
import com.mtolba.printerhubpro.core.JobCancelMessages
import com.mtolba.printerhubpro.core.JobDeliveryMessage
import com.mtolba.printerhubpro.core.JobMessageKeys
import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.core.OnlinePrinterIdentityResolver
import com.mtolba.printerhubpro.core.mergeCatalogClaims
import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import com.mtolba.printerhubpro.core.QueueHealthDigest
import com.mtolba.printerhubpro.core.RuntimeCoreOrchestrator
import com.mtolba.printerhubpro.core.web.LocalWebBackendApi
import com.mtolba.printerhubpro.core.web.LocalWebServiceBackend
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.data.DecisionStamp
import com.mtolba.printerhubpro.data.ExportRefusedException
import com.mtolba.printerhubpro.data.ExportRules
import com.mtolba.printerhubpro.data.ImportRefusedException
import com.mtolba.printerhubpro.data.SettingsImport
import com.mtolba.printerhubpro.data.HistoryRecordMapper
import com.mtolba.printerhubpro.data.JobRetentionRules
import com.mtolba.printerhubpro.data.NotificationPrefs
import com.mtolba.printerhubpro.data.PrinterPreset
import com.mtolba.printerhubpro.data.PrinterPresetStore
import com.mtolba.printerhubpro.data.SettingsStore
import com.mtolba.printerhubpro.data.SecretSettings
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DiagnosticRunEntity
import com.mtolba.printerhubpro.model.DiscoveryRecordEntity
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.IpLiteral
import com.mtolba.printerhubpro.model.JobEventEntity
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.JobTransport
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterAddressUsability
import com.mtolba.printerhubpro.model.PrinterHealthResult
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.isUsbConnected
import com.mtolba.printerhubpro.model.jobTransport
import com.mtolba.printerhubpro.model.protocolReportsJobState
import com.mtolba.printerhubpro.model.SupplySnapshotEntity
import com.mtolba.printerhubpro.model.TrayTelemetryState
import com.mtolba.printerhubpro.model.endpointHostResolved
import com.mtolba.printerhubpro.model.endpointPathResolved
import com.mtolba.printerhubpro.model.endpointPortResolved
import com.mtolba.printerhubpro.model.parseCapabilityAvailability
import com.mtolba.printerhubpro.model.parseOnlineState
import com.mtolba.printerhubpro.model.parsePaperTelemetryState
import com.mtolba.printerhubpro.model.parseTrayTelemetryState
import com.mtolba.printerhubpro.model.protocolGuessResolved
import com.mtolba.printerhubpro.model.HostShape
import com.mtolba.printerhubpro.model.resolvedIppUrl
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import com.mtolba.printerhubpro.model.safeColorMode
import com.mtolba.printerhubpro.model.safeDuplexMode
import com.mtolba.printerhubpro.model.safeOrientation
import com.mtolba.printerhubpro.model.safePaperSize
import com.mtolba.printerhubpro.model.safePaperSource
import com.mtolba.printerhubpro.model.safeJobStatus
import com.mtolba.printerhubpro.model.safeProtocol
import com.mtolba.printerhubpro.model.safeQuality
import com.mtolba.printerhubpro.model.supportedProtocolsOrdered
import com.mtolba.printerhubpro.model.supportsProtocol
import com.mtolba.printerhubpro.nativecore.PrinterAdoption
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.network.AndroidDiscoveryTools
import com.mtolba.printerhubpro.security.CredentialVault
import com.mtolba.printerhubpro.service.PrintTaskService
import com.mtolba.printerhubpro.service.PrintServiceMapping
import com.mtolba.printerhubpro.tile.QuickPrintTileService
import com.mtolba.printerhubpro.service.PrinterEventNotifications
import com.mtolba.printerhubpro.network.PrinterNetworkTools
import com.mtolba.printerhubpro.network.readFully
import com.mtolba.printerhubpro.printing.CanonicalPrintPlan
import com.mtolba.printerhubpro.printing.CanonicalPreparedDocument
import com.mtolba.printerhubpro.printing.DocxTextExtractor
import com.mtolba.printerhubpro.printing.TransportPreview
import com.mtolba.printerhubpro.printing.TransportPreviewPolicy
import com.mtolba.printerhubpro.printing.BackgroundProbeSchedule
import com.mtolba.printerhubpro.printing.PrinterUsability
import com.mtolba.printerhubpro.printing.PrinterUsabilityPolicy
import com.mtolba.printerhubpro.printing.UsabilityEvidence
import com.mtolba.printerhubpro.printing.TransportDecision
import com.mtolba.printerhubpro.printing.TransportDecisionPolicy
import com.mtolba.printerhubpro.printing.PdfPageRotator
import com.mtolba.printerhubpro.printing.PresetAdjustment
import com.mtolba.printerhubpro.printing.PresetAdjustmentsCodec
import com.mtolba.printerhubpro.printing.PresetCapabilityCheck
import com.mtolba.printerhubpro.printing.PresetCapabilityStamp
import com.mtolba.printerhubpro.printing.PresetValidationResult
import com.mtolba.printerhubpro.printing.PresetValidator
import com.mtolba.printerhubpro.printing.PrinterCapabilityStrings
import com.mtolba.printerhubpro.printing.ResolvedPreset
import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.PrintCanceledAfterDataSignal
import com.mtolba.printerhubpro.printing.PrintJobCanceledSignal
import com.mtolba.printerhubpro.printing.FileCheckpointStore
import com.mtolba.printerhubpro.printing.JobCheckpointJournal
import com.mtolba.printerhubpro.printing.RetryGate
import com.mtolba.printerhubpro.printing.RetryGatePolicy
import com.mtolba.printerhubpro.printing.RetryCache
import com.mtolba.printerhubpro.printing.RetryRecord
import com.mtolba.printerhubpro.printing.InterruptedChoice
import com.mtolba.printerhubpro.printing.JobCheckpoint
import com.mtolba.printerhubpro.printing.GroupStatus
import com.mtolba.printerhubpro.printing.RecordedJobNeeds
import com.mtolba.printerhubpro.printing.readNeeds
import com.mtolba.printerhubpro.printing.writeNeeds
import com.mtolba.printerhubpro.printing.PrintTurnScheduler
import com.mtolba.printerhubpro.printing.PrintJobQueue
import com.mtolba.printerhubpro.printing.PrintQueueHealthController
import com.mtolba.printerhubpro.printing.PrintRecoveryOnStart
import com.mtolba.printerhubpro.printing.QueuedJob
import com.mtolba.printerhubpro.printing.QueuedJobState
import com.mtolba.printerhubpro.printing.SecurePrintGuard
import com.mtolba.printerhubpro.printing.WaitingJobInfo
import com.mtolba.printerhubpro.printing.WaitingJobObserver
import com.mtolba.printerhubpro.model.QueuedPrintJobEntity
import com.mtolba.printerhubpro.printing.SecurePrintStore
import com.mtolba.printerhubpro.printing.DecisionPolicy
import com.mtolba.printerhubpro.printing.JobNeeds
import com.mtolba.printerhubpro.printing.PrintDecision
import com.mtolba.printerhubpro.printing.PrintDecisionEngine
import com.mtolba.printerhubpro.printing.PrintDecisionInputs
import com.mtolba.printerhubpro.printing.PrintDecisionRevalidation
import com.mtolba.printerhubpro.printing.PrintDecisionChangedException
import com.mtolba.printerhubpro.printing.SendPlan
import com.mtolba.printerhubpro.printing.ShownDecisionRegistry
import com.mtolba.printerhubpro.printing.PaperSelectionGuard
import com.mtolba.printerhubpro.printing.TrayVerification
import com.mtolba.printerhubpro.printing.Reason
import com.mtolba.printerhubpro.model.PrintDecisionRecordEntity
import com.mtolba.printerhubpro.printing.runJournaled
import com.mtolba.printerhubpro.printing.recordSubmittedCopy
import com.mtolba.printerhubpro.printing.PrintOutcomeUncertainException
import com.mtolba.printerhubpro.printing.PrintSubmissionGuard
import com.mtolba.printerhubpro.printing.TransportFallbackPolicy
import com.mtolba.printerhubpro.printing.TransportPayloadLimits
import com.mtolba.printerhubpro.printing.buildCanonicalPrintPlan
import com.mtolba.printerhubpro.printing.buildIppJobAttributePlan
import com.mtolba.printerhubpro.printing.recordFor
import com.mtolba.printerhubpro.printing.effectivePageRange
import com.mtolba.printerhubpro.printing.ippCopiesDecision
import com.mtolba.printerhubpro.printing.applyPrinterJournalEvidence
import com.mtolba.printerhubpro.util.PrintDocumentHelper
import com.mtolba.printerhubpro.util.PrintDocumentHelper.PreparedPrintFile
import java.io.File
import com.mtolba.printerhubpro.security.TlsPinStore
import java.net.ConnectException
import java.net.NetworkInterface
import java.net.NoRouteToHostException
import java.net.URI
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import com.mtolba.printerhubpro.brain.cloud.AiKeyRefusal

internal const val CONFIRMED_RESEND_TTL_MS = 60_000L

/**
 * The printer-side guard refused a job because the last attempt for its key ended with an unknown
 * outcome. [message] is the guard's own reason text (it says "may already have printed", never
 * "duplicate"), surfaced as is. A plain IllegalStateException on purpose: TransportFallbackPolicy
 * allows no fallback for it, and nothing was sent, so no UNCERTAIN row is recorded for it.
 */
class UncertainResendRefused(val submissionKey: String, reason: String) : IllegalStateException(reason)

/**
 * A send refused before it reached the duplicate guard, the queue or the lane, because the submission
 * names no printer.
 *
 * The message is the sentence a person reads, so it names the missing fact instead of reporting a
 * failure: an unidentified printer is a state, and the app says so rather than filing the job under a
 * convenient placeholder. Nothing was queued, nothing was sent and no printer's turn was taken.
 */
class UnidentifiedPrinterRefused(val submissionKey: String) : IllegalStateException(
    "This job is not linked to a printer, so it cannot be sent. Choose the printer you want and print again."
)

/**
 * Spec 7.3: the answer to "would this job's settings be refused?", asked without sending.
 * Three states, so "the printer reported no limits" is never read as "no violations".
 */
sealed class JobSettingsCheck {
    /** No printer with this id is stored, so there is nothing to check against. */
    object PrinterUnknown : JobSettingsCheck()
    /** The printer reported none of the limits the validator knows. Nothing was checked, nothing is refused. */
    object NoLimitsReported : JobSettingsCheck()
    /** At least one limit was reported and the settings were checked; [violations] empty means none broke it. */
    data class Checked(val violations: List<JobSettingViolation>) : JobSettingsCheck()
}

private const val NO_PROTOCOL_KNOWN_MESSAGE =
    "No print protocol is known for this printer (it reported none of IPP, RAW or LPD). Refresh the printer or choose a protocol manually."

/**
 * 34.1: the one identity a submitted job carries.
 *
 * The journal entry, the job row and the IPP tracking record are all keyed by this string. When a send
 * was journaled, that is the submission key [JobCheckpointJournal] wrote it under; a path with no
 * journal key falls back to the transport's own submission id, which is all it has.
 *
 * Why this exists as one function rather than two call sites: gate run 48239775713 printed the document
 * (Print-Job accepted id=100, successful-ok) and the app's own record never said so. The tracking record
 * was keyed by the transport's submission id while the job row was keyed by a fresh JOB_TRACE id, so
 * reconcileLiveJobs found no tracking record for the row, issued no Get-Job-Attributes, and the journal
 * stayed ACCEPTED for 150 polls. Two ids that are "reconciled" by a second lookup produce a job that
 * completes by accident; one key produces a job whose every state can be explained.
 */
internal object IppJobIdentity {
    fun keyOf(submissionKey: String, submissionId: String): String =
        submissionKey.trim().ifBlank { submissionId.trim() }
}

class PrinterRepository(
    private val context: Context,
    // S-1 (spec §22): every authPassword write passes through this vault before
    // reaching the database; injectable so tests can supply a JVM cipher.
    private val credentialVault: CredentialVault = CredentialVault.create()
) : LocalWebBackendApi {
    companion object {
        /** 50.9: the app itself is the source of a cancel record; no printer reported it. */
        const val STATUS_SOURCE_APP = "APP"

        /** 50.9: the event kind recorded for a cancel inside the hold window. */
        const val EVENT_CANCELLED_BY_USER = "CANCELLED_BY_USER"

        /**
         * 34.1: the printer-side handles of jobs this process has been told about, keyed by
         * [IppJobIdentity.keyOf] - the one identity the journal entry, the job row and this record share.
         *
         * One map for the process, because the two ends live in different repository instances: the send
         * writes the record from the activity's instance, and the poll reads it from the live-status
         * service's instance. An instance-scoped map made the poll ask nothing, forever, while the printer
         * was finishing the job (gate run 48253756875). Nothing here is persisted: a new process re-learns
         * a job's handle from the printer, and a job it cannot ask about stays ACCEPTED, which is true.
         */
        private val ippJobTrackingLock = Any()
        private val ippJobTrackingByTrace = linkedMapOf<String, IppJobTrackingInfo>()
        private const val ippJobTrackingMaxEntries = 64
    }

    private val db = AppDatabase.get(context)
    private val tlsPinDao = db.tlsPinDao()
    // 42.2: pins live in the printer profile (printer_tls_pins). They are loaded before anything can dial, and
    // that read is blocking on purpose: an IPP call that ran before the pins were in would accept any certificate.
    private val tlsPinsAttached = TlsPinStore.attach(
        com.mtolba.printerhubpro.data.RoomTlsPinSink(tlsPinDao),
        kotlinx.coroutines.runBlocking(Dispatchers.IO) { tlsPinDao.getAll() }
            .map { TlsPinStore.Row(it.printerId, it.hostPort, it.fingerprint) }
    )
    private val plaintextAllowAttached = com.mtolba.printerhubpro.security.PlaintextAllowStore.attach(context)
    private val trustedNetworksAttached = com.mtolba.printerhubpro.security.TrustedNetworks.attach(context)
    private val scanNoticeAttached = com.mtolba.printerhubpro.security.ScanNoticeStore.attach(context)
    // 43.1: accounting defaults (account id, user id) per printer. Prefs, not the printer record, so a full backup
    // restores printers without them.
    private val printerAccountingAttached = com.mtolba.printerhubpro.printing.PrinterAccountingDefaults.attach(context)
    private val printerDao = db.printerDao()
    private val jobDao = db.printJobDao()
    private val historyDao = db.historyDao()
    private val settingsStore = SettingsStore(context)
    private val knowledgeCatalog = PrinterKnowledgeCatalog.load(context)
    private val discoveryCoreEngine = DiscoveryCoreEngine(knowledgeCatalog)
    // U-1 (spec §7): per-printer preset storage (DataStore, no Room migration).
    private val printerPresetStore = PrinterPresetStore(context)
    // I-2 (spec §3): cooperative cancellation state for scanNow (stopDiscovery).
    private val discoveryScanController = DiscoveryScanController()

    /**
     * Printer Visual Intelligence (spec §3): per-model component hotspots resolved
     * from the knowledge catalog for this printer's best model match. Returns an
     * empty list when the model is unidentified — the UI then renders the honest
     * component list without dots on the image (no guessed positions).
     */
    fun visualHotspots(printer: PrinterDevice): List<Map<String, Any?>> {
        val entry = knowledgeCatalog.bestModelMatch(printer) ?: return emptyList()
        return entry.hotspots.map { hotspot ->
            mapOf(
                "id" to hotspot.id,
                "component" to hotspot.component,
                "label" to hotspot.label,
                "dataKey" to hotspot.dataKey,
                "x" to hotspot.x,
                "y" to hotspot.y
            )
        }
    }
    private val runtimeCoreOrchestrator = RuntimeCoreOrchestrator()
    private val onlineIdentityResolver = OnlinePrinterIdentityResolver(context, knowledgeCatalog)
    private val localWebServiceBackend by lazy { LocalWebServiceBackend(context, this) }
    private val aiSettingsRepository by lazy { AiSettingsRepository(AiSecureStore(context)) }
    // Consent for the cloud path. Fails closed; excluded from backup (see backup_rules.xml).
    private val cloudConsentStore by lazy { com.mtolba.printerhubpro.brain.consent.PrefsConsentStore(context) }
    val cloudConsent: com.mtolba.printerhubpro.brain.consent.CloudConsentStore get() = cloudConsentStore
    private val aiProviders by lazy {
        listOf(
            DeepSeekAiProvider(),
            OpenAiProvider(),
            AnthropicAiProvider(),
            GeminiAiProvider(),
            XAiProvider(),
            ZAiProvider(),
            GroqAiProvider(),
            TogetherAiProvider(),
            MistralAiProvider(),
            OpenRouterAiProvider(),
            PerplexityAiProvider()
        ).associateBy { it.id }
    }
    private val aiAvailabilityService by lazy {
        AiAvailabilityService(
            aiSettingsRepository = aiSettingsRepository,
            providers = aiProviders
        )
    }
    private val aiService by lazy {
        AiService(
            providers = aiProviders,
            settingsRepository = aiSettingsRepository,
            availabilityService = aiAvailabilityService,
            promptBuilder = AiPromptBuilder(),
            responseSanitizer = AiResponseSanitizer(),
            auditLogger = AiAuditLogger(),
            consentGate = AiConsentGate { providerId, structured ->
                // Two kinds of request, two consent sets. The brain path is structured and needs the
                // allow-list classes; the assistant sends the printer's own details, its recent
                // attempts and the typed question, which the consent screen lists separately.
                val needed = if (structured) {
                    com.mtolba.printerhubpro.brain.cloud.CloudSchemas.consentClasses
                } else {
                    com.mtolba.printerhubpro.brain.cloud.CloudSchemas.assistantClasses
                }
                cloudConsentStore.isCloudAllowedFor(providerId, needed)
            }
        )
    }

    /**
     * The printer list every screen shows. 51.24: a device the user said is not a printer is not in it.
     * Ignored devices stay (the existing behaviour); [allDevices] is the list with nothing left out,
     * for the device-classification screen, which must still show a device so the user can undo that.
     */
    val printers: Flow<List<PrinterDevice>> = printerDao.observeAll()
        .map { list -> list.filter { !com.mtolba.printerhubpro.core.DeviceOverrides.isNotAPrinter(it) } }
    val allDevices: Flow<List<PrinterDevice>> = printerDao.observeAll()
    val jobs: Flow<List<PrintJob>> = jobDao.observeAll()
    val settings: Flow<AppSettings> = settingsStore.settings
    private val printGuardMutex = Mutex()
    private val activeSubmissionKeys = mutableSetOf<String>()
    private val recentSuccessfulSubmissionAt = linkedMapOf<String, Long>()
    private val duplicateGuardWindowMs = 7000L
    private val maxStoredRecentSubmissionKeys = 200
    // Shared duplicate-submission guard (same semantics as the legacy inline fields
    // above, extracted to printing/ so it is covered by production-code unit tests).
    private val submissionGuard = PrintSubmissionGuard(
        duplicateWindowMs = duplicateGuardWindowMs,
        maxRecentKeys = maxStoredRecentSubmissionKeys
    )
    // Spec 34: durable per-job checkpoints. Recovery runs here, synchronously, so a job
    // left in SENDING by a killed process is UNCERTAIN before any new submission starts.
    private val jobJournal = JobCheckpointJournal(
        FileCheckpointStore(java.io.File(context.filesDir, "job_checkpoints.json"))
    )

    /**
     * Spec 34: the jobs that were in flight when the process last stopped.
     *
     * recoverAfterRestart() answers with the checkpoints it moved out of SENDING, and that answer used
     * to be discarded - the call sat inside runCatching for its side effect and its return value went
     * nowhere - so the app could say "a send was interrupted" and nothing else. The list is kept now,
     * and still inside a runCatching: a journal that cannot be read must never stop the app starting,
     * and an empty list here means "nothing to recover", which is also what a first run means.
     */
    private val recoveredAtStart: List<JobCheckpoint> = runCatching { jobJournal.recoverAfterRestart() }
        .getOrElse { cause ->
            // Logged with a literal tag, not through logPipeline: this runs while the object is being
            // constructed, before pipelineLogTag exists, so the helper would log through a null tag.
            android.util.Log.i(
                "PrintPipeline",
                "[RECOVERY] journal recovery failed at start: ${cause.message ?: cause.javaClass.simpleName}"
            )
            emptyList()
        }
    // Spec 29/33: one serial lane per printer (priority + arrival order).
    private val processStartMs = System.currentTimeMillis()
    private val queuedJobDao = db.queuedJobDao()
    private val printScheduler = PrintTurnScheduler(
        queue = PrintTurnScheduler.newLaneQueue(),
        isHeld = { printerId -> PrintJobQueueHolder.queue.isPrinterFrozen(printerId) },
        // The job's own pause, asked of the same queue ArrivalHoldRegistry pauses. One pause, one source: the
        // lane takes turns from its own queue, which carries no pause, so without this it never asked.
        isJobHeld = { jobId -> PrintJobQueueHolder.queue.isJobHeld(jobId) },
        bypassHold = { submissionKey -> hasConfirmedResend(submissionKey) },
        observer = object : WaitingJobObserver {
            override suspend fun onWaiting(jobId: String, info: WaitingJobInfo) {
                queuedJobDao.insert(
                    QueuedPrintJobEntity(
                        id = jobId, submissionKey = info.submissionKey, printerId = info.printerId,
                        kind = info.kind, enqueuedAt = System.currentTimeMillis(), state = "WAITING"
                    )
                )
            }
            override suspend fun onLeftQueue(jobId: String) = queuedJobDao.delete(jobId)
        }
    )

    /**
     * Spec 29/33: the queue the print path writes to, and the one the health report reads.
     * Process-wide through [PrintJobQueueHolder] because the repository is constructed in more
     * than one place and a queue per construction would mean a health report that never sees the
     * jobs the print path enqueued.
     */
    private val printJobQueue = PrintJobQueueHolder.queue

    /** 34.13: the one writer of printer freezes; see [com.mtolba.printerhubpro.printing.SendFreezes]. */
    private val sendFreezes = com.mtolba.printerhubpro.printing.SendFreezes(printJobQueue)
    // Spec 33.5: the queue's health and audit, taken over the snapshot this process holds. The
    // controller keeps nothing between calls, so the previous snapshot lives with the queue.
    // 33.6 / spec 29: the audit trail survives a restart (B5 hook).
    private val queueAuditStore = com.mtolba.printerhubpro.printing.FileQueueAuditStore(File(context.filesDir, "queue-audit.jsonl"))
    private val queueHealth = PrintQueueHealthController(auditStore = queueAuditStore)
    // 36.4: the source file of each journaled job, so a recovery part can be built from it. Refused when absent.
    private val recoverySources = com.mtolba.printerhubpro.printing.RecoverySourceStore(File(context.filesDir, "recovery-sources.tsv"))
    // Spec 42.5 / 22.1: certificate and plaintext decisions survive a restart and can be exported.
    private val tlsDecisionSink = com.mtolba.printerhubpro.security.TlsDecisionFileSink(File(context.filesDir, "tls-decisions.jsonl"))
        .also { it.attach() }
    // 51.7: the icon catalog ships as an asset when it carries real digests; no asset means an empty catalog and no icon fetch.
    init {
        PrinterNetworkTools.faviconCatalog = runCatching {
            com.mtolba.printerhubpro.core.FaviconCatalog.parse(
                context.assets.open("favicon_catalog.json").bufferedReader().use { it.readText() }
            )
        }.getOrDefault(com.mtolba.printerhubpro.core.FaviconCatalog.EMPTY)
        // 51.24: the model the user typed for a device is read back at fingerprint time, by IP.
        PrinterNetworkTools.manualModelLookup = { ip ->
            runBlocking { printerDao.getByIp(ip)?.id }?.let { manualModels.get(it) }.orEmpty()
        }
    }
    // 51.24: models the user typed, local to this phone. Nothing is shared (51.25 is not built).
    private val manualModels = com.mtolba.printerhubpro.core.ManualModelStore(
        com.mtolba.printerhubpro.core.FileManualModelStorage(File(context.filesDir, "manual-device-models.txt"))
    )
    // 34.19: replacement-printer jobs linked to the original job, append-only.
    private val replacementLinks = com.mtolba.printerhubpro.network.ReplacementJobLinks(File(context.filesDir, "replacement-job-links.jsonl"))
    private val queueNoProgressAfterMs = 5 * 60 * 1000L

    /** Prints that were still waiting for their turn when the app last died (nothing was sent). */
    suspend fun lostWaitingJobs(): List<QueuedPrintJobEntity> {
        queuedJobDao.markStaleWaitingAsLost(processStartMs)
        return queuedJobDao.listLost()
    }
    suspend fun dismissLostWaitingJobs(): Int = queuedJobDao.dismissLost()

    // Spec §29/§30/§31/§35: one explainable decision for a job across the known printers
    // (printing/PrintDecisionEngine.kt). Auto-switching a job to another printer stays off until the
    // user chooses that policy (spec §30.2); this only ranks and explains.
    /**
     * 35.1/35.2: the jobs this app has actually run, on disk, so the decision weights are learned from
     * them and not from a guess. Read once here and rewritten after every finished job.
     */
    private val printUsageStore =
        com.mtolba.printerhubpro.printing.PrintUsageStore(File(context.filesDir, "print-usage-outcomes.tsv"))

    /** Scores with the learned weights from the first decision on, so a restart keeps what was learned. */
    var printDecisionPolicy: DecisionPolicy =
        DecisionPolicy(weights = printUsageStore.weights())

    /**
     * Ranks the saved printers for [needs] and explains the choice. Read-only: it never sends.
     * [printerIds] limits the candidates; null means every saved printer that is not ignored.
     */
    suspend fun decidePrintTarget(needs: JobNeeds, printerIds: List<String>? = null): PrintDecision {
        val now = System.currentTimeMillis()
        val candidates = printerDao.getAllOnce()
            .filter { !com.mtolba.printerhubpro.core.DeviceOverrides.hiddenFromPrinterLists(it) }
            .filter { printerIds == null || printerIds.contains(it.id) }
        val snapshots = candidates.map { PrintDecisionInputs.snapshot(it, now) }
        return PrintDecisionEngine.decide(needs, snapshots, printDecisionPolicy)
    }

    /** Spec 30/33: the same candidates as [decidePrintTarget], run through B5's plan service. plan.decision equals decidePrintTarget's result. */
    suspend fun planPrintTarget(
        needs: JobNeeds,
        printerIds: List<String>? = null,
        documentClass: String = "document",
        userChosenPrinterId: String? = null,
        checkpoint: com.mtolba.printerhubpro.printing.JobCheckpoint? = null
    ): com.mtolba.printerhubpro.printing.PrintPlanService.Result {
        val now = System.currentTimeMillis()
        val candidates = printerDao.getAllOnce()
            .filter { !com.mtolba.printerhubpro.core.DeviceOverrides.hiddenFromPrinterLists(it) }
            .filter { printerIds == null || printerIds.contains(it.id) }
        val snapshots = candidates.map { PrintDecisionInputs.snapshot(it, now) }
        return com.mtolba.printerhubpro.printing.PrintPlanService.build(
            needs = needs,
            documentClass = documentClass,
            printers = snapshots,
            policy = printDecisionPolicy,
            userChosenPrinterId = userChosenPrinterId,
            checkpoint = checkpoint
        )
    }

    /** 30.11: pools survive a restart. Members are ids only; a missing member is reported, never dropped. */
    val printerPools = com.mtolba.printerhubpro.printing.PrinterPools(
        com.mtolba.printerhubpro.printing.FilePoolStore(File(context.filesDir, "pools.json"))
    )

    fun getPrinterPools(): Map<String, Any?> = mapOf("ok" to true, "pools" to printerPools.all())

    fun definePrinterPool(poolId: String, printerIds: List<String>): Map<String, Any?> =
        mapOf("ok" to printerPools.define(poolId, printerIds), "pools" to printerPools.all())

    fun removePrinterPool(poolId: String): Map<String, Any?> =
        mapOf("ok" to printerPools.remove(poolId), "pools" to printerPools.all())

    /**
     * 34.25: B5's recovery plan gets the cause, the user's approval and the alternate printer in its audit lines, and the
     * same record goes to the queue audit file. Nothing in the repo calls the planner yet, so the caller that does must call this.
     */
    fun auditRecovery(
        jobId: String,
        plan: com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan,
        cause: String?,
        approval: com.mtolba.printerhubpro.printing.PrintRecoveryAudit.Approval
    ): com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan {
        val audited = com.mtolba.printerhubpro.printing.PrintRecoveryAudit.record(plan, cause, approval, plan.targetPrinterId)
        runCatching {
            queueAuditStore.append(listOf(com.mtolba.printerhubpro.printing.QueueAudit.recovery(System.currentTimeMillis(), jobId, audited)))
        }
        return audited
    }

    /**
     * 51.24: stores the user's correction of what a device is, then replies. accepted is true only after the
     * row was written and read back carrying that label and date. A label outside the four accepted ones
     * (the three band labels and "ليست طابعة") is refused and nothing is written.
     */
    suspend fun setDeviceCorrection(printerId: String, kindLabel: String): Map<String, Any?> {
        val now = System.currentTimeMillis()
        val row = printerDao.getAllOnce().firstOrNull { it.id == printerId }
            ?: return com.mtolba.printerhubpro.core.DeviceOverrides.correctionPayload(printerId, kindLabel, 0L, false) + ("error" to "PRINTER_NOT_FOUND")
        val edited = com.mtolba.printerhubpro.core.DeviceOverrides.withCorrection(row, kindLabel, now)
            ?: return com.mtolba.printerhubpro.core.DeviceOverrides.correctionPayload(printerId, kindLabel, 0L, false) + ("error" to "LABEL_REFUSED")
        val written = try {
            printerDao.upsert(edited)
            printerDao.getAllOnce().firstOrNull { it.id == printerId }
                ?.let { it.kindOverride == edited.kindOverride && it.kindOverrideAt == edited.kindOverrideAt } == true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        return com.mtolba.printerhubpro.core.DeviceOverrides.correctionPayload(printerId, kindLabel, now, written) +
            if (written) emptyMap() else mapOf("error" to "WRITE_FAILED")
    }

    /**
     * 51.24: the model name the user typed for a device. Kept on this phone only and used as evidence the next
     * time the device is fingerprinted, listed as the user's statement. accepted is true only after the value
     * read back. A blank model is refused. Nothing is shared (51.25 is not built).
     */
    suspend fun setDeviceManualModel(printerId: String, model: String): Map<String, Any?> {
        val exists = printerDao.getAllOnce().any { it.id == printerId }
        val stored = exists && manualModels.set(printerId, model)
        return mapOf(
            "printerId" to printerId,
            "accepted" to stored,
            "model" to (if (stored) manualModels.get(printerId) else ""),
            "error" to when {
                !exists -> "PRINTER_NOT_FOUND"
                !stored -> "MODEL_REFUSED_OR_NOT_WRITTEN"
                else -> ""
            }
        )
    }

    /** 36.4: why [startRecoveryPart] did not start. [code] is stable for a caller to branch on. */
    class RecoveryPartRefused(val code: String, message: String) : IllegalStateException(message)

    /**
     * 36.4: starts the recovery part of a stopped job on the printer the planner chose, for only the
     * units the planner said certainly did not print. Reached from the screen: the recovery plan
     * screen answers through the bridge (METHOD_ANSWER_RECOVERY_PLAN -> [answerRecoveryPlan]), which
     * builds the part with [partPlanFor] and starts it here. RecoveryReachTest pins that chain.
     *
     * [partPlan] is the print plan for exactly the units in [plan].toResend, built by the caller for
     * the target printer; this function does not pick pages. It refuses without a target printer,
     * without [approval] == GRANTED, when nothing is left to send, and (GROUP_CONFLICT) when the journal will
     * not put the original into the group; in every refusal nothing is written. The part is journaled under
     * the original's group key with the next part index (1 for the first recovery part), so the
     * group status counts the original and the part together. Audit lines are written first.
     */
    suspend fun startRecoveryPart(
        originalKey: String,
        plan: com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan,
        approval: com.mtolba.printerhubpro.printing.PrintRecoveryAudit.Approval,
        partPlan: CanonicalPrintPlan,
        cause: String? = null,
        currentSettings: AppSettings? = null,
        /**
         * 50.45: set only by [resendUncertainUnits], for a part built from the units the printer never confirmed. The
         * one-shot approval it grants is consumed by the send itself.
         */
        allowUncertainResend: Boolean = false,
        /** Passed straight through to [submitCanonicalPrintPlan]; see the seam there. */
        pageRangeFor: (CanonicalPrintPlan) -> String = ::effectivePageRange
    ): Result<Unit> {
        val go = when (val d = com.mtolba.printerhubpro.printing.RecoveryPartStart.decide(jobJournal, originalKey, plan, approval)) {
            is com.mtolba.printerhubpro.printing.RecoveryPartStart.Decision.Refused ->
                return Result.failure(RecoveryPartRefused(d.code, d.message))
            is com.mtolba.printerhubpro.printing.RecoveryPartStart.Decision.Go -> d
        }
        val printer = printerDao.getAllOnce().firstOrNull { it.id == go.printerId }
            ?: return Result.failure(RecoveryPartRefused("TARGET_PRINTER_NOT_FOUND", "The printer the plan chose is not saved on this phone."))
        // The original joins the group first, so the group status counts it and the part together.
        // A refusal here writes nothing: no audit line, no part.
        if (!com.mtolba.printerhubpro.printing.RecoveryPartStart.claimGroup(jobJournal, originalKey, go)) {
            return Result.failure(
                RecoveryPartRefused(
                    "GROUP_CONFLICT",
                    "The original job cannot join group ${go.groupKey} as part ${go.originalPartIndex}: it is in another group, or that index is taken."
                )
            )
        }
        auditRecovery(originalKey, plan, cause, approval)
        return submitCanonicalPrintPlan(
            printer = printer,
            // 30.2 stage B: a recovery part cannot start without an approval, so the approval is the
            // human's answer for this plan.
            plan = partPlan.copy(confirmed = true),
            currentSettings = currentSettings,
            needs = go.needs,
            groupKey = go.groupKey,
            partIndex = go.partIndex,
            allowUncertainResend = allowUncertainResend,
            pageRangeFor = pageRangeFor,
            // 38.21: a recovery part cannot start without an approval, and the person already saw this
            // document print once as text, so the text route carries their answer.
            officeTextApproved = true
        )
    }

    /**
     * 34.4 / 34.7 / 34.19 / 36.4: the recovery plan for a job that stopped, from the journal and the saved printers.
     * Returns null (nothing invented) when the journal does not hold the job, did not record what it needed, or
     * does not know its unit plan (copies x pages). Units come from the journal's three watermarks through
     * PrintRecoveryPlanner.collectEvidence; no printer report is read here, so the evidence note says
     * "journal only" and a submitted-but-unconfirmed unit stays UNKNOWN, never resent. Candidates are the saved,
     * visible printers the app currently believes reachable, plus the original (always present so the planner can
     * check it). The default policy asks the user; automatic continuation and splitting across printers stay off.
     * [preferredTargetPrinterId] is the printer the user picked on the reroute card, when he picked one: the planner
     * may then target only that printer, so an unmet preference yields a plan with no target and its reasons rather
     * than a continuation on a machine he did not choose. The original stays a candidate on purpose, so its own
     * failure is still evaluated and recorded beside the refusal.
     * Written, not compiled, not run.
     */
    fun recoveryPlanFor(
        originalKey: String,
        policy: com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Policy =
            com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Policy(),
        nowMs: Long = System.currentTimeMillis(),
        preferredTargetPrinterId: String? = null
    ): com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan? {
        val cp = jobJournal.get(originalKey) ?: return null
        val needs = cp.needs?.toJobNeeds() ?: return null
        val progress = cp.progress
        if (progress.totalUnits <= 0) return null
        val saved = runBlocking { printerDao.getAllOnce() }
        val candidates = saved
            .filter { it.id == cp.printerId || !com.mtolba.printerhubpro.core.DeviceOverrides.hiddenFromPrinterLists(it) }
            .map { PrintDecisionInputs.snapshot(it, nowMs) }
            .filter { it.printerId == cp.printerId || it.reachable == true }
        // 50.45: the printer he picked goes to the planner, which may then target only that printer. Every candidate
        // is still passed in, the original included: its own failure belongs in the reasons beside the refusal, so
        // the card can tell him both why the first printer stopped and what happened to the one he picked.
        // 34.14: evidence collection and planning are one call, so the intake's sources and gaps reach the plan.
        val plan = com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.planFromJournal(
            jobId = originalKey,
            needs = needs,
            progress = progress,
            originalPrinterId = cp.printerId,
            candidates = candidates,
            policy = policy,
            nowMs = nowMs,
            preferredPrinterId = preferredTargetPrinterId
        )
        // 50.45: one line per plan built, under this job's trace, so the record shows what he was shown and which
        // part of the app decided each reason.
        val built = com.mtolba.printerhubpro.printing.RecoveryDecisionRecord.planBuilt(plan)
        DiagnosticsEngine.log(originalKey, "recovery", built.message, built.data)
        return plan
    }

    /**
     * 36.4: the CanonicalPrintPlan for only the units the plan says missed the paper, on the plan's target printer.
     * Failure codes (Result.failure(RecoveryPartRefused)): NO_TARGET_PRINTER, NOTHING_TO_SEND, TARGET_PRINTER_NOT_FOUND,
     * NO_SOURCE_RECORDED (the job was not read from one plain file, or ran before sources were kept),
     * SOURCE_FILE_GONE, NOT_EXPRESSIBLE (the units are not the same pages in every copy), PREPARE_FAILED.
     * The part is printed with the target printer's saved defaults, not the original job's settings (the original's
     * are not kept in a form a plan can use), and startRecoveryPart still needs the user's approval. Written, not
     * compiled, not run.
     */
    suspend fun partPlanFor(
        originalKey: String,
        plan: com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan,
        /**
         * 50.45: which units this part sends. The default is the safe remainder; the resend-unconfirmed path passes
         * the units the printer never confirmed instead, and nothing else may.
         */
        units: List<com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.UnitKey> = plan.toResend
    ): Result<CanonicalPrintPlan> {
        val targetId = plan.targetPrinterId
        if (targetId.isNullOrBlank()) return Result.failure(RecoveryPartRefused("NO_TARGET_PRINTER", "The plan has no printer to continue on."))
        if (plan.jobId != originalKey) return Result.failure(RecoveryPartRefused("PLAN_FOR_ANOTHER_JOB", "The recovery plan was made for a different job."))
        // The wall, not the caller's promise: an empty list sends nothing at all. It never falls back to the safe
        // remainder, because that would resend pages the user did not approve.
        if (units.isEmpty()) return Result.failure(RecoveryPartRefused("NOTHING_TO_SEND", "No unit was named to send, so nothing was sent."))
        val printer = printerDao.getAllOnce().firstOrNull { it.id == targetId }
            ?: return Result.failure(RecoveryPartRefused("TARGET_PRINTER_NOT_FOUND", "The printer the plan chose is not saved on this phone."))
        val source = recoverySources.get(originalKey)
            ?: return Result.failure(RecoveryPartRefused("NO_SOURCE_RECORDED", "The document of this job was not kept, so the missing pages cannot be rebuilt."))
        val file = File(source.path)
        if (!file.exists()) return Result.failure(RecoveryPartRefused("SOURCE_FILE_GONE", "The original file is no longer on this phone."))
        val shape = com.mtolba.printerhubpro.printing.RecoveryPartShape.of(units)
            ?: return Result.failure(RecoveryPartRefused("NOT_EXPRESSIBLE", "The missing pages are not the same in every copy, so they cannot be sent as one job."))
        val selection = runCatching { buildPreparedSelectionForSubmit(file, shape.rangeText) }
            .getOrElse { return Result.failure(RecoveryPartRefused("PREPARE_FAILED", it.message ?: "The pages could not be prepared.")) }
        return runCatching {
            val payload = printer.buildPayload(copies = shape.copies).withSafeCopies().copy(
                requestTraceId = nextSubmissionId("RECOVERY_PART")
            )
            buildCanonicalPrintPlan(
                printer = printer,
                selectedProtocol = safeProtocol(printer.defaultProtocol),
                requestedPayload = payload,
                executionPath = PrintExecutionPath.DIRECT_BACKEND,
                sourceUris = listOf(Uri.fromFile(file)),
                selectedPages = emptySet(),
                totalPages = selection.preparedFile.pageCount ?: 0,
                pageRangeText = selection.normalizedPageRange,
                preparedDocuments = listOf(
                    CanonicalPreparedDocument.fromPreparedFile(
                        selection.preparedFile,
                        fromPageFiltering = selection.cleanupTemp != null
                    )
                )
            )
        }.fold({ Result.success(it) }, { Result.failure(RecoveryPartRefused("PREPARE_FAILED", it.message ?: "The plan could not be built.")) })
    }

    /** What recoveryPlanFor could not read, in the user's terms (for the approval screen). Empty list = nothing missing. */
    fun recoveryEvidenceGaps(originalKey: String): List<String> {
        val progress = jobJournal.get(originalKey)?.progress ?: return listOf("The job is not in the journal.")
        return com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.collectEvidence(
            progress.copies, progress.pagesPerCopy, progress.lastSubmittedUnit, progress.lastAcceptedUnit,
            progress.lastConfirmedUnit, null, originalKey
        ).gaps
    }

    /**
     * Spec §31: re-check a tray the user picked by hand against the job before sending, and offer a
     * monochrome fallback when a colour supply is low and black is fine. Read-only.
     */
    suspend fun verifyTrayForJob(
        printerId: String,
        trayId: String?,
        needs: JobNeeds
    ): Pair<TrayVerification, Reason?> {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId }
            ?: return PaperSelectionGuard.verifyManualTray(needs, null) to null
        val snapshot = PrintDecisionInputs.snapshot(printer)
        val tray = snapshot.trays.firstOrNull { it.id == trayId }
        val verification = PaperSelectionGuard.verifyManualTray(needs, tray)
        val mono = PaperSelectionGuard.suggestMonochrome(
            needs, snapshot, printDecisionPolicy.lowSupplyThresholdPercent
        )
        return verification to mono
    }

    // Spec §29: decision trail. The row keeps the inputs the decision was built on, so a job's reasoning
    // survives the process. The only write after the insert is submissionKey going from NULL to a value,
    // once, when the submission it belongs to really goes out. Nothing else is updated, nothing is deleted.
    private val printDecisionDao = db.printDecisionDao()

    /**
     * Spec §30.2: the decisions this process showed, so the send path can check one again before
     * the pages go out. Memory only, keyed by the decision record written when it was shown -
     * see [ShownDecisionRegistry] for why the object and not the JSON.
     */
    private val shownDecisions = ShownDecisionRegistry()

    suspend fun recordPrintDecision(
        needs: JobNeeds,
        printerIds: List<String>? = null,
        submissionKey: String? = null,
        /** Row 50.25: the page range the job will carry, and the blank pages the scan found. */
        pageRange: String? = null,
        blankPages: List<Int>? = null
    ): PrintDecisionRecordEntity {
        val planned = planPrintTarget(needs, printerIds)
        val decision = planned.plan.decision
        val record = PrintDecisionRecordEntity(
            id = java.util.UUID.randomUUID().toString(),
            // 38.15: never coerced. No printer chosen stays null; a chosen printer keeps its own id.
            printerId = decision.chosenPrinterId,
            printerName = decision.chosenPrinterName.orEmpty(),
            createdAt = System.currentTimeMillis(),
            submissionKey = submissionKey?.takeIf { it.isNotBlank() },
            needsJson = decisionNeedsJson(RecordedJobNeeds.from(needs)),
            // 29.11: the capability set the decision rested on - the chosen printer's stored capabilities at
            // the moment of the decision, read here because the record is a snapshot. A failed read records
            // nothing rather than failing the print (bookkeeping never costs a print), and a blank blob stays
            // null: unknown, not "no capabilities".
            decisionJson = decisionJson(
                decision,
                decision.chosenPrinterId?.let { id ->
                    runCatching { printerDao.getById(id)?.capabilitiesJson }.getOrNull()
                },
                pageRange = pageRange,
                blankPages = blankPages
            ),
            confidence = decision.confidence.name
        )
        printDecisionDao.insert(record)
        // 33.6: the automatic decision is written to the audit trail. Bookkeeping never costs a print.
        runCatching {
            queueAuditStore.append(listOf(com.mtolba.printerhubpro.printing.QueueAudit.decision(record.createdAt, record.id, planned.plan)))
        }
        // 30.10: keep what was on screen so the send path can compare it with a fresh decision.
        // The record is the durable trail; this is the object compare() needs.
        shownDecisions.remember(record.id, needs, decision)
        return record
    }

    suspend fun printDecisionHistory(
        limit: Int = 50,
        printerId: String? = null
    ): List<PrintDecisionRecordEntity> {
        val safeLimit = limit.coerceIn(1, 200)
        return if (printerId.isNullOrBlank()) printDecisionDao.recent(safeLimit)
        else printDecisionDao.forPrinter(printerId, safeLimit)
    }

    /**
     * 7f: links the decision the user approved to the submission that actually goes out.
     *
     * Update only. It never inserts a decision: when nothing recorded matches, the print still goes ahead,
     * nothing is written, and this reports false. Bookkeeping never costs a print, so a stamp failure is
     * logged and swallowed for the same reason.
     *
     * What the stamp means: submitted, not printed. It is written once the job has passed preflight and is
     * being handed to the transport, so a job the printer later rejects still carries the decision it was
     * approved under. It is not a record of ink on paper.
     *
     * 7f9: three cases, in order.
     *  - This submission is already linked: return true and write nothing, so a retry cannot stamp a second
     *    decision.
     *  - The caller names its decision ([decisionId]): stamp that exact row. If the row is already linked
     *    elsewhere, nothing is guessed in its place.
     *  - The caller cannot say: guess from the newest unsubmitted decision for this printer, refusing
     *    anything older than [DecisionStamp.MAX_GUESS_AGE_MS] and logging that the link was a guess.
     *
     * Cancellation is not bookkeeping: a cancelled or interrupted print rethrows here rather than being
     * reported as "stamp failed", so the caller's scope stays cancelled.
     *
     * @return true when a recorded decision is linked to this submission.
     */
    suspend fun stampPrintDecisionSubmission(
        submissionKey: String,
        printerId: String,
        decisionId: String? = null
    ): Boolean {
        if (submissionKey.isBlank() || printerId.isBlank()) return false
        return try {
            val alreadyLinked = printDecisionDao.findBySubmissionKey(submissionKey)
            if (alreadyLinked != null) {
                android.util.Log.i(
                    "PrinterRepository",
                    "print decision stamp: submission already linked to decision ${alreadyLinked.id}; " +
                        "nothing written"
                )
                true
            } else if (!decisionId.isNullOrBlank()) {
                stampKnownDecision(decisionId, submissionKey)
            } else {
                stampByGuess(submissionKey, printerId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (interrupted: InterruptedException) {
            throw interrupted
        } catch (t: Throwable) {
            android.util.Log.w("PrinterRepository", "print decision stamp failed; printing anyway", t)
            false
        }
    }

    /**
     * 7f9: stamps the decision the caller named. The `IS NULL` guard still applies: a decision already
     * linked to another submission is left alone, and nothing is guessed in its place, because a wrong
     * link is worse than no link.
     */
    private suspend fun stampKnownDecision(decisionId: String, submissionKey: String): Boolean {
        val rows = printDecisionDao.stampSubmissionKey(decisionId, submissionKey)
        if (rows > 0) {
            android.util.Log.i(
                "PrinterRepository",
                "print decision stamp: decision $decisionId linked to this submission"
            )
            return true
        }
        android.util.Log.i(
            "PrinterRepository",
            "print decision stamp: decision $decisionId is already linked or no longer exists; " +
                "nothing guessed"
        )
        return false
    }

    /**
     * 7f9: the fallback for a caller that cannot name its decision. Bounded by the age cap in
     * [DecisionStamp.choose], so an old decision is never linked to a new print. Retried once with the next
     * candidate, because two prints of the same document can race for the same newest row.
     */
    private suspend fun stampByGuess(submissionKey: String, printerId: String): Boolean {
        repeat(2) { attempt ->
            val candidates = printDecisionDao.unstampedForPrinter(printerId).map {
                DecisionStamp.Candidate(
                    id = it.id,
                    printerId = it.printerId,
                    submissionKey = it.submissionKey,
                    createdAt = it.createdAt
                )
            }
            val choice = DecisionStamp.choose(
                candidates = candidates,
                submissionKey = submissionKey,
                printerId = printerId,
                nowMs = System.currentTimeMillis()
            )
            if (choice == null) {
                android.util.Log.i(
                    "PrinterRepository",
                    "print decision stamp: no unsubmitted decision from the last " +
                        "${DecisionStamp.MAX_GUESS_AGE_MS / 60000} minutes for printer=$printerId; " +
                        "printing anyway, nothing recorded for this submission"
                )
                return false
            }
            val rows = printDecisionDao.stampSubmissionKey(choice.id, submissionKey)
            if (rows > 0) {
                android.util.Log.i(
                    "PrinterRepository",
                    "print decision stamp: decision ${choice.id} linked to this submission" +
                        if (choice.guessed) " (guessed: newest unsubmitted decision for this printer)" else ""
                )
                return true
            }
            android.util.Log.i(
                "PrinterRepository",
                "print decision stamp: decision ${choice.id} was linked by another submission meanwhile; " +
                    "retrying with the next candidate (${attempt + 1}/2)"
            )
        }
        return false
    }

    /**
     * The decision record's copy of the job's needs.
     *
     * Written by the same writer the checkpoint uses ([writeNeeds]) from the same type
     * ([RecordedJobNeeds]), so the two records cannot describe one job with two different shapes: a
     * field absent here is a field nobody decided, and it reads back as unknown on both sides.
     *
     * A [JobNeeds] is a decided value at this point - [decidePrintTarget] is computed from it - so
     * every field is recorded as it stands rather than re-derived.
     */
    private fun decisionNeedsJson(needs: RecordedJobNeeds): String = writeNeeds(needs).toString()

    private fun decisionJson(
        decision: PrintDecision,
        capabilitiesAtDecision: String?,
        pageRange: String? = null,
        blankPages: List<Int>? = null
    ): String = com.mtolba.printerhubpro.printing.PrintDecisionRecordRows
        .decisionJson(decision, capabilitiesAtDecision, pageRange, blankPages)

    // Spec 43: secure-print PIN / hold-until per request trace id. Memory only by design.
    private val securePrintStore = SecurePrintStore()

    /**
     * Register a PIN and/or hold-until for the print whose payload carries [requestTraceId].
     * Call before submitting. Returns false (nothing stored) if the values are invalid.
     * Only the IPP path sends these; other protocols ignore them (see README).
     */
    /**
     * Returns null on success or an error code: SECURE_PRINT_REQUIRES_IPP (any protocol other
     * than IPP chosen: RAW/LPD/AUTO cannot carry the PIN) or INVALID_PIN_OR_HOLD.
     *
     * 51.87: [holdRequested] is the intent, not the values. A caller that knows the person asked for a
     * held job must pass it even when no PIN or hold token survived, because the submit gate can only
     * refuse what it was told about: without it, a refused or still-undecided hold reaches the printer
     * as an ordinary print. The intent is recorded before the values are judged, so invalid values
     * still leave a trace id that cannot be sent.
     *
     * SECURE_PRINT_REGISTRY_FULL means the intent could not be recorded: every slot holds another
     * outstanding request, and the store does not evict one to make room because that would forget a
     * live hold. The job must not be submitted - the answer is not a silent ordinary print.
     */
    fun setSecurePrint(
        requestTraceId: String,
        pin: String,
        holdUntil: String = "",
        protocol: PrinterProtocol = PrinterProtocol.AUTO,
        holdRequested: Boolean = false
    ): String? {
        if (holdRequested && !securePrintStore.declareHold(requestTraceId)) return "SECURE_PRINT_REGISTRY_FULL"
        if (pin.isNotEmpty() && protocol != PrinterProtocol.IPP) return "SECURE_PRINT_REQUIRES_IPP"
        if (!securePrintStore.wasRequested(requestTraceId) && securePrintStore.isFull()) {
            return "SECURE_PRINT_REGISTRY_FULL"
        }
        return if (securePrintStore.put(requestTraceId, pin, holdUntil)) null else "INVALID_PIN_OR_HOLD"
    }

    fun clearSecurePrint(requestTraceId: String) = securePrintStore.clear(requestTraceId)

    // 43.2/43.5: job-account-id / job-accounting-user-id per request trace id. Memory only.
    private val jobAccountingStore = com.mtolba.printerhubpro.printing.JobAccountingStore()

    /**
     * Registers the account fields for the print whose payload carries [requestTraceId]. Call before submitting.
     * Returns null when stored, otherwise a code: ACCOUNT_ID_INVALID, ACCOUNTING_USER_ID_INVALID, PRINTER_NOT_FOUND,
     * ACCOUNTING_NOT_DECLARED (the printer did not say it supports both fields, so nothing would be sent and the job
     * must not be described as accounted). Only the IPP path sends them. Values are never logged.
     * Written, not compiled, not run.
     */
    suspend fun setJobAccounting(requestTraceId: String, printerId: String, accountId: String, accountingUserId: String): String? {
        jobAccountingStore.validate(accountId, accountingUserId)?.let { return it }
        val printer = printerDao.getById(printerId) ?: return "PRINTER_NOT_FOUND"
        val endpoint = resolveIppEndpointConfig(printer) ?: return "ACCOUNTING_NOT_DECLARED"
        val allowSelfSignedTls = runCatching {
            runBlocking { settingsStore.settings.first().ippAllowSelfSignedTls }
        }.getOrDefault(false)
        val traceId = nextSubmissionId("IPP_ACCOUNTING_CAPS")
        val declared = runCatching {
            val result = runIppOperationWithEndpointFallback(
                printer = printer,
                endpoint = endpoint,
                operationName = "Get-Printer-Attributes",
                timeoutMs = 4000,
                bridgeFailureClassification = baseIppClassification(endpoint),
                traceRequestId = traceId,
                allowSelfSignedTls = allowSelfSignedTls
            ) { rustEndpoint, timeout ->
                RustNetBridge.ippGetPrinterAttributes(endpoint = rustEndpoint, timeoutMs = timeout, requestTraceId = traceId)
            }
            if (!result.ok) null
            else com.mtolba.printerhubpro.network.ReleaseCapabilities.from(result.attributes.map { it.name to it.value })
        }.getOrNull()
        if (declared == null || !declared.accounting) return "ACCOUNTING_NOT_DECLARED"
        return if (jobAccountingStore.put(requestTraceId, accountId, accountingUserId)) null else "ACCOUNT_ID_INVALID"
    }

    fun clearJobAccounting(requestTraceId: String) = jobAccountingStore.clear(requestTraceId)
    // Interrupted-send choice (user decision): until the UI shows the dialog, the legacy
    // "first press refused, second press sends" behaviour stays. The bridge flips this to true
    // when the dialog exists; then only resolveInterruptedSend re-arms a key.
    @Volatile private var interruptedSendDialogAvailable = false
    fun setInterruptedSendDialogAvailable(available: Boolean) { interruptedSendDialogAvailable = available }
    fun pendingInterruptedSends(): List<JobCheckpoint> = jobJournal.pendingUserDecisions()

    /**
     * 36.4: every recorded part of the job journaled under [submissionKey], or null when that job was
     * not split across printers. Nothing is inferred: the group key comes from the job's own
     * checkpoint, and a checkpoint with no group key is a job that ran on one printer.
     */
    /**
     * 34.2: the journal's own entry for [submissionKey], read-only, for a screen that follows the job it
     * just sent. Null when the journal holds nothing under that key: absent is not a stage.
     */
    fun journalEntry(submissionKey: String): JobCheckpoint? =
        if (submissionKey.isBlank()) null else jobJournal.newest(submissionKey)

    fun jobGroupStatus(submissionKey: String): GroupStatus? {
        val checkpoint = jobJournal.get(submissionKey) ?: return null
        val groupKey = checkpoint.groupKey?.takeIf { it.isNotBlank() } ?: return null
        return jobJournal.groupStatus(groupKey)
    }

    /**
     * Spec 7.3: what the app changed in the stored defaults for the job [jobId], because the printer
     * does not list them. Per job: the adjustments travel with the payload and are written on the job row.
     * Empty = the job was built with no change. null = no such job, or a job from before v18 that never
     * recorded it. Note: a job built from a canonical plan records only what this layer changed (nothing).
     */
    suspend fun presetAdjustmentsForJob(jobId: String): List<PresetAdjustment>? =
        PresetAdjustmentsCodec.fromJson(jobDao.getById(jobId)?.presetAdjustmentsJson)

    /**
     * Spec 7.3: the violations [JobSettingsValidator] would raise at send time for [printerId] and
     * [settings], without sending. Same limits path as the send guard ([JobSettingLimits.fromCapabilities]
     * over the stored capabilities), so the answer here is the answer the send would give.
     */
    suspend fun checkJobSettings(printerId: String, settings: JobSettingsRequest): JobSettingsCheck {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId }
            ?: return JobSettingsCheck.PrinterUnknown
        val limits = JobSettingLimits.fromPrinterReport(
            capabilitiesJson = printer.capabilitiesJson,
            paperSizes = printer.supportedPaperSizes,
            paperSources = printer.supportedPaperSources,
            colorModes = printer.supportedColorModes,
            duplexModes = printer.supportedDuplexModes,
            qualities = printer.supportedQualities,
            mediaTypes = printer.supportedMediaTypes
        )
        if (!limits.hasAnyLimit) return JobSettingsCheck.NoLimitsReported
        return JobSettingsCheck.Checked(JobSettingsValidator.validate(settings, limits))
    }

    /**
     * Spec 34: what the app can say at start about the jobs that were in flight, in the four terms a
     * person needs - which job, on which printer, how much the printer confirmed, how much may already
     * be on paper.
     *
     * This is the recovered list, not every checkpoint the journal holds: a checkpoint from an earlier
     * run that is still waiting for a decision is [pendingInterruptedSends]'s business, and mixing the
     * two would report an old decision as a fresh interruption. A job whose plan was never recorded
     * comes back unmeasured rather than as zero, because "we cannot tell you" and "nothing printed"
     * are different answers and only one of them is true.
     *
     * Read-only: it reports, it resumes nothing, and it decides nothing.
     */
    fun interruptedAtStart(nowMs: Long = System.currentTimeMillis()): PrintRecoveryOnStart.Report =
        PrintRecoveryOnStart.report(recoveredAtStart, nowMs, jobJournal::partsOf)
    fun resolveInterruptedSend(submissionKey: String, choice: InterruptedChoice): Boolean =
        jobJournal.resolveInterrupted(submissionKey, choice)
    private val pipelineLogTag = "PrintPipeline"
    private val nativeIppGuardLock = Any()

    /**
     * Resend confirmations: submission key -> expiry (epoch millis). [confirmUncertainResend] is the
     * ONLY writer, called from the user's tap on the "may already have printed" refusal. Nothing in
     * this class calls it, so no retry loop or fallback can set the flag. [consumeConfirmedResend]
     * removes the entry, so a confirmation is good for one send only.
     */
    private val confirmedResends = ConcurrentHashMap<String, Long>()

    /** The user, told the earlier job may have printed, chose to send again. Valid for 60 s, once. */
    fun confirmUncertainResend(submissionKey: String) {
        if (submissionKey.isBlank()) return
        confirmedResends[submissionKey] = System.currentTimeMillis() + CONFIRMED_RESEND_TTL_MS
    }

    /** Whether a confirmed resend is pending for [submissionKey], without consuming it. */
    internal fun hasConfirmedResend(submissionKey: String, now: Long = System.currentTimeMillis()): Boolean {
        if (submissionKey.isBlank()) return false
        val expiresAt = confirmedResends[submissionKey] ?: return false
        return expiresAt >= now
    }

    internal fun consumeConfirmedResend(submissionKey: String, now: Long = System.currentTimeMillis()): Boolean {
        if (submissionKey.isBlank()) return false
        val expiresAt = confirmedResends.remove(submissionKey) ?: return false
        return expiresAt >= now
    }
    private val activeNativeIppSubmissionKeys = mutableSetOf<String>()
    private val recentNativeIppSuccessAt = linkedMapOf<String, Long>()
    private val nativeIppDuplicateWindowMs = 7000L
    private val printJobInvocationCountByTrace = linkedMapOf<String, Int>()
    // Discovery-history dedupe: one discovery_history row per printerId per window,
    // combining an in-memory map with the last row persisted in discovery_history.
    private val discoveryRecordLock = Any()
    private val recentDiscoveryRecordAtByPrinterId = linkedMapOf<String, Long>()
    private val maxStoredRecentDiscoveryKeys = 200

    // I-6 (spec §21): per-printer last-notified alert state so a degraded state that
    // persists across monitor cycles never re-notifies (transitions only, never spam).
    private val alertStateLock = Any()
    private val lastNotifiedAlertStateByPrinterId = linkedMapOf<String, PrinterAlertState>()
    private val maxStoredRecentAlertKeys = 200

    // IPP job tracking: submissionId -> printer-side job facts captured at Print-Job acceptance.
    // Powers real Get-Job-Attributes polling in reconcileLiveJobs; entries are pruned when jobs
    // reach a terminal state or polling is exhausted. Not persisted across process death.
    private data class IppJobTrackingInfo(
        val jobId: Int,
        /**
         * 34.1: the submission key this job was journaled under (buildSubmissionKey), carried here because the
         * poll runs from the live-status service with only the job row, and the journal is keyed by the submission
         * key. Empty for a record built before this field existed; a blank key writes no journal state.
         */
        val submissionKey: String = "",
        val fallbackJobIds: List<Int> = emptyList(),
        val host: String,
        val resolvedIp: String,
        val port: Int,
        val path: String,
        val serviceType: String,
        val protocolHint: String,
        val allowSelfSignedTls: Boolean,
        val pageCount: Int,
        val copies: Int,
        val submittedAtMs: Long,
        var lastJobState: Int = -1,
        var consecutiveFailures: Int = 0,
        var notFoundStreak: Int = 0,
        var nextPollAtMs: Long = 0L,
        var pollsCompleted: Int = 0
    )

    // Seam only, no behaviour change: cancelJob's IPP Cancel-Job goes through this, and production keeps the
    // native call. A test replaces it to answer cancelJob with a printer result of its choosing.
    internal var ippCancelCall: (RustNetBridge.IppEndpoint, Int, String, Int, String) -> RustNetBridge.IppOperationResult =
        { endpoint, jobId, message, timeoutMs, requestTraceId ->
            RustNetBridge.ippCancelJob(
                endpoint = endpoint,
                jobId = jobId,
                message = message,
                timeoutMs = timeoutMs,
                requestTraceId = requestTraceId
            )
        }

    // Seam only, no behaviour change: the printer's own held queue is read and released through
    // these, and production keeps the native calls. A test replaces one to answer with a Get-Jobs
    // reply of its choosing.
    internal var ippHeldJobsCall: (RustNetBridge.IppEndpoint, Int, String) -> RustNetBridge.HeldJobsResult =
        { endpoint, timeoutMs, requestTraceId ->
            RustNetBridge.ippGetHeldJobs(
                endpoint = endpoint,
                timeoutMs = timeoutMs,
                requestTraceId = requestTraceId
            )
        }

    internal var ippReleaseJobCall:
        (RustNetBridge.IppEndpoint, Int, String, Int, String) -> RustNetBridge.IppOperationResult =
        { endpoint, jobId, jobPassword, timeoutMs, requestTraceId ->
            RustNetBridge.ippReleaseJob(
                endpoint = endpoint,
                jobId = jobId,
                jobPassword = jobPassword,
                timeoutMs = timeoutMs,
                requestTraceId = requestTraceId
            )
        }

    // Seam only, no behaviour change: the Get-Job-Attributes poll goes through this, and production keeps
    // the native call. A test replaces it to answer the poll with a printer state of its choosing, which is
    // what makes the journal's PRINTING and COMPLETED-CONFIRMED reachable without a printer on the wire.
    internal var ippGetJobAttributesCall:
        (RustNetBridge.IppEndpoint, Int, Int, String) -> RustNetBridge.IppOperationResult =
        { endpoint, jobId, timeoutMs, requestTraceId ->
            RustNetBridge.ippGetJobAttributes(
                endpoint = endpoint,
                jobId = jobId,
                timeoutMs = timeoutMs,
                requestTraceId = requestTraceId
            )
        }

    // The IPP job tracking records are process-wide, not per repository instance, and that is the fix for
    // gate run 48253756875: the send wrote its record on the activity's repository while the poll runs in
    // LiveStatusMonitorService's own repository, so an instance-scoped map meant the poll could never see
    // the record. The journal said acceptedAs=100, the device answered job=100:completed for 137 polls, and
    // the app's own record stayed ACCEPTED. See the companion object above.
    private val ippPollIntervalActiveMs = 8_000L
    private val ippPollIntervalFailureMs = 15_000L
    private val ippPollMaxConsecutiveFailures = 8
    private val ippPollGiveUpAgeMs = 30 * 60_000L

    // Cold-start: maintenance work (DataStore read, DB purge/prune, optional
    // web-service start) used to runBlocking on the MAIN thread inside init,
    // before the first frame. It now runs on a background coroutine in the
    // same order; the repository is fully functional immediately after
    // construction — consumers read the live `settings` Flow as before, and
    // the local web service starts a moment later on IO instead of blocking
    // app startup. Declared before init so the scope exists when init runs.
    private val initScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The cold-start pass, kept as a handle so a caller that has to see the repository *after* it
     * (a test seeding rows and reading them back, anything that must not race the purge) can wait
     * for it. Nothing in production awaits it: the repository is still functional immediately after
     * construction, exactly as the comment above says.
     */
    private val coldStartPass: Job = initScope.launch {
        runCatching {
            val initialSettings = settingsStore.settings.first()
            purgeUnsupportedCapabilitySnapshots()
            pruneHistoryOlderThan30Days()
            pruneJobsByRetention()
            if (initialSettings.localWebServiceEnabled) {
                startLocalWebService(
                    port = initialSettings.localWebServicePort,
                    requirePairing = initialSettings.localWebServicePairingRequired
                )
            }
        }
    }

    /** Keeps the unified history tables bounded: drops rows older than 30 days (DB v9 tables only). */
    suspend fun pruneHistoryOlderThan30Days() {
        val cutoff = System.currentTimeMillis() - HistoryRecordMapper.HISTORY_RETENTION_MS
        runCatching { historyDao.pruneJobEventsOlderThan(cutoff) }
        runCatching { historyDao.pruneSupplySnapshotsOlderThan(cutoff) }
        runCatching { historyDao.pruneDiagnosticRunsOlderThan(cutoff) }
        runCatching { historyDao.pruneDiscoveryRecordsOlderThan(cutoff) }
    }

    /**
     * 20.2: deletes finished jobs older than the user's retention choice. Returns how many rows went,
     * 0 when retention is "keep everything" (nothing is touched), and -1 when it refused: the delete
     * reported a count that the list of ids it was handed cannot account for, so nothing further is
     * pruned and the caller must not treat it as success.
     */
    suspend fun pruneJobsByRetention(now: Long = System.currentTimeMillis()): Int {
        val days = settingsStore.settings.first().jobRetentionDays
        val cutoff = JobRetentionRules.cutoffMillis(now, days) ?: return 0
        val ids = JobRetentionRules.expiredIds(
            jobDao.getJobAges().map { JobRetentionRules.JobAge(it.id, it.status, it.createdAt) },
            cutoff
        )
        var deleted = 0
        for (slice in ids.chunked(JobRetentionRules.DELETE_SLICE)) {
            val n = jobDao.deleteByIds(slice)
            if (!JobRetentionRules.accounted(slice.size, n)) return -1
            deleted += n
        }
        return deleted
    }

    private fun hasConfirmedCapabilityTruth(printer: PrinterDevice?): Boolean {
        if (printer == null) return false
        return when (parseCapabilityAvailability(printer.capabilityTruth)) {
            CapabilityAvailability.AVAILABLE, CapabilityAvailability.LIMITED -> true
            else -> false
        }
    }

    private fun hasTrustedCapabilitySnapshot(printer: PrinterDevice?): Boolean {
        if (!hasConfirmedCapabilityTruth(printer)) return false
        if (printer == null) return false
        // Trust is the confirmed truth plus some data to trust. lastCapabilitiesSync is deliberately not
        // read here. It records when a live read happened, not whether the truth above was confirmed, and
        // requiring it made this function clear the lists of a row whose truth it had just called confirmed -
        // the opposite of what its name says, and the reason a probed printer could lose its colour list on a
        // cold start. An empty list is "not read", never "none", and a row that carries option data under a
        // confirmed truth is exactly the state production holds after a probe.
        return hasAnyCapabilityData(printer)
    }

    private fun hasAnyCapabilityData(printer: PrinterDevice): Boolean {
        return printer.supportedPaperSources.isNotBlank() ||
            printer.supportedPaperSizes.isNotBlank() ||
            printer.supportedQualities.isNotBlank() ||
            printer.supportedColorModes.isNotBlank() ||
            printer.supportedDuplexModes.isNotBlank() ||
            printer.supportedResolutions.isNotBlank() ||
            printer.supportedMediaTypes.isNotBlank() ||
            printer.capabilitiesJson.isNotBlank()
    }

    private fun normalizeCapabilitiesFromJson(printer: PrinterDevice): PrinterDevice {
        val truth = parseCapabilityAvailability(printer.capabilityTruth)
        val shouldReadJson =
            truth == CapabilityAvailability.AVAILABLE || truth == CapabilityAvailability.LIMITED
        if (!shouldReadJson || printer.capabilitiesJson.isBlank()) return printer

        val obj = runCatching { JSONObject(printer.capabilitiesJson) }.getOrNull() ?: return printer

        fun jsonValues(vararg keys: String): List<String> {
            val items = linkedSetOf<String>()
            keys.forEach { key ->
                when (val raw = obj.opt(key)) {
                    is JSONArray -> {
                        for (index in 0 until raw.length()) {
                            raw.optString(index).trim().takeIf { it.isNotBlank() }?.let { items += it }
                        }
                    }
                    is String -> {
                        raw.split(',').map { it.trim() }.filter { it.isNotBlank() }.forEach { items += it }
                    }
                }
            }
            return items.toList()
        }

        fun normalizePaperSource(token: String): String? {
            val t = token.trim().lowercase(Locale.US)
            return when {
                t.isBlank() -> null
                t in setOf("auto", "automatic", "default") -> PaperSource.AUTO.name
                t.contains("tray-1") || t.contains("tray1") || t.contains("main") || t.contains("upper") -> PaperSource.TRAY1.name
                t.contains("tray-2") || t.contains("tray2") || t.contains("lower") || t.contains("secondary") -> PaperSource.TRAY2.name
                // 6.16: a manual feed normalises to its own name, not to MP. This is the stored
                // supportedPaperSources list the setup screen falls back to, so folding it here
                // would put the multipurpose tray back in front of the user on the next open.
                t.contains("manual") -> PaperSource.MANUAL.name
                t.contains("mp") || t.contains("bypass") || t.contains("multi-purpose") -> PaperSource.MP.name
                else -> null
            }
        }

        fun normalizePaperSize(token: String): String? {
            val t = token.trim().lowercase(Locale.US)
            return when {
                t.isBlank() -> null
                t.contains("a4") || t.contains("iso_a4") -> PaperSize.A4.name
                t.contains("letter") || t.contains("na_letter") -> PaperSize.LETTER.name
                t.contains("legal") || t.contains("na_legal") -> PaperSize.LEGAL.name
                t.contains("a5") || t.contains("iso_a5") -> PaperSize.A5.name
                else -> null
            }
        }

        fun normalizeQuality(token: String): String? {
            val t = token.trim().lowercase(Locale.US)
            return when {
                t.isBlank() -> null
                t.contains("draft") || t == "3" -> PrintQuality.DRAFT.name
                t.contains("high") || t.contains("best") || t.contains("1200") || t == "5" -> PrintQuality.HIGH.name
                t.contains("normal") || t.contains("standard") || t.contains("600") || t == "4" -> PrintQuality.NORMAL.name
                else -> null
            }
        }

        fun normalizeColor(token: String): String? {
            val t = token.trim().lowercase(Locale.US)
            return when {
                t.isBlank() -> null
                t.contains("mono") || t.contains("grayscale") || t.contains("black") -> ColorMode.MONO.name
                t.contains("color") -> ColorMode.COLOR.name
                t.contains("auto") || t.contains("default") -> ColorMode.AUTO.name
                else -> null
            }
        }

        fun normalizeDuplex(token: String): String? {
            val t = token.trim().lowercase(Locale.US)
            return when {
                t.isBlank() -> null
                t.contains("one-sided") || t.contains("simplex") || t.contains("off") -> DuplexMode.SIMPLEX.name
                t.contains("two-sided-long-edge") || t.contains("duplex_long") || t.contains("long") -> DuplexMode.DUPLEX_LONG.name
                t.contains("two-sided-short-edge") || t.contains("duplex_short") || t.contains("short") -> DuplexMode.DUPLEX_SHORT.name
                t.contains("auto") || t.contains("default") -> DuplexMode.AUTO.name
                else -> null
            }
        }

        fun normalizeResolution(token: String): String? {
            return token.trim().toIntOrNull()?.takeIf { it > 0 }?.toString()
        }

        val sources = jsonValues("trays", "paperSources", "media-source-supported", "mediaSourceSupported")
            .mapNotNull(::normalizePaperSource)
            .distinct()
        val sizes = jsonValues("paperSizes", "media-supported", "mediaSizes")
            .mapNotNull(::normalizePaperSize)
            .distinct()
        val qualities = jsonValues("qualityModes", "print-quality-supported", "qualities")
            .mapNotNull(::normalizeQuality)
            .distinct()
        val colors = jsonValues("colorModes", "print-color-mode-supported")
            .mapNotNull(::normalizeColor)
            .distinct()
        val duplex = jsonValues("duplexModes", "sides-supported")
            .mapNotNull(::normalizeDuplex)
            .distinct()
        val resolutions = jsonValues("resolutions")
            .mapNotNull(::normalizeResolution)
            .distinct()
        val mediaTypes = jsonValues("mediaTypes", "media-type-supported").distinct()

        return printer.copy(
            // 4: a strictly better read replaces the stored list; a narrower one does not, and an
            // empty one never erases a capability (CapabilityListMerge owns the rule).
            supportedPaperSources = CapabilityListMerge.merge(printer.supportedPaperSources, sources),
            supportedPaperSizes = CapabilityListMerge.merge(printer.supportedPaperSizes, sizes),
            supportedQualities = CapabilityListMerge.merge(printer.supportedQualities, qualities),
            supportedColorModes = CapabilityListMerge.merge(printer.supportedColorModes, colors),
            supportedDuplexModes = CapabilityListMerge.merge(printer.supportedDuplexModes, duplex),
            supportedResolutions = CapabilityListMerge.merge(printer.supportedResolutions, resolutions),
            supportedMediaTypes = CapabilityListMerge.merge(printer.supportedMediaTypes, mediaTypes),
            lastCapabilitiesSync = maxOf(printer.lastCapabilitiesSync, System.currentTimeMillis())
        )
    }

    /**
     * 50.83: only a device that positively said it cannot do this justifies emptying a list.
     *
     * CapabilityAvailability has five values and this used to read only one of them. AVAILABLE and LIMITED
     * are a confirmed answer and were kept. UNSUPPORTED is a confirmed answer too - the device said no - and
     * a list for it is contradicted data, so it goes. UNKNOWN and NOT_REPORTED are the absence of an answer:
     * one means nobody asked, the other means we asked and got nothing back. Emptying a list because a check
     * could not run destroys the best data the app has, and every reader after that sees a printer that can
     * do nothing and says so honestly, about a row the app itself destroyed.
     *
     * The save path shares this function (see savePrinter), which is why the rule belongs here and not only
     * in the cold-start purge.
     */
    private fun PrinterDevice.clearCapabilityOptionSnapshotIfUnsupported(): PrinterDevice {
        if (parseCapabilityAvailability(capabilityTruth) != CapabilityAvailability.UNSUPPORTED) return this
        if (
            supportedPaperSources.isBlank() &&
            supportedPaperSizes.isBlank() &&
            supportedQualities.isBlank() &&
            supportedColorModes.isBlank() &&
            supportedDuplexModes.isBlank() &&
            supportedResolutions.isBlank() &&
            supportedMediaTypes.isBlank()
        ) {
            return this
        }
        return copy(
            supportedPaperSources = "",
            supportedPaperSizes = "",
            supportedQualities = "",
            supportedColorModes = "",
            supportedDuplexModes = "",
            supportedResolutions = "",
            supportedMediaTypes = "",
            lastCapabilitiesSync = 0L
        )
    }

    /**
     * Test seam, and the only caller of the purge outside [init]. The cold-start purge runs on [initScope] a
     * moment after construction, so a test can otherwise only observe it by waiting and hoping - a test that
     * reports which coroutine won instead of what the code does. This runs the purge once and returns when it
     * has finished. Production code never calls it; the init coroutine calls
     * [purgeUnsupportedCapabilitySnapshots] directly.
     */
    internal suspend fun runCapabilityCleanupForTest() = purgeUnsupportedCapabilitySnapshots()

    /**
     * Test seam for 50.84. Production never sets it, and no production path reads it.
     *
     * It simulates exactly one thing: another writer landing on a printer row at the moment the cleanup
     * writes. That is the moment the old whole-row rewrite swallowed the other write, and it cannot be
     * reproduced by racing two coroutines without the test reporting which one won that run instead of what
     * the code does. A test sets this, does its own write inside it, and the cleanup's single UPDATE runs
     * after it. Delete it only together with the test that uses it.
     */
    internal var purgeBetweenReadAndWriteForTest: (suspend () -> Unit)? = null

    /**
     * Waits for the cold-start pass this repository started when it was built. A test that seeds rows
     * and then reads them back has to see the repository after that pass, not during it: the purge
     * runs on a background coroutine, so a seed written while it is in flight can be cleared by it,
     * and the row the test is about to assert on is gone for a reason the test never asked about.
     */
    internal suspend fun awaitColdStartPassForTest() {
        coldStartPass.join()
    }

    /**
     * 50.83 and 50.84 both live here, and the two fixes answer different halves of the same function.
     *
     * 50.83 changed what it may clear: only a row whose device said its capabilities are unsupported. The
     * rule itself is in [clearCapabilityOptionSnapshotIfUnsupported], shared with the save path; this
     * function only decides when the sweep runs.
     *
     * 50.84 changed how it clears. This used to read every printer with getAllOnce, build cleaned copies and
     * write whole rows back with upsertMany - an @Insert(REPLACE) - so any write that landed between the read
     * and the write was reverted without a word. The condition now travels in the UPDATE's WHERE clause and
     * only the seven lists and the sync stamp are written, so there is no gap to interleave in.
     */
    private suspend fun purgeUnsupportedCapabilitySnapshots() {
        // Test seam, and the only reason it exists: a whole-row rewrite reverted a concurrent write, and
        // that can only be shown by making the other write land at a known point. Null in production, and
        // nothing outside a test sets it.
        purgeBetweenReadAndWriteForTest?.invoke()
        val affected = runCatching {
            printerDao.clearOptionSnapshotForTruth(CapabilityAvailability.UNSUPPORTED.name)
        }.getOrElse { error ->
            DiagnosticsEngine.log(
                "CAPABILITY_SANITIZER",
                "repo",
                "capability cleanup failed: " + error.javaClass.simpleName
            )
            return
        }
        if (affected > 0) {
            DiagnosticsEngine.log(
                "CAPABILITY_SANITIZER",
                "repo",
                "cleared capability snapshots the printer reported as unsupported",
                mapOf("affected" to affected.toString())
            )
        }
    }

    private data class IppEndpointConfig(
        val host: String,
        val resolvedIp: String,
        val port: Int,
        val path: String,
        val serviceType: String,
        val protocolHint: String
    )

    private data class IppEndpointCandidate(
        val host: String,
        val source: String
    )

    private data class IppEndpointPlan(
        val discoveredHost: String,
        val discoveredResolvedIp: String,
        val port: Int,
        val path: String,
        val serviceType: String,
        val protocolHint: String,
        val candidates: List<IppEndpointCandidate>,
        val hostnameResolutionFailed: Boolean,
        val hostnameResolutionError: String,
        val hostnameResolvedIp: String
    )

    private data class CopiesSupportInfo(
        val reported: Boolean,
        val supportsRequestedCopies: Boolean,
        val maxSupportedCopies: Int?,
        val rawValues: List<String>
    )

    private fun hasBluetoothPermissions(): Boolean {
        val hasConnect = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        val hasScan = if (Build.VERSION.SDK_INT >= 31) ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED else true
        return hasConnect && hasScan
    }

    private fun hasUsbPermission(printer: PrinterDevice): Boolean {
        val target = extractUsbTarget(printer) ?: return false
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
        val device = manager.deviceList.values.firstOrNull {
            (target.deviceId != null && it.deviceId == target.deviceId) ||
                (it.vendorId == target.vendorId && it.productId == target.productId)
        } ?: return false
        return manager.hasPermission(device)
    }

    suspend fun buildPrinterCardText(printer: PrinterDevice, allJobs: List<PrintJob> = emptyList()): String {
        val successCount = allJobs.count { it.status == JobStatus.SUCCESS.name }
        val failCount = allJobs.count { it.status == JobStatus.FAILED.name }
        return buildString {
            appendLine("TolbaPrint")
            appendLine("Developed by: Abdul-Rahman Tolba Mohamed")
            appendLine("Printer: ${printer.customName.ifBlank { printer.name }}")
            appendLine("IP: ${printer.ip}")
            appendLine("Status: ${printer.status}")
            appendLine("Connection: ${printer.connectionType}")
            appendLine("Discovery Channels: ${printer.discoveryChannels}")
            appendLine("Endpoint: ${printer.connectionAddress.ifBlank { "-" }}")
            appendLine("Type: ${printer.deviceKind}")
            appendLine("Brand/Model: ${listOf(printer.brandHint, printer.modelHint).filter { it.isNotBlank() }.joinToString(" / ").ifBlank { "-" }}")
            appendLine("Host: ${printer.hostName.ifBlank { printer.mdnsName.ifBlank { "-" } }}")
            appendLine("Ports: ${printer.lastOpenPorts.ifBlank { "-" }}")
            appendLine("Endpoint Host/IP: ${printer.endpointHostResolved().ifBlank { "-" }}")
            appendLine("Endpoint Service: ${printer.endpointServiceType.ifBlank { "-" }}")
            appendLine("Endpoint Port: ${printer.endpointPortResolved().takeIf { it > 0 } ?: "-"}")
            appendLine("Endpoint Path: ${printer.endpointPathResolved().ifBlank { "-" }}")
            appendLine("Endpoint Protocol Guess: ${printer.protocolGuessResolved()}")
            appendLine("Endpoint Reachability: ${printer.endpointReachability.ifBlank { "-" }}")
            appendLine("Endpoint Classification: ${printer.endpointClassification.ifBlank { "-" }}")
            appendLine("Endpoint Reason: ${printer.endpointReason.ifBlank { "-" }}")
            appendLine("Truth Reachability: ${printer.reachabilityTruth}")
            appendLine("Truth Online: ${printer.onlineTruth}")
            appendLine("Truth Consumables: ${printer.consumablesTruth}")
            appendLine("Truth Tray: ${printer.trayTruth}")
            appendLine("Truth Paper: ${printer.paperTruth}")
            appendLine("Truth Error: ${printer.errorTruth}")
            appendLine("Truth Capabilities: ${printer.capabilityTruth}")
            appendLine("Capabilities: ${printer.capabilitiesJson.ifBlank { "-" }}")
            appendLine("Media: ${printer.supportedMediaTypes}")
            appendLine("Resolution: ${printer.supportedResolutions}")
            appendLine("Toner: ${printer.tonerStatus}")
            appendLine("Paper: ${printer.paperStatus}")
            appendLine("Ink: ${printer.inkLevelsJson}")
            appendLine("Trays: ${printer.trayStatusJson}")
            appendLine("Recommendation: ${printer.smartRecommendation.ifBlank { "-" }}")
            appendLine("Jobs: success=$successCount failed=$failCount total=${allJobs.size}")
        }
    }

    /**
     * First contact with a printer is the moment the model catalog becomes worth having: the identity index bundled in
     * the APK answers the name offline, and a downloaded catalog answers the rest. Fire and forget - the refresh runs on
     * the holder's own background thread, does nothing unless a download or the 30-day check is due, and never blocks
     * this call, so a printer appears whether or not a catalog is installed or reachable. The print path never calls it.
     */
    private fun requestCatalogRefreshIfDue() {
        runCatching {
            com.mtolba.printerhubpro.core.catalog.OpenPrintingCatalogHolder.refreshInBackground(context)
        }
    }

    /**
     * [claimsCleared] says the incoming row's blank catalog fields are deliberate, because its stale claims were just
     * withdrawn (StaleCatalogClaims.kt). It defaults to the row's own in-memory mark, and a caller that copies the row
     * first has to pass it on, since copy() does not carry that mark.
     */
    suspend fun savePrinter(printer: PrinterDevice, claimsCleared: Boolean = printer.catalogClaimsCleared) {
        val incoming = normalizeCapabilitiesFromJson(printer).clearCapabilityOptionSnapshotIfUnsupported()
        val currentByIp = printerDao.getByIp(printer.ip)?.clearCapabilityOptionSnapshotIfUnsupported()
        val canReuseCurrentCapabilities = hasTrustedCapabilitySnapshot(currentByIp)
        val mergedEndpointHost = printer.endpointHost.ifBlank { currentByIp?.endpointHost.orEmpty() }
            .ifBlank { printer.hostName.ifBlank { currentByIp?.hostName.orEmpty() } }
            .trim()
            .trimEnd('.')
        val mergedEndpointPath = printer.endpointPath.ifBlank { currentByIp?.endpointPath.orEmpty() }
        val mergedEndpointServiceType = listOf(currentByIp?.endpointServiceType.orEmpty(), printer.endpointServiceType)
            .flatMap { it.split('|') }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" | ")
        val mergedEndpointProtocolGuess = printer.endpointProtocolGuess.ifBlank { currentByIp?.endpointProtocolGuess.orEmpty() }
            .ifBlank {
                when {
                    printer.ippSupported || currentByIp?.ippSupported == true -> "IPP"
                    printer.rawSupported || currentByIp?.rawSupported == true -> "RAW"
                    printer.lpdSupported || currentByIp?.lpdSupported == true -> "LPD"
                    else -> "UNKNOWN"
                }
            }
        val mergedEndpointPort = when {
            printer.endpointPort > 0 -> printer.endpointPort
            currentByIp?.endpointPort ?: 0 > 0 -> currentByIp?.endpointPort ?: 0
            mergedEndpointProtocolGuess.equals("IPP", true) || mergedEndpointProtocolGuess.equals("IPPS", true) -> {
                when {
                    printer.ippPort > 0 -> printer.ippPort
                    currentByIp?.ippPort ?: 0 > 0 -> currentByIp?.ippPort ?: 0
                    else -> 631
                }
            }
            mergedEndpointProtocolGuess.equals("RAW", true) -> 9100
            mergedEndpointProtocolGuess.equals("LPD", true) -> 515
            else -> 0
        }
        val mergedEndpointReachability = printer.endpointReachability.ifBlank { currentByIp?.endpointReachability.orEmpty() }
            .ifBlank { if (printer.lastPingOk || currentByIp?.lastPingOk == true) "Reachable" else "Unknown" }
        val mergedEndpointClassification = printer.endpointClassification.ifBlank { currentByIp?.endpointClassification.orEmpty() }
            .ifBlank {
                if (mergedEndpointProtocolGuess.equals("IPP", true) || mergedEndpointProtocolGuess.equals("IPPS", true)) {
                    if (mergedEndpointPort == 631 && isStandardIppPath(mergedEndpointPath)) "StandardIPP" else "CustomIPP"
                } else if (mergedEndpointPort > 0 || mergedEndpointServiceType.isNotBlank()) {
                    "ReachableButUnconfirmed"
                } else {
                    "Unsupported"
                }
            }
        val mergedEndpointReason = printer.endpointReason.ifBlank { currentByIp?.endpointReason.orEmpty() }
            .ifBlank {
                if (mergedEndpointPort > 0 || mergedEndpointServiceType.isNotBlank()) {
                    "Endpoint hint preserved from discovery."
                } else {
                    "No endpoint hint reported."
                }
            }
        val mergedEndpointTxt = listOf(currentByIp?.endpointTxtRecords.orEmpty(), printer.endpointTxtRecords)
            .flatMap { it.split('\n') }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")

        // 51.24 / §51.22: a saved correction is the only thing the engine has to answer for on this
        // path, so it is asked only when there is one, and the stored evidence is carried forward only
        // when there is stored evidence to carry. The engine's answers for the blank inputs are the
        // identity the Kotlin below already assumes, so the stored row is identical either way - the
        // cost of asking was three engine round-trips on every save, including every plain save with no
        // correction and no prior diagnostics.
        //
        // One difference, stated rather than left implicit: skipping the call also skips the
        // engine-not-loaded throw, so a save with blank inputs on a phone where the engine failed to load
        // now carries the fresh value forward silently instead of surfacing a classification that did not
        // run. Nothing is lost - the stored value is the same - and the discovery scan still throws
        // loudly through safeDiscover, which is where a missing engine stays visible.
        val storedKindOverride = currentByIp?.kindOverride.orEmpty().ifBlank { printer.kindOverride }
        val storedKindOverrideAt = maxOf(currentByIp?.kindOverrideAt ?: 0L, printer.kindOverrideAt)
        val previousDiagnosticsJson = currentByIp?.diagnosticsJson.orEmpty()
        val endpointAware = printer.copy(
            endpointHost = mergedEndpointHost,
            endpointPort = mergedEndpointPort,
            endpointPath = mergedEndpointPath,
            endpointServiceType = mergedEndpointServiceType,
            endpointProtocolGuess = mergedEndpointProtocolGuess,
            endpointReachability = mergedEndpointReachability,
            endpointClassification = mergedEndpointClassification,
            endpointReason = mergedEndpointReason,
            endpointTxtRecords = mergedEndpointTxt,
            ippPort = when {
                mergedEndpointPort > 0 && (mergedEndpointProtocolGuess.equals("IPP", true) || mergedEndpointProtocolGuess.equals("IPPS", true)) -> mergedEndpointPort
                printer.ippPort > 0 -> printer.ippPort
                currentByIp?.ippPort ?: 0 > 0 -> currentByIp?.ippPort ?: 631
                else -> 631
            }
        )
        val resolvedIppUrl = endpointAware.resolvedIppUrl()
        // The catalog block is one claim about one model, so it is merged as one: a row the resolver just cleared
        // must not get its stored name, links and image hint back here.
        val claims = mergeCatalogClaims(
            incoming = printer,
            stored = currentByIp,
            cleared = claimsCleared,
            defaultNotes = { buildCompatibilityNotes(printer) },
            defaultRecommendation = { buildSmartRecommendation(printer) }
        )
        val normalized = endpointAware.copy(
            id = currentByIp?.id ?: printer.id,
            ippUrl = printer.ippUrl.ifBlank { resolvedIppUrl }.ifBlank { currentByIp?.ippUrl.orEmpty() },
            webUrl = printer.webUrl.ifBlank { if (printer.webSupported) "http://${printer.ip}" else currentByIp?.webUrl.orEmpty() },
            customName = printer.customName.ifBlank { currentByIp?.customName.orEmpty() },
            connectionType = printer.connectionType.ifBlank { currentByIp?.connectionType ?: deriveConnectionType(printer) },
            rawSupported = printer.rawSupported || currentByIp?.rawSupported == true || mergedEndpointProtocolGuess.equals("RAW", true),
            ippSupported = printer.ippSupported || currentByIp?.ippSupported == true || mergedEndpointProtocolGuess.equals("IPP", true) || mergedEndpointProtocolGuess.equals("IPPS", true),
            lpdSupported = printer.lpdSupported || currentByIp?.lpdSupported == true || mergedEndpointProtocolGuess.equals("LPD", true),
            status = printer.status.ifBlank { currentByIp?.status ?: deriveStatus(printer.lastPingOk, printer.responseTimeMs, printer.lastOpenPorts) },
            // 51.24: the saved correction survives every merge, and it decides the kind.
            kindOverride = currentByIp?.kindOverride.orEmpty().ifBlank { printer.kindOverride },
            kindOverrideAt = maxOf(currentByIp?.kindOverrideAt ?: 0L, printer.kindOverrideAt),
            // 51.24 / §51.22: a saved correction is shown as the correction and its date,
            // never as a machine score that contradicts the band the user chose.
            healthSummary = (
                if (storedKindOverride.isNotBlank()) {
                    DiscoveryFingerprint.correctedSummaryLine(storedKindOverride, storedKindOverrideAt)
                } else {
                    ""
                }
            ).ifBlank { printer.healthSummary.ifBlank { currentByIp?.healthSummary.orEmpty() } },
            deviceKind = (
                if (storedKindOverride.isNotBlank()) {
                    DiscoveryFingerprint.correctionBand(storedKindOverride)?.arabicLabel
                } else {
                    null
                }
            ) ?: printer.deviceKind.ifBlank { currentByIp?.deviceKind ?: deriveDeviceKind(printer) },
            serviceSummary = printer.serviceSummary.ifBlank { currentByIp?.serviceSummary ?: deriveServiceSummary(printer.lastOpenPorts.split(',').mapNotNull { it.trim().toIntOrNull() }) },
            supportedPaperSources = incoming.supportedPaperSources.ifBlank {
                if (canReuseCurrentCapabilities) currentByIp?.supportedPaperSources.orEmpty() else ""
            },
            supportedPaperSizes = incoming.supportedPaperSizes.ifBlank {
                if (canReuseCurrentCapabilities) currentByIp?.supportedPaperSizes.orEmpty() else ""
            },
            supportedQualities = incoming.supportedQualities.ifBlank {
                if (canReuseCurrentCapabilities) currentByIp?.supportedQualities.orEmpty() else ""
            },
            supportedColorModes = incoming.supportedColorModes.ifBlank {
                if (canReuseCurrentCapabilities) currentByIp?.supportedColorModes.orEmpty() else ""
            },
            supportedDuplexModes = incoming.supportedDuplexModes.ifBlank {
                if (canReuseCurrentCapabilities) currentByIp?.supportedDuplexModes.orEmpty() else ""
            },
            supportedResolutions = incoming.supportedResolutions.ifBlank {
                if (canReuseCurrentCapabilities) currentByIp?.supportedResolutions.orEmpty() else ""
            },
            supportedMediaTypes = incoming.supportedMediaTypes.ifBlank {
                if (canReuseCurrentCapabilities) currentByIp?.supportedMediaTypes.orEmpty() else ""
            },
            vendorProfile = printer.vendorProfile.ifBlank { currentByIp?.vendorProfile ?: deriveVendorProfile(printer) },
            modelProfileKey = printer.modelProfileKey.ifBlank { currentByIp?.modelProfileKey.orEmpty() },
            catalogModelName = claims.catalogModelName,
            catalogImageUrl = claims.catalogImageUrl,
            catalogProductUrl = claims.catalogProductUrl,
            catalogDriverUrl = claims.catalogDriverUrl,
            catalogSource = claims.catalogSource,
            catalogResolvedAt = claims.catalogResolvedAt,
            deviceImageHint = claims.deviceImageHint,
            discoveryChannels = printer.discoveryChannels.ifBlank { currentByIp?.discoveryChannels ?: "LAN" },
            connectionAddress = printer.connectionAddress.ifBlank {
                currentByIp?.connectionAddress.orEmpty().ifBlank {
                    if (mergedEndpointHost.isNotBlank() && mergedEndpointPort > 0) {
                        "$mergedEndpointHost:$mergedEndpointPort${mergedEndpointPath.ifBlank { "" }}"
                    } else {
                        ""
                    }
                }
            },
            compatibilityNotes = claims.compatibilityNotes,
            smartRecommendation = claims.smartRecommendation,
            tonerStatus = printer.tonerStatus.ifBlank { currentByIp?.tonerStatus ?: "Unknown" },
            paperStatus = printer.paperStatus.ifBlank { currentByIp?.paperStatus ?: "Unknown" },
            trayStatusJson = printer.trayStatusJson.ifBlank { currentByIp?.trayStatusJson ?: "[]" },
            inkLevelsJson = printer.inkLevelsJson.ifBlank { currentByIp?.inkLevelsJson ?: "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":-1}" },
            reachabilityTruth = printer.reachabilityTruth.ifBlank { currentByIp?.reachabilityTruth ?: mergedEndpointReachability.uppercase(Locale.US) },
            onlineTruth = printer.onlineTruth.ifBlank { currentByIp?.onlineTruth ?: printer.status.ifBlank { "UNKNOWN" } },
            consumablesTruth = printer.consumablesTruth.ifBlank { currentByIp?.consumablesTruth ?: "NOT_REPORTED" },
            trayTruth = printer.trayTruth.ifBlank { currentByIp?.trayTruth ?: "NOT_REPORTED" },
            paperTruth = printer.paperTruth.ifBlank { currentByIp?.paperTruth ?: "NOT_REPORTED" },
            errorTruth = printer.errorTruth.ifBlank { currentByIp?.errorTruth ?: "NOT_REPORTED" },
            capabilityTruth = incoming.capabilityTruth.ifBlank { currentByIp?.capabilityTruth ?: "UNKNOWN" },
            // §51.3: evidence already recorded in this profile keeps the time it was first
            // read, so a later save never presents an old observation as a new one and what
            // is already known is not collected again from scratch. A fresh claim still
            // replaces the stored one; only the read time is carried forward.
            diagnosticsJson = (
                if (previousDiagnosticsJson.isNotBlank()) {
                    DiscoveryFingerprint.carryForwardJson(
                        previousJson = previousDiagnosticsJson,
                        freshJson = printer.diagnosticsJson
                    )
                } else {
                    printer.diagnosticsJson
                }
            ).ifBlank { "{}" },
            jobTrackingJson = printer.jobTrackingJson.ifBlank { currentByIp?.jobTrackingJson ?: "{}" },
            tag = printer.tag.ifBlank { currentByIp?.tag.orEmpty() },
            authUser = printer.authUser.ifBlank { currentByIp?.authUser.orEmpty() },
            authPassword = encryptCredentialForStorage(
                printer.authPassword.ifBlank { currentByIp?.authPassword.orEmpty() }
            ),
            authRequired = printer.authRequired || (currentByIp?.authRequired == true),
            sensitiveLocked = printer.sensitiveLocked || (currentByIp?.sensitiveLocked == true),
            lastSeen = System.currentTimeMillis(),
            isFavorite = printer.isFavorite || (currentByIp?.isFavorite == true),
            isDefault = printer.isDefault || (currentByIp?.isDefault == true),
            ignored = printer.ignored || (currentByIp?.ignored == true),
            notes = printer.notes.ifBlank { currentByIp?.notes.orEmpty() },
            category = printer.category.ifBlank { currentByIp?.category ?: "General" },
            lastSuccessAt = maxOf(printer.lastSuccessAt, currentByIp?.lastSuccessAt ?: 0L),
            lastCapabilitiesSync = maxOf(
                printer.lastCapabilitiesSync,
                currentByIp?.lastCapabilitiesSync ?: 0L,
                if (hasConfirmedCapabilityTruth(incoming) && hasAnyCapabilityData(incoming)) System.currentTimeMillis() else 0L
            )
        )
        val profiled = PrinterProfileEngine.apply(normalized).clearCapabilityOptionSnapshotIfUnsupported()
        if (profiled.isDefault) {
            printerDao.clearDefault()
            settingsStore.update { it.copy(lastPrinterId = profiled.id) }
        }
        printerDao.upsert(profiled)
    }

    suspend fun deletePrinter(id: String) {
        printerDao.deleteById(id)
        // 42.2: the pin belongs to the printer's profile and goes with it.
        tlsPinDao.deleteForPrinter(id)
        TlsPinStore.forgetPrinter(id)
        // 2.6: the independent profile goes with its printer.
        db.printerProfileDao().deleteForPrinter(id)
    }

    // ---- U-1 (spec §7): per-printer presets (bridge savePrinterPreset/deletePrinterPreset/applyPrinterPreset) ----

    /** Stored presets for one printer, ordered by save time (upsert replaces by name). */
    suspend fun printerPresets(printerId: String): List<PrinterPreset> {
        if (printerId.isBlank()) return emptyList()
        return runCatching { printerPresetStore.presetsOnce(printerId) }.getOrDefault(emptyList())
    }

    /** Saves (upserts by name) a preset; returns the resulting list. */
    suspend fun savePrinterPreset(printerId: String, preset: PrinterPreset): List<PrinterPreset> {
        require(printerId.isNotBlank()) { "printerId is required" }
        // The stamp is the printer's own report at save time. A caller-supplied one is not trusted.
        val stamp = printerDao.getAllOnce().firstOrNull { it.id == printerId }?.let { printer ->
            PresetCapabilityStamp.of(
                PrinterCapabilityStrings(
                    paperSources = printer.supportedPaperSources,
                    paperSizes = printer.supportedPaperSizes,
                    colorModes = printer.supportedColorModes,
                    duplexModes = printer.supportedDuplexModes
                )
            )
        } ?: preset.capabilityStamp
        return printerPresetStore.savePreset(printerId, preset.copy(capabilityStamp = stamp))
    }

    /** Deletes a preset by name; returns the remaining list. */
    suspend fun deletePrinterPreset(printerId: String, presetName: String): List<PrinterPreset> {
        require(printerId.isNotBlank()) { "printerId is required" }
        return printerPresetStore.deletePreset(printerId, presetName)
    }

    /**
     * U-1: applies a stored preset to a printer. Blank preset fields fall back to the
     * printer's own stored defaults, then the merged draft runs through the existing
     * [PresetValidator] against the printer's reported capabilities — the same
     * R-PAPER-SIZE/R-SOURCE/R-COLOR/R-DUPLEX/R-UNKNOWN rules the submission path uses.
     * `adjusted` + `adjustments` carry exactly what the validator corrected (with its
     * Arabic reasons); INVALID means corrupt preset data the validator refuses to guess at.
     */
    suspend fun applyPrinterPreset(printerId: String, presetName: String): PrinterPresetApplication {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId }
            ?: return PrinterPresetApplication(
                ok = false, preset = null, adjusted = false,
                adjustments = emptyList(), reasons = emptyList(),
                resolved = null, error = "PRINTER_NOT_FOUND"
            )
        val preset = printerPresets(printerId)
            .firstOrNull { it.name == presetName.trim() }
            ?: return PrinterPresetApplication(
                ok = false, preset = null, adjusted = false,
                adjustments = emptyList(), reasons = emptyList(),
                resolved = null, error = "PRESET_NOT_FOUND"
            )
        val validation = PresetValidator.validate(
            protocol = preset.protocol.ifBlank { printer.defaultProtocol },
            paperSource = preset.paperSource.ifBlank { printer.defaultPaperSource },
            paperSize = preset.paperSize.ifBlank { printer.defaultPaperSize },
            quality = preset.quality.ifBlank { printer.defaultQuality },
            colorMode = preset.colorMode.ifBlank { printer.defaultColorMode },
            duplexMode = preset.duplexMode.ifBlank { printer.defaultDuplexMode },
            // A preset has no margins field. Use the printer's own stored default, as the other
            // blank preset fields do, instead of a literal the printer never reported.
            margins = printer.defaultMargins,
            supportedPaperSources = printer.supportedPaperSources,
            supportedPaperSizes = printer.supportedPaperSizes,
            supportedColorModes = printer.supportedColorModes,
            supportedDuplexModes = printer.supportedDuplexModes
        )
        val adjusted = validation.result == PresetValidationResult.ADJUSTED
        val currentStamp = PresetCapabilityStamp.of(
            PrinterCapabilityStrings(
                paperSources = printer.supportedPaperSources,
                paperSizes = printer.supportedPaperSizes,
                colorModes = printer.supportedColorModes,
                duplexModes = printer.supportedDuplexModes
            )
        )
        val staleReasons =
            if (PresetCapabilityStamp.check(preset.capabilityStamp, currentStamp) == PresetCapabilityCheck.CHANGED) {
                listOf(PresetCapabilityStamp.CHANGED_REASON)
            } else {
                emptyList()
            }
        return PrinterPresetApplication(
            ok = validation.result != PresetValidationResult.INVALID,
            preset = preset,
            adjusted = adjusted,
            adjustments = validation.adjustments.map { "${it.field}: ${it.from} → ${it.to}" },
            reasons = validation.reasons + staleReasons,
            resolved = validation.resolved,
            error = if (validation.result == PresetValidationResult.INVALID) validation.reasons.joinToString(" | ") else ""
        )
    }

    /** U-1: result of applying a stored preset through [PresetValidator]. */
    data class PrinterPresetApplication(
        val ok: Boolean,
        val preset: PrinterPreset?,
        val adjusted: Boolean,
        val adjustments: List<String>,
        val reasons: List<String>,
        val resolved: ResolvedPreset?,
        val error: String
    )

    /**
     * S-1 (spec §22): the single encryption boundary for every authPassword
     * write (savePrinter is the only path that stores NEW credential values —
     * discovery saves, manual saves, imports and restores all funnel here).
     * Blank stays blank; values already in the vault's stored format pass
     * through untouched; legacy plaintext (old DB rows, old backup files) is
     * encrypted on its first save through this method. When the KeyStore is
     * unavailable the vault degrades to an honest logged-plaintext fallback
     * instead of losing the credential. Any future consumer that READS
     * authPassword (e.g. for print submission auth) must decrypt it through
     * [CredentialVault.decrypt]. Phase 1: [registerPrinterCredentials] now does
     * this right before every IPP operation.
     */
    /**
     * Phase 1 (P0): hands the decrypted printer credential to the Rust engine for
     * host:port so IPP requests carry `Authorization: Basic`. No-op (and clears any
     * stale registration) when the printer has no credential saved.
     */
    private fun registerPrinterCredentials(printer: PrinterDevice, host: String, port: Int) {
        val password = credentialVault.decrypt(printer.authPassword)
        val user = printer.authUser
        if (password.isEmpty() && user.isEmpty()) {
            RustNetBridge.setIppCredentials(host, port, "", "")
        } else {
            RustNetBridge.setIppCredentials(host, port, user, password)
        }
        // Phase 4o: load the user-trusted certificate pin (or clear it) for this endpoint.
        // The pin is saved under the printer's own host; this attempt may dial the resolved IP.
        TlsPinStore.applyFor(resolveIppEndpointConfig(printer)?.host.orEmpty(), host, port)
    }

    /** Phase 4o: TLS pin state for a printer's IPP endpoint (for the trust dialog). */
    fun tlsPinStatus(printer: PrinterDevice): TlsPinStore.Status? =
        resolveIppEndpointConfig(printer)?.let {
            TlsPinStore.status(it.host, it.port, tlsDialAliases(printer, it)).also { st -> TlsPinStore.auditStatus(it.host, it.port, st) }
        }

    /** Every address an IPP attempt for this printer may dial; the pin applies to all of them, as the same fingerprint. */
    private fun tlsDialAliases(printer: PrinterDevice, config: IppEndpointConfig): List<String> =
        buildIppEndpointPlan(printer, config).candidates.map { it.host }

    /** Phase 4o: explicit user action. Pins the certificate fingerprint the user was shown. */
    fun trustShownTlsCertificate(printer: PrinterDevice, shownFingerprint: String): TlsPinStore.TrustOutcome =
        resolveIppEndpointConfig(printer)?.let { TlsPinStore.trustShown(it.host, it.port, shownFingerprint, tlsDialAliases(printer, it), printer.id) }
            ?: TlsPinStore.TrustOutcome.NOT_PRESENTED_NOW

    fun clearTlsPin(printer: PrinterDevice) {
        resolveIppEndpointConfig(printer)?.let { TlsPinStore.clear(it.host, it.port, tlsDialAliases(printer, it), printer.id) }
    }

    private fun tlsPinMap(printer: PrinterDevice): Map<String, Any?> {
        val endpoint = resolveIppEndpointConfig(printer)
            ?: return mapOf("ok" to true, "available" to false, "state" to "NO_ENDPOINT")
        val st = TlsPinStore.status(endpoint.host, endpoint.port, tlsDialAliases(printer, endpoint))
        TlsPinStore.auditStatus(endpoint.host, endpoint.port, st)
        return mapOf(
            "ok" to true,
            "available" to true,
            "host" to endpoint.host,
            "port" to endpoint.port,
            "state" to st.state.name,
            "pinnedFingerprint" to st.pinned,
            "presentedFingerprint" to st.presented,
            // Tier 2: why the engine could not be asked for the handshake record, in the engine's own
            // words. Blank means it was asked. Dropping it here is the defect the trust screen was
            // reporting as "no certificate seen": the field existed and never reached the screen.
            "engineFailure" to st.engineFailure
        )
    }

    /** Bridge shape for getTlsPinStatus (spec 22/42). */
    suspend fun tlsPinStatusById(printerId: String): Map<String, Any?> {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId } ?: return mapOf("ok" to false, "error" to "PRINTER_NOT_FOUND")
        return tlsPinMap(printer)
    }

    /** Bridge shape for trustPrinterTlsCertificate: pins the fingerprint the user was shown. */
    suspend fun trustTlsCertificateById(printerId: String, shownFingerprint: String): Map<String, Any?> {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId } ?: return mapOf("ok" to false, "error" to "PRINTER_NOT_FOUND")
        if (shownFingerprint.isBlank()) return mapOf("ok" to false, "error" to "FINGERPRINT_REQUIRED")
        val outcome = trustShownTlsCertificate(printer, shownFingerprint)
        if (outcome != TlsPinStore.TrustOutcome.PINNED) return mapOf("ok" to false, "error" to outcome.name)
        return tlsPinMap(printer)
    }

    /** Bridge shape for clearPrinterTlsPin. */
    suspend fun clearTlsPinById(printerId: String): Map<String, Any?> {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId } ?: return mapOf("ok" to false, "error" to "PRINTER_NOT_FOUND")
        clearTlsPin(printer)
        return tlsPinMap(printer)
    }

    /** Spec 22.1 bridge shape: the per-printer choice to allow a document over plain ipp:// (default false). */
    suspend fun getPrinterPlaintextAllowance(printerId: String): Map<String, Any?> {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId } ?: return mapOf("ok" to false, "error" to "PRINTER_NOT_FOUND")
        val endpoint = resolveIppEndpointConfig(printer) ?: return mapOf("ok" to false, "error" to "NO_ENDPOINT")
        return mapOf(
            "ok" to true,
            "host" to endpoint.host,
            "port" to endpoint.port,
            "allowUnencryptedPrinting" to com.mtolba.printerhubpro.security.PlaintextAllowStore.allowed(endpoint.host, endpoint.port)
        )
    }

    suspend fun setPrinterPlaintextAllowance(printerId: String, allow: Boolean): Map<String, Any?> {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId } ?: return mapOf("ok" to false, "error" to "PRINTER_NOT_FOUND")
        val endpoint = resolveIppEndpointConfig(printer) ?: return mapOf("ok" to false, "error" to "NO_ENDPOINT")
        if (!com.mtolba.printerhubpro.security.PlaintextAllowStore.set(endpoint.host, endpoint.port, allow)) {
            return mapOf("ok" to false, "error" to "STORE_UNAVAILABLE")
        }
        com.mtolba.printerhubpro.security.TlsDecisionLog.record(
            endpoint.host, endpoint.port,
            if (allow) com.mtolba.printerhubpro.security.TlsDecisionLog.Decision.PLAINTEXT_ALLOWED_BY_USER
            else com.mtolba.printerhubpro.security.TlsDecisionLog.Decision.PLAINTEXT_ALLOWANCE_REMOVED,
            ""
        )
        return getPrinterPlaintextAllowance(printerId)
    }

    /** Set when the last scan was skipped because the network was not confirmed (spec 42.3). The UI reads it. */
    @Volatile var scanBlockedByNetworkTrust: Boolean = false

    /** How each submitted document travelled, by submission/trace id (spec 22.1). Small, cleared when it grows. */
    private val transportByTrace = java.util.concurrent.ConcurrentHashMap<String, Pair<Boolean, String>>()

    /** For the submit-result map: {transportEncrypted, transportNote} of the job sent under [traceId]. Unknown = not encrypted, no note. */
    fun transportFor(traceId: String): Map<String, Any?> {
        val t = transportByTrace[traceId]
        return mapOf("transportEncrypted" to (t?.first ?: false), "transportNote" to (t?.second ?: ""))
    }

    private fun rememberTransport(traceId: String, result: RustNetBridge.IppOperationResult) {
        if (traceId.isBlank()) return
        if (transportByTrace.size > 200) transportByTrace.clear()
        transportByTrace[traceId] = result.transportEncrypted to result.transportNote
        if (result.transportNote.isNotBlank()) {
            com.mtolba.printerhubpro.security.TlsDecisionLog.record(
                result.host, result.port.toInt(),
                com.mtolba.printerhubpro.security.TlsDecisionLog.Decision.PLAINTEXT_DOCUMENT_SENT, ""
            )
        }
    }

    /**
     * Spec 42.3 bridge shape. evaluated=false means there is no IPv4 LAN at all, so nothing is gated.
     *
     * Kotlin gathers the Android facts and the ids the user confirmed; the decision, the network id and the
     * pre-scan notice all come from the engine. There is no Kotlin copy of the rule to disagree with it.
     */
    fun getNetworkTrust(): Map<String, Any?> {
        val facts = com.mtolba.printerhubpro.network.ActiveNetworkInfo.read(context)
        val e = RustNetBridge.evaluateNetworkTrust(
            hasIpv4Lan = facts.hasIpv4Lan,
            localAddress = facts.localAddress,
            prefixLength = facts.prefixLength,
            gateway = facts.gateway,
            confirmedNetworkIds = com.mtolba.printerhubpro.security.TrustedNetworks.confirmed()
        )
        return mapOf(
            "ok" to true,
            "evaluated" to e.evaluated,
            "decision" to e.decision,
            "networkId" to e.networkId,
            "networkReadable" to e.readable,
            "scanBlocked" to scanBlockedByNetworkTrust,
            // 42.4: the notice the UI shows before any sweep and the bounds the sweep really uses, both from
            // the engine that enforces them (scan_policy.rs), never a second copy here.
            // 51.57: the engine sends a KEY, and the UI words it in the language it is speaking. A sentence
            // here is what put Arabic on an English screen.
            "scanNoticeKey" to e.scanNoticeKey,
            "scanMaxHosts" to e.maxHosts,
            "scanMinIntervalMs" to e.minProbeGapMs
        )
    }

    /**
     * Spec 42.4: the UI showed the user the notice that the app is about to scan the local network, and they
     * continued. The sweep is refused by the engine until this is recorded, so this is the only way a scan can
     * start. Returns ok=false when the acknowledgement could not be stored: a scan that silently runs without
     * the notice having been recorded is the thing this prevents.
     */
    fun acknowledgeScanNotice(): Map<String, Any?> =
        mapOf("ok" to com.mtolba.printerhubpro.security.ScanNoticeStore.acknowledge())

    /** Explicit user confirmation of the network the phone is on now. Refused for a public network or a different id. */
    fun confirmTrustedNetwork(networkId: String): Map<String, Any?> {
        val now = getNetworkTrust()
        if (now["evaluated"] != true) return mapOf("ok" to false, "error" to "NETWORK_NOT_READABLE")
        if (now["decision"] == "BLOCK_PUBLIC") return mapOf("ok" to false, "error" to "PUBLIC_NETWORK")
        if (networkId.isBlank() || now["networkId"] != networkId) return mapOf("ok" to false, "error" to "NETWORK_CHANGED")
        if (!com.mtolba.printerhubpro.security.TrustedNetworks.confirm(networkId)) return mapOf("ok" to false, "error" to "STORE_UNAVAILABLE")
        scanBlockedByNetworkTrust = false
        return getNetworkTrust()
    }

    /**
     * 11.3: may this history row be printed again, and does it need the user's confirmation. The app only keeps the payload
     * of the last file job, so any other row answers "file no longer saved".
     */
    suspend fun reprintDecision(job: PrintJob): com.mtolba.printerhubpro.printing.JobCentre.ReprintDecision {
        val settings = settingsStore.settings.first()
        val payloadFile = settings.lastJobFilePath?.let { File(it) }
        val newest = jobs.first().firstOrNull { it.printerId == settings.lastJobPrinterId && it.documentName == settings.lastJobDocumentName }
        val cachedId = if (payloadFile?.isFile == true && newest != null) newest.id else null
        return com.mtolba.printerhubpro.printing.JobCentre.reprint(job, cachedId)
    }

    /** 11.3: the lines the job-details screen shows. */
    fun jobDetails(job: PrintJob): List<com.mtolba.printerhubpro.printing.JobCentre.DetailLine> =
        com.mtolba.printerhubpro.printing.JobCentre.details(job)

    /** 11.1: the journal's per-copy, per-page reading for this job. Empty when it has no record. */
    fun jobCopyProgress(job: PrintJob): List<com.mtolba.printerhubpro.printing.JobCentre.DetailLine> {
        val record = jobJournal.get(job.submissionKey)
            ?: return com.mtolba.printerhubpro.printing.JobCentre.copyProgressLines(
                com.mtolba.printerhubpro.printing.PerCopyProgress.Reading(emptyList(), false)
            )
        return com.mtolba.printerhubpro.printing.JobCentre.copyProgressLines(
            com.mtolba.printerhubpro.printing.PerCopyProgress.of(record.progress)
        )
    }

    /** 11.1 / 11.2: per-copy lines for the job-details screen. */
    fun jobCopyDetails(job: PrintJob): List<com.mtolba.printerhubpro.printing.JobCentre.DetailLine> =
        com.mtolba.printerhubpro.printing.JobCentre.copyDetails(job, JobTrackingEngine.copyProgress(job.traceId))

    /** 10.3: one class per failure; an outcome that may have printed is never an auto-retry. */
    fun classifySendFailure(error: Throwable?, message: String?, dataMayHaveBeenSent: Boolean): com.mtolba.printerhubpro.printing.PrintErrorClass =
        com.mtolba.printerhubpro.printing.PrintErrorClassifier.classify(error, message, dataMayHaveBeenSent)

    /**
     * 51.15/51.20: one bounded active check of one device. One attempt, timeout clamped by ProbeBudget, read-only adaptive probe,
     * and the stored row is not changed: a verification that answers nothing leaves the evidence as it was.
     */
    suspend fun verifyDevice(printerId: String, port: Int, requestedTimeoutMs: Int): Map<String, Any?> {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId }
            ?: return mapOf("ok" to false, "error" to "PRINTER_NOT_FOUND")
        if (printer.ip.isBlank()) return mapOf("ok" to false, "error" to "NO_ADDRESS")
        if (!RustNetBridge.isPrivateLanHost(printer.ip)) {
            return mapOf("ok" to false, "error" to "NOT_ON_PRIVATE_LAN")
        }
        val trust = getNetworkTrust()
        if (trust["evaluated"] == true && trust["decision"] != "ALLOW") return mapOf("ok" to false, "error" to "NETWORK_NOT_CONFIRMED")
        val started = System.currentTimeMillis()
        val timeout = com.mtolba.printerhubpro.network.ProbeBudget.clampTimeout(requestedTimeoutMs)
        val probe = kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { RustNetBridge.adaptiveProbe(printer.ip, port.coerceIn(1, 65535), timeout) }.getOrNull()
        }
        val finished = System.currentTimeMillis()
        // Doc 08 / doc 12 step 4: a capability is proven by an answer that identifies the
        // device, not by the port being printer-related.
        val proven = probe != null && probe.ok && probe.identifiesAsPrinter
        // 51.15/51.23: a proven answer is stored as evidence on the row, so the band, the evidence list and the card
        // change. All the deciding is DiscoveryFingerprint's (applyVerification returns the stored text unchanged
        // when the probe did not prove a printer protocol); this code only stores what it returns. A row the user
        // corrected keeps the correction as its card text and kind (51.24), the evidence is still recorded.
        var stored = false
        var evidenceJson = printer.diagnosticsJson
        if (proven && probe != null) {
            val updatedJson = DiscoveryFingerprint.applyVerification(
                storedJson = printer.diagnosticsJson,
                answer = DiscoveryFingerprint.VerificationAnswer(
                    port = port,
                    answered = probe.ok,
                    proven = true,
                    protocol = probe.protocol
                ),
                observedAtMs = finished
            )
            if (updatedJson != printer.diagnosticsJson) {
                val verdict = DiscoveryFingerprint.storedVerdict(updatedJson)
                val corrected = DiscoveryFingerprint.correctedSummaryLine(printer.kindOverride, printer.kindOverrideAt)
                printerDao.upsert(
                    printer.copy(
                        diagnosticsJson = updatedJson,
                        healthSummary = if (corrected.isNotBlank() || verdict == null) printer.healthSummary
                        else DiscoveryFingerprint.summaryLine(verdict),
                        deviceKind = if (corrected.isNotBlank() || verdict == null) printer.deviceKind
                        else verdict.band.arabicLabel
                    )
                )
                evidenceJson = updatedJson
                stored = true
            }
        }
        // 51.15/51.23: the band on the echo is the one the core decided for this row - the same
        // bandForRow the classification list reads, so a stored correction still wins (51.24) and
        // a device the engine refused to confirm keeps that refusal. The band used to be derived
        // here from the confidence number alone, which cannot know why: one signal family, an
        // unverified certificate or a contradiction all lower it while the number stays high.
        val verifiedBand = if (proven) {
            DiscoveryFingerprint.bandForRow(printer.kindOverride, printer.kindOverrideAt, evidenceJson)
        } else {
            null
        }
        val payload = com.mtolba.printerhubpro.flutter.FingerprintBridgeShapes.verifyPayload(
            printerId = printerId,
            ip = printer.ip,
            port = port,
            requestedTimeoutMs = requestedTimeoutMs,
            startedAtMs = started,
            finishedAtMs = finished,
            answered = probe?.ok == true,
            protocol = probe?.takeIf { it.ok }?.protocol.orEmpty(),
            proven = proven,
            confidence = probe?.confidence ?: 0,
            evidence = probe?.evidence.orEmpty(),
            reason = probe?.reason ?: "probe failed",
            band = verifiedBand
        )
        return payload + ("ok" to true) + ("evidenceStored" to stored)
    }

    /** Spec 22.1 bullet 4: how many credentials this run had to keep as plaintext because encryption failed. */
    fun credentialPlaintextFallbackCount(): Int = credentialVault.plaintextFallbackCount

    /** Saves the printer exactly as given. No discovery merge, so a user edit (ignore, correction) is not rewritten. */
    suspend fun upsertPrinterRaw(device: PrinterDevice) {
        printerDao.upsert(device)
    }

    /** Spec 42.5 export: the saved trust decisions as text, oldest first. */
    fun exportTlsDecisions(): Map<String, Any?> = mapOf("ok" to true, "text" to tlsDecisionSink.exportText())

    /** Spec 34.13 bridge shapes. */
    fun getFrozenPrinters(): Map<String, Any?> = mapOf(
        "ok" to true,
        "frozen" to com.mtolba.printerhubpro.network.PrinterSendFreeze.all().map {
            mapOf("printerId" to it.printerId, "reason" to it.reason, "sinceMs" to it.sinceMs, "untilMs" to it.untilMs)
        },
        "note" to com.mtolba.printerhubpro.network.PrinterSendFreeze.NOT_ASSUMED
    )

    fun freezePrinterSends(printerId: String, reason: String): Map<String, Any?> {
        if (printerId.isBlank()) return mapOf("ok" to false, "error" to "PRINTER_REQUIRED")
        val why = reason.ifBlank { "stopped answering" }
        // 34.13: both registries, one expiry; nothing already sent is failed or re-queued.
        sendFreezes.freeze(printerId, why)
        return getFrozenPrinters()
    }

    fun unfreezePrinterSends(printerId: String): Map<String, Any?> {
        sendFreezes.unfreeze(printerId)
        return getFrozenPrinters()
    }

    /** Spec 34.19 bridge shapes: link the replacement printer's job to the original; nothing is erased. */
    fun linkReplacementJob(originalJobId: String, replacementJobId: String, fromPrinterId: String, toPrinterId: String): Map<String, Any?> {
        val ok = replacementLinks.add(
            com.mtolba.printerhubpro.network.ReplacementJobLinks.Link(
                System.currentTimeMillis(), originalJobId, replacementJobId, fromPrinterId, toPrinterId
            )
        )
        return mapOf("ok" to ok, "links" to replacementJobsFor(originalJobId)["links"])
    }

    fun replacementJobsFor(originalJobId: String): Map<String, Any?> = mapOf(
        "ok" to true,
        "links" to replacementLinks.forOriginal(originalJobId).map {
            mapOf(
                "atMs" to it.atMs, "originalJobId" to it.originalJobId, "replacementJobId" to it.replacementJobId,
                "fromPrinterId" to it.fromPrinterId, "toPrinterId" to it.toPrinterId
            )
        }
    )

    /**
     * Spec 44: thermal send over the printer's own transport (USB, Bluetooth or LAN 9100), bytes unframed.
     * This reports only that the transport accepted the bytes. It creates no job record and says nothing about paper.
     */
    private suspend fun sendThermalBytes(printer: PrinterDevice, bytes: ByteArray): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (isUsbPrinter(printer)) {
                val target = extractUsbTarget(printer) ?: error("USB printer identity is missing.")
                if (!hasUsbPermission(printer)) error("USB permission not granted.")
                PrinterNetworkTools.sendThermalUsb(context, target.vendorId, target.productId, target.deviceId, bytes)
                "usb"
            } else if (printer.connectionType.contains("Bluetooth", true)) {
                if (!hasBluetoothPermissions()) error("Bluetooth permissions not granted.")
                PrinterNetworkTools.sendThermalBluetooth(extractBluetoothAddress(printer), bytes)
                "bluetooth"
            } else {
                if (printer.ip.isBlank()) error("Printer has no network address.")
                if (RustNetBridge.isPrivateLanHost(printer.ip)) {
                    val trust = getNetworkTrust()
                    if (trust["evaluated"] == true && trust["decision"] != "ALLOW") error("NETWORK_NOT_CONFIRMED")
                }
                PrinterNetworkTools.sendThermalLan(printer.ip, 9100, bytes)
                "lan-9100"
            }
        }

    /** kind: "receipt" (ESC/POS), "zpl" or "epl". Label sizes come from ThermalPrint.COMMON_LABEL_SIZES. */
    suspend fun printThermal(
        printerId: String,
        kind: String,
        text: String,
        copies: Int,
        rollWidthMm: Int,
        autoCut: Boolean,
        labelWidthMm: Int,
        labelHeightMm: Int
    ): Map<String, Any?> {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId } ?: return mapOf("ok" to false, "error" to "PRINTER_NOT_FOUND")
        // 44.2: the kind-to-bytes decision is pure and lives in ThermalPrint, so the path can be asserted
        // without a printer row. "auto" takes the language from the printer's own CMD field; a printer
        // that never declared one is refused by name instead of being guessed at.
        val job = com.mtolba.printerhubpro.network.ThermalPrint.buildJob(
            kind = kind,
            text = text,
            copies = copies,
            rollWidthMm = rollWidthMm,
            autoCut = autoCut,
            labelWidthMm = labelWidthMm,
            labelHeightMm = labelHeightMm,
            deviceIdClaim = printer.reportedDeviceId
        )
        if (job is com.mtolba.printerhubpro.network.ThermalPrint.Job.Refused) {
            return mapOf("ok" to false, "error" to job.code, "message" to job.message)
        }
        val ready = job as com.mtolba.printerhubpro.network.ThermalPrint.Job.Ready
        val bytes = ready.bytes
        return runCatching { sendThermalBytes(printer, bytes) }.fold(
            onSuccess = {
                mapOf(
                    "ok" to true,
                    "transport" to it,
                    "bytes" to bytes.size,
                    "language" to ready.language.name,
                    "confirmation" to "transport-accepted-only"
                )
            },
            onFailure = { mapOf("ok" to false, "error" to (it.message ?: "SEND_FAILED")) }
        )
    }

    /** Raw passthrough of a ZPL or EPL file (spec 44.2). Refuses anything that does not look like one, and files over 1 MB. */
    suspend fun printThermalFile(printerId: String, filePath: String): Map<String, Any?> {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId } ?: return mapOf("ok" to false, "error" to "PRINTER_NOT_FOUND")
        val file = File(filePath)
        if (!file.isFile) return mapOf("ok" to false, "error" to "FILE_NOT_FOUND")
        if (file.length() > 1_000_000L) return mapOf("ok" to false, "error" to "FILE_TOO_LARGE")
        val bytes = file.readBytes()
        val language = com.mtolba.printerhubpro.network.ThermalPrint.looksLikeRawThermal(bytes)
            ?: return mapOf("ok" to false, "error" to "NOT_ZPL_OR_EPL")
        return runCatching { sendThermalBytes(printer, bytes) }.fold(
            onSuccess = { mapOf("ok" to true, "language" to language.name, "transport" to it, "bytes" to bytes.size, "confirmation" to "transport-accepted-only") },
            onFailure = { mapOf("ok" to false, "error" to (it.message ?: "SEND_FAILED")) }
        )
    }

    private fun encryptCredentialForStorage(value: String): String {
        if (value.isBlank()) return ""
        if (credentialVault.isEncrypted(value)) return value
        return credentialVault.encrypt(value)
    }

    suspend fun toggleFavorite(id: String) {
        printerDao.toggleFavorite(id)
    }

    /** Row 52.12: bind a user-confirmed model to one device, verified by read-back. */
    suspend fun bindPrinterModel(id: String, modelName: String, modelProfileKey: String): ModelBindResult =
        PrinterModelBinder(PrinterDaoModelStore(printerDao)).bind(id, modelName, modelProfileKey)

    suspend fun setDefaultPrinter(id: String) {
        val item = printerDao.getById(id) ?: return
        printerDao.clearDefault()
        printerDao.upsert(item.copy(isDefault = true))
        settingsStore.update { it.copy(lastPrinterId = id) }
        // 50.54: the Quick Settings tile speaks for the default printer, so a change of subject is
        // pushed to it instead of waiting for the panel to be opened again.
        QuickPrintTileService.requestRefresh(context)
    }

    /**
     * The one answer to "which printer is default": a save adopts the default when nothing is default
     * yet, and only then. A printer can arrive two ways - typed in, or found by a scan - and a person
     * who scanned their only printer and then shares a file is in the same position as the one who
     * typed it, so both paths ask this same question.
     *
     * A scan calls this ONCE after it has written all of its rows, never per row: otherwise a scan
     * that finds four printers would make the default depend on which one answered last. The
     * preferred ids are the printers this scan actually persisted, in discovery order, so the winner
     * is the first printer found rather than whichever row happened to land last.
     *
     * Returns the id it adopted, or null when a default already existed or there was nothing to adopt.
     */
    suspend fun adoptDefaultIfNone(preferredIds: List<String> = emptyList()): String? {
        val stored = printerDao.getAllOnce()
        if (stored.isEmpty() || stored.any { it.isDefault }) return null
        val target = preferredIds.firstOrNull { id -> stored.any { it.id == id } }
            ?: stored.first().id
        setDefaultPrinter(target)
        return target
    }

    /**
     * I-4 (spec §15): rename a saved printer. Updates `name` for every saved row;
     * when `customName` is blank it is also set to the new name so the user's name
     * survives the discovery merge/dedup (customName is what re-discovery merges
     * preserve). Blank/over-long names are rejected with the Arabic validation text.
     */
    suspend fun renamePrinter(id: String, newNameRaw: String): PrinterDevice {
        val verdict = PrinterSaveValidation.validateNewName(newNameRaw)
        require(verdict.allowed) { verdict.reason }
        val printer = printerDao.getById(id)
            ?: throw IllegalArgumentException("PRINTER_NOT_FOUND")
        val newName = newNameRaw.trim()
        val updated = printer.copy(
            name = newName,
            customName = if (printer.customName.isBlank()) newName else printer.customName
        )
        printerDao.upsert(updated)
        return updated
    }

    /**
     * 15.2: puts a printer in a user group (Office, Home or any custom name) or takes it out (blank).
     * Network, USB, Color and Monochrome are never stored: PrinterGroups derives them from what the
     * printer reported. Written, not compiled, not run.
     */
    suspend fun setPrinterGroup(id: String, groupRaw: String): Result<String> =
        setPrinterGroups(id, if (groupRaw.isBlank()) emptyList() else listOf(groupRaw)).map { it.firstOrNull().orEmpty() }

    /**
     * Saves the firmware version a capability query returned for this printer. Only a non-blank value replaces the stored
     * one; null or blank leaves it as it was (FirmwareVersionRules.merge). Returns the value now stored, or null when the
     * printer is unknown or never reported one. Written, not compiled, not run.
     */
    suspend fun recordFirmwareVersion(printerId: String, reported: String?): String? {
        val printer = printerDao.getById(printerId) ?: return null
        val merged = com.mtolba.printerhubpro.model.FirmwareVersionRules.merge(printer.firmwareVersion, reported)
        if (merged != printer.firmwareVersion) printerDao.upsert(printer.copy(firmwareVersion = merged))
        return merged
    }

    /**
     * Saves what a capability query reply (RustNetBridge.queryCapabilities) says about this printer: the firmware
     * version it reported, and spec 6.3's per-source outcome written into the row's capabilitiesJson beside
     * `sourceProtocols`, which is where CapabilityConfidence already reads. A reply with no usable version stores no
     * version and erases none; a reply with no `sources` writes no capability JSON and erases none, so an older
     * native reply changes nothing. Returns the firmware version now stored, or null when none was ever reported.
     *
     * Written, not compiled, not run.
     */
    suspend fun applyCapabilityQueryReply(printerId: String, replyJson: String): String? {
        val printer = printerDao.getById(printerId) ?: return null
        val mergedFirmware = com.mtolba.printerhubpro.model.FirmwareVersionRules.merge(
            printer.firmwareVersion,
            com.mtolba.printerhubpro.nativecore.RustNetBridge.firmwareVersionOf(replyJson)
        )
        val mergedJson = CapabilityReplyOutcome.merge(printer.capabilitiesJson, replyJson)
        // 34.26: the millimetres of every media size the reply reported, written HERE and nowhere else,
        // because this is the one place a capability reply becomes the printer row. The parse of the
        // reply's supportedMediaSizes array lives in ReportedMediaSizes; the submit path only reads the
        // row through ReportedMediaSizes.millimetres, so there is one write site and one read site.
        // A reply that states no size leaves the stored sizes alone: silence never erases a true size.
        val withSizes = com.mtolba.printerhubpro.printing.ReportedMediaSizes.withMillimetres(
            existing = mergedJson ?: printer.capabilitiesJson,
            sizes = com.mtolba.printerhubpro.printing.ReportedMediaSizes.millimetresFromReply(replyJson),
            at = System.currentTimeMillis()
        ) ?: mergedJson
        val writesFirmware = mergedFirmware != printer.firmwareVersion
        val writesJson = withSizes != null && withSizes != printer.capabilitiesJson
        if (writesFirmware || writesJson) {
            printerDao.upsert(
                printer.copy(
                    firmwareVersion = mergedFirmware,
                    capabilitiesJson = if (writesJson) withSizes!! else printer.capabilitiesJson
                )
            )
        }
        return mergedFirmware
    }

    /** The firmware version to give analyzeIdentity(raw, firmwareVersion): the stored one, or null when none was ever reported. */
    suspend fun savedFirmwareVersion(printerId: String): String? = printerDao.getById(printerId)?.firmwareVersion

    /**
     * One explicit, user-asked capability refresh of one printer. Builds the four strings the native query reads
     * (ip, hostname, model, vendor, from what the row already holds, blank when it holds nothing), runs the query
     * off the main thread and stores what it reports through applyCapabilityQueryReply: the firmware version, and
     * spec 6.3's per-source outcome. The capabilities themselves are not trusted into the row by this function.
     *
     * Call it only from a user action. The native call takes no timeout, so it must not be put in any path with a
     * time bound (verifyDevice, the sweep). A reply of any other shape (ok false, a panic fallback, no capabilities,
     * not JSON) stores nothing and is reported as it is; it is never turned into success.
     * Returns ok, printerId, firmwareVersion (the value now stored, or null), reported (true when the reply carried
     * a version) and error ("" when none). Written, not compiled, not run.
     */
    suspend fun refreshCapabilities(printerId: String): Map<String, Any?> {
        val printer = printerDao.getById(printerId)
            ?: return mapOf("ok" to false, "printerId" to printerId, "error" to "PRINTER_NOT_FOUND", "reported" to false, "firmwareVersion" to null)
        if (printer.ip.isBlank() || printer.ip == "0.0.0.0") {
            return mapOf("ok" to false, "printerId" to printerId, "error" to "NO_ADDRESS", "reported" to false, "firmwareVersion" to savedFirmwareVersion(printerId))
        }
        if (!RustNetBridge.isPrivateLanHost(printer.ip)) {
            return mapOf("ok" to false, "printerId" to printerId, "error" to "NOT_ON_PRIVATE_LAN", "reported" to false, "firmwareVersion" to savedFirmwareVersion(printerId))
        }
        val trust = getNetworkTrust()
        if (trust["evaluated"] == true && trust["decision"] != "ALLOW") {
            return mapOf("ok" to false, "printerId" to printerId, "error" to "NETWORK_NOT_CONFIRMED", "reported" to false, "firmwareVersion" to savedFirmwareVersion(printerId))
        }
        val request = JSONObject()
            .put("ip", printer.ip)
            .put("hostname", printer.endpointHost)
            .put("model", printer.modelHint)
            .put("vendor", printer.brandHint)
            .toString()
        val reply = kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching { com.mtolba.printerhubpro.nativecore.RustNetBridge.queryCapabilities(request) }.getOrNull()
        } ?: return mapOf("ok" to false, "printerId" to printerId, "error" to "QUERY_FAILED", "reported" to false, "firmwareVersion" to savedFirmwareVersion(printerId))
        val parsed = runCatching { JSONObject(reply) }.getOrNull()
        val replyOk = parsed?.optBoolean("ok", false) == true
        val reportedVersion = if (replyOk) com.mtolba.printerhubpro.nativecore.RustNetBridge.firmwareVersionOf(reply) else null
        // Always applied: the per-source outcome is worth keeping even when the reply carried no
        // version, and a query whose sources failed is exactly the case worth recording.
        val stored = applyCapabilityQueryReply(printerId, reply)
        return mapOf(
            "ok" to replyOk,
            "printerId" to printerId,
            "reported" to !reportedVersion.isNullOrBlank(),
            "firmwareVersion" to stored,
            "error" to when {
                parsed == null -> "REPLY_NOT_JSON"
                !replyOk -> parsed.optString("error", "QUERY_REFUSED").ifBlank { "QUERY_REFUSED" }
                else -> ""
            }
        )
    }

    /**
     * 34.25 / 36.4: the repository half of the recovery chain. The user has seen a plan from recoveryPlanFor and
     * answered it; [approved] is that answer and [expectedTargetPrinterId] is the printer the dialog showed (null when
     * it showed the original). The plan is rebuilt here, with the default policy, at the moment of the answer, so a
     * plan the screen held is never trusted. If the rebuilt plan's target is not the printer the user was shown, or the
     * plan is gone, nothing is recorded and nothing is sent (PLAN_CHANGED, NO_PLAN): the user is asked again.
     * Otherwise the answer is recorded on the checkpoint with jobJournal.recordApproval (original key, answer, the
     * target printer when it differs from the original, the plan's audit). A decline stops there. An approval goes on
     * to partPlanFor and startRecoveryPart. Result.failure carries RecoveryPartRefused with a stable code, or the
     * journal write failure JOURNAL_WRITE_FAILED. Written, not compiled, not run.
     */
    suspend fun answerRecoveryPlan(
        originalKey: String,
        approved: Boolean,
        expectedTargetPrinterId: String? = null,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        val plan = recoveryPlanFor(originalKey)
            ?: return Result.failure(RecoveryPartRefused("NO_PLAN", "There is no recovery plan for this job: the journal does not hold what it needed."))
        val originalPrinterId = jobJournal.get(originalKey)?.printerId
        val target = plan.targetPrinterId
        if (!expectedTargetPrinterId.isNullOrBlank() && expectedTargetPrinterId != target) {
            return Result.failure(RecoveryPartRefused("PLAN_CHANGED", "The plan now points to a different printer than the one you were shown. Please check it again."))
        }
        val alternative = target?.takeIf { it.isNotBlank() && it != originalPrinterId }
        val answer = if (approved) com.mtolba.printerhubpro.printing.ApprovalAnswer.APPROVED else com.mtolba.printerhubpro.printing.ApprovalAnswer.DECLINED
        val recorded = jobJournal.recordApproval(
            originalKey, answer, alternative,
            com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.auditWithAnswer(plan, approved)
        )
        if (!recorded) return Result.failure(RecoveryPartRefused("JOURNAL_WRITE_FAILED", "The answer could not be recorded on the job."))
        // 50.45: one line per answer recorded, beside the plan line, naming the decision, its source and how many
        // units it approves. Written only after the journal took the answer, so the log never claims a decision the
        // job does not hold.
        val answered = com.mtolba.printerhubpro.printing.RecoveryDecisionRecord.answered(plan, approved)
        DiagnosticsEngine.log(originalKey, "recovery", answered.message, answered.data)
        if (!approved) return Result.success(Unit)
        val partPlan = partPlanFor(originalKey, plan).getOrElse { return Result.failure(it) }
        return startRecoveryPart(
            originalKey = originalKey,
            plan = plan,
            approval = com.mtolba.printerhubpro.printing.PrintRecoveryAudit.Approval.GRANTED,
            partPlan = partPlan,
            currentSettings = currentSettings
        )
    }

    /**
     * 50.45: resend exactly the units the printer never confirmed.
     *
     * The only path that sends them, and the only one allowed to. It rebuilds the plan at this moment, so a screen
     * holding a stale plan cannot send against it; it refuses when there is no unconfirmed unit or when the target the
     * user was shown has moved; it records the answer on the checkpoint and writes one record line naming the count and
     * that the approval was explicit; and it builds the part from [com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.Plan.unknown]
     * alone, with the one-shot transport approval bound to that submission's own key.
     *
     * Confirmed units are never in the list, and the empty case never falls back to the safe remainder: an approval to
     * resend uncertain pages is not an approval to resend anything else.
     */
    suspend fun resendUncertainUnits(
        originalKey: String,
        expectedTargetPrinterId: String? = null,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        val plan = recoveryPlanFor(originalKey)
            ?: return Result.failure(RecoveryPartRefused("NO_PLAN", "There is no recovery plan for this job: the journal does not hold what it needed."))
        if (plan.unknown.isEmpty()) {
            return Result.failure(RecoveryPartRefused("NOTHING_TO_SEND", "No page of this job is unconfirmed, so there is nothing to resend."))
        }
        val target = plan.targetPrinterId
        if (!expectedTargetPrinterId.isNullOrBlank() && expectedTargetPrinterId != target) {
            return Result.failure(RecoveryPartRefused("PLAN_CHANGED", "The plan now points to a different printer than the one you were shown. Please check it again."))
        }
        val originalPrinterId = jobJournal.get(originalKey)?.printerId
        val recorded = jobJournal.recordApproval(
            originalKey,
            com.mtolba.printerhubpro.printing.ApprovalAnswer.APPROVED,
            target?.takeIf { it.isNotBlank() && it != originalPrinterId },
            com.mtolba.printerhubpro.printing.PrintRecoveryPlanner.auditWithAnswer(plan, true, "resend unconfirmed pages")
        )
        if (!recorded) return Result.failure(RecoveryPartRefused("JOURNAL_WRITE_FAILED", "The answer could not be recorded on the job."))
        // The record line goes before the send, so a send that then fails still leaves the approval and its count in
        // the log rather than only in the screen's memory.
        val line = com.mtolba.printerhubpro.printing.RecoveryDecisionRecord.uncertainResendApproved(plan, plan.unknown.size)
        DiagnosticsEngine.log(originalKey, "recovery", line.message, line.data)
        val partPlan = partPlanFor(originalKey, plan, plan.unknown).getOrElse { return Result.failure(it) }
        return startRecoveryPart(
            originalKey = originalKey,
            plan = plan,
            approval = com.mtolba.printerhubpro.printing.PrintRecoveryAudit.Approval.GRANTED,
            partPlan = partPlan,
            currentSettings = currentSettings,
            allowUncertainResend = true
        )
    }

    /** Replaces the printer's user groups (the printers.groupKeys column). Any invalid name refuses the whole call. */
    suspend fun setPrinterGroups(id: String, groupsRaw: List<String>): Result<List<String>> {
        val printer = printerDao.getById(id) ?: return Result.failure(IllegalArgumentException("PRINTER_NOT_FOUND"))
        val cleaned = groupsRaw.map {
            PrinterGroups.normalizeUserGroup(it) ?: return Result.failure(IllegalArgumentException("RESERVED_OR_TOO_LONG"))
        }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        printerDao.upsert(printer.copy(groupKeys = PrinterGroups.serializeStored(cleaned)))
        return Result.success(cleaned)
    }

    suspend fun addPrinterToGroup(id: String, groupRaw: String): Result<List<String>> {
        val printer = printerDao.getById(id) ?: return Result.failure(IllegalArgumentException("PRINTER_NOT_FOUND"))
        return setPrinterGroups(id, PrinterGroups.userGroupsOf(printer.groupKeys, printer.category) + groupRaw)
    }

    suspend fun removePrinterFromGroup(id: String, groupRaw: String): Result<List<String>> {
        val printer = printerDao.getById(id) ?: return Result.failure(IllegalArgumentException("PRINTER_NOT_FOUND"))
        return setPrinterGroups(id, PrinterGroups.userGroupsOf(printer.groupKeys, printer.category)
            .filterNot { it.equals(groupRaw.trim(), ignoreCase = true) })
    }

    /**
     * 15.1 Edit Printer: name, address, notes and group in one validated save. Nothing is written unless every
     * given field passes. Changing the address clears what was known about reachability and status (it was
     * about the old address), so the screen cannot keep showing "online" for a printer nobody has asked yet.
     * A null field keeps the stored value. Written, not compiled, not run.
     */
    suspend fun editPrinter(
        id: String,
        name: String? = null,
        address: String? = null,
        notes: String? = null,
        group: String? = null
    ): Result<PrinterDevice> {
        val printer = printerDao.getById(id)
            ?: return Result.failure(IllegalArgumentException("PRINTER_NOT_FOUND"))
        val nameVerdict = name?.let { PrinterSaveValidation.validateNewName(it) }
        if (nameVerdict != null && !nameVerdict.allowed) {
            return Result.failure(IllegalArgumentException(nameVerdict.reason))
        }
        val problem = PrinterEditRules.check(address, notes)
        if (problem != null) return Result.failure(IllegalArgumentException(problem))
        val userGroups = group?.let { g ->
            val one = PrinterGroups.normalizeUserGroup(g)
                ?: return Result.failure(IllegalArgumentException("RESERVED_OR_TOO_LONG"))
            if (one.isEmpty()) emptyList() else listOf(one)
        }
        val newAddress = address?.trim()
        val addressChanged = newAddress != null && !newAddress.equals(printer.ip, ignoreCase = true)
        var updated = printer.copy(
            name = name?.trim() ?: printer.name,
            customName = name?.trim() ?: printer.customName,
            notes = notes?.trim() ?: printer.notes,
            groupKeys = userGroups?.let { PrinterGroups.serializeStored(it) } ?: printer.groupKeys
        )
        if (addressChanged) {
            updated = updated.copy(
                ip = newAddress!!,
                endpointHost = newAddress,
                hostName = "",
                webUrl = "",
                ippUrl = "",
                status = "UNKNOWN",
                reachabilityTruth = "UNKNOWN",
                onlineTruth = "UNKNOWN"
            )
        }
        printerDao.upsert(updated)
        return Result.success(updated)
    }

    /**
     * 43.4: asks the printer what it declares (job hold, job password, accounting fields) and says whether the job
     * would print now or wait for release and which fields are still missing. Nothing is sent as a job.
     * An unreachable printer declares nothing, so a hold or accounting request is described as unsupported, never
     * assumed. Written, not compiled, not run.
     */
    suspend fun describeRelease(
        printerId: String,
        holdForRelease: Boolean,
        accountingRequired: Boolean,
        pin: String,
        accountId: String,
        accountingUserId: String
    ): com.mtolba.printerhubpro.network.ReleaseModel.Outcome? {
        val printer = printerDao.getById(printerId) ?: return null
        val endpoint = resolveIppEndpointConfig(printer)
        val declared = if (endpoint == null) {
            com.mtolba.printerhubpro.network.ReleaseCapabilities.Declared(false, false, false)
        } else {
            val allowSelfSignedTls = runCatching {
                runBlocking { settingsStore.settings.first().ippAllowSelfSignedTls }
            }.getOrDefault(false)
            val traceId = nextSubmissionId("IPP_RELEASE_CAPS")
            runCatching {
                val result = runIppOperationWithEndpointFallback(
                    printer = printer,
                    endpoint = endpoint,
                    operationName = "Get-Printer-Attributes",
                    timeoutMs = 4000,
                    bridgeFailureClassification = baseIppClassification(endpoint),
                    traceRequestId = traceId,
                    allowSelfSignedTls = allowSelfSignedTls
                ) { rustEndpoint, timeout ->
                    RustNetBridge.ippGetPrinterAttributes(
                        endpoint = rustEndpoint,
                        timeoutMs = timeout,
                        requestTraceId = traceId
                    )
                }
                if (!result.ok) com.mtolba.printerhubpro.network.ReleaseCapabilities.Declared(false, false, false)
                else com.mtolba.printerhubpro.network.ReleaseCapabilities.from(result.attributes.map { it.name to it.value })
            }.getOrDefault(com.mtolba.printerhubpro.network.ReleaseCapabilities.Declared(false, false, false))
        }
        return com.mtolba.printerhubpro.network.ReleaseModel.describe(
            holdForRelease = holdForRelease,
            printerDeclaresRelease = declared.release,
            printerDeclaresAccounting = declared.accounting,
            accountingRequired = accountingRequired,
            hasPin = pin.isNotEmpty(),
            hasAccountId = accountId.isNotBlank(),
            hasAccountingUserId = accountingUserId.isNotBlank(),
            // 43.2: which mechanism the printer actually offers. The screen sends "indefinite" only
            // to a printer that listed it, so a job is never described as waiting when it would print.
            holdValues = declared.holdValues,
            // 51.72: the tri-state, not its narrowing. describe() is where "never said" gets its own sentence.
            passwordSupported = declared.passwordSupported
        )
    }

    /** 43.2: what the held-jobs screen needs, both answers coming from the printer itself. */
    data class HeldJobsScreen(
        val declaresRelease: Boolean,
        /**
         * The printer said it takes a job password. The release dialog offers a PIN field only when
         * this is true: a printer that never declared one cannot honour a PIN, so a field there
         * would only invite a value it will refuse.
         */
        val passwordSupported: Boolean,
        val view: HeldJobsView.View
    )

    /**
     * 43.2: the printer's own held queue, asked fresh every time the screen opens. A cached list
     * would tell the user nothing is waiting while something is. The declaration is asked first, so a
     * printer that never said it holds anything is reported as such instead of as an empty list, and
     * a probe that fails does not hide rows the printer did answer with.
     *
     * Written, not compiled, not run.
     */
    suspend fun printerHeldJobs(printerId: String): HeldJobsScreen? {
        val printer = printerDao.getById(printerId.trim()) ?: return null
        val declaration = runCatching {
            describeRelease(
                printerId = printerId,
                holdForRelease = true,
                accountingRequired = false,
                pin = "",
                accountId = "",
                accountingUserId = ""
            )
        }.getOrNull()
        val endpoint = resolveIppEndpointConfig(printer) ?: return HeldJobsScreen(
            declaresRelease = declaration?.printerDeclaresRelease == true,
            passwordSupported = declaration?.printerSupportsPassword == true,
            view = HeldJobsView.from(null, declaration?.printerDeclaresRelease)
        )
        val allowSelfSignedTls = runCatching {
            runBlocking { settingsStore.settings.first().ippAllowSelfSignedTls }
        }.getOrDefault(false)
        val traceId = nextSubmissionId("IPP_HELD")
        val plan = buildIppEndpointPlan(printer, endpoint)
        var last: RustNetBridge.HeldJobsResult? = null
        // Get-Jobs is a read, so the same endpoint fallback the other IPP reads use is safe here.
        for (candidate in plan.candidates) {
            val rustEndpoint = RustNetBridge.IppEndpoint(
                host = candidate.host,
                port = plan.port,
                path = plan.path,
                serviceType = plan.serviceType,
                protocolHint = plan.protocolHint,
                allowSelfSignedTls = allowSelfSignedTls
            )
            val answer = runCatching { ippHeldJobsCall(rustEndpoint, 4000, traceId) }.getOrNull()
                ?: continue
            last = answer
            if (answer.ok) break
        }
        return HeldJobsScreen(
            declaresRelease = declaration?.printerDeclaresRelease == true,
            passwordSupported = declaration?.printerSupportsPassword == true,
            view = HeldJobsView.from(last, declaration?.printerDeclaresRelease)
        )
    }

    /**
     * 43.2: release one job from the printer's own hold queue. The PIN travels only where the Rust
     * engine allows it (encrypted and trusted); a refusal comes back as a reason on the result, never
     * as a silent success. A release is a write, so it goes to the resolved endpoint and is not
     * retried against a second one - the same rule cancelJob follows.
     *
     * Written, not compiled, not run.
     */
    suspend fun releasePrinterHeldJob(
        printerId: String,
        ippJobId: Int,
        pin: String
    ): RustNetBridge.IppOperationResult? {
        val printer = printerDao.getById(printerId.trim()) ?: return null
        val endpoint = resolveIppEndpointConfig(printer) ?: return null
        val allowSelfSignedTls = runCatching {
            runBlocking { settingsStore.settings.first().ippAllowSelfSignedTls }
        }.getOrDefault(false)
        if (!HostShape.isHostShaped(endpoint.host)) {
            return createIppBridgeFailureResult(
                operationName = "Release-Job",
                endpoint = endpoint,
                attemptedHost = endpoint.host,
                classification = baseIppClassification(endpoint),
                reason = "the configured host is not an address: '${endpoint.host}'",
                traceRequestId = nextSubmissionId("IPP_RELEASE")
            )
        }
        val rustEndpoint = RustNetBridge.IppEndpoint(
            host = endpoint.host,
            port = endpoint.port,
            path = endpoint.path,
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            allowSelfSignedTls = allowSelfSignedTls
        )
        val traceId = nextSubmissionId("IPP_RELEASE")
        return runCatching {
            ippReleaseJobCall(rustEndpoint, ippJobId, pin, 5000, traceId)
        }.getOrNull()
    }

    /** 15.1 Open Printer Web Interface: the address to open, or null when the printer has no web interface to open. */
    suspend fun webInterfaceUrl(id: String): String? =
        printerDao.getById(id)?.let { PrinterWebInterface.urlFor(it) }

    suspend fun groupsOf(id: String): List<String> =
        printerDao.getById(id)?.let { PrinterGroups.groupsOf(it) }.orEmpty()

    /**
     * Phase 2c: saves (or clears) the printer login. The password goes through the
     * credential vault like every other authPassword write. A blank password with
     * [clear] = false keeps the stored one (so the user can fix only the username).
     */
    suspend fun savePrinterCredentials(
        id: String,
        user: String,
        password: String,
        clear: Boolean
    ): PrinterDevice {
        val printer = printerDao.getById(id)
            ?: throw IllegalArgumentException("PRINTER_NOT_FOUND")
        require(user.length <= 128 && password.length <= 256) { "CREDENTIAL_TOO_LONG" }
        val updated = if (clear) {
            printer.copy(authRequired = false, authUser = "", authPassword = "")
        } else {
            val storedPassword = if (password.isBlank()) printer.authPassword
            else encryptCredentialForStorage(password)
            printer.copy(
                authRequired = true,
                authUser = user.trim(),
                authPassword = storedPassword
            )
        }
        printerDao.upsert(updated)
        // registerPrinterCredentials() re-registers the login before every IPP attempt,
        // so the new value is picked up on the next print/refresh.
        return updated
    }

    suspend fun scanNow(currentSettings: AppSettings): List<PrinterDevice> {
        android.util.Log.d(
            "PrinterRepository",
            "Scan started with settings: LAN=${currentSettings.lanDiscoveryEnabled}, mDNS=${currentSettings.mdnsEnabled}, WiFiDirect=${currentSettings.wifiDirectEnabled}"
        )
        // I-2 (spec §3): a fresh scan clears any stale cancel request, then runs
        // cooperatively cancellable — discoverAll checks between channels and the
        // loops below check between hosts/documents.
        discoveryScanController.begin()
        try {
            return scanNowInternal(currentSettings)
        } finally {
            discoveryScanController.end()
        }
    }

    /** I-2 (spec §3): requests cancellation of the in-flight scan. Returns true when a scan was actually running. */
    fun cancelDiscovery(): Boolean {
        val wasInFlight = discoveryScanController.cancel()
        DiagnosticsEngine.log(
            nextSubmissionId("DISCOVERY_CANCEL"),
            "discovery",
            "stopDiscovery requested",
            mapOf("scanInFlight" to wasInFlight.toString())
        )
        return wasInFlight
    }

    /**
     * Spec 42.4/H9: what the last scan's LAN sweep did, so the UI can tell "nothing is on this
     * network" apart from "the search stopped early" or "the search never ran". Cleared at the
     * start of every scan, never carried over from an older one.
     */
    @Volatile
    var lastSweepReport: com.mtolba.printerhubpro.network.LanSweep? = null
        private set

    private suspend fun scanNowInternal(currentSettings: AppSettings): List<PrinterDevice> {
        lastSweepReport = null
        val traceId = nextSubmissionId("DISCOVERY")
        DiagnosticsEngine.log(
            traceId,
            "discovery",
            "scanNow started",
            mapOf(
                "lanEnabled" to currentSettings.lanDiscoveryEnabled.toString(),
                "mdnsEnabled" to currentSettings.mdnsEnabled.toString(),
                "wifiDirectEnabled" to currentSettings.wifiDirectEnabled.toString(),
                "bluetoothEnabled" to currentSettings.bluetoothDiscoveryEnabled.toString(),
                "usbEnabled" to currentSettings.usbDiscoveryEnabled.toString()
            )
        )
        // Spec 42.3: no automatic probing of a public or unconfirmed network. The UI asks, then confirmTrustedNetwork + rescan.
        val networkTrust = getNetworkTrust()
        if (networkTrust["evaluated"] == true && networkTrust["decision"] != "ALLOW") {
            scanBlockedByNetworkTrust = true
            DiagnosticsEngine.log(traceId, "discovery", "scan skipped: network not confirmed (NETWORK_NOT_CONFIRMED)", mapOf("decision" to networkTrust["decision"].toString()))
            return emptyList()
        }
        scanBlockedByNetworkTrust = false
        val discovery = AndroidDiscoveryTools.discoverAll(context, currentSettings, isCancelled = { discoveryScanController.isCancelled })
        lastSweepReport = discovery.lanSweep
        val discovered = discovery.devices
        if (discoveryScanController.isCancelled) return emptyList()
        val hardened = discoveryCoreEngine.harden(discovered)
        // Adaptive discovery intelligence (spec PART 9): for candidates whose endpoint
        // classification is still unconfirmed, run the algorithmic behavioral probe on
        // the printer's known/candidate ports and adopt ONLY the report whose answer
        // identified the device. Safe probes only — no print data.
        val enrichedWithAdaptive = hardened.map { item ->
            if (discoveryScanController.isCancelled) return emptyList()
            val needsProbe = item.endpointClassification.isBlank() ||
                item.endpointClassification == "غير معروف" ||
                item.endpointClassification == "ReachableButUnconfirmed"
            if (!needsProbe || item.ip.isBlank()) return@map item
            val candidatePorts = buildList {
                add(item.endpointPort.takeIf { it > 0 })
                add(631)
                add(9100)
                add(515)
            }.filterNotNull().distinct().take(4)
            val reports = runCatching {
                RustNetBridge.adaptiveProbeMany(item.ip, candidatePorts, currentSettings.timeoutMs.coerceIn(2000, 6000))
            }.getOrElse { error ->
                DiagnosticsEngine.log(traceId, "discovery", "adaptive probe failed", mapOf("ip" to item.ip, "error" to (error.message ?: "unknown")))
                return@map item
            }
            // Doc 08 / doc 12 step 4: a device is adopted only when its answer identified it,
            // through the one shared selector. The confidence threshold is gone, not moved: a
            // printer-related report that identifies nothing keeps its evidence line and is
            // not offered for printing.
            val best = PrinterAdoption.adopted(reports)
            if (best == null) {
                // Nothing identified this device. It is not discarded and it is not classified:
                // the probe's own evidence lines stay with the row (three of them) so the device
                // still shows what answered, and no protocol, capability or name is claimed.
                val observed = reports.flatMap { it.evidence }.filter { it.isNotBlank() }.take(3)
                if (observed.isEmpty()) item else item.copy(
                    lastStatusDetails = listOf(item.lastStatusDetails, observed.joinToString("\n"))
                        .filter { it.isNotBlank() }.joinToString("\n")
                )
            } else {
                val evidenceLine = "adaptive: ${best.protocol} conf=${best.confidence} hints=${best.printerIdentityHints.joinToString(",").ifBlank { "-" }}"
                item.copy(
                    endpointClassification = best.protocol.uppercase(Locale.US),
                    endpointReason = evidenceLine,
                    endpointProtocolGuess = best.protocol.uppercase(Locale.US),
                    ippSupported = item.ippSupported || best.supportsIpp,
                    rawSupported = item.rawSupported || best.supportsRaw,
                    lpdSupported = item.lpdSupported || best.supportsLpd,
                    mdnsName = item.mdnsName.ifBlank { best.serviceBanner.take(60) },
                    lastStatusDetails = listOf(item.lastStatusDetails, evidenceLine + "\n" + best.evidence.take(3).joinToString("\n"))
                        .filter { it.isNotBlank() }.joinToString("\n")
                )
            }
        }
        return enrichedWithAdaptive.map { item ->
            if (discoveryScanController.isCancelled) return emptyList()
            val profiled = runCatching { normalizeCapabilitiesFromJson(PrinterProfileEngine.apply(item)) }.getOrElse { error ->
                DiagnosticsEngine.log(
                    traceId,
                    "discovery",
                    "profile application failed",
                    mapOf("printer" to item.name, "error" to (error.message ?: "unknown"))
                )
                item.copy(
                    healthSummary = "Profiling failed: ${error.message}",
                    lastStatusDetails = listOf(
                        item.lastStatusDetails,
                        "Core discovery fallback preserved candidate for truthful diagnostics."
                     ).filter { it.isNotBlank() }.joinToString("\n")
                )
            }
            val shouldEnrich = !discoveryScanController.isCancelled &&
                (profiled.catalogImageUrl.isBlank() || profiled.catalogSource.equals("UNRESOLVED", true) || profiled.catalogModelName.isBlank())
            if (!shouldEnrich) {
                profiled
            } else {
                requestCatalogRefreshIfDue()
                runCatching {
                    onlineIdentityResolver.enrich(
                        profiled,
                        timeoutMs = currentSettings.timeoutMs.coerceIn(1800, 4200)
                    )
                }.getOrElse { enrichError ->
                    DiagnosticsEngine.log(
                        traceId,
                        "identity",
                        "online enrichment failed",
                        mapOf("printer" to profiled.name, "error" to (enrichError.message ?: "unknown"))
                    )
                    profiled.copy(
                        catalogSource = if (profiled.catalogSource.isBlank()) "FALLBACK" else profiled.catalogSource,
                        compatibilityNotes = listOf(
                            profiled.compatibilityNotes,
                            "Online enrichment failed: ${enrichError.message ?: "unknown"}"
                        ).filter { it.isNotBlank() }.distinct().joinToString(" | ")
                    )
                }
            }
        }
    }

    /**
     * I-1 (spec §3): discovery candidates are persisted ONLY when they pass
     * [PrinterSaveValidation] — discovery notices, pseudo-IP placeholders and
     * non-routable rows never become saved printers. Returns true when the printer
     * was saved, false when the row was rejected (callers count these as skipped).
     */
    suspend fun saveDiscoveredPrinter(printer: PrinterDevice): Boolean {
        val verdict = PrinterSaveValidation.validate(printer)
        if (!verdict.allowed) {
            DiagnosticsEngine.log(
                nextSubmissionId("DISCOVERY_SAVE"),
                "discovery",
                "candidate rejected by save validation",
                mapOf(
                    "name" to printer.name,
                    "ip" to printer.ip,
                    "category" to printer.category,
                    "reason" to verdict.reason
                )
            )
            return false
        }
        val existing = printerDao.getByIp(printer.ip) ?: savedRowForSameDevice(printer)
        recordDiscoveryHistory(printer, existing)
        savePrinter(
            if (existing == null) printer else printer.copy(
                id = existing.id,
                customName = existing.customName,
                notes = existing.notes,
                category = if (existing.category == "General") printer.category else existing.category,
                tag = existing.tag,
                isFavorite = existing.isFavorite,
                isDefault = existing.isDefault,
                ignored = existing.ignored,
                presetName = if (existing.presetName != "Custom") existing.presetName else printer.presetName,
                authRequired = existing.authRequired,
                authUser = existing.authUser,
                authPassword = existing.authPassword,
                sensitiveLocked = existing.sensitiveLocked
            ),
            // The copy above drops the in-memory mark, so hand it on explicitly.
            claimsCleared = printer.catalogClaimsCleared
        )
        return true
    }

    /**
     * Spec 3.2, Printer Identity Matching and Duplicate Printer Detection against what is already
     * saved: a printer that came back on a new address (new DHCP lease) is the same printer when
     * it reports the same MAC or serial. Without this the save keyed on the address alone and
     * left two rows, one of them stale, and the user's favorite and default stayed on the old one.
     * A candidate that reported neither MAC nor serial matches nothing, and neither does a notice.
     */
    internal suspend fun savedRowForSameDevice(candidate: PrinterDevice): PrinterDevice? {
        val key = com.mtolba.printerhubpro.network.DiscoveryIdentityMerge.identityKey(candidate) ?: return null
        return printerDao.getAllOnce().firstOrNull {
            com.mtolba.printerhubpro.network.DiscoveryIdentityMerge.identityKey(it) == key
        }
    }

    /** Records a discovery_history row for genuinely-new discoveries, deduped to one row per printerId per minute. */
    private suspend fun recordDiscoveryHistory(candidate: PrinterDevice, existing: PrinterDevice?) {
        if (existing != null) return
        val printerId = candidate.id
        if (printerId.isBlank()) return
        val now = System.currentTimeMillis()
        val lastInMemory = synchronized(discoveryRecordLock) {
            recentDiscoveryRecordAtByPrinterId[printerId]
        }
        val lastPersisted = runCatching { historyDao.getLastDiscoveryAtForPrinter(printerId) }
            .getOrNull() ?: 0L
        val lastRecordedAt = maxOf(lastInMemory ?: 0L, lastPersisted)
        if (HistoryRecordMapper.isDiscoveryDuplicate(lastRecordedAt, now)) return
        synchronized(discoveryRecordLock) {
            recentDiscoveryRecordAtByPrinterId[printerId] = now
            while (recentDiscoveryRecordAtByPrinterId.size > maxStoredRecentDiscoveryKeys) {
                val oldestKey = recentDiscoveryRecordAtByPrinterId.entries.firstOrNull()?.key ?: break
                recentDiscoveryRecordAtByPrinterId.remove(oldestKey)
            }
        }
        runCatching {
            historyDao.insertDiscoveryRecord(
                DiscoveryRecordEntity(
                    printerId = printerId,
                    ip = candidate.ip,
                    hostname = candidate.hostName.ifBlank { candidate.mdnsName },
                    discoveryChannels = candidate.discoveryChannels,
                    method = HistoryRecordMapper.discoveryMethodFor(
                        candidate.discoveryChannels,
                        candidate.connectionType
                    ),
                    identityJson = JSONObject().apply {
                        put("name", candidate.name)
                        put("brandHint", candidate.brandHint)
                        put("modelHint", candidate.modelHint)
                        put("serialHint", candidate.serialHint)
                        put("macHint", candidate.macHint)
                        put("endpointServiceType", candidate.endpointServiceType)
                    }.toString()
                )
            )
        }
    }

    /**
     * I-5 (spec §3): newest-first discovery-history records for the bridge
     * (getDiscoveryHistory). Pure mapping — every discovery_history row was written
     * by [recordDiscoveryHistory] only for genuinely-new discoveries (rows are
     * skipped for already-known printers), so `wasNew` is true for all persisted
     * rows and the display name falls back to the stored identity/hostname.
     */
    suspend fun discoveryHistory(limit: Int): List<Map<String, Any?>> {
        val boundedLimit = limit.coerceIn(1, 200)
        val records = runCatching { historyDao.getRecentDiscoveryRecords(boundedLimit) }
            .getOrDefault(emptyList())
        return records.map { record ->
            val identity = runCatching { JSONObject(record.identityJson) }.getOrNull()
            val identityName = identity?.optString("name").orEmpty().trim()
            mapOf(
                "id" to record.id,
                "name" to identityName.ifBlank { record.hostname.ifBlank { record.ip } },
                "ip" to record.ip,
                "method" to record.method,
                "discoveredAt" to record.discoveredAt,
                "wasNew" to (record.printerId?.isNotBlank() == true)
            )
        }
    }

    // ---- I-6 (spec §21): per-event notification gates + printer-alert transitions ----

    fun notificationPrefs(): Flow<NotificationPrefs> = settingsStore.notificationPrefs

    suspend fun saveNotificationPrefs(prefs: NotificationPrefs) {
        settingsStore.saveNotificationPrefs(prefs)
    }

    suspend fun notificationPrefsOnce(): NotificationPrefs = settingsStore.notificationPrefsOnce()

    /**
     * Raised from the verify/monitor paths after a real probe: notifies offline /
     * paper-out / toner-low transitions with honest Arabic wording. Fires only on a
     * false→true truth transition, only when the per-event gate AND the master
     * eventNotificationsEnabled switch are on, and never twice in a row for the
     * same degraded state (per-printer last-notified-state map).
     */
    private suspend fun notifyPrinterAlertTransitions(previous: PrinterDevice, current: PrinterDevice) {
        val prefs = runCatching { notificationPrefsOnce() }.getOrNull() ?: return
        val masterEnabled = runCatching { settings.first().eventNotificationsEnabled }.getOrDefault(true)
        // Row 21.2: the gates come from one pure function, so the wiring that reads the stored
        // critical-error switch is covered by a test instead of only by a careful reading. Building
        // them inline here is what let the switch exist with nothing reading it.
        val gates = gatesFromNotificationPrefs(masterEnabled, prefs)
        val request = PrinterAlertTransitions.Request(
            previous = PrinterAlertState.fromTruths(
                onlineTruth = previous.onlineTruth,
                paperTruth = previous.paperTruth,
                consumablesTruth = previous.consumablesTruth,
                errorTruth = previous.errorTruth
            ),
            current = PrinterAlertState.fromTruths(
                onlineTruth = current.onlineTruth,
                paperTruth = current.paperTruth,
                consumablesTruth = current.consumablesTruth,
                errorTruth = current.errorTruth
            ),
            lastNotified = synchronized(alertStateLock) { lastNotifiedAlertStateByPrinterId[current.id] },
            gates = gates
        )
        val alerts = PrinterAlertTransitions.computeAlerts(request)
        if (alerts.isEmpty()) return
        val displayName = current.customName.ifBlank { current.name }
        synchronized(alertStateLock) {
            lastNotifiedAlertStateByPrinterId[current.id] = request.current
            while (lastNotifiedAlertStateByPrinterId.size > maxStoredRecentAlertKeys) {
                val oldestKey = lastNotifiedAlertStateByPrinterId.entries.firstOrNull()?.key ?: break
                lastNotifiedAlertStateByPrinterId.remove(oldestKey)
            }
        }
        runCatching {
            PrinterEventNotifications.ensureChannels(context)
            alerts.forEach { kind ->
                PrinterEventNotifications.notifyPrinterAlert(context, kind, displayName)
            }
        }
    }

    suspend fun testPrinter(printer: PrinterDevice, currentSettings: AppSettings, saveResult: Boolean = true, allowOnlineEnrichment: Boolean = true): PrinterHealthResult {
        val traceId = nextSubmissionId("HEALTH")
        DiagnosticsEngine.log(
            traceId,
            "health",
            "testPrinter started",
            mapOf(
                "printerId" to printer.id,
                "ip" to printer.ip,
                "snmpEnabled" to currentSettings.snmpEnabled.toString()
            )
        )

        val health = PrinterNetworkTools.health(
            ip = printer.ip,
            timeoutMs = currentSettings.timeoutMs,
            snmpEnabled = false, // Rust SNMP owns deep status path in Stage 1 core.
            snmpCommunity = currentSettings.snmpCommunity,
            aggressiveWebFingerprint = currentSettings.advancedWebFingerprint
        )

        val coreBundle = runtimeCoreOrchestrator.probeAndMerge(
            printer = printer,
            timeoutMs = currentSettings.timeoutMs.coerceAtLeast(1200),
            snmpEnabled = currentSettings.snmpEnabled,
            snmpCommunity = currentSettings.snmpCommunity,
            traceId = traceId,
            allowSelfSignedTls = currentSettings.ippAllowSelfSignedTls
        )

        val ippDiagnostic = coreBundle.ippResult
        val endpointClassification = ippDiagnostic?.classification
            ?: coreBundle.printer.endpointClassification.ifBlank { "ReachableButUnconfirmed" }
        val endpointReason = ippDiagnostic?.reason
            ?: coreBundle.printer.endpointReason.ifBlank { "No protocol-level endpoint confirmation available." }

        val updated = coreBundle.printer.copy(
            lastSeen = System.currentTimeMillis(),
            lastPingOk = health.pingOk,
            lastOpenPorts = health.openPorts.joinToString(","),
            responseTimeMs = health.responseMs,
            healthSummary = listOf(
                health.summary,
                "Core: ${coreBundle.printer.onlineTruth}/${coreBundle.printer.reachabilityTruth}"
            ).filter { it.isNotBlank() }.joinToString(" | "),
            webUrl = printer.webUrl.ifBlank { health.webUrl },
            brandHint = listOf(coreBundle.printer.brandHint, health.brand).firstOrNull { it.isNotBlank() }.orEmpty(),
            modelHint = coreBundle.printer.modelHint.ifBlank { health.model },
            modelHintInferred = health.modelInferred.ifBlank { coreBundle.printer.modelHintInferred },
            hostName = health.hostName.ifBlank { coreBundle.printer.hostName },
            mdnsName = health.mdnsName.ifBlank { coreBundle.printer.mdnsName },
            locationHint = health.location.ifBlank { coreBundle.printer.locationHint },
            serialHint = health.serial.ifBlank { coreBundle.printer.serialHint },
            macHint = health.mac.ifBlank { coreBundle.printer.macHint },
            webTitle = health.webTitle.ifBlank { coreBundle.printer.webTitle },
            webServer = health.webServer.ifBlank { coreBundle.printer.webServer },
            snmpSupported = coreBundle.snmpResult?.ok == true || coreBundle.printer.snmpSupported,
            ippSupported = coreBundle.printer.ippSupported || ippDiagnostic?.ok == true,
            endpointClassification = endpointClassification,
            endpointReason = endpointReason,
            lastStatusDetails = listOf(
                coreBundle.printer.lastStatusDetails,
                health.detailLines.joinToString("\n"),
                DiagnosticsEngine.asText(traceId)
            ).filter { it.isNotBlank() }.joinToString("\n")
        )

        if (saveResult) {
            val profiled = PrinterProfileEngine.apply(updated)
            val enriched = if (allowOnlineEnrichment) {
                requestCatalogRefreshIfDue()
                runCatching {
                    onlineIdentityResolver.enrich(
                        profiled,
                        timeoutMs = currentSettings.timeoutMs.coerceIn(1800, 4200)
                    )
                }.getOrDefault(profiled)
            } else {
                profiled
            }
            savePrinter(enriched)
            runCatching { recordDiagnosticHistory(updated, health, traceId) }
            // I-6 (spec §21): raise offline/paper-out/toner-low alerts only after the
            // new truth state is persisted, comparing against the pre-probe row.
            runCatching { notifyPrinterAlertTransitions(printer, updated) }
        }

        return health.copy(
            summary = updated.healthSummary,
            detailLines = health.detailLines + listOf(
                "Core online truth: ${updated.onlineTruth}",
                "Core reachability truth: ${updated.reachabilityTruth}",
                "Endpoint class: ${updated.endpointClassification}",
                "Endpoint reason: ${updated.endpointReason}",
                buildString {
                    append("Probe ladder: ping=")
                    append(if (health.pingOk) "OK" else "FAIL")
                    append("; tcpPorts=")
                    append(health.openPorts.joinToString("/").ifBlank { "none" })
                    append("; ipp=")
                    append(
                        coreBundle.ippResult?.let { if (it.ok) "VERIFIED" else "FAILED" }
                            ?: "SKIPPED(not-an-ipp-endpoint)"
                    )
                    append("; snmp=")
                    append(
                        coreBundle.snmpResult?.let { if (it.ok) "OK" else "FAILED" }
                            ?: if (currentSettings.snmpEnabled) "NO_RESPONSE" else "DISABLED"
                    )
                    append("; pjl=")
                    append(
                        coreBundle.pjlResult?.let { if (it.ok) "IDENTITY_OK" else "FAILED" }
                            ?: "SKIPPED"
                    )
                }
            )
        )
    }

    /** Persists a diagnostics_history row plus (when the probe reported data) a supplies_history snapshot. */
    private suspend fun recordDiagnosticHistory(
        probed: PrinterDevice,
        health: PrinterHealthResult,
        traceId: String
    ) {
        historyDao.insertDiagnosticRun(
            DiagnosticRunEntity(
                printerId = probed.id,
                traceId = traceId,
                healthSummary = probed.healthSummary,
                onlineTruth = probed.onlineTruth,
                reachabilityTruth = probed.reachabilityTruth,
                resultJson = JSONObject().apply {
                    put("pingOk", health.pingOk)
                    put("responseMs", health.responseMs)
                    put("openPorts", JSONArray(health.openPorts))
                    put("summary", health.summary)
                    put("endpointClassification", probed.endpointClassification)
                    put("endpointReason", probed.endpointReason)
                    put("snmpOk", probed.snmpSupported)
                    put("lastStatusDetails", probed.lastStatusDetails)
                }.toString(),
                classification = probed.endpointClassification
            )
        )
        if (HistoryRecordMapper.shouldRecordSupplySnapshot(probed.inkLevelsJson, probed.trayStatusJson)) {
            historyDao.insertSupplySnapshot(
                SupplySnapshotEntity(
                    printerId = probed.id,
                    inkLevelsJson = probed.inkLevelsJson,
                    consumablesTruth = probed.consumablesTruth,
                    tonerStatus = probed.tonerStatus,
                    rawJson = JSONObject().apply {
                        put("trayStatusJson", probed.trayStatusJson)
                        put("inkLevelsJson", probed.inkLevelsJson)
                        put("paperStatus", probed.paperStatus)
                    }.toString()
                )
            )
        }
    }

    suspend fun testIppPrintJob(
        printer: PrinterDevice,
        currentSettings: AppSettings,
        diagnosticPayload: ByteArray = "TolbaPrint IPP diagnostic\n\u000C".toByteArray(Charsets.UTF_8)
    ): RustNetBridge.IppOperationResult {
        val endpoint = resolveIppEndpointConfig(printer)
            ?: return RustNetBridge.IppOperationResult(
                ok = false,
                operation = "Print-Job",
                traceRequestId = "",
                classification = "Unsupported",
                reason = "IPP endpoint is missing for ${printer.customName.ifBlank { printer.name }}",
                scheme = "",
                host = "",
                port = 0,
                path = "",
                endpointUrl = "",
                printerUri = "",
                serviceType = printer.endpointServiceType,
                protocolHint = printer.protocolGuessResolved(),
                httpStatus = 0,
                ippStatusCode = -1,
                ippStatusText = "",
                requestId = 0,
                tcpReachable = false,
                httpPostCount = 0,
                requestHasCopies = false,
                requestHasMediaSource = false,
                requestHasSides = false,
                requestHasPrintColorMode = false,
                requestHasPrintQuality = false,
                requestHasPrintScaling = false,
                requestHasPageRanges = false,
                requestedCopies = 0,
                copiesSupportedReported = false,
                copiesSupportedValues = "",
                attributes = emptyList(),
                jobId = -1,
                error = "Missing endpoint"
            )
        val submissionId = nextSubmissionId("MANUAL_IPP_TEST")
        logPipeline(submissionId, "user action received: manual IPP Print-Job diagnostic")
        val result = sendIppPrintJob(
            printer = printer,
            endpoint = endpoint,
            documentName = "TolbaPrint-Diagnostic",
            mimeType = "text/plain",
            bytes = diagnosticPayload,
            timeoutMs = currentSettings.timeoutMs.coerceAtLeast(5000),
            copies = 1,
            submissionId = submissionId
        )
        val details = buildList {
            add("Manual Print-Job diagnostic: ${if (result.ok) "OK" else "FAILED"}")
            add("Classification: ${result.classification}")
            add("Reason: ${result.reason}")
            add("HTTP status: ${if (result.httpStatus > 0) result.httpStatus else "-"}")
            add(
                "IPP status: ${
                    if (result.ippStatusCode >= 0) {
                        "${result.ippStatusCode} (${result.ippStatusText.ifBlank { "unknown" }})"
                    } else {
                        "-"
                    }
                }"
            )
        }.joinToString("\n")
        savePrinter(
            printer.copy(
                endpointClassification = result.classification,
                endpointReason = result.reason,
                lastStatusDetails = listOf(printer.lastStatusDetails, details).filter { it.isNotBlank() }.joinToString("\n")
            )
        )
        return result
    }

    suspend fun refreshAllPrinters(printers: List<PrinterDevice>, currentSettings: AppSettings): Int {
        printers.forEach { testPrinter(it, currentSettings, saveResult = true) }
        return printers.size
    }


    data class LiveMonitoringCycleSnapshot(
        val printersChecked: Int,
        val jobsUpdated: Int,
        val nextDelayMs: Long,
        val summary: String
    )

    suspend fun performLiveMonitoringCycle(maxPrinters: Int = 12): LiveMonitoringCycleSnapshot {
        val currentSettings = settings.first()
        val now = System.currentTimeMillis()
        val printers = printerDao.getAllOnce()
            .filter { !com.mtolba.printerhubpro.core.DeviceOverrides.hiddenFromPrinterLists(it) }
            .sortedWith(
                compareByDescending<PrinterDevice> { it.isDefault }
                    .thenByDescending { it.isFavorite }
                    .thenBy { lastProbeAgeMs(it, now) }
            )
            .take(maxPrinters.coerceIn(1, 64))

        var checked = 0
        // A probe that ran and got nothing back is a fact about that printer now. It is the only
        // reachability this cycle actually measured, so it is the only one passed on as such.
        val probeUnreachable = mutableSetOf<String>()
        printers.forEach { printer ->
            val shouldProbe = shouldProbePrinterInBackground(printer, now)
            if (shouldProbe) {
                runCatching {
                    val probe = testPrinter(
                        printer = printer,
                        currentSettings = currentSettings,
                        saveResult = true,
                        allowOnlineEnrichment = false
                    )
                    if (!probe.pingOk) probeUnreachable += printer.id
                    applyProbeFreeze(printer.id, probe.pingOk, now)
                    checked += 1
                }.onFailure {
                    probeUnreachable += printer.id
                    applyProbeFreeze(printer.id, false, now)
                }
            }
        }

        val jobsUpdated = reconcileLiveJobs(now, probeUnreachable)
        val nextDelayMs = when {
            jobsUpdated > 0 -> 8_000L
            checked > 0 -> 12_000L
            printers.isNotEmpty() -> 18_000L
            else -> 25_000L
        }
        return LiveMonitoringCycleSnapshot(
            printersChecked = checked,
            jobsUpdated = jobsUpdated,
            nextDelayMs = nextDelayMs,
            summary = "تم فحص $checked طابعة وتحديث $jobsUpdated مهمة"
        )
    }

    suspend fun reconcileLiveJobs(
        now: Long = System.currentTimeMillis(),
        probeUnreachable: Set<String> = emptySet()
    ): Int {
        val printersById = printerDao.getAllOnce().associateBy { it.id }
        val jobs = jobDao.getAllOnce()
        val ippPollingEnabled = runCatching { settings.first().ippJobPollingEnabled }.getOrDefault(true)
        var updatedCount = 0
        jobs.forEach { job ->
            if (isTerminalJobState(job.status)) return@forEach
            val tracked = job.traceId.takeIf { it.isNotBlank() }?.let { JobTrackingEngine.snapshot(it) }
            val trackedFallback = tracked?.let { JobTrackingEngine.apply(job, it) }
            val ippTracking = if (ippPollingEnabled) peekIppJobTracking(job.traceId) else null
            // 34.1: an IPP name on a row carried over a cable is not an IPP job. Only a network IPP job has a
            // printer-side handle to poll, so only that one is frozen instead of estimated.
            val isIppJob = protocolReportsJobState(job.protocolUsed, job.transport)
            val reconciled = when {
                ippTracking != null && ippTracking.jobId > 0 ->
                    pollIppJobState(job, ippTracking, now) ?: trackedFallback
                trackedFallback != null -> trackedFallback
                // IPP jobs without a live tracking handle (e.g. after process death) are
                // frozen at their last truthful state instead of being estimated by time.
                isIppJob -> null
                else -> estimateLiveJob(job, printersById[job.printerId], now)
            }
            if (reconciled != null && reconciled != job) {
                jobDao.upsert(reconciled)
                runCatching { recordJobEventIfTransitioned(job, reconciled) }
                syncedPrinterJobState(reconciled, printersById[reconciled.printerId], now)
                updatedCount += 1
            }
        }
        reportQueueHealth(printersById, probeUnreachable, now)
        return updatedCount
    }

    /**
     * Spec 33.5: one health pass over the queue per monitoring cycle, and the one place the queue's
     * three different truths are written down. Logged rather than shown: the held-jobs screen is
     * another slice's, and a report nobody reads yet is still worth taking, because the alternative
     * is a queue that looks frozen from every angle.
     *
     * @param probeUnreachable printers this cycle probed and got nothing back from
     * @param nowMs the clock reading of the cycle
     */
    /**
     * 34.13 / 33.6: a printer that was probed and did not answer stops taking new queue units, and one that answers
     * again is released, but only a freeze this probe set itself (a freeze by the user or by an unknown outcome
     * stays until that cause is cleared). Each change is written to the audit trail with its reason code.
     */
    private fun applyProbeFreeze(printerId: String, pingOk: Boolean, nowMs: Long) {
        val action = ProbeFreezeRules.decide(pingOk, printJobQueue.freezeReason(printerId))
        val entry = when (action) {
            ProbeFreezeRules.Action.FREEZE ->
                if (sendFreezes.freeze(printerId, ProbeFreezeRules.REASON))
                    com.mtolba.printerhubpro.printing.PrintQueueHealth.automaticDecision(
                        nowMs, "printer:$printerId", "froze new sends", listOf(ProbeFreezeRules.CODE_UNREACHABLE)
                    ) else null
            ProbeFreezeRules.Action.UNFREEZE ->
                if (sendFreezes.unfreeze(printerId))
                    com.mtolba.printerhubpro.printing.PrintQueueHealth.automaticDecision(
                        nowMs, "printer:$printerId", "released new sends", listOf(ProbeFreezeRules.CODE_ANSWERED_AGAIN)
                    ) else null
            ProbeFreezeRules.Action.NONE -> null
        }
        if (entry != null) queueAuditStore.append(listOf(entry))
    }

    /**
     * 33.1: one row per queued job with a progress figure that is either the printer's own or confirmed pages from
     * the journal, and no figure at all when neither exists. The queue id is the submission key; the printer's
     * figure is read from the tracking snapshot under the same key and only counts when the printer reported it.
     */
    fun queueRows(): Map<String, Any?> = mapOf(
        "ok" to true,
        "rows" to printJobQueue.snapshot().map { job ->
            val event = JobTrackingEngine.snapshot(job.id)
            val printerPercent = event?.takeIf { it.statusSource == "PRINTER" && !it.truthfulEstimate }?.progressPercent
            val progress = com.mtolba.printerhubpro.printing.QueueProgress.of(printerPercent, jobJournal.progressOf(job.id))
            mapOf(
                "id" to job.id,
                "printerId" to job.printerId,
                "state" to job.state.name,
                "priority" to job.priority.name,
                "percent" to progress.percent,
                "progressSource" to progress.source.name,
                "printerFrozen" to printJobQueue.isPrinterFrozen(job.printerId),
                "frozenReason" to printJobQueue.freezeReason(job.printerId)
            )
        }
    )

    /**
     * 33.4: the needs recorded for each queued submission. Journal checkpoint first; for a key with none, the newest
     * decision record for that submission key, decoded by the one existing decoder (readNeeds). A key with neither,
     * or whose stored needs are unusable (toJobNeeds() is null), is absent from the map, so the caller reports
     * "needs not recorded" instead of guessing an empty JobNeeds. The queue id is the submission key.
     */
    suspend fun recordedNeedsFor(submissionKeys: List<String>): Map<String, com.mtolba.printerhubpro.printing.JobNeeds> {
        if (submissionKeys.isEmpty()) return emptyMap()
        val fromJournal = submissionKeys.mapNotNull { key ->
            jobJournal.get(key)?.needs?.toJobNeeds()?.let { key to it }
        }.toMap()
        val missing = submissionKeys.filter { it !in fromJournal }
        if (missing.isEmpty()) return fromJournal
        val fromDecisions = printDecisionHistory(limit = 500, printerId = null)
            .filter { it.submissionKey in missing }
            .sortedByDescending { it.createdAt }
            .distinctBy { it.submissionKey }
            .mapNotNull { rec ->
                decodeRecordedNeeds(rec.needsJson)?.let { rec.submissionKey!! to it }
            }.toMap()
        return fromJournal + fromDecisions
    }

    // The single decoder for the stored needs shape is readNeeds (JobCheckpointJournal.kt); no second parser here.
    private fun decodeRecordedNeeds(json: String?): com.mtolba.printerhubpro.printing.JobNeeds? {
        val o = runCatching { org.json.JSONObject(json ?: return null) }.getOrNull() ?: return null
        return readNeeds(o)?.toJobNeeds()
    }

    private fun reportQueueHealth(
        printersById: Map<String, PrinterDevice>,
        probeUnreachable: Set<String>,
        nowMs: Long
    ) {
        val next = printJobQueue.snapshot()
        // A printer that has never reported its state cannot vouch for a job on it, and it has not
        // lost a connection either - nothing was ever known. It is kept out of the health verdict
        // entirely and handed to the digest as its own set, so a job on such a printer reads as
        // unmeasured rather than as LOST_CONNECTION. Only a probe that actually ran and got nothing
        // back is allowed to say a connection failed.
        val pollUnreachable = printersById.values
            .filter { it.onlineTruth == PrinterOnlineState.NOT_REPORTED.name }
            .mapTo(mutableSetOf()) { it.id }
        val report = queueHealth.observe(
            previous = PrintJobQueueHolder.lastHealthSnapshot,
            next = next,
            noProgressAfterMs = queueNoProgressAfterMs,
            probeUnreachable = probeUnreachable,
            // Deliberately empty: health() merges the two sets into one LOST_CONNECTION verdict, and
            // "never reported" is not that verdict. The never-reported printers go to the digest
            // below, which says what is actually known about them.
            pollUnreachable = emptySet()
        )
        PrintJobQueueHolder.lastHealthSnapshot = next
        val lines = QueueHealthDigest.digest(
            report = report,
            jobs = next,
            activeCheckpoints = jobJournal.active(),
            nowMs = nowMs,
            neverReportedPrinters = pollUnreachable
        )
        // 33.5: keep the pass, not only the log, so the queue screen can read it through getQueueHealth.
        com.mtolba.printerhubpro.printing.QueueRuntime.publishHealth(
            atMs = nowMs,
            lines = lines.map {
                com.mtolba.printerhubpro.printing.QueueRuntime.HealthLine(
                    jobId = it.jobId,
                    printerId = it.printerId,
                    kind = it.kind.name,
                    health = it.health?.name,
                    detail = it.detail
                )
            },
            attemptsUnknown = report.attemptsUnknown
        )
        lines.forEach { line ->
            if (line.kind == QueueHealthDigest.Kind.MOVING) return@forEach
            logPipeline(
                "QUEUE_HEALTH",
                "job=${line.jobId} printer=${line.printerId} kind=${line.kind} health=${line.health?.name ?: "none"} ${line.detail}"
            )
        }
        // health() counts a missing retry count as zero attempts, which is the claim "never
        // retried". Say when that claim has nothing behind it instead of passing it on.
        if (report.attemptsUnknown.isNotEmpty()) {
            logPipeline(
                "QUEUE_HEALTH",
                "retry count unknown for ${report.attemptsUnknown.size} job(s): ${report.attemptsUnknown.joinToString(",")}"
            )
        }
        report.audit.forEach { entry ->
            logPipeline("QUEUE_HEALTH", "audit kind=${entry.kind} job=${entry.jobId} ${entry.detail}")
        }
    }

    /** Persists a job_events row only when the live reconcile actually moved the lifecycle state. */
    private suspend fun recordJobEventIfTransitioned(previous: PrintJob, reconciled: PrintJob) {
        if (!HistoryRecordMapper.shouldRecordJobEvent(previous.lifecycleState, reconciled.lifecycleState)) {
            return
        }
        historyDao.insertJobEvent(
            JobEventEntity(
                jobId = reconciled.id,
                traceId = reconciled.traceId,
                state = reconciled.lifecycleState,
                statusSource = reconciled.statusSource,
                truthfulEstimate = reconciled.truthfulEstimate,
                progressPercent = reconciled.progressPercent,
                message = HistoryRecordMapper.jobEventTransitionMessage(
                    previous.lifecycleState,
                    reconciled.lifecycleState
                )
            )
        )
        notifyJobTransitionIfEnabled(reconciled)
    }

    private suspend fun notifyJobTransitionIfEnabled(job: PrintJob) {
        if (!runCatching { settings.first().eventNotificationsEnabled }.getOrDefault(true)) return
        // 21.2: which notification this transition is, and whether the user's per-type switch allows it, is
        // decided by JobNotificationRules (pure, tested). A completion that is not a printer-confirmed
        // completion is an "accepted" notification there, never "completed".
        val prefs = runCatching { notificationPrefsOnce() }.getOrDefault(com.mtolba.printerhubpro.data.NotificationPrefs())
        if (JobNotificationRules.decide(job.lifecycleState, job.statusSource, job.truthfulEstimate, prefs) == null) return
        runCatching {
            PrinterEventNotifications.ensureChannels(context)
            PrinterEventNotifications.notifyJobTransition(context, job)
        }
    }

    private suspend fun pollIppJobState(
        job: PrintJob,
        tracking: IppJobTrackingInfo,
        now: Long
    ): PrintJob? {
        if (now < tracking.nextPollAtMs) return null
        if (now - tracking.submittedAtMs > ippPollGiveUpAgeMs) {
            removeIppJobTracking(job.traceId)
            return null
        }
        if (!HostShape.isHostShaped(tracking.host)) {
            removeIppJobTracking(job.traceId)
            return null
        }
        // 0 means the page total was never measured. With no expectation there is nothing to compare
        // the printer's own job-impressions-completed against, and IppJobStateMapper.progressFromImpressions
        // already keeps the previous progress when the expectation is 0 instead of dividing by it.
        val expectedImpressions = if (tracking.pageCount > 0) {
            tracking.pageCount * tracking.copies.coerceAtLeast(1)
        } else {
            0
        }
        val result = runCatching {
            ippGetJobAttributesCall(
                RustNetBridge.IppEndpoint(
                    host = tracking.host,
                    port = tracking.port,
                    path = tracking.path,
                    serviceType = tracking.serviceType,
                    protocolHint = tracking.protocolHint,
                    allowSelfSignedTls = tracking.allowSelfSignedTls
                ),
                tracking.jobId,
                4000,
                "IPP_POLL_${job.traceId}"
            )
        }.onFailure { error ->
            logPipeline(
                job.traceId,
                "ipp poll bridge error jobId=${tracking.jobId} error=${error.message ?: error.javaClass.simpleName}"
            )
        }.getOrNull()

        if (result == null || !result.ok) {
            val notFound = result != null &&
                (result.ippStatusCode == 0x0406 || result.ippStatusCode == 0x0404 || result.ippStatusCode == 0x0407)
            synchronized(ippJobTrackingLock) {
                if (notFound) {
                    tracking.notFoundStreak += 1
                    tracking.consecutiveFailures = 0
                } else {
                    tracking.consecutiveFailures += 1
                }
                tracking.nextPollAtMs = now + ippPollIntervalFailureMs
            }
            if (notFound && tracking.notFoundStreak >= 2) {
                removeIppJobTracking(job.traceId)
                // Printers purge finished jobs from their queues; a job we saw accepted that
                // is now consistently unknown is treated as completed (CUPS-style inference),
                // with truthfulEstimate=true because it is an inference, not a direct report.
                logPipeline(
                    job.traceId,
                    "ipp poll job purged by printer -> completed inference jobId=${tracking.jobId} notFoundStreak=${tracking.notFoundStreak}"
                )
                // CUPS-style purged⇒completed inference: truthfulEstimate=true because
                // it is an inference, not a direct printer report.
                return JobTrackingEngine.apply(
                    job,
                    JobTrackingEngine.markCompletedByInference(
                        job.traceId,
                        message = "أفاد استعلام IPP أن الطابعة لم تعد تحتفظ بالمهمة (job-id=${tracking.jobId})؛ اعتُبرت مكتملة وفق السلوك القياسي للطابعات في حذف المهام المنتهية.",
                        // The job-id is in the sentence, so it is in the keyed line's values too: the screen says
                        // which job the printer dropped rather than "the job".
                        messageKey = JobMessageKeys.JOB_GONE_FROM_QUEUE,
                        messageParams = "{\"jobId\":\"${tracking.jobId}\"}"
                    )
                )
            }
            if (tracking.consecutiveFailures >= ippPollMaxConsecutiveFailures) {
                removeIppJobTracking(job.traceId)
                // Keep the last confirmed state visible and stop the fallback estimator from
                // fabricating completion for this row.
                JobTrackingEngine.markPrinting(
                    job.traceId,
                    job.progressPercent.coerceAtLeast(10).coerceAtMost(95),
                    truthfulEstimate = false,
                    message = "توقفت المتابعة الفعلية عبر IPP بعد فشل متكرر في الوصول للطابعة؛ تُعرض آخر حالة تم تأكيدها.",
                    messageKey = JobMessageKeys.TRACKING_STOPPED
                )
                logPipeline(
                    job.traceId,
                    "ipp poll gave up after ${tracking.consecutiveFailures} consecutive failures; job keeps last truthful state"
                )
            }
            return null
        }

        val impressions = result.attributes
            .firstOrNull { it.name.equals("job-impressions-completed", true) }
            ?.value?.trim()?.toIntOrNull()
        val mapped = IppJobStateMapper.map(
            ippJobState = result.jobState,
            previousProgress = job.progressPercent,
            impressionsCompleted = impressions,
            expectedImpressions = expectedImpressions
        )
        synchronized(ippJobTrackingLock) {
            tracking.pollsCompleted += 1
            tracking.consecutiveFailures = 0
            tracking.notFoundStreak = 0
            tracking.lastJobState = result.jobState
            tracking.nextPollAtMs = now + ippPollIntervalActiveMs
        }
        if (mapped == null) {
            logPipeline(job.traceId, "ipp poll returned unmapped job-state=${result.jobState} jobId=${tracking.jobId}")
            return null
        }
        if (mapped.terminal) {
            removeIppJobTracking(job.traceId)
        }
        // The state's RFC 8011 name is for the log line and the journal's evidence string, nothing else.
        // It is read from the native engine, so it is resolved once and safely: a name that cannot be read
        // must not abort a poll that already holds the printer's answer. The fallback is the raw number,
        // which is still truthful and never a name this app made up.
        val stateName = runCatching { IppJobStateMapper.jobStateName(result.jobState) }
            .getOrDefault("state-${result.jobState}")
        logPipeline(
            job.traceId,
            "ipp poll jobId=${tracking.jobId} state=$stateName progress=${mapped.progressPercent} terminal=${mapped.terminal} http=${result.httpStatus} ipp=${result.ippStatusCode}:${result.ippStatusText}"
        )
        val applied = JobTrackingEngine.apply(
            job,
            JobTrackingEngine.JobEvent(
                traceId = job.traceId,
                state = mapped.state,
                progressPercent = mapped.progressPercent,
                truthfulEstimate = mapped.truthfulEstimate,
                statusSource = "PRINTER",
                updatedAt = now,
                message = mapped.message
            )
        )
        // 11.2: Completed Pages only when the printer confirmed it. The source is job-media-sheets-completed, the
        // printer's own count of sheets. job-impressions-completed counts sides, so a duplex job would show half the
        // pages, and it is never used here. Stored only for a job the printer reported complete, never for an
        // inference, and left null when the printer does not report the attribute.
        val sheets = result.attributes
            .firstOrNull { it.name.equals("job-media-sheets-completed", true) }
            ?.value?.trim()?.toIntOrNull()
        val printerConfirmedComplete = mapped.terminal && !mapped.truthfulEstimate &&
            (mapped.state == JobStatus.COMPLETED || mapped.state == JobStatus.SUCCESS)
        recordJournalFromPrinter(job, tracking, mapped, stateName, printerConfirmedComplete, impressions)
        return if (printerConfirmedComplete && sheets != null && sheets >= 0 && applied.confirmedPages == null) {
            applied.copy(confirmedPages = sheets)
        } else applied
    }

    /**
     * 34.1 / 34.7: the two journal states that had no writer, written from the printer's own status answer.
     *
     * Where the evidence comes from, and why these points are live:
     *  * PRINTING - IppJobStateMapper maps IPP job-state 5 (processing) and 6 (processing-stopped) to
     *    JobStatus.PRINTING, and this poll is the only place that mapping is consumed. pollIppJobState is called
     *    from reconcileLiveJobs (PrinterRepository), which LiveStatusMonitorService calls on its running loop and
     *    which the repository's own status refresh also calls - not a test-only or dead path.
     *  * COMPLETED - the same poll, only when the answer is terminal, is a direct printer report
     *    (truthfulEstimate false) and says completed or success. That is the same condition the row already used
     *    to store confirmedPages, so the journal and the job row cannot disagree about what "confirmed" means.
     *
     * PRINTING is written when the PRINTER says it is executing the job, not when the transport starts sending
     * bytes. CheckpointStage.PRINTING means exactly the former, and writing it at submit time would say the
     * printer is printing for a job it has only accepted - the same guess the stage table exists to prevent.
     *
     * Only IPP has a status channel, so no RAW, LPD, USB or Bluetooth job can reach these states from here; those
     * jobs stay ACCEPTED, which is all the app actually knows about them. A blank key (a record built before this
     * field existed) writes nothing. Failures are logged and never break the poll.
     *
     * The decision itself is [applyPrinterJournalEvidence] in the printing package, so the journal side can be
     * tested without building a repository.
     */
    private suspend fun recordJournalFromPrinter(
        job: PrintJob,
        tracking: IppJobTrackingInfo,
        mapped: com.mtolba.printerhubpro.core.IppJobStateMapper.MappedJobState,
        stateName: String,
        confirmedComplete: Boolean,
        impressionsCompleted: Int? = null
    ) {
        runCatching {
            // The journal writes a file; the poll runs inside a service loop, so this stays off the caller's
            // dispatcher for the same reason the send path's journal write does.
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                applyPrinterJournalEvidence(
                    journal = jobJournal,
                    submissionKey = tracking.submissionKey,
                    state = mapped.state,
                    confirmedComplete = confirmedComplete,
                    evidence = "IPP Get-Job-Attributes jobId=${tracking.jobId} state=$stateName",
                    impressionsCompleted = impressionsCompleted
                )
            }
        }.onFailure { error ->
            logPipeline(job.traceId, "journal update from printer failed: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    /**
     * 34.2: records the pages of the copies a transport has actually written, as units submitted.
     *
     * Called after the write returns, per copy, so a cancel or a failure between copies leaves the
     * copies that did go out recorded. [unitsAreWholeSubmission] is false for a submission that sends
     * more than one document: the plan counts the whole submission, the transports send each file
     * separately and in an order the plan's units do not follow, so nothing is recorded for those
     * instead of naming pages the plan never saw.
     */
    private fun journalCopiesSubmitted(
        unitsAreWholeSubmission: Boolean,
        submissionKey: String,
        firstCopy: Int,
        lastCopy: Int = firstCopy
    ) {
        if (!unitsAreWholeSubmission || submissionKey.isBlank()) return
        for (copy in firstCopy..lastCopy) recordSubmittedCopy(jobJournal, submissionKey, copy)
    }

    private suspend fun syncedPrinterJobState(job: PrintJob, printer: PrinterDevice?, now: Long) {
        if (printer == null || job.traceId.isBlank()) return
        val lifecycle = job.lifecycleState.ifBlank { job.status }
        val payload = JSONObject().apply {
            put("traceId", job.traceId)
            put("state", lifecycle)
            put("progressPercent", job.progressPercent)
            put("truthfulEstimate", job.truthfulEstimate)
            put("statusSource", job.statusSource)
            put("updatedAt", now)
            put("message", job.message)
        }.toString()
        val newStatus = when (lifecycle) {
            JobStatus.PRINTING.name -> PrinterOnlineState.BUSY.name
            JobStatus.SPOOLING.name, JobStatus.SUBMITTED.name, JobStatus.QUEUED.name,
            JobStatus.PENDING.name, JobStatus.UNKNOWN.name -> printer.status
            JobStatus.COMPLETED.name, JobStatus.SUCCESS.name -> PrinterOnlineState.ONLINE.name
            JobStatus.FAILED.name, JobStatus.CANCELED.name -> printer.status
            else -> printer.status
        }
        val confirmedCompletion = (lifecycle == JobStatus.COMPLETED.name || lifecycle == JobStatus.SUCCESS.name) &&
            !job.truthfulEstimate && job.statusSource.equals("PRINTER", true)
        printerDao.upsert(
            printer.copy(
                status = newStatus,
                jobTrackingJson = payload,
                lastSeen = now,
                lastSuccessAt = if (confirmedCompletion) now else printer.lastSuccessAt
            )
        )
    }

    private fun estimateLiveJob(job: PrintJob, printer: PrinterDevice?, now: Long): PrintJob? {
        val startedAt = when {
            job.submittedAt > 0L -> job.submittedAt
            job.createdAt > 0L -> job.createdAt
            else -> now
        }
        val elapsed = (now - startedAt).coerceAtLeast(0L)
        val copyFactor = job.copies.coerceAtLeast(1)
        // 0 is not known: estimate from the copies alone rather than pretending the document is one page.
        val estimatedTotal = if (job.pageCount > 0) {
            (18_000L + (job.pageCount * copyFactor * 7_500L)).coerceIn(20_000L, 240_000L)
        } else {
            (18_000L + (copyFactor * 7_500L)).coerceIn(20_000L, 240_000L)
        }
        val printerState = printer?.let { parseOnlineState(it.status) } ?: PrinterOnlineState.UNKNOWN

        val event = when {
            printerState == PrinterOnlineState.OFFLINE && elapsed > 35_000L -> JobTrackingEngine.markFailed(
                job.traceId.ifBlank { "JOB-${job.id.take(8)}" },
                "فشلت المتابعة الحية: الطابعة أصبحت غير متصلة أثناء انتظار إنهاء المهمة."
            )
            elapsed < 5_000L -> JobTrackingEngine.markEstimatedSubmitted(
                job.traceId.ifBlank { "JOB-${job.id.take(8)}" },
                "يُقدَّر أن المهمة قيد التمرير لمسار الطباعة (تقدير زمني بدون تأكيد الطابعة)."
            )
            elapsed < 15_000L -> JobTrackingEngine.markSpooling(
                job.traceId.ifBlank { "JOB-${job.id.take(8)}" },
                progressPercent = (12 + ((elapsed - 5_000L) / 500L).toInt()).coerceIn(10, 28),
                truthfulEstimate = true,
                message = "جارٍ تجهيز المهمة وإرسالها للطابعة."
            )
            elapsed < estimatedTotal -> {
                val ratio = ((elapsed - 15_000L).toDouble() / (estimatedTotal - 15_000L).toDouble()).coerceIn(0.0, 1.0)
                val progress = (30 + (ratio * 65.0).toInt()).coerceIn(30, 95)
                JobTrackingEngine.markPrinting(
                    job.traceId.ifBlank { "JOB-${job.id.take(8)}" },
                    progressPercent = progress,
                    truthfulEstimate = true,
                    message = if (printerState == PrinterOnlineState.BUSY) {
                        "الطابعة مشغولة والمهمة قيد التنفيذ."
                    } else {
                        "التطبيق يتابع المهمة حاليًا ويقدّر تقدمها بناءً على الزمن والحالة."
                    }
                )
            }
            // NO time-based fabricated completion: without printer evidence (IPP
            // job-state or purged⇒completed inference) the job never auto-completes.
            // It stays at its last estimated state with an honest unverified note;
            // only user action (cancel/retry) can move it forward.
            else -> JobTrackingEngine.markPrinting(
                job.traceId.ifBlank { "JOB-${job.id.take(8)}" },
                progressPercent = 95,
                truthfulEstimate = true,
                message = "لا يمكن تأكيد اكتمال المهمة تلقائيًا لهذا البروتوكول (لا يوجد تقرير من الطابعة)؛ تحقق من الطابعة أو أعد المحاولة يدويًا.",
                messageKey = JobMessageKeys.COMPLETION_UNCONFIRMED
            )
        }
        return JobTrackingEngine.apply(job, event)
    }

    private fun isTerminalJobState(status: String): Boolean {
        return status in setOf(JobStatus.SUCCESS.name, JobStatus.COMPLETED.name, JobStatus.FAILED.name, JobStatus.CANCELED.name)
    }

    private fun shouldProbePrinterInBackground(printer: PrinterDevice, now: Long): Boolean {
        return BackgroundProbeSchedule.due(
            ageMs = lastProbeAgeMs(printer, now),
            endpointPort = printer.endpointPort,
            state = parseOnlineState(printer.status),
            lastPingOk = printer.lastPingOk
        )
    }

    /** How old a probe may get before the background monitor probes again. The usability window uses the same number. */
    private fun backgroundProbeIntervalMs(printer: PrinterDevice): Long =
        BackgroundProbeSchedule.intervalMs(printer.endpointPort, parseOnlineState(printer.status), printer.lastPingOk)

    private fun lastProbeAgeMs(printer: PrinterDevice, now: Long): Long {
        val anchor = maxOf(printer.lastSeen, printer.lastCapabilitiesSync, printer.lastSuccessAt)
        return now - anchor.coerceAtLeast(0L)
    }

    suspend fun saveSettings(settings: AppSettings) {
        settingsStore.save(settings)
        if (settings.localWebServiceEnabled) {
            startLocalWebService(
                port = settings.localWebServicePort,
                requirePairing = settings.localWebServicePairingRequired
            )
        } else {
            stopLocalWebService()
        }
    }

    fun startLocalWebService(
        port: Int = 18737,
        requirePairing: Boolean = true
    ): LocalWebServiceBackend.RuntimeState {
        val config = LocalWebServiceBackend.Config(
            host = "0.0.0.0",
            port = port.coerceIn(1025, 65535),
            enabled = true,
            requirePairing = requirePairing
        )
        val state = localWebServiceBackend.start(config)
        // S-4 (spec §22 add): the pairing code is a secret — it must never reach
        // DiagnosticsEngine (its traces are served over GET /api/diagnostics/...).
        DiagnosticsEngine.log(
            "WEB_SERVICE",
            "web",
            "local web service start",
            mapOf(
                "running" to state.running.toString(),
                "port" to state.port.toString(),
                "pairingRequired" to config.requirePairing.toString(),
                "pairingCodeIssued" to state.pairingCode.isNotBlank().toString()
            )
        )
        return state
    }

    fun stopLocalWebService(): LocalWebServiceBackend.RuntimeState {
        val state = localWebServiceBackend.stop()
        DiagnosticsEngine.log("WEB_SERVICE", "web", "local web service stopped", mapOf("running" to state.running.toString()))
        return state
    }

    fun localWebServiceState(): LocalWebServiceBackend.RuntimeState = localWebServiceBackend.state()

    fun localWebConsoleHintUrl(port: Int = localWebServiceState().port): String {
        val ip = localIpv4Address()
        return if (ip.isBlank()) {
            "http://<phone-ip>:$port"
        } else {
            "http://$ip:$port"
        }
    }

    private fun localIpv4Address(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            interfaces
                .asSequence()
                .filter { !it.isLoopback && it.isUp }
                .flatMap { it.inetAddresses.toList().asSequence() }
                .mapNotNull { address ->
                    val host = address.hostAddress.orEmpty()
                    if (address.isLoopbackAddress || host.contains(':')) null else host
                }
                .firstOrNull()
        }.getOrNull().orEmpty()
    }

    fun hasAiApiKey(providerId: String): Boolean = aiSettingsRepository.hasStoredApiKey(providerId)

    fun aiMaskedKeyPreview(providerId: String): String = aiSettingsRepository.maskedKeyPreview(providerId)

    fun saveAiApiKey(providerId: String, apiKey: String): Result<Unit> {
        val id = providerId.trim()
        if (id.isEmpty()) return Result.failure(AiKeyRefusal(AiKeyRefusal.NO_PROVIDER))
        // A key is stored only after the user has agreed for this provider (consent first, key second).
        // The key is for the assistant as well as the brain path, so the full set is required.
        val consented = cloudConsentStore.isCloudAllowedFor(
            id,
            com.mtolba.printerhubpro.brain.cloud.CloudSchemas.assistantClasses
        )
        if (!consented) return Result.failure(AiKeyRefusal(AiKeyRefusal.CONSENT_REQUIRED))
        return aiSettingsRepository.saveApiKey(id, apiKey)
    }

    // Removing the key also withdraws consent: the two are one switch for the user.
    fun clearAiApiKey(providerId: String): Result<Unit> {
        // An unreadable store cannot delete one entry: deleting the whole file is the only way
        // back to a state where the user can type a key again. Nothing in it can be decrypted.
        val cleared = if (aiSettingsRepository.keyState(providerId) is AiKeyState.Unreadable) {
            if (aiSettingsRepository.resetUnreadable()) Result.success(Unit)
            else Result.failure(AiKeyRefusal(AiKeyRefusal.STORE_RESET_FAILED))
        } else {
            aiSettingsRepository.clearApiKey(providerId)
        }
        val revoked = cloudConsentStore.revoke()
        return when {
            cleared.isFailure -> cleared
            !revoked -> Result.failure(AiKeyRefusal(AiKeyRefusal.CONSENT_WITHDRAW_FAILED))
            else -> cleared
        }
    }

    /** Records the user's consent for one provider and the data classes on the consent screen. */
    fun grantCloudConsent(providerId: String): Boolean {
        val id = providerId.trim()
        if (id.isEmpty()) return false
        return cloudConsentStore.grant(
            id,
            com.mtolba.printerhubpro.brain.cloud.CloudSchemas.assistantClasses,
            System.currentTimeMillis()
        )
    }

    fun cloudKeyState(providerId: String): AiKeyState = aiSettingsRepository.keyState(providerId)

    /** Builds the gateway the brain's CloudProvider uses. The router supplies the live env checks. */
    fun createCloudGateway(
        isEnabled: () -> Boolean,
        activeProviderId: () -> String,
        isOnline: () -> Boolean,
        timeoutMs: Long = 4_000L
    ): com.mtolba.printerhubpro.brain.cloud.CloudGateway {
        return com.mtolba.printerhubpro.brain.cloud.CloudGateway(
            consent = cloudConsentStore,
            isEnabled = isEnabled,
            activeProviderId = activeProviderId,
            keyState = { id ->
                when (aiSettingsRepository.keyState(id)) {
                    is AiKeyState.Present -> com.mtolba.printerhubpro.brain.cloud.KeyState.PRESENT
                    AiKeyState.Absent -> com.mtolba.printerhubpro.brain.cloud.KeyState.ABSENT
                    AiKeyState.Unreadable -> com.mtolba.printerhubpro.brain.cloud.KeyState.UNREADABLE
                }
            },
            isOnline = isOnline,
            transport = com.mtolba.printerhubpro.brain.cloud.AiServiceTransport(aiService) {
                settingsStore.settings.first()
            },
            timeoutMs = timeoutMs
        )
    }

    suspend fun checkAiAvailability(settingsOverride: AppSettings? = null): AiAvailabilitySnapshot {
        val current = settingsOverride ?: settingsStore.settings.first()
        return aiAvailabilityService.evaluate(current, health = null)
    }

    suspend fun runAiHealthCheck(settingsOverride: AppSettings? = null): AiAvailabilitySnapshot {
        val current = settingsOverride ?: settingsStore.settings.first()
        return aiService.checkHealth(current)
    }

    suspend fun aiExplainPrinter(
        printer: PrinterDevice,
        settingsOverride: AppSettings? = null
    ): Result<AiExplainResponse> {
        val current = settingsOverride ?: settingsStore.settings.first()
        val latestJob = jobDao.getAllOnce()
            .filter { it.printerId == printer.id || it.printerIp == printer.ip }
            .maxByOrNull { it.createdAt }
        val traceId = newAiTraceId("AI_PRINTER")
        val request = AiExplainRequest(
            identity = printer.toIdentitySnapshot(),
            capabilities = printer.toCapabilitySnapshot(),
            status = printer.toStatusSnapshot(),
            diagnostics = printer.toDiagnosticSnapshot(traceId),
            recentAttempt = latestJob?.toAttemptSnapshot(),
            includeRawDocumentContent = false
        )
        return aiService.explain(
            settings = current,
            request = request,
            traceId = traceId
        )
    }


    suspend fun aiChatWithPrinter(
        printer: PrinterDevice?,
        message: String,
        history: List<AiChatMessage>,
        settingsOverride: AppSettings? = null
    ): Result<AiChatResponse> {
        val current = settingsOverride ?: settingsStore.settings.first()
        val traceId = newAiTraceId("AI_CHAT")
        val relatedJobs = jobDao.getAllOnce()
            .filter { job ->
                printer == null || job.printerId == printer.id || (printer.ip.isNotBlank() && job.printerIp == printer.ip)
            }
            .sortedByDescending { it.createdAt }
            .take(6)
            .map { it.toAttemptSnapshot() }
        val request = AiChatRequest(
            printer = printer?.toIdentitySnapshot(),
            status = printer?.toStatusSnapshot(),
            diagnostics = printer?.toDiagnosticSnapshot(traceId),
            recentJobs = relatedJobs,
            history = history,
            userMessage = message.trim()
        )
        return aiService.chat(
            settings = current,
            request = request,
            traceId = traceId
        )
    }

    suspend fun printTextToFavorites(
        favorites: List<PrinterDevice>,
        text: String,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        val targets = favorites.filter { it.isFavorite || it.isDefault }
        if (targets.isEmpty()) return Result.failure(IllegalStateException("No favorite printers"))
        return runCatching {
            targets.forEach { printText(it, text, protocol, payload, currentSettings).getOrThrow() }
        }
    }

    suspend fun printFilesToFavorites(
        favorites: List<PrinterDevice>,
        resolver: ContentResolver,
        uris: List<Uri>,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        val targets = favorites.filter { it.isFavorite || it.isDefault }
        if (targets.isEmpty()) return Result.failure(IllegalStateException("No favorite printers"))
        return runCatching {
            targets.forEach { printFiles(it, resolver, uris, protocol, payload, currentSettings).getOrThrow() }
        }
    }

    suspend fun rescanPrinter(printer: PrinterDevice, currentSettings: AppSettings): PrinterHealthResult {
        return testPrinter(printer, currentSettings, saveResult = true)
    }

    suspend fun printText(
        printer: PrinterDevice,
        text: String,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null,
        /**
         * Spec 32/34: what this job needs (pages, size, colour, duplex...), written to the journal
         * between begin and markSending so a recovery can plan from it. Null means the caller did
         * not know; nothing is then recorded and nothing is defaulted.
         */
        needs: RecordedJobNeeds? = null
    ): Result<Unit> {
        // 32.5 follow-on: the address rule decides whether there is anywhere to send this at all, and it
        // is the same rule the Wi-Fi Direct rows are judged by (PrinterAddressUsability). The check this
        // replaces was dead for the one row it was written for: a peer sits on 0.0.0.0 and holds its MAC in
        // connectionAddress, which is never blank, so it passed here, reached fallbackSequence with no
        // protocol resolved, and failed there saying the printer had reported no protocol - when the app
        // had never asked it anything, because a MAC is an identifier and not an address to dial.
        if (!PrinterAddressUsability.hasUsableAddress(printer)) {
            android.util.Log.w("PrinterRepository", "Printer ${printer.name} has no usable address")
            return Result.failure(IllegalStateException(
                PrinterAddressUsability.refusalMessage(printer)
            ))
        }
        
        val safePayload = payload.withSafeCopies()
        val documentHash = sha1Hex(text.toByteArray(Charsets.UTF_8))
        val submissionKey = buildSubmissionKey(
            printer = printer,
            kind = "TEXT",
            protocol = protocol,
            payload = safePayload,
            documentIdentity = documentHash
        )
        val submissionId = safePayload.requestTraceId.takeIf { it.isNotBlank() } ?: nextSubmissionId("TEXT")
        val trackedPayload = safePayload.copy(requestTraceId = submissionId)
        logPipeline(
            submissionId,
            "user action received: printText printer=${printer.customName.ifBlank { printer.name }} (${printer.id}) requestedProtocol=${protocol.name} copies=${safePayload.copies}"
        )
        logPipeline(submissionId, "submission request created key=$submissionKey")
        rememberAttempt(submissionKey, printer.id, "Text", documentHash, safePayload)
        return runWithSubmissionGuard(
            submissionKey,
            settings = safePayload.toJobSettingsRequest(),
            scalingMode = safePayload.scalingMode,
            accountingTraceId = submissionId,
            needs = needs,
            // 30.2 stage B: every path that reaches this call started at a tap - the test page, the printer
            // report, print-to-favourites and reprint - so the human's answer is the gesture itself.
            sendPlan = SendPlan.of(printer.id, safePayload, confirmed = true)
        ) {
            // Queued is recorded only AFTER the guard admits this submission, so a
            // rejected duplicate never leaves a phantom "queued" lifecycle event.
            JobTrackingEngine.markQueued(submissionId, "تم إدراج مهمة النص في قائمة الانتظار.")
            val started = System.currentTimeMillis()
            val protocols = fallbackSequence(printer, protocol, currentSettings?.vendorFallbackEnabled ?: true, safePayload.requestTraceId)
            logPipeline(submissionId, "protocol sequence=${protocols.joinToString(">") { it.name }}")
            runCatching {
                if (protocols.isEmpty()) {
                    throw PrintRefused(PrintRefused.NO_PROTOCOL_KNOWN, NO_PROTOCOL_KNOWN_MESSAGE)
                }
                paperPreflightMessage(printer, safePayload)?.let {
                    throw PrintRefused(PrintRefused.PAPER_PREFLIGHT, it)
                }
                securePrintRefusal(printer, safePayload)?.let {
                    throw PrintRefused(PrintRefused.SECURE_PRINT, it)
                }
                var used: PrinterProtocol? = null
                var lastError: Throwable? = null
                var retried = false
                for (candidate in protocols) {
                    try {
                        retried = retried || candidate != protocols.first()
                        logPipeline(
                            submissionId,
                            "protocol selected attempt=${protocols.indexOf(candidate) + 1}/${protocols.size} protocol=${candidate.name}"
                        )
                        sendTextByProtocol(
                            printer, candidate, text, trackedPayload, submissionId, submissionKey,
                            unitsAreWholeSubmission = true
                        )
                        used = candidate
                        logPipeline(submissionId, "protocol completed protocol=${candidate.name} success=true")
                        break
                    } catch (t: Throwable) {
                        lastError = t
                        val willFallback = shouldAttemptProtocolFallback(t, printer, candidate, protocols)
                        logPipeline(
                            submissionId,
                            "retry/fallback decision protocol=${candidate.name} willFallback=$willFallback error=${t.message ?: t.javaClass.simpleName}"
                        )
                        if (!willFallback) break
                    }
                }
                // Unreachable as written - an empty sequence throws NO_PROTOCOL_KNOWN above, and a sequence
                // that ran leaves either `used` or `lastError`. The fallback says a refusal rather than a
                // sentence all the same, so if it ever becomes reachable the person reads a code the screens
                // know. The same line in printPreparedFiles is left alone: that function is not this patch's.
                val finalProtocol = used
                    ?: throw (lastError ?: PrintRefused(PrintRefused.NO_PROTOCOL_KNOWN, NO_PROTOCOL_KNOWN_MESSAGE))
                registerSuccess(
                    printer,
                    "Text",
                    finalProtocol,
                    "text/plain",
                    trackedPayload.copies,
                    "Text sent",
                    System.currentTimeMillis() - started,
                    text.toByteArray().size.toLong(),
                    text.lineSequence().count().coerceAtLeast(1),
                    trackedPayload,
                    retried,
                    "Queue state: immediate",
                    submissionKey = submissionKey,
                )
                rememberLastTextJob(printer.id, finalProtocol, text, submissionKey, documentHash, trackedPayload)
                logPipeline(submissionId, "submission finished status=SUCCESS protocol=$finalProtocol durationMs=${System.currentTimeMillis() - started}")
            }.onFailure { cause ->
                when (cause) {
                    // Cancel accepted mid-send: no further data was pushed; record an
                    // honest CANCELED row (never FAILED).
                    is PrintJobCanceledSignal -> {
                        logPipeline(submissionId, "submission finished status=CANCELLED mid-send")
                        // 50.13.a: a cancel that stopped the send after bytes went out is not the clean cancel.
                        // The row carries the key and the count, so the card can warn instead of saying "cancelled".
                        val afterData = cause as? PrintCanceledAfterDataSignal
                        registerCanceled(
                            submissionKey = submissionKey,
                            printer = printer,
                            documentName = "Text",
                            protocol = protocols.first(),
                            fileType = "text/plain",
                            copies = trackedPayload.copies,
                            payload = trackedPayload,
                            fileSizeBytes = text.toByteArray().size.toLong(),
                            explanationKey = if (afterData != null) "CANCELED_AFTER_DATA" else "",
                            explanationParams = if (afterData != null)
                                "{\"bytes\":\"${afterData.bytesWritten}\"}" else ""
                        )
                    }
                    // Body reached the printer but the outcome is unverifiable: stays
                    // Unknown/StatusUnavailable, never auto-retried.
                    is PrintOutcomeUncertainException -> {
                        logPipeline(submissionId, "submission finished status=UNCERTAIN error=${cause.message ?: "uncertain"}")
                        registerUncertainOutcome(
                            submissionKey = submissionKey,
                            printer = printer,
                            documentName = "Text",
                            protocol = protocols.first(),
                            fileType = "text/plain",
                            copies = trackedPayload.copies,
                            message = cause.message ?: "Uncertain print outcome",
                            fileSizeBytes = text.toByteArray().size.toLong(),
                            payload = trackedPayload
                        )
                    }
                    // 11.5: printText's three preflight refusals - no protocol known, a paper preflight it
                    // cannot pass, a secure-print requirement it cannot meet - are decisions the app made
                    // before anything was transmitted. They share PrintRefused with the Office route and with
                    // the transport limits, so they take the same road: no FAILED row, no tracking record
                    // marked failed, and no IPP error code read out of a sentence the app wrote itself.
                    is PrintRefused -> {
                        // 50.91: a refused submit never became a job - nothing was sent and no history row is written - so
                        // the live tracking entry is cleared rather than left resting at QUEUED, where a queue reader would
                        // offer a job that does not exist.
                        JobTrackingEngine.clearSnapshot(submissionId)
                        logRefusal(submissionKey, submissionId, "submission refused before send: reason=${cause.code}")
                    }
                    // 11.9: the app could not read the document. No printer was asked anything and nothing was
                    // transmitted, so this is neither a refusal nor a send failure - it is the app's own work
                    // failing - and it must not become a FAILED row or an IPP code read out of the app's own
                    // sentence. The live tracking entry is cleared for the same reason a refusal clears it: a
                    // queue reader must not be left offering a job that does not exist.
                    is DocumentUnreadable -> {
                        JobTrackingEngine.clearSnapshot(submissionId)
                        logRefusal(submissionKey, submissionId, "document unreadable, nothing sent: reason=${DocumentUnreadable.KEY}")
                    }
                    else -> {
                        logPipeline(submissionId, "submission finished status=FAILED error=${cause.message ?: cause.javaClass.simpleName}")
                        registerFailure(
                            printer,
                            "Text",
                            protocols.firstOrNull(),
                            "text/plain",
                            trackedPayload.copies,
                            cause.message ?: "Failed",
                            System.currentTimeMillis() - started,
                            text.toByteArray().size.toLong(),
                            text.lineSequence().count().coerceAtLeast(1),
                            trackedPayload,
                            protocols.size > 1,
                            cause.stackTraceToString().take(1200),
                            submissionKey = submissionKey,
                        )
                    }
                }
            }
        }
    }

    suspend fun submitCanonicalPrintPlan(
        printer: PrinterDevice,
        plan: CanonicalPrintPlan,
        currentSettings: AppSettings? = null,
        /** 7f9: the decision the user approved, so the submission links to that row and not a guess. */
        decisionId: String? = null,
        /**
         * 38.21 / 50.91: the answer this submit carries for the office text route, from the bridge
         * argument officeTextApproved. Null means the caller has no answer of its own, and
         * [OfficePrintPlan.textAnswerFrom] resolves it to false - an absent answer is no answer, and
         * the engine refuses a text route that carries none.
         */
        officeTextApproved: Boolean? = null,
        /** 34.2: the journal key of this submission, handed back as soon as it is computed. Null ignores it. */
        onSubmissionKey: ((String) -> Unit)? = null,
        /** Spec 32/34: the job's needs, stored on the journal checkpoint before sending. Null records nothing. */
        needs: RecordedJobNeeds? = null,
        /** 36.4: set only by [startRecoveryPart]; the group this submission is one part of. Null for every ordinary job. */
        groupKey: String? = null,
        /** 36.4: this part's position in [groupKey]. */
        partIndex: Int? = null,
        /** 50.45: the user's explicit second confirmation to resend unconfirmed pages. Only [startRecoveryPart] sets it. */
        allowUncertainResend: Boolean = false,
        /**
         * A seam for one dependency, and only that one: the page-range dedup rule. The default is the
         * engine's answer ([effectivePageRange], which is RustNetBridge.effectivePageRange), so a
         * caller that passes nothing gets Rust. No production caller passes this parameter; a test
         * passes it to reach the send entry on a JVM where the native engine is not loaded.
         * SubmitPageRangeEngineDefaultTest fails if this default ever stops being the engine's path,
         * which is what keeps a test double out of production.
         */
        pageRangeFor: (CanonicalPrintPlan) -> String = ::effectivePageRange
    ): Result<Unit> {
        if (plan.printerId != printer.id) {
            return Result.failure(
                IllegalArgumentException(
                    "Canonical plan printer mismatch: plan=${plan.printerId}, actual=${printer.id}"
                )
            )
        }
        val preparedFiles = plan.preparedFilesForSubmit()
        if (preparedFiles.isEmpty()) {
            // Nothing left the app, so the screen must say nothing was sent rather than "may have printed".
            // The sentence is gone on purpose: it reached the confirm screen as GENERIC, and a code the screen
            // has never seen is worded by its default branch - the one that says the job may have printed.
            return Result.failure(NoDocumentToSendRefused())
        }
        val resolvedProtocol = printer.resolveRequestedProtocol(plan.selectedProtocol)
        // Page-range dedup (single-owner rule): when the prepared documents were
        // already filtered to the selected pages (fromPageFiltering), applying the
        // IPP page-ranges attribute on top would print the wrong pages. The filtered
        // file IS the selection — encoded in the page-range rule below, which is the engine's
        // effectivePageRange unless a test handed this submission a seam.
        val pageRangeText = pageRangeFor(plan)
        if (plan.hasPreparedFilteredDocument) {
            JobTrackingEngine.markRendering(
                plan.requestId,
                message = "تم تجهيز المستند بالصفحات المحددة فقط (ترشيح محلي)؛ لن يُرسل وسم نطاق صفحات مكرر معه.",
                messageKey = JobMessageKeys.PAGES_FILTERED
            )
        }
        val payload = plan.effectivePayload.copy(
            protocol = resolvedProtocol,
            requestTraceId = plan.requestId,
            pageRange = pageRangeText
        )
        return printPreparedFiles(
            printer = printer,
            files = preparedFiles,
            protocol = resolvedProtocol,
            payload = payload,
            currentSettings = currentSettings,
            // 7f: this plan was approved, so the submission it turns into is linked to that decision.
            recordDecisionSubmission = true,
            // 7f9: null when the caller could not name it; the repository then falls back to the guess.
            decisionId = decisionId,
            needs = needs,
            groupKey = groupKey,
            partIndex = partIndex,
            allowUncertainResend = allowUncertainResend,
            // 30.2 stage B: the plan's own answer travels with it to the guard.
            planNeededConfirmation = plan.neededConfirmation,
            planConfirmed = plan.confirmed,
            // 38.21 / 50.91: absent means "no answer of its own" and resolves to false. Nothing stands in for it.
            officeTextApproved = com.mtolba.printerhubpro.printing.OfficePrintPlan.textAnswerFrom(
                officeTextApproved, plan.confirmed
            ),
            onSubmissionKey = onSubmissionKey,
            // The plan knows which path produced it, so the row records that instead of a flag the caller
            // remembers: a print-service job says it came from another app's print dialog, and every path
            // through this function that is the app's own says so too.
            origin = com.mtolba.printerhubpro.printing.JobOrigin.of(plan.executionPath).wire
        )
    }

    /**
     * Builds a CanonicalPrintPlan for jobs arriving through the Android PrintService.
     * The framework dialog attributes (color/duplex/media size/orientation) override the
     * printer preset when explicitly chosen; anything unspecified falls back to the
     * preset. The plan then goes through the same validation as every other path.
     *
     * The override rule itself lives in [PrintServiceMapping.printServicePayload] so it can be
     * tested without a repository; the one thing it does differently from a plain "null keeps the
     * preset" is the orientation wire, which stays blank for a dialog that reported none.
     */
    fun buildCanonicalPlanForPrintService(
        printer: PrinterDevice,
        copies: Int,
        colorMode: ColorMode?,
        duplexMode: DuplexMode?,
        paperSize: PaperSize?,
        /** The dialog's own media id, so the printer is asked for the size the user saw. */
        mediaSizeId: String?,
        orientation: PageOrientation?,
        preparedDocument: CanonicalPreparedDocument,
        /**
         * 34.26: the margin the system print dialog chose, in whole millimetres, or null when it named none. The
         * dialog's own attribute is the only place that number exists for a job that came through the framework, and
         * without it the plan carried the preset's margin and the dialog's choice was dropped on the floor.
         */
        marginHundredthsOfMm: Int? = null
    ): CanonicalPrintPlan {
        val payload = PrintServiceMapping.printServicePayload(
            base = printer.buildPayload(copies = copies),
            colorMode = colorMode,
            duplexMode = duplexMode,
            paperSize = paperSize,
            mediaSizeId = mediaSizeId,
            orientation = orientation,
            marginHundredthsOfMm = marginHundredthsOfMm
        )
        return buildCanonicalPrintPlan(
            printer = printer,
            selectedProtocol = payload.protocol,
            requestedPayload = payload,
            executionPath = PrintExecutionPath.ANDROID_PRINT_SERVICE,
            sourceUris = emptyList(),
            selectedPages = emptySet(),
            totalPages = preparedDocument.pageCount ?: 0,
            pageRangeText = "All",
            preparedDocuments = listOf(preparedDocument)
        )
    }

    suspend fun printPreparedFiles(
        printer: PrinterDevice,
        files: List<PreparedPrintFile>,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null,
        /** 7f: link the approved decision to this submission once it is really going out. */
        recordDecisionSubmission: Boolean = false,
        /** 7f9: the exact decision the caller approved, when it knows it. Null falls back to the guess. */
        decisionId: String? = null,
        /**
         * 38.21 / 50.91: the answer this submit carries for the office text route. Null means the caller
         * has no answer of its own, and [OfficePrintPlan.textAnswerFrom] resolves it to false - see the
         * reason on that function before changing either default.
         */
        officeTextApproved: Boolean? = null,
        /**
         * Spec 32/34: what this job needs (pages, size, colour, duplex...), written to the journal
         * between begin and markSending so a recovery can plan from it. Null means the caller did
         * not know; nothing is then recorded and nothing is defaulted.
         */
        needs: RecordedJobNeeds? = null,
        /** 36.4: set only by [startRecoveryPart]; the group this submission is one part of. Null for every ordinary job. */
        groupKey: String? = null,
        /** 36.4: this part's position in [groupKey]. */
        partIndex: Int? = null,
        /** 50.45: the user's explicit second confirmation to resend unconfirmed pages. */
        allowUncertainResend: Boolean = false,
        /**
         * 30.2 stage B: what the plan says about confirmation, handed straight to the guard.
         * [submitCanonicalPrintPlan] copies them from the plan; a favourites send sets [planConfirmed]
         * because the tap that started it is the answer.
         */
        planNeededConfirmation: Boolean = false,
        planConfirmed: Boolean = false,
        /**
         * 34.2: the journal key of THIS submission, handed back the moment it is computed, so a caller
         * can follow the job it just sent. Null means the caller does not follow it.
         */
        onSubmissionKey: ((String) -> Unit)? = null,
        /**
         * Where this submission came from, as [com.mtolba.printerhubpro.printing.JobOrigin]'s wire value. The row
         * this send writes carries it, so the queue can say a job came from another app's print dialog.
         * [submitCanonicalPrintPlan] derives it from the plan's execution path; blank means the caller has no
         * origin to record, and a blank row claims nothing.
         */
        origin: String = ""
    ): Result<Unit> {
        val safePayload = payload.withSafeCopies()
        val docsIdentity = files.joinToString("|") {
            listOf(
                it.displayName,
                it.mimeType,
                if (it.sizeBytes >= 0) it.sizeBytes.toString() else (it.tempFile?.length() ?: -1).toString(),
                it.sourceUri?.toString().orEmpty()
            ).joinToString("#")
        }
        val documentHash = sha1Hex(docsIdentity.toByteArray(Charsets.UTF_8))
        val submissionKey = buildSubmissionKey(
            printer = printer,
            kind = "PREPARED_FILES",
            protocol = protocol,
            payload = safePayload,
            documentIdentity = documentHash
        )
        onSubmissionKey?.invoke(submissionKey)
        // 50.45: the user's explicit second confirmation, bound to THIS submission's key. sendIppPrintJob consumes it
        // once through the same gate an ordinary confirmed resend uses, so the guarantee is structural: the approval
        // exists for exactly one send, and no screen state has to remember anything.
        if (allowUncertainResend) confirmUncertainResend(submissionKey)
        val submissionId = safePayload.requestTraceId.takeIf { it.isNotBlank() } ?: nextSubmissionId("PREPARED_FILES")
        var trackedPayload = safePayload.copy(requestTraceId = submissionId)
        logPipeline(
            submissionId,
            "user action received: printPreparedFiles printer=${printer.customName.ifBlank { printer.name }} (${printer.id}) requestedProtocol=${protocol.name} files=${files.size} copies=${safePayload.copies}",
            step = com.mtolba.printerhubpro.printing.JourneyLog.Step.REPOSITORY
        )
        logPipeline(submissionId, "submission request created key=$submissionKey")
        rememberAttempt(submissionKey, printer.id, files.lastOrNull()?.displayName.orEmpty(), documentHash, safePayload)
        // 36.4: remember the source of an ordinary single-file, all-pages job that was read straight from a file on
        // disk (no temp copy, no page filtering), so a recovery part can replay exactly that document.
        if (groupKey == null && files.size == 1) {
            val only = files.first()
            val uri = only.sourceUri
            val path = if (only.tempFile == null && uri != null && uri.scheme == "file") uri.path else null
            if (recoverySources.recordable(path, only.displayName, only.mimeType, files.size, safePayload.pageRange)) {
                recoverySources.record(
                    com.mtolba.printerhubpro.printing.RecoverySourceStore.Source(submissionKey, path!!, only.displayName, only.mimeType)
                )
            }
        }
        return runWithSubmissionGuard(
            submissionKey,
            decisionId = decisionId,
            settings = safePayload.toJobSettingsRequest(),
            scalingMode = safePayload.scalingMode,
            accountingTraceId = submissionId,
            needs = needs,
            // 30.2 stage B: the answer travels on the plan; this call passes it through rather than deciding it.
            sendPlan = SendPlan.of(
                printer.id,
                safePayload,
                neededConfirmation = planNeededConfirmation,
                confirmed = planConfirmed
            ),
            groupKey = groupKey,
            partIndex = partIndex
        ) {
            // Queued is recorded only AFTER the guard admits this submission.
            JobTrackingEngine.markQueued(submissionId, "تم إدراج مهمة الملف المجهَّز في قائمة الانتظار.")
            val started = System.currentTimeMillis()
            val protocols = fallbackSequence(printer, protocol, currentSettings?.vendorFallbackEnabled ?: true, safePayload.requestTraceId)
            logPipeline(submissionId, "protocol sequence=${protocols.joinToString(">") { it.name }}")
            runCatching {
                if (protocols.isEmpty()) {
                    throw PrintRefused(PrintRefused.NO_PROTOCOL_KNOWN, NO_PROTOCOL_KNOWN_MESSAGE)
                }
                paperPreflightMessage(printer, safePayload)?.let {
                    throw PrintRefused(PrintRefused.PAPER_PREFLIGHT, it)
                }
                securePrintRefusal(printer, safePayload)?.let {
                    throw PrintRefused(PrintRefused.SECURE_PRINT, it)
                }
                // 7f: past the preflight the document is really going out, so this is the moment the
                // decision is linked. Update only; a missing record never blocks the print.
                // 7f9: when the caller named its decision, that exact row is stamped instead of guessing.
                if (recordDecisionSubmission) {
                    stampPrintDecisionSubmission(submissionKey, printer.id, decisionId)
                }
                files.forEach { file ->
                    val bytes = when {
                        file.tempFile != null -> file.tempFile.readBytes()
                        file.sourceUri != null -> context.contentResolver.openInputStream(file.sourceUri)?.use { it.readFully() }
                        else -> null
                    } ?: throw DocumentUnreadable()
                    // Document identity, on the road a job actually takes. Until this line existed the only caller
                    // of DocumentIdentity was the framework adapter's onWrite, which nothing reaches, so the app
                    // checked for a document that lost its pages and never refused one: the code read as a
                    // protection and protected nothing. The claim is the count this app itself reports for the
                    // file (pageCountOf, the number the job row and the plan carry), and the answer is read from
                    // the file's own page objects before any byte is framed, rotated or pushed.
                    //
                    // A refusal here is a PrintRefused, so it lands where every other pre-send refusal lands:
                    // no history row, no FAILED record, and the sentence travels back to the screen.
                    run {
                        val identity = DocumentIdentity.verifyPageCount(bytes, pageCountOf(file))
                        when (val identityDecision = DocumentSendPolicy.decide(identity)) {
                            is DocumentSendPolicy.Decision.Refuse -> {
                                logPipeline(
                                    submissionId,
                                    "document identity refused ${identityDecision.code}: ${DocumentSendPolicy.describe(identity)}"
                                )
                                throw PrintRefused(identityDecision.code, DocumentSendPolicy.sentence(identity))
                            }
                            is DocumentSendPolicy.Decision.Warn -> logPipeline(
                                submissionId,
                                "document identity ${identityDecision.code}: ${DocumentSendPolicy.describe(identity)}"
                            )
                            is DocumentSendPolicy.Decision.Proceed -> Unit
                        }
                    }
                    // 8.11 / 8.20: rotation for the protocols that ship the user's own bytes. A PDF
                    // carries its own /Rotate, so the page attribute is rewritten and the text layer
                    // survives. A format that cannot express rotation is refused here rather than
                    // printed unrotated: a rotation the user asked for that silently does not happen
                    // is worse than a clear failure he can see.
                    val outgoingBytes = if (trackedPayload.rotationDegrees == 0) {
                        bytes
                    } else {
                        rotateForDirectPath(bytes, trackedPayload.rotationDegrees, file.displayName)
                    }
                    // 8.55: a slide deck becomes pages before it goes out, and the converted PDF is the
                    // document print_job receives - so the printer's own engine draws the slides instead of
                    // the app sending their text. Only a deck is asked for: the predicate is the router's own
                    // kind, so a document that is not a deck keeps the bytes it had, byte for byte.
                    // 8.39: when the person asked for several slides on one sheet, the app draws that grid
                    // itself, so the conversion needs the count and the paper the job carries. A size this app
                    // has no measurement for answers null, and the writer refuses a handout without paper rather
                    // than drawing it on paper nobody chose.
                    val slidesPerSheet = trackedPayload.pagesPerSheet ?: 1
                    val slideSheet = com.mtolba.printerhubpro.document.SlidePaper
                        .pointsFor(trackedPayload.paperSize)
                    val slideWire = if (com.mtolba.printerhubpro.document.SlideDeckForPrint
                            .isDeck(file.displayName, file.mimeType)
                    ) {
                        com.mtolba.printerhubpro.document.SlideDeckForPrint.wire(
                            outgoingBytes,
                            java.io.File(context.cacheDir, com.mtolba.printerhubpro.document.SlideDeckForPrint.OUT_DIR),
                            perSheet = slidesPerSheet,
                            sheet = slideSheet
                        )
                    } else {
                        null
                    }
                    if (slideWire != null && slidesPerSheet > 1) {
                        // The grid is on the page already. The job must say number-up 1 - explicitly, not by
                        // leaving the attribute off, because absent means "printer default" and a printer whose
                        // default is 2-up would impose a second grid on pages that already hold one. 6.19
                        // already proves this attribute reaches the job; only the value set here is new.
                        trackedPayload = trackedPayload.copy(
                            pagesPerSheet = com.mtolba.printerhubpro.printing.NumberUp.forWire(
                                trackedPayload.pagesPerSheet,
                                preImposed = true
                            )
                        )
                        logPipeline(
                            submissionId,
                            "slides laid out ${slidesPerSheet}-up by the app; number-up sent as 1"
                        )
                    }
                    if (slideWire != null) {
                        logPipeline(
                            submissionId,
                            "slides converted file=${file.displayName} pages=${slideWire.pages} mime=${slideWire.mime}",
                            step = com.mtolba.printerhubpro.printing.JourneyLog.Step.TRANSPORT
                        )
                    }
                    // 8.30-8.32: a new attempt on this printer and file. Whatever route was recorded for an
                    // older job with the same name describes that job, not this one, so it stops being the
                    // answer the note gives from here on.
                    officeRouteOutcomes.beginAttempt(printer.id, file.displayName)
                    // 8.25: an Office file this printer cannot take as itself, on a printer that advertised
                    // PDF, is converted once - before any candidate protocol is tried - so a fallback cannot
                    // convert it a second time and cannot send the raw document to a printer that would not
                    // understand it. No converter installed means no conversion: the ordinary plan still runs.
                    var outgoing = slideWire?.bytes ?: outgoingBytes
                    val officeWire: com.mtolba.printerhubpro.printing.WireDocument? =
                        if (slideWire != null) {
                            null
                        } else {
                            val wanted = com.mtolba.printerhubpro.printing.OfficePrintPlan.convertedRouteFor(
                                name = file.displayName,
                                protocol = protocols.firstOrNull() ?: PrinterProtocol.AUTO,
                                isNetwork = printer.jobTransport() == JobTransport.NETWORK,
                                advertised = com.mtolba.printerhubpro.printing.OfficePrintPlan
                                    .advertisedFormats(printer.capabilitiesJson)
                            )
                            val converter = officePdfConversion
                            if (wanted != null && converter != null) {
                                val converted = try {
                                    converter.convert(
                                        name = file.displayName,
                                        bytes = outgoing,
                                        outputDir = java.io.File(
                                            context.cacheDir,
                                            com.mtolba.printerhubpro.office.AndroidOfficePdfConversion.OUT_DIR
                                        )
                                    )
                                } catch (t: Throwable) {
                                    // Pre-send: nothing has been transmitted, and the refusal says so.
                                    throw com.mtolba.printerhubpro.printing.OfficeRefused(
                                        "OFFICE_CONVERSION_FAILED",
                                        "تعذّر تحويل الملف إلى PDF، ولم يُرسل شيء إلى الطابعة.",
                                        com.mtolba.printerhubpro.printing.OfficePrintPlan.CONVERSION_FAILED_NOTE,
                                        emptyMap()
                                    )
                                }
                                outgoing = converted.bytes
                                logPipeline(
                                    submissionId,
                                    "office converted file=${file.displayName} pages=${converted.pages} mime=${wanted.mime}",
                                    step = com.mtolba.printerhubpro.printing.JourneyLog.Step.TRANSPORT
                                )
                                com.mtolba.printerhubpro.printing.WireDocument(
                                    mime = wanted.mime,
                                    pages = converted.pages,
                                    origin = com.mtolba.printerhubpro.printing.WireDocument.Origin.OFFICE_CONVERTED,
                                    noteKey = wanted.noteKey
                                )
                            } else {
                                null
                            }
                        }
                    var used: PrinterProtocol? = null
                    var lastError: Throwable? = null
                    var retried = false
                    for (candidate in protocols) {
                        try {
                            retried = retried || candidate != protocols.first()
                            logPipeline(
                                submissionId,
                                "protocol selected file=${file.displayName} attempt=${protocols.indexOf(candidate) + 1}/${protocols.size} protocol=${candidate.name}",
                                step = com.mtolba.printerhubpro.printing.JourneyLog.Step.TRANSPORT
                            )
                            sendFileByProtocol(
                                printer, candidate, outgoing, trackedPayload, file.displayName, submissionId, submissionKey,
                                unitsAreWholeSubmission = files.size == 1,
                                // 38.21 / 50.91: the answer this submit carries, and the plan's confirmation as
                                // a second condition. An absent answer resolves to false - nothing stands in for
                                // it - and textRouteApproved still requires a confirmed plan, so a plan nobody
                                // confirmed prints nothing, even when an answer says yes.
                                textApproved = com.mtolba.printerhubpro.printing.OfficePrintPlan.textRouteApproved(
                                    com.mtolba.printerhubpro.printing.OfficePrintPlan.textAnswerFrom(
                                        officeTextApproved, planConfirmed
                                    ),
                                    planConfirmed
                                ),
                                // Non-null when the bytes are not the user's file: a converted deck, or an Office
                                // document turned into PDF. The descriptor says which, so the job's sentence and
                                // the recorded MIME cannot be a slide's when they are not.
                                wire = officeWire ?: slideWire?.let {
                                    com.mtolba.printerhubpro.printing.WireDocument(
                                        mime = it.mime,
                                        pages = it.pages,
                                        origin = com.mtolba.printerhubpro.printing.WireDocument.Origin.SLIDES_PDF
                                    )
                                }
                            )
                            used = candidate
                            // 8.30-8.32: the promise was made from the first candidate, but a fallback can
                            // print the same file by a different route. Record the route that actually ran so
                            // the note the screen reads says that, and so the job log names both.
                            com.mtolba.printerhubpro.printing.OfficeRouteAttempts.of(
                                name = file.displayName,
                                attempted = protocols.take(protocols.indexOf(candidate) + 1),
                                isNetwork = printer.jobTransport() == JobTransport.NETWORK,
                                advertised = com.mtolba.printerhubpro.printing.OfficePrintPlan.advertisedFormats(printer.capabilitiesJson)
                            )?.takeIf { it.changed }?.let { outcome ->
                                recordOfficeRouteOutcome(printer.id, file.displayName, outcome)
                                logPipeline(
                                    submissionId,
                                    "office route changed file=${file.displayName} promised=${outcome.promised}/${outcome.promisedProtocol} actual=${outcome.actual}/${outcome.protocol}"
                                )
                            }
                            logPipeline(submissionId, "protocol completed file=${file.displayName} protocol=${candidate.name} success=true")
                            break
                        } catch (t: Throwable) {
                            lastError = t
                            val willFallback = shouldAttemptProtocolFallback(t, printer, candidate, protocols)
                            logPipeline(
                                submissionId,
                                "retry/fallback decision file=${file.displayName} protocol=${candidate.name} willFallback=$willFallback error=${t.message ?: t.javaClass.simpleName}"
                            )
                            if (!willFallback) break
                        }
                    }
                    val finalProtocol = used ?: throw (lastError ?: IllegalStateException("No protocol succeeded"))
                    registerSuccess(
                        submissionKey = submissionKey,
                        origin = origin,
                        printer = printer,
                        documentName = file.displayName,
                        protocol = finalProtocol,
                        fileType = file.mimeType,
                        copies = trackedPayload.copies,
                        message = "Prepared file sent",
                        durationMs = System.currentTimeMillis() - started,
                        fileSizeBytes = if (file.sizeBytes >= 0) file.sizeBytes else bytes.size.toLong(),
                        pageCount = pageCountOf(file),
                        payload = trackedPayload,
                        retried = retried,
                        diagnosticLog = "Queue state: prepared file"
                    )
                    rememberLastFileJob(printer.id, finalProtocol, file.displayName, bytes, submissionKey, documentHash, trackedPayload)
                }
                logPipeline(
                    submissionId,
                    "submission finished status=SUCCESS protocol=${protocols.firstOrNull()?.name ?: protocol.name} durationMs=${System.currentTimeMillis() - started}",
                    step = com.mtolba.printerhubpro.printing.JourneyLog.Step.TRANSPORT
                )
            }.onFailure { cause ->
                when (cause) {
                    is PrintJobCanceledSignal -> {
                        logPipeline(submissionId, "submission finished status=CANCELLED mid-send")
                        registerCanceled(
                            submissionKey = submissionKey,
                            origin = origin,
                            printer = printer,
                            documentName = "Prepared files",
                            protocol = protocols.first(),
                            fileType = "mixed",
                            copies = trackedPayload.copies,
                            payload = trackedPayload,
                            fileSizeBytes = 0L
                        )
                    }
                    is PrintOutcomeUncertainException -> {
                        logPipeline(
                            submissionId,
                            "submission finished status=UNCERTAIN error=${cause.message ?: "uncertain"}",
                            step = com.mtolba.printerhubpro.printing.JourneyLog.Step.TRANSPORT
                        )
                        registerUncertainOutcome(
                            submissionKey = submissionKey,
                            origin = origin,
                            printer = printer,
                            documentName = "Prepared files",
                            protocol = protocols.first(),
                            fileType = "mixed",
                            copies = trackedPayload.copies,
                            message = cause.message ?: "Uncertain print outcome",
                            fileSizeBytes = 0L,
                            payload = trackedPayload
                        )
                    }
                    // 50.89: a submit the app itself refused never became a send. sendFileByProtocol throws
                    // OfficeRefused for an Office file whose route is REFUSED, and nothing was transmitted, so
                    // nothing here is a printer failure: no FAILED row, no tracking record marked failed, and
                    // no IPP error code read out of text that was never the printer's answer. The refusal
                    // travels back in the Result, where BridgeErrors.codeOf turns it into the code the screen
                    // words - the way the guard's own refusals already go out.
                    // 11.5/11.6: OfficeRefused is now one of several PrintRefused types, and this case is the
                    // one place a refused submit stops - the Office route, printText's preflights, the transport
                    // limits and the rotation refusal all arrive here.
                    is PrintRefused -> {
                        // 50.91: a refused submit never became a job - nothing was sent and no history row is written - so
                        // the live tracking entry is cleared rather than left resting at QUEUED, where a queue reader would
                        // offer a job that does not exist.
                        JobTrackingEngine.clearSnapshot(submissionId)
                        logRefusal(submissionKey, submissionId, "submission refused before send: reason=${cause.code}")
                    }
                    // 11.9: the app could not read the document. No printer was asked anything and nothing was
                    // transmitted, so this is neither a refusal nor a send failure - it is the app's own work
                    // failing - and it must not become a FAILED row or an IPP code read out of the app's own
                    // sentence. The live tracking entry is cleared for the same reason a refusal clears it: a
                    // queue reader must not be left offering a job that does not exist.
                    is DocumentUnreadable -> {
                        JobTrackingEngine.clearSnapshot(submissionId)
                        logRefusal(submissionKey, submissionId, "document unreadable, nothing sent: reason=${DocumentUnreadable.KEY}")
                    }
                    else -> {
                        logPipeline(
                            submissionId,
                            "submission finished status=FAILED error=${cause.message ?: cause.javaClass.simpleName}",
                            step = com.mtolba.printerhubpro.printing.JourneyLog.Step.TRANSPORT
                        )
                        registerFailure(
                            printer,
                            "Prepared files",
                            protocols.firstOrNull(),
                            "mixed",
                            trackedPayload.copies,
                            cause.message ?: "Failed",
                            System.currentTimeMillis() - started,
                            0,
                            0,
                            trackedPayload,
                            protocols.size > 1,
                            cause.stackTraceToString().take(1200),
                            submissionKey = submissionKey,
                            origin = origin,
                        )
                    }
                }
            }
        }
    }

    suspend fun printPreparedFilesToFavorites(
        favorites: List<PrinterDevice>,
        files: List<PreparedPrintFile>,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        val targets = favorites.filter { it.isFavorite || it.isDefault }
        if (targets.isEmpty()) return Result.failure(IllegalStateException("No favorite printers"))
        return runCatching {
            // 30.2 stage B: the tap on print-to-favourites is the human's answer for every send it starts.
            targets.forEach {
                printPreparedFiles(
                    it, files, protocol, payload, currentSettings, planConfirmed = true,
                    // 38.21: nothing calls this path today, and a path nobody calls should not be handed a
                    // yes - it would print office text because a flag defaulted, not because anyone said so.
                    officeTextApproved = false
                ).getOrThrow()
            }
        }
    }

    suspend fun printFiles(
        printer: PrinterDevice,
        resolver: ContentResolver,
        uris: List<Uri>,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null,
        /**
         * Spec 32/34: what this job needs (pages, size, colour, duplex...), written to the journal
         * between begin and markSending so a recovery can plan from it. Null means the caller did
         * not know; nothing is then recorded and nothing is defaulted.
         */
        needs: RecordedJobNeeds? = null,
        /**
         * The page count to hold each file to, when the caller has one. A caller that passes something is
         * supplying a claim, not a count: nothing here reads the file to check it. app/src/main passes
         * nothing, so production reads that number from the platform's PDF reader for the uri - the same
         * number the job row carries - and only a test supplies it, because that reader is a device class
         * and a JVM has no PdfRenderer to ask.
         */
        @VisibleForTesting
        pageCountFor: ((Uri, String) -> Int)? = null
    ): Result<Unit> {
        val safePayload = payload.withSafeCopies()
        val docsIdentity = uris.joinToString("|") { it.toString() }
        val documentHash = sha1Hex(docsIdentity.toByteArray(Charsets.UTF_8))
        val submissionKey = buildSubmissionKey(
            printer = printer,
            kind = "FILES",
            protocol = protocol,
            payload = safePayload,
            documentIdentity = documentHash
        )
        val submissionId = safePayload.requestTraceId.takeIf { it.isNotBlank() } ?: nextSubmissionId("FILES")
        val trackedPayload = safePayload.copy(requestTraceId = submissionId)
        logPipeline(
            submissionId,
            "user action received: printFiles printer=${printer.customName.ifBlank { printer.name }} (${printer.id}) requestedProtocol=${protocol.name} files=${uris.size} copies=${safePayload.copies}"
        )
        logPipeline(submissionId, "submission request created key=$submissionKey")
        rememberAttempt(submissionKey, printer.id, if (uris.isEmpty()) "" else guessFileName(uris.last(), uris.lastIndex), documentHash, safePayload)
        return runWithSubmissionGuard(
            submissionKey,
            settings = safePayload.toJobSettingsRequest(),
            scalingMode = safePayload.scalingMode,
            accountingTraceId = submissionId,
            needs = needs,
            // 30.2 stage B: every path that reaches this call started at a tap - the test page, the printer
            // report, print-to-favourites and reprint - so the human's answer is the gesture itself.
            sendPlan = SendPlan.of(printer.id, safePayload, confirmed = true)
        ) {
            // Queued is recorded only AFTER the guard admits this submission.
            JobTrackingEngine.markQueued(submissionId, "تم إدراج مهمة الملف في قائمة الانتظار.")
            val started = System.currentTimeMillis()
            val protocols = fallbackSequence(printer, protocol, currentSettings?.vendorFallbackEnabled ?: true, safePayload.requestTraceId)
            logPipeline(submissionId, "protocol sequence=${protocols.joinToString(">") { it.name }}")
            runCatching {
                if (protocols.isEmpty()) {
                    throw PrintRefused(PrintRefused.NO_PROTOCOL_KNOWN, NO_PROTOCOL_KNOWN_MESSAGE)
                }
                paperPreflightMessage(printer, safePayload)?.let {
                    throw PrintRefused(PrintRefused.PAPER_PREFLIGHT, it)
                }
                securePrintRefusal(printer, safePayload)?.let {
                    throw PrintRefused(PrintRefused.SECURE_PRINT, it)
                }
                uris.forEachIndexed { index, uri ->
                    val bytes = resolver.openInputStream(uri)?.use { it.readFully() } ?: throw DocumentUnreadable()
                    val name = guessFileName(uri, index)
                    val fileType = resolver.getType(uri).orEmpty()
                    // The same document-identity gate printPreparedFiles runs, on the door that reads its own
                    // bytes. A path that prints without the page-count check is the same hole in another place,
                    // and "only the favourites door reaches it" is the reasoning that left the first one open.
                    //
                    // The claim is the count this app reports for that uri, which is the number the job row
                    // would carry for it; the answer is read from the file's own page objects. Two readers on
                    // purpose: asking the same one twice would be a gate that cannot refuse.
                    val claimedPages = pageCountFor?.invoke(uri, fileType) ?: pageCountOf(uri, fileType)
                    // No claim, no question. An image is one sheet with no page to lose, and every other
                    // uncounted file claims 0; a file that is not a PDF at all is not something this reader
                    // can answer, so it is not asked rather than warned about on every image job.
                    if (claimedPages > 0) {
                        val identity = DocumentIdentity.verifyPageCount(bytes, claimedPages)
                        val answerable = !(identity is DocumentIdentity.Check.Unreadable &&
                            identity.reason == DocumentIdentity.UNREADABLE_NOT_A_PDF)
                        if (answerable) {
                            when (val identityDecision = DocumentSendPolicy.decide(identity)) {
                                is DocumentSendPolicy.Decision.Refuse -> {
                                    logPipeline(
                                        submissionId,
                                        "document identity refused ${identityDecision.code}: ${DocumentSendPolicy.describe(identity)}"
                                    )
                                    throw PrintRefused(identityDecision.code, DocumentSendPolicy.sentence(identity))
                                }
                                is DocumentSendPolicy.Decision.Warn -> logPipeline(
                                    submissionId,
                                    "document identity ${identityDecision.code}: ${DocumentSendPolicy.describe(identity)}"
                                )
                                is DocumentSendPolicy.Decision.Proceed -> Unit
                            }
                        }
                    }
                    var used: PrinterProtocol? = null
                    var lastError: Throwable? = null
                    var retried = false
                    for (candidate in protocols) {
                        try {
                            retried = retried || candidate != protocols.first()
                            logPipeline(
                                submissionId,
                                "protocol selected file=$name attempt=${protocols.indexOf(candidate) + 1}/${protocols.size} protocol=${candidate.name}"
                            )
                            sendFileByProtocol(
                                printer, candidate, bytes, trackedPayload, name, submissionId, submissionKey,
                                unitsAreWholeSubmission = uris.size == 1,
                                // 38.21: nothing calls this path today and it carries no answer of its own, so an
                                // office text route stays refused here rather than printing text nobody approved.
                                textApproved = false
                            )
                            used = candidate
                            logPipeline(submissionId, "protocol completed file=$name protocol=${candidate.name} success=true")
                            break
                        } catch (t: Throwable) {
                            lastError = t
                            val willFallback = shouldAttemptProtocolFallback(t, printer, candidate, protocols)
                            logPipeline(
                                submissionId,
                                "retry/fallback decision file=$name protocol=${candidate.name} willFallback=$willFallback error=${t.message ?: t.javaClass.simpleName}"
                            )
                            if (!willFallback) break
                        }
                    }
                    val finalProtocol = used ?: throw (lastError ?: IllegalStateException("No protocol succeeded"))
                    registerSuccess(
                        printer,
                        name,
                        finalProtocol,
                        fileType,
                        trackedPayload.copies,
                        "File sent",
                        System.currentTimeMillis() - started,
                        bytes.size.toLong(),
                        pageCountOf(uri, fileType),
                        trackedPayload,
                        retried,
                        "Queue state: immediate",
                        submissionKey = submissionKey,
                    )
                    rememberLastFileJob(printer.id, finalProtocol, name, bytes, submissionKey, documentHash, trackedPayload)
                }
                logPipeline(submissionId, "submission finished status=SUCCESS durationMs=${System.currentTimeMillis() - started}")
            }.onFailure { cause ->
                when (cause) {
                    is PrintJobCanceledSignal -> {
                        logPipeline(submissionId, "submission finished status=CANCELLED mid-send")
                        registerCanceled(
                            submissionKey = submissionKey,
                            printer = printer,
                            documentName = "Files",
                            protocol = protocols.first(),
                            fileType = "mixed",
                            copies = trackedPayload.copies,
                            payload = trackedPayload,
                            fileSizeBytes = 0L
                        )
                    }
                    is PrintOutcomeUncertainException -> {
                        logPipeline(submissionId, "submission finished status=UNCERTAIN error=${cause.message ?: "uncertain"}")
                        registerUncertainOutcome(
                            submissionKey = submissionKey,
                            printer = printer,
                            documentName = "Files",
                            protocol = protocols.first(),
                            fileType = "mixed",
                            copies = trackedPayload.copies,
                            message = cause.message ?: "Uncertain print outcome",
                            fileSizeBytes = 0L,
                            payload = trackedPayload
                        )
                    }
                    // 50.89: the same throw site as the prepared-files path - sendFileByProtocol refuses an
                    // Office file whose route is REFUSED - so the same rule holds here, for the same reason.
                    is PrintRefused -> {
                        // 50.91: a refused submit never became a job - nothing was sent and no history row is written - so
                        // the live tracking entry is cleared rather than left resting at QUEUED, where a queue reader would
                        // offer a job that does not exist.
                        JobTrackingEngine.clearSnapshot(submissionId)
                        logRefusal(submissionKey, submissionId, "submission refused before send: reason=${cause.code}")
                    }
                    // 11.9: the app could not read the document. No printer was asked anything and nothing was
                    // transmitted, so this is neither a refusal nor a send failure - it is the app's own work
                    // failing - and it must not become a FAILED row or an IPP code read out of the app's own
                    // sentence. The live tracking entry is cleared for the same reason a refusal clears it: a
                    // queue reader must not be left offering a job that does not exist.
                    is DocumentUnreadable -> {
                        JobTrackingEngine.clearSnapshot(submissionId)
                        logRefusal(submissionKey, submissionId, "document unreadable, nothing sent: reason=${DocumentUnreadable.KEY}")
                    }
                    else -> {
                        logPipeline(submissionId, "submission finished status=FAILED error=${cause.message ?: cause.javaClass.simpleName}")
                        registerFailure(
                            printer,
                            "Files",
                            protocols.firstOrNull(),
                            "mixed",
                            trackedPayload.copies,
                            cause.message ?: "Failed",
                            System.currentTimeMillis() - started,
                            0,
                            0,
                            trackedPayload,
                            protocols.size > 1,
                            cause.stackTraceToString().take(1200),
                            submissionKey = submissionKey,
                        )
                    }
                }
            }
        }
    }

    suspend fun quickPrintText(text: String, printers: List<PrinterDevice>, settings: AppSettings): Result<Unit> {
        val printer = resolveQuickPrinter(printers, settings) ?: return Result.failure(IllegalStateException("No printer available"))
        val payload = printer.buildPayload(copies = printer.defaultCopies)
        return printText(printer, text, printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol)), payload, settings)
    }

    suspend fun printTestPage(printer: PrinterDevice, settings: AppSettings? = null): Result<Unit> {
        android.util.Log.d("PrinterRepository", "Test print initiated for ${printer.name} (${printer.ip}) protocol=${printer.defaultProtocol}")
        
        // 32.5 follow-on: the same address rule as the submit guard. The check this replaces refused on
        // "no protocol endpoint" alone, which is the overreach in the other direction: a Wi-Fi Direct peer
        // whose group gave it a real address has somewhere to send, and was refused here anyway.
        if (!PrinterAddressUsability.hasUsableAddress(printer)) {
            android.util.Log.w("PrinterRepository", "Test print unavailable: ${printer.name} has no usable address")
            return Result.failure(IllegalStateException(
                "Test print unavailable for ${printer.name}. " +
                PrinterAddressUsability.refusalMessage(printer)
            ))
        }
        
        val payload = printer.buildPayload(copies = 1)
        val test = buildString {
            appendLine("TolbaPrint Test Page")
            appendLine("IP: ${printer.ip}")
            appendLine("Name: ${printer.name}")
            appendLine("Brand: ${printer.brandHint}")
            appendLine("Model: ${printer.modelHint}")
            appendLine("Protocol: ${printer.defaultProtocol}")
            appendLine("RAW: ${printer.rawSupported} | IPP: ${printer.ippSupported} | LPD: ${printer.lpdSupported}")
            appendLine("Developed by: Abdul-Rahman Tolba Mohamed")
        }
        return printText(printer, test, printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol)), payload, settings)
    }

    suspend fun printDiagnosticReport(printer: PrinterDevice, reportText: String, settings: AppSettings? = null): Result<Unit> {
        val payload = printer.buildPayload(copies = 1)
        val body = reportText.ifBlank {
            buildString {
                appendLine("TolbaPrint Diagnostic Report")
                appendLine("Printer: ${printer.customName.ifBlank { printer.name }}")
                appendLine("IP: ${printer.ip}")
                appendLine("Status: ${printer.status}")
                appendLine("Toner: ${printer.tonerStatus}")
                appendLine("Paper: ${printer.paperStatus}")
                appendLine("Developed by: Abdul-Rahman Tolba Mohamed")
            }
        }
        return printText(printer, body, printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol)), payload, settings)
    }

    // ---- Retry safety (two records, see RetryGatePolicy.basis) ----
    // CACHE record: written in rememberLastFileJob/rememberLastTextJob, i.e. at the SAME moment, and
    //   only on success, as the cached bytes (last_job_payload.bin) and the lastJob* settings. It
    //   carries the identity of those bytes (printer, document name, size, sha1) so a read can PROVE
    //   the pairing, plus the key and effective payload of that successful send.
    // ATTEMPT record: written when a submission starts (any outcome). It is the key and payload of
    //   the newest attempt, which is the one a FAILED job's retry must ask the journal about.
    // Both are tied together through printer id + document name + the document hash the submission
    // key was built from (stored next to the key, not recovered from it); anything that does not tie
    // on all three is treated as "no evidence" (allow), never as a pairing.
    private val retryCacheFile get() = File(context.filesDir, "last_job_cache.json")
    private val retryAttemptFile get() = File(context.filesDir, "last_job_attempt.json")

    private fun payloadToJson(o: JSONObject, payload: PrintPayload): JSONObject = o
        .put("protocol", payload.protocol.name).put("paperSource", payload.paperSource.name)
        // 6.13-6.18: the enum above cannot say "manual", "tray-3" or "roll". Without this a reprint
        // of a job from a third tray prints from whichever tray the enum projects to.
        .put("paperSourceWire", payload.paperSourceWire)
        .put("copies", payload.copies).put("orientation", payload.orientation.name)
        .put("paperSize", payload.paperSize.name).put("quality", payload.quality.name)
        // The printer's own media keyword, for the same reason as paperSourceWire above: the enum
        // cannot name every size a printer reports, so a reprint of a B5 or a custom-size job would
        // come back as UNKNOWN and print the printer's default instead of the page that was chosen.
        .put("paperSizeWire", payload.paperSizeWire)
        .put("colorMode", payload.colorMode.name).put("duplexMode", payload.duplexMode.name)
        .put("margins", payload.margins).put("pageRange", payload.pageRange)
        // 34.26: the number behind the preset name. Without it a reprint of a margined job loses the
        // margin, and a no-margin reprint is indistinguishable from one printed at zero.
        // 34.26: one field, in hundredths. The key is the new one; a record written before this change
        // carried whole millimetres under "marginMm" and is read back below, converted once, so a
        // reprint of an older job keeps its margin instead of losing it.
        .put("marginHundredthsOfMm", payload.marginHundredthsOfMm ?: JSONObject.NULL)
        // 6.19: the n-up the job asked for. Without it a reprint prints one page per side.
        .put("pagesPerSheet", payload.pagesPerSheet ?: JSONObject.NULL)
        .put("scalingMode", payload.scalingMode).put("mediaType", payload.mediaType)
        // Everything a replayed retry must reproduce, or it prints a different page than the one the
        // user set up: the rotation they asked for, and the adjustments this app made to the
        // printer's stored defaults because the printer does not list them.
        .put("rotationDegrees", payload.rotationDegrees)
        .put("presetAdjustments", PresetAdjustmentsCodec.toJson(payload.presetAdjustments))
        // Recorded because the record describes the send it came from. A reprint does not replay it:
        // RetryGatePolicy.reprintPayload clears it so the retry gets its own trace id.
        .put("requestTraceId", payload.requestTraceId)
        // 813: the finishing the job asked for. Without it a reprint of a stapled job comes back
        // unstapled, and the record cannot say the job asked for finishing at all.
        .put("finishing", payload.finishing ?: JSONObject.NULL)

    private fun payloadFromJson(o: JSONObject) = PrintPayload(
        protocol = PrinterProtocol.valueOf(o.getString("protocol")),
        paperSource = PaperSource.valueOf(o.getString("paperSource")),
        // No key means a record written before the wire was carried, and that record sent what the
        // enum says - which is exactly what a blank field falls back to.
        paperSourceWire = o.optString("paperSourceWire"),
        copies = o.getInt("copies"),
        orientation = PageOrientation.valueOf(o.getString("orientation")),
        // The record's own orientation is what that send chose; a reprint replays the choice.
        orientationWire = o.optString("orientation"),
        paperSize = PaperSize.valueOf(o.getString("paperSize")),
        // No key means a record written before the wire was carried, and that record sent what the
        // enum says - which is exactly what a blank field falls back to.
        paperSizeWire = o.optString("paperSizeWire"),
        quality = PrintQuality.valueOf(o.getString("quality")),
        colorMode = ColorMode.valueOf(o.getString("colorMode")),
        duplexMode = DuplexMode.valueOf(o.getString("duplexMode")),
        margins = o.optString("margins"),
        marginHundredthsOfMm = when {
            o.has("marginHundredthsOfMm") && !o.isNull("marginHundredthsOfMm") -> o.optInt("marginHundredthsOfMm")
            // The legacy record: whole millimetres, converted here and nowhere else.
            o.has("marginMm") && !o.isNull("marginMm") -> o.optInt("marginMm") * 100
            else -> null
        },
        pagesPerSheet = if (o.has("pagesPerSheet") && !o.isNull("pagesPerSheet")) o.optInt("pagesPerSheet") else null,
        pageRange = o.optString("pageRange", "All"),
        // Row 20.1: blank means nobody chose. "Fit to page" here was this app inventing a mode.
        scalingMode = o.optString("scalingMode"),
        mediaType = o.optString("mediaType", "Auto"),
        requestTraceId = o.optString("requestTraceId", ""),
        rotationDegrees = o.optInt("rotationDegrees", 0),
        // No key (a record written before the field was carried) or blank text means no adjustments,
        // which is exactly what such a record's send did.
        presetAdjustments = PresetAdjustmentsCodec.fromJson(o.optString("presetAdjustments", "")).orEmpty(),
        // 813: no key means a record written before the finishing was carried, and that record asked
        // for none, which is what null falls back to. Absent is never "no finishing allowed".
        finishing = o.optString("finishing").ifBlank { null }
    )

    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
    }

    private fun rememberAttempt(key: String, printerId: String, documentName: String, documentHash: String, payload: PrintPayload) {
        // Reprints write their own attempt record too: after a successful reprint the newest attempt is
        // COMPLETED, so the old failed job can no longer be retried a second time.
        runCatching {
            writeAtomically(
                retryAttemptFile,
                payloadToJson(
                    JSONObject().put("key", key).put("printerId", printerId)
                        .put("documentName", documentName).put("documentHash", documentHash),
                    payload
                ).toString()
            )
        }
    }

    /** Called from rememberLastFileJob / rememberLastTextJob, next to the cache bytes and lastJob* fields. */
    private fun rememberRetryCache(
        kind: String, key: String, printerId: String, protocol: PrinterProtocol,
        documentName: String, documentHash: String, size: Long, sha1: String, payload: PrintPayload
    ) {
        runCatching {
            writeAtomically(
                retryCacheFile,
                payloadToJson(
                    JSONObject().put("kind", kind).put("key", key).put("printerId", printerId)
                        .put("protocol", protocol.name).put("documentName", documentName)
                        .put("documentHash", documentHash)
                        .put("size", size).put("sha1", sha1),
                    payload
                ).toString()
            )
        }
    }

    private fun readRetryCache(): RetryCache? = runCatching {
        if (!retryCacheFile.exists()) return@runCatching null
        val o = JSONObject(retryCacheFile.readText())
        RetryCache(
            kind = o.getString("kind"), protocol = o.getString("protocol"),
            size = o.getLong("size"), sha1 = o.getString("sha1"),
            record = RetryRecord(
                o.getString("key"), o.getString("printerId"), o.getString("documentName"),
                o.optString("documentHash", ""), payloadFromJson(o)
            )
        )
    }.getOrNull()

    private fun readRetryAttempt(): RetryRecord? = runCatching {
        if (!retryAttemptFile.exists()) return@runCatching null
        val o = JSONObject(retryAttemptFile.readText())
        RetryRecord(
            o.getString("key"), o.getString("printerId"), o.getString("documentName"),
            o.optString("documentHash", ""), payloadFromJson(o)
        )
    }.getOrNull()

    /**
     * Reads both records once and returns a lookup, so a list of N jobs costs two small file reads
     * plus N in-memory journal lookups (never one read per job).
     */
    fun retryGateResolver(): (String?) -> RetryGate {
        val cache = readRetryCache()
        val attempt = readRetryAttempt()
        val cachedFileSize = cache?.takeIf { it.kind == "file" }?.let { File(context.filesDir, "last_job_payload.bin").let { f -> if (f.isFile) f.length() else -1L } }
        return { printerId ->
            val basis = RetryGatePolicy.basis(cache, attempt, printerId)
            when {
                cache != null && cache.record.printerId == printerId && cachedFileSize != null && cachedFileSize != cache.size -> RetryGate.CacheMismatch
                else -> RetryGatePolicy.gateFor(basis.gateKey, basis.gateKey?.let { jobJournal.get(it) })
            }
        }
    }

    fun retryGateFor(printerId: String?): RetryGate = retryGateResolver()(printerId)

    /** The payload a retry replays: the failed attempt's own settings when provably the same document, else the cached send's. */
    private fun retryPayloadFor(printerId: String?): PrintPayload? =
        RetryGatePolicy.basis(readRetryCache(), readRetryAttempt(), printerId).payload


    suspend fun reprintLastJob(printers: List<PrinterDevice>, settings: AppSettings): Result<Unit> {
        val printerId = settings.lastJobPrinterId ?: return Result.failure(IllegalStateException("No previous job"))
        val printer = printers.firstOrNull { it.id == printerId } ?: return Result.failure(IllegalStateException("Printer not found"))
        val protocol = safeProtocol(settings.lastJobProtocol)
        // Same settings as the original job (copies, quality, color, duplex, page range), not printer defaults.
        val originalPayload = retryPayloadFor(printerId)
        // Prove the cached send is still the one the cache record describes (wrong-document guard).
        // No record at all (older install) = no evidence = allowed, as before.
        readRetryCache()?.takeIf { it.record.printerId == printerId }?.let { c ->
            val actualSha1 = if (c.kind == "file") settings.lastJobFilePath?.let { p -> File(p).takeIf { f -> f.isFile }?.let { f -> sha1Hex(f.readBytes()) } }
                else sha1Hex(settings.quickTextTemplate.toByteArray(Charsets.UTF_8))
            if (!RetryGatePolicy.cacheMatches(c, actualSha1)) {
                return Result.failure(IllegalStateException("Retry blocked: the cached document no longer matches the job that was recorded. Print it again from the file."))
            }
        }
        return when (settings.lastJobType) {
            "text" -> {
                val text = settings.quickTextTemplate
                printText(printer, text, protocol, RetryGatePolicy.reprintPayload(originalPayload, printer.buildPayload()), settings)
            }
            "file" -> {
                val path = settings.lastJobFilePath ?: return Result.failure(IllegalStateException("Last file missing"))
                val file = File(path)
                if (!file.exists()) return Result.failure(IllegalStateException("Last file no longer exists"))
                // Spec §4.2: reprints go through the canonical plan like every other path
                // (adds the duplicate-submission guard + capability normalization that the
                // raw sendFileByProtocol loop previously bypassed).
                //
                // Page range: last_job_payload.bin holds the bytes of the prepared file that was
                // actually sent. For a locally page-filtered PDF those bytes ARE the selected pages
                // and the remembered range is "All" (effectivePageRange in TransportOwnership.kt);
                // otherwise the bytes are the full document and the remembered range travels as the
                // IPP page-ranges attribute. Either way the remembered range is replayed as-is and
                // the file is never filtered again here (that would filter twice).
                val preparedSelection = runCatching {
                    buildPreparedSelectionForSubmit(file, "All")
                }.getOrElse { return Result.failure(it) }
                val replayRange = RetryGatePolicy.reprintPageRange(originalPayload?.pageRange)
                runCatching {
                    val safePayload = RetryGatePolicy.reprintPayload(originalPayload, printer.buildPayload()).withSafeCopies()
                    val plan = buildCanonicalPrintPlan(
                        printer = printer,
                        selectedProtocol = protocol,
                        requestedPayload = safePayload.copy(requestTraceId = nextSubmissionId("REPRINT")),
                        executionPath = PrintExecutionPath.DIRECT_BACKEND,
                        sourceUris = listOf(Uri.fromFile(file)),
                        selectedPages = emptySet(),
                        totalPages = preparedSelection.preparedFile.pageCount ?: 0,
                        pageRangeText = replayRange,
                        preparedDocuments = listOf(
                            CanonicalPreparedDocument.fromPreparedFile(
                                preparedSelection.preparedFile,
                                fromPageFiltering = false
                            )
                        )
                    )
                    // 30.2 stage B: a reprint starts at a tap on reprint, and that tap is the answer.
                    submitCanonicalPrintPlan(
                        printer,
                        plan.copy(confirmed = true),
                        currentSettings = settings,
                        // 38.21: a reprint starts at a tap, and the person already saw this document print
                        // once as text, so the text route carries their answer.
                        officeTextApproved = true
                    ).getOrThrow()
                }.also { result ->
                    result.onFailure {
                        // A refusal because the original may have printed is a decision, not a new failed job.
                        if (!RetryGatePolicy.shouldRecordFailedJob(it)) return@onFailure
                        val safePayload = RetryGatePolicy.reprintPayload(originalPayload, printer.buildPayload()).withSafeCopies()
                        registerFailure(printer, settings.lastJobDocumentName ?: file.name, protocol, "reprint", safePayload.copies, it.message ?: "Failed", 0, file.length(), 0, safePayload, false, it.stackTraceToString().take(1200))
                        logPipeline("REPRINT", "submission finished status=FAILED error=${it.message ?: it.javaClass.simpleName}")
                    }.onSuccess {
                        logPipeline("REPRINT", "submission finished status=SUCCESS protocol=$protocol")
                    }
                }
            }
            else -> Result.failure(IllegalStateException("No reprintable job available"))
        }
    }

    suspend fun exportPrintersJson(printers: List<PrinterDevice>, includeSecrets: Boolean = false): String {
        val root = JSONObject()
        root.put("app", "TolbaPrint")
        root.put("version", 3)
        root.put("formatVersion", BACKUP_FORMAT_VERSION)
        // Row 20.3: a credential never leaves the device in plaintext, so this marker is
        // always true now and includeSecrets no longer changes what is written.
        root.put("secretsRedacted", true)
        root.put("printers", JSONArray().apply { printers.forEach { put(it.toJson(includeSecrets)) } })
        return root.toString(2)
    }

    suspend fun exportJobsCsv(jobs: List<PrintJob>): String = com.mtolba.printerhubpro.printing.JobCentre.csv(jobs)

    suspend fun exportJobsJson(jobs: List<PrintJob>): String = com.mtolba.printerhubpro.printing.JobCentre.json(jobs)

    suspend fun exportJobsHtmlReport(jobs: List<PrintJob>): String = com.mtolba.printerhubpro.printing.JobCentre.html(jobs)

    /**
     * S-2 (spec §22): full backup export. Credentials are redacted by default
     * (authPassword exported as "" and "secretsRedacted"=true written into the
     * JSON so importers know). Pass includeSecrets=true ONLY for an explicit
     * user opt-in full-transfer backup — that emits decrypted plaintext by
     * design, which restoreBackup re-encrypts on import.
     */
    /**
     * Row 20.3: written into every export root so a future import can refuse a payload it
     * does not understand instead of guessing at its shape.
     */
    private val BACKUP_FORMAT_VERSION = 1

    suspend fun exportBackup(
        printers: List<PrinterDevice>,
        jobs: List<PrintJob>,
        settings: AppSettings,
        includeSecrets: Boolean = false
    ): String {
        val root = JSONObject()
        root.put("app", "TolbaPrint")
        root.put("developer", "Abdul-Rahman Tolba Mohamed")
        root.put("formatVersion", BACKUP_FORMAT_VERSION)
        // Row 20.3: no secret is ever written to an export in plaintext, and no flag turns
        // that off. includeSecrets stays a printer-credential opt-in and never reaches settings.
        root.put("secretsRedacted", true)
        root.put("settings", settings.toExportJson())
        root.put("printers", JSONArray().apply { printers.forEach { put(it.toJson(includeSecrets)) } })
        root.put("jobs", JSONArray().apply { jobs.forEach { put(it.toJson()) } })
        return root.toString(2)
    }

    /**
     * Row 20.3: settings on their own. Same filter as the backup (SecretSettings.filterExport) and then
     * ExportRules.leakedKeys over the whole document. If anything secret-looking carries a value the
     * export is refused before a file exists.
     */
    suspend fun exportSettingsJson(settings: AppSettings): String {
        val root = JSONObject()
        root.put("app", "TolbaPrint")
        root.put("kind", "settings")
        root.put("formatVersion", ExportRules.FORMAT_VERSION)
        root.put("secretsRedacted", true)
        root.put("settings", settings.toExportJson())
        return refuseIfSecret(root).toString(2)
    }

    /** Row 20.3: the saved printer records on their own (no job history, no settings), credentials blank. */
    suspend fun exportProfilesJson(printers: List<PrinterDevice>): String {
        val root = JSONObject()
        root.put("app", "TolbaPrint")
        root.put("kind", "profiles")
        root.put("formatVersion", ExportRules.FORMAT_VERSION)
        root.put("secretsRedacted", true)
        root.put("profiles", JSONArray().apply { printers.forEach { put(it.toJson(false)) } })
        return refuseIfSecret(root).toString(2)
    }

    private fun refuseIfSecret(root: JSONObject): JSONObject {
        val leaked = ExportRules.leakedKeys(plainOf(root))
        if (leaked.isNotEmpty()) throw ExportRefusedException(leaked)
        return root
    }

    private fun plainOf(value: Any?): Any? = when (value) {
        is JSONObject -> value.keys().asSequence().associateWith { plainOf(value.opt(it)) }
        is JSONArray -> (0 until value.length()).map { plainOf(value.opt(it)) }
        JSONObject.NULL -> null
        else -> value
    }

    /** Row 20.3: refuses a file whose formatVersion is present and not exactly the known one, before anything is written. */
    private fun requireKnownVersion(root: JSONObject, legacyAllowed: Boolean) {
        val check = ExportRules.checkVersion(if (root.has("formatVersion")) root.opt("formatVersion") else null, legacyAllowed)
        if (check is ExportRules.VersionCheck.Refused) throw ImportRefusedException(check.found)
        // A backup or printers file never carries a kind; a settings or profiles file given to this path is the wrong file.
        if (legacyAllowed && root.has("kind")) throw ImportRefusedException("kind=" + root.optString("kind"))
    }

    /** Row 20.3: settings from a settingsJson file. Version required, kind must be settings, stored secrets kept. */
    suspend fun restoreSettingsJson(json: String) {
        val root = JSONObject(json)
        requireKnownVersion(root, legacyAllowed = false)
        if (root.optString("kind") != "settings") throw ImportRefusedException("kind=" + root.optString("kind", "missing"))
        val settingsObj = root.optJSONObject("settings") ?: throw ImportRefusedException("no settings")
        val current = settingsStore.settings.first()
        saveSettings(SettingsImport.keepStoredSecrets(settingsObj.toSettings(), current))
    }

    /**
     * 50.9: the record of a cancel that won inside the undo hold window.
     *
     * A held job is never submitted - the send lives in the dispatch lambda, which the timer reaches only
     * if it wins the boundary first - so a cancel here means nothing was submitted and no bytes reached the
     * printer. The row says CANCELED and never FAILED: the user made a decision, and recording it as a
     * failure would be a quieter version of the lie this replaces. statusSource is APP because the app is
     * what knows this happened; truthfulEstimate is false because no printer confirmed anything.
     *
     * Written once per winning tap: UndoHoldRegistry.undo calls its onCancel only when the compareAndSet
     * from HELD to CANCELLED wins, and a second tap returns CANCELLED without reaching it.
     *
     * The undo registry's own prune drops its SharedPreferences entry and never touches these tables, so the
     * row outlives the registry entry and ages out only through JobRetentionRules, like any finished job.
     *
     * Readers checked: the dashboard counts exclude 'cancelled' from active jobs and count only 'completed'
     * as completed; lastConfirmedJobFor requires COMPLETED or SUCCESS from the printer, so this row can never
     * be a confirmed print; AlertsScreen filters FAILED only; RescanCapabilityRefresh lists active states only.
     */
    suspend fun recordCancelledHold(
        printerName: String,
        printerIp: String,
        documentName: String,
        protocolUsed: String,
        printerId: String? = null,
        traceId: String = ""
    ): PrintJob {
        val job = PrintJob(
            printerId = printerId,
            printerName = printerName,
            printerIp = printerIp,
            documentName = documentName,
            protocolUsed = protocolUsed,
            status = JobStatus.CANCELED.name,
            lifecycleState = JobStatus.CANCELED.name,
            statusSource = STATUS_SOURCE_APP,
            truthfulEstimate = false,
            traceId = traceId,
            message = "أُلغي من المستخدم داخل نافذة التراجع قبل الإرسال، ولم يُرسل شيء إلى الطابعة."
        )
        jobDao.upsert(job)
        historyDao.insertJobEvent(
            JobEventEntity(
                jobId = job.id,
                traceId = traceId,
                state = EVENT_CANCELLED_BY_USER,
                statusSource = STATUS_SOURCE_APP,
                truthfulEstimate = false,
                progressPercent = -1,
                message = "ألغاه المستخدم داخل نافذة التراجع، فلم يُرسل شيء إلى الطابعة."
            )
        )
        return job
    }

    suspend fun importPrintersJson(json: String): Int {
        val root = JSONObject(json)
        requireKnownVersion(root, legacyAllowed = true)
        val arr = root.optJSONArray("printers") ?: JSONArray()
        var count = 0
        for (i in 0 until arr.length()) {
            savePrinter(arr.getJSONObject(i).toPrinter())
            count++
        }
        return count
    }

    /**
     * S-2 (spec §22): accepts BOTH backup generations — legacy files with
     * plaintext authPassword (re-encrypted through the vault by savePrinter)
     * and redacted exports with authPassword=""/"secretsRedacted":true (the
     * credential field stays honestly empty after import). An `enc:v1:` value
     * from another device passes through verbatim; its Keystore key does not
     * travel, so it will decrypt to "" on use — that is the documented honest
     * degradation, not silent data invention.
     */
    suspend fun restoreBackup(json: String): Pair<Int, Int> {
        val root = JSONObject(json)
        requireKnownVersion(root, legacyAllowed = true)
        val printersArr = root.optJSONArray("printers") ?: JSONArray()
        val jobsArr = root.optJSONArray("jobs") ?: JSONArray()
        val settingsObj = root.optJSONObject("settings")

        var printersCount = 0
        var jobsCount = 0

        for (i in 0 until printersArr.length()) {
            savePrinter(printersArr.getJSONObject(i).toPrinter())
            printersCount++
        }
        for (i in 0 until jobsArr.length()) {
            jobDao.upsert(jobsArr.getJSONObject(i).toJob())
            jobsCount++
        }
        settingsObj?.let { saveSettings(it.toSettings()) }
        return printersCount to jobsCount
    }

    suspend fun deleteJob(id: String) {
        jobDao.deleteById(id)
    }

    suspend fun clearJobs() {
        jobDao.clearAll()
    }

    suspend fun cancelJob(jobId: String, reason: String = "Cancelled by user"): Result<PrintJob> {
        val job = jobDao.getById(jobId)
            ?: return Result.failure(IllegalStateException("Job not found: $jobId"))
        val lifecycle = safeJobStatus(job.lifecycleState.ifBlank { job.status })
        if (lifecycle in setOf(JobStatus.COMPLETED, JobStatus.SUCCESS, JobStatus.FAILED, JobStatus.CANCELED)) {
            return Result.failure(
                IllegalStateException("Job cannot be cancelled in state ${job.lifecycleState.ifBlank { job.status }}")
            )
        }
        val traceId = job.traceId.ifBlank { "CANCEL_${job.id}" }
        // C: accept the cancel locally FIRST — every send loop for this traceId checks
        // this signal before pushing the next copy/chunk, so no further page data is
        // written for this job after this point.
        val cancelSignalAccepted = JobTrackingEngine.requestCancel(job.traceId)
        JobTrackingEngine.markCancelRequested(
            traceId,
            if (cancelSignalAccepted) "تم قبول طلب الإلغاء محليًا وجارٍ إيقاف دفع البيانات."
            else "طلب إلغاء للمهمة (لا يوجد إرسال نشط بهذا المعرف)."
        )
        val tracking = peekIppJobTracking(job.traceId)
        // 34.1: a cable or Bluetooth job cannot have an IPP handle, whatever its protocol column says.
        val isIppJob = protocolReportsJobState(job.protocolUsed, job.transport)
        val attemptedIppCancel = isIppJob && tracking != null && tracking.jobId > 0 &&
            HostShape.isHostShaped(tracking.host)

        // Real IPP Cancel-Job (op 0x0008) against the submission-time endpoint — the proven one,
        // so no endpoint-fallback dance here. Without a live handle there is nothing to send.
        var cancelResult: RustNetBridge.IppOperationResult? = null
        if (attemptedIppCancel && tracking != null) {
            cancelResult = runCatching {
                ippCancelCall(
                    RustNetBridge.IppEndpoint(
                        host = tracking.host,
                        port = tracking.port,
                        path = tracking.path,
                        serviceType = tracking.serviceType,
                        protocolHint = tracking.protocolHint,
                        allowSelfSignedTls = tracking.allowSelfSignedTls
                    ),
                    tracking.jobId,
                    reason,
                    5000,
                    "IPP_CANCEL_${job.traceId}"
                )
            }.onFailure { error ->
                logPipeline(
                    job.traceId,
                    "ipp cancel bridge error jobId=${tracking.jobId} error=${error.message ?: error.javaClass.simpleName}"
                )
            }.getOrNull()
        }

        val printerConfirmed = cancelResult?.ok == true
        val cancelMessage = JobCancelMessages.build(
            printerConfirmed = printerConfirmed,
            cancelAttempted = attemptedIppCancel,
            jobId = tracking?.jobId ?: -1,
            protocolUsed = job.protocolUsed,
            transport = job.transport,
            reason = reason
        )
        if (cancelResult != null) {
            if (printerConfirmed) {
                // Confirmed by the printer: stop polling; the row is terminal anyway.
                removeIppJobTracking(job.traceId)
            }
            // On printer-side failure the tracking entry is intentionally kept: a later poll may
            // still report the job as canceled/completed and reconcile the row truthfully.
            logPipeline(
                job.traceId,
                "ipp cancel jobId=${tracking?.jobId ?: -1} confirmed=$printerConfirmed http=${cancelResult.httpStatus} ipp=${cancelResult.ippStatusCode}:${cancelResult.ippStatusText} classification=${cancelResult.classification}"
            )
        }
        val event = JobTrackingEngine.markCanceled(traceId, cancelMessage)
        val updated = JobTrackingEngine.apply(job, event).copy(
            status = JobStatus.CANCELED.name,
            lifecycleState = JobStatus.CANCELED.name,
            message = cancelMessage
        )
        jobDao.upsert(updated)
        return Result.success(updated)
    }

    suspend fun retryJob(jobId: String): Result<Unit> {
        val target = jobDao.getById(jobId)
            ?: return Result.failure(IllegalStateException("Job not found: $jobId"))
        val lifecycle = safeJobStatus(target.lifecycleState.ifBlank { target.status })
        if (lifecycle !in setOf(JobStatus.FAILED, JobStatus.CANCELED)) {
            return Result.failure(
                IllegalStateException("Retry is only available for failed/cancelled jobs.")
            )
        }
        val printerId = target.printerId
            ?: return Result.failure(IllegalStateException("Target job has no printer reference."))

        // Ask the journal about the ORIGINAL send before anything is sent. No journal entry = allow
        // (a manual press on an older job is the user's own decision).
        when (val gate = retryGateFor(printerId)) {
            is RetryGate.DecisionRequired -> return Result.failure(
                com.mtolba.printerhubpro.printing.InterruptedSendException(gate.key, RetryGatePolicy.DECISION_MESSAGE)
            )
            is RetryGate.Blocked -> return Result.failure(
                IllegalStateException("Retry blocked: the original send is ${gate.stage.name.lowercase()}. Check the printer before printing again.")
            )
            RetryGate.CacheMismatch -> return Result.failure(
                IllegalStateException("Retry blocked: the cached document no longer matches the job that was recorded. Print it again from the file.")
            )
            RetryGate.Clear -> Unit
        }

        val currentSettings = settingsStore.settings.first()
        val lastPrinterId = currentSettings.lastJobPrinterId
            ?: return Result.failure(IllegalStateException("No retryable payload is cached."))
        val lastProtocol = currentSettings.lastJobProtocol
            ?: return Result.failure(IllegalStateException("No cached protocol for retry."))
        val lastDocumentName = currentSettings.lastJobDocumentName
            ?: return Result.failure(IllegalStateException("No cached document metadata for retry."))

        if (printerId != lastPrinterId ||
            !lastProtocol.equals(target.protocolUsed, ignoreCase = true) ||
            !lastDocumentName.equals(target.documentName, ignoreCase = false)
        ) {
            return Result.failure(
                IllegalStateException(
                    "Historical payload is unavailable for this job. Retry is allowed only when the same cached payload is still present."
                )
            )
        }

        when (currentSettings.lastJobType) {
            "file" -> {
                val path = currentSettings.lastJobFilePath
                    ?: return Result.failure(IllegalStateException("Cached file payload path is missing."))
                val file = File(path)
                if (!file.exists() || !file.isFile || file.length() <= 0L) {
                    return Result.failure(IllegalStateException("Cached file payload is no longer readable."))
                }
            }
            "text" -> {
                if (currentSettings.quickTextTemplate.isBlank()) {
                    return Result.failure(IllegalStateException("Cached text payload is empty."))
                }
            }
            else -> {
                return Result.failure(IllegalStateException("No retryable payload type is available."))
            }
        }

        val printers = printerDao.getAllOnce()
        return reprintLastJob(printers, currentSettings)
    }

    override suspend fun listPrinters(): List<PrinterDevice> {
        return printerDao.getAllOnce().filter { !com.mtolba.printerhubpro.core.DeviceOverrides.hiddenFromPrinterLists(it) }
    }

    override suspend fun getPrinter(printerId: String): PrinterDevice? {
        return printerDao.getAllOnce().firstOrNull { it.id == printerId }
    }

    override suspend fun listJobs(): List<PrintJob> {
        return jobDao.getAllOnce()
    }

    override suspend fun submitPrint(
        printerId: String,
        filePath: String,
        copies: Int,
        pageRange: String,
        traceId: String,
        overrides: com.mtolba.printerhubpro.printing.PrintJobOverrides?
    ): Result<String> {
        val printer = printerDao.getAllOnce().firstOrNull { it.id == printerId }
            ?: return Result.failure(IllegalStateException("Printer not found: $printerId"))
        val file = File(filePath)
        if (!file.exists() || !file.isFile) {
            return Result.failure(IllegalStateException("File not found: $filePath"))
        }

        val normalizedRequestedRange = pageRange.trim().ifBlank { "All" }
        val preparedSelection = runCatching {
            buildPreparedSelectionForSubmit(file, normalizedRequestedRange)
        }.getOrElse { return Result.failure(it) }

        return runCatching {
            // Payload built inside the guard so a corrupt stored preset (INVALID)
            // surfaces as Result.failure with the Arabic reason instead of a raw throw.
            // Row 52.26: the settings this job chose sit on top of the stored preset, so a paper size,
            // colour, duplex, quality or media type picked on the screen travels with the job instead of
            // being replaced by the preset. The canonical plan below then resolves them against what the
            // printer reported, exactly as it does for a preset value.
            val payload = (overrides ?: com.mtolba.printerhubpro.printing.PrintJobOverrides()).applyTo(
                printer.buildPayload(
                    copies = copies.coerceIn(1, 999),
                    submissionId = traceId,
                    failOnInvalidPreset = true
                )
            ).copy(
                pageRange = preparedSelection.normalizedPageRange,
                requestTraceId = traceId
            )
            val protocol = printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol))
            // Spec §4.2: the web/legacy submission path goes through the canonical plan
            // like every other path (same validation, same normalization).
            val plan = buildCanonicalPrintPlan(
                printer = printer,
                selectedProtocol = protocol,
                requestedPayload = payload,
                executionPath = PrintExecutionPath.DIRECT_BACKEND,
                sourceUris = listOf(Uri.fromFile(file)),
                selectedPages = emptySet(),
                totalPages = preparedSelection.preparedFile.pageCount ?: 0,
                pageRangeText = preparedSelection.normalizedPageRange,
                preparedDocuments = listOf(
                    CanonicalPreparedDocument.fromPreparedFile(
                        preparedSelection.preparedFile,
                        fromPageFiltering = preparedSelection.cleanupTemp != null
                    )
                ),
                // 30.2 stage B: this submission starts at a tap on the web/legacy submit action.
                confirmed = true
            )
            try {
                submitCanonicalPrintPlan(
                    printer = printer,
                    plan = plan,
                    currentSettings = null,
                    // 38.21: this submit starts at a tap on the web/legacy action, which is the answer.
                    officeTextApproved = true
                ).getOrThrow()
                val latest = jobDao.getLastJob()
                latest?.id ?: UUID.randomUUID().toString()
            } finally {
                preparedSelection.cleanupTemp?.let { temp ->
                    if (temp.exists()) {
                        runCatching { temp.delete() }
                    }
                }
            }
        }
    }

    override fun listFilesForWeb(): List<File> {
        val candidates = buildList {
            add(context.filesDir)
            add(context.cacheDir)
            context.getExternalFilesDir(null)?.let { add(it) }
            context.getExternalFilesDir("documents")?.let { add(it) }
            context.getExternalFilesDir("downloads")?.let { add(it) }
        }.filter { it.exists() && it.isDirectory }

        return candidates.flatMap { dir ->
            dir.listFiles()?.toList().orEmpty()
        }.filter { file ->
            file.isFile &&
                file.canRead() &&
                file.length() > 0 &&
                file.length() <= (120L * 1024L * 1024L)
        }.sortedByDescending { it.lastModified() }
            .take(200)
    }

    override fun uploadTargetDir(): File {
        return File(context.filesDir, "web_uploads").apply { mkdirs() }
    }

    // Spec 11.2: the setup values a job record carries. Auto or unknown stays null (not reported), never a guess.
    private fun jobPaperSize(p: PrintPayload): String? = p.paperSize.takeIf { it != PaperSize.UNKNOWN }?.name
    private fun jobColorMode(p: PrintPayload): String? = p.colorMode.takeIf { it != ColorMode.AUTO }?.name
    // 50.4: what was submitted after the app's own adjustment. Unset or automatic is null, never a default.
    private fun jobOrientation(p: PrintPayload): String? = p.orientation.name
    private fun jobQuality(p: PrintPayload): String? = p.quality.takeIf { it != PrintQuality.UNKNOWN }?.name
    private fun jobMargins(p: PrintPayload): String? = p.margins.takeIf { it.isNotBlank() }
    private fun jobMediaType(p: PrintPayload): String? = p.mediaType.takeIf { it.isNotBlank() && !it.equals("Auto", true) }
    private fun jobPaperSource(p: PrintPayload): String? = p.paperSource.takeIf { it != PaperSource.AUTO }?.name
    private fun jobDuplex(p: PrintPayload): Boolean? = when (p.duplexMode) {
        DuplexMode.AUTO -> null
        DuplexMode.SIMPLEX -> false
        DuplexMode.DUPLEX_LONG, DuplexMode.DUPLEX_SHORT -> true
    }

    private suspend fun registerSuccess(
        printer: PrinterDevice,
        documentName: String,
        protocol: PrinterProtocol,
        fileType: String,
        copies: Int,
        message: String,
        durationMs: Long,
        fileSizeBytes: Long,
        pageCount: Int,
        payload: PrintPayload,
        retried: Boolean,
        diagnosticLog: String,
        /**
         * 50.45: the journal key this send was made under, carried onto the row so the failure block can
         * open this job's own recovery plan. Default empty: a path with no key in hand records none, and the
         * surface is then not offered rather than guessing at a key.
         */
        submissionKey: String = "",
        /** Where this job came from, from [com.mtolba.printerhubpro.printing.JobOrigin]. Blank records none. */
        origin: String = ""
    ) {
        // One identity: when this send was journaled the row carries the same key the journal entry and
        // the tracking record use, so the poll that runs from the live-status service reaches the
        // tracking record from the row alone. A path with no journal key keeps its request trace.
        val pipelineTrace = payload.requestTraceId.ifBlank { nextSubmissionId("JOB_TRACE") }
        val traceId = IppJobIdentity.keyOf(submissionKey, pipelineTrace)
        // 6.3/32.3: when the scaling ladder substituted a mode, the row says so in the app's own words.
        val planSentence = takeIppPlanSentence(pipelineTrace)
        // 34.1: the same classifier the send dispatch used, on the same printer row.
        val transport = printer.jobTransport()
        // IPP acceptance is not completion: when the printer returned a job-id we keep the
        // job non-terminal and reconcileLiveJobs polls Get-Job-Attributes for the real state.
        val ippTracking = if (protocol == PrinterProtocol.IPP) peekIppJobTracking(traceId) else null
        val awaitingPrinterConfirmation = ippTracking != null && ippTracking.jobId > 0
        // 34.1: only a network IPP send can have been accepted over IPP. A cable job whose protocol column
        // says IPP never spoke IPP, so it must not claim an IPP acceptance it cannot have.
        val ippAcceptedWithoutHandle = protocolReportsJobState(protocol.name, transport.name) &&
            !awaitingPrinterConfirmation
        // 51: the sentence this row stores and the name of the line the screen words instead of it, composed in one
        // place so the key cannot drift from its sentence. The plan sentence is handed in rather than appended
        // afterwards: a substituted scaling mode has to survive the screen's wording too, and when it cannot the key
        // is withheld instead of dropping it.
        val deliveryLine = JobDeliveryMessage.compose(
            awaitingPrinterConfirmation = awaitingPrinterConfirmation,
            ippJobId = ippTracking?.jobId ?: 0,
            ippAcceptedWithoutHandle = ippAcceptedWithoutHandle,
            baseMessage = message,
            protocolUsed = protocol.name,
            transport = transport,
            planSentence = planSentence
        )
        val effectiveMessage = if (awaitingPrinterConfirmation) {
            // Verifiable printer acceptance: IPP job-id captured; reconciliation polls
            // Get-Job-Attributes for the real state.
            JobTrackingEngine.markPrinterAccepted(
                traceId,
                message = deliveryLine.message,
                messageKey = deliveryLine.messageKey,
                messageParams = deliveryLine.messageParams
            )
        } else {
            // No printer-side completion evidence for this path (transport delivery
            // only, or IPP accepted without a job-id): the row still completes with the
            // existing display value, but truthfulEstimate=true — it is an estimate
            // that the printer printed, NOT a printer report.
            JobTrackingEngine.markTransportDeliveredEstimate(
                traceId,
                message = deliveryLine.message,
                messageKey = deliveryLine.messageKey,
                messageParams = deliveryLine.messageParams
            )
        }.message
        val completedEvent = JobTrackingEngine.snapshot(traceId)
        val updatedPrinter = printer.copy(
            // Transport delivery alone never proves a successful physical print.
            lastSuccessAt = printer.lastSuccessAt,
            status = PrinterOnlineState.ONLINE.name,
            jobTrackingJson = completedEvent?.let { event ->
                JSONObject().apply {
                    put("traceId", event.traceId)
                    put("state", event.state.name)
                    put("progressPercent", event.progressPercent)
                    put("truthfulEstimate", event.truthfulEstimate)
                    put("statusSource", event.statusSource)
                    put("updatedAt", event.updatedAt)
                    put("message", event.message)
                }.toString()
            } ?: printer.jobTrackingJson
        )
        savePrinter(updatedPrinter)
        settingsStore.update {
            it.copy(
                lastPrinterId = printer.id,
                lastProtocol = protocol.name,
                lastPaperSource = payload.paperSource.name,
                lastJobPrinterId = printer.id,
                lastJobProtocol = protocol.name,
                lastJobDocumentName = documentName
            )
        }
        jobDao.upsert(
            PrintJob(
                id = UUID.randomUUID().toString(),
                origin = origin,
                printerId = printer.id,
                printerName = printer.customName.ifBlank { printer.name },
                printerIp = printer.ip,
                documentName = documentName,
                protocolUsed = protocol.name,
                transport = transport.name,
                createdAt = System.currentTimeMillis(),
                status = if (awaitingPrinterConfirmation) JobStatus.SUBMITTED.name else JobStatus.UNKNOWN.name,
                lifecycleState = completedEvent?.state?.name ?: JobStatus.UNKNOWN.name,
                progressPercent = completedEvent?.progressPercent ?: -1,
                truthfulEstimate = completedEvent?.truthfulEstimate ?: false,
                submittedAt = completedEvent?.updatedAt ?: System.currentTimeMillis(),
                completedAt = 0L,
                statusSource = completedEvent?.statusSource ?: JobTrackingEngine.SOURCE_UNKNOWN,
                traceId = traceId,
                submissionKey = submissionKey,
                message = effectiveMessage,
                // The key travels with the sentence it keys, on the row the mapper reads.
                messageKey = deliveryLine.messageKey,
                messageParams = deliveryLine.messageParams,
                fileType = fileType,
                copies = copies,
                durationMs = durationMs,
                fileSizeBytes = fileSizeBytes,
                pageCount = pageCount,
                presetName = printer.presetName,
                retried = retried,
                diagnosticLog = listOf(
                    diagnosticLog,
                    DiagnosticsEngine.asText(traceId)
                ).filter { it.isNotBlank() }.joinToString("\n"),
                pageRange = payload.pageRange,
                scalingMode = payload.scalingMode,
                targetGroup = if (printer.isFavorite) "Favorite" else "Single",
                paperSize = jobPaperSize(payload),
                colorMode = jobColorMode(payload),
                duplex = jobDuplex(payload),
                orientation = jobOrientation(payload),
                quality = jobQuality(payload),
                margins = jobMargins(payload),
                paperSource = jobPaperSource(payload),
                mediaType = jobMediaType(payload),
                presetAdjustmentsJson = PresetAdjustmentsCodec.toJson(payload.presetAdjustments),
                ippJobId = ippTracking?.jobId?.takeIf { it > 0 }
            )
        )
    }

    private suspend fun registerFailure(
        printer: PrinterDevice,
        documentName: String,
        protocol: PrinterProtocol?,
        fileType: String,
        copies: Int,
        message: String,
        durationMs: Long,
        fileSizeBytes: Long,
        pageCount: Int,
        payload: PrintPayload,
        retried: Boolean,
        diagnosticLog: String,
        /**
         * 50.45: the journal key this send was made under, carried onto the row so the failure block can
         * open this job's own recovery plan. Default empty: a path with no key in hand records none, and the
         * surface is then not offered rather than guessing at a key.
         */
        submissionKey: String = "",
        /** Where this job came from, from [com.mtolba.printerhubpro.printing.JobOrigin]. Blank records none. */
        origin: String = ""
    ) {
        val traceId = payload.requestTraceId.ifBlank { nextSubmissionId("JOB_TRACE") }
        // 6.3/32.3: a job that failed still sent a mode, so the row still says which one it sent.
        val planSentence = takeIppPlanSentence(traceId)
        fun withPlanSentence(base: String): String = if (planSentence.isBlank()) base else "$base $planSentence"
        // 34.1: the same classifier the send dispatch used, on the same printer row.
        val transport = printer.jobTransport()
        // 11.2: the structured code is the IPP status keyword the printer itself answered with, read from the failure
        // text the send path wrote ("ipp=<code>:<keyword>"). No keyword in the text means null, never a guess.
        val errorCode = IppErrorCode.fromFailureText(message) ?: IppErrorCode.fromFailureText(diagnosticLog)
        JobTrackingEngine.markFailed(traceId, message, errorCode)
        val failedEvent = JobTrackingEngine.snapshot(traceId)
        val preservedStatus = when (parseOnlineState(printer.status)) {
            PrinterOnlineState.ONLINE,
            PrinterOnlineState.OFFLINE,
            PrinterOnlineState.BUSY,
            PrinterOnlineState.DEGRADED -> printer.status
            else -> PrinterOnlineState.UNKNOWN.name
        }
        savePrinter(
            printer.copy(
                status = preservedStatus,
                jobTrackingJson = failedEvent?.let { event ->
                    JSONObject().apply {
                        put("traceId", event.traceId)
                        put("state", event.state.name)
                        put("progressPercent", event.progressPercent)
                        put("truthfulEstimate", event.truthfulEstimate)
                        put("statusSource", event.statusSource)
                        put("updatedAt", event.updatedAt)
                        put("message", event.message)
                    }.toString()
                } ?: printer.jobTrackingJson
            )
        )
        jobDao.upsert(
            PrintJob(
                id = UUID.randomUUID().toString(),
                origin = origin,
                printerId = printer.id,
                printerName = printer.customName.ifBlank { printer.name },
                printerIp = printer.ip,
                documentName = documentName,
                protocolUsed = protocol?.name.orEmpty(),
                transport = transport.name,
                createdAt = System.currentTimeMillis(),
                status = JobStatus.FAILED.name,
                lifecycleState = failedEvent?.state?.name ?: JobStatus.FAILED.name,
                progressPercent = failedEvent?.progressPercent ?: -1,
                truthfulEstimate = failedEvent?.truthfulEstimate ?: false,
                submittedAt = failedEvent?.updatedAt ?: 0L,
                completedAt = System.currentTimeMillis(),
                statusSource = failedEvent?.statusSource ?: JobTrackingEngine.SOURCE_UNKNOWN,
                traceId = traceId,
                submissionKey = submissionKey,
                message = withPlanSentence(message),
                fileType = fileType,
                copies = copies,
                durationMs = durationMs,
                fileSizeBytes = fileSizeBytes,
                pageCount = pageCount,
                presetName = printer.presetName,
                retried = retried,
                diagnosticLog = listOf(
                    diagnosticLog,
                    DiagnosticsEngine.asText(traceId),
                    printerLastReportedStateLine(printer)
                ).filter { it.isNotBlank() }.joinToString("\n"),
                pageRange = payload.pageRange,
                scalingMode = payload.scalingMode,
                targetGroup = if (printer.isFavorite) "Favorite" else "Single",
                paperSize = jobPaperSize(payload),
                colorMode = jobColorMode(payload),
                duplex = jobDuplex(payload),
                orientation = jobOrientation(payload),
                quality = jobQuality(payload),
                margins = jobMargins(payload),
                paperSource = jobPaperSource(payload),
                mediaType = jobMediaType(payload),
                presetAdjustmentsJson = PresetAdjustmentsCodec.toJson(payload.presetAdjustments),
                errorCode = failedEvent?.errorCode ?: errorCode
            )
        )
    }

    /**
     * The printer's last reported state, as one labelled line for a failed job's diagnosticLog.
     *
     * The failure row's own fields carry protocol text ("IPP Print-Job failed: ...") and app prose,
     * never the printer's words, so no record in the vendor database can be resolved from them. The
     * printer row is the only place the printer's own report survives, and this copies it onto the job
     * at the moment of failure so the fault text extractor has real text to match.
     *
     * The label says exactly what the line is: the printer's last reported state at failure. It is not
     * a cause and not a reason, and it claims nothing the row did not report. A field still holding the
     * model's "not reported" default is left out; when every field is, this returns "" and the caller's
     * filter drops it, so no line is written and nothing is implied.
     *
     * lastStatusDetails also carries app-appended evidence lines on some paths, so this line can hold
     * app prose beside the printer's words. That cannot produce a wrong fix: the extractor matches only
     * a whole vendor key of the printer's own family, so app text can make a match miss, never invent
     * one.
     */
    private fun printerLastReportedStateLine(printer: PrinterDevice): String {
        val notReported = "غير معروف"
        val reported = listOf(
            "status" to printer.status,
            "toner" to printer.tonerStatus,
            "paper" to printer.paperStatus,
            "tray" to printer.trayStatusJson,
            "details" to printer.lastStatusDetails
        ).filter { (_, value) ->
            val v = value.trim()
            v.isNotEmpty() && v != notReported && v != "UNKNOWN" && v != "[]"
        }.map { (field, value) ->
            field + "=" + value.trim().replace('\n', ' ')
        }
        if (reported.isEmpty()) return ""
        return "printer's last reported state at failure: " + reported.joinToString(" | ").take(600)
    }

    /**
     * Records a job that was CANCELLED after the cancel was accepted locally and the
     * send loop stopped before pushing further data (PrintJobCanceledSignal).
     * Messaging stays truthful via JobCancelMessages: for non-IPP transports the row
     * explicitly says the cancel was local-only and printing may have continued.
     */
    private suspend fun registerCanceled(
        printer: PrinterDevice,
        documentName: String,
        protocol: PrinterProtocol,
        fileType: String,
        copies: Int,
        payload: PrintPayload,
        fileSizeBytes: Long,
        /**
         * 50.45: the journal key this send was made under, carried onto the row so the failure block can
         * open this job's own recovery plan. Default empty: a path with no key in hand records none, and the
         * surface is then not offered rather than guessing at a key.
         */
        submissionKey: String = "",
        /** Where this job came from, from [com.mtolba.printerhubpro.printing.JobOrigin]. Blank records none. */
        origin: String = "",
        /**
         * 50.13.a: the key of a line the screen words itself. Empty for the ordinary cancel, which says the job
         * was cancelled and nothing more; "CANCELED_AFTER_DATA" when part of the job may have printed.
         */
        explanationKey: String = "",
        /** The values that key's sentence speaks, as JSON. */
        explanationParams: String = ""
    ) {
        val traceId = payload.requestTraceId.ifBlank { nextSubmissionId("JOB_TRACE") }
        // 34.1: the same classifier the send dispatch used, on the same printer row.
        val transport = printer.jobTransport()
        val tracking = peekIppJobTracking(traceId)
        val cancelMessage = JobCancelMessages.build(
            printerConfirmed = false,
            cancelAttempted = protocolReportsJobState(protocol.name, transport.name) &&
                tracking != null && tracking.jobId > 0,
            jobId = tracking?.jobId ?: -1,
            protocolUsed = protocol.name,
            transport = transport.name,
            reason = "أُلغيت المهمة أثناء الإرسال — توقف دفع البيانات قبل اكتمالها."
        )
        JobTrackingEngine.markCanceled(traceId, cancelMessage)
        // The aborted send loop has fully unwound by the time we get here — retire the
        // cancel signal so future (explicit, new-trace) submissions start clean.
        JobTrackingEngine.clearCancelRequest(traceId)
        val canceledEvent = JobTrackingEngine.snapshot(traceId)
        jobDao.upsert(
            PrintJob(
                id = UUID.randomUUID().toString(),
                origin = origin,
                printerId = printer.id,
                printerName = printer.customName.ifBlank { printer.name },
                printerIp = printer.ip,
                documentName = documentName,
                protocolUsed = protocol.name,
                transport = transport.name,
                createdAt = System.currentTimeMillis(),
                status = JobStatus.CANCELED.name,
                lifecycleState = JobStatus.CANCELED.name,
                progressPercent = canceledEvent?.progressPercent ?: -1,
                truthfulEstimate = canceledEvent?.truthfulEstimate ?: false,
                submittedAt = canceledEvent?.updatedAt ?: 0L,
                completedAt = System.currentTimeMillis(),
                statusSource = canceledEvent?.statusSource ?: JobTrackingEngine.SOURCE_USER,
                traceId = traceId,
                submissionKey = submissionKey,
                message = cancelMessage,
                explanationKey = explanationKey,
                explanationParams = explanationParams,
                fileType = fileType,
                copies = copies,
                durationMs = 0,
                fileSizeBytes = fileSizeBytes,
                pageCount = 0,
                presetName = printer.presetName,
                retried = false,
                diagnosticLog = DiagnosticsEngine.asText(traceId),
                pageRange = payload.pageRange,
                scalingMode = payload.scalingMode,
                targetGroup = if (printer.isFavorite) "Favorite" else "Single",
                paperSize = jobPaperSize(payload),
                colorMode = jobColorMode(payload),
                duplex = jobDuplex(payload),
                orientation = jobOrientation(payload),
                quality = jobQuality(payload),
                margins = jobMargins(payload),
                paperSource = jobPaperSource(payload),
                mediaType = jobMediaType(payload),
                presetAdjustmentsJson = PresetAdjustmentsCodec.toJson(payload.presetAdjustments)
            )
        )
    }

    /**
     * Records an UNCERTAIN outcome: the document body reached the printer but the
     * final response was lost. The job may have printed, so the row stays
     * non-terminal as Unknown/StatusUnavailable (truthfulEstimate=true) and is NEVER
     * auto-retried — only an explicit user action may print it again.
     */
    private suspend fun registerUncertainOutcome(
        printer: PrinterDevice,
        documentName: String,
        protocol: PrinterProtocol,
        fileType: String,
        copies: Int,
        message: String,
        fileSizeBytes: Long,
        payload: PrintPayload,
        /**
         * 50.45: the journal key this send was made under, carried onto the row so the failure block can
         * open this job's own recovery plan. Default empty: a path with no key in hand records none, and the
         * surface is then not offered rather than guessing at a key.
         */
        submissionKey: String = "",
        /** Where this job came from, from [com.mtolba.printerhubpro.printing.JobOrigin]. Blank records none. */
        origin: String = ""
    ) {
        val traceId = payload.requestTraceId.ifBlank { nextSubmissionId("JOB_TRACE") }
        // 34.1: the same classifier the send dispatch used, on the same printer row.
        val transport = printer.jobTransport()
        JobTrackingEngine.markStatusUnavailable(traceId, message)
        val uncertainEvent = JobTrackingEngine.snapshot(traceId)
        jobDao.upsert(
            PrintJob(
                id = UUID.randomUUID().toString(),
                origin = origin,
                printerId = printer.id,
                printerName = printer.customName.ifBlank { printer.name },
                printerIp = printer.ip,
                documentName = documentName,
                protocolUsed = protocol.name,
                transport = transport.name,
                createdAt = System.currentTimeMillis(),
                status = JobStatus.UNKNOWN.name,
                lifecycleState = JobStatus.UNKNOWN.name,
                progressPercent = uncertainEvent?.progressPercent ?: -1,
                truthfulEstimate = uncertainEvent?.truthfulEstimate ?: true,
                submittedAt = uncertainEvent?.updatedAt ?: 0L,
                completedAt = 0L,
                statusSource = uncertainEvent?.statusSource ?: JobTrackingEngine.SOURCE_UNKNOWN,
                traceId = traceId,
                submissionKey = submissionKey,
                message = message,
                fileType = fileType,
                copies = copies,
                durationMs = 0,
                fileSizeBytes = fileSizeBytes,
                pageCount = 0,
                presetName = printer.presetName,
                retried = false,
                diagnosticLog = DiagnosticsEngine.asText(traceId),
                pageRange = payload.pageRange,
                scalingMode = payload.scalingMode,
                targetGroup = if (printer.isFavorite) "Favorite" else "Single",
                paperSize = jobPaperSize(payload),
                colorMode = jobColorMode(payload),
                duplex = jobDuplex(payload),
                orientation = jobOrientation(payload),
                quality = jobQuality(payload),
                margins = jobMargins(payload),
                paperSource = jobPaperSource(payload),
                mediaType = jobMediaType(payload),
                presetAdjustmentsJson = PresetAdjustmentsCodec.toJson(payload.presetAdjustments)
            )
        )
    }

    /**
     * Records the document check a job's own file went through, on the row that job already has.
     *
     * The check runs where the file is (the print service, holding the spool), and the row is written here, so
     * the code is carried across by the job's own trace id rather than by document name: two jobs can share a
     * name, and a warning on the wrong row is worse than no warning. A blank trace id or an unknown row
     * records nothing - the absence of a statement, which is what null means on the column.
     */
    suspend fun recordDocumentCheck(traceId: String, code: String) {
        if (traceId.isBlank() || code.isBlank()) return
        val job = jobDao.findByTraceId(traceId) ?: return
        jobDao.upsert(job.copy(documentCheck = code))
    }

    private suspend fun rememberLastTextJob(printerId: String, protocol: PrinterProtocol, text: String, submissionKey: String, documentHash: String, sentPayload: PrintPayload) {
        rememberRetryCache("text", submissionKey, printerId, protocol, "Text", documentHash, text.length.toLong(), sha1Hex(text.toByteArray(Charsets.UTF_8)), sentPayload)
        settingsStore.update {
            val recentFiles = updateRecentJson(it.recentFilesJson, "Text document")
            val recentSettings = updateRecentJson(it.recentSettingsJson, "${protocol.name}|$printerId")
            it.copy(
                quickTextTemplate = text,
                recentFilesJson = recentFiles,
                recentSettingsJson = recentSettings,
                lastJobPrinterId = printerId,
                lastJobProtocol = protocol.name,
                lastJobType = "text",
                lastJobDocumentName = "Text",
                lastJobFilePath = null
            )
        }
    }

    private suspend fun rememberLastFileJob(printerId: String, protocol: PrinterProtocol, name: String, bytes: ByteArray, submissionKey: String, documentHash: String, sentPayload: PrintPayload) {
        val file = File(context.filesDir, "last_job_payload.bin")
        PrinterNetworkTools.writeBytesToFile(file, bytes)
        // Same moment as the bytes and the lastJob* fields below: one successful send, one identity.
        rememberRetryCache("file", submissionKey, printerId, protocol, name, documentHash, bytes.size.toLong(), sha1Hex(bytes), sentPayload)
        settingsStore.update {
            val recentFiles = updateRecentJson(it.recentFilesJson, name)
            val recentSettings = updateRecentJson(it.recentSettingsJson, "${protocol.name}|$printerId")
            it.copy(
                recentFilesJson = recentFiles,
                recentSettingsJson = recentSettings,
                lastJobPrinterId = printerId,
                lastJobProtocol = protocol.name,
                lastJobType = "file",
                lastJobDocumentName = name,
                lastJobFilePath = file.absolutePath
            )
        }
    }

    internal fun fallbackSequence(
        printer: PrinterDevice,
        selected: PrinterProtocol,
        allowFallback: Boolean,
        requestTraceId: String = ""
    ): List<PrinterProtocol> {
        // Secure print: a PIN or a hold-until can only travel in IPP. Never fall back to RAW/LPD,
        // which would print the job openly. If the printer cannot do IPP the job fails loudly.
        // The lookup uses the request trace id the store is keyed by (the caller's payload id),
        // not the generated submission id, which differs whenever the payload id was blank.
        val secureEntry = securePrintStore.peek(requestTraceId)
        if (SecurePrintGuard.requiresIppOnly(
                requestedAtSubmit = secureEntry != null || securePrintStore.wasRequested(requestTraceId),
                pin = secureEntry?.pin.orEmpty(),
                holdUntil = secureEntry?.holdUntil.orEmpty()
            )
        ) {
            return listOf(PrinterProtocol.IPP)
        }
        // Empty means the printer reported no protocol: unknown, not RAW. Callers fail the job
        // with an explicit message instead of sending to port 9100 on a guess.
        val supported = printer.supportedProtocolsOrdered()
        if (supported.isEmpty()) return emptyList()
        val primary = printer.resolveRequestedProtocol(selected).takeIf { it != PrinterProtocol.AUTO } ?: supported.first()
        val ordered = linkedSetOf<PrinterProtocol>()
        if (selected != PrinterProtocol.AUTO && printer.supportsProtocol(selected)) {
            ordered += selected
        }
        ordered += primary
        supported.forEach { ordered += it }
        return if (!allowFallback) listOf(ordered.first()) else ordered.toList()
    }

    /**
     * What this printer says about a print PIN right now, so the confirm screen can decide whether to
     * offer the field at all. Read through the same Get-Printer-Attributes call the submit gate uses,
     * with the same rule: an unreachable printer, a missing attribute, or a transport that cannot
     * carry a PIN in the clear all come back UNKNOWN, and the UI hides the field rather than offering
     * something the printer will not honour. Never throws; a failure is UNKNOWN, not "supported".
     */
    suspend fun securePrintOffer(printerId: String): SecurePrintOffer {
        val id = printerId.trim()
        if (id.isEmpty()) return SecurePrintOffer.unknown()
        val printer = runCatching { getPrinter(id) }.getOrNull() ?: return SecurePrintOffer.unknown()
        val endpoint = runCatching { resolveIppEndpointConfig(printer) }.getOrNull()
            ?: return SecurePrintOffer.unknown()
        if (!ippEndpointIsEncrypted(endpoint)) return SecurePrintOffer.unknown()
        val capabilities = runCatching { readSecurePrintCapabilities(printer, endpoint, holdUntil = "") }
            .getOrDefault(SecurePrintGuard.Capabilities(null, null))
        val offer = SecurePrintGuard.offerFrom(capabilities, transportEncrypted = true)
        return SecurePrintOffer(
            state = offer.state.name,
            maxPinLength = offer.maxPinLength,
            holdSupported = capabilities.holdSupported
        )
    }

    /**
     * The transport object for the print setup payload. Takes the preview from [transportPreview],
     * the same path the preview call uses, which asks fallbackSequence, the function the submit loop
     * uses; nothing here chooses a transport. Adds two derived facts: whether the printer is recorded
     * with an encrypted endpoint, and whether an https/ipps certificate would be accepted (system
     * roots when self-signed is not allowed, else a saved pin for the address that is dialled first).
     * Returns null when no concrete protocol resolves, so the payload carries nothing.
     */
    suspend fun transportDecision(
        printer: PrinterDevice,
        requested: PrinterProtocol,
        requestedByUser: Boolean,
        requestTraceId: String = ""
    ): TransportDecision? = buildTransport(printer, requested, requestedByUser, requestTraceId).second

    /**
     * The one place a transport is described. [TransportPreview] is built from fallbackSequence (the
     * function every submit path calls) and the fallback rule; [TransportDecision] adds the two derived
     * facts. The preview that is returned carries the decision's encrypted and reason, so the setup
     * payload and the preview call cannot give two answers to the same question.
     */
    private suspend fun buildTransport(
        printer: PrinterDevice,
        requested: PrinterProtocol,
        requestedByUser: Boolean,
        requestTraceId: String
    ): Pair<TransportPreview, TransportDecision?> {
        val allowFallback = runCatching { settingsStore.settings.first().vendorFallbackEnabled }.getOrDefault(true)
        val config = runCatching { resolveIppEndpointConfig(printer) }.getOrNull()
        val ippEncrypted: Boolean? = config?.let { ippEndpointIsEncrypted(it) }
        val raw = TransportPreviewPolicy.build(
            requested = requested,
            rawSequence = fallbackSequence(printer, requested, allowFallback, requestTraceId),
            ippEndpointEncrypted = ippEncrypted
        )
        val encryptedOffered: Boolean? = when {
            printer.supportedProtocolsOrdered().isEmpty() -> null
            !printer.supportsProtocol(PrinterProtocol.IPP) -> false
            else -> ippEncrypted
        }
        val certificateTrustable: Boolean? = if (config == null || ippEncrypted != true) null else ippCertificateWillBeChecked(printer, config)
        val decision = TransportDecisionPolicy.decide(raw, requestedByUser, encryptedOffered, certificateTrustable)
        return TransportDecisionPolicy.merge(raw, decision) to decision
    }

    /**
     * For an https/ipps endpoint: true when the certificate will be checked (system roots when self-signed is
     * not allowed, else a saved pin for the address dialled first), false when a print would be refused for
     * lack of a pin. One rule, used by the transport decision and by the printers-list usability.
     */
    private suspend fun ippCertificateWillBeChecked(printer: PrinterDevice, config: IppEndpointConfig): Boolean {
        val selfSigned = runCatching { settingsStore.settings.first().ippAllowSelfSignedTls }.getOrDefault(false)
        return !selfSigned || tlsPinForFirstDial(printer, config).isNotBlank()
    }

    /**
     * Whether a print to this printer would be refused for lack of a trusted certificate: true or false when
     * that is known, null when the IPP endpoint cannot be resolved for a printer that offers IPP.
     */
    private suspend fun printNeedsTrust(printer: PrinterDevice): Boolean? {
        if (!printer.supportsProtocol(PrinterProtocol.IPP)) return false
        val config = runCatching { resolveIppEndpointConfig(printer) }.getOrNull() ?: return null
        if (!ippEndpointIsEncrypted(config)) return false
        return !ippCertificateWillBeChecked(printer, config)
    }

    /**
     * The usability verdict for the printers list, or null when nothing can be said. The probe fields come from
     * the latest diagnostics_history row, the only per-probe record with its own time (lastSeen is also written by
     * job tracking and saves, so it is not an observation time). ranAt is written after the probe returns, so it can
     * be later than the check by the probe's duration. The window is the engine's own background re-probe interval.
     */
    suspend fun printerUsability(printer: PrinterDevice, nowMs: Long = System.currentTimeMillis()): PrinterUsability? {
        val run = runCatching { historyDao.getDiagnosticsByPrinter(printer.id, 1).firstOrNull() }.getOrNull()
        return PrinterUsabilityPolicy.compose(
            UsabilityEvidence(
                probeAtMs = run?.ranAt,
                probeOnline = run?.let { parseOnlineState(it.onlineTruth) },
                probeReachable = run?.let { r -> ReachabilityTruth.entries.firstOrNull { it.name == r.reachabilityTruth } },
                protocolsKnown = printer.supportedProtocolsOrdered().isNotEmpty(),
                needsTrust = printNeedsTrust(printer),
                nowMs = nowMs,
                windowMs = backgroundProbeIntervalMs(printer)
            )
        )
    }

    /** The fingerprint the engine would enforce on the address a print dials first (same rule as TlsPinStore.applyFor). */
    private fun tlsPinForFirstDial(printer: PrinterDevice, config: IppEndpointConfig): String {
        val dial = buildIppEndpointPlan(printer, config).candidates.firstOrNull()?.host.orEmpty()
        return TlsPinStore.pinForDial(
            TlsPinStore.pinned(config.host, config.port),
            if (dial.isBlank()) "" else TlsPinStore.pinned(dial, config.port)
        )
    }

    /**
     * What a job to this printer will do, readable before submit: the transport it tries first,
     * whether that is encrypted, and what follows if it fails. Read-only; nothing is sent and no
     * printer is probed. The sequence is the same one the submit loop walks (fallbackSequence, then
     * the fallback rule), so it cannot show a fallback the loop would refuse. transportEncrypted and
     * reason come from the same decision as the print setup payload. Returns null when the
     * printer id is unknown.
     */
    suspend fun transportPreview(
        printerId: String,
        requested: PrinterProtocol,
        requestTraceId: String = ""
    ): TransportPreview? {
        val printer = runCatching { getPrinter(printerId.trim()) }.getOrNull() ?: return null
        // The protocol in the preview call is the user's live choice: anything but AUTO is a pick.
        return buildTransport(printer, requested, requested != PrinterProtocol.AUTO, requestTraceId).first
    }

    /**
     * Spec 43 fail-closed gate, run after the paper preflight on every submit path. Returns
     * the user-facing refusal (Arabic) or null when the job may go out. It asks the printer
     * what it supports at this moment (job-password / job-hold-until) because those values
     * are not stored anywhere; an unreachable printer or a missing attribute is "unknown"
     * and refuses, never "assume supported".
     */
    private fun securePrintRefusal(printer: PrinterDevice, payload: PrintPayload): String? {
        val traceId = payload.requestTraceId
        val entry = securePrintStore.peek(traceId)
        val requested = securePrintStore.wasRequested(traceId)
        val pin = entry?.pin.orEmpty()
        val hold = entry?.holdUntil.orEmpty()
        if (!requested && pin.isEmpty() && hold.isEmpty()) return null
        val endpoint = resolveIppEndpointConfig(printer)
        val encrypted = endpoint != null && ippEndpointIsEncrypted(endpoint)
        val capabilities = if (endpoint != null && (pin.isNotEmpty() || hold.isNotEmpty())) {
            readSecurePrintCapabilities(printer, endpoint, hold)
        } else {
            SecurePrintGuard.Capabilities(null, null)
        }
        val decision = SecurePrintGuard.decide(
            requestedAtSubmit = requested,
            pin = pin,
            holdUntil = hold,
            protocolName = when {
                endpoint == null -> "RAW"
                encrypted -> "IPPS"
                else -> "IPP"
            },
            transportEncrypted = encrypted,
            passwordSupported = capabilities.passwordSupported,
            maxPasswordLength = capabilities.maxPasswordLength,
            pinLengthUnit = capabilities.pinLengthUnit,
            passwordRepertoireConfigured = capabilities.passwordRepertoireConfigured,
            holdSupported = capabilities.holdSupported,
            // 51.87: the printer holding some jobs is not the printer holding this keyword. Read from
            // the printer's own list, so a stale or direct caller cannot send "indefinite" to a printer
            // that only holds night jobs and get a job that prints on a timer.
            requestedHoldAnnounced = capabilities.requestedHoldAnnounced
        )
        if (decision is SecurePrintGuard.Decision.Refuse) {
            android.util.Log.w("PrinterRepository", "secure print refused code=${decision.code}")
            return decision.message
        }
        return null
    }

    /** Mirrors the engine: it uses TLS when the protocol hint or service type says ipps/https. */
    private fun ippEndpointIsEncrypted(endpoint: IppEndpointConfig): Boolean {
        val hint = "${endpoint.protocolHint} ${endpoint.serviceType}".lowercase(Locale.US)
        return hint.contains("ipps") || hint.contains("https")
    }

    private fun readSecurePrintCapabilities(
        printer: PrinterDevice,
        endpoint: IppEndpointConfig,
        holdUntil: String
    ): SecurePrintGuard.Capabilities {
        val allowSelfSignedTls = runCatching {
            runBlocking { settingsStore.settings.first().ippAllowSelfSignedTls }
        }.getOrDefault(false)
        val traceId = nextSubmissionId("IPP_SECURE_CAPS")
        return runCatching {
            val result = runIppOperationWithEndpointFallback(
                printer = printer,
                endpoint = endpoint,
                operationName = "Get-Printer-Attributes",
                timeoutMs = 4000,
                bridgeFailureClassification = baseIppClassification(endpoint),
                traceRequestId = traceId,
                allowSelfSignedTls = allowSelfSignedTls
            ) { rustEndpoint, timeout ->
                RustNetBridge.ippGetPrinterAttributes(
                    endpoint = rustEndpoint,
                    timeoutMs = timeout,
                    requestTraceId = traceId
                )
            }
            if (!result.ok) SecurePrintGuard.Capabilities(null, null)
            else SecurePrintGuard.capabilitiesFrom(result.attributes.map { it.name to it.value }, holdUntil)
        }.getOrDefault(SecurePrintGuard.Capabilities(null, null))
    }

    private fun paperPreflightMessage(printer: PrinterDevice, payload: PrintPayload): String? {
        val paperState = parsePaperTelemetryState(printer.paperStatus)
        if (paperState != PaperTelemetryState.EMPTY &&
            paperState != PaperTelemetryState.LOW) {
            return null
        }
        if (payload.paperSource == PaperSource.AUTO) {
            return "Printer reports a paper issue. Auto tray selection may fail. Choose a specific tray or refill paper."
        }
        return if (isTrayReportedEmpty(printer, payload.paperSource)) {
            "Selected tray (${payload.paperSource.label}) is reported empty. Switch tray or refill paper."
        } else {
            "Printer reports a general paper issue. Check trays before sending the job."
        }
    }

    private fun isTrayReportedEmpty(printer: PrinterDevice, source: PaperSource): Boolean {
        if (source == PaperSource.AUTO) return false
        val arr = runCatching { JSONArray(printer.trayStatusJson) }.getOrNull() ?: return false
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val sourceRaw = obj.optString("source", obj.optString("name", "")).trim()
            val sourceResolved = resolveTraySource(sourceRaw)
            if (sourceResolved != source) continue
            val state = parseTrayTelemetryState(obj.optString("state", obj.optString("status", "")))
            if (state == TrayTelemetryState.EMPTY) return true
            val levelPercent = obj.optInt("levelPercent", -1)
            if (levelPercent in 0..1) return true
        }
        return false
    }

    private fun resolveTraySource(raw: String): PaperSource {
        val token = raw.trim().lowercase(Locale.US)
        return when {
            token.isBlank() -> PaperSource.AUTO
            token == PaperSource.TRAY1.name.lowercase(Locale.US) ||
                token.contains("tray1") ||
                token.contains("tray-1") ||
                token.contains("main") ||
                token.contains("upper") -> PaperSource.TRAY1
            token == PaperSource.TRAY2.name.lowercase(Locale.US) ||
                token.contains("tray2") ||
                token.contains("tray-2") ||
                token.contains("lower") ||
                token.contains("secondary") -> PaperSource.TRAY2
            // 6.16: the manual feed is its own source here too. resolveTraySource decides whether
            // a tray the printer reported empty is the one the user selected, so answering MP for
            // a manual feed both renamed the feed and made the empty-tray warning point at the
            // wrong tray.
            token.contains("manual") -> PaperSource.MANUAL
            token == PaperSource.MP.name.lowercase(Locale.US) ||
                token.contains("bypass") ||
                token.contains("multi-purpose") -> PaperSource.MP
            else -> PaperSource.AUTO
        }
    }

    private fun sanitizeCopies(copies: Int): Int = copies.coerceIn(1, 999)

    private fun PrintPayload.withSafeCopies(): PrintPayload = copy(copies = sanitizeCopies(copies))

    private fun buildSubmissionKey(
        printer: PrinterDevice,
        kind: String,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        documentIdentity: String
    ): String {
        return listOf(
            kind,
            printer.id,
            protocol.name,
            payload.paperSource.name,
            payload.copies.toString(),
            payload.orientation.name,
            payload.paperSize.name,
            payload.quality.name,
            payload.colorMode.name,
            payload.duplexMode.name,
            payload.pageRange.trim(),
            payload.scalingMode.trim(),
            payload.mediaType.trim(),
            documentIdentity
        ).joinToString("|")
    }

    /**
     * Spec 7.3: every setting the payload carries, for the guard. By the time a payload reaches
     * the guard, [buildPayload] has already adapted a stored default the printer cannot take (and
     * put that on the payload as presetAdjustments), so the guard refuses only what is still unsupported.
     * Output bin is not checked: the printer reports no list for it and none is stored.
     */
    /**
     * 32.3: the engine's name ("fit" or "actual") for the payload's scaling text, or null when it has no
     * name there ("fill", blank, anything else), so nothing is checked and nothing is guessed.
     * JobNeeds.scaling for a payload is this value.
     */
    internal fun scalingNeedFor(scalingMode: String?): String? =
        when (scalingMode?.trim()?.lowercase(java.util.Locale.US)) {
            "fit to page", "fit", "auto" -> "fit"
            "actual size", "actual", "none" -> "actual"
            else -> null
        }


    /**
     * 43.2/43.5: the job's account fields are registered by setJobAccounting under the submission's trace id and read
     * (peek) when the IPP request is built. Whatever the outcome, accepted, refused, failed or thrown, they are removed
     * when the submission ends, so a retry or a later job that reuses the id never carries an old account. A null id
     * clears nothing. The guard below is unchanged.
     */
    private suspend fun <T> runWithSubmissionGuard(
        key: String,
        decisionId: String? = null,
        settings: JobSettingsRequest? = null,
        scalingMode: String? = null,
        needs: RecordedJobNeeds? = null,
        groupKey: String? = null,
        partIndex: Int? = null,
        accountingTraceId: String? = null,
        /** 30.2: what this submission is about to send, so the recheck is computed from it. */
        sendPlan: SendPlan? = null,
        block: suspend () -> Result<T>
    ): Result<T> {
        try {
            return runWithSubmissionGuardCore(key, decisionId, settings, scalingMode, needs, groupKey, partIndex, sendPlan, accountingTraceId, block)
        } finally {
            if (!accountingTraceId.isNullOrBlank()) jobAccountingStore.clear(accountingTraceId)
        }
    }

    private suspend fun <T> runWithSubmissionGuardCore(
        key: String,
        /**
         * 30.10: the decision the user approved, when the caller knows which one. Null for the
         * paths that never showed a decision (a text job, a reprint), and a decision that was
         * not recorded in this process simply has nothing to compare against.
         */
        decisionId: String? = null,
        /**
         * Spec 7.1/7.2: the job settings this submission is about to use. Null for a caller that
         * has none to check; every print path passes the payload's copies.
         */
        settings: JobSettingsRequest? = null,
        /**
         * 32.3: the scaling choice the user made (the payload's own text). Checked below against the
         * scaling modes this printer reported, because JobNeeds.scaling is not built on the send path.
         */
        scalingMode: String? = null,
        /** Spec 32/34: stored on the journal checkpoint between begin and markSending. Null records nothing. */
        needs: RecordedJobNeeds? = null,
        /** 36.4: the group and position of a recovery part, forwarded to the journal. Null for an ordinary job. */
        groupKey: String? = null,
        partIndex: Int? = null,
        /** 30.2: the payload this submission is about to send. Null only for a caller with no payload. */
        sendPlan: SendPlan? = null,
        /** 37.5: the flow's own id, so a refusal can be recorded in the journey. Null records nothing. */
        accountingTraceId: String? = null,
        block: suspend () -> Result<T>
    ): Result<T> {
        // Delegates to the shared, unit-tested guard: concurrent duplicate rejected,
        // recent-success window rejected, failures never recorded as recent success.
        val printerId = key.split("|").getOrNull(1).orEmpty()
        // Refused here, before the guard, the queue and the lane, so a job with no printer never
        // exists in any of them. The lane's own fallback files a blank id under one literal "unknown"
        // lane, where every unidentified printer would share one lock and one count - a per-printer
        // number that is really a sum - and PrintJobQueue rejects a blank printerId anyway, so the
        // lane and the queue of record would disagree about whether the job exists at all.
        if (printerId.isBlank()) {
            logRefusal(key, accountingTraceId, "send refused: the submission key names no printer")
            return Result.failure<T>(UnidentifiedPrinterRefused(key))
        }
        // Spec 7.1/7.2: the job's own settings are checked against what this printer reported
        // before the guard, the lane and the journal, so an impossible job never exists anywhere.
        // A printer that reported nothing yields no limits, and no limits refuse nothing.
        if (settings != null) {
            val limits = printerDao.getAllOnce().firstOrNull { it.id == printerId }?.let {
                JobSettingLimits.fromPrinterReport(
                    capabilitiesJson = it.capabilitiesJson,
                    paperSizes = it.supportedPaperSizes,
                    paperSources = it.supportedPaperSources,
                    colorModes = it.supportedColorModes,
                    duplexModes = it.supportedDuplexModes,
                    qualities = it.supportedQualities,
                    mediaTypes = it.supportedMediaTypes
                )
            } ?: JobSettingLimits(
                copiesMin = null,
                copiesMax = null,
                pagesPerSheetSupported = null,
                collationSupported = null
            )
            val violations = JobSettingsValidator.validate(settings, limits)
            if (violations.isNotEmpty()) {
                val first = violations.first()
                logRefusal(key, accountingTraceId, "send refused: job settings not supported field=${first.field}")
                return Result.failure<T>(settingsRefused(first))
            }
        }
        // 32.3: a scaling mode the printer did not report is refused here, not shipped blind. The same rule
        // as PrintDecisionEngine's SCALING_UNSUPPORTED (refuse only when the printer listed its modes and
        // the wanted one is not among them), applied to the mode the user actually chose. A printer that
        // reported no modes, and a mode with no name in the engine's vocabulary, refuse nothing.
        // Only for a job requested over IPP: on RAW and LPD the bytes ship unchanged, print-scaling is never sent,
        // and the payload is normalised to "Fit" there, so refusing it would be refusing a setting that is not used.
        // An AUTO request is not checked (its protocol is only chosen later); that is a known gap.
        val requestedProtocolName = key.split("|").getOrNull(2).orEmpty()
        val wantedScaling = if (requestedProtocolName.equals("IPP", ignoreCase = true)) scalingNeedFor(scalingMode) else null
        if (wantedScaling != null) {
            val reportedScalings = printerDao.getAllOnce().firstOrNull { it.id == printerId }
                ?.let { IppLayoutCapabilities.storedScalings(it.capabilitiesJson) }
            if (reportedScalings != null && reportedScalings.none { it.equals(wantedScaling, ignoreCase = true) }) {
                logRefusal(key, accountingTraceId, "send refused: scaling not supported wanted=$wantedScaling")
                return Result.failure<T>(scalingUnsupportedRefusal(wantedScaling))
            }
        }
        // 34.13: a stopped printer's queue refuses new sends HERE, before the guard, the queue and the lane. A job
        // enqueued behind a frozen printer is skipped by takeNext and never drains, so the user would wait on a
        // job that cannot start. Either registry counts: the queue's freeze (probe and journal paths) and the
        // send-freeze list the freeze action writes. A resend the user confirmed after being told the first job may
        // have printed is his own decision and passes, as it does at the wire (see the same rule in the IPP send).
        // The job's own hold, asked of the same queue ArrivalHoldRegistry pauses. Deferred, not refused: nothing is
        // attempted, nothing fails, and the entry stays PAUSED in line at the position it already had. A failed
        // Result here would reach the screen as a refused claim, and a refused claim is what deletes a hold.
        if (!hasConfirmedResend(key) && printJobQueue.isJobHeld(key)) {
            logRefusal(key, accountingTraceId, "send deferred: job is held")
            throw com.mtolba.printerhubpro.printing.SendDeferredWhileHeld(key)
        }
        if (!hasConfirmedResend(key)) {
            val frozenWhy = printJobQueue.freezeReason(printerId)
                ?: com.mtolba.printerhubpro.network.PrinterSendFreeze.active(printerId)?.reason
            com.mtolba.printerhubpro.printing.QueueRuntime.scheduler.admitSend(printerId, frozenWhy)?.let { refusal ->
                logRefusal(key, accountingTraceId, "send refused: printer frozen printerId=$printerId reason=$frozenWhy")
                return Result.failure<T>(com.mtolba.printerhubpro.printing.PrinterSendsFrozenRefused(printerId, refusal))
            }
        }
        // Guard (duplicates) -> lane (one job per printer at a time) -> journal (durable state).
        // The journal sits inside the lane so waiting in line never counts as SENDING.
        return submissionGuard.run(key) {
            // 30.2: the last chance to notice that what is about to be sent is not what was approved.
            // The previous side is the payload itself (SendPlan), not the needs recorded when the card
            // was shown, so this runs after a restart, on a retry from the queue, and on a submission that
            // never showed a card at all. ShownDecisionRegistry is no longer a safety input: it is read
            // only for the warnings the user actually saw, and a send with no registry entry is checked,
            // not skipped.
            if (sendPlan != null) {
                // Restricted to the printer the plan names: this asks whether the plan still holds for THAT
                // printer, not whether a better one exists now.
                val fresh = runCatching { decidePrintTarget(sendPlan.needs, listOf(sendPlan.printerId)) }.getOrNull()
                if (fresh == null) {
                    // The settings cannot be compared without a decision, but the confirmation question does
                    // not need one: a plan that needed the user's confirmation and carries no answer is
                    // refused here rather than sent on a decision nobody could recompute.
                    PrintDecisionRevalidation.confirmationRefusal(sendPlan, null)?.let { refusal ->
                        logRefusal(key, accountingTraceId, "send stopped: the plan needs confirmation and carries none code=${refusal.code}")
                        return@run Result.failure<T>(
                            PrintDecisionChangedException(
                                com.mtolba.printerhubpro.printing.Revalidation(
                                    valid = false,
                                    mustReaskUser = true,
                                    changes = listOf(refusal)
                                )
                            )
                        )
                    }
                    logPipeline(key, "decision recheck unavailable: decidePrintTarget failed; sending on the plan")
                } else {
                    // A material warning the previous side cannot name reads as new, which re-asks. After a
                    // restart nobody can say the user saw it, so re-asking is the honest answer, and the
                    // refusal names the warning.
                    val shownWarnings = shownDecisions.get(decisionId)?.second?.warnings
                        ?.map { PrintDecisionRevalidation.ShownWarning(sendPlan.printerId, it.code) }
                        .orEmpty()
                    // The printer's own reported sources, in PaperSource names (that is how the row stores
                    // them). Null when it reports none: the tray is then not claimed as changed.
                    val reportedSources = printerDao.getAllOnce().firstOrNull { it.id == sendPlan.printerId }
                        ?.supportedPaperSources
                        ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
                        ?.takeIf { it.isNotEmpty() }
                    val revalidation = PrintDecisionRevalidation.compareSend(sendPlan, fresh, reportedSources, shownWarnings)
                    if (revalidation.mustReaskUser) {
                        logRefusal(
                            key,
                            accountingTraceId,
                            "send stopped: the plan being sent no longer holds codes=${
                                revalidation.changes.joinToString(",") { it.code }
                            }"
                        )
                        return@run Result.failure<T>(PrintDecisionChangedException(revalidation))
                    }
                    logPipeline(key, "decision recheck passed: the plan being sent still holds")
                }
            }
            // Spec 29/33: the queue entry is created at the waiting point, before the lane, so a job
            // waiting its printer's turn reads as QUEUED - accepted, nothing started it - instead of
            // not existing until it is already being sent. The duplicate guard has already admitted
            // this submission, so a refused job still never enters the queue. The id is the
            // submission key, the same identifier the journal uses, so a queue row and a checkpoint
            // row name the same job and a health report is about ids the rest of the app knows.
            printJobQueue.enqueue(key, printerId)
            try {
                printScheduler.run(
                    printerId,
                    info = WaitingJobInfo(key, printerId, key.substringBefore('|'))
                ) {
                    val outcome = try {
                        jobJournal.runJournaled(
                            key = key,
                            printerId = printerId,
                            secondPressConfirms = !interruptedSendDialogAvailable,
                            needs = needs,
                            groupKey = groupKey,
                            partIndex = partIndex,
                            // 34.4: the printer's own handle for this job, from the tracking record the
                            // transport wrote under this same key. The journal records it, and the poll
                            // that follows asks the device about exactly that id.
                            acceptedJobId = { peekIppJobTracking(key)?.jobId?.toString().orEmpty() },
                            onProceed = {
                                // RUNNING on evidence, not on intent: this runs after markSending, so the
                                // job really is on its way out. takeNext starts the printer's next queued
                                // job and the lane holds one at a time, so it is this one; if it is not,
                                // the queue started something else and this entry stays QUEUED rather than
                                // being marked running behind another job's back.
                                val started = printJobQueue.takeNext(printerId)
                                if (started != null && started.id != key) {
                                    logPipeline(
                                        key,
                                        "queue started job ${started.id} while submitting $key; $key stays queued"
                                    )
                                }
                            },
                            block = block
                        )
                    } catch (t: Throwable) {
                        // The journal rethrows a failed or cancelled send. The queue has to hear about it
                        // here, or a job that threw stays in the queue as if it were still moving.
                        // close(), not fail(): a throw that lands before onProceed has run leaves the
                        // entry QUEUED, and fail() moves a RUNNING entry only - it would return false
                        // and leave the entry waiting for ever.
                        printJobQueue.close(key, QueuedJobState.FAILED)
                        throw t
                    }
                    // The submission is over either way: accepted by the transport, refused, or failed.
                    // DONE here means "left the queue", not "printed" - whether paper came out is the
                    // journal's question, and it answers it only from printer evidence.
                    // close(), not complete()/fail(), for the same reason: onProceed's takeNext can
                    // find another entry RUNNING and leave this one QUEUED, and then neither
                    // complete() nor fail() would move it.
                    // 33.2: how long this send held the printer, read before the entry closes. Only a send the queue saw
                    // start (RUNNING, so startedAtMs is set) and that succeeded is a sample; see QueueRuntime.
                    val sendStartedAtMs = printJobQueue.get(key)?.startedAtMs
                    // 50.89: a submit refused before the transport never became a job, and the queue has no
                    // word for that. cancel() moves QUEUED or PAUSED only, and by this point the entry is
                    // RUNNING whenever the lane took it, so cancel() would leave it exactly where it is;
                    // close() takes DONE or FAILED, and FAILED is a claim about a print nobody asked for.
                    // The entry is closed and purged in the same breath instead, so it never reaches the
                    // queue screen. The alternative was a new queue state for one case.
                    //
                    // The purge has a side effect beyond this refusal, and it is not small: purgeFinished()
                    // drops every finished entry, DONE and FAILED included, not only the one closed above.
                    // It is safe here only because PrintTurnScheduler.release already calls it in the finally
                    // of every lane turn (PrintTurnScheduler.kt:127), so a finished entry is dropped at the
                    // next turn's end whether or not this line exists. This line makes this one vanish now
                    // instead of then; it takes no row away that the scheduler would have kept.
                    printJobQueue.close(
                        key,
                        if (outcome.isSuccess) QueuedJobState.DONE else QueuedJobState.FAILED
                    )
                    // 11.9: an unreadable document leaves the queue the same way a refusal does. The entry
                    // was closed FAILED above, and FAILED is a claim that a printer failed a job - one this
                    // app never sent, because it could not read the document. purgeFinished() drops it, the
                    // same as for a refusal, and for the same reason: it is safe here only because
                    // PrintTurnScheduler.release purges every finished entry at the end of the lane turn.
                    if (outcome.exceptionOrNull().isAppRefusal()) printJobQueue.purgeFinished()
                    if (outcome.isSuccess && sendStartedAtMs != null) {
                        com.mtolba.printerhubpro.printing.QueueRuntime.recordSendFinished(
                            printerId, System.currentTimeMillis() - sendStartedAtMs
                        )
                    }
                    // 35.1/35.2: this job is a sample, and the weights the next decision scores with are
                    // learned from it. Recorded here because this is the only place the app's own queue
                    // entry closes with a transport answer, so a job that never reached the wire is never
                    // counted either way. The override flag comes from the wire too: the job went to a
                    // printer other than the one the decision the user saw recommended. A failure code is
                    // the exception's own class name, never an invented one. Nothing here can fail a
                    // print: a sample that cannot be written costs a sample, not a job.
                    runCatching {
                        // 50.89: a refusal produced no outcome to learn from, so it produces no sample.
                        // Recording it as succeeded=false under the refusal's own type name taught the decision
                        // weights that a printer failed a job it was never asked to do - the history row's
                        // false claim, one surface over and worse, because this one changes what the app
                        // believes about the printer.
                        // 11.9: a document the app could not read is the same claim about the same printer -
                        // nothing was sent, so the printer answered nothing - and it was getting past a
                        // PrintRefused-only test and into the weights. isAppRefusal() is the pair of types
                        // that mean "the app stopped this job itself", and it is the condition this line
                        // always meant.
                        if (outcome.exceptionOrNull().isAppRefusal()) return@runCatching
                        val atMs = System.currentTimeMillis()
                        printUsageStore.record(
                            com.mtolba.printerhubpro.printing.PrintUsageLearning.Outcome(
                                jobId = key,
                                printerId = printerId,
                                chosenByUser = com.mtolba.printerhubpro.printing.PrintUsageLearning
                                    // The learning signal still asks what was shown, when this process showed
                                    // it; the recheck above no longer does. Absent, wasOverride sees null and
                                    // records the job as auto-chosen, which is what it already did for a send
                                    // this process never showed a card for.
                                    .wasOverride(shownDecisions.get(decisionId)?.second?.chosenPrinterId, printerId),
                                succeeded = outcome.isSuccess,
                                durationMs = sendStartedAtMs?.let { atMs - it },
                                failureCode = outcome.exceptionOrNull()?.let { it::class.simpleName },
                                atMs = atMs
                            )
                        )
                        printDecisionPolicy = printDecisionPolicy.copy(weights = printUsageStore.weights())
                    }
                    outcome
                }
            } catch (t: Throwable) {
                // Anything that escapes the lane leaves the entry behind. A job that is not being sent
                // must not sit in the queue as if it were, so the entry is closed here as well as
                // inside the lane - and by state, not by transition: a cancellation while the job is
                // still waiting leaves it QUEUED, which fail() cannot move.
                printJobQueue.close(key, QueuedJobState.FAILED)
                throw t
            }
        }
    }

    private fun trimRecentSubmissions(now: Long) {
        val expiredKeys = recentSuccessfulSubmissionAt
            .filterValues { now - it >= duplicateGuardWindowMs }
            .keys
            .toList()
        expiredKeys.forEach { recentSuccessfulSubmissionAt.remove(it) }
    }

    private fun trimRecentNativeIppSubmissions(now: Long) {
        val expiredKeys = recentNativeIppSuccessAt
            .filterValues { now - it >= nativeIppDuplicateWindowMs }
            .keys
            .toList()
        expiredKeys.forEach { recentNativeIppSuccessAt.remove(it) }
    }

    private fun nextSubmissionId(prefix: String): String {
        return "${prefix.take(24)}-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}"
    }

    /**
     * 37.5: one line per transition. [step] names the journey transition this message is; the same text is
     * written as a structured journey line under the submission id, which is the journey's correlation id.
     * A null step means the message is not a journey transition and nothing extra is written, so a caller
     * that does not know which step it is cannot invent one.
     */
    private fun logPipeline(
        submissionId: String,
        message: String,
        step: com.mtolba.printerhubpro.printing.JourneyLog.Step? = null
    ) {
        android.util.Log.i(pipelineLogTag, "[$submissionId] $message")
        DiagnosticsEngine.log(submissionId, "pipeline", message)
        if (step != null) {
            com.mtolba.printerhubpro.printing.PrintJourney.record(submissionId, step, message)
        }
    }

    /**
     * 37.5: a refusal, in both places it has to appear.
     *
     * The submission key carries pipes by construction (PREPARED_FILES|printerId|RAW|...), and
     * TraceIdRules refuses a pipe, so PrintJourney dropped every line logged under it - which meant a
     * refused job vanished from the journey entirely, and the journey could never say where a job
     * stopped for the one case where stopping is the whole story. The caller already knows the flow's
     * own id, the same id the screen started with, so the refusal is recorded under that with its own
     * step. The decision is unchanged: this only makes it visible.
     */
    private fun logRefusal(key: String, journeyId: String?, message: String) {
        logPipeline(key, message)
        if (!journeyId.isNullOrBlank()) {
            logPipeline(journeyId, message, step = com.mtolba.printerhubpro.printing.JourneyLog.Step.REFUSAL)
        }
    }

    private fun shouldAttemptProtocolFallback(
        error: Throwable,
        printer: PrinterDevice,
        failed: PrinterProtocol,
        protocols: List<PrinterProtocol>
    ): Boolean {
        // Reliability policy: only PROVABLY pre-send failures justify resending the
        // document through another transport (see TransportFallbackPolicy). On top of that,
        // a failure on an encrypted transport never falls to a plaintext one. When the IPP
        // endpoint cannot be resolved its encryption is unknown, which is treated as encrypted.
        val next = protocols.getOrNull(protocols.indexOf(failed) + 1)
        val failedWasEncrypted = failed == PrinterProtocol.IPP &&
            (runCatching { resolveIppEndpointConfig(printer) }.getOrNull()?.let { ippEndpointIsEncrypted(it) } ?: true)
        // 10.3: the class gates the resend. It can only narrow what the policy allows, never widen it,
        // because the flag it reads is derived from the policy's own pre-send rule (see failureClass).
        return TransportFallbackPolicy.mayFallback(failedWasEncrypted, next, error) &&
            failureClass(error).autoRetrySafe
    }

    /**
     * 10.3 Error Classification, wired at the retry decision. The class of a send failure, with the
     * "may anything have reached the printer" fact taken from the rule the fallback policy already
     * uses: only a provably pre-connect failure counts as nothing sent. Anything else is treated as
     * possibly sent, so a timeout or a reset classifies as UNCERTAIN_OUTCOME instead of as a safe retry.
     */
    private fun failureClass(error: Throwable): com.mtolba.printerhubpro.printing.PrintErrorClass =
        com.mtolba.printerhubpro.printing.PrintErrorClassifier.classify(
            error,
            error.message,
            dataMayHaveBeenSent = !TransportFallbackPolicy.mayFallbackAfter(rootCause(error))
        )

    private fun rootCause(error: Throwable): Throwable {
        var current = error
        while (current.cause != null && current.cause !== current) {
            current = current.cause!!
        }
        return current
    }

    private fun sha1Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-1")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }

    private fun updateServiceProgress(text: String, current: Int, total: Int) {
        val intent = Intent(context, PrintTaskService::class.java).apply {
            putExtra(PrintTaskService.EXTRA_TEXT, text)
            putExtra(PrintTaskService.EXTRA_PROGRESS, current)
            putExtra(PrintTaskService.EXTRA_TOTAL, total)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    private fun stopServiceProgress() {
        context.stopService(Intent(context, PrintTaskService::class.java))
    }

    private fun sendTextByProtocol(
        printer: PrinterDevice,
        protocol: PrinterProtocol,
        text: String,
        payload: PrintPayload,
        submissionId: String,
        submissionKey: String = "",
        /**
         * 34.2: true only when this document is the whole submission. A submission that sends several
         * files sends each one separately and in an order the plan's units do not follow, so its units
         * are left unrecorded rather than named wrongly. Required, not defaulted: a caller that forgets
         * it fails to compile instead of silently recording nothing.
         */
        unitsAreWholeSubmission: Boolean
    ) {
        android.util.Log.d("PrinterRepository", "Sending text via $protocol to ${printer.ip}")
        JobTrackingEngine.markPreparing(submissionId, 10, message = "جارٍ تجهيز حمولة النص لمسار ${protocol.name}.")
        val copies = sanitizeCopies(payload.copies)
        val docName = "Text Document"
        val pageCount = 1
        val transportCopies = copies
        val totalSteps = transportCopies * pageCount
        var currentStep = 0

        val progressCallback: ((Long, Long) -> Unit) = { _, _ ->
            // In a single page text doc, each copy is a step
        }

        val stepInc: () -> Unit = {
            currentStep++
            updateServiceProgress("$docName (copy $currentStep of $copies)", currentStep, totalSteps)
        }

        // Payload hygiene (spec E): refuse empty/oversized payloads before opening any
        // connection. Framing transports repeat the bytes per copy, so the limit check
        // accounts for the total after repetition.
        val textBytesForValidation = text.toByteArray(Charsets.UTF_8)

        // 50.91: the limits check runs once here, for the transport this printer actually is, before the send stage
        // is written. Each branch below still validates with its own parameters - that stays, because those are the
        // ones its write uses - but a refusal now happens before any claim that bytes are on their way.
        val textTransport = printer.jobTransport()
        TransportPayloadLimits.validateOutgoingPayload(
            bytes = textBytesForValidation,
            isBluetooth = textTransport == JobTransport.BLUETOOTH,
            isUsb = textTransport == JobTransport.USB,
            framingRepetitions = copies
        )
        JobTrackingEngine.markSubmitted(submissionId, "جارٍ إرسال النص عبر ${printer.customName.ifBlank { printer.name }}.")

        // CANCEL CHECKPOINT: a cancel accepted locally must stop any data push.
        JobTrackingEngine.throwIfCancelRequested(
            submissionId,
            "تم قبول الإلغاء محليًا قبل إرسال أي بيانات لهذه المهمة."
        )

        // 34.1: one classifier for the dispatch and for the job write. USB wins over Bluetooth wins over the
        // network, exactly the order these branches run in, so the transport recorded on the job is the branch
        // that carried the bytes.
        val transport = printer.jobTransport()
        if (transport == JobTransport.USB) {
            android.util.Log.d("PrinterRepository", "USB printer detected")
            val target = extractUsbTarget(printer)
                ?: throw IllegalStateException("USB printer identity is missing. Re-discover the printer from the USB scan tab.")
            if (!hasUsbPermission(printer)) {
                throw IllegalStateException("USB permission not granted. Reconnect the USB printer and allow TolbaPrint to access it.")
            }
            // Copies single owner: the repo loop repeats per copy with @PJL SET COPIES=1
            // inside each frame; the transport layer never applies copies a second time.
            TransportPayloadLimits.validateOutgoingPayload(
                bytes = textBytesForValidation,
                isBluetooth = false,
                isUsb = true,
                framingRepetitions = copies
            )
            repeat(copies) { i ->
                JobTrackingEngine.throwIfCancelRequested(
                    submissionId,
                    "تم قبول الإلغاء محليًا — توقف الإرسال قبل دفع نسخة إضافية (${i + 1}/$copies)."
                )
                updateServiceProgress("$docName (copy ${i + 1} of $copies)", i + 1, totalSteps)
                JobTrackingEngine.copyPush(submissionId, i + 1, copies) {
                    PrinterNetworkTools.sendUsbBytes(
                        context,
                        target.vendorId,
                        target.productId,
                        target.deviceId,
                        textBytesForValidation,
                        payload.copy(copies = 1)
                    )
                }
                journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, i + 1)
            }
            JobTrackingEngine.markTransportAccepted(submissionId, 70, message = "قبل مسار USB مهمة النص.")
            stopServiceProgress()
            return
        }
        if (transport == JobTransport.BLUETOOTH) {
            android.util.Log.d("PrinterRepository", "Bluetooth printer detected")
            if (!hasBluetoothPermissions()) {
                throw IllegalStateException("Bluetooth permissions not granted. Required: BLUETOOTH_CONNECT${if (Build.VERSION.SDK_INT >= 31) " and BLUETOOTH_SCAN" else ""}")
            }
            val address = extractBluetoothAddress(printer)
            // Copies single owner: repo loop per copy, transport frames carry COPIES=1.
            TransportPayloadLimits.validateOutgoingPayload(
                bytes = textBytesForValidation,
                isBluetooth = true,
                isUsb = false,
                framingRepetitions = copies
            )
            repeat(copies) { i ->
                JobTrackingEngine.throwIfCancelRequested(
                    submissionId,
                    "تم قبول الإلغاء محليًا — توقف الإرسال قبل دفع نسخة إضافية (${i + 1}/$copies)."
                )
                updateServiceProgress("$docName (copy ${i + 1} of $copies)", i + 1, totalSteps)
                JobTrackingEngine.copyPush(submissionId, i + 1, copies) {
                    PrinterNetworkTools.sendBluetoothBytes(address, textBytesForValidation, payload.copy(copies = 1))
                }
                journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, i + 1)
            }
            JobTrackingEngine.markTransportAccepted(submissionId, 70, message = "قبل مسار Bluetooth مهمة النص.")
            stopServiceProgress()
            return
        }
        when (protocol) {
            PrinterProtocol.RAW, PrinterProtocol.AUTO -> {
                android.util.Log.d("PrinterRepository", "Using RAW protocol on port ${printer.rawPort}")
                // Copies single owner: the RAW framing repeats the payload exactly
                // `copies` times, each frame with @PJL SET COPIES=1 (no compounding).
                TransportPayloadLimits.validateOutgoingPayload(
                    bytes = textBytesForValidation,
                    isBluetooth = false,
                    isUsb = false,
                    framingRepetitions = copies
                )
                JobTrackingEngine.throwIfCancelRequested(
                    submissionId,
                    "تم قبول الإلغاء محليًا — توقف الإرسال قبل دفع أي بيانات عبر RAW."
                )
                PrinterNetworkTools.sendRawText(printer.ip, printer.rawPort, text, payload)
                // 34.2: the RAW framing repeated this document copies times, so every copy went out.
                journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, 1, copies)
                JobTrackingEngine.markTransportAccepted(submissionId, 80, message = "سلَّم مسار RAW مهمة النص.")
            }
            PrinterProtocol.LPD -> {
                android.util.Log.d("PrinterRepository", "Using LPD protocol")
                val bytes = (text + "\n\u000c").toByteArray(Charsets.UTF_8)
                TransportPayloadLimits.validateOutgoingPayload(bytes = bytes, isBluetooth = false, isUsb = false)
                repeat(copies) { i ->
                    JobTrackingEngine.throwIfCancelRequested(
                        submissionId,
                        "تم قبول الإلغاء محليًا — توقف الإرسال قبل إرسال مهمة LPD إضافية (${i + 1}/$copies)."
                    )
                    updateServiceProgress("$docName (copy ${i + 1} of $copies)", i + 1, copies)
                    // sendLpdBytes throws PrintOutcomeUncertainException itself when the body reached the
                    // printer and the final ack was lost: never retried, never auto-resubmitted.
                    JobTrackingEngine.copyPush(submissionId, i + 1, copies, { it is PrintOutcomeUncertainException }) {
                        PrinterNetworkTools.sendLpdBytes(printer.ip, bytes, "TolbaPrint-Text")
                    }
                    journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, i + 1)
                }
                JobTrackingEngine.markTransportAccepted(submissionId, 80, message = "سلَّم مسار LPD مهمة النص.")
            }
            PrinterProtocol.IPP -> {
                val endpoint = resolveIppEndpointConfig(printer)
                    ?: throw IllegalStateException("IPP endpoint is missing for ${printer.customName.ifBlank { printer.name }}")
                android.util.Log.i(
                    "PrinterRepository",
                    "Using Rust IPP protocol with discoveredHost=${endpoint.host}, discoveredResolvedIp=${endpoint.resolvedIp.ifBlank { "-" }}, port=${endpoint.port}, path=${endpoint.path}"
                )
                val bytes = (text + "\n\u000c").toByteArray(Charsets.UTF_8)
                TransportPayloadLimits.validateOutgoingPayload(bytes = bytes, isBluetooth = false, isUsb = false)
                updateServiceProgress("$docName copy 1/1", 1, totalSteps.coerceAtLeast(1))
                val result = sendIppPrintJob(
                    printer = printer,
                    endpoint = endpoint,
                    documentName = "TolbaPrint-Text",
                    mimeType = "text/plain",
                    bytes = bytes,
                    timeoutMs = 5000,
                    copies = copies,
                    payloadOptions = payload,
                    submissionId = submissionId,
                    idempotencyKey = submissionKey
                )
                if (!result.ok) {
                    if (result.outcome == "uncertain") {
                        // The body reached the printer but the response was lost — the job
                        // may have printed. Never auto-retry (duplicate risk): record an
                        // honest Unknown/StatusUnavailable state and abort without
                        // protocol fallback (PrintOutcomeUncertainException never
                        // triggers fallback and never auto-resubmits).
                        throw PrintOutcomeUncertainException(
                            "نتيجة إرسال المهمة غير مؤكدة — وصلت البيانات للطابعة وانقطعت الاستجابة؛ تحقق من الطابعة قبل إعادة المحاولة. " +
                                com.mtolba.printerhubpro.printing.IppFailureText.printJobFailed(result)
                        )
                    }
                    val failure =
                        com.mtolba.printerhubpro.printing.IppFailureText.printJobFailed(result)
                    // A refusal the printer named keeps its keyword. Without this the bridge had no
                    // branch for it, and the screen said the outcome was unconfirmed about a job the
                    // printer had answered.
                    throw (com.mtolba.printerhubpro.printing.PrinterRejectedJob.of(result, failure)
                        ?: IllegalStateException(failure))
                }
                val submittedCopies = result.requestedCopies.coerceAtLeast(1).coerceAtMost(copies)
                // 34.2: one document with a copies count is a job the printer holds all those copies of,
                // so their pages may be on paper even though only one copy's bytes were written here.
                journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, 1, submittedCopies)
                if (submittedCopies < copies) {
                    JobTrackingEngine.markPrinting(
                        submissionId,
                        86,
                        truthfulEstimate = true,
                        message = "قبل IPP $submittedCopies/$copies من النسخ؛ وجارٍ إرسال النسخ المتبقية."
                    )
                    for (copyIndex in (submittedCopies + 1)..copies) {
                        JobTrackingEngine.throwIfCancelRequested(
                            submissionId,
                            "تم قبول الإلغاء محليًا — توقف قبل إرسال نسخة IPP إضافية ($copyIndex/$copies)."
                        )
                        updateServiceProgress("$docName copy $copyIndex/$copies", copyIndex, copies)
                        val fallbackResult = sendIppPrintJob(
                            printer = printer,
                            endpoint = endpoint,
                            documentName = "TolbaPrint-Text-copy-$copyIndex",
                            mimeType = "text/plain",
                            bytes = bytes,
                            timeoutMs = 5000,
                            copies = 1,
                            payloadOptions = payload.copy(copies = 1),
                            submissionId = "$submissionId-C$copyIndex",
                            accountingKey = submissionId,
                            idempotencyKey = submissionKey
                        )
                        if (!fallbackResult.ok) {
                            val failure = com.mtolba.printerhubpro.printing.IppFailureText
                                .fallbackCopyFailed(copyIndex, fallbackResult)
                            throw (com.mtolba.printerhubpro.printing.PrinterRejectedJob
                                .of(fallbackResult, failure) ?: IllegalStateException(failure))
                        }
                        journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, copyIndex)
                    }
                    JobTrackingEngine.markPrinting(
                        submissionId,
                        92,
                        truthfulEstimate = true,
                        message = "أُكمل إرسال $copies نسخة عبر مسار IPP الاحتياطي."
                    )
                } else {
                    JobTrackingEngine.markPrinting(submissionId, 90, truthfulEstimate = false, message = "قبلت الطابعة أمر الطباعة عبر IPP.")
                }
            }
        }
        stopServiceProgress()
    }

    /**
     * 8.30-8.32: the route a job actually ran, per printer and file name. Written by the send loop when
     * a fallback changed the route, and read back by [officeRouteNote] so the note answers with what
     * happened instead of what was predicted. Empty until a job falls back.
     */
    private val officeRouteOutcomes = com.mtolba.printerhubpro.printing.OfficeOutcomeLedger()

    /**
     * 8.25: the device-side converter, installed once at startup. Null means this build has none, and then
     * a PDF-only printer is answered exactly as it was before this patch: extracted text, or a refusal that
     * says what to save as. A missing converter never becomes a silent conversion.
     */
    var officePdfConversion: com.mtolba.printerhubpro.printing.OfficePdfConversion? =
        com.mtolba.printerhubpro.office.AndroidOfficePdfConversion()

    private fun recordOfficeRouteOutcome(
        printerId: String,
        fileName: String,
        outcome: com.mtolba.printerhubpro.printing.OfficeRouteAttempts.Outcome
    ) {
        // 50.85: the recorded answer is built by the outcome itself, so the key and its values are stored
        // with the sentence and a replay is worded by the app like a live answer.
        officeRouteOutcomes.record(printerId, fileName, outcome)
    }

    /**
     * Spec 8.30-8.32: the Office route note the screen prints before sending.
     *
     * It is the decision the send itself makes, not a second opinion: the same protocol resolution
     * (the settings' last protocol through the same fallback sequence the submit uses, first candidate)
     * and the same OfficePrintPlan.route. The screen prints [note] verbatim and derives nothing from
     * extension lists of its own, so what it promises and what the job does cannot drift apart.
     * An empty printer id is answered, never guessed: no printer means no promise.
     */
    suspend fun officeRouteNote(fileName: String, printerId: String?): Map<String, Any?> {
        val printer = printerId?.trim().orEmpty().takeIf { it.isNotEmpty() }
            ?.let { id -> printers.first().firstOrNull { it.id == id } }
            ?: return mapOf(
                "ok" to false,
                "code" to "PRINTER_NOT_SELECTED",
                "route" to "NOT_OFFICE",
                "note" to ""
            )
        // 8.30-8.32: once a job for this printer and file has run by a different route than the promise
        // named, the answer is what happened, not a second prediction.
        officeRouteOutcomes.read(printer.id, fileName)?.let { return it }
        val currentSettings = settings.first()
        val selected = PrinterProtocol.entries.firstOrNull {
            it.name.equals(currentSettings.lastJobProtocol.orEmpty().trim(), ignoreCase = true)
        } ?: PrinterProtocol.AUTO
        val first = fallbackSequence(printer, selected, currentSettings.vendorFallbackEnabled)
            .firstOrNull() ?: selected
        val decided = com.mtolba.printerhubpro.printing.OfficePrintPlan.route(
            name = fileName,
            protocol = first,
            isNetwork = printer.jobTransport() == JobTransport.NETWORK,
            advertised = com.mtolba.printerhubpro.printing.OfficePrintPlan.advertisedFormats(printer.capabilitiesJson)
        )
        // 38.21: whether the policy still wants the user's answer before the file is replaced by its text.
        // Sent beside the route and the note so the screen asks the question the same decision produced.
        val needsAnswer = decided is com.mtolba.printerhubpro.printing.OfficePrintPlan.Route.Text &&
            decided.needsUserApproval
        // 50.85: the key of that same sentence and the values it speaks, from the same decision. Empty when
        // there is no key - the screen then shows [note] verbatim, because a missing key is not a licence to
        // invent one. The names match the app's table and the replay map above, field for field.
        val noteKey = com.mtolba.printerhubpro.printing.OfficePrintPlan.noteKeyFor(decided)
        return mapOf(
            "ok" to true,
            "route" to com.mtolba.printerhubpro.printing.OfficePrintPlan.routeName(decided),
            "note" to com.mtolba.printerhubpro.printing.OfficePrintPlan.noteFor(decided),
            "noteKey" to (noteKey?.key ?: ""),
            "noteParams" to (noteKey?.params ?: emptyMap<String, String>()),
            "needsUserApproval" to needsAnswer,
            "protocol" to first.name
        )
    }

    private fun sendFileByProtocol(
        printer: PrinterDevice,
        protocol: PrinterProtocol,
        bytes: ByteArray,
        payload: PrintPayload,
        name: String,
        submissionId: String,
        submissionKey: String = "",
        /** 34.2: see [sendTextByProtocol]; true only when this document is the whole submission. */
        unitsAreWholeSubmission: Boolean,
        /** 38.21: the answer the text route needs, already combined by [OfficePrintPlan.textRouteApproved]. */
        textApproved: Boolean = false,
        /**
         * 8.55: the MIME of a document that was already turned into pages before this call - a slide deck
         * converted to one page per slide. Non-null means the bytes are that converted file and the office
         * decision below must not run again, or it would turn the PDF back into text.
         */
        wire: com.mtolba.printerhubpro.printing.WireDocument? = null
    ) {
        // Office files: one decision (printing/OfficePrintPlan), from the file and from the
        // document-format-supported list the printer itself reported. Native bytes when the printer
        // advertised the MIME, extracted text otherwise, refusal only when neither exists. The job
        // message says which route ran.
        var nativeMime: String? = wire?.mime
        if (wire != null) {
            // The bytes are already the document the printer will draw: a deck turned into pages, or an Office
            // file turned into PDF. Which one decides the sentence, because a slide's sentence over a converted
            // document is the app describing a job it is not running.
            logPipeline(
                submissionId,
                "office route=" +
                    (if (wire.origin == com.mtolba.printerhubpro.printing.WireDocument.Origin.OFFICE_CONVERTED) {
                        "converted-pdf"
                    } else {
                        "slides-pdf"
                    }) +
                    " file=$name mime=${wire.mime} pages=${wire.pages ?: "unknown"}"
            )
            JobTrackingEngine.markSpooling(
                submissionId,
                10,
                truthfulEstimate = false,
                message = when (wire.origin) {
                    com.mtolba.printerhubpro.printing.WireDocument.Origin.SLIDES_PDF ->
                        "جارٍ إرسال الشرائح كصور، كل شريحة صفحة."
                    com.mtolba.printerhubpro.printing.WireDocument.Origin.OFFICE_CONVERTED ->
                        "جارٍ إرسال الملف بعد تحويله إلى PDF."
                }
            )
        } else when (val officePlan = com.mtolba.printerhubpro.printing.OfficePrintPlan.prepare(
            name = name,
            bytes = bytes,
            protocol = protocol,
            isNetwork = printer.jobTransport() == JobTransport.NETWORK,
            advertised = com.mtolba.printerhubpro.printing.OfficePrintPlan.advertisedFormats(printer.capabilitiesJson),
            textApproved = textApproved
        )) {
            is com.mtolba.printerhubpro.printing.OfficePrintPlan.Plan.NotOffice -> Unit
            is com.mtolba.printerhubpro.printing.OfficePrintPlan.Plan.Converted -> {
                // 8.25: the conversion is built before this point (the converted WireDocument), so
                // reaching here means this build could not make it - no converter installed, or the
                // converter declined. The printer advertised PDF and not the file's own format, so
                // sending the original bytes would hand it something it never said it could read.
                logPipeline(submissionId, "office converted route has no pdf file=$name")
                throw com.mtolba.printerhubpro.printing.OfficeRefused(
                    "CONVERTED_PDF_NOT_BUILT",
                    "تعذّر تحويل هذا الملف إلى PDF في هذا البناء، والطابعة لم تعلن أنها تقبل صيغته الأصلية — أرسل الملف بصيغة PDF.",
                    noteKey = ""
                )
            }
            is com.mtolba.printerhubpro.printing.OfficePrintPlan.Plan.Native -> {
                nativeMime = officePlan.mime
                logPipeline(submissionId, "office route=native file=$name mime=${officePlan.mime} advertised=true")
                JobTrackingEngine.markSpooling(submissionId, 10, truthfulEstimate = false, message = officePlan.jobMessage)
            }
            is com.mtolba.printerhubpro.printing.OfficePrintPlan.Plan.Text -> {
                logPipeline(submissionId, "office route=text file=$name chars=${officePlan.text.length} mimeAfter=text/plain")
                JobTrackingEngine.markSpooling(submissionId, 10, truthfulEstimate = false, message = officePlan.jobMessage)
                sendTextByProtocol(
                    printer, protocol, officePlan.text, payload, submissionId, submissionKey,
                    unitsAreWholeSubmission = unitsAreWholeSubmission
                )
                return
            }
            is com.mtolba.printerhubpro.printing.OfficePrintPlan.Plan.Refused -> {
                logPipeline(submissionId, "office refused file=$name reason=${officePlan.reason}")
                // 8.53: the refusal travels with the key the screen words it from, so no sentence a person
                // reads has to be composed here. The message stays as the fallback for a refusal that names
                // no key, and as the job record's wording.
                throw com.mtolba.printerhubpro.printing.OfficeRefused(
                    officePlan.reason,
                    officePlan.message,
                    officePlan.noteKey,
                    officePlan.noteParams
                )
            }
        }
        JobTrackingEngine.markPreparing(submissionId, 12, message = "جارٍ تجهيز حمولة الملف لمسار ${protocol.name}.")
        val copies = sanitizeCopies(payload.copies)
        // This path holds the bytes and nothing that can count pages: the document was read from a
        // content Uri and is not kept. So there is no page total to report, and the progress below is
        // the copy being sent and how much of its bytes has gone out. It used to divide by a number
        // guessPageCount invented by scanning the bytes for "/Type /Page" - 1 for every PDF whose page
        // tree sits in an object stream - and print it to the user as "page 1/1".
        val transportCopies = copies
        val totalSteps = transportCopies
        var lastReportedStep = 0

        // Payload hygiene (spec E): refuse empty/oversized payloads before opening any
        // connection. Framing transports repeat the bytes per copy, so the limit check
        // accounts for the total after repetition.
        TransportPayloadLimits.validateOutgoingPayload(
            bytes = bytes,
            isBluetooth = printer.connectionType.contains("Bluetooth", true),
            isUsb = isUsbPrinter(printer),
            framingRepetitions = copies
        )

        // 50.91: the send stage is written here, after the office decision above and after the payload limits -
        // not by the caller before this function was ever entered. "Submitting <file> via <protocol>" is a claim
        // that bytes are on their way, and written earlier it stood over a document the app then refused, so the
        // journal said a send had begun that never did. Every decision that can refuse this document now happens
        // before any stage that reads as a send.
        JobTrackingEngine.markSubmitted(submissionId, "جارٍ إرسال $name عبر ${printer.customName.ifBlank { printer.name }}.")

        // CANCEL CHECKPOINT: a cancel accepted locally must stop any data push.
        JobTrackingEngine.throwIfCancelRequested(
            submissionId,
            "تم قبول الإلغاء محليًا قبل إرسال أي بيانات لهذه المهمة."
        )

        val progressCallback: (Int, Long, Long) -> Unit = { copyIdx, currentByte, totalByte ->
            val bytesProgress = if (totalByte > 0) currentByte.toDouble() / totalByte.toDouble() else 1.0
            val currentStep = (copyIdx + bytesProgress).toInt().coerceIn(1, totalSteps)
            if (currentStep != lastReportedStep) {
                lastReportedStep = currentStep
                val percent = (((copyIdx + bytesProgress) / copies.toDouble()) * 100.0).toInt().coerceIn(1, 99)
                val statusText = com.mtolba.printerhubpro.printing.SpoolingText
                    .pageCountUnknown(name, copyIdx + 1, copies)
                JobTrackingEngine.markPrinting(
                    submissionId,
                    progressPercent = percent,
                    truthfulEstimate = true,
                    // The sentence carries its own verb: it is Arabic and "Spooling" is not.
                    message = statusText
                )
                updateServiceProgress(statusText, currentStep, totalSteps)
            }
        }

        if (isUsbPrinter(printer)) {
            val target = extractUsbTarget(printer)
                ?: throw IllegalStateException("USB printer identity is missing. Re-discover the printer from the USB scan tab.")
            if (!hasUsbPermission(printer)) {
                throw IllegalStateException("USB permission not granted. Reconnect the USB printer and allow TolbaPrint to access it.")
            }
            repeat(copies) { i ->
                JobTrackingEngine.throwIfCancelRequested(
                    submissionId,
                    "تم قبول الإلغاء محليًا — توقف الإرسال قبل دفع نسخة إضافية (${i + 1}/$copies)."
                )
                JobTrackingEngine.copyPush(submissionId, i + 1, copies) {
                    // 50.13: same check on the USB bulk loop, which writes 4 KB at a time.
                    PrinterNetworkTools.sendUsbBytes(
                        context,
                        target.vendorId,
                        target.productId,
                        target.deviceId,
                        bytes,
                        payload.copy(copies = 1),
                        onProgress = { curr, total -> progressCallback(i, curr, total) },
                        writeTracker = com.mtolba.printerhubpro.printing.SendWriteTracker {
                            JobTrackingEngine.throwIfCancelRequested(
                                submissionId,
                                "تم قبول الإلغاء محليًا — توقف دفع البيانات عند حدّ القطعة."
                            )
                        }
                    )
                }
                journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, i + 1)
            }
            JobTrackingEngine.markTransportAccepted(submissionId, 90, message = "سلَّم مسار USB حمولة الملف.")
            stopServiceProgress()
            return
        }
        if (printer.connectionType.contains("Bluetooth", true)) {
            if (!hasBluetoothPermissions()) {
                throw IllegalStateException("Bluetooth permissions not granted. Required: BLUETOOTH_CONNECT${if (Build.VERSION.SDK_INT >= 31) " and BLUETOOTH_SCAN" else ""}")
            }
            val address = extractBluetoothAddress(printer)
            repeat(copies) { i ->
                JobTrackingEngine.throwIfCancelRequested(
                    submissionId,
                    "تم قبول الإلغاء محليًا — توقف الإرسال قبل دفع نسخة إضافية (${i + 1}/$copies)."
                )
                JobTrackingEngine.copyPush(submissionId, i + 1, copies) {
                    // 50.13: the chunk loop asks this before every 8 KB it writes, so a cancel accepted
                    // between two chunks stops the payload at that boundary instead of after it. The check
                    // rides on the tracker, which is the object the loop already speaks.
                    PrinterNetworkTools.sendBluetoothBytes(
                        address,
                        bytes,
                        payload.copy(copies = 1),
                        onProgress = { curr, total -> progressCallback(i, curr, total) },
                        writeTracker = com.mtolba.printerhubpro.printing.SendWriteTracker {
                            JobTrackingEngine.throwIfCancelRequested(
                                submissionId,
                                "تم قبول الإلغاء محليًا — توقف دفع البيانات عند حدّ القطعة."
                            )
                        }
                    )
                }
                journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, i + 1)
            }
            JobTrackingEngine.markTransportAccepted(submissionId, 90, message = "سلَّم مسار Bluetooth حمولة الملف.")
            stopServiceProgress()
            return
        }

        when (protocol) {
            PrinterProtocol.IPP -> {
                val endpoint = resolveIppEndpointConfig(printer)
                    ?: throw IllegalStateException("IPP endpoint is missing for ${printer.customName.ifBlank { printer.name }}")
                val mimeType = nativeMime ?: guessMimeType(name, bytes)
                val result = sendIppPrintJob(
                    printer = printer,
                    endpoint = endpoint,
                    documentName = name.ifBlank { "TolbaPrint-File" },
                    mimeType = mimeType,
                    bytes = bytes,
                    timeoutMs = 7000,
                    copies = copies,
                    payloadOptions = payload,
                    submissionId = submissionId,
                    idempotencyKey = submissionKey
                ) { curr, total ->
                    progressCallback(0, curr, total)
                }
                if (!result.ok) {
                    if (result.outcome == "uncertain") {
                        // The body reached the printer but the response was lost — the job
                        // may have printed. Never auto-retry (duplicate risk): record an
                        // honest Unknown/StatusUnavailable state and abort without
                        // protocol fallback (PrintOutcomeUncertainException never
                        // triggers fallback and never auto-resubmits).
                        throw PrintOutcomeUncertainException(
                            "نتيجة إرسال المهمة غير مؤكدة — وصلت البيانات للطابعة وانقطعت الاستجابة؛ تحقق من الطابعة قبل إعادة المحاولة. " +
                                com.mtolba.printerhubpro.printing.IppFailureText.printJobFailed(result)
                        )
                    }
                    val failure =
                        com.mtolba.printerhubpro.printing.IppFailureText.printJobFailed(result)
                    // A refusal the printer named keeps its keyword. Without this the bridge had no
                    // branch for it, and the screen said the outcome was unconfirmed about a job the
                    // printer had answered.
                    throw (com.mtolba.printerhubpro.printing.PrinterRejectedJob.of(result, failure)
                        ?: IllegalStateException(failure))
                }
                val submittedCopies = result.requestedCopies.coerceAtLeast(1).coerceAtMost(copies)
                // 34.2: one document with a copies count is a job the printer holds all those copies of,
                // so their pages may be on paper even though only one copy's bytes were written here.
                journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, 1, submittedCopies)
                if (submittedCopies < copies) {
                    JobTrackingEngine.markPrinting(
                        submissionId,
                        88,
                        truthfulEstimate = true,
                        message = "قبل IPP $submittedCopies/$copies من النسخ؛ وجارٍ إرسال النسخ المتبقية."
                    )
                    for (copyIndex in (submittedCopies + 1)..copies) {
                        JobTrackingEngine.throwIfCancelRequested(
                            submissionId,
                            "تم قبول الإلغاء محليًا — توقف قبل إرسال نسخة IPP إضافية ($copyIndex/$copies)."
                        )
                        val fallbackResult = sendIppPrintJob(
                            printer = printer,
                            endpoint = endpoint,
                            documentName = "$name-copy-$copyIndex",
                            mimeType = mimeType,
                            bytes = bytes,
                            timeoutMs = 7000,
                            copies = 1,
                            payloadOptions = payload.copy(copies = 1),
                            submissionId = "$submissionId-C$copyIndex",
                            accountingKey = submissionId,
                            idempotencyKey = submissionKey
                        ) { curr, total ->
                            progressCallback(copyIndex - 1, curr, total)
                        }
                        if (!fallbackResult.ok) {
                            val failure = com.mtolba.printerhubpro.printing.IppFailureText
                                .fallbackCopyFailed(copyIndex, fallbackResult)
                            throw (com.mtolba.printerhubpro.printing.PrinterRejectedJob
                                .of(fallbackResult, failure) ?: IllegalStateException(failure))
                        }
                        journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, copyIndex)
                    }
                    JobTrackingEngine.markPrinting(
                        submissionId,
                        95,
                        truthfulEstimate = true,
                        message = "أُكمل إرسال $copies نسخة عبر مسار IPP الاحتياطي."
                    )
                } else {
                    JobTrackingEngine.markPrinting(submissionId, 95, truthfulEstimate = false, message = "قبلت الطابعة أمر الطباعة عبر IPP.")
                }
            }
            PrinterProtocol.RAW, PrinterProtocol.AUTO -> repeat(copies) { i ->
                JobTrackingEngine.throwIfCancelRequested(
                    submissionId,
                    "تم قبول الإلغاء محليًا — توقف الإرسال قبل دفع نسخة إضافية (${i + 1}/$copies)."
                )
                JobTrackingEngine.copyPush(submissionId, i + 1, copies, { it is PrintOutcomeUncertainException }) {
                    // 50.13: the flag this send watches. Created here, registered so a cancel accepted now
                    // reaches the Rust write loop, and closed in the finally when the call returns - one owner,
                    // one lifetime, and the byte count in the result is what 50.13.a reports.
                    val cancelFlag = com.mtolba.printerhubpro.printing.SendCancelFlag.create()
                    try {
                        if (cancelFlag != null) {
                            JobTrackingEngine.attachCancelFlag(submissionId, cancelFlag)
                            if (JobTrackingEngine.isCancelRequested(submissionId)) cancelFlag.cancel()
                        }
                        PrinterNetworkTools.sendRawBytes(
                            printer.ip,
                            printer.rawPort,
                            bytes,
                            payload.copy(copies = 1),
                            onProgress = { curr, total -> progressCallback(i, curr, total) },
                            cancel = cancelFlag
                        )
                    } finally {
                        JobTrackingEngine.detachCancelFlag(submissionId)
                        cancelFlag?.close()
                    }
                }
                journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, i + 1)
            }
            PrinterProtocol.LPD -> repeat(copies) { i ->
                JobTrackingEngine.throwIfCancelRequested(
                    submissionId,
                    "تم قبول الإلغاء محليًا — توقف الإرسال قبل إرسال مهمة LPD إضافية (${i + 1}/$copies)."
                )
                // sendLpdBytes throws PrintOutcomeUncertainException itself when the body reached the
                // printer and the final ack was lost: never retried, never auto-resubmitted.
                JobTrackingEngine.copyPush(submissionId, i + 1, copies, { it is PrintOutcomeUncertainException }) {
                    PrinterNetworkTools.sendLpdBytes(printer.ip, bytes, name) { curr, total ->
                        progressCallback(i, curr, total)
                    }
                }
                journalCopiesSubmitted(unitsAreWholeSubmission, submissionKey, i + 1)
            }
        }
        if (protocol != PrinterProtocol.IPP) {
            JobTrackingEngine.markTransportAccepted(submissionId, 90, message = "سلَّم مسار ${protocol.name} حمولة الملف.")
        }
        stopServiceProgress()
    }

    private fun resolveIppEndpointConfig(printer: PrinterDevice): IppEndpointConfig? {
        var host = normalizeHostToken(printer.endpointHostResolved())
        var port = printer.endpointPortResolved()
        var path = printer.endpointPathResolved()
        var protocolHint = printer.protocolGuessResolved()

        val resolvedUrl = printer.resolvedIppUrl().trim()
        if (resolvedUrl.isNotBlank()) {
            runCatching { URI(resolvedUrl) }.getOrNull()?.let { uri ->
                if (!uri.host.isNullOrBlank()) {
                    host = normalizeHostToken(uri.host.orEmpty())
                }
                if (uri.port > 0) {
                    port = uri.port
                } else if (uri.scheme.equals("https", true) || uri.scheme.equals("ipps", true)) {
                    port = 443
                } else if (port <= 0) {
                    port = 631
                }
                val uriPath = uri.path.orEmpty().trim()
                if (uriPath.isNotBlank()) {
                    path = if (uriPath.startsWith("/")) uriPath else "/$uriPath"
                }
                protocolHint = when {
                    uri.scheme.equals("https", true) || uri.scheme.equals("ipps", true) -> "IPPS"
                    uri.scheme.equals("http", true) || uri.scheme.equals("ipp", true) -> "IPP"
                    else -> protocolHint
                }
            }
        }

        if (host.isBlank() || host == "0.0.0.0") return null
        val discoveredResolvedIp = normalizeIpToken(printer.ip).ifBlank {
            if (isLiteralIpAddress(host)) normalizeIpToken(host) else ""
        }
        if (port <= 0) {
            port = if (protocolHint.equals("IPPS", true)) 443 else 631
        }
        if (path.isBlank()) path = "/"
        val serviceType = printer.endpointServiceType.ifBlank { "_ipp._tcp.local" }
        return IppEndpointConfig(
            host = host,
            resolvedIp = discoveredResolvedIp,
            port = port,
            path = path,
            serviceType = serviceType,
            protocolHint = protocolHint
        )
    }

    /**
     * 8.11 / 8.20: rotation on the direct path, where the printer receives the document as it is.
     *
     * A PDF is rewritten in place: [PdfPageRotator] sets /Rotate on every page through an incremental
     * update, so the text layer and everything else in the file survive untouched. A format that
     * cannot carry rotation is not printed unrotated - it fails with the code from the rotator, which
     * the caller shows.
     */
    private fun rotateForDirectPath(bytes: ByteArray, degrees: Int, displayName: String): ByteArray =
        when (val outcome = PdfPageRotator.rotate(bytes, degrees)) {
            is PdfPageRotator.Outcome.Rotated -> outcome.bytes
            is PdfPageRotator.Outcome.Refused -> throw PrintRefused(
                PrintRefused.ROTATION,
                "تعذر تدوير \"$displayName\" (${outcome.code})"
            )
        }

    private fun sendIppPrintJob(
        printer: PrinterDevice,
        endpoint: IppEndpointConfig,
        documentName: String,
        mimeType: String,
        bytes: ByteArray,
        timeoutMs: Int,
        copies: Int = 1,
        payloadOptions: PrintPayload? = null,
        submissionId: String = nextSubmissionId("IPP_INTERNAL"),
        // 43.2/43.5: the id the job's account fields were registered under (the base submission id). A per-copy send
        // changes submissionId to "<base>-C<n>", and reading the store with that would find nothing.
        accountingKey: String = submissionId,
        // Content-derived key of the whole submission (buildSubmissionKey). Identical for every copy
        // of one submission and for a retry of it. Never suffixed: the per-copy "-C<n>" goes into the
        // job name and the trace id only.
        idempotencyKey: String = "",
        onProgress: ((Long, Long) -> Unit)? = null
    ): RustNetBridge.IppOperationResult {
        val safeCopies = sanitizeCopies(copies)
        // The only place resendUncertain is set: from a user confirmation consumed here, once.
        val resendConfirmed = idempotencyKey.isNotEmpty() && consumeConfirmedResend(idempotencyKey)
        val plannedOptions = payloadOptions?.toIppJobOptions(printer)
        // 6.3/32.3: what the plan decided goes into this job's own log (DiagnosticsEngine keeps it under
        // the trace the job row reads back) and, when the scaling ladder substituted a mode, into the
        // sentence the row will carry to the user.
        plannedOptions?.record?.let { record ->
            val traceForRecord = payloadOptions?.requestTraceId?.takeIf { it.isNotBlank() } ?: submissionId
            record.diagnosticLines().forEach { logPipeline(traceForRecord, it) }
            rememberIppPlanSentence(traceForRecord, record.userSentence())
        }
        val namedJobOptions = (plannedOptions?.options ?: RustNetBridge.IppJobOptions()).copy(
            idempotencyKey = idempotencyKey,
            resendUncertain = resendConfirmed,
            allowPlaintextDocument = com.mtolba.printerhubpro.security.PlaintextAllowStore.allowed(endpoint.host, endpoint.port),
            // 43.2/43.5: only what setJobAccounting stored after the printer declared both fields.
            jobAccountId = jobAccountingStore.peek(accountingKey)?.accountId.orEmpty(),
            jobAccountingUserId = jobAccountingStore.peek(accountingKey)?.accountingUserId.orEmpty()
        )
        // 43.6: what this job named first, then the accounting defaults saved for this printer. Without
        // this hop the saved value reached the settings screen and never the job.
        val ippJobOptions = com.mtolba.printerhubpro.printing.AccountingPrefill.apply(
            namedJobOptions,
            com.mtolba.printerhubpro.printing.PrinterAccountingDefaults.forPrinter(printer.id)
        )
        val allowSelfSignedTls = runCatching {
            runBlocking { settingsStore.settings.first().ippAllowSelfSignedTls }
        }.getOrDefault(false)
        // Spec 42.3: a direct print to a private printer on an unconfirmed (or unreadable) network is refused with
        // the same decision as the scan gate. Nothing is sent.
        val printNetworkTrust = getNetworkTrust()
        if (printNetworkTrust["evaluated"] == true && printNetworkTrust["decision"] != "ALLOW" &&
            (RustNetBridge.isPrivateLanHost(endpoint.host) ||
                RustNetBridge.isPrivateLanHost(endpoint.resolvedIp))
        ) {
            logPipeline(submissionId, "print blocked reason=network_not_confirmed decision=${printNetworkTrust["decision"]}")
            return createIppBridgeFailureResult(
                operationName = "Print-Job",
                endpoint = endpoint,
                attemptedHost = endpoint.host,
                classification = "Unsupported",
                reason = "This network is not confirmed as trusted, so the document was not sent. Confirm the network in the app, then print again.",
                error = "NETWORK_NOT_CONFIRMED",
                traceRequestId = submissionId
            )
        }
        // Spec 34.13: a printer that stopped answering gets no new units. A confirmed resend of an uncertain job is the
        // user's own decision and is not blocked by it. The rule lives in SendFreezes so a JVM test can hold it.
        sendFreezes.wireFreeze(printer.id, resendConfirmed)?.let { frozen ->
            logPipeline(submissionId, "print blocked reason=printer_sends_frozen since=${frozen.sinceMs}")
            return createIppBridgeFailureResult(
                operationName = "Print-Job",
                endpoint = endpoint,
                attemptedHost = endpoint.host,
                classification = "Unsupported",
                reason = sendFreezes.wireRefusalText(frozen),
                error = "PRINTER_SENDS_FROZEN",
                traceRequestId = submissionId
            )
        }
        val copiesSupport = if (safeCopies > 1) {
            resolveIppCopiesSupport(
                printer = printer,
                endpoint = endpoint,
                requestedCopies = safeCopies,
                timeoutMs = timeoutMs.coerceAtLeast(2500),
                submissionId = submissionId,
                allowSelfSignedTls = allowSelfSignedTls
            )
        } else {
            null
        }
        // Single-owner copies decision: the IPP `copies` attribute is applied exactly
        // once here; the per-copy fallback is authorized ONLY on demonstrable
        // non-support (the endpoint reported copies-supported and the requested count
        // is outside it). Callers submit remaining copies as separate copies=1 jobs.
        val copiesDecision = ippCopiesDecision(
            requestedCopies = safeCopies,
            copiesSupportedReported = copiesSupport?.reported == true,
            supportsRequestedCopies = copiesSupport?.supportsRequestedCopies ?: true
        )
        val effectiveCopies = copiesDecision.effectiveCopies
        if (copiesSupport != null) {
            logPipeline(
                submissionId,
                "copies capability check requested=$safeCopies supportsRequested=${copiesSupport.supportsRequestedCopies} reported=${copiesSupport.reported} maxSupported=${copiesSupport.maxSupportedCopies?.toString() ?: "-"} raw=${copiesSupport.rawValues.joinToString(",").ifBlank { "-" }}"
            )
            persistIppCopiesCapability(printer, copiesSupport, submissionId)
        }
        if (effectiveCopies != safeCopies) {
            logPipeline(
                submissionId,
                "copies adjusted requested=$safeCopies effective=$effectiveCopies reason=endpoint_did_not_report_support_for_requested_copies"
            )
        }
        val documentHash = sha1Hex(bytes)
        val nativeCallKey = listOf(
            printer.id,
            endpoint.host.lowercase(Locale.US),
            endpoint.port.toString(),
            endpoint.path,
            mimeType.lowercase(Locale.US),
            effectiveCopies.toString(),
            documentName.trim(),
            documentHash
        ).joinToString("|")

        val now = System.currentTimeMillis()
        synchronized(nativeIppGuardLock) {
            trimRecentNativeIppSubmissions(now)
            if (nativeCallKey in activeNativeIppSubmissionKeys) {
                logPipeline(
                    submissionId,
                    "native call blocked reason=active_duplicate key=${nativeCallKey.take(96)}"
                )
                return createIppBridgeFailureResult(
                    operationName = "Print-Job",
                    endpoint = endpoint,
                    attemptedHost = endpoint.host,
                    classification = baseIppClassification(endpoint),
                    reason = "Duplicate native IPP Print-Job blocked: active submission for same job payload.",
                    traceRequestId = submissionId
                )
            }
            val recentSuccessAt = recentNativeIppSuccessAt[nativeCallKey]
            if (recentSuccessAt != null && (now - recentSuccessAt) < nativeIppDuplicateWindowMs) {
                logPipeline(
                    submissionId,
                    "native call blocked reason=recent_duplicate key=${nativeCallKey.take(96)} ageMs=${now - recentSuccessAt}"
                )
                return createIppBridgeFailureResult(
                    operationName = "Print-Job",
                    endpoint = endpoint,
                    attemptedHost = endpoint.host,
                    classification = baseIppClassification(endpoint),
                    reason = "Duplicate native IPP Print-Job blocked: identical job already submitted recently.",
                    traceRequestId = submissionId
                )
            }
            activeNativeIppSubmissionKeys += nativeCallKey
            val invocationCount = (printJobInvocationCountByTrace[submissionId] ?: 0) + 1
            printJobInvocationCountByTrace[submissionId] = invocationCount
            logPipeline(
                submissionId,
                "print-job invocation counter incremented count=$invocationCount"
            )
        }

        var success = false
        onProgress?.invoke(0L, bytes.size.toLong())
        val startedAt = System.currentTimeMillis()
        logPipeline(
            submissionId,
            "native bridge call start operation=Print-Job requestId=$submissionId printer=${printer.id} host=${endpoint.host} resolvedIp=${endpoint.resolvedIp.ifBlank { "-" }} port=${endpoint.port} path=${endpoint.path} requestedCopies=$safeCopies effectiveCopies=$effectiveCopies documentHash=${documentHash.take(12)}"
        )
        val result = try {
            runIppOperationWithEndpointFallback(
                printer = printer,
                endpoint = endpoint,
                operationName = "Print-Job",
                timeoutMs = timeoutMs.coerceAtLeast(2500),
                bridgeFailureClassification = baseIppClassification(endpoint),
                traceRequestId = submissionId,
                allowSelfSignedTls = allowSelfSignedTls
            ) { rustEndpoint, timeout ->
                RustNetBridge.ippPrintJob(
                    endpoint = rustEndpoint,
                    documentName = documentName,
                    mimeType = mimeType,
                    copies = effectiveCopies,
                    jobOptions = ippJobOptions,
                    payload = bytes,
                    timeoutMs = timeout,
                    requestTraceId = submissionId
                )
            }
        } finally {
            synchronized(nativeIppGuardLock) {
                activeNativeIppSubmissionKeys -= nativeCallKey
            }
        }
        // TODO(slice 4): when the guard refuses (classification "PossiblyAlreadyPrinted", key echoed),
        // throw UncertainResendRefused(idempotencyKey, result.reason). Waits on confirmation that the
        // Rust side lands with that literal; no string is matched until then.
        var finalResult = result
        // 43.5: the printer took the job but did not take the account fields: say so, never claim it accounted.
        if (result.ok && result.accountingIgnored) {
            logPipeline(submissionId, "accounting ignored by printer (job accepted)")
            finalResult = finalResult.copy(
                reason = result.reason.ifBlank { "Print-Job accepted." } + " " + com.mtolba.printerhubpro.printing.JobAccountingStore.IGNORED_NOTICE
            )
        }
        if (safeCopies > 1 && effectiveCopies == 1 && result.ok) {
            finalResult = result.copy(
                reason = buildString {
                    append(result.reason.ifBlank { "Print-Job accepted." })
                    append(" Requested copies=$safeCopies but endpoint did not confirm support; submitted with copies=1.")
                }
            )
        }
        success = finalResult.ok
        onProgress?.invoke(bytes.size.toLong(), bytes.size.toLong())
        synchronized(nativeIppGuardLock) {
            if (success) {
                recentNativeIppSuccessAt[nativeCallKey] = System.currentTimeMillis()
                trimRecentNativeIppSubmissions(System.currentTimeMillis())
            }
            printJobInvocationCountByTrace.remove(submissionId)
        }
        rememberTransport(submissionId, finalResult)
        if (finalResult.outcome == "uncertain" && !resendConfirmed) {
            sendFreezes.freeze(printer.id, "the last job's outcome is unknown")
        }
        if (finalResult.ok && finalResult.jobId > 0) {
            rememberIppJobTracking(
                submissionId = submissionId,
                jobId = finalResult.jobId,
                endpoint = endpoint,
                // The host the bridge actually dialled and got an answer from, not the configured one:
                // endpoint.host can be a name while the job went to the address.
                answeredHost = finalResult.host,
                allowSelfSignedTls = allowSelfSignedTls,
                // 6.x: bytes only on this path, so the total is not known. 0, not 1.
                pageCount = 0,
                copies = effectiveCopies,
                // 34.1: the same key runJournaled wrote this submission under, so the poll can move it on.
                submissionKey = idempotencyKey
            )
        }
        logPipeline(
            submissionId,
            "native bridge call finish operation=Print-Job requestId=$submissionId rustTraceId=${finalResult.traceRequestId.ifBlank { "-" }} ok=${finalResult.ok} classification=${finalResult.classification} endpoint=${finalResult.endpointUrl.ifBlank { "${finalResult.host}:${finalResult.port}${finalResult.path}" }} http=${finalResult.httpStatus} ipp=${finalResult.ippStatusCode}:${finalResult.ippStatusText} requestIdNative=${finalResult.requestId} attrs(copies=${finalResult.requestHasCopies},mediaSource=${finalResult.requestHasMediaSource},sides=${finalResult.requestHasSides},colorMode=${finalResult.requestHasPrintColorMode},quality=${finalResult.requestHasPrintQuality},scaling=${finalResult.requestHasPrintScaling},pageRanges=${finalResult.requestHasPageRanges}) requestedCopiesEncoded=${finalResult.requestedCopies} copiesSupportedReported=${finalResult.copiesSupportedReported} copiesSupportedValues=${finalResult.copiesSupportedValues.ifBlank { "-" }} httpPostCount=${finalResult.httpPostCount} durationMs=${System.currentTimeMillis() - startedAt}"
        )
        return finalResult
    }

    private fun rememberIppJobTracking(
        submissionId: String,
        jobId: Int,
        endpoint: IppEndpointConfig,
        /** The host the submission answered on, as the bridge reported it. */
        answeredHost: String,
        allowSelfSignedTls: Boolean,
        pageCount: Int,
        copies: Int,
        /** 34.1: the journal's key for this submission, so the poll can move the checkpoint on printer evidence. */
        submissionKey: String = ""
    ) {
        // 34.1: the one identity this job is known by - the key the journal and the row use. The
        // transport's submission id is only the fallback for a send that was never journaled.
        val trackingKey = IppJobIdentity.keyOf(submissionKey, submissionId)
        if (jobId <= 0 || trackingKey.isBlank()) return
        // A poll dials this host. Recording a value that is not an address would move the poll onto a
        // host that cannot answer, so a submission with no usable answer host is not tracked at all,
        // and the absence is logged here instead of being found later as a job that never moves.
        val trackedHost = answeredHost.trim()
        if (!HostShape.isHostShaped(trackedHost)) {
            logPipeline(submissionId, "ipp tracking skipped: answer host is not an address ('$trackedHost')")
            return
        }
        synchronized(ippJobTrackingLock) {
            pruneIppJobTrackingLocked(System.currentTimeMillis())
            ippJobTrackingByTrace[trackingKey] = IppJobTrackingInfo(
                jobId = jobId,
                submissionKey = submissionKey,
                host = trackedHost,
                resolvedIp = endpoint.resolvedIp,
                port = endpoint.port,
                path = endpoint.path,
                serviceType = endpoint.serviceType,
                protocolHint = endpoint.protocolHint,
                allowSelfSignedTls = allowSelfSignedTls,
                pageCount = pageCount,
                copies = copies,
                submittedAtMs = System.currentTimeMillis()
            )
        }
        logPipeline(
            submissionId,
            "ipp job tracking captured printerJobId=$jobId endpoint=${endpoint.host}:${endpoint.port}${endpoint.path} key=$trackingKey polling=candidate"
        )
    }

    // 6.3/32.3: the sentence a job row owes the user when the scaling ladder sent a different mode from
    // the one they chose. Written where the plan is built, read where the row is written, removed on the
    // way out so one trace can never carry a stale sentence into a later job. Bounded like the IPP
    // tracking map next to it: a sentence nobody collected must not accumulate.
    private val ippPlanSentencesByTrace = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 32
    }

    private fun rememberIppPlanSentence(traceId: String, sentence: String) {
        if (traceId.isBlank() || sentence.isBlank()) return
        synchronized(ippPlanSentencesByTrace) { ippPlanSentencesByTrace[traceId] = sentence }
    }

    private fun takeIppPlanSentence(traceId: String): String {
        if (traceId.isBlank()) return ""
        return synchronized(ippPlanSentencesByTrace) { ippPlanSentencesByTrace.remove(traceId) }.orEmpty()
    }

    private fun peekIppJobTracking(traceId: String): IppJobTrackingInfo? {
        if (traceId.isBlank()) return null
        synchronized(ippJobTrackingLock) { return ippJobTrackingByTrace[traceId] }
    }

    private fun removeIppJobTracking(traceId: String) {
        synchronized(ippJobTrackingLock) { ippJobTrackingByTrace.remove(traceId) }
    }

    private fun pruneIppJobTrackingLocked(now: Long) {
        val expired = ippJobTrackingByTrace.entries
            .filter { now - it.value.submittedAtMs > ippPollGiveUpAgeMs }
            .map { it.key }
        expired.forEach { ippJobTrackingByTrace.remove(it) }
        while (ippJobTrackingByTrace.size > ippJobTrackingMaxEntries) {
            val eldest = ippJobTrackingByTrace.keys.firstOrNull() ?: break
            ippJobTrackingByTrace.remove(eldest)
        }
    }

    private fun resolveIppCopiesSupport(
        printer: PrinterDevice,
        endpoint: IppEndpointConfig,
        requestedCopies: Int,
        timeoutMs: Int,
        submissionId: String,
        allowSelfSignedTls: Boolean
    ): CopiesSupportInfo {
        val diagnostic = runIppOperationWithEndpointFallback(
            printer = printer,
            endpoint = endpoint,
            operationName = "Get-Printer-Attributes",
            timeoutMs = timeoutMs,
            bridgeFailureClassification = baseIppClassification(endpoint),
            traceRequestId = submissionId,
            allowSelfSignedTls = allowSelfSignedTls
        ) { rustEndpoint, timeout ->
            RustNetBridge.ippGetPrinterAttributes(
                endpoint = rustEndpoint,
                timeoutMs = timeout,
                requestTraceId = submissionId
            )
        }
        // 32.3: while the printer's answer is in hand, keep what it said about scaling and margins.
        runCatching { persistIppLayoutCapabilities(printer, diagnostic.attributes.map { it.name to it.value }, submissionId) }
        // 31.7: the same answer carries the printer's own marker-levels, which are the only consumable levels an
        // IPP-only printer reports. Nothing is written when it named no usable markers.
        runCatching { persistIppMarkerSupplies(printer, diagnostic.attributes.map { it.name to it.value }) }
        val copiesValues = diagnostic.attributes
            .filter { it.name.equals("copies-supported", true) }
            .map { it.value.trim() }
            .filter { it.isNotBlank() }
        val maxSupported = copiesValues.mapNotNull { parseCopiesSupportedMax(it) }.maxOrNull()
        val supportsRequested = when {
            copiesValues.isEmpty() -> false
            maxSupported != null -> requestedCopies <= maxSupported
            else -> copiesValues.any { value ->
                value.equals("true", true) ||
                    value.equals("yes", true) ||
                    value.equals("supported", true)
            }
        }
        return CopiesSupportInfo(
            reported = copiesValues.isNotEmpty(),
            supportsRequestedCopies = supportsRequested,
            maxSupportedCopies = maxSupported,
            rawValues = copiesValues
        )
    }

    // ---------------------------------------------------- device icon (phase 4g)

    private val deviceIconCacheLock = Any()
    private val deviceIconCandidatesByPrinter = HashMap<String, Pair<Long, List<String>>>()
    private val deviceIconCacheTtlMs = 10 * 60_000L
    private val deviceIconCacheMaxEntries = 32

    /**
     * Phase 4g (spec §5.1): ask the DEVICE ITSELF for its image before any
     * catalog/online lookup. Reads the IPP `printer-icons` attribute (RFC 8011)
     * and falls back to the embedded web UI favicon. Only http(s) URLs on the
     * printer's own host (or a private-network literal) are returned, so a
     * device response can never send the app fetching from an arbitrary
     * internet host. Results are cached briefly so reopening the details
     * screen does not re-probe the printer every time.
     */
    fun probePrinterDeviceIconCandidates(
        printer: PrinterDevice,
        timeoutMs: Int = 4000
    ): List<String> {
        val now = System.currentTimeMillis()
        synchronized(deviceIconCacheLock) {
            val cached = deviceIconCandidatesByPrinter[printer.id]
            if (cached != null && now - cached.first < deviceIconCacheTtlMs) {
                return cached.second
            }
        }
        val candidates = runCatching {
            probePrinterDeviceIconCandidatesUncached(printer, timeoutMs)
        }.getOrElse { emptyList() }
        synchronized(deviceIconCacheLock) {
            deviceIconCandidatesByPrinter[printer.id] = now to candidates
            // One insert per call, so evicting the single eldest entry keeps
            // the cache bounded without a loop.
            val eldest = deviceIconCandidatesByPrinter
                .takeIf { it.size > deviceIconCacheMaxEntries }
                ?.minByOrNull { it.value.first }
                ?.key
            if (eldest != null) deviceIconCandidatesByPrinter.remove(eldest)
        }
        return candidates
    }

    private fun probePrinterDeviceIconCandidatesUncached(
        printer: PrinterDevice,
        timeoutMs: Int
    ): List<String> {
        val endpoint = resolveIppEndpointConfig(printer)
        val hostTokens = listOf(
            endpoint?.host.orEmpty(),
            endpoint?.resolvedIp.orEmpty(),
            normalizeIpToken(printer.ip)
        ).map { normalizeHostToken(it).lowercase(Locale.US) }
            .filter { it.isNotBlank() && it != "0.0.0.0" }
            .toSet()
        if (hostTokens.isEmpty()) return emptyList()

        // Phase 4r: non-IPP sources run for EVERY printer (RAW/LPD-only ones
        // included); the IPP printer-icons read below only when an IPP endpoint exists.
        val extraCandidates = probeNonIppDeviceIconCandidates(printer, hostTokens, timeoutMs)

        val iconValues = if (endpoint == null) emptyList() else runCatching {
            val result = runIppOperationWithEndpointFallback(
                printer = printer,
                endpoint = endpoint,
                operationName = "Get-Printer-Attributes",
                timeoutMs = timeoutMs,
                bridgeFailureClassification = baseIppClassification(endpoint),
                traceRequestId = nextSubmissionId("IPP_ICON")
            ) { rustEndpoint, timeout ->
                RustNetBridge.ippGetPrinterAttributes(
                    endpoint = rustEndpoint,
                    timeoutMs = timeout,
                    requestTraceId = "IPP_ICON"
                )
            }
            result.attributes
                .filter { it.name.equals("printer-icons", true) }
                .map { it.value.trim() }
                .filter { it.isNotBlank() }
        }.getOrElse { emptyList() }

        val fromDevice = if (endpoint == null) emptyList()
        else iconValues.mapNotNull { sanitizeDeviceIconUrl(it, endpoint, hostTokens) }
        // Order: IPP printer-icons, then the other protocols' explicit icons,
        // then the bare favicon.ico guess last. Every entry is printer-local
        // and is decode-validated downstream before it can be shown.
        val favicons = if (endpoint == null) emptyList() else deviceWebFaviconCandidates(endpoint)
        return (fromDevice + extraCandidates + favicons).distinct().take(8)
    }

    /**
     * Phase 4r: mDNS TXT (representation/icon/adminurl), unicast SSDP + UPnP
     * description iconList, and the printer's web landing page links. All URLs
     * are kept only when their host is the printer itself or a private-network
     * literal, so a device response cannot send the app to an arbitrary host.
     * HTTPS pages are not fetched here (self-signed trust is a separate,
     * explicit setting); only the image URL may be https.
     */
    private fun probeNonIppDeviceIconCandidates(
        printer: PrinterDevice,
        hostTokens: Set<String>,
        timeoutMs: Int
    ): List<String> {
        fun isLocal(url: String): Boolean {
            val uri = runCatching { URI(url) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
            if (scheme != "http" && scheme != "https") return false
            if (!uri.userInfo.isNullOrBlank() || url.length > 2048) return false
            val host = normalizeHostToken(uri.host.orEmpty()).lowercase(Locale.US)
            // 51.65: one owner for the private-range rule, the engine's is_private_lan_host.
            return host.isNotBlank() && (host in hostTokens || RustNetBridge.isPrivateLanHost(host))
        }
        // 51.73: the parser's answer decides this, not a fallback to whichever token came first. A
        // literal wins, a well-formed name is allowed, and a token that is neither is not aimed at.
        val host = IpLiteral.probeHost(hostTokens) ?: return emptyList()
        val budget = timeoutMs.coerceIn(800, 2500)
        val images = mutableListOf<String>()

        // 1) mDNS TXT already stored with the printer.
        val txt = DeviceIconSources.txtHints(DeviceIconSources.parseTxt(printer.endpointTxtRecords))
        val pages = linkedSetOf<String>()
        txt.imageUrls.forEach { if (isLocal(it)) images += it }
        txt.pageUrls.forEach { if (isLocal(it)) pages += it }

        // 2) UPnP / SSDP description icons.
        // An icon fetch is not a sweep: it asks one known host for a picture instead of deciding
        // which network to look at, so it has no range and no interface to name. "" says that out
        // loud rather than leaving it to a default that would read as an answer.
        DeviceIconSources.ssdpUnicastLocations(host, budget, "")
            .filter { isLocal(it) }
            .take(2)
            .forEach { location ->
                val xml = DeviceIconSources.fetchText(location, budget) ?: return@forEach
                val base = DeviceIconSources.upnpUrlBase(xml).ifBlank { location }
                DeviceIconSources.upnpIconPaths(xml).take(3)
                    .mapNotNull { DeviceIconSources.resolve(base, it) ?: DeviceIconSources.resolve(location, it) }
                    .filter { isLocal(it) }
                    .forEach { images += it }
            }

        // 3) Web landing page: stored webUrl, TXT adminurl, then the root.
        if (printer.webUrl.isNotBlank() && isLocal(printer.webUrl)) pages += printer.webUrl
        pages += "http://$host/"
        pages.filter { it.startsWith("http://", ignoreCase = true) }.take(3).forEach { page ->
            val html = DeviceIconSources.fetchText(page, budget) ?: return@forEach
            DeviceIconSources.htmlIconLinks(html).take(5)
                .mapNotNull { DeviceIconSources.resolve(page, it) }
                .filter { isLocal(it) }
                .forEach { images += it }
        }
        return images.distinct()
    }

    /** http(s) only, no credentials in the URL, host must be the printer or private. */
    private fun sanitizeDeviceIconUrl(
        raw: String,
        endpoint: IppEndpointConfig,
        hostTokens: Set<String>
    ): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || trimmed.length > 2048) return null
        val scheme = if (endpoint.protocolHint.equals("IPPS", true)) "https" else "http"
        // Some firmware answers with a relative path ("/icons/printer.png");
        // resolve it against the printer's own endpoint, never a public host.
        val resolvedText = if (trimmed.startsWith("/")) {
            "$scheme://${endpoint.host}:${endpoint.port}$trimmed"
        } else {
            trimmed
        }
        val uri = runCatching { URI(resolvedText) }.getOrNull() ?: return null
        val uriScheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (uriScheme != "http" && uriScheme != "https") return null
        if (!uri.userInfo.isNullOrBlank()) return null
        val host = normalizeHostToken(uri.host.orEmpty()).lowercase(Locale.US)
        if (host.isBlank()) return null
        if (host !in hostTokens && !RustNetBridge.isPrivateLanHost(host)) return null
        return uri.toASCIIString()
    }

    private fun deviceWebFaviconCandidates(endpoint: IppEndpointConfig): List<String> {
        val scheme = if (endpoint.protocolHint.equals("IPPS", true)) "https" else "http"
        // The address the device answered on, never the name it calls itself: SNMP sysName is the
        // model, and a model name with spaces makes a URL no client can fetch.
        return DeviceIconSources.faviconCandidates(endpoint.resolvedIp, endpoint.port, scheme)
    }

    private fun parseCopiesSupportedMax(raw: String): Int? {
        val token = raw.trim()
        if (token.isBlank()) return null
        if ('-' in token) {
            return token.substringAfter('-').trim().toIntOrNull()
        }
        if (',' in token) {
            return token.split(',').mapNotNull { it.trim().toIntOrNull() }.maxOrNull()
        }
        return token.toIntOrNull()
    }

    /**
     * 8.39 / 6.19: learn, once, which pages-per-side values this printer accepts.
     *
     * The pages-per-sheet picker and the submit gate both read ippNumberUpSupported out of the printer row,
     * and the only writer of that key was a send that already carried more than one copy. A printer that had
     * never been sent two copies therefore offered no pages-per-sheet choice at all, so the request the user
     * could not make is the one that never reached the printer. This asks the printer directly the first time
     * the setup screen needs the answer, stores what it reported through the same key rules as every other
     * layout capability, and records the attempt so one silent answer is not asked for again on every open.
     *
     * Nothing is invented: a printer that reports no number-up-supported keeps an empty picker, and any
     * failure returns the row exactly as it was. A non-IPP printer and an unconfirmed network are left alone,
     * the same two gates the send path uses before it talks to a device.
     */
    suspend fun learnNumberUpEvidence(printer: PrinterDevice): PrinterDevice {
        if (!com.mtolba.printerhubpro.printing.IppLayoutCapabilities.needsNumberUpRead(printer.capabilitiesJson)) {
            return printer
        }
        val endpoint = resolveIppEndpointConfig(printer) ?: return printer
        val trust = getNetworkTrust()
        if (trust["evaluated"] == true && trust["decision"] != "ALLOW") return printer
        val submissionId = nextSubmissionId("LAYOUT_READ")
        val allowSelfSignedTls = runCatching {
            runBlocking { settingsStore.settings.first().ippAllowSelfSignedTls }
        }.getOrDefault(false)
        val diagnostic = runCatching {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                runIppOperationWithEndpointFallback(
                    printer = printer,
                    endpoint = endpoint,
                    operationName = "Get-Printer-Attributes",
                    timeoutMs = numberUpReadTimeoutMs,
                    traceRequestId = submissionId,
                    allowSelfSignedTls = allowSelfSignedTls
                ) { rustEndpoint, timeout ->
                    RustNetBridge.ippGetPrinterAttributes(
                        endpoint = rustEndpoint,
                        timeoutMs = timeout,
                        requestTraceId = submissionId
                    )
                }
            }
        }.getOrNull()
        if (diagnostic != null && diagnostic.ok) {
            runCatching {
                persistIppLayoutCapabilities(printer, diagnostic.attributes.map { it.name to it.value }, submissionId)
            }
        }
        // The marker is written even when the printer said nothing, so the next screen open does not spend
        // another round trip on the same silence.
        runCatching {
            val latest = printerDao.getById(printer.id) ?: printer
            printerDao.upsert(
                latest.copy(
                    capabilitiesJson = com.mtolba.printerhubpro.printing.IppLayoutCapabilities
                        .withNumberUpChecked(latest.capabilitiesJson, System.currentTimeMillis())
                )
            )
        }
        return runCatching { printerDao.getById(printer.id) }.getOrNull() ?: printer
    }

    /** How long the one-time pages-per-side read may take before the screen shows what it already had. */
    private val numberUpReadTimeoutMs: Int = 2500

    /**
     * 32.3: stores print-scaling and the four margin attributes exactly as the printer reported them, as
     * ippScalingsSupported and ippMinMarginMm in capabilitiesJson. Nothing is written when the printer did not
     * report them, and an earlier stored value is only replaced by a newer report.
     */
    private fun persistIppLayoutCapabilities(printer: PrinterDevice, attributes: List<Pair<String, String>>, submissionId: String) {
        val layout = com.mtolba.printerhubpro.printing.IppLayoutCapabilities.from(attributes)
        // The printer's own print-scaling-supported keywords, verbatim and in reported order. The mapped set
        // (ippScalingsSupported) drops "fill" and "auto" and renames "none" to "actual", so it cannot say what the
        // printer actually reported. This list is never mapped, and nothing is added to it. Only splitting the
        // attribute's value into its tokens is done here. Null means the printer did not report the attribute.
        val rawScalingKeywords = attributes
            .filter { it.first.equals("print-scaling-supported", ignoreCase = true) }
            .flatMap { it.second.split(',', ';', '\n', '[', ']', ' ') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .takeIf { it.isNotEmpty() }
        // 6.3: the media sizes the printer reported, verbatim. supportedPaperSizes keeps its four canonical
        // names for the app's own flow; this list is what the system print dialog is built from, and it is
        // never mapped or trimmed to the names the app happens to know.
        val rawMediaKeywords = com.mtolba.printerhubpro.printing.ReportedMediaSizes.keywordsFrom(attributes)
        // 34.26: the per-edge margin sets are stored from the same answer, in hundredths, with the unit
        // written beside them. A printer that stated no value on every edge stores the sentence saying so
        // instead, which is what the screen shows in place of a dead control.
        val marginReport = com.mtolba.printerhubpro.printing.Margins.fromAttributes(attributes)
        if (layout.scalings == null && layout.minMarginMm == null && rawScalingKeywords == null &&
            layout.numberUp == null && rawMediaKeywords == null && layout.borderless == null &&
            marginReport.values == null && marginReport.reason.isEmpty()
        ) return
        runBlocking {
            val latest = printerDao.getById(printer.id) ?: printer
            // 6.20/32.3: the blob is assembled by IppLayoutCapabilities.withLayout, which owns the keys and is
            // pure, so what this store writes can be asserted without a database. Null means nothing to write.
            val updated = com.mtolba.printerhubpro.printing.IppLayoutCapabilities.withLayout(
                existing = latest.capabilitiesJson,
                layout = layout,
                rawScalingKeywords = rawScalingKeywords,
                rawMediaKeywords = rawMediaKeywords,
                verifiedAt = System.currentTimeMillis()
            ) ?: return@runBlocking
            val withMargins = com.mtolba.printerhubpro.printing.Margins.withValues(
                existing = updated,
                report = marginReport,
                at = System.currentTimeMillis()
            ) ?: updated
            printerDao.upsert(latest.copy(capabilitiesJson = withMargins))
        }
        logPipeline(submissionId, "layout capability stored scalingKeywords=${rawScalingKeywords ?: "-"} scalings=${layout.scalings ?: "-"} minMarginMm=${layout.minMarginMm ?: "-"} numberUp=${layout.numberUp ?: "-"} borderless=${layout.borderless ?: "-"} mediaKeywords=${rawMediaKeywords?.size ?: "-"} marginValues=${marginReport.values?.offeredEverywhere ?: marginReport.reason}")
    }

    /**
     * 31.7: stores marker-levels, marker-colors, marker-names and marker-types from a Get-Printer-Attributes
     * answer. The parse and the keys live in IppMarkerSupplies, which is pure, so what gets stored can be
     * asserted without a database. An answer that names no usable marker-levels writes nothing, so an earlier
     * report is never replaced by silence.
     */
    private fun persistIppMarkerSupplies(printer: PrinterDevice, attributes: List<Pair<String, String>>) {
        val supplies = com.mtolba.printerhubpro.printing.IppMarkerSupplies.from(attributes) ?: return
        runBlocking {
            val latest = printerDao.getById(printer.id) ?: printer
            val updated = com.mtolba.printerhubpro.printing.IppMarkerSupplies.withMarkers(
                existing = latest.capabilitiesJson,
                supplies = supplies,
                verifiedAtMs = System.currentTimeMillis()
            ) ?: return@runBlocking
            printerDao.upsert(latest.copy(capabilitiesJson = updated))
        }
    }

    private fun persistIppCopiesCapability(
        printer: PrinterDevice,
        info: CopiesSupportInfo,
        submissionId: String
    ) {
        if (!info.reported) return
        runCatching {
            runBlocking {
                val latest = printerDao.getById(printer.id) ?: printer
                val capabilities = runCatching {
                    if (latest.capabilitiesJson.isBlank()) JSONObject() else JSONObject(latest.capabilitiesJson)
                }.getOrElse { JSONObject() }
                capabilities.put("ippCopiesSupported", true)
                capabilities.put("ippCopiesSupportedRaw", info.rawValues.joinToString(","))
                if (info.maxSupportedCopies != null) {
                    capabilities.put("ippCopiesSupportedMax", info.maxSupportedCopies)
                }
                // Provenance: record where this capability came from and when it was verified.
                capabilities.put("ippCopiesSupportedSource", "IPP_GET_PRINTER_ATTRIBUTES")
                capabilities.put("ippCopiesSupportedVerifiedAt", System.currentTimeMillis())
                printerDao.upsert(latest.copy(capabilitiesJson = capabilities.toString()))
            }
        }.onFailure { error ->
            logPipeline(
                submissionId,
                "copies capability persistence failed error=${error.message ?: error.javaClass.simpleName}"
            )
        }
    }

    private fun runIppOperationWithEndpointFallback(
        printer: PrinterDevice,
        endpoint: IppEndpointConfig,
        operationName: String,
        timeoutMs: Int,
        bridgeFailureClassification: String = baseIppClassification(endpoint),
        traceRequestId: String = "",
        allowSelfSignedTls: Boolean = false,
        operation: (RustNetBridge.IppEndpoint, Int) -> RustNetBridge.IppOperationResult
    ): RustNetBridge.IppOperationResult {
        val traceId = traceRequestId.ifBlank { nextSubmissionId("IPP_RUNTIME") }
        val plan = buildIppEndpointPlan(printer, endpoint)
        android.util.Log.i(
            "PrinterRepository",
            "[${traceId}] IPP $operationName discovery endpoint: host=${plan.discoveredHost.ifBlank { "-" }}, resolvedIp=${plan.discoveredResolvedIp.ifBlank { "-" }}, port=${plan.port}, path=${plan.path}, serviceType=${plan.serviceType.ifBlank { "-" }}, protocol=${plan.protocolHint.ifBlank { "-" }}"
        )
        if (plan.hostnameResolutionFailed) {
            android.util.Log.w(
                "PrinterRepository",
                "[${traceId}] IPP $operationName hostname resolution failed for ${plan.discoveredHost}: ${plan.hostnameResolutionError}"
            )
        } else if (plan.hostnameResolvedIp.isNotBlank()) {
            android.util.Log.i(
                "PrinterRepository",
                "[${traceId}] IPP $operationName hostname resolved: ${plan.discoveredHost} -> ${plan.hostnameResolvedIp}"
            )
        }
        if (plan.candidates.isEmpty()) {
            val noCandidateReason = buildString {
                append("No usable endpoint candidates")
                append(" (host=${plan.discoveredHost.ifBlank { "-" }}, resolvedIp=${plan.discoveredResolvedIp.ifBlank { "-" }}, port=${plan.port}, path=${plan.path})")
                if (plan.hostnameResolutionFailed) {
                    append("; hostname resolution failed: ${plan.hostnameResolutionError}")
                }
            }
            return createIppBridgeFailureResult(
                operationName = operationName,
                endpoint = endpoint,
                attemptedHost = endpoint.host,
                classification = bridgeFailureClassification,
                reason = noCandidateReason,
                traceRequestId = traceId
            )
        }

        var lastFailure: RustNetBridge.IppOperationResult? = null
        val failureSummaries = mutableListOf<String>()
        val candidatePlan = if (operationName.equals("Print-Job", ignoreCase = true)) {
            plan.candidates.take(1)
        } else {
            plan.candidates
        }
        if (operationName.equals("Print-Job", ignoreCase = true) && plan.candidates.size > candidatePlan.size) {
            android.util.Log.i(
                "PrinterRepository",
                "[${traceId}] IPP Print-Job retry/fallback decision: disabled secondary endpoint attempts to enforce single-submit semantics"
            )
        }

        candidatePlan.forEachIndexed { index, candidate ->
            val ipFallbackUsed = candidate.source == "discovery-ip" &&
                plan.discoveredHost.isNotBlank() &&
                !candidate.host.equals(plan.discoveredHost, ignoreCase = true)
            val rustEndpoint = RustNetBridge.IppEndpoint(
                host = candidate.host,
                port = endpoint.port,
                path = endpoint.path,
                serviceType = endpoint.serviceType,
                protocolHint = endpoint.protocolHint,
                allowSelfSignedTls = allowSelfSignedTls
            )
            registerPrinterCredentials(printer, rustEndpoint.host, rustEndpoint.port)
            android.util.Log.i(
                "PrinterRepository",
                "[${traceId}] IPP $operationName attempt ${index + 1}/${candidatePlan.size}: host=${rustEndpoint.host}, port=${rustEndpoint.port}, path=${rustEndpoint.path}, source=${candidate.source}, ipFallbackUsed=$ipFallbackUsed"
            )

            val result = runCatching {
                operation(rustEndpoint, timeoutMs.coerceAtLeast(2500))
            }.getOrElse { error ->
                createIppBridgeFailureResult(
                    operationName = operationName,
                    endpoint = endpoint,
                    attemptedHost = candidate.host,
                    classification = bridgeFailureClassification,
                    reason = "Rust $operationName bridge failed: ${error.message}",
                    error = error.message ?: "Unknown bridge error",
                    traceRequestId = traceId
                )
            }

            if (result.ok) {
                android.util.Log.i(
                    "PrinterRepository",
                    "[${traceId}] IPP $operationName success endpoint used: host=${result.host.ifBlank { rustEndpoint.host }}, port=${result.port.takeIf { it > 0 } ?: rustEndpoint.port}, path=${result.path.ifBlank { rustEndpoint.path }}, source=${candidate.source}, ipFallbackUsed=$ipFallbackUsed"
                )
                return result
            }

            val failureText = result.error.ifBlank { result.reason.ifBlank { "Unknown failure" } }
            failureSummaries += "host=${candidate.host},source=${candidate.source},error=$failureText"
            lastFailure = result
            android.util.Log.w(
                "PrinterRepository",
                "[${traceId}] IPP $operationName failed on host=${candidate.host}, source=${candidate.source}, reason=${result.reason.ifBlank { "-" }}, error=${result.error.ifBlank { "-" }}"
            )

            val mayRetryAnotherCandidate = if (!operationName.equals("Print-Job", ignoreCase = true)) {
                true
            } else {
                // Print-Job is side-effectful. If endpoint was reached, avoid another candidate submission.
                !result.tcpReachable &&
                    result.httpStatus <= 0 &&
                    result.requestId <= 0 &&
                    result.ippStatusCode < 0
            }
            if (!mayRetryAnotherCandidate) {
                return result.copy(
                    reason = buildString {
                        append(result.reason.ifBlank { "Print-Job failed." })
                        append(" Additional endpoint attempts were skipped to avoid duplicate print submission.")
                    },
                    error = result.error.ifBlank { result.reason }
                )
            }
        }

        val attemptsSummary = failureSummaries.joinToString(" | ")
        val failure = lastFailure ?: createIppBridgeFailureResult(
            operationName = operationName,
            endpoint = endpoint,
            attemptedHost = endpoint.host,
            classification = bridgeFailureClassification,
            reason = "IPP $operationName failed without any execution details.",
            traceRequestId = traceId
        )
        val combinedReason = buildString {
            append(failure.reason.ifBlank { "IPP $operationName failed." })
            if (attemptsSummary.isNotBlank()) {
                append(" Attempted endpoints: $attemptsSummary")
            }
            if (plan.hostnameResolutionFailed) {
                append(" Hostname resolution failed: ${plan.hostnameResolutionError}")
            }
        }
        return failure.copy(
            reason = combinedReason,
            error = failure.error.ifBlank { combinedReason }
        )
    }

    private fun buildIppEndpointPlan(printer: PrinterDevice, endpoint: IppEndpointConfig): IppEndpointPlan {
        val discoveredHost = normalizeHostToken(endpoint.host)
        val discoveredResolvedIp = normalizeIpToken(endpoint.resolvedIp).ifBlank { normalizeIpToken(printer.ip) }
        val candidates = mutableListOf<IppEndpointCandidate>()

        if (discoveredResolvedIp.isNotBlank()) {
            candidates += IppEndpointCandidate(host = discoveredResolvedIp, source = "discovery-ip")
        }

        var hostnameResolutionFailed = false
        var hostnameResolutionError = ""
        var hostnameResolvedIp = ""
        if (discoveredHost.isNotBlank()) {
            if (isLiteralIpAddress(discoveredHost)) {
                val literal = normalizeIpToken(discoveredHost).ifBlank { discoveredHost }
                candidates += IppEndpointCandidate(host = literal, source = "discovered-host-ip")
            } else {
                // DNS resolution is delegated to Rust transport at execution time.
                hostnameResolutionFailed = false
                hostnameResolutionError = ""
                hostnameResolvedIp = ""
                // A name is dialled only when it is shaped like a host. SNMP sysName is a model, and a
                // model is not an address: no candidate is better than a dial that cannot answer.
                if (HostShape.isHostShaped(discoveredHost)) {
                    candidates += IppEndpointCandidate(host = discoveredHost, source = "hostname-direct")
                }
            }
        }

        val uniqueCandidates = linkedMapOf<String, IppEndpointCandidate>()
        candidates.forEach { candidate ->
            val key = normalizeHostToken(candidate.host).lowercase(Locale.US)
            if (key.isNotBlank() && !uniqueCandidates.containsKey(key)) {
                uniqueCandidates[key] = candidate.copy(host = normalizeHostToken(candidate.host))
            }
        }

        return IppEndpointPlan(
            discoveredHost = discoveredHost,
            discoveredResolvedIp = discoveredResolvedIp,
            port = endpoint.port,
            path = endpoint.path,
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            candidates = uniqueCandidates.values.toList(),
            hostnameResolutionFailed = hostnameResolutionFailed,
            hostnameResolutionError = hostnameResolutionError,
            hostnameResolvedIp = hostnameResolvedIp
        )
    }

    private fun createIppBridgeFailureResult(
        operationName: String,
        endpoint: IppEndpointConfig,
        attemptedHost: String,
        classification: String,
        reason: String,
        error: String = "",
        traceRequestId: String = ""
    ): RustNetBridge.IppOperationResult {
        return RustNetBridge.IppOperationResult(
            ok = false,
            operation = operationName,
            traceRequestId = traceRequestId,
            classification = classification,
            reason = reason,
            scheme = "",
            host = attemptedHost,
            port = endpoint.port,
            path = endpoint.path,
            endpointUrl = "",
            printerUri = "",
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            httpStatus = 0,
            ippStatusCode = -1,
            ippStatusText = "",
            requestId = 0,
            tcpReachable = false,
            httpPostCount = 0,
            requestHasCopies = false,
            requestHasMediaSource = false,
            requestHasSides = false,
            requestHasPrintColorMode = false,
            requestHasPrintQuality = false,
            requestHasPrintScaling = false,
            requestHasPageRanges = false,
            requestedCopies = 0,
            copiesSupportedReported = false,
            copiesSupportedValues = "",
            attributes = emptyList(),
            jobId = -1,
            error = error.ifBlank { reason }
        )
    }

    private fun baseIppClassification(endpoint: IppEndpointConfig): String {
        return when {
            endpoint.protocolHint.equals("IPPS", true) -> "ReachableButUnconfirmed"
            endpoint.port == 631 && isStandardIppPath(endpoint.path) -> "StandardIPP"
            else -> "CustomIPP"
        }
    }

    private fun normalizeHostToken(raw: String): String {
        return raw.trim().trimStart('[').trimEnd(']').trimEnd('.')
    }

    private fun normalizeIpToken(raw: String): String {
        return normalizeHostToken(raw).substringBefore('%').takeUnless { it == "0.0.0.0" }.orEmpty()
    }

    /**
     * The IPP job options and the record of what the plan decided about them. The record is for the job
     * row: the plan is the only thing that knows whether the scaling ladder substituted a mode, and the
     * row is written after the send, so it travels back with the options instead of being recomputed.
     */
    private data class IppJobOptionsWithRecord(
        val options: RustNetBridge.IppJobOptions,
        val record: com.mtolba.printerhubpro.printing.IppPlanRecord
    )

    private fun PrintPayload.toIppJobOptions(printer: PrinterDevice): IppJobOptionsWithRecord {
        // Delegates to the single-owner attribute plan (printing/TransportOwnership.kt):
        // copies encoded once via the Rust `copies` attribute; pageRange blank/"All"
        // encodes NO page-ranges attribute, which keeps pre-filtered PDFs single-owner.
        // P-2/P-3 (spec §7,§10): orientation and media type now travel to the IPP
        // engine as well (blank = printer default; mapping lives in the plan builder).
        //
        // 6.3/32.3: the printer's own report goes with the payload. Without it the plan could not tell a
        // keyword the device listed from one it never mentioned, so the check table came back empty and
        // the scaling ladder could never substitute - the user's fit-to-page was sent as auto on every
        // printer and nothing said so.
        // The printer's own scaling keywords AND the app's reading of them, because the ladder needs
        // both to be honest. The reading is what lets a user's "fit" match a printer that said
        // "auto-fit" (the registered IPP word for it), and the raw words are what let the ladder see a
        // printer that reported only "auto" - the one case where it substitutes, and the case the job
        // row now has to say out loud. Neither half is invented: both come from the same report.
        val reportedScalings = (
            com.mtolba.printerhubpro.printing.IppLayoutCapabilities
                .storedScalingKeywords(printer.capabilitiesJson).orEmpty().toSet() +
                com.mtolba.printerhubpro.printing.IppLayoutCapabilities
                    .storedScalings(printer.capabilitiesJson).orEmpty()
            ).takeIf { it.isNotEmpty() }
        val plan = buildIppJobAttributePlan(
            payload = this,
            reportedScalings = reportedScalings,
            reportedKeywords = com.mtolba.printerhubpro.printing
                .reportedPrintKeywordsFrom(printer.capabilitiesJson)
        )
        // Read the store ONCE: two peeks could straddle the TTL purge and send the PIN with an
        // empty hold (or no PIN at all). A secure print whose entry is gone fails closed here.
        val secureEntry = securePrintStore.peek(requestTraceId)
        if (secureEntry == null && securePrintStore.wasRequested(requestTraceId)) {
            // The code stays first so a caller matching on it still matches; the sentence after it is
            // what a person reads. A secure job whose PIN is gone is refused, never sent openly.
            throw IllegalStateException(
                "SECURE_PRINT_CREDENTIALS_LOST: this job was set to wait for a PIN at the printer, " +
                    "but its PIN is no longer available, so the job was not sent. Print it again from " +
                    "the app to enter the PIN."
            )
        }
        // 34.26: the margin, and the paper it needs. A margin with no millimetres for the paper cannot
        // travel (IPP forbids media and media-col together), so it is refused here, by name, before the
        // engine sees the job - and the engine refuses the same case with MARGIN_NEEDS_MEDIA_SIZE.
        // 34.26: the choice is resolved against what this printer advertised before it becomes
        // media-col, through the same rule the app's own print path uses - one rule, two doors.
        //
        // KNOWN GAP, deliberately left for its own change: this door has no decision record of its own,
        // so the engine's sentence about a moved margin has nowhere to be read after the fact yet. It is
        // not a missing argument. This door never asks the engine for a decision at all: the plan's
        // decision is built inside PrintPlanService.build (called from planPrintTarget above), and
        // PrintDecisionEngine.decide is reached in main only from decidePrintTarget and from
        // PrintRecoveryPlanner's remainder jobs - neither of which is this path. Adding a margin
        // argument at decidePrintTarget would change the app's own path and leave this door untouched,
        // which is a fix that looks like the fix. The record for this door has to be built where this
        // plan is built. This
        // door has no moment to ask: the system dialog hands us a number and expects a job, so the
        // engine resolves it here and the sentence travels with the job, where it is visible after the
        // fact instead of absent. A refusal is the printer's own reason, never a code.
        val advertisedMargins = com.mtolba.printerhubpro.printing.Margins
            .stored(printer.capabilitiesJson).values
        val marginChoice = marginHundredthsOfMm?.let {
            com.mtolba.printerhubpro.printing.MarginPolicy.resolveIpp(it, advertisedMargins)
        }
        if (marginChoice != null && marginChoice.refusal.isNotEmpty()) {
            throw IllegalStateException(marginChoice.refusal)
        }
        val marginFields = com.mtolba.printerhubpro.printing.IppMarginFields.of(
            marginHundredthsOfMm = marginHundredthsOfMm,
            paperSizeWire = plan.media,
            paperSize = paperSize.name,
            capabilitiesJson = printer.capabilitiesJson,
            appliedEdges = marginChoice?.appliedEdges.orEmpty(),
            sentence = marginChoice?.sentence.orEmpty(),
            movedEdges = marginChoice?.movedEdges.orEmpty()
        )
        if (marginFields.refusal.isNotEmpty()) throw IllegalStateException(marginFields.refusal)
        val options = RustNetBridge.IppJobOptions(
            media = plan.media,
            mediaSource = plan.mediaSource,
            sides = plan.sides,
            printColorMode = plan.printColorMode,
            printQuality = plan.printQuality,
            printScaling = plan.printScaling,
            pageRange = plan.pageRange,
            orientation = plan.orientation,
            mediaType = plan.mediaType,
            // 34.26: the margin as the four media-col members plus the paper's own millimetres, decided
            // in one place (printing/IppMarginFields) so there is one way to express a margin here.
            marginTop = marginFields.marginTop,
            marginBottom = marginFields.marginBottom,
            marginLeft = marginFields.marginLeft,
            marginRight = marginFields.marginRight,
            mediaWidthMm = marginFields.mediaWidthMm,
            mediaHeightMm = marginFields.mediaHeightMm,
            // 6.19: only a value the printer advertised, and never for one page per side.
            pagesPerSheet = pagesPerSheet,
            // 6.27: the collation word, or none when it could not mean anything on this printer.
            collate = collateWordFor(printer),
            // 34.26.b: the order this job asked for, and the list the printer advertised, so the engine can
            // refuse an order the printer never offered instead of encoding it blind.
            pageDelivery = pageDeliveryWire,
            pageDeliverySupported = com.mtolba.printerhubpro.printing.PageDelivery
                .reported(printer.capabilitiesJson),
            // 34.11: the finishing names the plan checked against the printer's own report. It sends
            // them (matched, or not in the report and noted), and the engine maps each name to its
            // RFC 8011 finishings enum. Empty sends no attribute at all. Whether the job may go at
            // all was decided before this point: the decision engine refuses a finishing the printer
            // reported and does not list.
            finishings = plan.finishings,
            jobPassword = secureEntry?.pin.orEmpty(),
            jobHoldUntil = secureEntry?.holdUntil.orEmpty(),
            // The engine refuses a job that says "secure" and carries no PIN, so the intent has to
            // travel with the job rather than living only in this process's store.
            securePrintRequested = secureEntry != null
        )
        return IppJobOptionsWithRecord(options, plan.recordFor(this, reportedScalings))
    }

    /**
     * 6.27: the collation word this job sends, or "" for none.
     *
     * One copy has nothing to collate, so it sends no attribute whatever the setting says. With more
     * than one copy the user's choice travels only when the printer itself reported
     * multiple-document-handling with the collated keyword - a printer that stayed silent gets nothing,
     * because the wrong word here changes how the copies come out and a guess is how the person ends up
     * with 1,1,1,2,2,2. A printer that listed the attribute without that keyword gets no word either,
     * for the same reason: the job still prints, in whatever order the device produces, and the setup
     * screen says so before the person sends it.
     */
    private fun PrintPayload.collateWordFor(printer: PrinterDevice): String {
        if (copies <= 1) return ""
        val advertised = com.mtolba.printerhubpro.printing.IppLayoutCapabilities
            .storedCollationSupported(printer.capabilitiesJson) == true
        if (!advertised) return ""
        return if (collate) "collated" else "uncollated"
    }

    private fun isLiteralIpAddress(raw: String): Boolean {
        val token = normalizeHostToken(raw)
        if (token.isBlank()) return false
        // 51.73: this used to be a character test - strict IPv4, then "contains a colon", then every
        // character in 0-9a-fA-F:. - which accepted "::::", "1::2::3", "12345::", nine groups and a MAC
        // as addresses, and refused "fe80::1%wlan0", a real link-local address with its zone. IpLiteral
        // is the parser both this predicate and HostShape.urlHost now ask, so a host that is not an
        // address cannot be recorded, probed or requested as one.
        return IpLiteral.isHostLiteral(token)
    }

    private fun isStandardIppPath(path: String): Boolean {
        val token = path.trim().ifBlank { "/" }.lowercase(Locale.US)
        return token == "/" ||
            token == "/ipp/print" ||
            token == "/ipp/printer" ||
            token == "/printers" ||
            token == "/printers/"
    }

    private fun guessMimeType(name: String, bytes: ByteArray): String {
        if (bytes.size >= 4 &&
            bytes[0] == 0x25.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x44.toByte() &&
            bytes[3] == 0x46.toByte()
        ) {
            return "application/pdf"
        }
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            return "image/png"
        }
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return "image/jpeg"
        }
        val lower = name.trim().lowercase(Locale.US)
        return when {
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".txt") -> "text/plain"
            lower.endsWith(".ps") -> "application/postscript"
            else -> "application/octet-stream"
        }
    }

    private data class PreparedSelection(
        val preparedFile: PreparedPrintFile,
        val normalizedPageRange: String,
        val cleanupTemp: File? = null
    )

    private fun buildPreparedSelectionForSubmit(file: File, requestedRange: String): PreparedSelection {
        val base = PreparedPrintFile(
            displayName = file.name,
            mimeType = guessMimeType(file.name, byteArrayOf()),
            sizeBytes = file.length(),
            tempFile = file,
            pageCount = null
        )
        val normalized = requestedRange.trim().ifBlank { "All" }
        if (normalized.equals("all", true) || normalized.equals("الكل", true) || normalized == "*") {
            return PreparedSelection(base, "All")
        }
        val isPdf = base.mimeType.contains("pdf", true)
        if (!isPdf) {
            throw IllegalArgumentException("Page range is supported for PDF files only in web submission path.")
        }
        val pageCount = readPdfPageCount(file)
        if (pageCount <= 0) {
            throw IllegalStateException("Unable to inspect PDF pages for page-range selection.")
        }
        val parsed = PrintDocumentHelper.parsePageRange(normalized, pageCount)
        parsed.error?.let { throw IllegalArgumentException(it) }
        val normalizedRange = PrintDocumentHelper.compressPagesToRange(parsed.pages, pageCount).ifBlank { "All" }
        if (normalizedRange.equals("All", true)) {
            return PreparedSelection(base.copy(pageCount = pageCount), "All")
        }
        val filtered = PrintDocumentHelper.createFilteredPdfFileFromFile(
            context = context,
            sourceFile = file,
            selectedPages = parsed.pages,
            displayName = file.name
        ) ?: throw IllegalStateException("Failed to materialize selected PDF pages for web submission.")
        val cleanup = filtered.tempFile?.takeIf { it.absolutePath != file.absolutePath }
        return PreparedSelection(
            preparedFile = filtered,
            normalizedPageRange = normalizedRange,
            cleanupTemp = cleanup
        )
    }

    private fun readPdfPageCount(file: File): Int {
        if (!file.exists() || !file.isFile) return 0
        val descriptor = runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }.getOrNull() ?: return 0
        descriptor.use { pfd ->
            return runCatching {
                PdfRenderer(pfd).use { renderer -> renderer.pageCount.coerceAtLeast(0) }
            }.getOrDefault(0)
        }
    }

    private fun resolveQuickPrinter(printers: List<PrinterDevice>, settings: AppSettings): PrinterDevice? {
        return printers.firstOrNull { it.id == settings.lastPrinterId }
            ?: printers.firstOrNull { it.isDefault }
            ?: printers.firstOrNull { it.isFavorite }
            ?: printers.firstOrNull()
    }

    private fun extractBluetoothAddress(printer: PrinterDevice): String {
        val raw = listOf(printer.connectionAddress, printer.ip, printer.hostName, printer.notes).joinToString(" ")
        val regex = Regex("([0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2})")
        return regex.find(raw)?.groupValues?.getOrNull(1) ?: error("Bluetooth address is missing for printer ${printer.customName.ifBlank { printer.name }}")
    }

    private fun isUsbPrinter(printer: PrinterDevice): Boolean = printer.isUsbConnected()

    private fun extractUsbTarget(printer: PrinterDevice): UsbTarget? {
        val raw = listOf(printer.connectionAddress, printer.notes, printer.lastStatusDetails).joinToString(" ")
        val match = Regex("usb:(\\d+):(\\d+):(\\d+)").find(raw) ?: return null
        return UsbTarget(
            vendorId = match.groupValues[1].toIntOrNull() ?: return null,
            productId = match.groupValues[2].toIntOrNull() ?: return null,
            deviceId = match.groupValues[3].toIntOrNull()
        )
    }

    private data class UsbTarget(
        val vendorId: Int,
        val productId: Int,
        val deviceId: Int?
    )

    private fun guessFileName(uri: Uri, index: Int): String {
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "file_${index + 1}"
    }

    /**
     * The pages this prepared file really has, or 0 when the total cannot be known.
     *
     * The prepared file's own count is the truth when it has one; otherwise the PDF reader counts the
     * pages. An image is one sheet, which is a fact rather than a guess. Anything else is 0, the app's
     * word for "not known" - never a number derived from scanning the bytes for "/Type /Page", which
     * returns 0 for every PDF whose page tree sits in an object stream and then had to be coerced to 1.
     */
    private fun pageCountOf(file: PreparedPrintFile): Int {
        file.pageCount?.takeIf { it > 0 }?.let { return it }
        if (file.mimeType.contains("pdf", true)) {
            return file.tempFile?.let { readPdfPageCount(it) } ?: 0
        }
        return if (file.mimeType.startsWith("image/")) 1 else 0
    }

    /** The same rule for a document that arrived as a Uri and was never written to a file we keep. */
    private fun pageCountOf(uri: Uri, mimeType: String): Int {
        if (mimeType.contains("pdf", true)) return readPdfPageCount(uri)
        return if (mimeType.startsWith("image/")) 1 else 0
    }

    private fun readPdfPageCount(uri: Uri): Int {
        val descriptor = runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return 0
        descriptor.use { pfd ->
            return runCatching {
                PdfRenderer(pfd).use { renderer -> renderer.pageCount.coerceAtLeast(0) }
            }.getOrDefault(0)
        }
    }

    private fun deriveStatus(pingOk: Boolean, responseMs: Long, ports: String): String {
        return when {
            pingOk || ports.isNotBlank() -> {
                if (responseMs > 1500) PrinterOnlineState.DEGRADED.name else PrinterOnlineState.ONLINE.name
            }
            else -> PrinterOnlineState.NOT_REPORTED.name
        }
    }

    private fun deriveServiceSummary(openPorts: List<Int>): String {
        return when {
            openPorts.containsAll(listOf(9100, 631)) -> "Print + IPP"
            9100 in openPorts -> "Print only"
            631 in openPorts -> "IPP print"
            515 in openPorts -> "LPD print"
            80 in openPorts || 443 in openPorts -> "Web only"
            else -> "Unknown device"
        }
    }

    private fun deriveDeviceKind(printer: PrinterDevice): String {
        val hasPrint = printer.rawSupported || printer.ippSupported || printer.lpdSupported
        val hasWeb = printer.webSupported
        val text = listOf(printer.brandHint, printer.modelHint, printer.capabilitiesJson, printer.webTitle, printer.webServer).joinToString(" ")
        return when {
            hasPrint && hasWeb && text.contains("scan", true) -> "Multi-function printer"
            hasPrint && hasWeb -> "Network printer"
            hasPrint -> "Print only"
            hasWeb -> "Web only"
            else -> PrinterNetworkTools.NO_CONFIRMED_PROTOCOL_LABEL
        }
    }

    private fun deriveConnectionType(printer: PrinterDevice): String {
        val text = listOf(printer.mdnsName, printer.hostName, printer.brandHint, printer.modelHint, printer.capabilitiesJson).joinToString(" ")
        return when {
            text.contains("wifi", true) || text.contains("wireless", true) || text.contains("wlan", true) -> "Wi-Fi"
            printer.mdnsName.isNotBlank() || printer.hostName.isNotBlank() -> "Ethernet"
            else -> "Manual"
        }
    }

    private fun deriveVendorProfile(printer: PrinterDevice): String {
        val text = listOf(printer.brandHint, printer.modelHint, printer.capabilitiesJson).joinToString(" ")
        return when {
            text.contains("HP", true) -> "HP Network Printer"
            text.contains("Brother", true) -> "Brother Office Printer"
            text.contains("Canon", true) -> "Canon Color Printer"
            text.contains("Samsung", true) -> "Samsung Legacy Printer"
            else -> "Generic Network Printer"
        }
    }

    private fun buildCompatibilityNotes(printer: PrinterDevice): String {
        return when {
            printer.ippSupported && printer.rawSupported -> "Use IPP first, with RAW as fallback."
            printer.rawSupported -> "Direct RAW printing is supported and usually reliable on this device."
            printer.lpdSupported -> "Use LPD only when RAW/IPP are unavailable."
            else -> "Printer profile saved, but print protocol support still needs confirmation."
        }
    }

    private fun buildSmartRecommendation(printer: PrinterDevice): String {
        return when {
            printer.ippSupported && printer.responseTimeMs > 1200 && printer.rawSupported -> "Prefer RAW when IPP on port 631 is slow."
            printer.ippSupported -> "Start with IPP, then try RAW if needed."
            printer.rawSupported -> "RAW is likely the best fit for this printer."
            printer.lpdSupported -> "Try LPD for older/legacy printers."
            else -> "Run capability verification before printing."
        }
    }

    private fun updateRecentJson(current: String, value: String): String {
        val arr = runCatching { JSONArray(current) }.getOrElse { JSONArray() }
        val items = mutableListOf<String>()
        items += value
        for (i in 0 until arr.length()) {
            arr.optString(i).takeIf { it.isNotBlank() && it != value }?.let { items += it }
        }
        return JSONArray(items.take(10)).toString()
    }

    private fun String.csv() = "\"${replace("\"", "\"\"")}\""

    /**
     * Builds the print payload from the printer's stored preset defaults and re-validates
     * it against the reported capabilities (spec §7) via [PresetValidator].
     *
     * - ADJUSTED: each correction is logged to the pipeline and the adjusted fields are used.
     * - INVALID (corrupt/blank stored preset field): fails with the Arabic reason when
     *   [failOnInvalidPreset] is true (normal submission path, which is run inside a
     *   runCatching guard); auxiliary paths (test page, quick text, reprint) keep the
     *   legacy safe* coercion to avoid unguarded throws, and the invalidity is logged.
     */
    private fun PrinterDevice.buildPayload(
        copies: Int = defaultCopies,
        submissionId: String = "",
        failOnInvalidPreset: Boolean = false
    ): PrintPayload {
        val base = PrintPayload(
            protocol = safeProtocol(defaultProtocol),
            paperSource = safePaperSource(defaultPaperSource),
            copies = copies.coerceAtLeast(1),
            orientation = safeOrientation(defaultOrientation),
            // The device's stored default is a setting the user made, so it travels as one.
            orientationWire = safeOrientation(defaultOrientation).name,
            paperSize = safePaperSize(defaultPaperSize),
            quality = safeQuality(defaultQuality),
            colorMode = safeColorMode(defaultColorMode),
            duplexMode = safeDuplexMode(defaultDuplexMode),
            margins = defaultMargins
        )
        val validation = PresetValidator.validate(
            protocol = defaultProtocol,
            paperSource = defaultPaperSource,
            paperSize = defaultPaperSize,
            quality = defaultQuality,
            colorMode = defaultColorMode,
            duplexMode = defaultDuplexMode,
            margins = defaultMargins,
            supportedPaperSources = supportedPaperSources,
            supportedPaperSizes = supportedPaperSizes,
            supportedColorModes = supportedColorModes,
            supportedDuplexModes = supportedDuplexModes
        )
        val logId = submissionId.ifBlank { nextSubmissionId("PRESET") }
        return when (validation.result) {
            PresetValidationResult.VALID -> base
            PresetValidationResult.ADJUSTED -> {
                validation.adjustments.forEach { adjustment ->
                    logPipeline(
                        logId,
                        "preset adjusted field=${adjustment.field} from=${adjustment.from} to=${adjustment.to} reason=${adjustment.reason}"
                    )
                }
                base.copy(
                    paperSource = validation.resolved.paperSource,
                    paperSize = validation.resolved.paperSize,
                    colorMode = validation.resolved.colorMode,
                    duplexMode = validation.resolved.duplexMode,
                    presetAdjustments = validation.adjustments
                )
            }
            PresetValidationResult.INVALID -> {
                val reasonText = validation.reasons.joinToString("؛ ")
                if (failOnInvalidPreset) {
                    logPipeline(logId, "preset rejected reason=$reasonText")
                    throw IllegalStateException(reasonText)
                }
                logPipeline(logId, "preset invalid fallback reason=$reasonText")
                base
            }
        }
    }

    /**
     * S-2 (spec §22): shared serialization for every printer export. Secrets are
     * ALWAYS redacted (row 20.3): [includeSecrets] no longer emits a credential in the
     * clear under any setting, and the stored `enc:v1:` ciphertext is bound to this
     * device's KeyStore key, so exporting it would be dead data after a restore elsewhere
     * anyway. A backup therefore cannot restore a password; the user re-enters it once. The
     * flag stays in the signature so existing callers keep compiling.
     */
    private fun PrinterDevice.toJson(includeSecrets: Boolean): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("name", name)
            put("ip", ip)
            put("customName", customName)
            put("category", category)
            put("tag", tag)
            put("connectionType", connectionType)
            put("status", status)
            put("deviceKind", deviceKind)
            put("kindOverride", kindOverride)
            put("kindOverrideAt", kindOverrideAt)
            put("serviceSummary", serviceSummary)
            put("notes", notes)
            put("brandHint", brandHint)
            put("modelHint", modelHint)
            put("modelHintInferred", modelHintInferred)
            put("rawSupported", rawSupported)
            put("ippSupported", ippSupported)
            put("lpdSupported", lpdSupported)
            put("webSupported", webSupported)
            put("snmpSupported", snmpSupported)
            put("rawPort", rawPort)
            put("ippPort", ippPort)
            put("lpdPort", lpdPort)
            put("webPort", webPort)
            put("webUrl", webUrl)
            put("ippUrl", ippUrl)
            put("endpointHost", endpointHost)
            put("endpointPort", endpointPort)
            put("endpointPath", endpointPath)
            put("endpointServiceType", endpointServiceType)
            put("endpointProtocolGuess", endpointProtocolGuess)
            put("endpointReachability", endpointReachability)
            put("endpointClassification", endpointClassification)
            put("endpointReason", endpointReason)
            put("endpointTxtRecords", endpointTxtRecords)
            put("reachabilityTruth", reachabilityTruth)
            put("onlineTruth", onlineTruth)
            put("consumablesTruth", consumablesTruth)
            put("trayTruth", trayTruth)
            put("paperTruth", paperTruth)
            put("errorTruth", errorTruth)
            put("capabilityTruth", capabilityTruth)
            put("diagnosticsJson", diagnosticsJson)
            put("jobTrackingJson", jobTrackingJson)
            put("mdnsName", mdnsName)
            put("hostName", hostName)
            put("locationHint", locationHint)
            put("serialHint", serialHint)
            put("macHint", macHint)
            put("webTitle", webTitle)
            put("webServer", webServer)
            put("presetName", presetName)
            put("capabilitiesJson", capabilitiesJson)
            put("supportedPaperSources", supportedPaperSources)
            put("supportedPaperSizes", supportedPaperSizes)
            put("supportedQualities", supportedQualities)
            put("supportedColorModes", supportedColorModes)
            put("supportedDuplexModes", supportedDuplexModes)
            put("supportedResolutions", supportedResolutions)
            put("supportedMediaTypes", supportedMediaTypes)
            put("vendorProfile", vendorProfile)
            put("modelProfileKey", modelProfileKey)
            put("catalogModelName", catalogModelName)
            put("catalogImageUrl", catalogImageUrl)
            put("catalogProductUrl", catalogProductUrl)
            put("catalogDriverUrl", catalogDriverUrl)
            put("catalogSource", catalogSource)
            put("catalogResolvedAt", catalogResolvedAt)
            put("deviceImageHint", deviceImageHint)
            put("discoveryChannels", discoveryChannels)
            put("connectionAddress", connectionAddress)
            put("compatibilityNotes", compatibilityNotes)
            put("smartRecommendation", smartRecommendation)
            put("tonerStatus", tonerStatus)
            put("paperStatus", paperStatus)
            put("trayStatusJson", trayStatusJson)
            put("inkLevelsJson", inkLevelsJson)
            put("isFavorite", isFavorite)
            put("isDefault", isDefault)
            put("ignored", ignored)
            if (groupKeys.isNotEmpty()) put("groupKeys", groupKeys)
            put("authRequired", authRequired)
            put("authUser", authUser)
            // Row 20.3: even the explicit opt-in does not write a credential in the clear.
            // A restore therefore cannot bring a password back; the user re-enters it once.
            put("authPassword", "")
            put("sensitiveLocked", sensitiveLocked)
            put("defaultProtocol", defaultProtocol)
            put("defaultPaperSource", defaultPaperSource)
            put("defaultCopies", defaultCopies)
            put("defaultOrientation", defaultOrientation)
            put("defaultPaperSize", defaultPaperSize)
            put("defaultQuality", defaultQuality)
            put("defaultColorMode", defaultColorMode)
            put("defaultDuplexMode", defaultDuplexMode)
            put("defaultMargins", defaultMargins)
            put("lastSeen", lastSeen)
            put("lastSuccessAt", lastSuccessAt)
            put("lastCapabilitiesSync", lastCapabilitiesSync)
            put("lastPingOk", lastPingOk)
            put("lastOpenPorts", lastOpenPorts)
            put("responseTimeMs", responseTimeMs)
            put("healthSummary", healthSummary)
            put("lastStatusDetails", lastStatusDetails)
        }
    }

    private fun PrintJob.toJson(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("printerId", printerId)
            put("printerName", printerName)
            put("printerIp", printerIp)
            put("documentName", documentName)
            put("protocolUsed", protocolUsed)
            put("transport", transport)
            put("createdAt", createdAt)
            put("status", status)
            put("lifecycleState", lifecycleState)
            put("progressPercent", progressPercent)
            put("truthfulEstimate", truthfulEstimate)
            put("submittedAt", submittedAt)
            put("completedAt", completedAt)
            put("statusSource", statusSource)
            put("traceId", traceId)
            put("submissionKey", submissionKey)
            put("message", message)
            put("fileType", fileType)
            put("copies", copies)
            put("durationMs", durationMs)
            put("fileSizeBytes", fileSizeBytes)
            put("pageCount", pageCount)
            put("presetName", presetName)
            put("retried", retried)
            put("diagnosticLog", diagnosticLog)
            put("pageRange", pageRange)
            put("scalingMode", scalingMode)
            put("targetGroup", targetGroup)
            // Spec 11.2: written only when known, so an older reader and an older file both stay valid.
            paperSize?.let { put("paperSize", it) }
            colorMode?.let { put("colorMode", it) }
            duplex?.let { put("duplex", it) }
            ippJobId?.let { put("ippJobId", it) }
            confirmedPages?.let { put("confirmedPages", it) }
            orientation?.let { put("orientation", it) }
            quality?.let { put("quality", it) }
            margins?.let { put("margins", it) }
            paperSource?.let { put("paperSource", it) }
            mediaType?.let { put("mediaType", it) }
            presetAdjustmentsJson?.let { put("presetAdjustmentsJson", it) }
        }
    }

    /** Row 20.3: one filter, one list. Keys SecretSettings marks secret never reach a file. */
    private fun AppSettings.toExportJson(): JSONObject {
        val source = toJson()
        val entries = linkedMapOf<String, Any?>()
        source.keys().forEach { key -> entries[key] = source.opt(key) }
        val filtered = SecretSettings.filterExport(entries)
        return JSONObject().apply { filtered.forEach { (key, value) -> put(key, value) } }
    }

    private fun AppSettings.toJson(): JSONObject {
        return JSONObject().apply {
            put("darkMode", darkMode)
            put("themeMode", themeMode)
            put("defaultSubnet", defaultSubnet)
            put("scanStart", scanStart)
            put("scanEnd", scanEnd)
            put("timeoutMs", timeoutMs)
            put("jobRetentionDays", jobRetentionDays)
            put("lanDiscoveryEnabled", lanDiscoveryEnabled)
            put("mdnsEnabled", mdnsEnabled)
            put("wifiDirectEnabled", wifiDirectEnabled)
            put("bluetoothDiscoveryEnabled", bluetoothDiscoveryEnabled)
            put("nfcDiscoveryEnabled", nfcDiscoveryEnabled)
            put("usbDiscoveryEnabled", usbDiscoveryEnabled)
            put("snmpEnabled", snmpEnabled)
            put("snmpCommunity", snmpCommunity)
            put("snmpV3User", snmpV3User)
            put("snmpV3Auth", snmpV3Auth)
            put("snmpV3AuthPass", snmpV3AuthPass)
            put("vendorFallbackEnabled", vendorFallbackEnabled)
            put("advancedWebFingerprint", advancedWebFingerprint)
            put("suggestionsEnabled", suggestionsEnabled)
            put("useLastSettings", useLastSettings)
            put("saveRecentFiles", saveRecentFiles)
            put("preferredVendorFilter", preferredVendorFilter)
            put("securityLockEnabled", securityLockEnabled)
            put("privacyLogEnabled", privacyLogEnabled)
            put("foregroundFriendlyTasks", foregroundFriendlyTasks)
            put("previewBeforePrint", previewBeforePrint)
            put("localWebServiceEnabled", localWebServiceEnabled)
            put("localWebServicePort", localWebServicePort)
            put("localWebServicePairingRequired", localWebServicePairingRequired)
            put("aiEnabled", aiEnabled)
            put("aiProviderId", aiProviderId)
            put("aiTimeoutMs", aiTimeoutMs)
            put("aiRetryCount", aiRetryCount)
            put("aiAllowRawDocumentContent", aiAllowRawDocumentContent)
            put("pdfPresetName", pdfPresetName)
            put("imagePresetName", imagePresetName)
            put("textPresetName", textPresetName)
            put("recentFilesJson", recentFilesJson)
            put("recentSettingsJson", recentSettingsJson)
            put("lastPrinterId", lastPrinterId)
            put("lastProtocol", lastProtocol)
            put("lastPaperSource", lastPaperSource)
            put("quickTextTemplate", quickTextTemplate)
            put("lastJobPrinterId", lastJobPrinterId)
            put("lastJobProtocol", lastJobProtocol)
            put("lastJobType", lastJobType)
            put("lastJobDocumentName", lastJobDocumentName)
            put("lastJobFilePath", lastJobFilePath)
        }
    }

    private fun JSONObject.toPrinter(): PrinterDevice {
        // §51.29: a restored row carries a verdict when its own stored evidence supports one.
        return PrinterDevice(
            id = optString("id").ifBlank { UUID.randomUUID().toString() },
            name = optString("name", "Network Printer"),
            ip = optString("ip", "0.0.0.0"),
            customName = optString("customName", ""),
            category = optString("category", "General"),
            tag = optString("tag", ""),
            connectionType = optString("connectionType", "Manual"),
            status = optString("status", "UNKNOWN"),
            deviceKind = optString("deviceKind", PrinterNetworkTools.NO_CONFIRMED_PROTOCOL_LABEL),
            kindOverride = optString("kindOverride", ""),
            kindOverrideAt = optLong("kindOverrideAt", 0L),
            serviceSummary = optString("serviceSummary", ""),
            notes = optString("notes", ""),
            brandHint = optString("brandHint", ""),
            modelHint = optString("modelHint", ""),
            modelHintInferred = optString("modelHintInferred", ""),
            rawSupported = optBoolean("rawSupported", false),
            ippSupported = optBoolean("ippSupported", false),
            lpdSupported = optBoolean("lpdSupported", false),
            webSupported = optBoolean("webSupported", false),
            snmpSupported = optBoolean("snmpSupported", false),
            rawPort = optInt("rawPort", 9100),
            ippPort = optInt("ippPort", 631),
            lpdPort = optInt("lpdPort", 515),
            webPort = optInt("webPort", 80),
            webUrl = optString("webUrl", ""),
            ippUrl = optString("ippUrl", ""),
            endpointHost = optString("endpointHost", ""),
            endpointPort = optInt("endpointPort", 0),
            endpointPath = optString("endpointPath", ""),
            endpointServiceType = optString("endpointServiceType", ""),
            endpointProtocolGuess = optString("endpointProtocolGuess", ""),
            endpointReachability = optString("endpointReachability", "Unknown"),
            endpointClassification = optString("endpointClassification", "Unknown"),
            endpointReason = optString("endpointReason", ""),
            endpointTxtRecords = optString("endpointTxtRecords", ""),
            reachabilityTruth = optString("reachabilityTruth", "UNKNOWN"),
            onlineTruth = optString("onlineTruth", "UNKNOWN"),
            consumablesTruth = optString("consumablesTruth", "NOT_REPORTED"),
            trayTruth = optString("trayTruth", "NOT_REPORTED"),
            paperTruth = optString("paperTruth", "NOT_REPORTED"),
            errorTruth = optString("errorTruth", "NOT_REPORTED"),
            capabilityTruth = optString("capabilityTruth", "UNKNOWN"),
            diagnosticsJson = optString("diagnosticsJson", "{}"),
            jobTrackingJson = optString("jobTrackingJson", "{}"),
            mdnsName = optString("mdnsName", ""),
            hostName = optString("hostName", ""),
            locationHint = optString("locationHint", ""),
            serialHint = optString("serialHint", ""),
            macHint = optString("macHint", ""),
            webTitle = optString("webTitle", ""),
            webServer = optString("webServer", ""),
            presetName = optString("presetName", "Custom"),
            capabilitiesJson = optString("capabilitiesJson", ""),
            supportedPaperSources = optString("supportedPaperSources", ""),
            supportedPaperSizes = optString("supportedPaperSizes", ""),
            supportedQualities = optString("supportedQualities", ""),
            supportedColorModes = optString("supportedColorModes", ""),
            supportedDuplexModes = optString("supportedDuplexModes", ""),
            supportedResolutions = optString("supportedResolutions", ""),
            supportedMediaTypes = optString("supportedMediaTypes", ""),
            vendorProfile = optString("vendorProfile", "Generic"),
            modelProfileKey = optString("modelProfileKey", ""),
            catalogModelName = optString("catalogModelName", ""),
            catalogImageUrl = optString("catalogImageUrl", ""),
            catalogProductUrl = optString("catalogProductUrl", ""),
            catalogDriverUrl = optString("catalogDriverUrl", ""),
            catalogSource = optString("catalogSource", "UNRESOLVED"),
            catalogResolvedAt = optLong("catalogResolvedAt", 0L),
            deviceImageHint = optString("deviceImageHint", ""),
            discoveryChannels = optString("discoveryChannels", "LAN"),
            connectionAddress = optString("connectionAddress", ""),
            compatibilityNotes = optString("compatibilityNotes", ""),
            smartRecommendation = optString("smartRecommendation", ""),
            tonerStatus = optString("tonerStatus", "Unknown"),
            paperStatus = optString("paperStatus", "Unknown"),
            trayStatusJson = optString("trayStatusJson", "[]"),
            inkLevelsJson = optString("inkLevelsJson", "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":-1}"),
            isFavorite = optBoolean("isFavorite", false),
            isDefault = optBoolean("isDefault", false),
            ignored = optBoolean("ignored", false),
            groupKeys = optString("groupKeys", ""),
            authRequired = optBoolean("authRequired", false),
            authUser = optString("authUser", ""),
            authPassword = optString("authPassword", ""),
            sensitiveLocked = optBoolean("sensitiveLocked", false),
            defaultProtocol = optString("defaultProtocol", PrinterProtocol.AUTO.name),
            defaultPaperSource = optString("defaultPaperSource", PaperSource.AUTO.name),
            defaultCopies = optInt("defaultCopies", 1),
            defaultOrientation = optString("defaultOrientation", PageOrientation.PORTRAIT.name),
            defaultPaperSize = optString("defaultPaperSize", PaperSize.UNKNOWN.name),
            defaultQuality = optString("defaultQuality", PrintQuality.UNKNOWN.name),
            defaultColorMode = optString("defaultColorMode", ColorMode.AUTO.name),
            defaultDuplexMode = optString("defaultDuplexMode", DuplexMode.AUTO.name),
            defaultMargins = optString("defaultMargins", "Normal"),
            lastSeen = optLong("lastSeen", System.currentTimeMillis()),
            lastSuccessAt = optLong("lastSuccessAt", 0),
            lastCapabilitiesSync = optLong("lastCapabilitiesSync", 0),
            lastPingOk = optBoolean("lastPingOk", false),
            lastOpenPorts = optString("lastOpenPorts", ""),
            responseTimeMs = optLong("responseTimeMs", 0),
            healthSummary = optString("healthSummary", "Unknown"),
            lastStatusDetails = optString("lastStatusDetails", "")
        ).withStoredVerdictIfMissing()
    }

    private fun JSONObject.toJob(): PrintJob {
        return PrintJob(
            id = optString("id").ifBlank { UUID.randomUUID().toString() },
            printerId = optString("printerId").ifBlank { null },
            printerName = optString("printerName", "Unknown Printer"),
            printerIp = optString("printerIp", "0.0.0.0"),
            documentName = optString("documentName", "Untitled"),
            protocolUsed = optString("protocolUsed", PrinterProtocol.AUTO.name),
            transport = optString("transport").takeIf { it.isNotBlank() },
            createdAt = optLong("createdAt", System.currentTimeMillis()),
            status = optString("status", JobStatus.PENDING.name),
            lifecycleState = optString("lifecycleState", optString("status", JobStatus.PENDING.name)),
            progressPercent = optInt("progressPercent", -1),
            truthfulEstimate = optBoolean("truthfulEstimate", false),
            submittedAt = optLong("submittedAt", 0),
            completedAt = optLong("completedAt", 0),
            statusSource = optString("statusSource", ""),
            traceId = optString("traceId", ""),
            submissionKey = optString("submissionKey", ""),
            message = optString("message", ""),
            fileType = optString("fileType", ""),
            copies = optInt("copies", 1),
            durationMs = optLong("durationMs", 0),
            fileSizeBytes = optLong("fileSizeBytes", 0),
            pageCount = optInt("pageCount", 0),
            presetName = optString("presetName", ""),
            retried = optBoolean("retried", false),
            diagnosticLog = optString("diagnosticLog", ""),
            pageRange = optString("pageRange", "All"),
            // Row 20.1: blank means nobody chose; see payloadFromJson above.
            scalingMode = optString("scalingMode"),
            targetGroup = optString("targetGroup", "فردي"),
            paperSize = if (has("paperSize")) optString("paperSize").ifBlank { null } else null,
            colorMode = if (has("colorMode")) optString("colorMode").ifBlank { null } else null,
            duplex = if (has("duplex") && !isNull("duplex")) optBoolean("duplex") else null,
            ippJobId = if (has("ippJobId") && !isNull("ippJobId")) optInt("ippJobId") else null,
            confirmedPages = if (has("confirmedPages") && !isNull("confirmedPages")) optInt("confirmedPages") else null,
            orientation = if (has("orientation")) optString("orientation").ifBlank { null } else null,
            quality = if (has("quality")) optString("quality").ifBlank { null } else null,
            margins = if (has("margins")) optString("margins").ifBlank { null } else null,
            paperSource = if (has("paperSource")) optString("paperSource").ifBlank { null } else null,
            mediaType = if (has("mediaType")) optString("mediaType").ifBlank { null } else null,
            presetAdjustmentsJson = if (has("presetAdjustmentsJson")) optString("presetAdjustmentsJson").ifBlank { null } else null
        )
    }

    private fun JSONObject.toSettings(): AppSettings {
        return AppSettings(
            darkMode = optBoolean("darkMode", false),
            themeMode = com.mtolba.printerhubpro.data.ThemeModeSetting.stored(
                if (has("themeMode")) optString("themeMode") else null,
                optBoolean("darkMode", false)
            ),
            // Blank, not "192.168.1": an unset subnet is derived from the live network by the engine.
            defaultSubnet = optString("defaultSubnet", ""),
            scanStart = optInt("scanStart", 1),
            scanEnd = optInt("scanEnd", 254),
            timeoutMs = optInt("timeoutMs", 350),
            // Absent in a file made before this field existed: keep everything, never prune.
            jobRetentionDays = JobRetentionRules.repaired(if (has("jobRetentionDays")) optInt("jobRetentionDays") else null),
            lanDiscoveryEnabled = optBoolean("lanDiscoveryEnabled", true),
            mdnsEnabled = optBoolean("mdnsEnabled", true),
            wifiDirectEnabled = optBoolean("wifiDirectEnabled", false),
            bluetoothDiscoveryEnabled = optBoolean("bluetoothDiscoveryEnabled", false),
            nfcDiscoveryEnabled = optBoolean("nfcDiscoveryEnabled", false),
            usbDiscoveryEnabled = optBoolean("usbDiscoveryEnabled", false),
            snmpEnabled = optBoolean("snmpEnabled", false),
            snmpCommunity = optString("snmpCommunity", "public"),
            snmpV3User = optString("snmpV3User", ""),
            snmpV3Auth = optString("snmpV3Auth", "NONE"),
            snmpV3AuthPass = optString("snmpV3Auth", ""),
            vendorFallbackEnabled = optBoolean("vendorFallbackEnabled", true),
            advancedWebFingerprint = optBoolean("advancedWebFingerprint", true),
            suggestionsEnabled = optBoolean("suggestionsEnabled", true),
            useLastSettings = optBoolean("useLastSettings", true),
            saveRecentFiles = optBoolean("saveRecentFiles", true),
            preferredVendorFilter = optString("preferredVendorFilter", "الكل"),
            securityLockEnabled = optBoolean("securityLockEnabled", false),
            privacyLogEnabled = optBoolean("privacyLogEnabled", true),
            foregroundFriendlyTasks = optBoolean("foregroundFriendlyTasks", true),
            previewBeforePrint = optBoolean("previewBeforePrint", true),
            localWebServiceEnabled = optBoolean("localWebServiceEnabled", false),
            localWebServicePort = optInt("localWebServicePort", 18737),
            localWebServicePairingRequired = optBoolean("localWebServicePairingRequired", true),
            aiEnabled = optBoolean("aiEnabled", false),
            aiProviderId = optString("aiProviderId", ""),
            aiTimeoutMs = optInt("aiTimeoutMs", 7000),
            aiRetryCount = optInt("aiRetryCount", 1),
            aiAllowRawDocumentContent = optBoolean("aiAllowRawDocumentContent", false),
            pdfPresetName = optString("pdfPresetName", "مسودة مكتبية"),
            imagePresetName = optString("imagePresetName", "صورة"),
            textPresetName = optString("textPresetName", "أبيض وأسود"),
            recentFilesJson = optString("recentFilesJson", "[]"),
            recentSettingsJson = optString("recentSettingsJson", "[]"),
            lastPrinterId = optString("lastPrinterId").ifBlank { null },
            lastProtocol = optString("lastProtocol", PrinterProtocol.AUTO.name),
            lastPaperSource = optString("lastPaperSource", PaperSource.AUTO.name),
            quickTextTemplate = optString("quickTextTemplate", "TolbaPrint print test"),
            lastJobPrinterId = optString("lastJobPrinterId").ifBlank { null },
            lastJobProtocol = optString("lastJobProtocol").ifBlank { null },
            lastJobType = optString("lastJobType").ifBlank { null },
            lastJobDocumentName = optString("lastJobDocumentName").ifBlank { null },
            lastJobFilePath = optString("lastJobFilePath").ifBlank { null }
        )
    }
}

/**
 * What a printer reported about a print PIN, as the UI needs it: a state, the
 * printer's own maximum PIN length (0 when it never said), and whether it takes
 * a hold token. Produced by [PrinterRepository.securePrintOffer]; the UI shows
 * the PIN field only for SUPPORTED with a positive length.
 */
data class SecurePrintOffer(
    val state: String,
    val maxPinLength: Int,
    val holdSupported: Boolean?
) {
    companion object {
        /** The printer was not asked, could not be reached, or did not answer. */
        fun unknown() = SecurePrintOffer("UNKNOWN", 0, null)
    }
}

/**
 * Holds the one [PrintJobQueue] for the process. See [PrinterRepository]'s `printJobQueue`: the queue
 * cannot be an instance field because the repository is constructed in four places and the health
 * report has to see the jobs the print path enqueued.
 */
internal object PrintJobQueueHolder {
    val queue = PrintJobQueue(scheduler = com.mtolba.printerhubpro.printing.QueueRuntime.scheduler)

    /**
     * The snapshot the last health report was taken over. It lives here, with the queue, because a
     * PrinterRepository is constructed in four places and an audit taken against a per-instance
     * "previous" would report every job as new on the first cycle of whichever instance ran next.
     */
    var lastHealthSnapshot: List<QueuedJob> = emptyList()
}

/**
 * A local refusal: the printer answered and did not report the scaling mode the request needs. The
 * message is the bare key and the mode travels in [JobSettingsRefused.params], because the sentence a
 * person reads is worded by the screen from its own table. Composed here, the key would be a sentence
 * the lint cannot read and the table cannot word.
 */
internal fun scalingUnsupportedRefusal(mode: String): JobSettingsRefused =
    JobSettingsRefused("scaling", "SCALING_UNSUPPORTED", mapOf("mode" to mode))

/**
 * The validator's violation carried across as the refusal the bridge sends: the field, the key and the
 * values its sentence needs. Built here rather than at the call site, because at the call site the
 * params were simply not passed and eighteen keys reached the screen with nothing to word them with.
 */
internal fun settingsRefused(violation: JobSettingViolation): JobSettingsRefused =
    JobSettingsRefused(violation.field, violation.reason, violation.params)
