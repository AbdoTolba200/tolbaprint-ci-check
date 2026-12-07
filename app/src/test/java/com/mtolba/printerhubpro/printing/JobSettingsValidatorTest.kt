package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Job-level settings checks (spec 7.1/7.2): copies, pages per sheet, collation.
 * Expected values are written by hand from the rule, not computed by the validator.
 * Unknown limits (null) mean no evidence, so nothing is rejected.
 */
class JobSettingsValidatorTest {

    private val unknown = JobSettingLimits(null, null, null, null)

    @Test
    fun `unknown limits reject nothing`() {
        val r = JobSettingsValidator.validate(JobSettingsRequest(copies = 500, pagesPerSheet = 16, collate = true), unknown)
        assertTrue(r.isEmpty())
    }

    @Test
    fun `copies above reported max is rejected naming the field and the limit`() {
        val limits = JobSettingLimits(copiesMin = 1, copiesMax = 99, pagesPerSheetSupported = null, collationSupported = null)
        val r = JobSettingsValidator.validate(JobSettingsRequest(copies = 100, pagesPerSheet = 1, collate = false), limits)
        assertEquals(listOf("copies"), r.map { it.field })
        assertTrue(r[0].reason.contains("99"))
    }

    @Test
    fun `copies at the reported max is accepted`() {
        val limits = JobSettingLimits(1, 99, null, null)
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(99, 1, false), limits).isEmpty())
    }

    @Test
    fun `copies below reported min is rejected`() {
        val limits = JobSettingLimits(2, 99, null, null)
        val r = JobSettingsValidator.validate(JobSettingsRequest(1, 1, false), limits)
        assertEquals(listOf("copies"), r.map { it.field })
    }

    @Test
    fun `zero copies is rejected even with no reported limits`() {
        val r = JobSettingsValidator.validate(JobSettingsRequest(0, 1, false), unknown)
        assertEquals(listOf("copies"), r.map { it.field })
    }

    @Test
    fun `only a max reported still checks the max and leaves the min open`() {
        val limits = JobSettingLimits(null, 10, null, null)
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(1, 1, false), limits).isEmpty())
        assertEquals(1, JobSettingsValidator.validate(JobSettingsRequest(11, 1, false), limits).size)
    }

    @Test
    fun `pages per sheet outside the reported list is rejected`() {
        val limits = JobSettingLimits(null, null, listOf(1, 2, 4), null)
        val r = JobSettingsValidator.validate(JobSettingsRequest(1, 6, false), limits)
        assertEquals(listOf("pagesPerSheet"), r.map { it.field })
    }

    @Test
    fun `pages per sheet inside the reported list is accepted`() {
        val limits = JobSettingLimits(null, null, listOf(1, 2, 4), null)
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(1, 4, false), limits).isEmpty())
    }

    @Test
    fun `one page per sheet is never rejected because it means no n-up`() {
        val limits = JobSettingLimits(null, null, listOf(2, 4), null)
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(1, 1, false), limits).isEmpty())
    }

    @Test
    fun `collate is never refused, because no collation request is ever sent`() {
        // PrintFlowModels.toJobSettingsRequest hardcodes collate = false and no collation word reaches the
        // wire, so a refusal here would block a job over a value the app never sends. Pinning the absence:
        // if a collation request is ever threaded through, this is the test that says the refusal has to
        // come back with it, and the user has to be told which transports can honour it.
        val limits = JobSettingLimits(null, null, null, collationSupported = false)
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(2, 1, true), limits).isEmpty())
    }

    @Test
    fun `collate off is never rejected`() {
        val limits = JobSettingLimits(null, null, null, collationSupported = false)
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(2, 1, false), limits).isEmpty())
    }

    @Test
    fun `collate requested while collation support is unknown is not rejected`() {
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(2, 1, true), unknown).isEmpty())
    }

    @Test
    fun `several violations are all reported with one reason each`() {
        val limits = JobSettingLimits(1, 5, listOf(1, 2), false)
        val r = JobSettingsValidator.validate(JobSettingsRequest(9, 4, true), limits)
        // collate is no longer among them: nothing sends a collation request.
        assertEquals(listOf("copies", "pagesPerSheet"), r.map { it.field })
        assertTrue(r.all { it.reason.isNotBlank() })
    }

    @Test
    fun aReportedCopiesRangeRejectsMoreThanItAllows() {
        // Spec 7.1/7.2: the printer reported 1-5, the job asks for 10, and it is refused with a
        // reason that names the limit instead of a generic failure.
        val limits = JobSettingLimits.fromCapabilities("{\"ippCopiesSupportedRaw\":\"1-5\"}")
        assertEquals(1, limits.copiesMin)
        assertEquals(5, limits.copiesMax)
        val r = JobSettingsValidator.validate(JobSettingsRequest(copies = 10, pagesPerSheet = 1, collate = false), limits)
        assertEquals(1, r.size)
        assertEquals("copies", r.first().field)
        assertTrue(r.first().reason.isNotBlank())
        val refusal = JobSettingsRefused(r.first().field, r.first().reason)
        assertEquals(r.first().reason, refusal.message)
    }

    @Test
    fun aPrinterThatReportedNothingRefusesNothing() {
        val limits = JobSettingLimits.fromCapabilities("{}")
        assertEquals(null, limits.copiesMin)
        assertEquals(null, limits.copiesMax)
        assertEquals(null, limits.pagesPerSheetSupported)
        assertEquals(null, limits.collationSupported)
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(copies = 10, pagesPerSheet = 1, collate = false), limits).isEmpty())
    }

    @Test
    fun aPrinterThatDidNotReportCopiesRefusesNothing() {
        val limits = JobSettingLimits.fromCapabilities("{\"ippCopiesSupportedRaw\":\"NOT_REPORTED\"}")
        assertEquals(null, limits.copiesMin)
        assertEquals(null, limits.copiesMax)
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(copies = 10, pagesPerSheet = 1, collate = false), limits).isEmpty())
    }
}
