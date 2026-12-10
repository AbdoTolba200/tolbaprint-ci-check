package com.mtolba.printerhubpro.printing

import android.content.Context
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import java.io.File

object AndroidPrintDispatcher {
    fun printFile(
        context: Context,
        file: File,
        jobName: String = file.name,
        attributes: PrintAttributes = PrintAttributes.Builder().build(),
        /** Spec 8.11 / 8.20: PrintPayload.rotationDegrees. 0 prints the pages as they are. */
        rotationDegrees: Int = 0
    ) {
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        manager.print(jobName, TolbaPrintDocumentAdapter(file, jobName, rotationDegrees), attributes)
    }

    fun cacheAndPrintUri(
        context: Context,
        uri: Uri,
        fallbackName: String = "TolbaPrint_Document",
        attributes: PrintAttributes = PrintAttributes.Builder().build(),
        rotationDegrees: Int = 0
    ): Result<File> = runCatching {
        val resolver = context.contentResolver
        val name = resolver.getType(uri)?.substringAfterLast('/')?.let { "$fallbackName.$it" } ?: fallbackName
        val outFile = File(context.cacheDir, name)
        resolver.openInputStream(uri)?.use { input ->
            outFile.outputStream().use { output -> input.copyTo(output) }
            // 50.85: a key, not a sentence. The screen words it in the language on screen.
        } ?: error("SOURCE_DOCUMENT_UNREADABLE")
        printFile(context, outFile, outFile.name, attributes, rotationDegrees)
        outFile
    }

    fun attributesFromPayload(payload: PrintPayload): PrintAttributes {
        // UNKNOWN: the media size / resolution are not set at all, so the platform picks. If the
        // framework rejects a job without them that is an honest failure at print time; A4 is not
        // invented to avoid it.
        val media: PrintAttributes.MediaSize? = when (payload.paperSize) {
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
            PaperSize.UNKNOWN -> null
        }
        val resolutionDpi: Int? = when (payload.quality) {
            PrintQuality.DRAFT -> 300
            PrintQuality.NORMAL -> 600
            PrintQuality.HIGH -> 1200
            PrintQuality.UNKNOWN -> null
        }
        if (media == null || resolutionDpi == null) {
            android.util.Log.i(
                "AndroidPrintDispatcher",
                "framework attributes: paperSize=${payload.paperSize} quality=${payload.quality}; " +
                    "UNKNOWN values are not set (platform default)"
            )
        }
        val builder = PrintAttributes.Builder()
        if (media != null) {
            builder.setMediaSize(
                if (payload.orientation == PageOrientation.LANDSCAPE) {
                    media.asLandscape()
                } else {
                    media.asPortrait()
                }
            )
        }
        if (resolutionDpi != null) {
            builder.setResolution(
                PrintAttributes.Resolution(
                    "tolbaprint_${resolutionDpi}dpi",
                    "$resolutionDpi DPI",
                    resolutionDpi,
                    resolutionDpi
                )
            )
        }
        // 34.26: the framework applies the margin, the printer said nothing about it - that is the
        // Android path's whole character, which is why MarginPolicy labels it APP_CHOSEN and never
        // PRINTER_ADVERTISED. PrintAttributes measures in mils (thousandths of an inch), so the
        // millimetres are converted here and only here. NO_MARGINS is not "absent": it is an explicit
        // zero-margin attribute, and on this path it is what both an absent margin and a request of
        // 0 mm produce - the framework has no third state, which is exactly the limitation that makes
        // this path APP_CHOSEN and never PRINTER_ADVERTISED. The IPP path can carry the number (it
        // does not send it yet); the byte-only path cannot carry it and refuses with PATH_CANNOT_CARRY
        // rather than sending zero.
        val marginMm = payload.marginMm
        builder.setMinMargins(
            if (marginMm == null) PrintAttributes.Margins.NO_MARGINS
            else {
                val mils = Math.round(marginMm * 1000f / 25.4f)
                PrintAttributes.Margins(mils, mils, mils, mils)
            }
        )

        val colorMode = when (payload.colorMode) {
            ColorMode.MONO -> PrintAttributes.COLOR_MODE_MONOCHROME
            ColorMode.COLOR -> PrintAttributes.COLOR_MODE_COLOR
            // How the platform renders the page, not a printer capability: never an IPP print-color-mode or PJL RENDERMODE.
            ColorMode.AUTO -> PrintAttributes.COLOR_MODE_COLOR
        }
        builder.setColorMode(colorMode)

        val duplexMode = when (payload.duplexMode) {
            DuplexMode.DUPLEX_LONG -> PrintAttributes.DUPLEX_MODE_LONG_EDGE
            DuplexMode.DUPLEX_SHORT -> PrintAttributes.DUPLEX_MODE_SHORT_EDGE
            // How the platform renders the page, not a printer capability: never an IPP sides value or PJL DUPLEX line.
            DuplexMode.SIMPLEX, DuplexMode.AUTO -> PrintAttributes.DUPLEX_MODE_NONE
        }
        builder.setDuplexMode(duplexMode)
        return builder.build()
    }
}
