package com.mtolba.printerhubpro.camera

import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 52.26: the scanner asks for both formats.
 *
 * DocScannerOptions.build() is the only input the camera flow gives the scanner client, and it takes its
 * formats from requestedFormats(), so pinning the list pins what the call site actually asks for. Drop JPEG
 * and the delete card has no page files to work on, which is the failure that looks like a working scan.
 */
class DocScannerOptionsTest {

    @Test
    fun bothDocumentedFormatsAreRequested() {
        val formats = DocScannerOptions.requestedFormats()
        assertEquals(2, formats.size)
        assertTrue(
            "the PDF is what prints",
            formats.contains(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
        )
        assertTrue(
            "the JPEGs are the pages a person can remove",
            formats.contains(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
        )
    }
}
