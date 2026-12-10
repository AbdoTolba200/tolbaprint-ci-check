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
 * the Rust tests and the wire shape by `SubnetChoiceBridgeTest`; here the live enumeration, the active
 * interface name Android reports, the JSON, the JNI call and the reply are all real.
 *
 * What this proves, and no more: the engine reports back the prefix the platform reported for the address
 * on the interface the engine named. It reads the host's interfaces itself, with
 * `java.net.NetworkInterface`, rather than through the app's own enumeration, and it looks the reply's own
 * interface name and address up in that list. It does not claim the engine chooses a network correctly,
 * and it does not require the host to be on any particular subnet.
 *
 * Two earlier versions of this test were wrong in the same way, one after the other: the first asserted
 * the emulator's guest range was 10.0.2.x, which is a fact about the runner's network; the second kept a
 * map from the first three octets to a prefix length, which cannot tell two interfaces apart when they
 * share a prefix, so it reported one interface's number while the engine reported the active interface's.
 * On a runner with one interface the collision cannot arise, so the two-interface case is not exercised
 * there - the lookup below is written so that it would still be correct if it were.
 *
 * Status: written, not compiled and not run here; CI's androidtest job compiles and runs it.
 */
@RunWith(AndroidJUnit4::class)
class DiscoverySubnetChoiceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theEngineReportsThePrefixThePlatformReportedForTheInterfaceItNamed() {
        val json = NetworkInterfaceFacts.toJson(NetworkInterfaceFacts.read(context))
        val choice = RustNetBridge.chooseSubnet("", "", 1, 254, json)
        assertFalse("engine unavailable: ${choice.failure} (json: $json)", choice.engineUnavailable)
        val range = choice.range
        assertNotNull("no range: ${choice.noRangeReason} (json: $json)", range)
        range!!

        // The host's own addresses, read here rather than taken from the app's enumeration, so the test
        // cannot agree with a bug in the thing it is checking.
        val hostAddresses = hostIpv4Addresses()
        val platform = hostAddresses.firstOrNull {
            it.interfaceName == range.interfaceName && it.address == range.interfaceAddress
        }
        assertNotNull(
            "the engine named ${range.interfaceName} ${range.interfaceAddress}, and this host does not " +
                "report that address on that interface: $hostAddresses (json: $json)",
            platform
        )
        platform!!

        assertEquals(
            "the engine's prefix length for ${range.interfaceAddress} on ${range.interfaceName} is not " +
                "the platform's: platform $platform (json: $json)",
            platform.prefixLength,
            range.interfacePrefixLength
        )
        assertTrue(
            "the engine's not-a-/24 flag disagrees with the platform's prefix: platform $platform, " +
                "flag ${range.sweepLeavesPartOfTheNetworkUnswept} (json: $json)",
            (platform.prefixLength != 24) == range.sweepLeavesPartOfTheNetworkUnswept
        )
        assertEquals(
            "the engine's interface network is not the one this address and prefix make: platform $platform " +
                "(json: $json)",
            networkOf(platform.address, platform.prefixLength),
            range.interfaceNetwork
        )
        assertEquals(
            "the derived prefix is not the first three octets of the address the engine named: $platform " +
                "(json: $json)",
            platform.address.split(".").take(3).joinToString("."),
            range.prefix
        )
        assertFalse("the engine derived a loopback range: ${range.prefix} (json: $json)",
            range.prefix.startsWith("127."))
        assertEquals("derived", range.source)
        assertEquals(1, range.startHost)
        assertEquals(254, range.endHost)
    }

    @Test
    fun aStoredSubnetStillWinsOverTheLiveNetwork() {
        val json = NetworkInterfaceFacts.toJson(NetworkInterfaceFacts.read(context))
        val choice = RustNetBridge.chooseSubnet("", "192.168.1", 1, 254, json)
        val range = choice.range
        assertNotNull("no range: ${choice.noRangeReason} (json: $json)", range)
        assertEquals("192.168.1", range!!.prefix)
        assertEquals("stored", range.source)
    }

    /** One IPv4 address the host reports, with the interface that carries it and the platform's prefix. */
    private data class HostAddress(val interfaceName: String, val address: String, val prefixLength: Int)

    private fun hostIpv4Addresses(): List<HostAddress> {
        val out = mutableListOf<HostAddress>()
        java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { nif ->
            if (!runCatching { nif.isUp }.getOrDefault(false)) return@forEach
            val name = nif.name.orEmpty()
            nif.interfaceAddresses.forEach { entry ->
                val address = entry.address
                if (address is java.net.Inet4Address && !address.isLoopbackAddress) {
                    val host = address.hostAddress.orEmpty()
                    val length = entry.networkPrefixLength.toInt()
                    // A length of 0 means the platform did not say, so it is not a fact to compare.
                    if (isIpv4(host) && length in 1..32) out.add(HostAddress(name, host, length))
                }
            }
        }
        return out
    }

    private fun isIpv4(value: String): Boolean {
        val parts = value.split(".")
        return parts.size == 4 && parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }
    }

    /** The network this address and prefix make, in the engine's own "a.b.c.d/len" shape. */
    private fun networkOf(address: String, prefixLength: Int): String {
        val octets = address.split(".").map { it.toInt() }
        val value = (octets[0].toLong() shl 24) or (octets[1].toLong() shl 16) or
            (octets[2].toLong() shl 8) or octets[3].toLong()
        val bits = prefixLength.coerceIn(0, 32)
        val mask = if (bits == 0) 0L else (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
        val network = value and mask
        return "${(network shr 24) and 0xFF}.${(network shr 16) and 0xFF}." +
            "${(network shr 8) and 0xFF}.${network and 0xFF}/$bits"
    }
}
