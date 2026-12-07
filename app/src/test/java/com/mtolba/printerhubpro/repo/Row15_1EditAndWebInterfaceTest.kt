package com.mtolba.printerhubpro.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 15.1, the parts that were missing at head: Edit Printer (validated) and Open Printer Web Interface.
 * The other twelve items (add, delete, rename, default, favorite, groups, notes, manual connection, test connection,
 * refresh status, refresh capabilities, history) are covered by their own tests; groups by Row15_2PrinterGroupsTest.
 * Not covered: the edit screen and the browser launch (host), and editPrinter's database write (needs Room).
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row15_1EditAndWebInterfaceTest {
    @Test fun addressesMustBeRealIpsOrHostnames() {
        for (ok in listOf("192.168.1.20", "10.0.0.1", "printer.local", "hp-office", " 192.168.0.5 ")) assertTrue(ok, PrinterEditRules.isValidAddress(ok))
        for (bad in listOf("", "  ", "300.1.1.1", "1.2.3", "1.2.3.4.5", "999", "a b", "http://1.2.3.4", "1.2.3.4:631", "-x", "host_name")) assertFalse(bad, PrinterEditRules.isValidAddress(bad))
    }

    @Test fun checkReportsTheFirstProblemAndNullFieldsAreSkipped() {
        assertNull(PrinterEditRules.check(null, null))
        assertEquals("BAD_ADDRESS", PrinterEditRules.check("nope nope", null))
        assertEquals("NOTES_TOO_LONG", PrinterEditRules.check(null, "x".repeat(2001)))
        assertNull(PrinterEditRules.check("192.168.1.9", "x".repeat(2000)))
    }

    @Test fun webInterfaceUsesTheStoredAddressWhenItIsThePrintersOwn() {
        assertEquals("http://192.168.1.20/admin", PrinterWebInterface.urlFor("192.168.1.20", "http://192.168.1.20/admin", true, 80))
        assertEquals("https://printer.local/", PrinterWebInterface.urlFor("192.168.1.20", "https://printer.local/", true, 80))
    }

    @Test fun webInterfaceRefusesForeignOrLoginCarryingAddresses() {
        assertNull(PrinterWebInterface.urlFor("192.168.1.20", "http://evil.example.com/", false, 80))
        assertNull(PrinterWebInterface.urlFor("192.168.1.20", "http://user:pw@192.168.1.20/", false, 80))
        assertNull(PrinterWebInterface.urlFor("192.168.1.20", "ftp://192.168.1.20/", false, 80))
        // a foreign stored address falls back to the printer's own, when it reported a web service
        assertEquals("http://192.168.1.20", PrinterWebInterface.urlFor("192.168.1.20", "http://evil.example.com/", true, 80))
    }

    @Test fun webInterfaceIsBuiltFromIpAndPortOnlyWhenAWebServiceWasReported() {
        assertNull(PrinterWebInterface.urlFor("192.168.1.20", "", false, 80))
        assertEquals("http://192.168.1.20", PrinterWebInterface.urlFor("192.168.1.20", "", true, 80))
        assertEquals("https://192.168.1.20", PrinterWebInterface.urlFor("192.168.1.20", "", true, 443))
        assertEquals("http://192.168.1.20:8080", PrinterWebInterface.urlFor("192.168.1.20", "", true, 8080))
        assertEquals("bad port falls back to 80", "http://192.168.1.20", PrinterWebInterface.urlFor("192.168.1.20", "", true, 0))
        assertNull(PrinterWebInterface.urlFor("", "", true, 80))
    }

    @Test fun privateAddressRanges() {
        for (h in listOf("10.1.2.3", "192.168.0.1", "172.16.0.1", "172.31.255.1", "169.254.1.1", "x.local")) assertTrue(h, PrinterWebInterface.isPrivate(h))
        for (h in listOf("8.8.8.8", "172.32.0.1", "172.15.0.1", "example.com")) assertFalse(h, PrinterWebInterface.isPrivate(h))
    }
}
