package com.mtolba.printerhubpro.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The host's half of the scaling refusal: a key, not a sentence. Written, never compiled or run here.
 * The other half is the Dart word table that turns "SCALING_UNSUPPORTED" into a sentence, and the lint
 * that reads this key out of the source and looks it up there.
 */
class ScalingRefusalCarriesItsModeTest {
    @Test fun `the message is the bare key and the mode travels in params`() {
        val refused = scalingUnsupportedRefusal("FIT")
        assertEquals("SCALING_UNSUPPORTED", refused.message)
        assertEquals("scaling", refused.field)
        assertEquals(mapOf("mode" to "FIT"), refused.params)
    }

    @Test fun `the message is no sentence a person could be shown`() {
        val message = scalingUnsupportedRefusal("FIT").message.orEmpty()
        assertFalse("the message must be a key, not a sentence: $message", message.any { it.isWhitespace() })
        assertFalse("the message must be a key, not a sentence: $message", message.contains(':'))
        assertFalse("the host must not compose the mode into the message: $message", message.contains("FIT"))
    }
}
