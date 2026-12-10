package com.mtolba.printerhubpro.nativecore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A2: the Kotlin side of the engine's subnet answer.
 *
 * The JSON literals here are the exact shapes the engine's own bridge tests assert
 * (native/printer_core/src/lib.rs, subnet_bridge_tests). Pinning both sides to the same literals is
 * what makes a drift on either side fail a test instead of a sweep.
 *
 * Robolectric because one test drives the runtime-load path, and that path reports through
 * android.util.Log; this is the runner the repo's other Android-touching unit tests use. The rest of
 * the class needs nothing from Android, and `unitTests.returnDefaultValues` stays off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubnetChoiceBridgeTest {

    /** The engine's reply for a blank stored subnet and the emulator's wlan0 10.0.2.15/24. */
    private val emulatorRange =
        """{"ok":true,"range":{"prefix":"10.0.2","startHost":1,"endHost":254,"source":"derived","sweepLeavesPartOfTheNetworkUnswept":false,"interface":{"name":"wlan0","address":"10.0.2.15","prefixLen":24,"isDefault":true},"interfaceNetwork":"10.0.2.0/24"}}"""

    @Test
    fun theKotlinSideReadsTheRangeTheEngineReturnsForTheEmulator() {
        val choice = RustNetBridge.parseSubnetChoice(emulatorRange)
        val range = choice.range
        assertNotNull(choice.failure, range)
        assertEquals("10.0.2", range!!.prefix)
        assertEquals(1, range.startHost)
        assertEquals(254, range.endHost)
        assertEquals("derived", range.source)
        assertEquals("wlan0", range.interfaceName)
        assertEquals("10.0.2.15", range.interfaceAddress)
        assertEquals(24, range.interfacePrefixLength)
        assertEquals("10.0.2.0/24", range.interfaceNetwork)
        assertFalse(range.sweepLeavesPartOfTheNetworkUnswept)
    }

    @Test
    fun aNarrowedRangeSurvivesTheTripAndSaysSo() {
        val json =
            """{"ok":true,"range":{"prefix":"10.7.3","startHost":1,"endHost":254,"source":"derived","sweepLeavesPartOfTheNetworkUnswept":true,"interface":{"name":"wlan0","address":"10.7.3.9","prefixLen":16,"isDefault":true},"interfaceNetwork":"10.7.0.0/16"}}"""
        val range = RustNetBridge.parseSubnetChoice(json).range
        assertNotNull(range)
        assertTrue("a /16 interface must arrive flagged", range!!.sweepLeavesPartOfTheNetworkUnswept)
        assertEquals(16, range.interfacePrefixLength)
        assertEquals("10.7.0.0/16", range.interfaceNetwork)
    }

    @Test
    fun aStoredRangeNamesNoInterface() {
        val json =
            """{"ok":true,"range":{"prefix":"192.168.1","startHost":10,"endHost":50,"source":"stored","sweepLeavesPartOfTheNetworkUnswept":false,"interface":null}}"""
        val range = RustNetBridge.parseSubnetChoice(json).range
        assertNotNull(range)
        assertEquals("192.168.1", range!!.prefix)
        assertEquals("stored", range.source)
        assertEquals("", range.interfaceName)
        assertEquals(0, range.interfacePrefixLength)
        assertFalse(range.sweepLeavesPartOfTheNetworkUnswept)
    }

    @Test
    fun noRangeKeepsItsReason() {
        val choice = RustNetBridge.parseSubnetChoice(
            """{"ok":true,"range":null,"noUsableInterface":true,"reason":"noActiveInterfaceNamed","interface":null,"interfacesSeen":2,"addressesSeen":2}"""
        )
        assertNull(choice.range)
        assertEquals("noActiveInterfaceNamed", choice.noRangeReason)
        assertEquals("", choice.noRangeInterface)
        assertFalse(choice.engineUnavailable)
    }

    @Test
    fun noRangeNamesTheActiveInterfaceWhenThatWasTheProblem() {
        val choice = RustNetBridge.parseSubnetChoice(
            """{"ok":true,"range":null,"noUsableInterface":true,"reason":"activeInterfaceHasNoSweepableAddress","interface":"rmnet0","interfacesSeen":1,"addressesSeen":1}"""
        )
        assertNull(choice.range)
        assertEquals("activeInterfaceHasNoSweepableAddress", choice.noRangeReason)
        assertEquals("rmnet0", choice.noRangeInterface)
    }

    @Test
    fun anEngineRefusalIsNotAnEmptyNetwork() {
        val choice = RustNetBridge.parseSubnetChoice("""{"ok":false,"code":"HOST_OUT_OF_RANGE","start":0,"end":300}""")
        assertNull(choice.range)
        assertEquals("HOST_OUT_OF_RANGE", choice.failure)
        assertFalse(choice.engineUnavailable)
    }

    /**
     * The unit-test JVM has no native runtime, so this is also the state the app is in when the engine
     * is missing: an answer of its own, never "no network found".
     */
    @Test
    fun anEngineThatIsNotLoadedIsItsOwnState() {
        val choice = RustNetBridge.chooseSubnet(
            overridePrefix = "",
            storedPrefix = "",
            startHost = 1,
            endHost = 254,
            interfacesJson = "[]"
        )
        if (!RustNetBridge.isRuntimeLoaded()) {
            assertTrue(choice.engineUnavailable)
            assertNull(choice.range)
        }
    }

    @Test
    fun aListedRangeMissingAKeyTheSentenceNeedsMakesTheReplyUnreadable() {
        // A renamed sweepLeavesPartOfTheNetworkUnswept used to arrive as false, so a partial sweep stopped
        // saying it was partial and no test noticed. Checked on every listed range, not only the
        // first: the sentence is built from whichever range the sweep covered.
        val json =
            """{"ok":true,"range":{"prefix":"10.0.2","startHost":1,"endHost":254,"source":"derived","sweepLeavesPartOfTheNetworkUnswept":false,"interface":{"name":"wlan0","address":"10.0.2.15","prefixLen":24,"isDefault":true,"transport":"wifi"},"interfaceNetwork":"10.0.2.0/24"},"ranges":[{"prefix":"10.0.2","startHost":1,"endHost":254,"source":"derived","sweepLeavesPartOfTheNetworkUnswept":false,"interface":{"name":"wlan0","address":"10.0.2.15","prefixLen":24,"isDefault":true,"transport":"wifi"},"interfaceNetwork":"10.0.2.0/24"},{"prefix":"10.4.0","startHost":1,"endHost":254,"source":"derived","interface":{"name":"eth0","address":"10.4.0.9","prefixLen":24,"isDefault":false,"transport":"ethernet"},"interfaceNetwork":"10.4.0.0/24"}],"storedIncluded":false}"""
        val choice = RustNetBridge.parseSubnetChoice(json)
        assertNull(choice.range)
        assertEquals("RANGE_UNREADABLE", choice.failure)
    }
}
