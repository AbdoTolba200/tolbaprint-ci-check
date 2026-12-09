package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mandatory reliability tests (E): payload hygiene. Sane per-transport byte limits,
 * clear errors, and no silent resend of a partially-sent document.
 *
 * 11.6: these refusals are thrown as PrintRefused rather than IllegalArgumentException, because a payload
 * the transport cannot carry is the app refusing the job, not a fault in the caller's arguments - and the
 * history must not record it as a printer failure. The messages these tests assert are unchanged.
 */
class TransportPayloadHygieneTest {

    @Test
    fun `empty payload is refused before any connection`() {
        val thrown = assertThrows(PrintRefused::class.java) {
            TransportPayloadLimits.validateOutgoingPayload(
                bytes = ByteArray(0),
                isBluetooth = false,
                isUsb = false
            )
        }
        assertTrue(thrown.message.orEmpty().contains("empty"))
    }

    @Test
    fun `bluetooth has the tightest sane limit`() {
        val thrown = assertThrows(PrintRefused::class.java) {
            TransportPayloadLimits.validateOutgoingPayload(
                bytes = ByteArray(9 * 1024 * 1024),
                isBluetooth = true,
                isUsb = false
            )
        }
        assertTrue(thrown.message.orEmpty().contains("Bluetooth"))
    }

    @Test
    fun `framing repetition multiplies the payload before the limit check`() {
        // 5 MiB document x 3 copies = 15 MiB total on the wire — fits USB (32 MiB)
        TransportPayloadLimits.validateOutgoingPayload(
            bytes = ByteArray(5 * 1024 * 1024),
            isBluetooth = false,
            isUsb = true,
            framingRepetitions = 3
        )
        // ...but the same on Bluetooth (8 MiB) must be refused with the total shown.
        val thrown = assertThrows(PrintRefused::class.java) {
            TransportPayloadLimits.validateOutgoingPayload(
                bytes = ByteArray(5 * 1024 * 1024),
                isBluetooth = true,
                isUsb = false,
                framingRepetitions = 3
            )
        }
        val message = thrown.message.orEmpty()
        assertTrue(message.contains("x 3"))
        assertTrue(message.contains("${5 * 1024 * 1024}"))
    }

    @Test
    fun `oversized network payload is refused with a clear error`() {
        val thrown = assertThrows(PrintRefused::class.java) {
            TransportPayloadLimits.validateOutgoingPayload(
                bytes = ByteArray(65 * 1024 * 1024),
                isBluetooth = false,
                isUsb = false
            )
        }
        assertTrue(thrown.message.orEmpty().contains("Network"))
        assertTrue(thrown.message.orEmpty().contains("Split the document"))
    }

    @Test
    fun `limits are ordered sanely bluetooth-usb-network`() {
        assertTrue(
            "Bluetooth SPP is the slowest link and needs the tightest cap",
            TransportPayloadLimits.MAX_BLUETOOTH_BYTES <
                TransportPayloadLimits.MAX_USB_BYTES &&
                TransportPayloadLimits.MAX_USB_BYTES <
                TransportPayloadLimits.MAX_NETWORK_BYTES
        )
        assertEquals(8L * 1024 * 1024, TransportPayloadLimits.MAX_BLUETOOTH_BYTES)
        assertEquals(32L * 1024 * 1024, TransportPayloadLimits.MAX_USB_BYTES)
        assertEquals(64L * 1024 * 1024, TransportPayloadLimits.MAX_NETWORK_BYTES)
    }
}
