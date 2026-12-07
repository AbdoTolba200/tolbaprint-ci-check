package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Doc 12 step 3: the classification scan has to be open while the sweep probes and classifies.
 *
 * This is the ordering half. The other half - that an answer the probe noted during an open scan
 * reaches the signal set - is proved in Rust, in
 * fingerprint_bridge::tests::an_answer_the_probe_noted_during_a_scan_reaches_the_signal_set.
 */
class ClassificationScanScopeTest {

    @Test
    fun the_scan_is_opened_before_the_probes_and_closed_after_them() = runBlocking {
        // Catches the defect this patch fixes: the sweep probing with no scan open, which drops
        // every answer the probe decoded and classifies each device on its port connection alone.
        val calls = mutableListOf<String>()
        val result = PrinterNetworkTools.withinClassificationScan(
            open = { calls += "open"; 7L },
            close = { calls += "close" },
            body = { calls += "body"; "probed" }
        )
        assertEquals("probed", result)
        assertEquals(listOf("open", "body", "close"), calls)
    }

    @Test
    fun the_scan_is_closed_when_the_probes_throw() = runBlocking {
        // Catches a sweep that leaves the scan open when a probe fails: the next sweep would be
        // refused (begin answers 0) until the process restarts.
        val calls = mutableListOf<String>()
        try {
            PrinterNetworkTools.withinClassificationScan(
                open = { calls += "open"; 1L },
                close = { calls += "close" },
                body = { calls += "body"; throw IllegalStateException("probe failed") }
            )
            fail("the probe's failure must reach the caller")
        } catch (expected: IllegalStateException) {
            assertEquals("probe failed", expected.message)
        }
        assertEquals(listOf("open", "body", "close"), calls)
    }

    @Test
    fun a_refused_scan_runs_no_probe_and_closes_nothing() = runBlocking {
        // Catches the two silent shapes: probing with no scan open (answers dropped), and closing a
        // scan this sweep never opened, which would end the sweep that does own it.
        val calls = mutableListOf<String>()
        try {
            PrinterNetworkTools.withinClassificationScan(
                open = { calls += "open"; 0L },
                close = { calls += "close" },
                body = { calls += "body"; Unit }
            )
            fail("a refused scan must throw, not run the probes")
        } catch (expected: DiscoveryChannelUnavailable) {
            assertTrue(expected.message.orEmpty().contains("another classification scan"))
        }
        assertEquals(listOf("open"), calls)
    }
}
