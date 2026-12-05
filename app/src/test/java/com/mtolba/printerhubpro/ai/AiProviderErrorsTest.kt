package com.mtolba.printerhubpro.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A provider's own error body must never reach the user or the diagnostics log, so the message
 * comes from the status code alone. These assertions pin the mapping and the absence of any
 * provider text.
 */
class AiProviderErrorsTest {

    @Test
    fun statusPicksTheMessage() {
        val auth = AiProviderErrors.messageFor(401)
        assertEquals(auth, AiProviderErrors.messageFor(403))
        assertTrue(auth != AiProviderErrors.messageFor(429))
        assertTrue(AiProviderErrors.messageFor(429) != AiProviderErrors.messageFor(500))
        assertEquals(AiProviderErrors.messageFor(500), AiProviderErrors.messageFor(503))
        assertEquals(AiProviderErrors.messageFor(400), AiProviderErrors.messageFor(422))
        assertEquals(AiProviderErrors.messageFor(-1), AiProviderErrors.messageFor(0))
    }

    @Test
    fun noMessageIsEmptyAndNoneCarriesProviderText() {
        for (status in listOf(-1, 0, 400, 401, 403, 404, 429, 500, 503)) {
            val message = AiProviderErrors.messageFor(status)
            assertFalse("status $status", message.isBlank())
            // A provider body would arrive with part of the key echoed in it; nothing here may
            // contain a token that looks like one.
            assertFalse("status $status", message.contains("sk-"))
            assertFalse("status $status", message.contains("key="))
        }
    }
}
