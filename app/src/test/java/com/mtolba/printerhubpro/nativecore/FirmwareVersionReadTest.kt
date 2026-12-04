package com.mtolba.printerhubpro.nativecore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirmwareVersionReadTest {
    @Test fun readsAndTrims() = assertEquals("2.4.1", RustNetBridge.firmwareVersionOf("""{"ok":true,"firmwareVersion":" 2.4.1 "}"""))
    @Test fun absentIsNull() = assertNull(RustNetBridge.firmwareVersionOf("""{"ok":true}"""))
    @Test fun jsonNullIsNull() = assertNull(RustNetBridge.firmwareVersionOf("""{"firmwareVersion":null}"""))
    @Test fun blankIsNull() = assertNull(RustNetBridge.firmwareVersionOf("""{"firmwareVersion":"  "}"""))
    @Test fun nonStringIsNullNotStringified() = assertNull(RustNetBridge.firmwareVersionOf("""{"firmwareVersion":2}"""))
    @Test fun errorReplyAndGarbageAreNull() {
        assertNull(RustNetBridge.firmwareVersionOf("""{"ok":false,"error":"x"}"""))
        assertNull(RustNetBridge.firmwareVersionOf("nope"))
    }
    @Test fun feedsThePjlLine() = assertEquals("FWVER=2.4.1", RustNetBridge.pjlConfigFor(RustNetBridge.firmwareVersionOf("""{"firmwareVersion":"2.4.1"}""")))
}
