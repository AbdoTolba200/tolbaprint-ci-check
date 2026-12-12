package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Situation 21: the network moved while the sweep was running.
 *
 * What this witnesses: the sweep's own answer says the network changed under it, instead of reporting
 * a range that no longer exists as if it were the phone's network. The comparison is on the interface
 * the sweep left by - its name and its address - because that is the fact the ranges were built from.
 *
 * What it deliberately does not do: claim anything when there is nothing to compare. A sweep that used
 * no named interface returns "", because "I could not tell" is not "it changed", and a false alarm
 * would teach the person to ignore the real one.
 */
class Situation21NetworkMovedUnderTheSweepTest {

    private fun fact(name: String, vararg addresses: String, isUp: Boolean = true) = InterfaceFact(
        name = name,
        isUp = isUp,
        isDefault = false,
        addresses = addresses.map { InterfaceAddressFact(it, 24) }
    )

    @Test
    fun aNetworkThatDidNotMoveSaysNothing() {
        val change = sweepInterfaceChange(
            used = listOf(SweepInterfaceUse("wlan0", "192.168.1.20")),
            now = listOf(fact("wlan0", "192.168.1.20"), fact("rmnet0", "10.1.2.3"))
        )

        assertEquals("", change)
    }

    @Test
    fun anInterfaceThatChangedAddressIsReportedWithBothAddresses() {
        val change = sweepInterfaceChange(
            used = listOf(SweepInterfaceUse("wlan0", "192.168.1.20")),
            now = listOf(fact("wlan0", "192.168.1.77"))
        )

        assertTrue("it says the network changed", change.contains("network changed"))
        assertTrue("it names the interface", change.contains("wlan0"))
        assertTrue("it says what the sweep left by", change.contains("192.168.1.20"))
        assertTrue("it says what the address is now", change.contains("192.168.1.77"))
        assertTrue("it says what to do", change.contains("Run it again"))
    }

    @Test
    fun anInterfaceThatIsGoneIsReportedAsGone() {
        val change = sweepInterfaceChange(
            used = listOf(SweepInterfaceUse("wlan0", "192.168.1.20")),
            now = listOf(fact("rmnet0", "10.1.2.3"))
        )

        assertTrue("it says the interface is gone rather than showing a blank address", change.contains("the interface is gone"))
    }

    @Test
    fun anInterfaceThatWentDownIsReported() {
        val change = sweepInterfaceChange(
            used = listOf(SweepInterfaceUse("wlan0", "192.168.1.20")),
            now = listOf(fact("wlan0", "192.168.1.20", isUp = false))
        )

        assertTrue("an interface that is down is not the network the sweep used", change.isNotBlank())
    }

    @Test
    fun aSweepWithNoNamedInterfaceClaimsNothing() {
        val change = sweepInterfaceChange(
            used = emptyList(),
            now = listOf(fact("wlan0", "192.168.1.20"))
        )

        assertEquals("no fact to compare is not evidence that anything changed", "", change)
    }

    @Test
    fun oneMovedInterfaceAmongSeveralIsEnoughToReport() {
        val change = sweepInterfaceChange(
            used = listOf(
                SweepInterfaceUse("wlan0", "192.168.1.20"),
                SweepInterfaceUse("tun0", "10.8.0.6")
            ),
            now = listOf(fact("wlan0", "192.168.1.20"), fact("tun0", "10.8.0.9"))
        )

        assertTrue("the VPN's address moving is the same fact as Wi-Fi's", change.contains("tun0"))
    }
}
