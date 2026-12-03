package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Row42_3NetworkTrustGateTest {
    @Test fun aPublicAddressIsBlockedWhateverTheId() {
        assertEquals(NetworkTrustGate.Decision.BLOCK_PUBLIC, NetworkTrustGate.decide("8.8.8.8", "home", setOf("home")))
        assertEquals(NetworkTrustGate.Decision.BLOCK_PUBLIC, NetworkTrustGate.decide("", "home", setOf("home")))
    }

    @Test fun anUnconfirmedPrivateNetworkAsksTheUser() {
        assertEquals(NetworkTrustGate.Decision.ASK_USER, NetworkTrustGate.decide("192.168.1.5", "cafe-wifi", setOf("home")))
        assertEquals(NetworkTrustGate.Decision.ASK_USER, NetworkTrustGate.decide("192.168.1.5", "", setOf("home")))
        assertFalse(NetworkTrustGate.mayConnectAutomatically("192.168.1.5", "cafe-wifi", emptySet()))
    }

    @Test fun onlyAConfirmedPrivateNetworkConnectsAutomatically() {
        assertTrue(NetworkTrustGate.mayConnectAutomatically("10.0.0.7", "home", setOf("home")))
    }

    @Test fun networkIdIsStableAndSeparatesNetworks() {
        val a = NetworkTrustGate.networkId("192.168.1.20", 24, "192.168.1.1")
        assertEquals(16, a.length)
        assertEquals(a, NetworkTrustGate.networkId("192.168.1.77", 24, "192.168.1.1"))
        assertFalse(a == NetworkTrustGate.networkId("192.168.2.20", 24, "192.168.2.1"))
        assertFalse(a == NetworkTrustGate.networkId("192.168.1.20", 24, "192.168.1.254"))
    }

    @Test fun anUnreadableNetworkHasNoId() {
        assertEquals("", NetworkTrustGate.networkId("abc", 24, "192.168.1.1"))
        assertEquals("", NetworkTrustGate.networkId("192.168.1.20", 0, "192.168.1.1"))
        assertEquals("", NetworkTrustGate.networkId("192.168.1.20", 24, ""))
        assertEquals("", NetworkTrustGate.networkId("300.1.1.1", 24, "1.1.1.1"))
    }

    private fun eval(has: Boolean, ip: String, prefix: Int, gw: String, confirmed: Set<String> = emptySet()) =
        NetworkTrustGate.evaluate(has, ip, prefix, gw, confirmed)

    @Test fun noIpv4LanAtAllIsNotEvaluatedAndFailsOpen() {
        val e = eval(false, "", 0, "")
        assertFalse(e.evaluated)
        assertEquals(NetworkTrustGate.Decision.ALLOW, e.decision)
    }

    @Test fun aPrivateAddressWithAnUnreadableGatewayFailsClosedButCanBeConfirmed() {
        val first = eval(true, "192.168.1.20", 24, "")
        assertTrue(first.evaluated)
        assertFalse(first.readable)
        assertEquals(NetworkTrustGate.Decision.ASK_USER, first.decision)
        assertTrue(first.networkId.isNotBlank())
        val confirmed = eval(true, "192.168.1.20", 24, "", setOf(first.networkId))
        assertEquals(NetworkTrustGate.Decision.ALLOW, confirmed.decision)
    }

    @Test fun anUnreadablePrefixFallsBackToASlash24Id() {
        val e = eval(true, "10.1.2.3", 0, "10.1.2.1")
        assertFalse(e.readable)
        assertEquals(NetworkTrustGate.Decision.ASK_USER, e.decision)
        assertEquals(NetworkTrustGate.networkId("10.1.2.3", 24, "10.1.2.1"), e.networkId)
    }

    @Test fun aPublicAddressIsBlockedAndAReadableUnconfirmedLanAsks() {
        assertEquals(NetworkTrustGate.Decision.BLOCK_PUBLIC, eval(true, "8.8.4.4", 24, "8.8.4.1").decision)
        val e = eval(true, "192.168.1.20", 24, "192.168.1.1")
        assertTrue(e.readable)
        assertEquals(NetworkTrustGate.Decision.ASK_USER, e.decision)
    }
}
