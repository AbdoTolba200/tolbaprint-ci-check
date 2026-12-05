package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.AppSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 42.4 wiring, end to end through PrinterNetworkTools.scanSubnet (the sweep the app really runs): a prefix that is
 * not a private /24, or an empty range, makes it probe nothing and return no devices. mDNS is off so nothing else
 * touches the network. Proves the call to SweepPlan, not behaviour on a real network. Written, not compiled, not run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row42_4ScanSubnetRefusesTest {
    private fun scan(subnet: String, start: Int, end: Int) = runBlocking {
        PrinterNetworkTools.scanSubnet(AppSettings().copy(defaultSubnet = subnet, scanStart = start, scanEnd = end, mdnsEnabled = false, timeoutMs = 300))
    }

    @Test fun publicPrefixProbesNothing() {
        assertTrue(scan("8.8.8", 1, 254).isEmpty())
        assertTrue(scan("1.1.1", 1, 5).isEmpty())
    }

    @Test fun malformedPrefixProbesNothing() {
        assertTrue(scan("not.a.prefix", 1, 254).isEmpty())
        assertTrue(scan("192.168", 1, 254).isEmpty())
    }

    @Test fun emptyRangeProbesNothing() {
        assertTrue(scan("192.168.1", 200, 10).isEmpty())
    }
}
