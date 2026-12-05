package com.mtolba.printerhubpro.nativecore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Doc 08 / doc 12 step 4: Rust decides which report a row is built from and marks it; Kotlin
 * looks it up. These go through the one shared selector the call sites use, so a site that stops
 * calling it is the only way to be wrong here - which is what the source guard beside this file
 * covers.
 */
class PrinterAdoptionTest {
    private fun report(
        port: Int = 631,
        ok: Boolean = true,
        adopted: Boolean = false,
        identifies: Boolean = false,
        related: Boolean = false,
        confidence: Int = 0
    ) = RustNetBridge.AdaptiveProbeResult(
        ok = ok,
        host = "fake-host",
        port = port,
        isPrinterRelated = related,
        confidence = confidence,
        identifiesAsPrinter = identifies,
        adopted = adopted
    )

    @Test
    fun theReportRustMarkedIsTheOneUsed() {
        val chosen = report(port = 631, adopted = true, identifies = true, confidence = 40)
        assertEquals(chosen, PrinterAdoption.adopted(listOf(report(port = 9100), chosen)))
    }

    @Test
    fun aReportRustDidNotMarkIsNeverAdoptedHoweverItLooks() {
        // Printer-related, identifying and at confidence 100 - and still not the row's report,
        // because Rust did not choose it. Nothing in Kotlin may overrule that.
        val notChosen = report(port = 9100, related = true, identifies = true, confidence = 100)
        assertNull(PrinterAdoption.adopted(listOf(notChosen)))
    }

    @Test
    fun confidenceAndPrinterRelatednessDecideNothing() {
        for (confidence in 0..100) {
            assertNull(
                "confidence $confidence adopted a device Rust did not",
                PrinterAdoption.adopted(listOf(report(port = 9100, related = true, confidence = confidence)))
            )
        }
    }

    @Test
    fun nothingMarkedAdoptsNothing() {
        assertNull(PrinterAdoption.adopted(listOf(report(port = 631, related = true, confidence = 95), report(port = 9100))))
    }

    @Test
    fun aProbeThatDidNotRunIsNotAdopted() {
        assertNull(PrinterAdoption.adopted(listOf(report(port = 631, ok = false, adopted = true))))
    }

    @Test
    fun theSelectorDoesNotReorderTheListRustSent() {
        // Two flagged reports would mean Rust chose twice, which it does not do; if it ever
        // happens, the first in Rust's own order wins and Kotlin still sorts nothing.
        val first = report(port = 9100, adopted = true)
        val second = report(port = 631, adopted = true)
        assertEquals(first, PrinterAdoption.adopted(listOf(first, second)))
    }

    @Test
    fun anEmptyListAdoptsNothing() {
        assertNull(PrinterAdoption.adopted(emptyList()))
    }
}
