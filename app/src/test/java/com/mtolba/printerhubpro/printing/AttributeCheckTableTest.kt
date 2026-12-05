package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.PrintPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 6.3 / 6.20: every keyword the plan sends is checked against what the printer reported, in
 * one table, and the three answers are kept apart. Silence is neither a yes nor a no, a positive
 * report that lacks the keyword is a no, and an attribute the engine stores no list for is
 * uncheckable rather than fine.
 */
class AttributeCheckTableTest {

    private fun payload(
        paperSize: PaperSize = PaperSize.A4,
        paperSource: PaperSource = PaperSource.TRAY1,
        duplexMode: DuplexMode = DuplexMode.AUTO,
        colorMode: ColorMode = ColorMode.AUTO,
        quality: PrintQuality = PrintQuality.NORMAL,
        mediaType: String = "Auto",
        orientation: PageOrientation = PageOrientation.PORTRAIT
    ) = PrintPayload(
        protocol = PrinterProtocol.AUTO,
        paperSource = paperSource,
        copies = 1,
        orientation = orientation,
        paperSize = paperSize,
        quality = quality,
        colorMode = colorMode,
        duplexMode = duplexMode,
        margins = "",
        scalingMode = "Fit to page",
        mediaType = mediaType
    )

    private fun IppJobAttributePlan.status(field: String) =
        attributeChecks.single { it.field == field }.status

    @Test
    fun `no report at all leaves every attribute exactly as it was`() {
        val plan = buildIppJobAttributePlan(payload())
        assertEquals("iso_a4_210x297mm", plan.media)
        assertEquals("tray-1", plan.mediaSource)
        assertEquals(4, plan.printQuality)
        assertEquals(AttributeCheckStatus.SILENCE, plan.status("media"))
        assertEquals(AttributeCheckStatus.SILENCE, plan.status("mediaSource"))
        assertEquals(AttributeCheckStatus.SILENCE, plan.status("printQuality"))
        assertTrue(plan.attributeChecks.none { it.status == AttributeCheckStatus.NOT_IN_REPORT })
    }

    @Test
    fun `a printer that listed nothing is silence, not a refusal`() {
        val plan = buildIppJobAttributePlan(payload(), reportedKeywords = ReportedPrintKeywords())
        assertEquals("iso_a4_210x297mm", plan.media)
        assertEquals("tray-1", plan.mediaSource)
        assertEquals(AttributeCheckStatus.SILENCE, plan.status("media"))
        assertEquals(AttributeCheckStatus.SILENCE, plan.status("mediaSource"))
    }

    @Test
    fun `a reported keyword is matched and sent`() {
        val plan = buildIppJobAttributePlan(
            payload(duplexMode = DuplexMode.DUPLEX_LONG, mediaType = "Plain"),
            reportedKeywords = ReportedPrintKeywords(
                sides = setOf("one-sided", "two-sided-long-edge"),
                mediaTypes = setOf("Stationery", "Photographic")
            )
        )
        assertEquals("two-sided-long-edge", plan.sides)
        assertEquals(AttributeCheckStatus.MATCHED, plan.status("sides"))
        assertEquals("stationery", plan.mediaType)
        assertEquals(AttributeCheckStatus.MATCHED, plan.status("mediaType"))
    }

    @Test
    fun `a keyword the printer did not report is dropped, never sent anyway`() {
        val plan = buildIppJobAttributePlan(
            payload(duplexMode = DuplexMode.DUPLEX_LONG, mediaType = "Plain"),
            reportedKeywords = ReportedPrintKeywords(
                sides = setOf("one-sided"),
                mediaTypes = setOf("photographic")
            )
        )
        assertEquals("", plan.sides)
        assertEquals(AttributeCheckStatus.NOT_IN_REPORT, plan.status("sides"))
        assertEquals("", plan.mediaType)
        assertEquals(AttributeCheckStatus.NOT_IN_REPORT, plan.status("mediaType"))
    }

    @Test
    fun `quality is compared by the number the device reports`() {
        val matched = buildIppJobAttributePlan(
            payload(quality = PrintQuality.NORMAL),
            reportedKeywords = ReportedPrintKeywords(qualities = setOf("3", "4"))
        )
        assertEquals(4, matched.printQuality)
        assertEquals(AttributeCheckStatus.MATCHED, matched.status("printQuality"))

        val dropped = buildIppJobAttributePlan(
            payload(quality = PrintQuality.NORMAL),
            reportedKeywords = ReportedPrintKeywords(qualities = setOf("3"))
        )
        assertEquals(0, dropped.printQuality)
        assertEquals(AttributeCheckStatus.NOT_IN_REPORT, dropped.status("printQuality"))
    }

    @Test
    fun `orientation is uncheckable and is sent as it always was`() {
        val plan = buildIppJobAttributePlan(payload(orientation = PageOrientation.LANDSCAPE))
        assertEquals("landscape", plan.orientation)
        assertEquals(AttributeCheckStatus.NOT_CHECKABLE, plan.status("orientation"))
    }

    @Test
    fun `nothing chosen is recorded as nothing chosen and sends nothing`() {
        val plan = buildIppJobAttributePlan(payload(duplexMode = DuplexMode.AUTO, colorMode = ColorMode.AUTO))
        assertEquals("", plan.sides)
        assertEquals(AttributeCheckStatus.NOT_CHOSEN, plan.status("sides"))
        assertEquals("", plan.printColorMode)
        assertEquals(AttributeCheckStatus.NOT_CHOSEN, plan.status("printColorMode"))
    }
}
