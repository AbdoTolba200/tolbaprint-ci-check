package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.JobSettingsRefused
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * detailsOf on its own: the params of a refusal travel nested under "params", and a refusal that names
 * no facts carries no details at all rather than an empty map. Written, never compiled or run here.
 * This proves the shape; it does not prove respondAsync calls it.
 */
class BridgeErrorsDetailsTest {
    @Test fun `a refusal's params travel nested under params`() {
        val details = BridgeErrors.detailsOf(
            JobSettingsRefused("scaling", "SCALING_UNSUPPORTED", mapOf("mode" to "FIT"))
        )
        assertEquals(mapOf("params" to mapOf("mode" to "FIT")), details)
    }

    @Test fun `a refusal that names no facts carries no details at all`() {
        assertNull(BridgeErrors.detailsOf(JobSettingsRefused("copies", "COPIES_AT_LEAST_ONE")))
        assertNull(BridgeErrors.detailsOf(IllegalStateException("socket closed")))
    }
}
