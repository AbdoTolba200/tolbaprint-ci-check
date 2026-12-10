package com.mtolba.printerhubpro.nativecore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sweep line exists so that a run without one can be read as "the question was never asked".
 * These tests pin the four answers it has to distinguish, and the three settings states it has to
 * name: override beats stored, stored beats derived, and a line that omits which one produced the
 * range leaves the subnet argument exactly where it was.
 */
class SweepLineTest {

    private val derived = RustNetBridge.SubnetRange(
        prefix = "10.0.2.",
        startHost = 1,
        endHost = 254,
        source = "derived",
        sweepLeavesPartOfTheNetworkUnswept = false,
        interfaceName = "wlan0",
        interfaceAddress = "10.0.2.16",
        interfacePrefixLength = 24,
        interfaceNetwork = "10.0.2.0/24"
    )

    @Test
    fun aDerivedRangeNamesTheInterfaceItCameFromAndSaysNoSettingDecidedIt() {
        val line = RustNetBridge.describeSweepChoice(
            RustNetBridge.SubnetChoice(range = derived), overridePrefix = "", storedPrefix = ""
        )
        assertTrue(line, line.contains("range=10.0.2. hosts=1-254"))
        assertTrue(line, line.contains("source=derived"))
        assertTrue(line, line.contains("interface=wlan0 10.0.2.16/24"))
        assertTrue(line, line.contains("narrowed=false"))
        assertTrue(line, line.contains("settings=no override, no stored value"))
    }

    @Test
    fun anOverrideInPlayIsNamedEvenWhenTheRangeIsAlsoDerived() {
        val line = RustNetBridge.describeSweepChoice(
            RustNetBridge.SubnetChoice(range = derived),
            overridePrefix = "192.168.7.",
            storedPrefix = ""
        )
        assertTrue(line, line.contains("settings=override=192.168.7."))
    }

    @Test
    fun aStoredValueIsNamedAndIsNotCalledAnOverride() {
        val line = RustNetBridge.describeSweepChoice(
            RustNetBridge.SubnetChoice(range = derived), overridePrefix = "", storedPrefix = "10.0.9."
        )
        assertTrue(line, line.contains("settings=stored=10.0.9."))
        assertTrue(line, !line.contains("override"))
    }

    @Test
    fun noRangeSaysWhichReasonAndIsNeverSilent() {
        val line = RustNetBridge.describeSweepChoice(
            RustNetBridge.SubnetChoice(range = null, noRangeReason = "noActiveInterfaceNamed"),
            overridePrefix = "",
            storedPrefix = ""
        )
        assertTrue(line, line.contains("not run"))
        assertTrue(line, line.contains("noActiveInterfaceNamed"))
    }

    @Test
    fun anUnloadedEngineAndARefusedEngineReadDifferently() {
        val missing = RustNetBridge.describeSweepChoice(
            RustNetBridge.SubnetChoice(range = null, engineUnavailable = true), "", ""
        )
        val refused = RustNetBridge.describeSweepChoice(
            RustNetBridge.SubnetChoice(range = null, failure = "BAD_INTERFACE_JSON"), "", ""
        )
        assertTrue(missing, missing.contains("the engine is not loaded"))
        assertTrue(refused, refused.contains("the engine refused (BAD_INTERFACE_JSON)"))
        assertEquals(false, missing == refused)
    }
}
