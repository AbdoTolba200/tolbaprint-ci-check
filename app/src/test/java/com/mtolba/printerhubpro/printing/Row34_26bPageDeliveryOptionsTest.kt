package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 34.26.b, the host side of the capability: what the printer said about output order, read from its own
 * Get-Printer-Attributes answer.
 *
 * PWG 5100.1 names the attribute `page-delivery-supported` and the three keywords this app can send. Three things
 * matter here, and the third is the row's standard:
 * - the keywords are read in the app's own order, not the printer's;
 * - a keyword this app cannot send is not offered, so the screen never shows a choice the app would drop;
 * - a printer that reported nothing gives an empty list, and empty is a fact the screen says out loud - its
 *   connection cannot express output order - not a refusal the app invented.
 *
 * The engine half (the `page-delivery` job attribute itself) is the protocol lane's patch; this file only holds the
 * app's reading of the capability.
 */
class Row34_26bPageDeliveryOptionsTest {

    private fun caps(json: String) = PrintDecisionInputs.reportedPageDeliveries(json)

    @Test
    fun theThreeKeywordsAreReadInTheAppsOrder() {
        // The printer lists them backwards; the control offers them in the order a person reads them.
        assertEquals(
            listOf("standard", "reverse-order", "same-order-reverse"),
            caps("""{"page-delivery-supported":["same-order-reverse","reverse-order","standard"]}""")
        )
    }

    @Test
    fun onlyWhatTheAppCanSendIsOffered() {
        assertEquals(
            listOf("reverse-order"),
            caps("""{"page-delivery-supported":["reverse-order","shuffle-pages","standard-reverse"]}""")
        )
    }

    @Test
    fun aPrinterThatReportedNothingGivesAnEmptyList() {
        assertTrue(caps("{}").isEmpty())
        assertTrue(caps("").isEmpty())
        assertTrue(caps("""{"page-delivery-supported":[]}""").isEmpty())
        // An unreadable answer is not a report: it leaves the list empty rather than inventing one.
        assertTrue(caps("not json at all").isEmpty())
    }

    @Test
    fun aSingleKeywordStringIsSplitLikeTheOtherSupportedLists() {
        assertEquals(
            listOf("standard", "reverse-order"),
            caps("""{"page-delivery-supported":"standard, reverse-order"}""")
        )
    }

    @Test
    fun theKeywordListIsTheOnePwgNames() {
        assertEquals(
            listOf("standard", "reverse-order", "same-order-reverse"),
            PrintDecisionInputs.PAGE_DELIVERY_KEYWORDS
        )
    }
}
