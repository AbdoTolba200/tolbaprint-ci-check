package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class PrintJobNeedsBuilderPayloadTest {
    private fun payload(
        copies: Int = 1, paper: PaperSize = PaperSize.UNKNOWN, color: ColorMode = ColorMode.AUTO,
        duplex: DuplexMode = DuplexMode.AUTO, quality: PrintQuality = PrintQuality.UNKNOWN,
        orientation: PageOrientation = PageOrientation.PORTRAIT, mediaType: String = "Auto"
    ) = PrintPayload(
        protocol = PrinterProtocol.AUTO, paperSource = PaperSource.AUTO, copies = copies, orientation = orientation,
        paperSize = paper, quality = quality, colorMode = color, duplexMode = duplex, margins = "Normal", mediaType = mediaType
    )

    @Test fun `nothing chosen and nothing counted records null, never a default`() {
        val n = PrintJobNeedsBuilder.record(payload(), null, null)
        assertNull(n.pages); assertNull(n.selectedPages); assertNull(n.colorContent); assertNull(n.mediaSize)
        assertNull(n.mediaType); assertNull(n.quality); assertNull(n.pageSizes); assertNull(n.pageSizesIncludeUnknown)
        assertEquals(false, n.wantsDuplex)
        assertEquals("portrait", n.orientation)
    }

    @Test fun `chosen values are recorded as sent and zero counts are not counts`() {
        val n = PrintJobNeedsBuilder.record(
            payload(copies = 5000, paper = PaperSize.A4, color = ColorMode.COLOR, duplex = DuplexMode.DUPLEX_LONG,
                quality = PrintQuality.HIGH, orientation = PageOrientation.LANDSCAPE, mediaType = "Plain"),
            0, 0
        )
        assertEquals(999, n.copies); assertEquals(true, n.colorContent); assertEquals(true, n.wantsDuplex)
        assertEquals("landscape", n.orientation); assertEquals("Plain", n.mediaType)
        assertEquals(MediaSizeKey.canonical("A4"), n.mediaSize); assertEquals("high", n.quality)
        assertNull(n.pages); assertNull(n.selectedPages)
    }

    @Test fun `page counts and a partial page size sample are kept and flagged`() {
        val n = PrintJobNeedsBuilder.record(payload(), 10, 4, listOf("A4", UNKNOWN_PAGE_SIZE, "A4"))
        assertEquals(10, n.pages); assertEquals(4, n.selectedPages)
        assertEquals(listOf(MediaSizeKey.canonical("A4")), n.pageSizes)
        assertEquals(true, n.pageSizesIncludeUnknown)
        val none = PrintJobNeedsBuilder.record(payload(), 10, 4, listOf(UNKNOWN_PAGE_SIZE))
        assertNull(none.pageSizes); assertEquals(true, none.pageSizesIncludeUnknown)
    }
}
