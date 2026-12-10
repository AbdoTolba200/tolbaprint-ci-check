package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.network.InterfaceAddressFact
import com.mtolba.printerhubpro.network.NetworkInterfaceFacts
import com.mtolba.printerhubpro.network.RawInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Situation 7: mDNS listens on one interface, and a phone can be on more than one network.
 *
 * The defect these cases pin: the engine was asked to listen with an empty interface address, so
 * it joined the group on whichever interface the system picked. With a VPN up that is the tunnel,
 * and the run still reported itself clean - "no printers here" and "we asked the wrong network"
 * were the same answer. The engine is started once per interface now, and each start names its
 * own address.
 *
 * A JVM test with a fake engine: nothing here needs a socket, a device or the native library.
 */
class MdnsInterfaceListenTest {

    private class RecordingEngine(private val listens: Boolean) : MdnsDiscovery.MdnsEngine {
        val calls = mutableListOf<String>()
        var plans = 0

        override fun plan(timeoutMs: Int): RustNetBridge.MdnsPlan {
            plans += 1
            return RustNetBridge.MdnsPlan(
                budgetMs = timeoutMs,
                discoveryWindowMs = timeoutMs / 2,
                resolveBudgetMs = timeoutMs / 2,
                resolveAttemptMs = 1200,
                serviceTypes = listOf("_ipp._tcp.", "_printer._tcp.")
            )
        }

        override fun discover(
            serviceTypes: List<String>,
            timeoutMs: Int,
            interfaceAddress: String
        ): RustNetBridge.MdnsDiscoveryResult {
            calls += interfaceAddress
            return RustNetBridge.MdnsDiscoveryResult(
                listened = listens,
                ok = listens,
                reason = if (listens) "" else "Port 5353 could not be bound for mDNS",
                services = emptyList()
            )
        }
    }

    /** An engine that listens on one address and cannot on the other, as a held port does. */
    private class HalfEngine(private val open: String) : MdnsDiscovery.MdnsEngine {
        val calls = mutableListOf<String>()
        override fun plan(timeoutMs: Int) = RustNetBridge.MdnsPlan(serviceTypes = listOf("_ipp._tcp."))
        override fun discover(
            serviceTypes: List<String>,
            timeoutMs: Int,
            interfaceAddress: String
        ): RustNetBridge.MdnsDiscoveryResult {
            calls += interfaceAddress
            val listened = interfaceAddress == open
            return RustNetBridge.MdnsDiscoveryResult(
                listened = listened,
                ok = listened,
                reason = if (listened) "" else "Port 5353 could not be bound for mDNS",
                services = emptyList()
            )
        }
    }

    private fun raw(name: String, isUp: Boolean, address: String, prefix: Int) =
        RawInterface(name, isUp, listOf(InterfaceAddressFact(address, prefix)))

    /**
     * The case the situation is named for: two networks, two listeners, each naming its own
     * address. A single call with an empty address passes nothing here.
     */
    @Test
    fun discovery_is_started_once_per_interface_with_that_interface_address() {
        val engine = RecordingEngine(listens = true)
        val addresses = listOf("10.0.2.15", "192.168.4.20")

        val pass = MdnsDiscovery.listenOnEachInterface(
            engine = engine,
            addresses = addresses,
            serviceTypes = listOf("_ipp._tcp."),
            timeoutMs = 2000
        )

        assertEquals(addresses, engine.calls)
        assertTrue("the pass ran", pass.listened)
        assertTrue("both listens were clean", pass.ok)
        assertEquals(addresses, pass.interfaces)
        assertEquals("", pass.reason)
    }

    /**
     * A pass that heard nothing anywhere says which interfaces it could not use, so the fallback
     * is not silent and the log names the addresses instead of "mDNS found nothing".
     */
    @Test
    fun a_pass_that_could_not_listen_on_any_interface_names_each_interface() {
        val engine = RecordingEngine(listens = false)

        val pass = MdnsDiscovery.listenOnEachInterface(
            engine = engine,
            addresses = listOf("10.0.2.15", "192.168.4.20"),
            serviceTypes = listOf("_ipp._tcp."),
            timeoutMs = 2000
        )

        assertFalse("nothing listened, so nothing was heard", pass.listened)
        assertFalse(pass.ok)
        assertEquals(2, engine.calls.size)
        assertTrue(pass.reason, pass.reason.contains("10.0.2.15"))
        assertTrue(pass.reason, pass.reason.contains("192.168.4.20"))
    }

    /** One listener working is a run that ran: it must not be read as a failure of the pass. */
    @Test
    fun one_interface_listening_is_a_pass_that_ran() {
        val engine = HalfEngine(open = "192.168.4.20")

        val pass = MdnsDiscovery.listenOnEachInterface(
            engine = engine,
            addresses = listOf("10.0.2.15", "192.168.4.20"),
            serviceTypes = listOf("_ipp._tcp."),
            timeoutMs = 2000
        )

        assertTrue(pass.listened)
        assertFalse("the failed interface is still reported", pass.ok)
        assertTrue(pass.reason, pass.reason.contains("10.0.2.15"))
        assertEquals(listOf("10.0.2.15", "192.168.4.20"), engine.calls)
    }

    /**
     * The addresses come from the platform's list, and the order is the active interface first so
     * the network the phone is actually using is heard even when the budget runs out. Down
     * interfaces and IPv6-only interfaces are not addresses this listener can use.
     */
    @Test
    fun the_active_interface_is_listened_on_first_and_unusable_ones_are_left_out() {
        val facts = NetworkInterfaceFacts.build(
            listOf(
                raw("rmnet0", false, "10.1.2.3", 24),
                raw("wlan1", true, "fe80::1", 64),
                raw("tun0", true, "10.8.0.6", 24),
                raw("wlan0", true, "10.0.2.15", 24)
            ),
            activeName = "wlan0"
        )

        assertEquals(
            listOf("10.0.2.15", "10.8.0.6"),
            NetworkInterfaceFacts.listenAddresses(facts)
        )
    }

    /** No interface at all is an empty list, never a made-up default. */
    @Test
    fun no_up_interface_gives_no_address_to_listen_on() {
        val facts = NetworkInterfaceFacts.build(
            listOf(raw("rmnet0", false, "10.1.2.3", 24)),
            activeName = null
        )
        assertEquals(emptyList<String>(), NetworkInterfaceFacts.listenAddresses(facts))
    }

    /**
     * The interface a resolved answer arrived on survives the hand-off to the engine and comes
     * back on the merged record: the engine merges by instance name, so a record that lost its
     * interface could not say which network it was heard on.
     */
    @Test
    fun the_interface_an_answer_arrived_on_reaches_the_engine_and_comes_back() {
        val json = RustNetBridge.mdnsResolvedJson(
            serviceName = "Office",
            serviceType = "_ipp._tcp.",
            hostAddress = "10.0.2.5",
            port = 631,
            txt = listOf("rp" to "ipp/print"),
            interfaceAddress = "10.0.2.15"
        )
        assertTrue(json, json.contains("\"interfaceAddress\":\"10.0.2.15\""))

        val merged = RustNetBridge.parseMdnsServices(
            """[{"serviceName":"Office","hostAddress":"10.0.2.5","port":631,"interfaceAddress":"10.0.2.15"}]"""
        )
        assertEquals(1, merged.size)
        assertEquals("10.0.2.15", merged[0].interfaceAddress)
    }
}
