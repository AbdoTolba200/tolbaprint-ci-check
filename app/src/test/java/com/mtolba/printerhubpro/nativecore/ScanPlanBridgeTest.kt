package com.mtolba.printerhubpro.nativecore

import com.mtolba.printerhubpro.network.ScanFacts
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
 * The first test is the one that catches a rename. Rust refuses a payload with an unknown
 * field and requires the fields it declares, so a key renamed here makes the call fail on a
 * phone; this test makes it fail here instead, and it fails for an addition too, because it
 * compares the whole key set rather than the keys someone remembered to name.
 *
 * Neither side alone catches a rename in the other: the Rust tests pin what Rust accepts,
 * and this pins what Kotlin emits. The pair is not a guarantee - a rename made on both sides
 * in the same commit is a new contract, not a bug, and only a reader catches that.
 *
 * Robolectric because the payload is built with org.json, which is Android's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScanPlanBridgeTest {

    private val interfaces =
        """[{"name":"wlan0","isUp":true,"isDefault":true,"addresses":[{"address":"10.0.2.15","prefixLen":24}]}]"""

    private fun factsJson(): String = ScanFacts.json(
        interfacesJson = interfaces,
        networkKind = "wifi",
        networkConfirmed = true,
        noticeAcknowledged = true,
        timeoutMs = 1200,
        startHost = 1,
        endHost = 254,
        channels = listOf("mdns", "ssdp", "probe"),
        sweepOverride = null,
        storedPrefix = null
    )

    private fun keys(value: JSONObject): List<String> = value.keys().asSequence().toList().sorted()

    @Test
    fun theFactsBuilderEmitsExactlyTheKeysRustAccepts() {
        val facts = JSONObject(factsJson())
        assertEquals(
            listOf("interfaces", "network", "settings", "storedPrefix", "sweepOverride"),
            keys(facts)
        )
        assertEquals(
            listOf("confirmed", "kind", "noticeAcknowledged"),
            keys(facts.getJSONObject("network"))
        )
        assertEquals(
            listOf("channels", "endHost", "startHost", "timeoutMs"),
            keys(facts.getJSONObject("settings"))
        )
        assertEquals(
            listOf("addresses", "isDefault", "isUp", "name"),
            keys(facts.getJSONArray("interfaces").getJSONObject(0))
        )
        assertEquals(
            listOf("address", "prefixLen"),
            keys(facts.getJSONArray("interfaces").getJSONObject(0).getJSONArray("addresses").getJSONObject(0))
        )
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
                """"narrowed":true,"note":"scanned 10.4.0.1-254 of a 10.4.0.9/16 network"}"""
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
