package com.mtolba.printerhubpro.camera

import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions

/**
 * Row 52.26: the scanner asks for both result formats, which is what Google documents for the document
 * scanner and what their own sample requests.
 *
 * The PDF is what prints; the JPEGs are the pages a person can remove. Asking for the PDF alone leaves
 * nothing to delete and nothing to rebuild from, and asking for the JPEGs alone would print a re-encoded
 * file for a scan nobody edited. Kept here as one list so the scanner options and the test read the same
 * declaration instead of the test reading a copy of it.
 */
object DocScannerFormats {
    val formats: IntArray = intArrayOf(
        GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
        GmsDocumentScannerOptions.RESULT_FORMAT_PDF
    )
}
