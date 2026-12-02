package com.mtolba.printerhubpro.security

import org.junit.Assert.assertEquals
import org.junit.Test

/** The record shown on the trust card must come from the address the print path dials first. Pure; hand-written values. */
class TlsPinSeenOrderTest {
    private val older = "ab".repeat(32)
    private val newer = "cd".repeat(32)

    @Test
    fun aliasRecordWinsOverAnOlderHostRecord() {
        val records = mapOf("printer.local" to older, "192.168.1.5" to newer)
        val seen = TlsPinStore.seenRecord("printer.local", listOf("192.168.1.5", "printer.local"), 443) { records[it].orEmpty() }
        assertEquals(newer, seen)
    }

    @Test
    fun hostRecordIsUsedWhenNoAliasHasOne() {
        val records = mapOf("printer.local" to older)
        val seen = TlsPinStore.seenRecord("printer.local", listOf("192.168.1.5"), 443) { records[it].orEmpty() }
        assertEquals(older, seen)
    }

    @Test
    fun noRecordAnywhereIsBlank() {
        assertEquals("", TlsPinStore.seenRecord("printer.local", listOf("192.168.1.5"), 443) { "" })
    }

    @Test
    fun withoutAliasesTheHostRecordIsReturned() {
        assertEquals(older, TlsPinStore.seenRecord("printer.local", emptyList(), 443) { older })
    }
}
