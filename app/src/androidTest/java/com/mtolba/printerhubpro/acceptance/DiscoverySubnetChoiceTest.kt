package com.mtolba.printerhubpro.acceptance

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.network.NetworkInterfaceFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A1/A2 acceptance on a device: the host's own interface list through the real JNI bridge.
 *
 * This is the Kotlin-to-Rust hand-off, not the decision on its own. The decision is proved on the JVM by
 * the Rust tests (`a_blank_stored_subnet_on_an_emulator_interface_sweeps_10_0_2_not_192_168_1`) and the
 * wire shape by `SubnetChoiceBridgeTest`; here the live enumeration, the active interface name Android
 * reports, the JSON, the JNI call and the reply are all real.
 *
 * What this asserts is the behaviour, not the runner: the range the engine chose is derived from an
 * address this host actually reports, it is not loopback, and the engine's "this interface is not a
 * /24" flag agrees with the prefix the platform reports for that interface. Nothing here requires the
 * host to be on a /24: on a /16 the flag and the platform both say "not a /24" and the test holds.
 * The test reads the host's interfaces itself, with `java.net.NetworkInterface`, rather than through
 * the app's own enumeration, so it cannot agree with a bug in the thing it is checking. An earlier
 * version asserted the emulator's guest range was 10.0.2.x, which is a fact about the runner's
 * network rather than about the app: it failed on a runner whose subnet was different, and it would
 * have passed on any device that happened to sit on 10.0.2.0/24 whatever the engine did.
 *
 * Status: written, not compiled and not run here; CI's androidtest job compiles and runs it.
 */
@RunWith(AndroidJUnit4::class)
class DiscoverySubnetChoiceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theLiveNetworkProducesARangeDerivedFromOneOfTheHostsOwnAddresses() {
        val json = NetworkInterfaceFacts.toJson(NetworkInterfaceFacts.read(context))
        val choice = RustNetBridge.chooseSubnet("", "", 1, 254, json)
        assertFalse("engine unavailable: ${choice.failure}", choice.engineUnavailable)
        val range = choice.range
        assertNotNull("no range: ${choice.noRangeReason} from $json", range)

        // The host's own IPv4 interfaces, read here rather than taken from the app's enumeration.
        val hostPrefixes = hostIpv4Prefixes()
        assertTrue(
            "this device reports no non-loopback IPv4 interface, so there is nothing to derive from: $json",
            hostPrefixes.isNotEmpty()
        )

        val prefix = range!!.prefix
        assertEquals("derived", range.source)
        assertFalse("the engine derived a loopback range: $prefix", prefix.startsWith("127."))
        assertTrue(
            "the range $prefix was not derived from any address this host reports: $hostPrefixes",
            hostPrefixes.containsKey(prefix)
        )
        // The flag is app behaviour and the platform's prefix is the ground truth, so this witnesses the
        // flag against the host instead of against a constant: on a /16 network both say "not a /24", and
        // an engine that mis-reported the flag still reds here.
        assertTrue(
            "the engine's not-a-/24 flag disagrees with the platform's prefix for $prefix: " +
                "the platform reports $hostPrefixes, the engine flag says ${range.interfacePrefixIsNotA24}",
            (hostPrefixes[prefix] != 24) == range.interfacePrefixIsNotA24
        )
        assertEquals(1, range.startHost)
        assertEquals(254, range.endHost)
        // No bare `assertFalse(range.interfacePrefixIsNotA24)` here: that is the same demand as the
        // /24 check above, and on a host that is not on a /24 it would red a correct engine. The flag
        // is witnessed against the platform's prefix instead, where it can fail for the right reason.
    }

    @Test
    fun aStoredSubnetStillWinsOverTheLiveNetwork() {
        val json = NetworkInterfaceFacts.toJson(NetworkInterfaceFacts.read(context))
        val choice = RustNetBridge.chooseSubnet("", "192.168.1", 1, 254, json)
        val range = choice.range
        assertNotNull("no range: ${choice.noRangeReason} from $json", range)
        assertEquals("192.168.1", range!!.prefix)
        assertEquals("stored", range.source)
    }

    /** Every non-loopback IPv4 address this host reports, as first-three-octets to prefix length. */
    private fun hostIpv4Prefixes(): Map<String, Int> {
        val prefixes = mutableMapOf<String, Int>()
        java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { nif ->
            if (!runCatching { nif.isUp }.getOrDefault(false)) return@forEach
            nif.interfaceAddresses.forEach { entry ->
                val address = entry.address
                if (address is java.net.Inet4Address && !address.isLoopbackAddress) {
                    val octets = address.hostAddress.orEmpty().split(".")
                    if (octets.size == 4 && octets.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }) {
                        val length = entry.networkPrefixLength.toInt()
                        // A length of 0 means the platform did not say, and says nothing about the interface.
                        if (length in 1..32) prefixes[octets.take(3).joinToString(".")] = length
                    }
                }
            }
        }
        return prefixes
    }
}
