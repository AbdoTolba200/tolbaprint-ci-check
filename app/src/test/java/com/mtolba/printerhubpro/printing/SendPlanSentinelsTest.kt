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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sentinels are not values, and they cross layers. Main, 05:51: "Do the conversion once. There is
 * exactly one boundary where a draft with sentinels becomes resolved settings - before that boundary
 * no layer may hand a sentinel to anything that decides, and after it nothing may hold one."
 *
 * That boundary is [PrintJobNeedsBuilder.needsOf], and [SendPlan.of] comes through it. These tests are
 * the proof, one field at a time: a default job's send plan holds no sentinel as a demand, and a value
 * the user actually chose is still held to the printer.
 *
 * The run that made this necessary: 48218091749. The default job carried PaperSize.UNKNOWN ("as the
 * printer says"), the send guard read it as a paper size called "UNKNOWN", no tray matched, and a job
 * the user had just confirmed was refused with NO_MATCHING_TRAY while the printer held A4.
 */
class SendPlanSentinelsTest {

    /** The default job the app builds when the user touches nothing: every setting left to the printer. */
    private fun defaultJob() = PrintPayload(
        protocol = PrinterProtocol.IPP,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.UNKNOWN,
        quality = PrintQuality.UNKNOWN,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "",
        mediaType = "Auto"
    )

    private fun a4Printer(
        traySize: String = "A4",
        sizes: List<String>? = listOf("A4", "LETTER", "LEGAL")
    ) = PrinterSnapshot(
        printerId = "p1",
        displayName = "RunnerPrinter",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        stateReasons = listOf("none"),
        trays = listOf(
            ReportedTray(
                id = "t1", name = "Tray 1", mediaSize = traySize, mediaType = null,
                levelPercent = 72, ready = true, source = "SNMP prtInputTable", ageSeconds = 5
            )
        ),
        supplies = listOf(ReportedSupply("Black toner", SupplyKind.TONER, 42, "SNMP", 5)),
        supportedMediaSizes = sizes,
        supportedMediaTypes = null,
        supportsColor = false,
        supportsDuplex = true,
        queuedJobs = 0,
        isDefault = true,
        stateSource = "IPP get-printer-attributes",
        capabilitySource = "IPP get-printer-attributes",
        snapshotAgeSeconds = 10
    )

    @Test
    fun `the default job's send plan holds no sentinel as a demand`() {
        val plan = SendPlan.of("p1", defaultJob())
        assertNull("paper size", plan.needs.mediaSize)
        assertNull("media type", plan.needs.mediaType)
        assertNull("quality", plan.needs.quality)
        assertNull("colour mode", plan.needs.colorContent)
        assertFalse("duplex", plan.needs.wantsDuplex)
        assertFalse("the plan's own colour flag", plan.color)
        assertFalse("the plan's own duplex flag", plan.duplex)
        assertEquals("the source the printer chooses", PaperSource.AUTO, plan.tray)
        // And the guard the run died in: the printer's own A4 tray is what a job that asked for no size
        // gets, so nothing is re-asked and nothing is refused.
        val fresh = PrintDecisionEngine.decide(plan.needs, listOf(a4Printer()))
        assertEquals("p1", fresh.chosenPrinterId)
        assertFalse(fresh.warnings.any { it.code == "NO_MATCHING_TRAY" })
        val result = PrintDecisionRevalidation.compareSend(plan, fresh, setOf("AUTO"), emptyList())
        assertTrue(result.changes.map { it.code }.toString(), result.changes.isEmpty())
        assertFalse(result.mustReaskUser)
    }

    @Test
    fun `paper size - a chosen size is still held to the printer`() {
        val plan = SendPlan.of("p1", defaultJob().copy(paperSize = PaperSize.A4))
        assertEquals("a4", plan.needs.mediaSize)
        // The printer reports only a Letter tray: the plan no longer holds, and the guard says so.
        val fresh = PrintDecisionEngine.decide(
            plan.needs,
            listOf(a4Printer(traySize = "LETTER", sizes = listOf("LETTER")))
        )
        assertNull(fresh.chosenPrinterId)
        assertTrue(PrintDecisionRevalidation.compareSend(plan, fresh, setOf("AUTO"), emptyList()).mustReaskUser)
    }

    @Test
    fun `media type - Auto is nothing chosen and a named type is a demand`() {
        assertNull(SendPlan.of("p1", defaultJob()).needs.mediaType)
        val named = SendPlan.of("p1", defaultJob().copy(mediaType = "Photo"))
        assertEquals("Photo", named.needs.mediaType)
    }

    @Test
    fun `quality - UNKNOWN is the printer's default and a named quality is a demand`() {
        assertNull(SendPlan.of("p1", defaultJob()).needs.quality)
        assertEquals("high", SendPlan.of("p1", defaultJob().copy(quality = PrintQuality.HIGH)).needs.quality)
    }

    @Test
    fun `colour mode - AUTO asks for nothing and COLOR still asks`() {
        val auto = SendPlan.of("p1", defaultJob())
        assertNull(auto.needs.colorContent)
        assertFalse(auto.color)
        val colour = SendPlan.of("p1", defaultJob().copy(colorMode = ColorMode.COLOR))
        assertEquals(true, colour.needs.colorContent)
        assertTrue(colour.color)
        // And a mono printer still refuses it, which is what "held to the printer" means here.
        val fresh = PrintDecisionEngine.decide(colour.needs, listOf(a4Printer()))
        assertNull(fresh.chosenPrinterId)
    }

    @Test
    fun `duplex - AUTO is not a two-sided request and an explicit duplex is`() {
        val auto = SendPlan.of("p1", defaultJob())
        assertFalse(auto.needs.wantsDuplex)
        assertFalse(auto.duplex)
        val duplex = SendPlan.of("p1", defaultJob().copy(duplexMode = DuplexMode.DUPLEX_LONG))
        assertTrue(duplex.needs.wantsDuplex)
        assertTrue(duplex.duplex)
    }

    @Test
    fun `tray and input bin - the source is one field, and AUTO is not a demand`() {
        // In this app the input bin IS the paper source (PaperSource), so this is the one field with two
        // names. AUTO means the printer chooses: no reported source has to contain it, and the recheck
        // must not read its absence as a change.
        val auto = SendPlan.of("p1", defaultJob())
        assertEquals(PaperSource.AUTO, auto.tray)
        assertTrue(PrintDecisionRevalidation.compareSend(auto, PrintDecisionEngine.decide(auto.needs, listOf(a4Printer())), setOf("TRAY1"), emptyList()).valid)
        // A source the user picked is still held: if the printer stops reporting it, the send stops.
        val picked = SendPlan.of("p1", defaultJob().copy(paperSource = PaperSource.TRAY2))
        val result = PrintDecisionRevalidation.compareSend(picked, PrintDecisionEngine.decide(picked.needs, listOf(a4Printer())), setOf("TRAY1"), emptyList())
        assertTrue(result.mustReaskUser)
        assertEquals(listOf("TRAY_CHANGED"), result.changes.map { it.code })
    }
}
