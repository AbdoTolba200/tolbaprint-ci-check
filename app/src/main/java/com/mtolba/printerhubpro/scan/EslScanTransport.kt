package com.mtolba.printerhubpro.scan

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Minimal eSCL acquisition transport. It never reports success without a
 * non-empty document written to the requested output file. */
object EslScanTransport {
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

    data class DocumentResult(
        val available: Boolean,
        val ok: Boolean,
        val outputPath: String = "",
        val contentType: String = "",
        val bytes: Long = 0,
        val pages: Int = 0,
        val reason: String = "",
        /** The dpi the scan actually used. 0 when nothing was planned (host checks failed first). */
        val dpiUsed: Int = 0,
        /** What the user asked for, when it is not what the scanner was asked to do. */
        val adjustedFrom: Int? = null
    )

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
        timeoutMs: Int = 15_000
    ): DocumentResult {
        // Host checks first, so a bad host is still reported as a bad host rather than as a plan refusal.
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) return DocumentResult(false, false, reason = "HOST_MISSING")
        if (!com.mtolba.printerhubpro.network.PrivateNetworkGuard.isPrivateLanHost(cleanHost)) {
            return DocumentResult(false, false, reason = "HOST_NOT_ON_PRIVATE_NETWORK")
        }
        // Dpi is decided once, here, before any paper moves; the scan uses that value and reports both
        // it and what the user asked for, so the UI can say "scanning at 300 instead of 600".
        val planned = EslScanPlan.plannedScan(request, caps)
        val plannedDpi = when (planned) {
            is ScanBounds.Plan.Refused -> return DocumentResult(true, false, reason = planned.reason)
            is ScanBounds.Plan.Approved -> planned.dpi
        }
        val adjustedFrom = (planned as ScanBounds.Plan.Approved).adjustedFrom
        return scanDocumentAt(
            host, port, outputDir, request, caps, plannedDpi, adjustedFrom, maxPages, timeoutMs
        )
    }

    private fun scanDocumentAt(
        host: String,
        port: Int,
        outputDir: File,
        request: EslScanPlan.Request,
        caps: ScannerCapabilityProbe.Capabilities?,
        plannedDpi: Int,
        adjustedFrom: Int?,
        maxPages: Int,
        timeoutMs: Int
    ): DocumentResult {
        fun failed(reason: String, available: Boolean = true): DocumentResult =
            DocumentResult(available, false, reason = reason, dpiUsed = plannedDpi, adjustedFrom = adjustedFrom)

        val format = EslScanPlan.chooseFormat(request.useAdf, caps)
        val plan = EslScanPlan.plan(request.copy(documentFormat = format), caps, plannedDpi)
        val ready = when (plan) {
            is EslScanPlan.Plan.Refused -> return DocumentResult(true, false, reason = plan.reason)
            is EslScanPlan.Plan.Ready -> plan
        }
        val base = "http://$cleanHost:${port.coerceIn(1, 65535)}"
        val timeout = timeoutMs.coerceIn(500, 60_000)
        outputDir.mkdirs()
        val pageFiles = mutableListOf<File>()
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
            while (pageFiles.size < maxPages) {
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
                    if (code !in 200..299) {
                        return failed("HTTP_$code")
                    }
                    val file = File(outputDir, "scanpage_${UUID.randomUUID()}.$ext")
                    val count = next.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
                    if (count <= 0L) {
                        file.delete()
                        return failed("EMPTY_DOCUMENT")
                    }
                    pageFiles += file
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
                return DocumentResult(true, true, single.absolutePath, "application/pdf", single.length(), 1, "SCAN_COMPLETE", plannedDpi, adjustedFrom)
            }
            val pdf = File(outputDir, "scan_${UUID.randomUUID()}.pdf")
            // Page size from the region at the planned dpi, before any sampling: the decoded bitmap can
            // be half that, and a PDF sized from it would come out half A4.
            val pageWidthPx = (ScanBounds.fromEsclUnits(ready.region.width).toLong() * plannedDpi / 1000).toInt()
            val pageHeightPx = (ScanBounds.fromEsclUnits(ready.region.height).toLong() * plannedDpi / 1000).toInt()
            if (!ScanPdfAssembler.assemble(pageFiles, plannedDpi, pageWidthPx, pageHeightPx, pdf)) {
                pdf.delete()
                return failed("PDF_ASSEMBLY_FAILED")
            }
            val reason = if (request.useAdf && pageFiles.size >= maxPages) "SCAN_COMPLETE_PAGE_LIMIT" else "SCAN_COMPLETE"
            return DocumentResult(true, true, pdf.absolutePath, "application/pdf", pdf.length(), pageFiles.size, reason, plannedDpi, adjustedFrom)
        } catch (t: Throwable) {
            return failed(t.javaClass.simpleName.uppercase(), available = false)
        } finally {
            if (format == "image/jpeg" || pageFiles.isNotEmpty()) {
                // Page files are intermediates when a PDF was assembled; keep single PDFs only.
                pageFiles.forEach { f -> if (f.name.endsWith(".jpg") || f.exists() && !f.name.endsWith(".pdf")) f.delete() }
            }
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
