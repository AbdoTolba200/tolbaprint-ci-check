package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.network.LanSweep
import com.mtolba.printerhubpro.network.SweepCoverage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A2: the coverage object the Dart discovery state reads. An empty device list can mean "the network
 * is empty", "we only swept part of it" or "nothing was attempted", and those must not collapse into
 * one sentence.
 */
class SweepCoveragePayloadTest {

    private fun coverage(
        narrowed: Boolean,
        prefixLength: Int = 24,
        prefix: String = "10.0.2",
        start: Int = 1,
        end: Int = 254,
        source: String = "derived"
    ) = SweepCoverage(
        prefix = prefix,
        startHost = start,
        endHost = end,
        source = source,
        interfaceName = "wlan0",
        interfaceAddress = "10.0.2.15",
        interfacePrefixLength = prefixLength,
        interfaceNetwork = if (narrowed) "10.0.0.0/16" else "10.0.2.0/24",
        narrowed = narrowed
    )

    @Test
    fun aFullSlash24SweepIsFullAndCarriesTheRangeActuallySwept() {
        val payload = FlutterUiBridgeMapper.sweepCoveragePayload(
            LanSweep(devices = emptyList(), coverage = coverage(narrowed = false))
        )
        assertEquals("full", payload?.get("kind"))
        // The range actually swept: .0 and .255 are never probed, so this is not a CIDR string.
        assertEquals("10.0.2.1-254", payload?.get("sweptPrefix"))
        assertEquals(254, payload?.get("sweptHosts"))
        assertEquals("derived", payload?.get("source"))
        assertEquals(false, payload?.get("truncated"))
        assertFalse(payload!!.containsKey("networkPrefixLength"))
        assertFalse(payload.containsKey("networkPrefix"))
    }

    @Test
    fun aNarrowedSweepIsPartialAndCarriesTheInterfacePrefixLength() {
        val payload = FlutterUiBridgeMapper.sweepCoveragePayload(
            LanSweep(devices = emptyList(), coverage = coverage(narrowed = true, prefixLength = 16))
        )
        assertEquals("partial", payload?.get("kind"))
        assertEquals(16, payload?.get("networkPrefixLength"))
        assertEquals("10.0.0.0/16", payload?.get("networkPrefix"))
        assertEquals("10.0.2.1-254", payload?.get("sweptPrefix"))
        assertEquals(254, payload?.get("sweptHosts"))
    }

    @Test
    fun noSweepThisSessionHasNoCoverageObjectAtAll() {
        assertNull(FlutterUiBridgeMapper.sweepCoveragePayload(null))
    }

    @Test
    fun aSweepWithNoRangeIsNoneAndNamesTheEngineReason() {
        val payload = FlutterUiBridgeMapper.sweepCoveragePayload(
            LanSweep(
                devices = emptyList(),
                refused = true,
                refusalCode = "NO_USABLE_INTERFACE",
                refusalDetail = "noActiveInterfaceNamed"
            )
        )
        assertEquals("none", payload?.get("kind"))
        assertEquals("noActiveInterfaceNamed", payload?.get("reason"))
        assertEquals("unavailable", payload?.get("reasonFamily"))
        assertFalse(payload!!.containsKey("sweptPrefix"))
        assertFalse(payload.containsKey("sweptHosts"))
    }

    @Test
    fun aGateRefusalBecomesItsCamelCaseReason() {
        val payload = FlutterUiBridgeMapper.sweepCoveragePayload(
            LanSweep(devices = emptyList(), refused = true, refusalCode = "NETWORK_NEEDS_CONFIRMATION")
        )
        assertEquals("none", payload?.get("kind"))
        assertEquals("networkNeedsConfirmation", payload?.get("reason"))
        assertEquals("refused", payload?.get("reasonFamily"))
    }

    @Test
    fun anEngineThatWasNotThereIsItsOwnReason() {
        val payload = FlutterUiBridgeMapper.sweepCoveragePayload(
            LanSweep(devices = emptyList(), refused = true, refusalCode = "ENGINE_UNAVAILABLE")
        )
        assertEquals("none", payload?.get("kind"))
        assertEquals("engineUnavailable", payload?.get("reason"))
        assertEquals("unavailable", payload?.get("reasonFamily"))
    }

    @Test
    fun anUnrecognisedCodeIsUnknownAndNeverBlank() {
        val payload = FlutterUiBridgeMapper.sweepCoveragePayload(
            LanSweep(devices = emptyList(), refused = true, refusalCode = "SOMETHING_NEW")
        )
        assertEquals("none", payload?.get("kind"))
        assertEquals("unknown", payload?.get("reason"))
        assertEquals("unavailable", payload?.get("reasonFamily"))
    }

    @Test
    fun aTruncatedSweepReportsTheHostsItActuallyProbed() {
        val payload = FlutterUiBridgeMapper.sweepCoveragePayload(
            LanSweep(
                devices = emptyList(),
                truncated = true,
                hostsInRange = 254,
                hostsNotReached = 100,
                coverage = coverage(narrowed = false)
            )
        )
        assertEquals("full", payload?.get("kind"))
        assertEquals(true, payload?.get("truncated"))
        assertEquals(154, payload?.get("sweptHosts"))
    }

    /**
     * The two families are different facts and the consumer must tell them apart without knowing our
     * codes: "nothing could be tried" versus "a range was supplied and refused".
     */
    @Test
    fun theTwoReasonFamiliesAreDistinguishable() {
        val unavailable = listOf(
            "noActiveInterfaceNamed",
            "activeInterfaceHasNoSweepableAddress",
            // A network that hands out only IPv6. Unavailable, not refused: the person did nothing
            // wrong, and the sentence they get is about the network's address family.
            "activeInterfaceIsIpv6Only",
            "engineUnavailable",
            "subnetChoiceFailed",
            "unknown"
        )
        val refused = listOf(
            "prefixNotPrivate",
            "rangeInverted",
            "rangeTooLarge",
            "hostOutOfRange",
            "unknownNetworkKind",
            "networkNeedsConfirmation",
            "noticeNotAcknowledged",
            "noSession"
        )
        unavailable.forEach { assertEquals(it, "unavailable", FlutterUiBridgeMapper.coverageReasonFamily(it)) }
        refused.forEach { assertEquals(it, "refused", FlutterUiBridgeMapper.coverageReasonFamily(it)) }
        assertEquals(emptyList<String>(), unavailable.filter { it in refused })
    }

    @Test
    fun aUserStoredRangeReportsItsOwnHostsAndIsNotPartial() {
        val payload = FlutterUiBridgeMapper.sweepCoveragePayload(
            LanSweep(
                devices = emptyList(),
                coverage = coverage(
                    narrowed = false,
                    prefix = "192.168.1",
                    start = 10,
                    end = 50,
                    source = "stored"
                )
            )
        )
        assertEquals("full", payload?.get("kind"))
        assertEquals("192.168.1.10-50", payload?.get("sweptPrefix"))
        assertEquals(41, payload?.get("sweptHosts"))
        assertEquals("stored", payload?.get("source"))
        assertTrue(payload!!.containsKey("kind"))
    }
}
