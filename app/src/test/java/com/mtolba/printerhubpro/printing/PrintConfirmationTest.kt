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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 30.2 stage B: an unconfirmed plan is never sent.
 *
 * Two facts, kept apart on purpose:
 *  - whether the plan NEEDED the user's confirmation, decided by the guard from the decision it
 *    recomputes and ORed with the plan's own claim, so a stale claim can only make it stricter;
 *  - whether he GAVE it, a value that travelled on the plan from the gesture that submitted it.
 *
 * These are rule tests. They prove the refusal decision and the reason it carries. They cannot prove
 * that every entry point in the app sets the answer - that is SendPlanWiringTest, which reads the call
 * sites - and neither of them proves a pixel or a dialog.
 */
class PrintConfirmationTest {

    private fun payload(source: PaperSource = PaperSource.TRAY1) = PrintPayload(
        protocol = PrinterProtocol.IPP,
        paperSource = source,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.MONO,
        duplexMode = DuplexMode.SIMPLEX,
        margins = ""
    )

    private fun fresh(needsUserConfirmation: Boolean = false) = PrintDecision(
        chosenPrinterId = "p1",
        chosenPrinterName = "p1",
        eligible = emptyList(),
        rejected = emptyList(),
        tray = TrayDecision("tray-1", "Tray 1", emptyList(), null),
        duplex = false,
        color = false,
        warnings = emptyList(),
        explanation = emptyList(),
        snapshotFacts = emptyList(),
        needsUserConfirmation = needsUserConfirmation,
        autoPickAllowed = true,
        confidence = FactConfidence.CONFIRMED
    )

    private fun plan(needed: Boolean = false, confirmed: Boolean = false) =
        SendPlan.of("p1", payload(), neededConfirmation = needed, confirmed = confirmed)

    // --- the rule itself -------------------------------------------------------------------------

    @Test
    fun `needed and unanswered is refused, with a reason he can act on`() {
        val refusal = PrintDecisionRevalidation.confirmationRefusal(plan(), freshNeeded = true)
        assertNotNull("a plan that needed confirmation and carries no answer must be refused", refusal)
        assertEquals("CONFIRMATION_MISSING", refusal!!.code)
        // Actionable, in his language, and it says what to do rather than "print failed".
        assertTrue("the reason must say it needs his confirmation", refusal.textAr.contains("تأكيد"))
        assertTrue("the reason must name the way forward", refusal.textAr.contains("زر الطباعة"))
    }

    @Test
    fun `needed and answered is not refused`() {
        assertNull(
            "a plan that needed confirmation and carries the answer must go",
            PrintDecisionRevalidation.confirmationRefusal(plan(confirmed = true), freshNeeded = true)
        )
    }

    @Test
    fun `a plan that never needed confirmation is not asked for one`() {
        // The other direction, and the one that matters for ordinary work: a send the engine does not
        // consider confirmation-worthy is never refused for lacking an answer.
        assertNull(PrintDecisionRevalidation.confirmationRefusal(plan(), freshNeeded = false))
        assertNull(PrintDecisionRevalidation.confirmationRefusal(plan(confirmed = true), freshNeeded = false))
    }

    @Test
    fun `the plan's own claim cannot be talked out of by a decision that disagrees`() {
        // The user was told this plan needed confirming. A recompute that now says otherwise does not
        // make that untrue, so the answer is still required.
        val refusal = PrintDecisionRevalidation.confirmationRefusal(plan(needed = true), freshNeeded = false)
        assertNotNull("a stale plan claim must still require the answer", refusal)
        assertEquals("CONFIRMATION_MISSING", refusal!!.code)
        assertNull(
            "and the answer settles it",
            PrintDecisionRevalidation.confirmationRefusal(plan(needed = true, confirmed = true), freshNeeded = false)
        )
    }

    @Test
    fun `with no decision available, only the plan's own claim makes the question live`() {
        // The guard could not recompute. A plan that never claimed it needed confirmation is not refused
        // over a decision nobody could recompute; one that did claim it is.
        assertNull(PrintDecisionRevalidation.confirmationRefusal(plan(), freshNeeded = null))
        assertNotNull(PrintDecisionRevalidation.confirmationRefusal(plan(needed = true), freshNeeded = null))
    }

    // --- where it reaches the send path ----------------------------------------------------------

    @Test
    fun `the send recheck stops the send and names confirmation, not a printer change`() {
        val result = PrintDecisionRevalidation.compareSend(plan(), fresh(needsUserConfirmation = true), setOf("TRAY1"))
        assertFalse(result.valid)
        assertTrue(result.mustReaskUser)
        assertEquals(
            "the refusal must be the confirmation, and nothing else may be invented alongside it",
            listOf("CONFIRMATION_MISSING"),
            result.changes.map { it.code }
        )
    }

    @Test
    fun `an ordinary send to a printer that wants confirmation still goes when the human answered`() {
        // This is the guard-not-crying-wolf case: the engine wanting a confirmation and a human having
        // given one is a normal print, not a refusal.
        val result = PrintDecisionRevalidation.compareSend(
            plan(confirmed = true),
            fresh(needsUserConfirmation = true),
            setOf("TRAY1")
        )
        assertTrue("an answered plan must not be refused", result.valid)
        assertFalse(result.mustReaskUser)
        assertTrue(result.changes.isEmpty())
    }

    @Test
    fun `the answer does not excuse a real settings change`() {
        // Confirmation is one question, not a waiver: a plan whose duplex no longer matches is still
        // refused, and the two reasons are reported together.
        val duplexPlan = SendPlan.of("p1", payload().copy(duplexMode = DuplexMode.DUPLEX_LONG), confirmed = true)
        val result = PrintDecisionRevalidation.compareSend(duplexPlan, fresh(needsUserConfirmation = true), setOf("TRAY1"))
        assertFalse(result.valid)
        assertEquals(listOf("DUPLEX_CHANGED"), result.changes.map { it.code })
    }
}
