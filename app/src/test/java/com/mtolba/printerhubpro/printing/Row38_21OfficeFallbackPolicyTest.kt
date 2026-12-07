package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 38.21: no automatic conversion except by the user's policy, and never a silent one.
 *
 * Reach: OfficePrintPlan.route is the one decision behind the screen's note (PrinterRepository.kt:7237 asks it
 * for the bridge payload) and behind the job (OfficePrintPlan.prepare calls the same function, so the sentence
 * shown and the route taken cannot disagree). The policy is a value on that call, defaulting to ASK.
 *
 * What this does NOT cover: the screen that asks. The decision now says whether the user's answer is required;
 * a caller that sends a Text plan with needsUserApproval true is ignoring it, and the settings screen that would
 * let the user choose SEND_TEXT or REFUSE is not built (the UX lane owns screens).
 */
class Row38_21OfficeFallbackPolicyTest {

    private val docxMime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    private fun route(
        name: String,
        policy: OfficePrintPlan.FallbackPolicy = OfficePrintPlan.FallbackPolicy.ASK,
        advertised: List<String> = emptyList(),
        protocol: PrinterProtocol = PrinterProtocol.IPP,
        isNetwork: Boolean = true
    ) = OfficePrintPlan.route(name, protocol, isNetwork, advertised, policy)

    /**
     * The rule that must never bend: when the printer advertises the format, the file goes as it is on every
     * policy. Mutation that must make it fail: applying the policy before the native check, which would let
     * REFUSE turn an accepted file into a text job or a refusal.
     */
    @Test
    fun aFileThePrinterTakesIsNeverDowngradedByAnyPolicy() {
        OfficePrintPlan.FallbackPolicy.entries.forEach { policy ->
            val decided = route("q3.docx", policy = policy, advertised = listOf(docxMime))
            assertTrue("$policy downgraded a native route: $decided", decided is OfficePrintPlan.Route.Native)
            assertEquals(docxMime, (decided as OfficePrintPlan.Route.Native).mime)
            assertEquals("TEXT", OfficePrintPlan.routeName(OfficePrintPlan.Route.Text(needsUserApproval = true)))
            val plan = OfficePrintPlan.prepare("q3.docx", ByteArray(0), PrinterProtocol.IPP, true, listOf(docxMime), policy)
            assertTrue("$policy produced $plan", plan is OfficePrintPlan.Plan.Native)
            // The native note is the only one that says the original is sent unchanged.
            assertEquals(OfficePrintPlan.NATIVE_NOTE, (plan as OfficePrintPlan.Plan.Native).jobMessage)
            assertFalse(OfficePrintPlan.noteFor(decided).contains(OfficePrintPlan.TEXT_NOTE))
        }
    }

    /**
     * The default asks. The text route is still offered, but the decision says the user's answer is required and
     * the note says what printing the text would lose.
     * Mutation that must make it fail: defaulting the policy to SEND_TEXT, or dropping needsUserApproval.
     */
    @Test
    fun theDefaultPolicyAsksBeforeTheFileIsReplacedByItsText() {
        val decided = route("q3.docx")
        assertTrue(decided is OfficePrintPlan.Route.Text)
        assertTrue((decided as OfficePrintPlan.Route.Text).needsUserApproval)
        val note = OfficePrintPlan.noteFor(decided)
        assertTrue(note, note.contains(OfficePrintPlan.TEXT_NOTE))
        assertTrue(note, note.contains(OfficePrintPlan.TEXT_ASK_NOTE))
        // The bridge contract keeps its name whatever the policy says.
        assertEquals("TEXT", OfficePrintPlan.routeName(decided))
    }

    /** The user's policy may allow the text print without asking - and it still carries the warning. */
    @Test
    fun theSendTextPolicyPrintsWithoutAskingAndStillWarns() {
        val decided = route("q3.docx", policy = OfficePrintPlan.FallbackPolicy.SEND_TEXT)
        assertTrue(decided is OfficePrintPlan.Route.Text)
        assertFalse((decided as OfficePrintPlan.Route.Text).needsUserApproval)
        assertEquals(OfficePrintPlan.TEXT_NOTE, OfficePrintPlan.noteFor(decided))
        assertFalse(OfficePrintPlan.noteFor(decided).contains(OfficePrintPlan.TEXT_ASK_NOTE))
    }

    /**
     * The refuse policy stops before the bytes are read: the reason is the policy's, not a parsing failure, which
     * is how this test can tell that no extraction happened.
     * Mutation that must make it fail: extracting first and refusing afterwards, or sending the text anyway.
     */
    @Test
    fun theRefusePolicyNeverExtractsAndSaysWhatToSaveAs() {
        val decided = route("q3.docx", policy = OfficePrintPlan.FallbackPolicy.REFUSE)
        assertTrue(decided is OfficePrintPlan.Route.Refused)
        val refused = decided as OfficePrintPlan.Route.Refused
        assertEquals("POLICY_REFUSES_TEXT_ONLY_DOCX", refused.reason)
        assertTrue(refused.message, refused.message.contains("PDF"))

        // Garbage bytes: if the policy let extraction run, the reason would be NO_TEXT_IN_DOCX instead.
        val plan = OfficePrintPlan.prepare(
            "q3.docx",
            byteArrayOf(1, 2, 3, 4),
            PrinterProtocol.IPP,
            true,
            emptyList(),
            OfficePrintPlan.FallbackPolicy.REFUSE
        )
        assertTrue(plan is OfficePrintPlan.Plan.Refused)
        assertEquals("POLICY_REFUSES_TEXT_ONLY_DOCX", (plan as OfficePrintPlan.Plan.Refused).reason)
    }

    /**
     * The policy cannot conjure a conversion for a format the app cannot read: doc, xls and ppt are refused as
     * they were, under every policy, with the no-extractor reason - not the policy's.
     */
    @Test
    fun thePolicyCannotInventAConversionForTheLegacyBinaries() {
        listOf("old.doc", "old.xls", "old.ppt").forEach { name ->
            OfficePrintPlan.FallbackPolicy.entries.forEach { policy ->
                val decided = route(name, policy = policy)
                assertTrue("$name under $policy was $decided", decided is OfficePrintPlan.Route.Refused)
                val reason = (decided as OfficePrintPlan.Route.Refused).reason
                assertTrue(reason, reason.startsWith("NO_EXTRACTOR_FOR_"))
            }
        }
    }

    /** No note anywhere claims the text print is the document. */
    @Test
    fun noNoteCallsATextPrintTheDocument() {
        assertTrue(OfficePrintPlan.TEXT_NOTE.contains("لا تُطبع"))
        assertTrue(OfficePrintPlan.TEXT_ASK_NOTE.contains("ليست طباعة الملف"))
        listOf(OfficePrintPlan.NATIVE_NOTE, OfficePrintPlan.TEXT_NOTE, OfficePrintPlan.TEXT_ASK_NOTE).forEach { note ->
            assertFalse(note, note.contains("مطابق"))
        }
    }
}
