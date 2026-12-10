package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.printing.JobSettingViolation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The validator already computes the values a refusal's sentence needs; this is the join that carries
 * them into the exception the bridge sends. Written, never compiled or run here.
 */
class SettingsRefusalCarriesItsParamsTest {
    @Test fun `the validator's params survive into the refusal the bridge sends`() {
        val refused = settingsRefused(JobSettingViolation("copies", "COPIES_ABOVE_MAX", mapOf("max" to "5")))
        assertEquals("copies", refused.field)
        assertEquals("COPIES_ABOVE_MAX", refused.message)
        assertEquals(mapOf("max" to "5"), refused.params)
    }

    @Test fun `a violation that names no values still refuses with none`() {
        val refused = settingsRefused(JobSettingViolation("borderless", "BORDERLESS_UNSUPPORTED"))
        assertTrue(refused.params.isEmpty())
    }
}
