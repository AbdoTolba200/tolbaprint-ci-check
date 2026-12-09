package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 32.5, the decision half: a blocking finding refuses the send and says what to change, and a
 * warning never does.
 *
 * The negative cases are the point. A gate that refuses on any finding would stop a job for a low-toner
 * warning, which is worse than the mismatch it was added to catch, and a gate that refuses silently
 * would leave the person with a dead button and no sentence.
 *
 * What this file proves about the wiring: DocumentPlanReviewTest reads the host source and asserts the
 * submit path answers with the refusal the review decided, read before the plan is built. Since B0's
 * vocabulary landed, the map decides and this gate's sentence is the message that goes with it. What
 * neither file proves:
 * that a real submit was watched refusing on a device. That needs an instrumented submit carrying a
 * blocking finding.
 */
class PrintSubmitGuardTest {

    private fun finding(code: String, blocking: Boolean, fix: String = "اختر مقاسًا آخر.") =
        Incompatibility(code, "الطابعة لا تدعم هذا الخيار.", fix, blocking)

    @Test
    fun `a blocking finding refuses the send and names the code the message and the fix`() {
        val refusal = PrintSubmitGuard.refusal(listOf(finding("MEDIA_SIZE_UNSUPPORTED", true)))
        assertNotNull(refusal)
        assertTrue(refusal!!.startsWith("PLAN_INCOMPATIBLE: "))
        assertTrue(refusal.contains("MEDIA_SIZE_UNSUPPORTED"))
        assertTrue(refusal.contains("الطابعة لا تدعم هذا الخيار."))
        assertTrue(refusal.contains("اختر مقاسًا آخر."))
    }

    @Test
    fun `a warning alone never stops a send`() {
        assertNull(PrintSubmitGuard.refusal(listOf(finding("LOW_TONER", false))))
        assertNull(PrintSubmitGuard.refusal(listOf(finding("LOW_TONER", false), finding("TRAY_DECLARED", false))))
    }

    @Test
    fun `no findings at all is a send`() {
        assertNull(PrintSubmitGuard.refusal(emptyList()))
    }

    @Test
    fun `every blocking finding is named, not only the first`() {
        val refusal = PrintSubmitGuard.refusal(
            listOf(
                finding("MEDIA_SIZE_UNSUPPORTED", true),
                finding("LOW_TONER", false),
                finding("DUPLEX_UNSUPPORTED", true)
            )
        )
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("MEDIA_SIZE_UNSUPPORTED"))
        assertTrue(refusal.contains("DUPLEX_UNSUPPORTED"))
        // The warning rides along in neither half: it is not a reason to refuse and must not read as one.
        assertTrue(!refusal.contains("LOW_TONER"))
    }

    @Test
    fun `a blocking finding with no fix still refuses and says the message`() {
        val refusal = PrintSubmitGuard.refusal(listOf(finding("UNKNOWN_CODE", true, fix = "   ")))
        assertEquals("PLAN_INCOMPATIBLE: UNKNOWN_CODE: الطابعة لا تدعم هذا الخيار.", refusal)
    }

    @Test
    fun `the same decision from settings caps and facts`() {
        val mono = PrintSettings(colour = PrintColour.COLOUR)
        val caps = PrinterCaps(colour = false)
        val facts = DocumentFacts(totalPages = 2, colourPages = 2)
        assertNotNull(PrintSubmitGuard.refusal(mono, caps, facts))
        // A job that asks for nothing the printer refuses is a send.
        assertNull(PrintSubmitGuard.refusal(PrintSettings(colour = PrintColour.MONO), caps, facts))
    }
}
