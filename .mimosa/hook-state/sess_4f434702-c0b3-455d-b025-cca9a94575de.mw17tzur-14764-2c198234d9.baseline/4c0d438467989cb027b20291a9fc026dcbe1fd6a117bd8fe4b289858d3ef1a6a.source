package com.mtolba.printerhubpro.service

import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.parseColorModes
import com.mtolba.printerhubpro.model.parseDuplexModes
import com.mtolba.printerhubpro.model.parsePaperSizes
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import com.mtolba.printerhubpro.model.safePaperSource
import com.mtolba.printerhubpro.model.safeProtocol
import com.mtolba.printerhubpro.printing.CanonicalPreparedDocument
import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.buildCanonicalPrintPlan
import com.mtolba.printerhubpro.printing.resolvePrintOptionSupport
import com.mtolba.printerhubpro.repo.PrinterRepository
import com.mtolba.printerhubpro.util.PrintDocumentHelper
import com.mtolba.printerhubpro.util.PrintDocumentHelper.PreparedPrintFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * Superseded by [TolbaPrintPrintService] (Phase 9, honest discovery + capabilities).
 * This class is NOT registered in the AndroidManifest anymore — do not re-register it
 * alongside TolbaPrintPrintService, otherwise the system print dialog would list the
 * saved printers twice.
 */
class TolbaPrintSystemService : PrintService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db by lazy { AppDatabase.get(applicationContext) }
    private val repo by lazy { PrinterRepository(applicationContext) }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession {
        return TolbaDiscoverySession(this)
    }

    override fun onPrintJobQueued(printJob: PrintJob) {
        serviceScope.launch {
            runCatching {
                printJob.start()
                updateFrameworkJobState(printJob, progress = 0.03f, status = "في الانتظار")
            }
            runCatching { processQueuedJob(printJob) }
                .onSuccess {
                    updateFrameworkJobState(printJob, progress = 1f, status = "اكتملت")
                    printJob.complete()
                }
                .onFailure {
                    updateFrameworkJobState(printJob, progress = 0f, status = "فشلت")
                    printJob.fail(it.message ?: "تعذر على TolbaPrint معالجة هذه المهمة")
                }
        }
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        printJob.cancel()
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    internal fun getPrinterInfos(
        filterLocalIds: Set<String>? = null,
        refreshStatus: Boolean = false
    ): List<PrinterInfo> = runBlocking(Dispatchers.IO) {
        val all = db.printerDao().getAllOnce().filter { !it.ignored }
        val filtered = if (filterLocalIds.isNullOrEmpty()) all else all.filter { it.id in filterLocalIds }
        val latest = if (!refreshStatus || filtered.isEmpty()) {
            filtered
        } else {
            val settings = runCatching { repo.settings.first() }.getOrNull()
            if (settings == null) {
                filtered
            } else {
                filtered.map { printer ->
                    runCatching {
                        repo.testPrinter(printer, settings, saveResult = true)
                        db.printerDao().getById(printer.id) ?: printer
                    }.getOrElse { printer }
                }
            }
        }
        latest.mapNotNull { printer ->
            runCatching { toFrameworkPrinter(printer) }.getOrNull()
        }
    }

    private suspend fun processQueuedJob(printJob: PrintJob) {
        if (printJob.isCancelled) return
        val frameworkId = printJob.info.printerId ?: error("معرّف الطابعة مفقود")
        val printerId = frameworkId.localId
        val printer = db.printerDao().getById(printerId) ?: error("لم يتم العثور على الطابعة")
        val pageSelection = selectedPagesFromFramework(printJob.info.pages)
        val pageRangeText = pagesToRangeText(pageSelection)
        updateFrameworkJobState(printJob, progress = 0.14f, status = "جارٍ التجهيز")

        val tempFile = spoolToTempFile(printJob)
        var selectedTemp: File? = null
        try {
            val prepared = if (pageSelection.isEmpty()) {
                PreparedPrintFile(
                    displayName = printJob.info.label.toString().ifBlank { "مهمة-طباعة-أندرويد.pdf" },
                    mimeType = "application/pdf",
                    sizeBytes = tempFile.length(),
                    tempFile = tempFile,
                    pageCount = null
                )
            } else {
                PrintDocumentHelper.createFilteredPdfFileFromFile(
                    context = this,
                    sourceFile = tempFile,
                    selectedPages = pageSelection,
                    displayName = printJob.info.label.toString().ifBlank { "مهمة-طباعة-أندرويد.pdf" }
                ) ?: error("تعذر تطبيق نطاق الصفحات من النظام على ملف PDF المُجهز")
            }
            updateFrameworkJobState(printJob, progress = 0.42f, status = "جارٍ تجهيز طلب الطباعة")
            if (prepared.tempFile != null && prepared.tempFile != tempFile) {
                selectedTemp = prepared.tempFile
            }

            val payload = payloadFromJob(printJob, printer, pageRangeText)
            val protocol = printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol))
            val support = resolvePrintOptionSupport(
                printer = printer,
                protocol = protocol,
                hasPdfPageSelection = pageSelection.isNotEmpty()
            )
            val isFiltered = selectedTemp != null && prepared.tempFile != null && prepared.tempFile != tempFile
            val plan = buildCanonicalPrintPlan(
                printer = printer,
                selectedProtocol = protocol,
                requestedPayload = payload,
                executionPath = PrintExecutionPath.ANDROID_PRINT_SERVICE,
                sourceUris = emptyList(),
                selectedPages = pageSelection,
                totalPages = prepared.pageCount ?: 0,
                pageRangeText = pageRangeText,
                support = support,
                preparedDocuments = listOf(
                    CanonicalPreparedDocument.fromPreparedFile(
                        file = prepared,
                        fromPageFiltering = isFiltered
                    )
                ),
                requestId = payload.requestTraceId.ifBlank {
                    "APS-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}"
                }
            )
            val settings = runCatching { repo.settings.first().copy(vendorFallbackEnabled = false) }.getOrNull()
            updateFrameworkJobState(printJob, progress = 0.72f, status = "جارٍ الطباعة")
            repo.submitCanonicalPrintPlan(
                printer = printer,
                plan = plan,
                currentSettings = settings
            ).getOrThrow()
        } finally {
            selectedTemp?.let { temp ->
                if (temp.exists()) {
                    runCatching { temp.delete() }
                }
            }
            if (tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
    }

    private fun spoolToTempFile(printJob: PrintJob): File {
        val document = printJob.document
        val descriptor = document.data ?: error("تدفق بيانات الطباعة مفقود")
        val file = File(cacheDir, "tolbaprint_spool_${System.currentTimeMillis()}.pdf")
        descriptor.use { pfd ->
            FileInputStream(pfd.fileDescriptor).use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
            }
        }
        return file
    }

    private fun payloadFromJob(printJob: PrintJob, printer: PrinterDevice, pageRange: String): PrintPayload {
        val attributes = printJob.info.attributes
        val mediaSize = attributes.mediaSize
        val colorMode = when (attributes.colorMode) {
            PrintAttributes.COLOR_MODE_MONOCHROME -> ColorMode.MONO
            PrintAttributes.COLOR_MODE_COLOR -> ColorMode.COLOR
            else -> ColorMode.AUTO
        }
        val duplexMode = when (attributes.duplexMode) {
            PrintAttributes.DUPLEX_MODE_LONG_EDGE -> DuplexMode.DUPLEX_LONG
            PrintAttributes.DUPLEX_MODE_SHORT_EDGE -> DuplexMode.DUPLEX_SHORT
            else -> DuplexMode.SIMPLEX
        }
        val orientation = if (mediaSize?.isPortrait == false) PageOrientation.LANDSCAPE else PageOrientation.PORTRAIT
        val availableSizes = resolvedPaperSizes(printer)
        val paperSize = mapFrameworkPaper(mediaSize?.id)
            .takeIf { availableSizes.contains(it) }
            ?: availableSizes.firstOrNull()
            ?: PaperSize.A4
        val quality = qualityFromResolution(attributes.resolution)
        val copies = printJob.info.copies.coerceAtLeast(1)
        val traceId = "APS-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}"

        return PrintPayload(
            protocol = printer.resolveRequestedProtocol(safeProtocol(printer.defaultProtocol)),
            paperSource = safePaperSource(printer.defaultPaperSource),
            copies = copies,
            orientation = orientation,
            paperSize = paperSize,
            quality = quality,
            colorMode = colorMode,
            duplexMode = duplexMode,
            margins = "خدمة طباعة النظام",
            pageRange = pageRange,
            scalingMode = "ملاءمة الصفحة",
            requestTraceId = traceId
        )
    }

    private fun toFrameworkPrinter(printer: PrinterDevice): PrinterInfo {
        val printerId = generatePrinterId(printer.id)
        val capsBuilder = PrinterCapabilitiesInfo.Builder(printerId)
        val sizes = resolvedPaperSizes(printer)
        val defaultSize = sizes.firstOrNull() ?: PaperSize.A4
        sizes.distinct().ifEmpty { listOf(PaperSize.A4) }.forEach {
            capsBuilder.addMediaSize(it.toMediaSize(), it == defaultSize)
        }
        val maxResolution = resolvedResolutions(printer)
            .maxOrNull()
            ?.coerceAtLeast(300)
            ?: 600
        capsBuilder.addResolution(
            PrintAttributes.Resolution("tolbaprint_r_$maxResolution", "$maxResolution DPI", maxResolution, maxResolution),
            true
        )
        capsBuilder.setMinMargins(PrintAttributes.Margins.NO_MARGINS)

        val colors = resolvedColorModes(printer)
        val supportsColor = colors.any { it == ColorMode.COLOR || it == ColorMode.AUTO }
        val supportedColorModes = if (supportsColor) {
            PrintAttributes.COLOR_MODE_MONOCHROME or PrintAttributes.COLOR_MODE_COLOR
        } else {
            PrintAttributes.COLOR_MODE_MONOCHROME
        }
        val defaultColorMode = if (supportsColor) PrintAttributes.COLOR_MODE_COLOR else PrintAttributes.COLOR_MODE_MONOCHROME
        capsBuilder.setColorModes(supportedColorModes, defaultColorMode)

        val duplexModes = resolvedDuplexModes(printer)
        val supportsDuplex = duplexModes.any { it == DuplexMode.DUPLEX_LONG || it == DuplexMode.DUPLEX_SHORT }
        val supportedDuplex = if (supportsDuplex) {
            PrintAttributes.DUPLEX_MODE_NONE or PrintAttributes.DUPLEX_MODE_LONG_EDGE or PrintAttributes.DUPLEX_MODE_SHORT_EDGE
        } else {
            PrintAttributes.DUPLEX_MODE_NONE
        }
        capsBuilder.setDuplexModes(supportedDuplex, if (supportsDuplex) PrintAttributes.DUPLEX_MODE_LONG_EDGE else PrintAttributes.DUPLEX_MODE_NONE)

        val truthState = printer.onlineTruth.ifBlank { printer.status }
        val status = when {
            truthState.equals("OFFLINE", true) || truthState.equals("UNSUPPORTED", true) -> PrinterInfo.STATUS_UNAVAILABLE
            truthState.equals("DEGRADED", true) || truthState.equals("BUSY", true) || truthState.equals("PRINTING", true) -> PrinterInfo.STATUS_BUSY
            truthState.equals("UNKNOWN", true) || truthState.equals("NOT_REPORTED", true) -> PrinterInfo.STATUS_BUSY
            else -> PrinterInfo.STATUS_IDLE
        }

        val displayName = printer.customName.ifBlank { printer.name }
        val descriptionParts = mutableListOf<String>()
        descriptionParts += printer.ip
        if (printer.modelHint.isNotBlank()) descriptionParts += printer.modelHint
        if (printer.endpointClassification.isNotBlank()) descriptionParts += printer.endpointClassification
        if (printer.lastSeen > 0L) descriptionParts += "آخر ظهور ${formatRelativeSeconds(printer.lastSeen)}"
        val description = descriptionParts.joinToString(" | ")

        return PrinterInfo.Builder(printerId, displayName, status)
            .setDescription(description.ifBlank { "طابعة مُدارة بواسطة TolbaPrint" })
            .setCapabilities(capsBuilder.build())
            .build()
    }

    private fun mapFrameworkPaper(id: String?): PaperSize {
        return when (id) {
            PrintAttributes.MediaSize.ISO_A4.id -> PaperSize.A4
            PrintAttributes.MediaSize.NA_LETTER.id -> PaperSize.LETTER
            PrintAttributes.MediaSize.NA_LEGAL.id -> PaperSize.LEGAL
            PrintAttributes.MediaSize.ISO_A5.id -> PaperSize.A5
            else -> PaperSize.A4
        }
    }

    private fun qualityFromResolution(resolution: PrintAttributes.Resolution?): PrintQuality {
        val dpi = max(resolution?.horizontalDpi ?: 0, resolution?.verticalDpi ?: 0)
        return when {
            dpi >= 1200 -> PrintQuality.HIGH
            dpi in 1..399 -> PrintQuality.DRAFT
            else -> PrintQuality.NORMAL
        }
    }

    private fun resolvedPaperSizes(printer: PrinterDevice): List<PaperSize> {
        val direct = parsePaperSizes(printer.supportedPaperSizes).distinct()
        if (direct.isNotEmpty()) return direct
        return parseCapabilityArray(printer.capabilitiesJson, "paperSizes", "media-supported", "mediaSizes")
            .mapNotNull { token ->
                val t = token.trim().lowercase(Locale.US)
                when {
                    t.contains("a4") || t.contains("iso_a4") -> PaperSize.A4
                    t.contains("letter") || t.contains("na_letter") -> PaperSize.LETTER
                    t.contains("legal") || t.contains("na_legal") -> PaperSize.LEGAL
                    t.contains("a5") || t.contains("iso_a5") -> PaperSize.A5
                    else -> null
                }
            }
            .distinct()
    }

    private fun resolvedColorModes(printer: PrinterDevice): List<ColorMode> {
        val direct = parseColorModes(printer.supportedColorModes).distinct()
        if (direct.isNotEmpty()) return direct
        return parseCapabilityArray(printer.capabilitiesJson, "colorModes", "print-color-mode-supported")
            .mapNotNull { token ->
                val t = token.trim().lowercase(Locale.US)
                when {
                    t.contains("mono") || t.contains("grayscale") || t.contains("black") -> ColorMode.MONO
                    t.contains("color") -> ColorMode.COLOR
                    t.contains("auto") -> ColorMode.AUTO
                    else -> null
                }
            }
            .distinct()
    }

    private fun resolvedDuplexModes(printer: PrinterDevice): List<DuplexMode> {
        val direct = parseDuplexModes(printer.supportedDuplexModes).distinct()
        if (direct.isNotEmpty()) return direct
        return parseCapabilityArray(printer.capabilitiesJson, "duplexModes", "sides-supported")
            .mapNotNull { token ->
                val t = token.trim().lowercase(Locale.US)
                when {
                    t.contains("one-sided") || t.contains("simplex") || t.contains("off") -> DuplexMode.SIMPLEX
                    t.contains("two-sided-long-edge") || t.contains("duplex_long") || t.contains("long") -> DuplexMode.DUPLEX_LONG
                    t.contains("two-sided-short-edge") || t.contains("duplex_short") || t.contains("short") -> DuplexMode.DUPLEX_SHORT
                    t.contains("auto") -> DuplexMode.AUTO
                    else -> null
                }
            }
            .distinct()
    }

    private fun resolvedResolutions(printer: PrinterDevice): List<Int> {
        val direct = printer.supportedResolutions
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it > 0 }
            .distinct()
        if (direct.isNotEmpty()) return direct
        return parseCapabilityArray(printer.capabilitiesJson, "resolutions")
            .mapNotNull { token -> token.trim().toIntOrNull() }
            .filter { it > 0 }
            .distinct()
    }

    private fun parseCapabilityArray(capabilitiesJson: String, vararg keys: String): List<String> {
        val obj = runCatching { JSONObject(capabilitiesJson) }.getOrNull() ?: return emptyList()
        return keys.firstNotNullOfOrNull { key ->
            when (val value = obj.opt(key)) {
                is JSONArray -> buildList {
                    for (index in 0 until value.length()) {
                        value.optString(index).trim().takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }.takeIf { it.isNotEmpty() }
                is String -> value
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .takeIf { it.isNotEmpty() }
                else -> null
            }
        }.orEmpty()
    }

    private fun selectedPagesFromFramework(pages: Array<PageRange>?): Set<Int> {
        if (pages == null || pages.isEmpty()) return emptySet()
        if (pages.any { it.start == PageRange.ALL_PAGES.start && it.end == PageRange.ALL_PAGES.end }) return emptySet()
        val selected = linkedSetOf<Int>()
        pages.forEach { range ->
            val start = max(range.start, 0)
            val end = max(range.end, start)
            for (index in start..end) {
                selected += (index + 1)
            }
        }
        return selected
    }

    private fun pagesToRangeText(pages: Set<Int>): String {
        if (pages.isEmpty()) return "All"
        val sorted = pages.toList().sorted()
        val chunks = mutableListOf<String>()
        var start = sorted.first()
        var previous = start
        for (index in 1 until sorted.size) {
            val current = sorted[index]
            if (current == previous + 1) {
                previous = current
            } else {
                chunks += if (start == previous) "$start" else "$start-$previous"
                start = current
                previous = current
            }
        }
        chunks += if (start == previous) "$start" else "$start-$previous"
        return chunks.joinToString(",")
    }

    private fun formatRelativeSeconds(timestamp: Long): String {
        val deltaSeconds = ((System.currentTimeMillis() - timestamp) / 1000L).coerceAtLeast(0L)
        return when {
            deltaSeconds < 60L -> "منذ ${deltaSeconds}ث"
            deltaSeconds < 3600L -> "منذ ${deltaSeconds / 60L}د"
            deltaSeconds < 86400L -> "منذ ${deltaSeconds / 3600L}س"
            else -> "منذ ${deltaSeconds / 86400L}ي"
        }
    }

    private fun updateFrameworkJobState(printJob: PrintJob, progress: Float, status: String) {
        runCatching { printJob.setProgress(progress.coerceIn(0f, 1f)) }
        runCatching { printJob.setStatus(status) }
    }

    private fun PaperSize.toMediaSize(): PrintAttributes.MediaSize {
        return when (this) {
            PaperSize.A4 -> PrintAttributes.MediaSize.ISO_A4
            PaperSize.LETTER -> PrintAttributes.MediaSize.NA_LETTER
            PaperSize.LEGAL -> PrintAttributes.MediaSize.NA_LEGAL
            PaperSize.A5 -> PrintAttributes.MediaSize.ISO_A5
        }
    }
}

private class TolbaDiscoverySession(
    private val service: TolbaPrintSystemService
) : PrinterDiscoverySession() {
    override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>) {
        runCatching { addPrinters(service.getPrinterInfos(refreshStatus = false)) }
    }

    override fun onStopPrinterDiscovery() = Unit

    override fun onValidatePrinters(printerIds: MutableList<PrinterId>) {
        val locals = printerIds.mapNotNull { it.localId }.toSet()
        runCatching { addPrinters(service.getPrinterInfos(locals, refreshStatus = true)) }
    }

    override fun onStartPrinterStateTracking(printerId: PrinterId) {
        val local = printerId.localId
        runCatching { addPrinters(service.getPrinterInfos(setOf(local), refreshStatus = true)) }
    }

    override fun onStopPrinterStateTracking(printerId: PrinterId) = Unit
    override fun onDestroy() = Unit
}
