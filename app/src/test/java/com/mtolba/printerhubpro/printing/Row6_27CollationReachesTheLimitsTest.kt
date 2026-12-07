package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.flutter.PrintPresetsPayload
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `the limits carry the stored answer into the job settings rule without refusing`() {
        val limits = JobSettingLimits.fromCapabilities("""{"ippCollationSupported":false}""")
        assertEquals(false, limits.collationSupported)
        // 6.27: the answer is carried, not enforced. A printer that listed the attribute without the
        // collated keyword still prints - PrinterRepository.collateWordFor then sends no word, the copies
        // come out in whatever order the device produces, and the setup screen says so before the person
        // sends it. A refusal here would leave a job unprinted over an ordering, which is the trade this
        // app does not make.
        val collateJob = JobSettingsRequest(copies = 3, pagesPerSheet = 1, collate = true)
        assertTrue(JobSettingsValidator.validate(collateJob, limits).isEmpty())

        // A printer that never listed it refuses nothing either, and an ordinary job is never refused.
        val silent = JobSettingLimits.fromCapabilities("{}")
        assertNull(silent.collationSupported)
        assertTrue(JobSettingsValidator.validate(collateJob, silent).isEmpty())
        assertTrue(JobSettingsValidator.validate(JobSettingsRequest(copies = 3, pagesPerSheet = 1, collate = false), limits).isEmpty())
    }

    @Test
    fun `the presets payload carries the answer into the settings rule without refusing`() {
        fun support(collation: Boolean?) = PrintPresetsPayload.supportFrom(
            paperSizes = "", qualities = "", colorModes = "", duplexModes = "",
            resolutions = "", mediaTypes = "", paperSources = "",
            copiesMin = null, copiesMax = null, collationSupported = collation
        )

        // The answer reaches the rule in all three states, and in none of them does it refuse a print.
        assertEquals(false, support(false).collationSupported)
        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(copies = 3, collate = true), support(false)).isEmpty())
        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(copies = 3, collate = true), support(true)).isEmpty())
        assertNull("a caller that says nothing leaves the rule silent", support(null).collationSupported)
        assertTrue(PrintSettingsValidator.validate(PrintSettingsRequest(copies = 3, collate = true), support(null)).isEmpty())
    }

    @Test
    fun `the payload's collate setting is what reaches the settings request`() {
        // The hop that used to be a constant: toJobSettingsRequest hardcoded collate = false, so the
        // validator never saw a collate request and the wire never carried one. This pins the payload's
        // own answer travelling into the request; RustNetBridgeJobOptionsJsonTest pins the word leaving
        // the app, and ipp.rs pins it becoming multiple-document-handling on the wire.
        val payload = PrintPayload(
            protocol = PrinterProtocol.IPP,
            paperSource = PaperSource.AUTO,
            copies = 3,
            orientation = PageOrientation.PORTRAIT,
            paperSize = PaperSize.A4,
            quality = PrintQuality.NORMAL,
            colorMode = ColorMode.AUTO,
            duplexMode = DuplexMode.AUTO,
            margins = "Default"
        )
        assertTrue(payload.toJobSettingsRequest().collate)
        assertFalse(payload.copy(collate = false).toJobSettingsRequest().collate)
    }
}
