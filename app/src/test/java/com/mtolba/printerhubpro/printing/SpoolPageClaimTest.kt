package com.mtolba.printerhubpro.printing

import android.print.PageRange
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The page-count protection on the inbound road: what the dialog asked for, and what this road does with it.
 *
 * Why the decision is not tested inside the callback: `android.printservice.PrintJob` is a final framework class
 * with no public constructor, and the spool it carries is a file descriptor the platform hands over. No JVM test
 * can build one, and a test that pretended to would be testing a mock. So the two things that decide - what the
 * dialog's ranges mean ([SpoolPageClaim]) and what to do about them ([SpoolPageGate]) - are pure and live here,
 * and the callback keeps a three-line switch whose order is checked by the last test in this file.
 *
 * What these tests prove: a spool holding fewer pages than the dialog asked for refuses with
 * [DocumentSendPolicy]'s own sentence, an unreadable spool records DOCUMENT_UNREADABLE and still prints, a
 * dialog that set no usable ranges records DOCUMENT_NOT_CHECKED and still prints, and a dialog that asked for
 * the whole document asks no count question at all. One test here is about the framework type rather than about
 * this app's code: PageRange's constructor is what refuses a range that ends before it starts, so that is where
 * the invariant is pinned.
 *
 * What they do not prove: that a device's framework fills PrintJobInfo.getPages() with what the person picked.
 * The platform documents the field as "the included pages or null if not set", so the null and empty shapes are
 * expected, not hypothetical - and they are why this road warns and records instead of refusing when the claim
 * is missing. A refusal built on a field that arrives empty would lose a job and blame the person's document.
 *
 * The mutation that must make the first gate test red: turning the comparison in [SpoolPageGate.decide] around,
 * or letting an unknown claim refuse. Both put a refusal on a job the person did ask for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpoolPageClaimTest {

    // --- what the dialog's ranges mean ---

    @Test
    fun `ranges that name pages are counted`() {
        assertEquals(3, (SpoolPageClaim.of(arrayOf(PageRange(1, 3))) as SpoolPageClaim.Claim.Named).pages)
        assertEquals(
            4,
            (SpoolPageClaim.of(arrayOf(PageRange(1, 2), PageRange(5, 6))) as SpoolPageClaim.Claim.Named).pages
        )
        assertEquals(1, (SpoolPageClaim.of(arrayOf(PageRange(7, 7))) as SpoolPageClaim.Claim.Named).pages)
    }

    @Test
    fun `no ranges set is not a claim`() {
        assertTrue(SpoolPageClaim.of(null) is SpoolPageClaim.Claim.Unknown)
        assertTrue(SpoolPageClaim.of(emptyArray()) is SpoolPageClaim.Claim.Unknown)
    }

    @Test
    fun `the whole document is everything, not a number`() {
        // What the dialog leaves behind when the person prints all of it: PageRange.ALL_PAGES, which is
        // 0..Integer.MAX_VALUE. Read as a count it would be a claim of two billion pages.
        assertTrue(SpoolPageClaim.of(arrayOf(PageRange.ALL_PAGES)) is SpoolPageClaim.Claim.Everything)
    }

    @Test
    fun `the framework type is what refuses an impossible range, and this is the witness for that`() {
        // This used to assert that SpoolPageClaim.of turned PageRange(3, 1) and PageRange(-1, 4) into no claim.
        // It could not: PageRange's own constructor throws for both, so the assertion never ran and the branch
        // in of() that it was written for could never fire. The guard is gone and the invariant is the type's,
        // so the test that protects it is a test of the type. If the framework ever loosens, this fails, and the
        // check has to go back into the loop.
        assertThrows(IllegalArgumentException::class.java) { PageRange(3, 1) }
        assertThrows(IllegalArgumentException::class.java) { PageRange(-1, 4) }
        // The plausible-maximum guard is reachable and stays: a range past any document a person could have
        // picked is not a claim.
        assertTrue(
            "a range past any plausible document must not become a claim",
            SpoolPageClaim.of(arrayOf(PageRange(1, SpoolPageClaim.MAX_PLAUSIBLE_PAGES + 1))) is
                SpoolPageClaim.Claim.Unknown
        )
    }

    // --- what the road does with them ---

    @Test
    fun `a spool holding fewer pages than the dialog asked for refuses with the policy's sentence`() {
        val decision = SpoolPageGate.decide(2, SpoolPageClaim.Claim.Named(3))

        assertTrue("expected a refusal, got $decision", decision is SpoolPageGate.Decision.Refuse)
        assertEquals(
            "the refusal must be the same sentence the direct road uses",
            DocumentSendPolicy.sentence(DocumentIdentity.Check.PagesMissing(2, 3)),
            (decision as SpoolPageGate.Decision.Refuse).message
        )
    }

    @Test
    fun `a spool holding the pages the dialog asked for prints and says nothing`() {
        assertTrue(SpoolPageGate.decide(3, SpoolPageClaim.Claim.Named(3)) is SpoolPageGate.Decision.Proceed)
        // More pages in the spool than the ranges name is not a loss: the ranges are a selection, and a spool
        // that holds more is not a page that went missing.
        assertTrue(SpoolPageGate.decide(4, SpoolPageClaim.Claim.Named(3)) is SpoolPageGate.Decision.Proceed)
    }

    @Test
    fun `a spool that cannot be counted records unreadable and still prints`() {
        listOf(null, 0).forEach { spoolPages ->
            val decision = SpoolPageGate.decide(spoolPages, SpoolPageClaim.Claim.Named(3))
            assertTrue("a file that cannot be counted must not refuse: $decision",
                decision is SpoolPageGate.Decision.Record)
            assertEquals(
                DocumentSendPolicy.CODE_UNREADABLE,
                (decision as SpoolPageGate.Decision.Record).code
            )
        }
    }

    @Test
    fun `a dialog that set no usable ranges records not checked and never refuses`() {
        val decision = SpoolPageGate.decide(2, SpoolPageClaim.Claim.Unknown)

        assertTrue("an unknown claim must never refuse: $decision", decision is SpoolPageGate.Decision.Record)
        assertEquals(
            DocumentSendPolicy.CODE_NOT_CHECKED,
            (decision as SpoolPageGate.Decision.Record).code
        )
        // And a whole-document job has nothing to compare, so it records nothing either.
        assertTrue(SpoolPageGate.decide(2, SpoolPageClaim.Claim.Everything) is SpoolPageGate.Decision.Proceed)
    }

    // --- the wiring, as far as a JVM can see it ---

    @Test
    fun `the refusal happens before the job is submitted`() {
        // An order guard, not a behaviour witness: the callback itself cannot be driven here (see the header).
        // What it catches is someone moving the gate below the submit, where a refusal would arrive after the
        // job had already been written to the row.
        val source = listOf(
            "app/src/main/java/com/mtolba/printerhubpro/service/TolbaPrintPrintService.kt",
            "src/main/java/com/mtolba/printerhubpro/service/TolbaPrintPrintService.kt",
        ).map(::File).firstOrNull { it.isFile }
        assertTrue("order guard must find the print service", source != null)
        val text = source!!.readText()
        val gate = text.indexOf("SpoolPageGate.decide(")
        val refuse = text.indexOf("is SpoolPageGate.Decision.Refuse")
        val submit = text.indexOf("repo.submitCanonicalPrintPlan(")
        assertTrue("the gate is gone from the print service", gate >= 0)
        assertTrue("the refusal branch is gone from the print service", refuse >= 0)
        assertTrue("the submit is gone from the print service", submit >= 0)
        assertTrue("the gate must be decided before the submit, not after it", gate < submit)
        assertTrue("the refusal must be thrown before the submit, not after it", refuse < submit)
    }
}
