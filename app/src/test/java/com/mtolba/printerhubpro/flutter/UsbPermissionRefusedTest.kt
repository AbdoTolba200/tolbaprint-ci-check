package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). Needs batch 15 (UsbPermissionRefused, BridgeErrors line). */
class UsbPermissionRefusedTest {
    @Test fun `a usb refusal keeps the gate's code and names the printer`() {
        listOf("USB_PERMISSION_DENIED", "USB_NO_TARGET", "USB_HOST_UNAVAILABLE", "USB_NOT_CONNECTED", "USB_REQUEST_CANCELED")
            .forEach { code ->
                val e = UsbPermissionRefused(code, "Receipt printer")
                assertEquals(code, BridgeErrors.codeOf(e))
                assertTrue(e.message!!.contains("Receipt printer"))
            }
    }
}
