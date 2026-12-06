package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.ai.SmartAdvisor
import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.onlineState
import com.mtolba.printerhubpro.model.paperState
import com.mtolba.printerhubpro.model.tonerState
import com.mtolba.printerhubpro.printing.PrintSetupState
import com.mtolba.printerhubpro.printing.reportedLoadedMedia
import com.mtolba.printerhubpro.printing.reportedMediaDefault
import java.util.Locale

/** Maps app state to brain facts. Android-side adapter: compiled and tested by CI, not by the standalone harness. */
object BrainFacts {
    fun printer(p: PrinterDevice): PrinterFacts {
        val reportedDefault = reportedMediaDefault(p.capabilitiesJson)
        val loaded = reportedLoadedMedia(p.capabilitiesJson)
        return PrinterFacts(
            id = p.id,
            supportedPaperSources = p.supportedPaperSources,
            supportedPaperSizes = p.supportedPaperSizes,
            supportedColorModes = p.supportedColorModes,
            supportedDuplexModes = p.supportedDuplexModes,
            supportedQualities = p.supportedQualities,
            online = p.onlineState(),
            paperIssue = p.paperState().let { it == PaperTelemetryState.EMPTY || it == PaperTelemetryState.JAMMED },
            lowToner = p.tonerState() == ConsumableState.LOW,
            recommendedProtocol = SmartAdvisor.recommendedProtocol(p),
            readiness = SmartAdvisor.readinessScore(p),
            defaultPaperSize = reportedDefault.media,
            defaultPaperSizeSource = if (reportedDefault.reported) {
                DefaultPaperSizeSource.PRINTER_SAID
            } else {
                DefaultPaperSizeSource.NOT_REPORTED
            },
            loadedMedia = loaded.media,
            loadedMediaReported = loaded.reported
        )
    }

    fun doc(state: PrintSetupState): DocFacts {
        val formats = state.documentPreview.fileNames.map { formatOf(it) }.distinct()
        return DocFacts(
            format = formats.singleOrNull() ?: FileFormat.OTHER,
            pageCount = state.pageSelection.totalPages,
            fileCount = state.documentInput.uris.size
        )
    }

    fun current(state: PrintSetupState): SettingsChoice = SettingsChoice(
        paperSize = state.paperSize,
        colorMode = state.colorMode,
        duplexMode = state.duplexMode,
        quality = state.quality,
        paperSource = state.paperSource,
        copies = state.copies
    )

    fun formatOf(fileName: String): FileFormat = when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "pdf" -> FileFormat.PDF
        "jpg", "jpeg", "png", "heic", "heif", "webp", "bmp", "gif" -> FileFormat.IMAGE
        "doc", "docx" -> FileFormat.DOCX
        "xls", "xlsx" -> FileFormat.XLSX
        "ppt", "pptx" -> FileFormat.PPTX
        "txt" -> FileFormat.TEXT
        else -> FileFormat.OTHER
    }
}
