package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a Wi-Fi Direct peer's row may say about its page, and the one route to webSupported.
 *
 * The peer gives an address; the address is permission to ask. Only a page that answered as a printer turns
 * webSupported on, and every other state - not asked, answered with nothing, somebody else's login, no answer
 * at all - leaves it false and says which of those it was. A row that says "page answered" when nothing was
 * asked is the same defect as a row that says a printer answered when only an address existed.
 */
class RowWifiDirectPageOutcomeTest {

    private fun outcome(verdict: PageVerdict?) = WifiDirectPeerIdentity.pageOutcome(verdict)

    @Test
    fun onlyAPrinterAnswerTurnsWebSupportOn() {
        assertTrue(outcome(PageVerdict.Printer("cartridge")).webSupported)
        assertFalse("an empty page", outcome(PageVerdict.Nothing).webSupported)
        assertFalse("someone else's login", outcome(PageVerdict.NotAPrinter("HTTP 401: it wants credentials")).webSupported)
        assertFalse("no answer", outcome(PageVerdict.NoAnswer("timed out after 300ms")).webSupported)
        assertFalse("never asked", outcome(null).webSupported)
    }

    @Test
    fun everyStateSaysSomethingDifferentOnTheRow() {
        val kinds = listOf(
            outcome(null).deviceKind,
            outcome(PageVerdict.Printer("cartridge")).deviceKind,
            outcome(PageVerdict.Nothing).deviceKind,
            outcome(PageVerdict.NotAPrinter("a page that mentions \"login\" and nothing about printing")).deviceKind,
            outcome(PageVerdict.NoAnswer("timed out after 300ms")).deviceKind
        )
        assertEquals("five states, five wordings", 5, kinds.toSet().size)
    }

    @Test
    fun aPeerThatWasNeverAskedDoesNotSayAPageAnswered() {
        val notAsked = outcome(null)
        assertEquals("(page not checked)", notAsked.deviceKind)
        assertFalse(notAsked.deviceKind.contains("answered"))
        assertFalse(notAsked.details.contains("answered"))
    }

    @Test
    fun theEvidenceThatDecidedItIsOnTheRow() {
        assertEquals(
            "The peer's own page answered and named cartridge.",
            outcome(PageVerdict.Printer("cartridge")).details
        )
    }

    @Test
    fun theReasonForNoAnswerIsCarriedNotFlattened() {
        assertEquals(
            "No page answered at the peer's address: timed out after 300ms",
            outcome(PageVerdict.NoAnswer("timed out after 300ms")).details
        )
    }
}
