package com.mtolba.printerhubpro.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What actually leaves the device, asserted on the serialised payload rather than on the model.
 *
 * The consent screen promises the provider gets the printer's model, status, diagnostics, recent
 * attempts, the earlier messages in the chat and the typed question. It does not promise the name
 * the user typed for their own printer, and it promises file names never leave. These tests fail if
 * either comes back.
 */
class AiPayloadPrivacyTest {

    private fun identity() = PrinterIdentitySnapshot(
        printerId = "p1",
        name = "My Office Printer",
        vendor = "HP",
        model = "LaserJet 400",
        family = "LaserJet",
        endpointHost = "192.168.1.42",
        endpointPort = 631,
        endpointPath = "/ipp/print",
        endpointClass = "LAN",
        protocolGuess = "IPP",
        redactLiterals = listOf("hp-office", "192.168.1.42")
    )

    private fun attempt(message: String) = PrintAttemptSnapshot(
        requestId = "r1",
        protocol = "IPP",
        status = "FAILED",
        message = message,
        createdAt = 1L,
        completedAt = 2L,
        pageRange = "1-2",
        copies = 1,
        transport = "IPP"
    )

    private fun chat(recentJobs: List<PrintAttemptSnapshot> = emptyList()) = AiChatRequest(
        printer = identity(),
        status = null,
        diagnostics = null,
        recentJobs = recentJobs,
        history = listOf(AiChatMessage(role = "user", text = "it jammed again", timestamp = 3L)),
        userMessage = "why did it jam?"
    ).toJson().toString()

    @Test
    fun theNameTheUserTypedIsNotInThePayload() {
        val json = chat()

        assertFalse(json.contains("My Office Printer"))
        assertFalse(json.contains("\"name\""))
        // The model and family stay: the model needs them to answer, and they are not the user's words.
        assertTrue(json.contains("LaserJet 400"))
        assertTrue(json.contains("LaserJet"))
        assertTrue(json.contains("why did it jam?"))
    }

    @Test
    fun aPrintAttemptMessageCarriesNoLocalPath() {
        val json = chat(
            recentJobs = listOf(
                attempt(
                    "IPP send failed: java.io.FileNotFoundException: " +
                        "/storage/emulated/0/DCIM/lease-agreement.pdf"
                )
            )
        )

        assertFalse(json.contains("lease-agreement.pdf"))
        assertFalse(json.contains("/storage/emulated/0"))
        assertTrue(json.contains("IPP send failed"))
    }
}
