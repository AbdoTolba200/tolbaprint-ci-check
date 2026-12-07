package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.InterruptedSendException
import com.mtolba.printerhubpro.printing.JobSettingsRefused
import com.mtolba.printerhubpro.printing.PrintOutcomeUncertainException
import com.mtolba.printerhubpro.repo.UnidentifiedPrinterRefused
import org.junit.Assert.assertEquals
import org.junit.Test

/** Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class Bug37BridgeErrorsTest {
    @Test fun Bug37_TypedExceptionsKeepTheirIdentity() {
        assertEquals(BridgeErrors.JOB_SETTINGS_REFUSED, BridgeErrors.codeOf(JobSettingsRefused("copies", "max 5")))
        assertEquals(BridgeErrors.PRINTER_UNIDENTIFIED, BridgeErrors.codeOf(UnidentifiedPrinterRefused("k")))
        assertEquals(FlutterUiBridgeContract.ErrorCodes.OUTCOME_UNCERTAIN, BridgeErrors.codeOf(PrintOutcomeUncertainException("x")))
        assertEquals(FlutterUiBridgeContract.ErrorCodes.INTERRUPTED_SEND_DECISION_REQUIRED, BridgeErrors.codeOf(InterruptedSendException("k", "m")))
    }

    @Test fun Bug37_CodesInsideMessagesAreFound() {
        assertEquals("NETWORK_NOT_CONFIRMED", BridgeErrors.codeOf(IllegalStateException("NETWORK_NOT_CONFIRMED")))
        assertEquals("PLAINTEXT_DOCUMENT_BLOCKED", BridgeErrors.codeOf(IllegalStateException("x PLAINTEXT_DOCUMENT_BLOCKED y")))
        assertEquals("PRINTER_SENDS_FROZEN", BridgeErrors.codeOf(IllegalStateException("PRINTER_SENDS_FROZEN: p1")))
        assertEquals(BridgeErrors.PRINTER_NOT_FOUND, BridgeErrors.codeOf(IllegalStateException("Printer not found")))
    }

    @Test fun Bug37_AnythingElseStaysGeneric() {
        assertEquals(BridgeErrors.GENERIC, BridgeErrors.codeOf(RuntimeException("socket closed")))
        assertEquals(BridgeErrors.GENERIC, BridgeErrors.codeOf(RuntimeException()))
    }
}
