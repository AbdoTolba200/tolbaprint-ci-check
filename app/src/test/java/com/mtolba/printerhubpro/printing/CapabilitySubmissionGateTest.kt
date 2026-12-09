package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.CapabilityAvailability
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The submission gate asks the printer's capability answer one question: does anything in it say the
 * printer cannot print?
 *
 * It used to ask for evidence instead - [CapabilityState.hasConfirmedOptions], true only for
 * AVAILABLE and LIMITED - and that refused a healthy printer. Gate run 48196752872 reached the setup
 * screen of a printer answering IPP on the network and was told "The printer cannot print these
 * settings: paperSize: UNKNOWN; quality: UNKNOWN; ...". A value the printer did not report means the
 * app uses the printer's own default for it; it is not a refusal, and a printer that answered the
 * attributes query and enumerated nothing has still answered.
 */
class CapabilitySubmissionGateTest {

    @Test
    fun aPrinterThatReportedNothingStillPrintsWithItsOwnDefaults() {
        assertTrue(capabilityAllowsSubmission(CapabilityAvailability.NOT_REPORTED))
        assertTrue(capabilityAllowsSubmission(CapabilityAvailability.UNKNOWN))
    }

    @Test
    fun reportedCapabilitiesPermitASend() {
        assertTrue(capabilityAllowsSubmission(CapabilityAvailability.AVAILABLE))
        assertTrue(capabilityAllowsSubmission(CapabilityAvailability.LIMITED))
    }

    @Test
    fun onlyExplicitNegativeEvidenceRefuses() {
        assertFalse(capabilityAllowsSubmission(CapabilityAvailability.UNSUPPORTED))
    }
}
