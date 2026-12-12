package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 51.x: every Office refusal names a key, and its code is one of the four fixed constants.
 *
 * This is the pattern behind the changed-route defect, closed at the type level. Three places let a refusal
 * exist with a blank key - Route.Refused.noteKey and Plan.Refused.noteKey default to "", OfficeRefused.noteKey
 * defaults to "" - and BridgeErrors turns a blank key into "no details", after which the screen draws the
 * host's Arabic sentence. Nothing in the tree passes a blank key today; nothing stops a fifth refusal from
 * doing it tomorrow either, and the failure would be a vaguer sentence, not a crash.
 *
 * So this drives the real decision over every format the plan knows and every fallback policy, and asserts
 * the two things a screen depends on: a non-blank noteKey, and a code in the four constants. It changes no
 * production line: if it is green the tree was already correct, and if it reds we have found a live path.
 *
 * Not asserted here: FORMATS' key shape. After the codes became fixed constants the extension cannot reach a
 * key, so a shape test on that map would assert a fact nothing depends on. Do not re-propose it.
 */
class Row51OfficeRefusalAlwaysNamesItsKeyTest {

    /** The twenty extensions the plan carries. A format added to FORMATS without a sentence fails Row8_46. */
    private val formats = listOf(
        "docx", "doc", "docm", "dotx", "xlsx", "xlsm", "xls", "xlsb", "xltx",
        "pptx", "ppt", "pptm", "potx", "odt", "ods", "odp", "ott", "ots", "otp", "rtf"
    )

    private val codes = setOf(
        OfficePrintPlan.CODE_NO_EXTRACTOR,
        OfficePrintPlan.CODE_POLICY_REFUSES_TEXT,
        OfficePrintPlan.CODE_TEXT_NOT_APPROVED,
        OfficePrintPlan.CODE_NO_TEXT_IN
    )

    private val noteKeys = setOf(
        "OFFICE_NOTE_NO_EXTRACTOR",
        "OFFICE_NOTE_POLICY_REFUSES_TEXT",
        "OFFICE_NOTE_TEXT_NOT_APPROVED",
        "OFFICE_NOTE_NO_TEXT"
    )

    private fun check(refused: OfficePrintPlan.Plan.Refused, where: String) {
        assertTrue("$where: a refusal with no note key sends the host's Arabic to the screen", refused.noteKey.isNotBlank())
        assertTrue("$where: the note key ${refused.noteKey} is not one the app can word", noteKeys.contains(refused.noteKey))
        assertTrue("$where: the code ${refused.code} is not one of the four fixed constants", codes.contains(refused.code))
    }

    @Test
    fun `every route refusal over every format and policy names a key and a fixed code`() {
        var seen = 0
        for (ext in formats) {
            for (policy in OfficePrintPlan.FallbackPolicy.values()) {
                val route = OfficePrintPlan.route(
                    name = "letter.$ext",
                    protocol = PrinterProtocol.RAW,
                    isNetwork = true,
                    advertised = emptyList(),
                    policy = policy
                )
                if (route is OfficePrintPlan.Route.Refused) {
                    seen++
                    assertTrue(
                        "route ${route.reason}: a refusal with no note key sends the host's Arabic to the screen",
                        route.noteKey.isNotBlank()
                    )
                    assertTrue(
                        "route ${route.reason}: the note key ${route.noteKey} is not one the app can word",
                        noteKeys.contains(route.noteKey)
                    )
                    assertTrue(
                        "route ${route.reason}: the code ${route.code} is not one of the four fixed constants",
                        codes.contains(route.code)
                    )
                }
            }
        }
        // A loop that refuses nothing proves nothing: the no-extractor formats and the REFUSE policy both
        // have to be in here.
        assertTrue("the sweep refused nothing, so it asserted nothing", seen > 0)
    }

    @Test
    fun `every prepared refusal over every format and policy names a key and a fixed code`() {
        var seen = 0
        for (ext in formats) {
            for (policy in OfficePrintPlan.FallbackPolicy.values()) {
                val plan = OfficePrintPlan.prepare(
                    name = "letter.$ext",
                    // Bytes no extractor can read: the text route, when it runs, must refuse with NO_TEXT_IN.
                    bytes = byteArrayOf(0x00, 0x01, 0x02, 0x03),
                    protocol = PrinterProtocol.RAW,
                    isNetwork = true,
                    advertised = emptyList(),
                    policy = policy,
                    textApproved = false
                )
                if (plan is OfficePrintPlan.Plan.Refused) {
                    seen++
                    check(plan, "prepare letter.$ext policy=$policy")
                }
            }
        }
        assertTrue("the sweep refused nothing, so it asserted nothing", seen > 0)
    }

    @Test
    fun `a refusal built by hand can still have no key, which is the hole this test watches`() {
        // Not a defect to fix here: it documents why the sweep above exists. If the defaults ever become
        // non-blank, this test fails and the sweep's guard can be simplified.
        val bare = OfficePrintPlan.Plan.Refused("NO_TEXT_IN_DOCX", "sentence")
        assertEquals("", bare.noteKey)
        assertFalse(noteKeys.contains(bare.noteKey))
    }
}
