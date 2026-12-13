package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 43 at the OFFER, which is a different question from the send.
 *
 * The confirm screen shows a PIN field only when the printer itself said it takes a job password and
 * said how long that password may be. These tests pin the two rules that keep the offer honest: a
 * printer that never answered can never become "show the field", and the field caps at the printer's
 * own maximum instead of a made-up 12. The submit gate is untouched and is covered here once to show
 * it still refuses what the offer now hides.
 */
class SecurePrintOfferTest {

    private fun caps(password: Boolean?, hold: Boolean? = null, max: Int = 0) =
        SecurePrintGuard.Capabilities(password, hold, max)

    @Test
    fun `a printer that never announced job-password is not offered`() {
        val offer = SecurePrintGuard.offerFrom(caps(null), transportEncrypted = true)
        assertEquals(SecurePrintGuard.OfferState.UNKNOWN, offer.state)
        assertEquals(0, offer.maxPinLength)
    }

    @Test
    fun `a printer that announced no PIN support is reported unsupported`() {
        val offer = SecurePrintGuard.offerFrom(caps(false), transportEncrypted = true)
        assertEquals(SecurePrintGuard.OfferState.UNSUPPORTED, offer.state)
    }

    @Test
    fun `a printer that announced a maximum length is offered with that length`() {
        val offer = SecurePrintGuard.offerFrom(caps(true, max = 4), transportEncrypted = true)
        assertEquals(SecurePrintGuard.OfferState.SUPPORTED, offer.state)
        assertEquals(4, offer.maxPinLength)
    }

    @Test
    fun `support without a usable maximum length is not offered`() {
        val offer = SecurePrintGuard.offerFrom(caps(true, max = 0), transportEncrypted = true)
        assertEquals(SecurePrintGuard.OfferState.UNKNOWN, offer.state)
        assertEquals(0, offer.maxPinLength)
    }

    @Test
    fun `a cleartext transport is never offered even when the printer supports a PIN`() {
        val offer = SecurePrintGuard.offerFrom(caps(true, max = 8), transportEncrypted = false)
        assertEquals(SecurePrintGuard.OfferState.UNKNOWN, offer.state)
    }

    // The four row-reading tests that used to live here are pinned in the engine now, because the
    // reading moved to native/printer_core/src/ipp.rs:
    //   job-password-supported is read as the printer's maximum length
    //        -> the_pin_limit_is_the_strictest_length_the_printer_announced and
    //           the_hold_answer_is_about_the_keyword_the_caller_asked_for
    //   hold support is the printer's answer and not the value the caller asked about
    //        -> holding_a_job_and_announcing_the_keyword_i_send_are_two_answers
    //   a zero maximum is no support at all
    //        -> a_zero_octet_limit_is_support_that_is_administratively_disabled
    //   a missing attribute stays unknown instead of defaulting to supported
    //        -> neither_attribute_means_the_printer_never_offered_a_pin
    // capabilitiesFrom is the bridge call now, so on the JVM it throws rather than parsing; the offer
    // rules below take a Capabilities built here, which is what the app does with the engine's answer.
    @Test
    fun `SUPPORTED always carries a positive length`() {
        val inputs = listOf(
            caps(true, max = 1),
            caps(true, max = 4),
            caps(true, max = 12),
            caps(true, max = 0),
            caps(false, max = 6),
            caps(null, max = 6)
        )
        for (capability in inputs) {
            val offer = SecurePrintGuard.offerFrom(capability, transportEncrypted = true)
            if (offer.state == SecurePrintGuard.OfferState.SUPPORTED) {
                assertTrue(
                    "SUPPORTED must carry a length, got ${offer.maxPinLength}",
                    offer.maxPinLength > 0
                )
            }
        }
    }

    @Test
    fun `the submit gate still refuses a printer that said it takes no PIN`() {
        val decision = SecurePrintGuard.decide(
            requestedAtSubmit = true,
            pin = "1234",
            holdUntil = "",
            protocolName = "IPPS",
            transportEncrypted = true,
            passwordSupported = false,
            maxPasswordLength = 0,
            pinLengthUnit = SecurePrintGuard.PinLengthUnit.OCTETS,
            passwordRepertoireConfigured = null,
            holdSupported = null,
            requestedHoldAnnounced = false
        )
        assertEquals(
            "SECURE_PRINT_UNSUPPORTED_BY_PRINTER",
            (decision as SecurePrintGuard.Decision.Refuse).code
        )
    }
}
