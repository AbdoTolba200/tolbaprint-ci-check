package com.mtolba.printerhubpro.camera

import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 52.26: the scanner asks for both formats.
 *
 * This pins the list the scanner options are built from, not the call itself: drop JPEG from
 * [DocScannerFormats.formats] and the delete card has no page files to work on, which is exactly the
 * failure that looks like a working scan.
 */
class DocScannerFormatsTest {

    @Test
    fun bothDocumentedFormatsAreRequested() {
        val formats = DocScannerFormats.formats.toList()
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
