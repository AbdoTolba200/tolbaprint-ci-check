package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** §51.4: ARP as the MAC source that needs no protocol response from the device. */
class ArpTableReaderTest {

    private val procNetArp = """
        IP address       HW type     Flags       HW address            Mask     Device
        192.168.1.1      0x1         0x2         b8:27:eb:11:22:33     *        wlan0
        192.168.1.42     0x1         0x2         00:80:77:aa:bb:cc     *        wlan0
        192.168.1.99     0x1         0x0         00:00:00:00:00:00     *        wlan0
    """.trimIndent()

    @Test
    fun theHeaderLineIsNotAnEntry() {
        val entries = ArpTableReader.parse(procNetArp)
        assertEquals(3, entries.size)
        assertFalse(entries.any { it.ip.startsWith("IP") })
        assertEquals("192.168.1.42", entries[1].ip)
        assertEquals("00:80:77:aa:bb:cc", entries[1].mac)
        assertEquals("wlan0", entries[1].device)
    }

    @Test
    fun macForReturnsTheAddressOfACompletedEntryOnly() {
        val snapshot = ArpTableReader.Snapshot(entries = ArpTableReader.parse(procNetArp), readable = true)
        assertEquals("00:80:77:aa:bb:cc", snapshot.macFor("192.168.1.42"))
        // Incomplete ARP entry: the all-zero MAC names no vendor.
        assertEquals("", snapshot.macFor("192.168.1.99"))
        assertEquals("", snapshot.macFor("192.168.1.200"))
        assertEquals("", snapshot.macFor(""))
    }

    @Test
    fun anIncompleteEntryIsMarkedIncomplete() {
        val entries = ArpTableReader.parse(procNetArp)
        assertTrue(entries[1].isComplete)
        assertFalse(entries[2].isComplete)
    }

    @Test
    fun aMissingTableIsReportedInsteadOfPretendingItIsEmpty() {
        val snapshot = ArpTableReader.read("/proc/net/arp-that-does-not-exist")
        assertFalse(snapshot.readable)
        assertTrue(snapshot.reason.contains("not available"))
        assertEquals("", snapshot.macFor("192.168.1.42"))
    }

    @Test
    fun anEmptyTableIsReadableWithAReason() {
        val parsed = ArpTableReader.parse("")
        assertTrue(parsed.isEmpty())
        val snapshot = ArpTableReader.Snapshot(entries = parsed, readable = true, reason = "ARP table is empty")
        assertTrue(snapshot.readable)
        assertEquals("ARP table is empty", snapshot.reason)
    }

    @Test
    fun theSnapshotIsCachedBetweenHosts() {
        ArpTableReader.resetCache()
        val first = ArpTableReader.snapshot(nowMs = 1_000L)
        val second = ArpTableReader.snapshot(nowMs = 3_000L)
        assertTrue(first === second)
        val afterTtl = ArpTableReader.snapshot(nowMs = 60_000L)
        assertFalse(first === afterTtl)
    }
}
