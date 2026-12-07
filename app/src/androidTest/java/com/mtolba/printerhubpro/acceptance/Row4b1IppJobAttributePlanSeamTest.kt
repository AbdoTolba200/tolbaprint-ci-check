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
import com.mtolba.printerhubpro.printing.AttributeCheck
import com.mtolba.printerhubpro.printing.AttributeCheckStatus
import com.mtolba.printerhubpro.printing.ReportedPrintKeywords
import com.mtolba.printerhubpro.printing.buildIppJobAttributePlan
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 4b1 seam test on a device: one representative payload, the real JNI call, the whole plan back.
 *
 * The rules are proved on the JVM by the Rust tests (no_report_at_all_leaves_every_attribute_
 * exactly_as_it_was, a_reported_keyword_is_matched_and_sent, a_keyword_the_printer_did_not_report_
 * is_dropped_and_never_sent, quality_is_compared_by_the_number_the_device_reports,
 * orientation_is_uncheckable_and_still_sent, the_scaling_ladder_is_the_apps_own_table,
 * the_page_range_is_blank_for_all_and_for_a_pre_filtered_document,
 * copies_are_sanitized_once_and_the_override_wins). What only this test can show is the
 * marshalling: that the payload's fields survive the JSON round trip and the plan and its
 * attribute-check list come back in the order and the shape the app consumes.
 *
 * Status: written, not compiled, not run here (no Android SDK in this sandbox).
 */
@RunWith(AndroidJUnit4::class)
class Row4b1IppJobAttributePlanSeamTest {

    @Test
    fun theRepresentativePayloadComesBackAsThePlanTheEngineDecided() {
        val payload = PrintPayload(
            protocol = PrinterProtocol.AUTO,
            paperSource = PaperSource.MP,
            copies = 3,
            orientation = PageOrientation.LANDSCAPE,
            paperSize = PaperSize.A4,
            quality = PrintQuality.HIGH,
            colorMode = ColorMode.COLOR,
            duplexMode = DuplexMode.DUPLEX_LONG,
            margins = "Default",
            scalingMode = "Fill",
            pageRange = "2-3",
            mediaType = "Photo"
        )
        val plan = buildIppJobAttributePlan(
            payload,
            reportedScalings = setOf("fit", "fill"),
            reportedKeywords = ReportedPrintKeywords(
                sides = setOf("one-sided"),
                qualities = setOf("3", "4", "5")
            )
        )

        assertEquals(3, plan.copies)
        assertEquals("2-3", plan.pageRange)
        assertEquals("iso_a4_210x297mm", plan.media)
        // MP is by-pass-tray on the wire - the registered PWG media-source - never manual, and
        // never "multipurpose", which is not a registered value.
        assertEquals("by-pass-tray", plan.mediaSource)
        // The printer reported sides and did not list this one: dropped, never sent anyway.
        assertEquals("", plan.sides)
        assertEquals("color", plan.printColorMode)
        assertEquals(5, plan.printQuality)
        assertEquals("fill", plan.printScaling)
        assertEquals("", plan.scalingNote)
        assertEquals("Default", plan.marginsPreset)
        assertEquals("landscape", plan.orientation)
        assertEquals("photographic", plan.mediaType)

        // One entry per attribute the plan was about to send, in the order the engine writes them.
        assertEquals(
            listOf(
                AttributeCheck("media", "iso_a4_210x297mm", AttributeCheckStatus.SILENCE),
                AttributeCheck("mediaSource", "by-pass-tray", AttributeCheckStatus.SILENCE),
                AttributeCheck("sides", "two-sided-long-edge", AttributeCheckStatus.NOT_IN_REPORT),
                AttributeCheck("printColorMode", "color", AttributeCheckStatus.SILENCE),
                AttributeCheck("printQuality", "5", AttributeCheckStatus.MATCHED),
                AttributeCheck("mediaType", "photographic", AttributeCheckStatus.SILENCE),
                AttributeCheck("orientation", "landscape", AttributeCheckStatus.NOT_CHECKABLE)
            ),
            plan.attributeChecks
        )
    }
}
