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
        copies: Int = 1
    ) = PrintPayload(
        protocol = PrinterProtocol.IPP,
        paperSource = source,
        copies = copies,
        orientation = com.mtolba.printerhubpro.model.PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = color,
        duplexMode = duplex,
        margins = ""
    ).copy(mediaType = mediaType)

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
}
