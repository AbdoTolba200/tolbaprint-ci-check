package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.20: a borderless job is refused before it is queued when the printer's own margins rule it out.
 *
 * The rule that reads the four margins is the engine's (ipp.rs layout_capabilities_from, pinned by
 * borderless_follows_the_engines_rule_not_the_all_four_or_nothing_one); this file pins the two hops
 * that were missing: the stored answer reaching JobSettingLimits, and the validator refusing on it.
 *
 * What it would catch: a limits object that drops the field (the refusal goes dead again, silently),
 * reading a missing key as false (a printer whose margins were never read would start refusing), or
 * a check that fires on a job that never asked for borderless.
 */
class JobSettingsBorderlessTest {

    private fun request(borderless: Boolean) = JobSettingsRequest(copies = 1, pagesPerSheet = 1, collate = false, borderless = borderless)

    private fun limits(supported: Boolean?) = JobSettingLimits(
        copiesMin = null, copiesMax = null, pagesPerSheetSupported = null,
        collationSupported = null, borderlessSupported = supported
    )

    @Test
    fun `a printer whose margins rule borderless out refuses the job`() {
        val fields = JobSettingsValidator.validate(request(borderless = true), limits(false)).map { it.field }
        assertEquals(listOf("borderless"), fields)
    }

    @Test
    fun `all four edges at zero allows the job`() {
        assertTrue(JobSettingsValidator.validate(request(borderless = true), limits(true)).isEmpty())
    }

    @Test
    fun `unknown refuses nothing and an ordinary job is never refused`() {
        assertNull(limits(null).borderlessSupported)
        assertTrue(JobSettingsValidator.validate(request(borderless = true), limits(null)).isEmpty())
        assertTrue(JobSettingsValidator.validate(request(borderless = false), limits(false)).isEmpty())
        // And a limits object that never heard about borderless is the same as unknown.
        assertTrue(
            JobSettingsValidator.validate(
                request(borderless = true),
                JobSettingLimits(copiesMin = null, copiesMax = null, pagesPerSheetSupported = null, collationSupported = null)
            ).isEmpty()
        )
    }

    @Test
    fun `the stored answer reaches the limits and counts as a limit`() {
        assertEquals(false, JobSettingLimits.fromCapabilities("""{"ippBorderlessSupported":false}""").borderlessSupported)
        assertEquals(true, JobSettingLimits.fromCapabilities("""{"ippBorderlessSupported":true}""").borderlessSupported)
        // Never read: unknown, not a refusal.
        assertNull(JobSettingLimits.fromCapabilities("{}").borderlessSupported)
        assertNull(JobSettingLimits.fromCapabilities("not json").borderlessSupported)
        // A record that only carries this answer still counts as evidence, so the screen can say why.
        assertTrue(JobSettingLimits.fromCapabilities("""{"ippBorderlessSupported":false}""").hasAnyLimit)
        assertFalse(JobSettingLimits.fromCapabilities("{}").hasAnyLimit)
    }
}
