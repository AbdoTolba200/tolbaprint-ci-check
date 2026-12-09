package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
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
 * 30.2 stage A: the recheck is computed from the payload that is about to be sent, so it runs for a
 * submission that never showed a card in this process - the restart case that used to be skipped with a
 * log line.
 *
 * These tests never touch [ShownDecisionRegistry]. That is the point: if the recheck ever needs it again,
 * the restart case silently comes back, and the first test here fails by name.
 */
class SendPlanRecheckTest {

    private fun payload(
        source: PaperSource = PaperSource.TRAY1,
        duplex: DuplexMode = DuplexMode.SIMPLEX,
        color: ColorMode = ColorMode.MONO,
        mediaType: String = "Auto",
        copies: Int = 1,
        size: PaperSize = PaperSize.A4,
        quality: PrintQuality = PrintQuality.NORMAL
    ) = PrintPayload(
        protocol = PrinterProtocol.IPP,
        paperSource = source,
        copies = copies,
        orientation = com.mtolba.printerhubpro.model.PageOrientation.PORTRAIT,
        paperSize = size,
        quality = quality,
        colorMode = color,
        duplexMode = duplex,
        margins = ""
    ).copy(mediaType = mediaType)

    /**
     * The printer gate run 48218091749 served: IPP, one A4 tray at 180 of 250 sheets, A4/LETTER/LEGAL
     * declared, mono, two-sided. Its own answer is what the send recheck recomputes from.
     */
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

    private fun fresh(
        printerId: String? = "p1",
        duplex: Boolean = false,
        color: Boolean = false,
        needsUserConfirmation: Boolean = false,
        warnings: List<Reason> = emptyList()
    ) = PrintDecision(
        chosenPrinterId = printerId,
        chosenPrinterName = printerId,
        eligible = emptyList(),
        rejected = emptyList(),
        tray = TrayDecision("tray-1", "Tray 1", emptyList(), null),
        duplex = duplex,
        color = color,
        warnings = warnings,
        explanation = emptyList(),
        snapshotFacts = emptyList(),
        needsUserConfirmation = needsUserConfirmation,
        autoPickAllowed = true,
        confidence = FactConfidence.CONFIRMED
    )

    @Test
    fun `a submission that never showed a card is still checked`() {
        // No registry entry exists anywhere in this test, which is exactly the state after a restart.
        val plan = SendPlan.of("p1", payload(duplex = DuplexMode.DUPLEX_LONG))
        val result = PrintDecisionRevalidation.compareSend(plan, fresh(duplex = false), setOf("TRAY1"))
        assertFalse(result.valid)
        assertTrue(result.mustReaskUser)
        assertEquals(listOf("DUPLEX_CHANGED"), result.changes.map { it.code })
    }

    @Test
    fun `the previous side comes from the payload and the fresh side from the printer`() {
        val plan = SendPlan.of("p1", payload(color = ColorMode.COLOR))
        val result = PrintDecisionRevalidation.compareSend(plan, fresh(color = false), setOf("TRAY1"))
        assertEquals(listOf("COLOR_CHANGED"), result.changes.map { it.code })
    }

    @Test
    fun `an unchanged plan is valid`() {
        val plan = SendPlan.of("p1", payload())
        val result = PrintDecisionRevalidation.compareSend(plan, fresh(), setOf("TRAY1"))
        assertTrue(result.valid)
        assertFalse(result.mustReaskUser)
    }

    @Test
    fun `a tray the printer no longer reports stops the send`() {
        val plan = SendPlan.of("p1", payload(source = PaperSource.TRAY2))
        val result = PrintDecisionRevalidation.compareSend(plan, fresh(), setOf("TRAY1", "MP"))
        assertTrue(result.mustReaskUser)
        assertEquals(listOf("TRAY_CHANGED"), result.changes.map { it.code })
        assertTrue(result.changes.single().textAr.contains(PaperSource.TRAY2.label))
    }

    @Test
    fun `a tray the printer still reports passes`() {
        val plan = SendPlan.of("p1", payload(source = PaperSource.TRAY2))
        val result = PrintDecisionRevalidation.compareSend(plan, fresh(), setOf("TRAY1", "TRAY2"))
        assertTrue(result.valid)
    }

    @Test
    fun `an unreadable tray list does not invent a change`() {
        val plan = SendPlan.of("p1", payload(source = PaperSource.TRAY2))
        val result = PrintDecisionRevalidation.compareSend(plan, fresh(), null)
        assertTrue(result.valid)
        assertTrue(result.changes.isEmpty())
    }

    @Test
    fun `an automatic source never counts as missing`() {
        val plan = SendPlan.of("p1", payload(source = PaperSource.AUTO))
        val result = PrintDecisionRevalidation.compareSend(plan, fresh(), setOf("TRAY1"))
        assertTrue(result.valid)
    }

    @Test
    fun `auto colour and duplex are not requests`() {
        val plan = SendPlan.of(
            "p1",
            payload(color = ColorMode.AUTO, duplex = DuplexMode.AUTO)
        )
        assertFalse(plan.color)
        assertNull(plan.needs.colorContent)
        // A duplex of AUTO is not "two-sided requested": the printer still chooses, so it must not read as
        // a duplex request that a fresh SIMPLEX decision then contradicts.
        assertFalse(plan.duplex)
        assertFalse(plan.needs.wantsDuplex)
        val result = PrintDecisionRevalidation.compareSend(plan, fresh(duplex = false, color = false), setOf("TRAY1"))
        assertTrue(result.valid)
    }

    @Test
    fun `a paper size nobody chose is not a demand on the send recheck`() {
        // Gate run 48218091749, 03:30:46: the default job carried PaperSize.UNKNOWN ("as the printer
        // says"), the guard read it as a paper size called UNKNOWN, no tray matched, and a job the user
        // had just confirmed was refused with `codes=NO_MATCHING_TRAY` before a byte reached the printer.
        // The printer held A4 at 180 of 250 sheets the whole time.
        val plan = SendPlan.of("p1", payload(source = PaperSource.AUTO, size = PaperSize.UNKNOWN, quality = PrintQuality.UNKNOWN))
        assertNull("UNKNOWN is not a size", plan.needs.mediaSize)
        assertNull("UNKNOWN is not a quality", plan.needs.quality)
        val fresh = PrintDecisionEngine.decide(plan.needs, listOf(a4Printer()))
        assertEquals("p1", fresh.chosenPrinterId)
        assertFalse(
            "the printer's own A4 tray matches a job that asked for no size",
            fresh.warnings.any { it.code == "NO_MATCHING_TRAY" }
        )
        val result = PrintDecisionRevalidation.compareSend(plan, fresh, setOf("AUTO"), emptyList())
        assertTrue(result.changes.map { it.code }.toString(), result.changes.isEmpty())
        assertFalse(result.mustReaskUser)
    }

    @Test
    fun `a paper size the user chose is still held to the printer`() {
        // The other half of the mapping: a real choice must not be swallowed by it. A4 asked for, the
        // printer reports only a Letter tray, so the plan no longer holds and the send is stopped.
        val plan = SendPlan.of("p1", payload(size = PaperSize.A4))
        assertEquals("a4", plan.needs.mediaSize)
        val fresh = PrintDecisionEngine.decide(
            plan.needs,
            listOf(a4Printer(traySize = "LETTER", sizes = listOf("LETTER")))
        )
        assertNull(fresh.chosenPrinterId)
        val result = PrintDecisionRevalidation.compareSend(plan, fresh, setOf("TRAY1"), emptyList())
        assertTrue(result.mustReaskUser)
    }
}
