package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A2: the Kotlin side of the subnet decision. Kotlin enumerates and marks the active interface; the
 * engine decides the range. These tests cover the marking and the wire shape, not the decision.
 */
class NetworkInterfaceFactsTest {

    private fun raw(name: String, isUp: Boolean, address: String, prefix: Int) =
        RawInterface(name, isUp, listOf(InterfaceAddressFact(address, prefix)))

    @Test
    fun theNamedActiveInterfaceIsTheOnlyOneFlagged() {
        val facts = NetworkInterfaceFacts.build(
            listOf(
                raw("tun0", true, "10.8.0.6", 24),
                raw("wlan0", true, "10.0.2.15", 24)
            ),
            activeName = "wlan0"
        )
        assertEquals(1, facts.count { it.isDefault })
        assertTrue(facts.first { it.name == "wlan0" }.isDefault)
        assertFalse(facts.first { it.name == "tun0" }.isDefault)
    }

    /**
     * Android cannot name the active interface, so nothing is flagged. That is an ordering fact and
     * nothing more: the engine sweeps every interface the list carries, with no active one first.
     * The name of this case used to tie a missing active name to "no range", which was the wrong
     * answer; what it asserts is that the flag is not invented and no interface is dropped.
     */
    @Test
    fun aNullActiveInterfaceNameFlagsNothingAndEveryInterfaceIsStillHandedOver() {
        val facts = NetworkInterfaceFacts.build(
            listOf(
                raw("eth0", true, "10.4.0.9", 24),
                raw("wlan0", true, "10.0.2.15", 24)
            ),
            activeName = null
        )
        assertEquals(0, facts.count { it.isDefault })
        assertEquals(listOf("eth0", "wlan0"), facts.map { it.name })
    }

    @Test
    fun anActiveInterfaceNameThatIsNotInTheEnumerationFlagsNothing() {
        val facts = NetworkInterfaceFacts.build(
            listOf(raw("eth0", true, "10.4.0.9", 24)),
            activeName = "wlan9"
        )
        assertEquals(0, facts.count { it.isDefault })
    }

    @Test
    fun aBlankActiveInterfaceNameIsTreatedAsNoNameAndTheInterfaceIsStillHandedOver() {
        val facts = NetworkInterfaceFacts.build(
            listOf(raw("eth0", true, "10.4.0.9", 24)),
            activeName = "   "
        )
        assertEquals(0, facts.count { it.isDefault })
        assertEquals(1, facts.size)
    }

    /**
     * The transport is the platform's fact and travels beside isDefault. A network Android lists
     * types its interface; one it does not list stays unknown, which the engine sweeps like a
     * physical one - and unknown is never cellular, so a missing fact cannot refuse a network.
     */
    @Test
    fun theTransportComesFromThePlatformAndAnUnlistedInterfaceStaysUnknown() {
        val facts = NetworkInterfaceFacts.build(
            listOf(
                raw("wlan0", true, "10.0.2.15", 24),
                raw("rmnet0", true, "10.64.7.9", 24),
                raw("wlan1", true, "192.168.43.1", 24)
            ),
            activeName = "wlan0",
            transports = mapOf("wlan0" to "wifi", "rmnet0" to "cellular")
        )
        assertEquals("wifi", facts.first { it.name == "wlan0" }.transport)
        assertEquals("cellular", facts.first { it.name == "rmnet0" }.transport)
        assertEquals("unknown", facts.first { it.name == "wlan1" }.transport)
    }

    /** The wire shape carries it, always written, so a log shows the fact instead of implying it. */
    @Test
    fun theJsonCarriesTheTransportBesideIsDefault() {
        val json = NetworkInterfaceFacts.toJson(
            NetworkInterfaceFacts.build(
                listOf(raw("wlan0", true, "10.0.2.15", 24)),
                activeName = "wlan0",
                transports = mapOf("wlan0" to "vpn")
            )
        )
        assertTrue(json, json.contains("\"transport\":\"vpn\""))
        assertTrue(json, json.contains("\"isDefault\":true"))
    }

    @Test
    fun theJsonCarriesEveryFieldTheEngineRequires() {
        val json = NetworkInterfaceFacts.toJson(
            NetworkInterfaceFacts.build(
                listOf(raw("wlan0", true, "10.0.2.15", 24)),
                activeName = "wlan0"
            )
        )
        // The engine rejects the request when isDefault is missing, so it must always be written.
        assertTrue(json, json.contains("\"isDefault\":true"))
        assertTrue(json, json.contains("\"isUp\":true"))
        assertTrue(json, json.contains("\"prefixLen\":24"))
        assertTrue(json, json.contains("\"address\":\"10.0.2.15\""))
        assertTrue(json, json.contains("\"name\":\"wlan0\""))
    }

    @Test
    fun anEmptyInterfaceListIsAnEmptyJsonArrayNotAnError() {
        assertEquals("[]", NetworkInterfaceFacts.toJson(emptyList()))
    }
}
