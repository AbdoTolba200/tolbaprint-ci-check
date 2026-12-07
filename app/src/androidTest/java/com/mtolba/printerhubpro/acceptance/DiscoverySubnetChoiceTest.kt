package com.mtolba.printerhubpro.acceptance

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.network.NetworkInterfaceFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A1/A2 acceptance on a device: the emulator's own interface list through the real JNI bridge.
 *
 * This is the Kotlin-to-Rust hand-off, not the decision on its own. The decision is proved on the JVM by
 * the Rust tests (`a_blank_stored_subnet_on_an_emulator_interface_sweeps_10_0_2_not_192_168_1`) and the
 * wire shape by `SubnetChoiceBridgeTest`; here the live enumeration, the active interface name Android
 * reports, the JSON, the JNI call and the reply are all real.
 *
 * The emulator's guest network is 10.0.2.15/24 with the host at 10.0.2.2, so the derived range must be
 * 10.0.2.1-254. The interface's name is not asserted: it is whatever Android calls it on that image.
 *
 * Status: written, compiled and run by CI's androidtest job (run 47529121474, green: 20 tests, 0 failed, 9 skipped); there is no Android SDK in this sandbox.
 */
@RunWith(AndroidJUnit4::class)
class DiscoverySubnetChoiceTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theLiveEmulatorNetworkProducesA10_0_2Range() {
        val json = NetworkInterfaceFacts.toJson(NetworkInterfaceFacts.read(context))
        val choice = RustNetBridge.chooseSubnet("", "", 1, 254, json)
        assertFalse("engine unavailable: ${choice.failure}", choice.engineUnavailable)
        val range = choice.range
        assertNotNull("no range: ${choice.noRangeReason} from $json", range)
        assertEquals("10.0.2", range!!.prefix)
        assertEquals("derived", range.source)
        assertEquals(1, range.startHost)
        assertEquals(254, range.endHost)
        assertFalse(range.interfacePrefixIsNotA24)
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
}
