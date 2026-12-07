package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 43.6: a saved accounting default reaches the job that prints.
 *
 * Row43_1 pinned the store. This pins the hop that was missing: the store's value, through the one
 * decision the print path calls, into the job options the send builds and the JSON that goes to the
 * native layer. The only piece of that chain a JVM test cannot execute is the single call inside
 * sendIppPrintJob; everything the call decides is here.
 */
class Row43_6AccountingPrefillTest {

    private val saved = LinkedHashMap<String, String>()

    private fun core() = PrinterAccountingDefaultsCore(
        read = { key -> saved[key] },
        write = { key, value ->
            if (value == null) saved.remove(key) else saved[key] = value
            true
        }
    )

    /** The job options as the send builds them, before and after the defaults are applied. */
    private fun jobOptions(jobAccountId: String = "", jobAccountingUserId: String = "") =
        RustNetBridge.IppJobOptions(
            jobAccountId = jobAccountId,
            jobAccountingUserId = jobAccountingUserId
        )

    @Test
    fun `a saved default reaches the job the print path builds`() {
        assertNull(core().put("printer-1", "ACC-7", "user-9"))

        val options = AccountingPrefill.apply(jobOptions(), core().forPrinter("printer-1"))
        assertEquals("ACC-7", options.jobAccountId)
        assertEquals("user-9", options.jobAccountingUserId)
        val json = RustNetBridge.ippJobOptionsJson(options)
        assertTrue(json.contains("\"jobAccountId\":\"ACC-7\""))
        assertTrue(json.contains("\"jobAccountingUserId\":\"user-9\""))
    }

    @Test
    fun `a value the job named wins over the saved default`() {
        core().put("printer-1", "ACC-7", "user-9")

        val options = AccountingPrefill.apply(
            jobOptions(jobAccountId = "JOB-1", jobAccountingUserId = "job-user"),
            core().forPrinter("printer-1")
        )
        assertEquals("JOB-1", options.jobAccountId)
        assertEquals("job-user", options.jobAccountingUserId)
    }

    @Test
    fun `a job that names only the user id keeps it and takes the account id from the defaults`() {
        core().put("printer-1", "ACC-7", "user-9")

        val options = AccountingPrefill.apply(
            jobOptions(jobAccountingUserId = "job-user"),
            core().forPrinter("printer-1")
        )
        assertEquals("ACC-7", options.jobAccountId)
        assertEquals("job-user", options.jobAccountingUserId)
    }

    @Test
    fun `nothing saved and nothing named sends no account fields`() {
        val options = AccountingPrefill.apply(jobOptions(), core().forPrinter("printer-1"))
        assertEquals("", options.jobAccountId)
        assertEquals("", options.jobAccountingUserId)
        val json = RustNetBridge.ippJobOptionsJson(options)
        assertFalse(json.contains("jobAccountId"))
        assertFalse(json.contains("jobAccountingUserId"))
    }

    @Test
    fun `a pair the store refused never reaches a job`() {
        assertEquals("ACCOUNT_ID_INVALID", core().put("printer-1", "  ", "user-9"))
        assertEquals("ACCOUNTING_USER_ID_INVALID", core().put("printer-1", "ACC-7", "bad\u0000user"))
        assertNull(core().forPrinter("printer-1"))

        val options = AccountingPrefill.apply(jobOptions(), core().forPrinter("printer-1"))
        assertTrue(AccountingPrefill.resolve("", "", core().forPrinter("printer-1")).isEmpty)
        assertEquals("", options.jobAccountId)
    }

    @Test
    fun `clearing a printer's defaults stops the prefill`() {
        core().put("printer-1", "ACC-7", "user-9")
        assertTrue(core().clear("printer-1"))

        val options = AccountingPrefill.apply(jobOptions(), core().forPrinter("printer-1"))
        assertEquals("", options.jobAccountId)
        assertEquals("", options.jobAccountingUserId)
    }

    @Test
    fun `defaults belong to the printer they were saved for`() {
        core().put("printer-1", "ACC-7", "user-9")
        core().put("printer-2", "ACC-8", "user-10")

        val first = AccountingPrefill.apply(jobOptions(), core().forPrinter("printer-1"))
        val second = AccountingPrefill.apply(jobOptions(), core().forPrinter("printer-2"))
        assertEquals("ACC-7", first.jobAccountId)
        assertEquals("ACC-8", second.jobAccountId)
    }

    @Test
    fun `every other field of the job options survives the prefill`() {
        core().put("printer-1", "ACC-7", "user-9")

        val built = RustNetBridge.IppJobOptions(
            media = "iso_a4_210x297mm",
            printQuality = 5,
            pagesPerSheet = 4,
            idempotencyKey = "key-1"
        )
        val options = AccountingPrefill.apply(built, core().forPrinter("printer-1"))
        assertEquals("iso_a4_210x297mm", options.media)
        assertEquals(5, options.printQuality)
        assertEquals(4, options.pagesPerSheet)
        assertEquals("key-1", options.idempotencyKey)
        assertEquals("ACC-7", options.jobAccountId)
    }
}
