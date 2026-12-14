package com.mtolba.printerhubpro.service

import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.printing.CanonicalPreparedDocument
import com.mtolba.printerhubpro.printing.DocumentIdentity
import com.mtolba.printerhubpro.printing.DocumentSendPolicy
import com.mtolba.printerhubpro.printing.SpoolPageClaim
import com.mtolba.printerhubpro.printing.SpoolPageGate
import com.mtolba.printerhubpro.repo.PrinterRepository
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Phase 9: system Android PrintService. Makes saved TolbaPrint printers appear in the
 * SYSTEM print dialog of any app (Settings > Printing > TolbaPrint, and the print
 * chooser of every app).
 *
 * Threading note: PrintService callbacks (discovery session callbacks, onPrintJobQueued)
 * arrive on the app's main thread. All database and repository work is dispatched to
 * [ioScope] on Dispatchers.IO. PrinterRepository.submitPrint is a suspend function
 * and is invoked from that IO scope — never with runBlocking on the main thread.
 *
 * Honesty rules (see PrintServiceMapping):
 *  - Every saved, non-ignored printer with a usable name appears as a destination with
 *    its REAL name (custom name > discovered name > ip — never the app name).
 *  - Availability is truthful: verified-online printers are IDLE (or BUSY); offline,
 *    unreachable, never-verified and stale-truth printers are advertised as
 *    UNAVAILABLE (greyed out), never as ready.
 *  - Capabilities are built from the persisted capability snapshot only; unknown paper
 *    sizes, color modes and duplex modes are never invented.
 *  - A printer is never reported ACTIVE from here; the framework marks it active only
 *    while one of its jobs is actually running.
 *
 * Freshness: the session observes the repository printer Flow (Room observeAll,
 * debounced) inside the service scope, so printers added/removed/refreshed while the
 * dialog is open are diffed into the session — addPrinters for new and changed
 * printers (the framework contract has no updatePrinters; adding an already-added
 * printer updates it), removePrinters for removed ones.
 */
class TolbaPrintPrintService : PrintService() {

    companion object {
        /**
         * 6.3: the resolution the app renders the spooled page at. It is the app's own number, used
         * only when the printer reported none, because the framework requires a default resolution.
         * It is never claimed as a printer capability.
         */
        const val APP_RENDER_DPI = 300
    }

    internal val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db by lazy { AppDatabase.get(applicationContext) }
    private val repo by lazy { PrinterRepository(applicationContext) }

    override fun onCreate() {
        super.onCreate()
        runCatching { PrinterEventNotifications.ensureChannels(applicationContext) }
    }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession {
        return TolbaPrintDiscoverySession(this)
    }

    override fun onPrintJobQueued(printJob: PrintJob) {
        ioScope.launch { runCatching { handleQueuedJob(printJob) } }
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        runCatching { printJob.cancel() }
    }

    override fun onDestroy() {
        ioScope.cancel()
        super.onDestroy()
    }

    /**
     * onPrintJob flow: start -> spool framework document to a temp PDF ->
     * repo.submitPrint(...) -> complete()/fail(). The spooled document is the already
     * laid-out PDF produced by the Android print framework (page ranges were applied by
     * the framework layout), so it is submitted with pageRange "All".
     */
    private suspend fun handleQueuedJob(printJob: PrintJob) {
        if (printJob.isCancelled) return
        runCatching {
            printJob.start()
            updateJobState(printJob, progress = 0.05f, status = getString(R.string.a60_ps_processing))
        }

        val frameworkPrinterId = printJob.info.printerId?.localId
        if (frameworkPrinterId.isNullOrBlank()) {
            failJob(printJob, getString(R.string.a60_ps_no_printer))
            return
        }
        val printer = db.printerDao().getById(frameworkPrinterId)
        if (printer == null) {
            failJob(printJob, getString(R.string.a60_ps_printer_not_found))
            return
        }

        var spoolFile: File? = null
        try {
            spoolFile = runCatching { spoolToTempFile(printJob) }.getOrElse {
                failJob(printJob, getString(R.string.a60_ps_spool_failed))
                return
            }
            if (printJob.isCancelled) return
            if (!spoolFile.isFile || spoolFile.length() <= 0L) {
                failJob(printJob, getString(R.string.a60_ps_empty_document))
                return
            }
            // Document identity, at the only place that can reach this job's row: the file is here, and the row
            // is written by the submit below. Two questions, and this road can ask both:
            //  1. can the spool be counted at all? DOCUMENT_UNREADABLE when it cannot, and that is a warning,
            //     not a refusal: the job prints and the row says the count was never checked;
            //  2. do the ranges the dialog asked for name more pages than the spool holds? That is the case this
            //     gate exists for, and the only one it refuses. A person who asks for five pages and gets four
            //     has spent paper and lost a page.
            //
            // The claim comes from PrintJobInfo.getPages(), which the platform documents as "the included pages
            // or null if not set". It can arrive null or empty on a level this app ships, and when it does this
            // road warns and records and never refuses: a refusal built on a field that arrives empty loses a
            // job and blames the person's document, which is worse than no refusal at all. A dialog that printed
            // the whole document leaves PageRange.ALL_PAGES there rather than a count, so that shape says
            // "everything" and not a number to compare. See SpoolPageClaim for the table.
            val spoolPages = runCatching { spoolFile?.readBytes() }.getOrNull()
                ?.let { bytes -> DocumentIdentity.countPages(bytes) }
            val pageClaim = SpoolPageClaim.of(printJob.info.pages)
            val pageDecision = SpoolPageGate.decide(spoolPages, pageClaim)
            if (pageDecision is SpoolPageGate.Decision.Refuse) {
                // Refused before the submit, so no row is written for a job that never left the device - the
                // same rule the direct road follows when it refuses in printPreparedFiles.
                failJob(printJob, pageDecision.message)
                return
            }
            val documentCheck = (pageDecision as? SpoolPageGate.Decision.Record)?.code
            updateJobState(printJob, progress = 0.35f, status = getString(R.string.a60_ps_sending))
            // Spec §4.3: read the system print dialog's choices (color/duplex/paper/
            // orientation/copies) and route them through the Canonical Print Plan —
            // the plan itself validates everything against the printer's capabilities.
            val attributes = printJob.info.attributes
            val preparedDocument = CanonicalPreparedDocument(
                displayName = PrintServiceMapping.safeSpoolFileName(
                    printJob.info.label?.toString().orEmpty().ifBlank { printJob.id.toString() }
                ),
                mimeType = "application/pdf",
                sizeBytes = spoolFile.length(),
                sourceUri = null,
                tempFile = spoolFile,
                // The spool's own count, which is the number this job really holds: the row carries it, and a
                // null here is what left the row with nothing to say about pages until now.
                pageCount = spoolPages,
                fromPageFiltering = false
            )
            val plan = repo.buildCanonicalPlanForPrintService(
                printer = printer,
                copies = PrintServiceMapping.clampCopies(printJob.info.copies),
                colorMode = PrintServiceMapping.mapFrameworkColorMode(attributes?.colorMode),
                duplexMode = PrintServiceMapping.mapFrameworkDuplex(attributes?.duplexMode),
                paperSize = PrintServiceMapping.mapFrameworkMediaSizeId(attributes?.mediaSize?.id),
                // The dialog's own media id: the enum above is only a name for the sizes it has,
                // and the id is what the printer is actually asked for.
                mediaSizeId = attributes?.mediaSize?.id,
                orientation = null,
                // 34.26: the margin the dialog chose. Read from the job's own attributes, converted from mils to whole
                // millimetres, and absent when the dialog named none - which is not the same as zero.
                marginHundredthsOfMm = PrintServiceMapping.mapFrameworkMarginHundredths(attributes?.minMargins),
                preparedDocument = preparedDocument
            )
            val traceId = PrintServiceMapping.buildTraceId(System.currentTimeMillis())
            val result = repo.submitCanonicalPrintPlan(
                printer = printer,
                plan = plan.copy(
                    requestId = traceId,
                    effectivePayload = plan.effectivePayload.copy(requestTraceId = traceId),
                    // 30.2 stage B: the system print dialog's own Print button is the human's answer.
                    confirmed = true
                )
            )
            result.fold(
                onSuccess = {
                    // Only when the file could not be counted: a file that counted cleanly records nothing,
                    // because null is the absence of a statement and the row draws nothing for it.
                    if (documentCheck != null) {
                        runCatching { repo.recordDocumentCheck(traceId, documentCheck) }
                    }
                    updateJobState(printJob, progress = 1f, status = getString(R.string.a60_ps_sent))
                    runCatching { printJob.complete() }
                    notifyLastJobTransition()
                },
                onFailure = { cause ->
                    failJob(printJob, getString(R.string.a60_ps_send_failed, cause.message ?: getString(R.string.a60_unknown_reason)))
                }
            )
        } finally {
            spoolFile?.let { file ->
                if (file.exists()) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    /**
     * Writes the framework spool (PrintDocument data descriptor, already-formatted PDF) to a fresh
     * file under cacheDir/printservice and returns it.
     *
     * The file is named by the platform, never by the job label. Every queued job runs in its own
     * coroutine on ioScope, and the label is the user's document name - "Document.pdf" is what a
     * browser or a mail app sends every single time - so a label-named file is one file that two
     * jobs write, read and delete under each other. That ends in one app's document printing under
     * another app's name, or in a job failing with an empty spool, and nothing tells the user. The
     * label still travels as the job's display name (CanonicalPreparedDocument.displayName); it just
     * does not choose the file.
     *
     * The name carries the job's own id as well as the platform's random suffix, so a spool left
     * behind by a crash or a kill can be traced back to the job that owns it: the suffix keeps two
     * jobs apart, the id says which job it was.
     */
    private fun spoolToTempFile(printJob: PrintJob): File {
        val document = printJob.document
        val descriptor = document.data ?: error("print document data descriptor is null")
        val dir = File(cacheDir, "printservice").apply { mkdirs() }
        val jobToken = printJob.id.toString()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(40)
            .ifBlank { "job" }
        val file = File.createTempFile("spool-$jobToken-", ".pdf", dir)
        descriptor.use { pfd ->
            FileInputStream(pfd.fileDescriptor).use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
            }
        }
        return file
    }

    private fun failJob(printJob: PrintJob, arabicReason: String) {
        runCatching { updateJobState(printJob, progress = 0f, status = getString(R.string.a60_ps_job_failed)) }
        runCatching { printJob.fail(arabicReason) }
    }

    private fun updateJobState(printJob: PrintJob, progress: Float, status: String) {
        runCatching { printJob.setProgress(progress.coerceIn(0f, 1f)) }
        runCatching { printJob.setStatus(status) }
    }

    /**
     * The job row for this submission was already recorded by the repository path;
     * surface its transition notification (permission-checked inside the helper).
     */
    private suspend fun notifyLastJobTransition() {
        runCatching {
            db.printJobDao().getLastJob()?.let { lastJob ->
                PrinterEventNotifications.notifyJobTransition(applicationContext, lastJob)
            }
        }
    }

    /**
     * One-shot snapshot of every destination-worthy saved printer (pure data, framework
     * free). Used by the discovery session on discovery start / validation / tracking.
     */
    internal suspend fun discoverPrinterSnapshots(): List<PrinterSessionSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                db.printerDao().getAllOnce()
                    .filter { PrintServiceMapping.includePrinterInSession(it) }
                    .mapNotNull { printer ->
                        runCatching {
                            PrintServiceMapping.toSessionSnapshot(printer, System.currentTimeMillis())
                        }.getOrNull()
                    }
            }.getOrDefault(emptyList())
        }

    /**
     * Debounced repository printer stream -> snapshots. Collected by each discovery
     * session for the whole time the dialog is open; printer add/remove/state changes
     * land in the session through the diff without flooding the framework.
     */
    internal fun observePrinterSnapshots(): Flow<List<PrinterSessionSnapshot>> =
        repo.printers
            .debounce(PrintServiceMapping.SESSION_REFRESH_DEBOUNCE_MS)
            .conflate()
            .distinctUntilChanged()
            .map { printers ->
                printers
                    .filter { PrintServiceMapping.includePrinterInSession(it) }
                    .mapNotNull { printer ->
                        runCatching {
                            PrintServiceMapping.toSessionSnapshot(printer, System.currentTimeMillis())
                        }.getOrNull()
                    }
            }

    /** Converts the pure snapshot into framework PrinterInfo (real name + honest status). */
    internal fun toFrameworkPrinter(snapshot: PrinterSessionSnapshot): PrinterInfo {
        val printerId = generatePrinterId(snapshot.printerId)
        val capsBuilder = PrinterCapabilitiesInfo.Builder(printerId)

        // 6.3: a token is either one of the app's canonical names (an older row) or a keyword the
        // printer reported verbatim (ippMediaKeywordsReported). Both resolve to a framework size
        // here; a token that resolves to neither is dropped rather than turned into a made-up size.
        val sizes = snapshot.mediaSizeTokens.mapNotNull { token ->
            val named = PaperSize.entries.firstOrNull { it.name == token && it != PaperSize.UNKNOWN }
            if (named != null) {
                token to named.toMediaSize()
            } else {
                com.mtolba.printerhubpro.printing.ReportedMediaSizes.resolve(token)?.let { token to it }
            }
        }.distinctBy { it.second.id }
        // The framework needs at least one media size, and A4 is not invented for a printer that
        // reported none: such a printer is not offered to the system dialog
        // (PrintServiceMapping.includePrinterInSession). Reaching here without sizes is a bug.
        if (sizes.isEmpty()) {
            android.util.Log.w(
                "TolbaPrintService",
                "printer ${snapshot.printerId} reached toFrameworkPrinter with no reported media size; " +
                    "includePrinterInSession should have left it out"
            )
        }
        check(sizes.isNotEmpty()) { "printer ${snapshot.printerId} has no reported media size" }
        val defaultToken = sizes.firstOrNull { it.first == snapshot.defaultMediaToken } ?: sizes.first()
        sizes.forEach { (token, size) ->
            capsBuilder.addMediaSize(size, token == defaultToken.first)
        }

        // The framework requires exactly one default resolution. 6.3: when the printer reported
        // one, that is the number and it is not raised - a 150 DPI printer used to be advertised as
        // 300. When it reported none, the app still has to give the framework something, so it
        // gives its own render resolution and says so in the label; that is the app's number, not a
        // printer capability.
        val reportedDpi = snapshot.resolutionDpi
        val dpi = reportedDpi ?: APP_RENDER_DPI
        capsBuilder.addResolution(
            PrintAttributes.Resolution(
                if (reportedDpi != null) "tolbaprint_$dpi" else "tolbaprint_render_$dpi",
                if (reportedDpi != null) "$dpi DPI" else "$dpi DPI (app render, not reported by the printer)",
                dpi,
                dpi
            ),
            true
        )

        // 6.3: margins. This claimed NO_MARGINS unconditionally, which told the framework the page
        // could be laid out edge to edge on a printer that never said any such thing. The reported
        // minimum is advertised when there is one; when there is none the app sets nothing and the
        // framework applies its own default, because "not reported" is not "zero".
        snapshot.minMarginMm?.let { mm ->
            val mils = Math.round(mm * 1000.0 / 25.4).toInt()
            capsBuilder.setMinMargins(PrintAttributes.Margins(mils, mils, mils, mils))
        }

        val supportedColorBits = if (snapshot.colorSupported) {
            PrintAttributes.COLOR_MODE_MONOCHROME or PrintAttributes.COLOR_MODE_COLOR
        } else {
            PrintAttributes.COLOR_MODE_MONOCHROME
        }
        val defaultColorBit = if (snapshot.defaultColorIsColor) {
            PrintAttributes.COLOR_MODE_COLOR
        } else {
            PrintAttributes.COLOR_MODE_MONOCHROME
        }
        capsBuilder.setColorModes(supportedColorBits, defaultColorBit)

        var supportedDuplexBits = PrintAttributes.DUPLEX_MODE_NONE
        if (snapshot.duplexLong) {
            supportedDuplexBits = supportedDuplexBits or PrintAttributes.DUPLEX_MODE_LONG_EDGE
        }
        if (snapshot.duplexShort) {
            supportedDuplexBits = supportedDuplexBits or PrintAttributes.DUPLEX_MODE_SHORT_EDGE
        }
        capsBuilder.setDuplexModes(
            supportedDuplexBits,
            if (snapshot.duplexLong) PrintAttributes.DUPLEX_MODE_LONG_EDGE else PrintAttributes.DUPLEX_MODE_NONE
        )

        val status = when (snapshot.statusToken) {
            "BUSY" -> PrinterInfo.STATUS_BUSY
            "IDLE" -> PrinterInfo.STATUS_IDLE
            else -> PrinterInfo.STATUS_UNAVAILABLE
        }

        return PrinterInfo.Builder(printerId, snapshot.displayName, status)
            .setDescription(snapshot.description)
            .setCapabilities(capsBuilder.build())
            .build()
    }

    private fun PaperSize.toMediaSize(): PrintAttributes.MediaSize {
        return when (this) {
            PaperSize.A4 -> PrintAttributes.MediaSize.ISO_A4
            PaperSize.A3 -> PrintAttributes.MediaSize.ISO_A3
            PaperSize.A5 -> PrintAttributes.MediaSize.ISO_A5
            PaperSize.A6 -> PrintAttributes.MediaSize.ISO_A6
            PaperSize.B5 -> PrintAttributes.MediaSize.ISO_B5
            PaperSize.JIS_B5 -> PrintAttributes.MediaSize.JIS_B5
            PaperSize.LETTER -> PrintAttributes.MediaSize.NA_LETTER
            PaperSize.LEGAL -> PrintAttributes.MediaSize.NA_LEGAL
            PaperSize.LEDGER -> PrintAttributes.MediaSize.NA_LEDGER
            PaperSize.TABLOID -> PrintAttributes.MediaSize.NA_TABLOID
            PaperSize.UNKNOWN -> throw IllegalArgumentException("UNKNOWN has no framework media size")
        }
    }
}

/**
 * Discovery session over saved TolbaPrint printers only (no live scan here — every
 * printer TolbaPrint discovers ends up saved in the repository, which this session
 * observes).
 *
 * Diff contract (all framework calls on the MAIN thread, guarded):
 *  - [PrinterSessionDiffer] computes added/updated/removed against the snapshot that
 *    was last DELIVERED to the framework ([lastOffered]).
 *  - addPrinters delivers both new and changed printers (the framework API has no
 *    updatePrinters — "adding an already added printer updates it"; the framework
 *    itself only notifies for genuinely new/changed entries, so no update flooding).
 *  - removePrinters delivers removals so no stale printer persists.
 *  - While discovery is NOT active, framework calls are skipped and only the fresh
 *    snapshot is kept; lastOffered still tracks what the framework was last sent, so
 *    the next onStartPrinterDiscovery reconciles everything (adds, updates, removals).
 *  - onDestroy cancels the Flow collection and clears local state; when the whole
 *    service is disabled/unbound the framework discards the sessions, and with them
 *    the advertised printers.
 */
@OptIn(FlowPreview::class)
private class TolbaPrintDiscoverySession(
    private val service: TolbaPrintPrintService
) : PrinterDiscoverySession() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshMutex = Mutex()
    private var discoveryStarted = false
    private var destroyed = false
    private var observeJob: Job? = null
    private val lastOffered = LinkedHashMap<String, PrinterSessionSnapshot>()

    override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>) {
        discoveryStarted = true
        ensureObservation()
        refreshNow()
    }

    override fun onStopPrinterDiscovery() {
        discoveryStarted = false
    }

    override fun onValidatePrinters(printerIds: MutableList<PrinterId>) {
        refreshNow()
    }

    override fun onStartPrinterStateTracking(printerId: PrinterId) {
        refreshNow()
    }

    override fun onStopPrinterStateTracking(printerId: PrinterId) = Unit

    override fun onDestroy() {
        destroyed = true
        discoveryStarted = false
        observeJob?.cancel()
        observeJob = null
        lastOffered.clear()
    }

    /** One shared, debounced repository observation per session (dialog lifetime). */
    private fun ensureObservation() {
        if (observeJob?.isActive == true) return
        observeJob = service.ioScope.launch {
            runCatching {
                service.observePrinterSnapshots().collect { snapshot ->
                    publishOnMain(snapshot)
                }
            }
        }
    }

    private fun refreshNow() {
        service.ioScope.launch {
            // Mutex keeps compute->publish ordering stable when discovery start,
            // validation and state-tracking fire at once.
            refreshMutex.withLock {
                val snapshot = service.discoverPrinterSnapshots()
                publishOnMain(snapshot)
            }
        }
    }

    private fun publishOnMain(snapshot: List<PrinterSessionSnapshot>) {
        if (destroyed) return
        mainHandler.post {
            if (destroyed) return@post
            applySnapshot(snapshot)
        }
    }

    /** MAIN THREAD ONLY. [lastOffered] mirrors exactly what the framework was sent. */
    private fun applySnapshot(snapshot: List<PrinterSessionSnapshot>) {
        if (!discoveryStarted) {
            // Nothing is delivered while discovery is inactive (framework contract);
            // lastOffered stays frozen at the last delivered state so the next
            // onStartPrinterDiscovery reconciles adds/updates/removals in one diff.
            return
        }
        val diff = PrinterSessionDiffer.diff(lastOffered, snapshot)
        lastOffered.clear()
        snapshot.forEach { lastOffered[it.printerId] = it }
        applyDiffToFramework(diff)
    }

    private fun applyDiffToFramework(diff: PrinterSessionDiffer.SessionDiff) {
        if (diff.removedIds.isNotEmpty()) {
            runCatching {
                removePrinters(diff.removedIds.map { service.generatePrinterId(it) })
            }
        }
        // Framework contract: adding an already-added printer UPDATES it, and the
        // framework only forwards genuinely new/changed printers — so additions and
        // status/capability changes both travel through addPrinters.
        addDescribable(diff.added)
        addDescribable(diff.updated)
    }

    /**
     * MAIN THREAD ONLY. Delivers the printers of [snapshots] that can be described.
     *
     * One printer that cannot be described must not take the rest of the batch with it. The diff has
     * already recorded the whole batch as offered ([lastOffered]), so a batch that throws loses every
     * printer in it until something else changes: one saved row with no reported media size used to
     * empty the whole dialog. Each snapshot is built on its own, and [toFrameworkPrinter] logs the
     * row it cannot describe.
     */
    private fun addDescribable(snapshots: List<PrinterSessionSnapshot>) {
        if (snapshots.isEmpty()) return
        val described = snapshots.mapNotNull { snapshot ->
            runCatching { service.toFrameworkPrinter(snapshot) }
                .onFailure { error ->
                    android.util.Log.w(
                        "TolbaPrintService",
                        "printer ${snapshot.printerId} could not be described for the dialog; " +
                            "the rest of the batch is still offered",
                        error
                    )
                }
                .getOrNull()
        }
        if (described.isEmpty()) return
        runCatching { addPrinters(described) }
    }
}
