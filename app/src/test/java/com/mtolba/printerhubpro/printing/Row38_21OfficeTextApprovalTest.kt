package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 38.21, the hard gate: a text route that asked for the user's answer prints nothing until that answer
 * exists.
 *
 * The answer is the submit argument officeTextApproved, resolved by [OfficePrintPlan.textAnswerFrom] (an
 * absent answer is no answer - see that function) and combined with the confirmation by
 * [OfficePrintPlan.textRouteApproved]. The live paths that already showed a person this document as text pass
 * the answer explicitly: reprint, a recovery part, and the web/legacy submit. Every other path passes nothing
 * and is refused, which is the row's rule rather than a regression.
 *
 * Being plain about the limit: these cases drive the decision the send makes, from the answers those paths
 * supply. They do not execute the repository methods themselves (Android), so a later change to what a path
 * passes is caught here only if it goes through these two functions - which is why the paths were given the
 * answer through one function each rather than an inline boolean.
 */
@RunWith(RobolectricTestRunner::class)
class Row38_21OfficeTextApprovalTest {

    private val docxMime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    private fun zip(vararg parts: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            parts.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
        }
        return out.toByteArray()
    }

    private val docx = zip(
        "word/document.xml" to "<w:document><w:body><w:p><w:r><w:t>Hello letter</w:t></w:r></w:p></w:body></w:document>"
    )

    /** What a submit ends up carrying, exactly as the repository composes it. */
    private fun carried(argument: Boolean?, planConfirmed: Boolean): Boolean =
        OfficePrintPlan.textRouteApproved(
            OfficePrintPlan.textAnswerFrom(argument, planConfirmed),
            planConfirmed
        )

    private fun prepare(
        carried: Boolean,
        name: String = "q3.docx",
        bytes: ByteArray = docx,
        advertised: List<String> = emptyList(),
        policy: OfficePrintPlan.FallbackPolicy = OfficePrintPlan.FallbackPolicy.ASK
    ) = OfficePrintPlan.prepare(
        name, bytes, PrinterProtocol.IPP, true, advertised, policy, textApproved = carried
    )

    private fun assertText(carried: Boolean) {
        val plan = prepare(carried)
        assertTrue("expected the text route, got $plan", plan is OfficePrintPlan.Plan.Text)
        assertTrue((plan as OfficePrintPlan.Plan.Text).text.contains("Hello letter"))
    }

    private fun assertRefused(carried: Boolean) {
        val plan = prepare(carried)
        assertTrue("expected a refusal, got $plan", plan is OfficePrintPlan.Plan.Refused)
        assertEquals("TEXT_ROUTE_NOT_APPROVED_DOCX", (plan as OfficePrintPlan.Plan.Refused).reason)
    }

    @Test
    fun `a reprint carries the answer and prints the text`() {
        assertText(carried(argument = true, planConfirmed = true))
    }

    @Test
    fun `a recovery part carries the answer and prints the text`() {
        assertText(carried(argument = true, planConfirmed = true))
    }

    @Test
    fun `a web or legacy submit carries the answer and prints the text`() {
        assertText(carried(argument = true, planConfirmed = true))
    }

    @Test
    fun `the dead favourites path carries no answer and is refused`() {
        assertRefused(OfficePrintPlan.textRouteApproved(false, planConfirmed = true))
    }

    @Test
    fun `an absent argument is not an answer, and the text route is refused`() {
        // 50.91: this used to fall back to the plan's confirmation, which is how a submit that never showed
        // the question printed the extracted text. No answer now means no answer.
        assertFalse(carried(argument = null, planConfirmed = true))
        assertFalse(carried(argument = null, planConfirmed = false))
    }

    @Test
    fun `the answer without a confirmed plan prints nothing`() {
        assertRefused(carried(argument = true, planConfirmed = false))
    }

    @Test
    fun `the answer needs both halves and nothing else`() {
        assertTrue(OfficePrintPlan.textRouteApproved(true, true))
        assertFalse(OfficePrintPlan.textRouteApproved(true, false))
        assertFalse(OfficePrintPlan.textRouteApproved(false, true))
        assertFalse(OfficePrintPlan.textRouteApproved(false, false))
    }

    @Test
    fun `the refusal names the file type and carries the sentence`() {
        val plan = prepare(false)
        plan as OfficePrintPlan.Plan.Refused
        assertEquals(OfficePrintPlan.TEXT_NOT_APPROVED_MESSAGE, plan.message)
        assertTrue(plan.message.isNotBlank())
    }

    @Test
    fun `a policy that already chose the text route needs no answer`() {
        val plan = prepare(
            carried = false,
            policy = OfficePrintPlan.FallbackPolicy.SEND_TEXT
        )
        assertTrue("expected the text route, got $plan", plan is OfficePrintPlan.Plan.Text)
        assertFalse((plan as OfficePrintPlan.Plan.Text).needsUserApproval)
    }

    @Test
    fun `the screen still gets the route and the question the gate refuses on`() {
        val decided = OfficePrintPlan.route("q3.docx", PrinterProtocol.IPP, true, emptyList())
        assertTrue(decided is OfficePrintPlan.Route.Text)
        assertTrue((decided as OfficePrintPlan.Route.Text).needsUserApproval)
        assertTrue(OfficePrintPlan.noteFor(decided).contains(OfficePrintPlan.TEXT_ASK_NOTE))
        assertEquals("TEXT", OfficePrintPlan.routeName(decided))
    }

    @Test
    fun `a printer that advertises the format is unaffected by the gate`() {
        val plan = prepare(carried = false, advertised = listOf(docxMime))
        assertTrue("expected the native route, got $plan", plan is OfficePrintPlan.Plan.Native)
    }

    @Test
    fun `the framework spool shape never reaches this gate`() {
        // TolbaPrintPrintService spools the framework's own document as application/pdf, so the office
        // decision answers NotOffice there and there is no text route to approve or refuse.
        val plan = prepare(carried = false, name = "job.pdf", bytes = ByteArray(16))
        assertTrue("expected NotOffice, got $plan", plan is OfficePrintPlan.Plan.NotOffice)
    }

    @Test
    fun `a legacy binary keeps its own refusal`() {
        val plan = prepare(carried = true, name = "old.doc", bytes = ByteArray(16))
        assertTrue("expected a refusal, got $plan", plan is OfficePrintPlan.Plan.Refused)
        assertEquals("NO_EXTRACTOR_FOR_DOC", (plan as OfficePrintPlan.Plan.Refused).reason)
    }
}
