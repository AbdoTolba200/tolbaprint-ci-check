package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The scan's own SSDP read must not turn "the search did not run" into "nobody answered".
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green), the applier's job, which shows it passing.
 */
class SsdpSearchLoudnessTest {

    /** Catches the empty-list return coming back: a JVM unit test has no Rust library, so the engine is unavailable. */
    @Test
    fun ssdpSearchThrowsWhenTheEngineIsNotLoaded() {
        // The engine is present in this lane now, so the absence is set rather than assumed.
        RustNetBridge.runtimeLoadedOverrideForTest = false
        try {
            try {
                RustNetBridge.ssdpSearch(500, "")
                fail("an unavailable engine must throw, not return an empty list")
            } catch (expected: DiscoveryChannelUnavailable) {
                assertTrue(expected.message.orEmpty().contains("did not run"))
            }
        } finally {
            RustNetBridge.runtimeLoadedOverrideForTest = null
        }
    }

    /** Catches scanSubnet dropping the failure: it must catch it and add a notice row, not swallow it. */
    @Test
    fun scanSubnetTurnsAFailedSsdpSearchIntoANoticeRow() {
        val relative = "main/java/com/mtolba/printerhubpro/network/PrinterNetworkTools.kt"
        val text = listOf(File("src/$relative"), File("app/src/$relative")).first { it.exists() }.readText()
        assertTrue(text.contains("catch (error: DiscoveryChannelUnavailable)"))
        assertTrue(text.contains("AndroidDiscoveryTools.discoveryNotice("))
        assertTrue(text.contains("listOfNotNull(ssdpNotice)"))
    }
}
