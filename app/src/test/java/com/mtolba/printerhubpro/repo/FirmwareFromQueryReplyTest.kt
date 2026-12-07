package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.model.FirmwareVersionRules
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What applyCapabilityQueryReply does, minus the database: reply JSON -> firmwareVersionOf -> merge with the stored value. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirmwareFromQueryReplyTest {
    private fun apply(stored: String?, reply: String) = FirmwareVersionRules.merge(stored, RustNetBridge.firmwareVersionOf(reply))

    @Test fun aReportedVersionIsStored() = assertEquals("2.4.1", apply(null, """{"ok":true,"firmwareVersion":" 2.4.1 "}"""))
    @Test fun aNewerReportReplacesTheOld() = assertEquals("2.5.0", apply("2.4.1", """{"ok":true,"firmwareVersion":"2.5.0"}"""))
    @Test fun noVersionKeepsTheStoredOne() {
        assertEquals("2.4.1", apply("2.4.1", """{"ok":true}"""))
        assertEquals("2.4.1", apply("2.4.1", """{"ok":true,"firmwareVersion":null}"""))
        assertEquals("2.4.1", apply("2.4.1", """{"ok":false,"error":"timeout"}"""))
        assertEquals("2.4.1", apply("2.4.1", "not json"))
    }
    @Test fun neverReportedStaysNull() = assertEquals(null, apply(null, """{"ok":true,"firmwareVersion":"  "}"""))
}
