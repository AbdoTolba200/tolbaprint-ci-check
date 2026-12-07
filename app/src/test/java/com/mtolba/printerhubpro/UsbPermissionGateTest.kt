package com.mtolba.printerhubpro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** USB permission: the decision logic that needs no device. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). The dialog needs a device. */
class UsbPermissionGateTest {

    private fun pre(target: Boolean = true, host: Boolean = true, connected: Boolean = true, granted: Boolean = false) =
        UsbPermissionGate.preCheck(target, host, connected, granted, "P")

    @Test fun noTargetIsRefusedBeforeAnythingElse() {
        assertEquals(UsbPermissionResult.Unavailable("USB_NO_TARGET", "P"), pre(target = false, host = false, connected = false))
    }

    @Test fun noHostThenNotConnected() {
        assertEquals(UsbPermissionResult.Unavailable("USB_HOST_UNAVAILABLE", "P"), pre(host = false))
        assertEquals(UsbPermissionResult.Unavailable("USB_NOT_CONNECTED", "P"), pre(connected = false))
    }

    @Test fun alreadyHeldNeedsNoDialog() {
        assertEquals(UsbPermissionResult.AlreadyGranted, pre(granted = true))
    }

    @Test fun otherwiseARequestIsNeeded() {
        assertNull(pre())
    }

    @Test fun onlyGrantedResultsAreReady() {
        assertTrue(UsbPermissionResult.AlreadyGranted.isReady)
        assertTrue(UsbPermissionResult.Granted.isReady)
        assertFalse(UsbPermissionResult.Denied("P").isReady)
        assertFalse(UsbPermissionResult.Unavailable("USB_NOT_CONNECTED", "P").isReady)
    }

    @Test fun errorCodesAreTheContractTheBridgeRaises() {
        assertNull(UsbPermissionResult.AlreadyGranted.errorCode)
        assertNull(UsbPermissionResult.Granted.errorCode)
        assertEquals("USB_PERMISSION_DENIED", UsbPermissionResult.Denied("P").errorCode)
        assertEquals("USB_NOT_CONNECTED", UsbPermissionResult.Unavailable("USB_NOT_CONNECTED", "P").errorCode)
        assertEquals("USB_REQUEST_CANCELED", UsbPermissionResult.Unavailable(UsbPermissionGate.CODE_CANCELED, "P").errorCode)
    }
}
