package com.mtolba.printerhubpro.camera

import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions

/**
 * Row 52.26: the one place that decides how the document scanner is configured.
 *
 * [build] is the only thing the camera flow passes to the scanner client, so whatever [requestedFormats]
 * says is what actually runs - a test that pins the formats pins the call site's input by construction
 * instead of standing next to it and hoping the call site agrees.
 *
 * Both formats, which is what Google documents for this scanner and what their own sample requests: the
 * PDF is what prints, the JPEGs are the pages a person can remove. Asking for the PDF alone leaves nothing
 * to delete and nothing to rebuild from, and asking for the JPEGs alone would print a re-encoded file for
 * a scan nobody edited.
 */
object DocScannerOptions {

    const val PAGE_LIMIT = 10

    /** The formats the scanner is asked for. The PDF prints; the JPEGs are the deletable pages. */
    fun requestedFormats(): List<Int> = listOf(
        GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
        GmsDocumentScannerOptions.RESULT_FORMAT_PDF
    )

    fun build(): GmsDocumentScannerOptions {
        val formats = requestedFormats()
        require(formats.isNotEmpty()) { "the scanner needs at least one result format" }
        return GmsDocumentScannerOptions.Builder()
            // This feature is for photographing a page, so importing one is not offered here.
            .setGalleryImportAllowed(false)
            .setPageLimit(PAGE_LIMIT)
            // The builder's signature is setResultFormats(int first, int... more) - not one vararg - so
            // the first format is passed on its own and the rest are spread. A spread of the whole list
            // does not compile against it, which is what #139 hit.
            .setResultFormats(formats.first(), *formats.drop(1).toIntArray())
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
    }
}
