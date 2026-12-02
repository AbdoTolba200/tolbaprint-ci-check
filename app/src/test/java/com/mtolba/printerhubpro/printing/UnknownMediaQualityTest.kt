package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.parsePaperSizes
import com.mtolba.printerhubpro.model.parseQualities
import com.mtolba.printerhubpro.model.safePaperSize
import com.mtolba.printerhubpro.model.safeQuality
import com.mtolba.printerhubpro.network.DocumentLanguage
import com.mtolba.printerhubpro.network.PrinterNetworkTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Matrix sweep rows 1, 3 and 5. A paper size or print quality nobody chose and the printer never
 * reported is UNKNOWN, and UNKNOWN is omitted from every wire: no IPP media / print-quality, no
 * PJL SET PAPER / SET RESOLUTION line. Rust already omits an empty media and any print-quality
 * outside 3..5, so this brings Kotlin up to what Rust does. A user's explicit pick still goes out,
 * as a labelled request.
 * COMPILE-RED before the change: PaperSize.UNKNOWN and PrintQuality.UNKNOWN do not exist.
 * Plain JUnit; unbuilt.
 */
class UnknownMediaQualityTest {

    private fun payload(size: PaperSize, quality: PrintQuality) = PrintPayload(
        protocol = PrinterProtocol.IPP,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = size,
        quality = quality,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "Default"
    )

    private fun support(paper: OptionAvailability, quality: OptionAvailability) = PrintOptionSupport(
        copies = OptionAvailability.AVAILABLE,
        paperSize = paper,
        tray = OptionAvailability.AVAILABLE,
        duplex = OptionAvailability.AVAILABLE,
        color = OptionAvailability.AVAILABLE,
        quality = quality,
        scaling = OptionAvailability.AVAILABLE,
        margins = OptionAvailability.AVAILABLE,
        pageRange = OptionAvailability.AVAILABLE
    )

    @Test
    fun a_missing_or_unrecognised_value_is_unknown_not_a4_or_normal() {
        for (raw in listOf(null, "", "garbage", "a4 ")) {
            assertEquals("paper '$raw'", PaperSize.UNKNOWN, safePaperSize(raw))
            assertEquals("quality '$raw'", PrintQuality.UNKNOWN, safeQuality(raw))
        }
        assertEquals(PaperSize.A4, safePaperSize("A4"))
        assertEquals(PaperSize.LETTER, safePaperSize("LETTER"))
        assertEquals(PrintQuality.NORMAL, safeQuality("NORMAL"))
        assertEquals(PrintQuality.HIGH, safeQuality("HIGH"))
    }

    @Test
    fun unknown_is_never_a_reported_capability() {
        assertEquals(listOf(PaperSize.A4), parsePaperSizes("A4,UNKNOWN"))
        assertEquals(listOf(PrintQuality.DRAFT), parseQualities("UNKNOWN,DRAFT"))
    }

    @Test
    fun ipp_plan_omits_media_and_quality_when_unknown() {
        val plan = buildIppJobAttributePlan(payload(PaperSize.UNKNOWN, PrintQuality.UNKNOWN))
        assertEquals("", plan.media)
        assertEquals(0, plan.printQuality)
    }

    @Test
    fun ipp_plan_keeps_an_explicit_pick() {
        val plan = buildIppJobAttributePlan(payload(PaperSize.A4, PrintQuality.NORMAL))
        assertEquals("iso_a4_210x297mm", plan.media)
        assertEquals(4, plan.printQuality)
    }

    @Test
    fun pjl_prefix_drops_the_whole_paper_and_resolution_lines_when_unknown() {
        val unknown = String(
            PrinterNetworkTools.buildPjlPrefix(payload(PaperSize.UNKNOWN, PrintQuality.UNKNOWN), DocumentLanguage.PDF),
            Charsets.US_ASCII
        )
        assertFalse(unknown, unknown.contains("SET PAPER"))
        assertFalse(unknown, unknown.contains("SET RESOLUTION"))
        val picked = String(
            PrinterNetworkTools.buildPjlPrefix(payload(PaperSize.A4, PrintQuality.NORMAL), DocumentLanguage.PDF),
            Charsets.US_ASCII
        )
        assertTrue(picked.contains("@PJL SET PAPER=A4\r\n"))
        assertTrue(picked.contains("@PJL SET RESOLUTION=600\r\n"))
    }

    @Test
    fun printer_that_reported_nothing_keeps_unknown_and_an_unrequested_value_is_not_invented() {
        val plan = enforceCanonicalPayload(
            payload(PaperSize.UNKNOWN, PrintQuality.UNKNOWN),
            support(OptionAvailability.UNKNOWN, OptionAvailability.UNKNOWN),
            PrintExecutionPath.DIRECT_BACKEND
        )
        assertEquals(PaperSize.UNKNOWN, plan.payload.paperSize)
        assertEquals(PrintQuality.UNKNOWN, plan.payload.quality)
        assertTrue(plan.limitations.isEmpty())
    }

    @Test
    fun an_explicit_pick_on_a_printer_that_reported_nothing_is_sent_as_a_labelled_request() {
        val plan = enforceCanonicalPayload(
            payload(PaperSize.LETTER, PrintQuality.HIGH),
            support(OptionAvailability.UNKNOWN, OptionAvailability.UNKNOWN),
            PrintExecutionPath.DIRECT_BACKEND
        )
        assertEquals(PaperSize.LETTER, plan.payload.paperSize)
        assertEquals(PrintQuality.HIGH, plan.payload.quality)
        assertEquals("one limitation each for paper and quality", 2, plan.limitations.size)
    }

    @Test
    fun a_path_that_cannot_carry_the_option_sends_unknown_not_a4() {
        val plan = enforceCanonicalPayload(
            payload(PaperSize.LETTER, PrintQuality.HIGH),
            support(OptionAvailability.UNSUPPORTED, OptionAvailability.UNSUPPORTED),
            PrintExecutionPath.DIRECT_BACKEND
        )
        assertEquals(PaperSize.UNKNOWN, plan.payload.paperSize)
        assertEquals(PrintQuality.UNKNOWN, plan.payload.quality)
    }

    @Test
    fun a_selectable_option_keeps_the_request() {
        val plan = enforceCanonicalPayload(
            payload(PaperSize.LEGAL, PrintQuality.DRAFT),
            support(OptionAvailability.AVAILABLE, OptionAvailability.AVAILABLE),
            PrintExecutionPath.DIRECT_BACKEND
        )
        assertEquals(PaperSize.LEGAL, plan.payload.paperSize)
        assertEquals(PrintQuality.DRAFT, plan.payload.quality)
    }

    @Test
    fun truth_available_with_no_media_list_offers_only_printer_default() {
        // AVAILABLE only says the printer answered something (colour, duplex...), not media.
        val printer = PrinterDevice(
            name = "p", ip = "192.0.2.10", ippSupported = true, capabilityTruth = "AVAILABLE"
        )
        val state = resolveCapabilityState(printer, PrinterProtocol.IPP, false)
        assertEquals(listOf(PaperSize.UNKNOWN), state.paperSizes)
        assertEquals(listOf(PrintQuality.UNKNOWN), state.qualities)
        assertEquals(listOf(PaperSize.UNKNOWN), emptyCapabilityState(null, PrinterProtocol.AUTO, false).paperSizes)
    }

    @Test
    fun preset_with_unknown_paper_is_not_adjusted_to_a_listed_size() {
        val v = PresetValidator.validate(
            protocol = "AUTO", paperSource = "AUTO", paperSize = "UNKNOWN", quality = "UNKNOWN",
            colorMode = "AUTO", duplexMode = "AUTO", margins = "Default",
            supportedPaperSources = "", supportedPaperSizes = "LETTER",
            supportedColorModes = "", supportedDuplexModes = ""
        )
        assertEquals(PaperSize.UNKNOWN, v.resolved.paperSize)
        assertTrue(v.adjustments.isEmpty())
    }
}
