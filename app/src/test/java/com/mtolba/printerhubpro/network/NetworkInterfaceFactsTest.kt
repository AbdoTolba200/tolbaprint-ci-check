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
     * The case the engine must not resolve by enumeration order: Android cannot name the active
     * interface, so nothing is flagged and the engine answers "no range". A name-order fall-through
     * here would sweep tun0 and report it as a scan.
     */
    @Test
    fun aNullActiveInterfaceNameFlagsNothingSoTheEngineHasNoRange() {
        val facts = NetworkInterfaceFacts.build(
            listOf(
                raw("eth0", true, "10.4.0.9", 24),
                raw("wlan0", true, "10.0.2.15", 24)
            ),
            activeName = null
        )
        assertEquals(0, facts.count { it.isDefault })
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
    fun aBlankActiveInterfaceNameIsTreatedAsNoName() {
        val facts = NetworkInterfaceFacts.build(
            listOf(raw("eth0", true, "10.4.0.9", 24)),
            activeName = "   "
        )
        assertEquals(0, facts.count { it.isDefault })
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
