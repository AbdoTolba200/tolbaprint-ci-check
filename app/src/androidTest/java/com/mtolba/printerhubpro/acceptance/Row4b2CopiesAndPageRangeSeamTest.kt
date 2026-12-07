package com.mtolba.printerhubpro.acceptance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.printing.buildIppJobAttributePlan
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.printing.ippCopiesDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 4b2 seam test on a device: copies ownership and page-range ownership, through the real bridge.
 *
 * The rules are proved on the JVM by the Rust tests
 * (copies_fallback_fires_only_when_the_endpoint_demonstrably_cannot_honour_copies,
 * a_silent_endpoint_never_triggers_per_copy_compounding,
 * the_page_range_is_the_filtered_document_when_one_exists). What only a device test can show is the
 * composition that used to be asserted end to end in PrintOwnershipMatrixTest and was dropped when
 * its two halves moved: effectivePageRange rewrites the payload, and THEN the attribute plan is
 * built from the rewritten payload. Restored here rather than in Rust, because it is the seam
 * between the two calls that is being asserted, not either rule.
 *
 * Status: written, not compiled, not run here (no Android SDK in this sandbox).
 */
@RunWith(AndroidJUnit4::class)
class Row4b2CopiesAndPageRangeSeamTest {

    private fun payload(pageRange: String) = PrintPayload(
        protocol = PrinterProtocol.AUTO,
        paperSource = PaperSource.TRAY1,
        copies = 2,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "",
        scalingMode = "Fit to page",
        pageRange = pageRange
    )

    @Test
    fun aFilteredDocumentRewritesThePayloadAndThePlanThenCarriesNoRange() {
        // A pre-filtered document IS the selection: the range must not travel twice.
        val range = RustNetBridge.effectivePageRange(
            hasPreparedFilteredDocument = true,
            pageRangeText = "2-3",
            payloadPageRange = "2-3"
        )
        assertEquals("All", range)
        val submitted = payload("2-3").copy(pageRange = range)
        assertEquals("", buildIppJobAttributePlan(submitted).pageRange)
    }

    @Test
    fun anUnfilteredDocumentKeepsItsRangeOnTheAttribute() {
        val range = RustNetBridge.effectivePageRange(
            hasPreparedFilteredDocument = false,
            pageRangeText = "1-5",
            payloadPageRange = "1-5"
        )
        assertEquals("1-5", range)
        assertEquals("1-5", buildIppJobAttributePlan(payload("1-5").copy(pageRange = range)).pageRange)
    }

    @Test
    fun theCopiesDecisionComesBackInTheShapeTheAppConsumes() {
        // Demonstrable non-support: one copy in the attribute, and 2..3 as separate jobs.
        val fallback = ippCopiesDecision(3, copiesSupportedReported = true, supportsRequestedCopies = false)
        assertEquals(1, fallback.effectiveCopies)
        assertTrue(fallback.fallbackAuthorized)
        assertEquals(2..3, fallback.fallbackCopies)

        // Silence is not evidence: the requested count goes out and nothing is compounded.
        val silent = ippCopiesDecision(3, copiesSupportedReported = false, supportsRequestedCopies = false)
        assertEquals(3, silent.effectiveCopies)
        assertFalse(silent.fallbackAuthorized)
        assertEquals(IntRange.EMPTY, silent.fallbackCopies)
    }
}
