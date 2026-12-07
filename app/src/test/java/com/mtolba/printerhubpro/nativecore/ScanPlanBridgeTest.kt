package com.mtolba.printerhubpro.nativecore

import com.mtolba.printerhubpro.network.InterfaceAddressFact
import com.mtolba.printerhubpro.network.InterfaceFact
import com.mtolba.printerhubpro.network.NetworkInterfaceFacts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The facts-in boundary, pinned from the Kotlin side.
 *
 * This used to pin `ScanFacts.json`, a payload builder with no production caller: the range
 * and the interface list that actually reach the engine are built by
 * `NetworkInterfaceFacts.toJson(NetworkInterfaceFacts.read(context))` at
 * `PrinterNetworkTools.kt` and passed straight to `chooseSubnet` and `startDiscovery`.
 * `ScanFacts` is deleted and the contract is pinned on the thing that ships, because a test
 * of a builder nothing calls proves nothing about what Rust receives.
 *
 * The first test is the one that catches a rename. Rust refuses a payload with an unknown
 * field and requires the fields it declares, so a key renamed here makes the call fail on a
 * phone; this test makes it fail here instead, and it fails for an addition too, because it
 * compares the whole key set rather than the keys someone remembered to name.
 *
 * Neither side alone catches a rename in the other: the Rust tests pin what Rust accepts, and
 * this pins what Kotlin emits. The pair is not a guarantee - a rename made on both sides in
 * the same commit is a new contract, not a bug, and only a reader catches that.
 *
 * Robolectric because the payload is built with org.json, which is Android's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScanPlanBridgeTest {

    private val interfaces = listOf(
        InterfaceFact(
            name = "wlan0",
            isUp = true,
            isDefault = true,
            addresses = listOf(InterfaceAddressFact("10.0.2.15", 24))
        )
    )

    private fun keys(value: JSONObject): List<String> = value.keys().asSequence().toList().sorted()

    @Test
    fun theInterfaceFactsEmitExactlyTheKeysRustAccepts() {
        val facts = JSONObject(NetworkInterfaceFacts.toJson(interfaces))
        val first = facts.getJSONArray(0).let { array -> array.getJSONObject(0) }
        assertEquals(listOf("addresses", "isDefault", "isUp", "name"), keys(first))
        assertEquals(
            listOf("address", "prefixLen"),
            keys(first.getJSONArray("addresses").getJSONObject(0))
        )
        // The values, not only the keys: a prefix length written as a string is a different
        // payload to a typed parser.
        assertEquals("10.0.2.15", first.getJSONArray("addresses").getJSONObject(0).getString("address"))
        assertEquals(24, first.getJSONArray("addresses").getJSONObject(0).getInt("prefixLen"))
        assertTrue(first.getBoolean("isDefault"))
    }

    @Test
    fun theInterfaceThePlatformNamedIsTheOnlyOneMarkedDefault() {
        // A VPN's tun0 sorts before wlan0, so enumeration order must decide nothing.
        val facts = NetworkInterfaceFacts.build(
            raw = listOf(
                com.mtolba.printerhubpro.network.RawInterface(
                    name = "tun0",
                    isUp = true,
                    addresses = listOf(InterfaceAddressFact("10.8.0.2", 32))
                ),
                com.mtolba.printerhubpro.network.RawInterface(
                    name = "wlan0",
                    isUp = true,
                    addresses = listOf(InterfaceAddressFact("192.168.1.24", 24))
                )
            ),
            activeName = "wlan0"
        )
        assertEquals(listOf("tun0", "wlan0"), facts.map { it.name })
        assertEquals(listOf(false, true), facts.map { it.isDefault })
    }

    @Test
    fun aMissingActiveInterfaceMarksNothingAndIsNotAnEmptyPlan() {
        val facts = NetworkInterfaceFacts.build(
            raw = listOf(
                com.mtolba.printerhubpro.network.RawInterface(
                    name = "wlan0",
                    isUp = true,
                    addresses = listOf(InterfaceAddressFact("192.168.1.24", 24))
                )
            ),
            activeName = null
        )
        assertFalse(facts.single().isDefault)
    }

    @Test
    fun anEntryPointThatIsNotInTheLibraryIsItsOwnAnswerAndNotAnEmptyPlan() {
        // An old Rust library with a new Kotlin half is a real state during a rollout. It
        // says so; it does not throw, and it does not look like a network with no printers.
        val plan = RustNetBridge.planForFailure(UnsatisfiedLinkError("nativeScanPlan"))
        assertFalse(plan.available)
        assertFalse(plan.ok)
        assertEquals("ENTRY_MISSING", plan.failure)
        assertTrue(plan.prefix.isEmpty())
        assertTrue(plan.reason.isEmpty())
    }

    @Test
    fun aPlanWithoutTheOkFlagIsNotANetworkWithNoPrinters() {
        val plan = RustNetBridge.parseScanPlan("""{"prefix":"10.0.2"}""")
        assertTrue(plan.available)
        assertFalse(plan.ok)
        assertEquals("PLAN_UNREADABLE", plan.failure)
        assertTrue(plan.prefix.isEmpty())
    }

    @Test
    fun aNarrowedPlanKeepsItsNoteAndARefusalKeepsItsReason() {
        val narrowed = RustNetBridge.parseScanPlan(
            """{"ok":true,"prefix":"10.4.0","startHost":1,"endHost":254,"timeoutMs":1200,""" +
                """"channels":["mdns"],"networkKind":"wifi","source":"derived","interface":"wlan0",""" +
                """"narrowed":true,"note":"scanned 10.4.0-254 of a 10.4.0.9/16 network"}"""
        )
        assertTrue(narrowed.ok)
        assertTrue(narrowed.narrowed)
        assertEquals("10.4.0", narrowed.prefix)
        assertEquals("wlan0", narrowed.interfaceName)
        assertTrue(narrowed.note.contains("of a 10.4.0.9/16 network"))

        val refused = RustNetBridge.parseScanPlan(
            """{"ok":false,"reason":"noActiveInterfaceNamed","interfacesSeen":1,"addressesSeen":1,""" +
                """"timeoutMs":1200,"channels":[],"networkKind":"wifi",""" +
                """"note":"no network interface is carrying the active network"}"""
        )
        assertFalse(refused.ok)
        assertTrue(refused.available)
        assertEquals("noActiveInterfaceNamed", refused.reason)
        assertTrue(refused.prefix.isEmpty())
        assertTrue(refused.failure.isEmpty())
    }
}
