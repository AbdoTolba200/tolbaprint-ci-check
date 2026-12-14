package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Spec 34.26: what a margin can honestly be on each path.
 *
 * The rule this file holds: only a value bounded by what the printer advertised may be called the
 * printer's, a clamped value keeps both numbers, the Android path is the app's own choice and can
 * never be PRINTER_ADVERTISED, and the byte-only paths carry nothing at all.
 */
class MarginPolicyTest {
    /** Resets the engine's rule before and after every test, so a lost finally cannot leak a stub. */
    @get:Rule
    val marginRule = MarginRuleStub()


    /**
     * The rule lives in the engine now. These tests stub its answer instead of reimplementing it: what
     * is tested here is what MarginPolicy does with an answer, and which answer the engine gives is
     * tested in Rust (capabilities::models::row34_26_*). A Kotlin copy of the rule to keep these green
     * would be the second implementation this change removed.
     */
    private fun withMarginRule(rule: MarginRule, body: () -> Unit) {
        val previous = MarginPolicy.marginRule
        MarginPolicy.marginRule = rule
        try {
            body()
        } finally {
            MarginPolicy.marginRule = previous
        }
    }

    /** What the engine answers for a choice it accepts as it stands. */
    private fun accepted(hundredths: Int) = MarginRule { _, _, _, _, _ ->
        RustNetBridge.MarginResolution(
            top = hundredths,
            bottom = hundredths,
            left = hundredths,
            right = hundredths,
            moved = emptyList(),
            sentence = "",
            refusal = ""
        )
    }

    /** What the engine answers for a choice it had to move on every edge. */
    private fun movedTo(sent: Int, requested: Int, sentence: String) = MarginRule { _, _, _, _, _ ->
        RustNetBridge.MarginResolution(
            top = sent,
            bottom = sent,
            left = sent,
            right = sent,
            moved = MarginValues.EDGES.map { RustNetBridge.MovedMarginEdge(it, requested, sent) },
            sentence = sentence,
            refusal = ""
        )
    }

    @Test
    fun `an ipp margin the printer advertised it can print is bounded by the printer`() {
        withMarginRule(accepted(1000)) {
            val choice = MarginPolicy.resolveIpp(
                requestedHundredths = 1000,
                advertised = MarginValues.everywhere(listOf(500, 1000))
            )

            assertEquals(10, choice.appliedMm)
            assertEquals(1000, choice.appliedHundredths)
            assertEquals(MarginLimitSource.PRINTER_ADVERTISED, choice.limitSource)
            assertFalse(choice.clamped)
            assertEquals("", choice.noteAr)
            assertEquals("", choice.refusal)
        }
    }

    @Test
    fun `an ipp margin below what the printer advertised is clamped and shows both numbers`() {
        withMarginRule(movedTo(sent = 500, requested = 200, sentence = "The printer was told 5 mm on the top margin, the nearest it advertised to the 2 mm that was asked for.")) {
            val choice = MarginPolicy.resolveIpp(
                requestedHundredths = 200,
                advertised = MarginValues.everywhere(listOf(500, 1000))
            )

            assertEquals(2, choice.requestedMm)
            assertEquals(5, choice.appliedMm)
            assertEquals(MarginLimitSource.PRINTER_ADVERTISED, choice.limitSource)
            assertTrue(choice.clamped)
            // The user must see which of the two they got, not the number they typed echoed back.
            assertTrue(choice.noteAr.contains("5"))
            assertTrue(choice.noteAr.contains("2"))
            // The engine's own sentence is what the English note carries, not a second rendering of it.
            assertTrue(choice.noteEn.startsWith("The printer was told 5 mm on the top margin"))
            assertEquals(MarginValues.EDGES, choice.movedEdges)
        }
    }

    @Test
    fun `a rule that cannot be asked refuses rather than falling back to a Kotlin answer`() {
        withMarginRule(MarginRule { _, _, _, _, _ -> null }) {
            val choice = MarginPolicy.resolveIpp(
                requestedHundredths = 1000,
                advertised = MarginValues.everywhere(listOf(500, 1000))
            )

            assertEquals(MarginPolicy.UNAVAILABLE_REFUSAL, choice.refusal)
            assertFalse("an unchecked margin must not be reported as applied", choice.clamped)
            assertEquals(MarginPolicy.UNAVAILABLE_REFUSAL, choice.noteEn)
        }
    }

    @Test
    fun `a refusal from the engine is carried, not turned into a number`() {
        val sentence = "This printer does not accept a media-col margin."
        withMarginRule(MarginRule { _, _, _, _, _ ->
            RustNetBridge.MarginResolution(1000, 1000, 1000, 1000, emptyList(), "", sentence)
        }) {
            val choice = MarginPolicy.resolveIpp(1000, MarginValues.everywhere(listOf(500, 1000)))
            assertEquals(sentence, choice.refusal)
            assertEquals(sentence, choice.noteEn)
        }
    }

    @Test
    fun `an ipp margin with nothing advertised is the apps own choice`() {
        val choice = MarginPolicy.resolveIpp(requestedHundredths = 1000, advertised = null)

        assertEquals(10, choice.appliedMm)
        assertEquals(MarginLimitSource.APP_CHOSEN, choice.limitSource)
        assertFalse(choice.clamped)

        // A printer that advertised nothing on every edge has not constrained the value either: the
        // app's own choice stands, and it is never called the printer's word.
        assertEquals(
            MarginLimitSource.APP_CHOSEN,
            MarginPolicy.resolveIpp(1000, MarginValues(top = listOf(500), bottom = emptyList(), left = listOf(500), right = listOf(500))).limitSource
        )
    }

    /**
     * The one way this shape fails quietly: a stub that escapes its finally, and from then on every
     * print refuses with "the rule could not be asked". The shipped default must be the bridge.
     */
    @Test
    fun `the rule in use is the engine bridge unless a test is holding a stub`() {
        assertSame(
            "the shipped rule must be the engine's own, or every print refuses",
            MarginRule.fromBridge,
            MarginPolicy.marginRule
        )
    }

    @Test
    fun `the android path has no advertised limit`() {
        for (requested in listOf(0, 1, 5, 10, 50)) {
            val choice = MarginPolicy.resolveAndroid(requested)
            assertNotEquals(
                "Android margins are applied by the framework; nothing is advertised",
                MarginLimitSource.PRINTER_ADVERTISED,
                choice.limitSource
            )
            assertEquals(MarginLimitSource.APP_CHOSEN, choice.limitSource)
            assertEquals(requested, choice.appliedMm)
        }
    }

    @Test
    fun `the byte only paths carry no margin and say why`() {
        val choice = MarginPolicy.resolveBytesOnly(requestedMm = 10)

        assertEquals(0, choice.appliedMm)
        assertEquals(MarginLimitSource.PATH_CANNOT_CARRY, choice.limitSource)
        assertEquals(MarginPolicy.NOT_AVAILABLE_NOTE, choice.noteAr)

        // The finding is about the path, not about this app: every byte-only protocol lands here.
        assertEquals(MarginPath.BYTES_ONLY, MarginPolicy.pathFor(PrinterProtocol.RAW))
        assertEquals(MarginPath.BYTES_ONLY, MarginPolicy.pathFor(PrinterProtocol.LPD))
        assertEquals(MarginPath.BYTES_ONLY, MarginPolicy.pathFor(PrinterProtocol.AUTO))
        assertEquals(MarginPath.IPP, MarginPolicy.pathFor(PrinterProtocol.IPP))
        assertEquals(MarginPolicy.NOT_AVAILABLE_NOTE, MarginPolicy.noteFor(MarginPath.BYTES_ONLY))
    }

    @Test
    fun `a negative request is floored at zero rather than passed on`() {
        assertEquals(0, MarginPolicy.resolveAndroid(-4).appliedMm)
        assertEquals(0, MarginPolicy.resolveIpp(-4, MarginValues.everywhere(listOf(500))).requestedMm)
        assertEquals(0, MarginPolicy.resolveBytesOnly(-4).requestedMm)
    }
}
