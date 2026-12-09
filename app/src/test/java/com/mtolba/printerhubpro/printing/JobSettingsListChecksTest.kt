package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 7.3: paper size, tray, colour, duplex, quality and media type are checked only against a
 * list the printer itself reported. No list means no check, and a choice nobody made is never refused.
 * Output bin is not covered: no output-bin list is stored anywhere.
 */
class JobSettingsListChecksTest {

    private fun limits(
        sizes: String = "", sources: String = "", colors: String = "",
        duplex: String = "", qualities: String = "", types: String = ""
    ) = JobSettingLimits.fromPrinterReport("", sizes, sources, colors, duplex, qualities, types)

    private fun req(
        paperSize: PaperSize? = null, paperSource: PaperSource? = null, colorMode: ColorMode? = null,
        duplexMode: DuplexMode? = null, quality: PrintQuality? = null, mediaType: String? = null
    ) = JobSettingsRequest(1, 1, false, paperSize, paperSource, colorMode, duplexMode, quality, mediaType)

    private fun fields(r: JobSettingsRequest, l: JobSettingLimits) =
        JobSettingsValidator.validate(r, l).map { it.field }

    @Test
    fun `nothing reported means nothing checked and no limit is reported`() {
        val l = limits()
        assertFalse(l.hasAnyLimit)
        val everything = req(PaperSize.A5, PaperSource.MP, ColorMode.COLOR, DuplexMode.DUPLEX_LONG, PrintQuality.HIGH, "photo")
        assertTrue(fields(everything, l).isEmpty())
    }

    @Test
    fun `paper size outside the reported list is refused and inside is not`() {
        val l = limits(sizes = "iso_a4_210x297mm,na_letter_8.5x11in")
        assertEquals(listOf("paperSize"), fields(req(paperSize = PaperSize.A5), l))
        assertTrue(fields(req(paperSize = PaperSize.A4), l).isEmpty())
        assertTrue(fields(req(paperSize = PaperSize.LETTER), l).isEmpty())
        assertTrue(fields(req(paperSize = PaperSize.UNKNOWN), l).isEmpty())
        assertTrue(fields(req(paperSize = null), l).isEmpty())
    }

    @Test
    fun `tray outside the reported list is refused and auto never is`() {
        val l = limits(sources = "tray-1,manual")
        assertEquals(listOf("paperSource"), fields(req(paperSource = PaperSource.TRAY2), l))
        assertTrue(fields(req(paperSource = PaperSource.TRAY1), l).isEmpty())
        // 6.16: a manual feed is its own source and no longer answers for the multipurpose tray, so a
        // list that names only "manual" does not support MP. A list that names the multipurpose feed
        // does, and MANUAL is supported by the list above.
        assertEquals(listOf("paperSource"), fields(req(paperSource = PaperSource.MP), l))
        assertTrue(fields(req(paperSource = PaperSource.MP), limits(sources = "tray-1,bypass")).isEmpty())
        assertTrue(fields(req(paperSource = PaperSource.MANUAL), l).isEmpty())
        assertTrue(fields(req(paperSource = PaperSource.AUTO), l).isEmpty())
    }

    @Test
    fun `colour is refused on a list with no colour entry and mono never is`() {
        val monoOnly = limits(colors = "monochrome")
        assertEquals(listOf("colorMode"), fields(req(colorMode = ColorMode.COLOR), monoOnly))
        assertTrue(fields(req(colorMode = ColorMode.MONO), monoOnly).isEmpty())
        assertTrue(fields(req(colorMode = ColorMode.AUTO), monoOnly).isEmpty())
        assertTrue(fields(req(colorMode = ColorMode.COLOR), limits(colors = "color,monochrome")).isEmpty())
    }

    @Test
    fun `duplex edge must be on the list and one-sided is never refused`() {
        val longOnly = limits(duplex = "one-sided,two-sided-long-edge")
        assertTrue(fields(req(duplexMode = DuplexMode.DUPLEX_LONG), longOnly).isEmpty())
        assertEquals(listOf("duplexMode"), fields(req(duplexMode = DuplexMode.DUPLEX_SHORT), longOnly))
        assertTrue(fields(req(duplexMode = DuplexMode.SIMPLEX), longOnly).isEmpty())
        val none = limits(duplex = "one-sided")
        assertEquals(listOf("duplexMode"), fields(req(duplexMode = DuplexMode.DUPLEX_LONG), none))
        assertTrue(fields(req(duplexMode = DuplexMode.DUPLEX_SHORT), limits(duplex = "duplex")).isEmpty())
    }

    @Test
    fun `quality is matched by name or IPP number`() {
        val l = limits(qualities = "3,4")
        assertEquals(listOf("quality"), fields(req(quality = PrintQuality.HIGH), l))
        assertTrue(fields(req(quality = PrintQuality.DRAFT), l).isEmpty())
        assertTrue(fields(req(quality = PrintQuality.NORMAL), l).isEmpty())
        assertTrue(fields(req(quality = PrintQuality.UNKNOWN), l).isEmpty())
        assertTrue(fields(req(quality = PrintQuality.HIGH), limits(qualities = "draft,normal,high")).isEmpty())
    }

    @Test
    fun `media type compares ignoring case and punctuation and Auto is never refused`() {
        val l = limits(types = "stationery,photographic-glossy")
        assertTrue(fields(req(mediaType = "Photographic Glossy"), l).isEmpty())
        assertEquals(listOf("mediaType"), fields(req(mediaType = "envelope"), l))
        assertTrue(fields(req(mediaType = "Auto"), l).isEmpty())
        assertTrue(fields(req(mediaType = ""), l).isEmpty())
        assertTrue(fields(req(mediaType = null), l).isEmpty())
    }

    @Test
    fun `a printer that reported only a list still counts as having limits`() {
        assertTrue(limits(sizes = "iso_a4_210x297mm").hasAnyLimit)
    }

    @Test
    fun `the existing copies check still works beside the list checks`() {
        val l = JobSettingLimits.fromPrinterReport("""{"ippCopiesSupportedRaw":"1-5"}""", "", "", "", "", "", "")
        assertEquals(listOf("copies"), JobSettingsValidator.validate(JobSettingsRequest(9, 1, false), l).map { it.field })
    }

    @Test
    fun `a page range nobody chose and a well formed one are never refused`() {
        val nothing = limits()
        for (range in listOf(null, "", "   ", "All", "all")) {
            assertTrue("range $range", fields(JobSettingsRequest(1, 1, false, pageRange = range), nothing).isEmpty())
        }
        for (range in listOf("1-3", "5", "1-3,5", " 1 - 3 , 5 ")) {
            assertTrue("range $range", fields(JobSettingsRequest(1, 1, false, pageRange = range), nothing).isEmpty())
        }
        // A range needs no printer evidence: a malformed one is refused even on a printer that
        // reported nothing at all, which is the one page-range check that always applies.
        assertEquals(listOf("pageRange"), fields(JobSettingsRequest(1, 1, false, pageRange = "3-1"), nothing))
    }

    @Test
    fun `a refusal names the value the user picked`() {
        val size = JobSettingsValidator.validate(
            JobSettingsRequest(1, 1, false, paperSize = PaperSize.A5),
            limits(sizes = "iso_a4_210x297mm,na_letter_8.5x11in")
        ).single()
        assertEquals("paperSize", size.field)
        assertEquals("PAPER_SIZE_UNSUPPORTED", size.reason)
        assertEquals(PaperSize.A5.name, size.params["paperSize"])

        val copies = JobSettingsValidator.validate(
            JobSettingsRequest(9, 1, false),
            JobSettingLimits.fromPrinterReport("""{"ippCopiesSupportedRaw":"1-5"}""", "", "", "", "", "", "")
        ).single()
        assertEquals("copies", copies.field)
        assertEquals("COPIES_ABOVE_MAX", copies.reason)
        assertEquals("5", copies.params["max"])

        val quality = JobSettingsValidator.validate(
            JobSettingsRequest(1, 1, false, quality = PrintQuality.HIGH),
            limits(qualities = "3,4")
        ).single()
        assertEquals("quality", quality.field)
        assertEquals("QUALITY_UNSUPPORTED", quality.reason)
        assertEquals(PrintQuality.HIGH.name, quality.params["quality"])

        val type = JobSettingsValidator.validate(
            JobSettingsRequest(1, 1, false, mediaType = "envelope"),
            limits(types = "stationery,photographic-glossy")
        ).single()
        assertEquals("mediaType", type.field)
        assertEquals("MEDIA_TYPE_UNSUPPORTED", type.reason)
        assertEquals("envelope", type.params["mediaType"])
    }
}
