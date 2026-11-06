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
        attributes: PrintAttributes = PrintAttributes.Builder().build()
    ) {
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        manager.print(jobName, TolbaPrintDocumentAdapter(file, jobName), attributes)
    }

    fun cacheAndPrintUri(
        context: Context,
        uri: Uri,
        fallbackName: String = "TolbaPrint_Document",
        attributes: PrintAttributes = PrintAttributes.Builder().build()
    ): Result<File> = runCatching {
        val resolver = context.contentResolver
        val name = resolver.getType(uri)?.substringAfterLast('/')?.let { "$fallbackName.$it" } ?: fallbackName
        val outFile = File(context.cacheDir, name)
        resolver.openInputStream(uri)?.use { input ->
            outFile.outputStream().use { output -> input.copyTo(output) }
        } ?: error("تعذر فتح المستند المصدر")
        printFile(context, outFile, outFile.name, attributes)
        outFile
    }

    fun attributesFromPayload(payload: PrintPayload): PrintAttributes {
        val media = when (payload.paperSize) {
            PaperSize.A4 -> PrintAttributes.MediaSize.ISO_A4
            PaperSize.LETTER -> PrintAttributes.MediaSize.NA_LETTER
            PaperSize.LEGAL -> PrintAttributes.MediaSize.NA_LEGAL
            PaperSize.A5 -> PrintAttributes.MediaSize.ISO_A5
        }
        val resolutionDpi = when (payload.quality) {
            PrintQuality.DRAFT -> 300
            PrintQuality.NORMAL -> 600
            PrintQuality.HIGH -> 1200
        }
        val builder = PrintAttributes.Builder()
            .setMediaSize(
                if (payload.orientation == PageOrientation.LANDSCAPE) {
                    media.asLandscape()
                } else {
                    media.asPortrait()
                }
            )
            .setResolution(
                PrintAttributes.Resolution(
                    "tolbaprint_${resolutionDpi}dpi",
                    "$resolutionDpi DPI",
                    resolutionDpi,
                    resolutionDpi
                )
            )
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)

        val colorMode = when (payload.colorMode) {
            ColorMode.MONO -> PrintAttributes.COLOR_MODE_MONOCHROME
            ColorMode.COLOR -> PrintAttributes.COLOR_MODE_COLOR
            ColorMode.AUTO -> PrintAttributes.COLOR_MODE_COLOR
        }
        builder.setColorMode(colorMode)

        val duplexMode = when (payload.duplexMode) {
            DuplexMode.DUPLEX_LONG -> PrintAttributes.DUPLEX_MODE_LONG_EDGE
            DuplexMode.DUPLEX_SHORT -> PrintAttributes.DUPLEX_MODE_SHORT_EDGE
            DuplexMode.SIMPLEX, DuplexMode.AUTO -> PrintAttributes.DUPLEX_MODE_NONE
        }
        builder.setDuplexMode(duplexMode)
        return builder.build()
    }
}
