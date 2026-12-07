package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.flutter.PrintPresetsPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.27 Collate: the printer's own answer reaches the two rules that check it.
 *
 * Collation was hardcoded null in both places that read it (JobSettingLimits.fromCapabilities and the
 * presets payload), on the reasoning that RAW and USB collate by construction. That is true for those
 * transports and false for an IPP job, which is the one that carries the attribute: so the printer's
 * answer was stored by nothing and checked by nothing, and a collate request went out to a printer
 * that had said it cannot collate.
 *
 * One source: the answer is read from multiple-document-handling-supported, which names the collated
 * handling exactly, so there is no enum to map and nothing to guess. The tests below pin the keyword
 * reading, the stored key, and both hops that carry it to a rule.
 */
class Row6_27CollationReachesTheLimitsTest {

    private fun attr(name: String, value: String) = name to value

    @Test
    fun `the collated keyword is the only thing that means yes`() {
        assertEquals(true, IppLayoutCapabilities.collationFrom(listOf(attr("multiple-document-handling-supported", "separate-documents-collated-copies"))))
        assertEquals(
            true,
            IppLayoutCapabilities.collationFrom(
                listOf(attr("multiple-document-handling-supported", "separate-documents-uncollated-copies, separate-documents-collated-copies"))
            )
        )
        assertEquals(false, IppLayoutCapabilities.collationFrom(listOf(attr("multiple-document-handling-supported", "separate-documents-uncollated-copies"))))
    }

    @Test
    fun `a printer that did not list the attribute refuses nothing`() {
        assertNull(IppLayoutCapabilities.collationFrom(emptyList()))
        assertNull(IppLayoutCapabilities.collationFrom(listOf(attr("media-supported", "iso_a4_210x297mm"))))
        assertNull(IppLayoutCapabilities.collationFrom(listOf(attr("multiple-document-handling-supported", "   "))))
    }

    @Test
    fun `the stored key carries the answer and nothing is written when the printer was silent`() {
        val yes = IppLayoutCapabilities.withLayout("", IppLayoutCapabilities.Layout(null, null, collation = true), null, null, 1L)
        assertEquals(true, IppLayoutCapabilities.storedCollationSupported(yes!!))

        val no = IppLayoutCapabilities.withLayout("", IppLayoutCapabilities.Layout(null, null, collation = false), null, null, 1L)
        assertEquals(false, IppLayoutCapabilities.storedCollationSupported(no!!))

        // Nothing but silence: no blob at all, so a true capability stored earlier is never erased.
        assertNull(IppLayoutCapabilities.withLayout("", IppLayoutCapabilities.Layout(null, null), null, null, 1L))
        assertNull(IppLayoutCapabilities.storedCollationSupported("{}"))
        assertNull(IppLayoutCapabilities.storedCollationSupported("not json"))
    }

    @Test
    fun `the limits carry the stored answer into the job settings rule`() {
        val limits = JobSettingLimits.fromCapabilities("""{"ippCollationSupported":false}""")
        assertEquals(false, limits.collationSupported)
        val collateJob = JobSettingsRequest(copies = 1, pagesPerSheet = 1, collate = true)
        val fields = JobSettingsValidator.validate(collateJob, limits).map { it.field }
        assertEquals(listOf("collate"), fields)

        // A printer that never listed it refuses nothing, and an ordinary job is never refused.
        val silent = JobSettingLimits.fromCapabilities("{}")
        assertNull(silent.collationSupported)
        assertTrue(JobSettingsValidator.validate(collateJob, silent).isEmpty())
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(copies = 1, pagesPerSheet = 1, collate = false), limits).isEmpty())
    }

    @Test
    fun `the presets payload carries the answer into the settings rule`() {
        fun support(collation: Boolean?) = PrintPresetsPayload.supportFrom(
            paperSizes = "", qualities = "", colorModes = "", duplexModes = "",
            resolutions = "", mediaTypes = "", paperSources = "",
            copiesMin = null, copiesMax = null, collationSupported = collation
        )

        assertEquals(false, support(false).collationSupported)
        val refused = PrintSettingsValidator.validate(PrintSettingsRequest(collate = true), support(false)).map { it.field }
        assertTrue("expected a collate violation, got $refused", "collate" in refused)

        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(collate = true), support(true)).isEmpty())
        assertNull("a caller that says nothing leaves the rule silent", support(null).collationSupported)
        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(collate = true), support(null)).isEmpty())
    }
}
