package com.mtolba.printerhubpro.network

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * 51.2b: the port scan is the first link in the chain, and until now it was the unwitnessed one.
 *
 * The Rust tables prove what the engine decides once it is handed the states, and KindInputJsonTest
 * proves the states reach the JSON. This proves the states exist at all: if the scan drops a port,
 * everything downstream stays green while the rule reads silence and never fires.
 */
class PortScanStatesTest {

    @After
    fun restoreTheRealProbe() {
        PrinterNetworkTools.portStateProbe =
            { host, port, timeoutMs, localAddress ->
                PrinterNetworkTools.isPortOpenAnswer(host, port, timeoutMs, localAddress) to null
            }
    }

    @Test
    fun theThreePrintPortsCarryTheirState() {
        val answers = mapOf(
            631 to ("refused" to PrinterNetworkTools.PortAnswer.Closed),
            9100 to ("refused" to PrinterNetworkTools.PortAnswer.Closed),
            515 to ("refused" to PrinterNetworkTools.PortAnswer.Closed)
        )
        PrinterNetworkTools.portStateProbe = { _, port, _, _ ->
            answers[port] ?: (null to PrinterNetworkTools.PortAnswer.Closed)
        }
        val scan = PrinterNetworkTools.detectOpenPrinterPortsForTest("192.168.1.50", 300)
        assertEquals("refused", scan.states[631])
        assertEquals("refused", scan.states[9100])
        assertEquals("refused", scan.states[515])
    }

    @Test
    fun aPortWithNoStateIsAbsentRatherThanRefused() {
        PrinterNetworkTools.portStateProbe = { _, port, _, _ ->
            if (port == 631) "refused" to PrinterNetworkTools.PortAnswer.Closed
            else null to PrinterNetworkTools.PortAnswer.Closed
        }
        val scan = PrinterNetworkTools.detectOpenPrinterPortsForTest("192.168.1.50", 300)
        assertEquals("refused", scan.states[631])
        assertFalse("a port the engine did not name is absent, not refused", 9100 in scan.states)
        assertFalse(515 in scan.states)
    }
}
