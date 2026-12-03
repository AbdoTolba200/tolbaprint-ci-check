package com.mtolba.printerhubpro.network

import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Spec 24.33: the eleven-step journey on a real device and a real printer. Written and skipped: it needs hardware, so
 * on CI it reports "skipped", never "passed".
 *
 * Hardware: an Android phone running TolbaPrint, and the large modern printer the project owner reported
 * (spec 37). Company, model, connection, protocol and firmware version are recorded at the start of the run.
 *
 * Steps, each to be checked by hand and noted with the result and the trace id:
 *  1. discover a printer
 *  2. identify the model
 *  3. read the capabilities
 *  4. show the device image
 *  5. show ink and paper
 *  6. choose a document
 *  7. preview the pages
 *  8. select the pages
 *  9. choose supported settings only
 * 10. send the job
 * 11. follow the result (sent, accepted, completed and unknown shown as different states)
 * Pass only if all eleven steps work in one run, with no step skipped.
 */
class Row24_33JourneyDeviceTest {
    @Test fun Row24_33_ElevenStepJourneyOnTheOwnersLargeModernPrinter() {
        assumeTrue("needs the owner's large modern printer and a phone; not run on CI", System.getProperty("tolbaprint.hardware.journey") == "1")
        throw AssertionError("Run the eleven steps by hand and record each result. This test has no automatic body.")
    }
}
