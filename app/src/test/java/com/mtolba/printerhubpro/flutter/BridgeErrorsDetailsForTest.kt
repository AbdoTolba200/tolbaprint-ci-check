package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.JobSettingsRefused
import com.mtolba.printerhubpro.printing.OfficeRefused
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The three kinds of structured facts a refusal can carry, and the rule that a refusal with none carries
 * nothing rather than an empty map.
 *
 * Written, never compiled or run here. The Office cases need the two fields the other lane is adding to
 * OfficeRefused - noteKey: String and noteParams: Map<String, String>, the same names the Office route map
 * already uses - so this patch is applied after that one.
 */
class BridgeErrorsDetailsForTest {

    @Test
    fun `a usb refusal names its printer`() {
        val details = BridgeErrors.detailsFor(UsbPermissionRefused("USB_PERMISSION_DENIED", "Receipt printer"))
        assertEquals(mapOf("printerName" to "Receipt printer", "code" to "USB_PERMISSION_DENIED"), details)
    }

    @Test
    fun `an office refusal carries the key its sentence is worded from`() {
        val details = BridgeErrors.detailsFor(
            OfficeRefused("NO_TEXT_IN_DOCX", "sentence", noteKey = "OFFICE_NOTE_NO_EXTRACTOR", noteParams = mapOf("ext" to "DOCX"))
        )
        assertEquals(
            mapOf("noteKey" to "OFFICE_NOTE_NO_EXTRACTOR", "noteParams" to mapOf("ext" to "DOCX")),
            details
        )
    }

    @Test
    fun `an office refusal with no key carries nothing at all`() {
        assertNull(
            "an empty map is not the same as none: the screen would have to know to ignore it",
            BridgeErrors.detailsFor(OfficeRefused("NO_TEXT_IN_DOCX", "sentence"))
        )
        assertNull(BridgeErrors.detailsFor(OfficeRefused("NO_TEXT_IN_DOCX", "sentence", noteKey = "   ")))
    }

    @Test
    fun `a job settings refusal keeps its params under params`() {
        val details = BridgeErrors.detailsFor(
            JobSettingsRefused("scaling", "SCALING_UNSUPPORTED", mapOf("mode" to "FIT"))
        )
        assertEquals(mapOf("params" to mapOf("mode" to "FIT")), details)
    }

    @Test
    fun `no refusal is a usb refusal and an office refusal at once`() {
        val usb: Throwable = UsbPermissionRefused("USB_PERMISSION_DENIED", "Receipt printer")
        val office: Throwable = OfficeRefused("NO_TEXT_IN_DOCX", "sentence")

        assertFalse("a USB refusal became an Office refusal, so one case would swallow the other", usb is OfficeRefused)
        assertFalse("an Office refusal became a USB refusal, so one case would swallow the other", office is UsbPermissionRefused)

        // The consequence, stated as data: each names only its own facts, and neither borrows the other's keys.
        assertEquals(setOf("printerName", "code"), BridgeErrors.detailsFor(usb)!!.keys)
        assertNull(BridgeErrors.detailsFor(office))
    }

    @Test
    fun `a plain failure carries no details`() {
        assertNull(BridgeErrors.detailsFor(IllegalStateException("socket closed")))
        assertNull(BridgeErrors.detailsFor(IllegalStateException()))
    }
}
