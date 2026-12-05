package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Reach, not symbols (row 51.15). The Dart verify button calls the channel method "verifyDevice". Before this
 * guard nothing in the Activity answered it, so the button was live and dead.
 *
 * - activityDispatchesVerifyDeviceToTheRepository: delete the METHOD_VERIFY_DEVICE branch from
 *   FlutterFrontendActivity (or make it not call repo.verifyDevice) and this fails: the call falls through to
 *   "not implemented" and the panel can only say verification is unavailable.
 * - methodNameMatchesWhatDartSends: rename the constant and the Dart bridge would call a method nobody answers.
 *
 * It reads source text, like QueueRuntimeReachTest, because the Activity cannot be built on the JVM.
 */
class Row51_15VerifyReachTest {
    private fun activity(): String {
        val f = listOf(
            "app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt",
            "src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt"
        ).map(::File).firstOrNull { it.exists() }
        assertNotNull("FlutterFrontendActivity.kt not found from ${File(".").absolutePath}: this guard must load its fixture", f)
        return f!!.readText()
    }

    @Test
    fun methodNameMatchesWhatDartSends() {
        assertTrue(FingerprintBridgeShapes.METHOD_VERIFY_DEVICE == "verifyDevice")
        assertTrue(FingerprintBridgeShapes.handles("verifyDevice"))
    }

    @Test
    fun activityDispatchesVerifyDeviceToTheRepository() {
        val text = activity()
        val start = text.indexOf("FingerprintBridgeShapes.METHOD_VERIFY_DEVICE ->")
        assertTrue("verifyDevice branch missing from the Activity", start >= 0)
        val body = text.substring(start, minOf(text.length, start + 900))
        assertTrue(body.contains("repo.verifyDevice("))
        assertTrue(body.contains("respondAsync(result)"))
    }
}
