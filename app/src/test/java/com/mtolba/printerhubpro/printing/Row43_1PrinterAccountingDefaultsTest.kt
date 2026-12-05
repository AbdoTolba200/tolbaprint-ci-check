package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 43.1, accounting half: per-printer account defaults.
 *
 * The PIN is not part of this store and never will be (see the class comment): spec 43 keeps it per
 * job in memory, and the setup screen promises the app does not save it. These tests pin the two
 * accounting strings only.
 *
 * Pure JVM: the store is exercised through injected read/write functions, so nothing here needs a
 * device, Robolectric or a real SharedPreferences.
 */
class Row43_1PrinterAccountingDefaultsTest {

    private val saved = LinkedHashMap<String, String>()

    private fun core(storeAvailable: Boolean = true) = PrinterAccountingDefaultsCore(
        read = { key -> saved[key] },
        write = { key, value ->
            if (!storeAvailable) {
                false
            } else {
                if (value == null) saved.remove(key) else saved[key] = value
                true
            }
        }
    )

    @Test
    fun `a printer with nothing saved reads back null, not an empty pair`() {
        assertNull(core().forPrinter("printer-1"))
    }

    @Test
    fun `saved values come back for that printer and only that printer`() {
        val c = core()
        assertNull(c.put("printer-1", "ACCT-9", "user-7"))
        assertNull(c.put("printer-2", "ACCT-1", "user-2"))

        assertEquals(
            PrinterAccountingDefaultsCore.Defaults("ACCT-9", "user-7"),
            c.forPrinter("printer-1")
        )
        assertEquals(
            PrinterAccountingDefaultsCore.Defaults("ACCT-1", "user-2"),
            c.forPrinter("printer-2")
        )
    }

    @Test
    fun `values are trimmed on the way in`() {
        val c = core()
        assertNull(c.put("printer-1", "  ACCT-9  ", " user-7 "))
        assertEquals(PrinterAccountingDefaultsCore.Defaults("ACCT-9", "user-7"), c.forPrinter("printer-1"))
    }

    @Test
    fun `a blank printer id is refused and nothing is written`() {
        assertEquals("PRINTER_ID_BLANK", core().put("   ", "ACCT-9", "user-7"))
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a blank account id is refused and nothing is written`() {
        assertEquals("ACCOUNT_ID_INVALID", core().put("printer-1", "", "user-7"))
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `a blank accounting user id is refused and nothing is written`() {
        assertEquals("ACCOUNTING_USER_ID_INVALID", core().put("printer-1", "ACCT-9", ""))
        assertTrue(saved.isEmpty())
    }

    @Test
    fun `an unavailable store says so instead of pretending to save`() {
        assertEquals("STORE_UNAVAILABLE", core(storeAvailable = false).put("printer-1", "ACCT-9", "user-7"))
    }

    @Test
    fun `clearing removes the entry so the printer reads back null`() {
        val c = core()
        assertNull(c.put("printer-1", "ACCT-9", "user-7"))
        assertTrue(c.clear("printer-1"))
        assertNull(c.forPrinter("printer-1"))
    }

    @Test
    fun `the codec round trips and refuses anything it did not write`() {
        val encoded = PrinterAccountingDefaultsCore.Codec.encode("ACCT-9", "user-7")
        assertEquals(
            PrinterAccountingDefaultsCore.Defaults("ACCT-9", "user-7"),
            PrinterAccountingDefaultsCore.Codec.decode(encoded)
        )
        assertNull(PrinterAccountingDefaultsCore.Codec.decode(null))
        assertNull(PrinterAccountingDefaultsCore.Codec.decode(""))
        assertNull(PrinterAccountingDefaultsCore.Codec.decode("no-separator"))
        assertNull(PrinterAccountingDefaultsCore.Codec.decode("only-one-half\n"))
        assertNull(PrinterAccountingDefaultsCore.Codec.decode("\nonly-one-half"))
    }

    @Test
    fun `a stored value that no longer validates is ignored rather than prefilled`() {
        // Someone hand-edited the prefs, or an older build wrote something this one refuses.
        saved["acct:printer-1"] = "\n"
        assertNull(core().forPrinter("printer-1"))
    }
}
