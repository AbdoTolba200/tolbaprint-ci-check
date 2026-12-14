package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 8.30-8.32: a recorded route belongs to the job that ran, and a new attempt is not that job. */
class OfficeOutcomeLedgerTest {

    private fun outcome(): OfficeRouteAttempts.Outcome = OfficeRouteAttempts.of(
        name = "report.docx",
        attempted = listOf(
            PrinterProtocol.IPP,
            PrinterProtocol.entries.first { it != PrinterProtocol.IPP && it != PrinterProtocol.AUTO }
        ),
        isNetwork = true,
        advertised = listOf("application/pdf")
    )!!

    @Test
    fun `a recorded outcome is readable until the next attempt on the same file begins`() {
        val ledger = OfficeOutcomeLedger()
        ledger.record("printer-1", "report.docx", outcome())
        assertNotNull(
            "what ran is the answer while no new attempt has begun",
            ledger.read("printer-1", "report.docx")
        )

        ledger.beginAttempt("printer-1", "report.docx")
        assertNull(
            "a repeat of the same name does not read the older job's outcome",
            ledger.read("printer-1", "report.docx")
        )
    }

    @Test
    fun `another printer or another file keeps its own entry`() {
        val ledger = OfficeOutcomeLedger()
        ledger.record("printer-1", "report.docx", outcome())
        ledger.beginAttempt("printer-2", "report.docx")
        ledger.beginAttempt("printer-1", "budget.xlsx")
        assertNotNull(ledger.read("printer-1", "report.docx"))
    }

    @Test
    fun `the key trims the file name and leaves the printer alone`() {
        assertEquals("p1|a.docx", OfficeOutcomeLedger.key("p1", "  a.docx  "))
        assertEquals("p 1|a.docx", OfficeOutcomeLedger.key("p 1", "a.docx"))
    }
}
