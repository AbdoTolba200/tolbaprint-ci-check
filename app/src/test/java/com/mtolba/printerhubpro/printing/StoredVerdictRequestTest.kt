package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Doc 12 step 3: a stored row's verdict is built from the row alone, so its request says so.
 *
 * phase4c opens a classification scan around the LAN sweep, and while it is open the engine reads
 * that scan's answers for any request about the same ip:port. `"fromStored": true` is what stops a
 * stored row from picking them up. The Rust test proves the engine honours the flag; these two
 * prove the stored path still sends it and the live probe path still does not, which is the half a
 * refactor can drop while everything stays green.
 */
class StoredVerdictRequestTest {

    private val at = 1_764_000_000_000L

    @Test
    fun aStoredVerdictsRequestSaysItComesFromTheRow() {
        val row = PrinterDevice(
            id = "p1",
            name = "Manual",
            ip = "192.168.1.90",
            lastSeen = at,
            lastOpenPorts = "515"
        )
        val captured = captureRequest { send -> row.storedVerdict(send = send) }
        assertTrue(captured, captured.contains("\"fromStored\":true"))
    }

    @Test
    fun aLiveProbesRequestDoesNotAskForStoredTreatment() {
        val captured = captureRequest { send ->
            DiscoveryFingerprint.signalsFromProbe(
                ip = "192.168.1.90",
                observedAtMs = at,
                openPorts = listOf(515),
                httpAnswered = false,
                web80 = false,
                web443 = false,
                snmpAnswered = false,
                protocol = "",
                protocolConfidence = 0,
                protocolBanner = "",
                httpTitle = "",
                httpServer = "",
                httpBody = "",
                snmpSysDescr = "",
                snmpModel = "",
                snmpPrinterName = "",
                macAddress = "",
                macVendor = "",
                mdnsServiceType = "",
                mdnsTxtRecords = emptyList(),
                reverseDnsName = "",
                send = send
            )
        }
        assertFalse(captured, captured.contains("\"fromStored\":true"))
    }

    /**
     * Runs [block] with a send that records the request and stops before the answer is parsed, so a
     * test can read what the caller actually sent without a native runtime.
     */
    private fun captureRequest(block: ((String) -> String) -> Unit): String {
        var captured = ""
        val send: (String) -> String = { request ->
            captured = request
            throw IllegalStateException("stop after the request")
        }
        try {
            block(send)
        } catch (expected: IllegalStateException) {
            assertEquals("stop after the request", expected.message)
        }
        return captured
    }
}
