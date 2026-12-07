package com.mtolba.printerhubpro.scan

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Minimal eSCL acquisition transport. It never reports success without a
 * non-empty document written to the requested output file. */
object EslScanTransport {
    /** 16a16: how long to wait before asking a device that answered 409 for its page again. */
    private const val SCAN_BUSY_POLL_MS = 500L

    data class Result(
        val available: Boolean,
        val ok: Boolean,
        val outputPath: String = "",
        val contentType: String = "",
        val bytes: Long = 0,
        val reason: String = ""
    )

    fun scanOnePage(
        host: String,
        port: Int,
        outputDir: File,
        resolutionDpi: Int = 300,
        colorMode: String = "RGB24",
        paperSize: String = "A4",
        useAdf: Boolean = false,
        timeoutMs: Int = 10_000
    ): Result {
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) return unavailable("HOST_MISSING")
        // Phase 1: eSCL runs over plain HTTP, so never send it beyond the local network.
        if (!com.mtolba.printerhubpro.network.PrivateNetworkGuard.isPrivateLanHost(cleanHost)) {
            return unavailable("HOST_NOT_ON_PRIVATE_NETWORK")
        }
        val safePort = port.coerceIn(1, 65535)
        val base = "http://$cleanHost:$safePort"
        val jobUrl = "$base/eSCL/ScanJobs"
        return runCatching {
            val payload = """
                <scan:ScanSettings xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03">
                  <scan:Intent>Document</scan:Intent>
                  <scan:ScanRegion>
                    <scan:Height>3508</scan:Height><scan:Width>2480</scan:Width>
                    <scan:ContentRegionUnits>ThreeHundredthsOfInches</scan:ContentRegionUnits>
                  </scan:ScanRegion>
                  <scan:DocumentFormat>application/pdf</scan:DocumentFormat>
                  <scan:InputSource>${if (useAdf) "Feeder" else "Platen"}</scan:InputSource>
                  <scan:XResolution>$resolutionDpi</scan:XResolution><scan:YResolution>$resolutionDpi</scan:YResolution>
                  <scan:ColorMode>$colorMode</scan:ColorMode><scan:MediaSize>$paperSize</scan:MediaSize>
                </scan:ScanSettings>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val create = (URL(jobUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs.coerceIn(500, 30_000)
                readTimeout = timeoutMs.coerceIn(500, 30_000)
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/xml; charset=utf-8")
                setRequestProperty("Accept", "application/xml,text/xml")
            }
            val location: String
            try {
                create.outputStream.use { it.write(payload) }
                if (create.responseCode !in 200..299) return@runCatching unavailable("HTTP_${create.responseCode}")
                location = create.getHeaderField("Location") ?: jobUrl
            } finally {
                create.disconnect()
            }
            val nextUrl = resolveNextDocument(location)
            val next = (URL(nextUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs.coerceIn(500, 30_000)
                readTimeout = timeoutMs.coerceIn(500, 30_000)
                requestMethod = "GET"
                setRequestProperty("Accept", "application/pdf,image/jpeg,image/png,application/octet-stream")
            }
            outputDir.mkdirs()
            val output = File(outputDir, "scan_${UUID.randomUUID()}.pdf")
            try {
                if (next.responseCode !in 200..299) return@runCatching unavailable("HTTP_${next.responseCode}")
                val count = next.inputStream.use { input -> output.outputStream().use { input.copyTo(it) } }
                if (count <= 0L) {
                    output.delete()
                    return@runCatching unavailable("EMPTY_DOCUMENT")
                }
                Result(true, true, output.absolutePath, next.contentType.orEmpty(), count, "SCAN_COMPLETE")
            } finally {
                next.disconnect()
            }
        }.getOrElse { unavailable(it.javaClass.simpleName.uppercase()) }
    }

    /**
     * Phase 16: capability-aware scan. Flatbed = one page; ADF = every sheet the
     * feeder delivers (up to [maxPages]), optionally duplex, assembled into one
     * PDF. Refuses, with a reason, any option the scanner did not advertise.
     * Needs a real eSCL scanner to verify; nothing here has been run.
     */
    fun scanDocument(
        host: String,
        port: Int,
        outputDir: File,
        request: EslScanPlan.Request,
        caps: ScannerCapabilityProbe.Capabilities?,
        maxPages: Int = 50,
        timeoutMs: Int = 15_000,
        /**
         * 16a9: true when the caller wants this scan abandoned. Checked before each page, and again
         * per chunk inside the copy, which is the only place a blocking read can be interrupted.
         *
         * 16a16: no default any more. A scan with nothing to set this is a scan the user cannot stop,
         * which is what the only production caller had: it passed nothing, so this was `{ false }`.
         * Every caller now has to say where its stop comes from.
         */
        cancelled: () -> Boolean,
        /** 16a11: the clock the deadline is read from, so the whole rule can be tested on the JVM. */
        nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
        /**
         * 16a9: when the job started, for the deadline below. Monotonic, never wall clock.
         *
         * 16a12: defaulted from [nowMs] rather than from SystemClock, so a caller that passes a test
         * clock gets a deadline on that same clock and no default here touches Android.
         */
        startedAtMs: Long = nowMs(),
        /**
         * 16a14: the private-network check, injectable. Production always uses the real guard; the
         * transport tests run a fake scanner on loopback, which the guard now refuses on purpose.
         */
        hostCheck: (String) -> Boolean = com.mtolba.printerhubpro.network.PrivateNetworkGuard::isPrivateLanHost,
        /**
         * 16a13: the per-page byte cap, or null for the one the plan implies. It is a parameter so the
         * SCAN_TOO_LARGE branch can be reached with a few kilobytes instead of a 32 MB page.
         */
        pageCapBytes: Long? = null,
        /**
         * 16a12: the PDF step, injectable. Assembling needs android.graphics, so without this seam the
         * whole transport could only be tested on a device; the default is the real assembler.
         */
        assemblePdf: (List<File>, Int, Int, Int, File) -> String? = ScanPdfAssembler::assemble
    ): DocumentResult {
        // Host checks first, so a bad host is still reported as a bad host rather than as a plan refusal.
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) return DocumentResult(false, false, reason = "HOST_MISSING")
        if (!hostCheck(cleanHost)) {
            return DocumentResult(false, false, reason = "HOST_NOT_ON_PRIVATE_NETWORK")
        }
        // Dpi is decided once, here, before any paper moves; the scan uses that value and reports both
        // it and what the user asked for, so the UI can say "scanning at 300 instead of 600".
        val approved = when (val planned = EslScanPlan.plannedScan(request, caps)) {
            // 16a item 3: the refusal carries its advice, so the UI can offer the dpi the scanner
            // does take instead of only saying no.
            is ScanBounds.Plan.Refused -> return DocumentResult(
                available = true,
                ok = false,
                reason = planned.reason,
                suggestedDpi = planned.suggestedDpi
            )
            is ScanBounds.Plan.Approved -> planned
        }
        return scanDocumentAt(
            cleanHost, port, outputDir, request, caps, approved.dpi, approved.adjustedFrom, maxPages,
            timeoutMs, cancelled, startedAtMs, nowMs, pageCapBytes, assemblePdf
        )
    }

    private fun scanDocumentAt(
        /**
         * 16a13: the host already checked by [scanDocument], passed in rather than recomputed. 16a11 split
         * this function out of [scanDocument] and left the body reading a `cleanHost` that was no longer
         * in scope, so the file did not compile. The raw `host` is gone: nothing below uses it, and a
         * second, unchecked copy of the host is exactly how the two drift apart.
         */
        cleanHost: String,
        port: Int,
        outputDir: File,
        request: EslScanPlan.Request,
        caps: ScannerCapabilityProbe.Capabilities?,
        plannedDpi: Int,
        adjustedFrom: Int?,
        maxPages: Int,
        timeoutMs: Int,
        cancelled: () -> Boolean,
        startedAtMs: Long,
        nowMs: () -> Long,
        pageCapOverride: Long?,
        /** 16a13: no default here: this function is private and always receives the caller's step. */
        assemblePdf: (List<File>, Int, Int, Int, File) -> String?
    ): DocumentResult {
        fun failed(reason: String, available: Boolean = true): DocumentResult =
            DocumentResult(
                available = available,
                ok = false,
                reason = reason,
                dpiUsed = plannedDpi,
                adjustedFrom = adjustedFrom
            )

        val format = EslScanPlan.chooseFormat(request.useAdf, caps)
        val plan = EslScanPlan.plan(request.copy(documentFormat = format), caps, plannedDpi)
        val ready = when (plan) {
            // 16a item 5: a refusal after planning still reports the dpi that was planned.
            is EslScanPlan.Plan.Refused -> return failed(plan.reason)
            is EslScanPlan.Plan.Ready -> plan
        }
        val base = "http://$cleanHost:${port.coerceIn(1, 65535)}"
        val timeout = timeoutMs.coerceIn(500, 60_000)
        outputDir.mkdirs()
        val pageFiles = mutableListOf<File>()
        // 16a10: the page file the caller is given. Everything else collected here is an intermediate
        // and is deleted on the way out, including a page that arrived before a timeout.
        var keptPath: String? = null
        // 16a11: tracked so a PDF left half-written by an interrupt is deleted on the way out.
        var pdfFile: File? = null
        var jobLocation = ""
        // Set only after the Location passed the host, port and scheme check. Only this is ever DELETEd.
        var trustedJob: String? = null
        try {
            val create = (URL("$base/eSCL/ScanJobs").openConnection() as HttpURLConnection).apply {
                connectTimeout = timeout
                readTimeout = timeout
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "text/xml")
            }
            try {
                create.outputStream.use { it.write(ready.xml.toByteArray(Charsets.UTF_8)) }
                val code = create.responseCode
                if (code != 201 && code !in 200..299) return DocumentResult(false, false, reason = "HTTP_$code")
                jobLocation = create.getHeaderField("Location").orEmpty()
            } finally {
                create.disconnect()
            }
            if (jobLocation.isBlank()) return failed("NO_JOB_LOCATION")
            val accepted = EslJobLocation.accept(base, jobLocation, cleanHost, port.coerceIn(1, 65535))
                ?: return failed("JOB_LOCATION_OFF_DEVICE")
            jobLocation = accepted
            trustedJob = accepted
            val ext = if (format == "image/jpeg") "jpg" else "pdf"
            var busyRetries = 0
            // 16a16: true while the device is telling us it is still working (409) and has not yet
            // handed over this page. It is what separates "the scanner never finished" from "the
            // scanner stopped answering", and the two are reported differently.
            var deviceStillWorking = false
            // 16a9: the job budget. Checked before every page and again on every chunk inside the copy,
            // because a scanner that trickles bytes never trips a read timeout.
            val deadlineMs = ScanBounds.deadlineBudgetMs(maxPages)
            val deadlineAtMs = startedAtMs + deadlineMs
            // 16a10: the page cap follows the planned page, so a high-dpi page is not refused for
            // being what the plan asked for.
            val plannedPixels = ScanBounds.pixelsForPage(
                ScanBounds.fromEsclUnits(ready.region.width),
                ScanBounds.fromEsclUnits(ready.region.height),
                plannedDpi
            )
            val pageCapBytes = pageCapOverride ?: ScanBounds.pageCapBytes(plannedPixels)
            while (pageFiles.size < maxPages) {
                if (cancelled()) return failed("SCAN_CANCELLED")
                if (ScanBounds.deadlinePassed(startedAtMs, nowMs(), deadlineMs)) {
                    // 16a16: name what happened. A device that was still working when the deadline
                    // passed did not fail the scan, it never finished it, and the person is told
                    // which of the two it was instead of a bare timeout.
                    return failed(if (deviceStillWorking) "SCAN_DEVICE_STILL_WORKING" else "SCAN_TIMEOUT")
                }
                val next = (URL(resolveNextDocument(jobLocation)).openConnection() as HttpURLConnection).apply {
                    connectTimeout = timeout
                    readTimeout = timeout
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                }
                try {
                    val code = next.responseCode
                    if (code == 404 || code == 410) break // feeder empty / no more pages
                    if (code == 503 && busyRetries < 10) {
                        busyRetries++
                        Thread.sleep(1000)
                        continue
                    }
                    // 16a16: a real eSCL scanner answers 409 while it is still working on the page.
                    // This used to fall through to HTTP_409, so a device that was working read as a
                    // failed scan. Ask again inside the same deadline: the loop's own deadline check
                    // turns a device that never finishes into SCAN_DEVICE_STILL_WORKING, which says
                    // the scanner never finished rather than naming an HTTP status.
                    if (code == 409) {
                        deviceStillWorking = true
                        Thread.sleep(SCAN_BUSY_POLL_MS)
                        continue
                    }
                    if (code !in 200..299) {
                        return failed("HTTP_$code")
                    }
                    // The device answered with the page itself, so it is no longer "still working".
                    deviceStillWorking = false
                    // 16a11: what the job already holds, read BEFORE this page is registered.
                    val jobBytesBefore = pageFiles.sumOf { it.length() }
                    val file = File(outputDir, "scanpage_${UUID.randomUUID()}.$ext")
                    // 16a11: registered at creation, so the finally below deletes it on every way out
                    // unless it is the page the caller is handed. copyToFile deletes it itself when the
                    // copy did not run to the end, because copyCapped RETURNS on a cap, deadline or
                    // cancel rather than throwing.
                    pageFiles += file
                    val copy = next.inputStream.use { input ->
                        ScanCopy.copyToFile(
                            input = input,
                            file = file,
                            jobBytesBefore = jobBytesBefore,
                            cancelled = cancelled,
                            deadlineAtMs = deadlineAtMs,
                            nowMs = nowMs,
                            pageCapBytes = pageCapBytes
                        )
                    }
                    when (copy.stop) {
                        ScanCopy.Stop.CANCELLED -> return failed("SCAN_CANCELLED")
                        ScanCopy.Stop.TIMEOUT -> return failed("SCAN_TIMEOUT")
                        ScanCopy.Stop.TOO_LARGE -> return failed("SCAN_TOO_LARGE")
                        ScanCopy.Stop.DONE -> Unit
                    }
                    // 16a12: no second `pageFiles += file` here. The page was registered before the
                    // copy, and registering it again counted every page twice: a flatbed PDF looked like
                    // a multi-page job, and an ADF job hit the page limit and the job cap at half.
                    if (copy.bytes <= 0L) return failed("EMPTY_DOCUMENT")
                } finally {
                    next.disconnect()
                }
                if (!request.useAdf) break
            }
            if (pageFiles.isEmpty()) return failed("NO_PAGES_RECEIVED")
            if (format == "application/pdf") {
                if (pageFiles.size > 1) {
                    pageFiles.forEach { it.delete() }
                    return failed("MULTIPAGE_NEEDS_JPEG")
                }
                val single = pageFiles.first()
                keptPath = single.absolutePath
                return DocumentResult(true, true, single.absolutePath, "application/pdf", single.length(), 1, "SCAN_COMPLETE", plannedDpi, adjustedFrom)
            }
            val pdf = File(outputDir, "scan_${UUID.randomUUID()}.pdf").also { pdfFile = it }
            // Page size from the region at the planned dpi, before any sampling: the decoded bitmap can
            // be half that, and a PDF sized from it would come out half A4.
            // 16a10: the page size always comes from the plan, never from a decoded (and possibly
            // sampled) bitmap, so a sampled page cannot change the PDF's page size.
            val pageWidthPx = (ScanBounds.fromEsclUnits(ready.region.width).toLong() * plannedDpi / 1000).toInt()
            val pageHeightPx = (ScanBounds.fromEsclUnits(ready.region.height).toLong() * plannedDpi / 1000).toInt()
            val assemblyFailure = assemblePdf(pageFiles, plannedDpi, pageWidthPx, pageHeightPx, pdf)
            if (assemblyFailure != null) {
                pdf.delete()
                // 16a10: the assembler names its own refusal, so an oversize page is not reported as a
                // PDF error.
                return failed(assemblyFailure)
            }
            val reason = if (request.useAdf && pageFiles.size >= maxPages) "SCAN_COMPLETE_PAGE_LIMIT" else "SCAN_COMPLETE"
            keptPath = pdf.absolutePath
            return DocumentResult(true, true, pdf.absolutePath, "application/pdf", pdf.length(), pageFiles.size, reason, plannedDpi, adjustedFrom)
        } catch (t: Throwable) {
            // 16a9: an interrupt or a cancellation is not a device failure. Rethrow it instead of
            // reporting the scanner as broken.
            if (t is InterruptedException || t is java.util.concurrent.CancellationException) throw t
            return failed(t.javaClass.simpleName.uppercase(), available = false)
        } finally {
            // 16a10: everything collected here is an intermediate unless the caller was handed it. A
            // page that arrived before a timeout is deleted too, whatever its extension.
            val keep = keptPath
            pageFiles.forEach { f -> if (f.absolutePath != keep) f.delete() }
            // 16a11: a PDF left half-written by an interrupt is not a document either.
            pdfFile?.let { if (it.absolutePath != keep) it.delete() }
            val cleanup = trustedJob
            if (cleanup != null) {
                // Best-effort: tell the scanner the job is finished so it frees the feeder.
                runCatching {
                    (URL(cleanup).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 2000; readTimeout = 2000; requestMethod = "DELETE"
                    }.also { it.responseCode; it.disconnect() }
                }
            }
        }
    }

    private fun resolveNextDocument(location: String): String {
        val normalized = location.trim()
        return when {
            normalized.endsWith("/NextDocument", true) -> normalized
            normalized.endsWith("/", true) -> "${normalized}NextDocument"
            else -> "$normalized/NextDocument"
        }
    }

    private fun unavailable(reason: String) = Result(false, false, reason = reason)
}
