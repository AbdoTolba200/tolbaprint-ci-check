package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.InterruptedSendException
import com.mtolba.printerhubpro.printing.JobSettingsRefused
import com.mtolba.printerhubpro.printing.NoDocumentToSendRefused
import com.mtolba.printerhubpro.printing.OfficeRefused
import com.mtolba.printerhubpro.printing.PrintOutcomeUncertainException
import com.mtolba.printerhubpro.repo.UnidentifiedPrinterRefused
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class Bug37BridgeErrorsTest {
    @Test fun Bug37_TypedExceptionsKeepTheirIdentity() {
        assertEquals(BridgeErrors.JOB_SETTINGS_REFUSED, BridgeErrors.codeOf(JobSettingsRefused("copies", "max 5")))
        assertEquals(BridgeErrors.PRINTER_UNIDENTIFIED, BridgeErrors.codeOf(UnidentifiedPrinterRefused("k")))
        assertEquals(FlutterUiBridgeContract.ErrorCodes.OUTCOME_UNCERTAIN, BridgeErrors.codeOf(PrintOutcomeUncertainException("x")))
        assertEquals(FlutterUiBridgeContract.ErrorCodes.INTERRUPTED_SEND_DECISION_REQUIRED, BridgeErrors.codeOf(InterruptedSendException("k", "m")))
    }

    @Test fun C4_TheSubmitDoorThatHasNothingToSendSaysSo() {
        // Without this mapping the sentence reached the confirm screen as GENERIC, and that screen words
        // GENERIC as "the job may have printed" - for a job that was never sent.
        assertEquals(BridgeErrors.NO_DOCUMENT_TO_SEND, BridgeErrors.codeOf(NoDocumentToSendRefused()))
        assertEquals("NO_DOCUMENT_TO_SEND", NoDocumentToSendRefused.KEY)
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

    @Test fun Bug37_OfficeRefusalsKeepTheirIdentity() {
        assertEquals(BridgeErrors.OFFICE_NO_EXTRACTOR, BridgeErrors.codeOf(OfficeRefused("NO_EXTRACTOR_FOR_DOC", "s")))
        assertEquals(BridgeErrors.OFFICE_POLICY_REFUSES_TEXT, BridgeErrors.codeOf(OfficeRefused("POLICY_REFUSES_TEXT_ONLY_XLS", "s")))
        assertEquals(BridgeErrors.OFFICE_TEXT_NOT_APPROVED, BridgeErrors.codeOf(OfficeRefused("TEXT_ROUTE_NOT_APPROVED_DOCX", "s")))
        assertEquals(BridgeErrors.OFFICE_NO_TEXT_IN_FILE, BridgeErrors.codeOf(OfficeRefused("NO_TEXT_IN_PPTX", "s")))
        // The message is the sentence alone, and the type still reads as the refusal every catch expects.
        val refused = OfficeRefused("NO_TEXT_IN_DOCX", "sentence")
        assertEquals("sentence", refused.message)
        assertTrue(refused is IllegalStateException)
    }
}
