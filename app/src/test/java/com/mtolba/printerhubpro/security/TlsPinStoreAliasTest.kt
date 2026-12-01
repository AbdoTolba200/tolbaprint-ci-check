package com.mtolba.printerhubpro.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure helpers only: the engine calls themselves need the native library. */
class TlsPinStoreAliasTest {
    private val fp = "ab".repeat(32)

    @Test
    fun allHostsKeepsOrderAndDropsDuplicatesAndBlanks() {
        val hosts = TlsPinStore.allHosts("Printer.Local.", listOf("192.168.1.5", "printer.local", "", "192.168.1.5"), 443)
        assertEquals(listOf("Printer.Local.", "192.168.1.5"), hosts)
    }

    @Test
    fun firstSeenReturnsTheFirstNonBlankHandshakeRecord() {
        assertEquals(fp, TlsPinStore.firstSeen(listOf("", fp, "cd".repeat(32))))
        assertEquals("", TlsPinStore.firstSeen(listOf("", " ")))
    }

    @Test
    fun shownFingerprintMustMatchWhatSomeAddressPresented() {
        assertTrue(TlsPinStore.anySeenEquals(fp.uppercase(), listOf("", fp)))
        assertFalse(TlsPinStore.anySeenEquals(fp, listOf("", "cd".repeat(32))))
        assertFalse(TlsPinStore.anySeenEquals(fp, emptyList()))
    }
}
