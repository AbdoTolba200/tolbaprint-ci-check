package com.mtolba.printerhubpro.acceptance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.printing.AttributeCheck
import com.mtolba.printerhubpro.printing.AttributeCheckStatus
import com.mtolba.printerhubpro.printing.IppLayoutCapabilities
import com.mtolba.printerhubpro.printing.buildIppJobAttributePlan
import com.mtolba.printerhubpro.printing.reportedPrintKeywordsFrom
import com.mtolba.printerhubpro.printing.recordFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 4b1 seam test on a device: the real JNI call, the whole plan back, with the arguments the app
 * actually hands it.
 *
 * This test used to supply its own reported keywords and scalings. That made it agree with the code
 * rather than with the production path: for a whole night the only caller passed neither argument, so
 * the plan came back with an empty check table and a scaling ladder that could never substitute, and
 * this test was green about it because it built the inputs the builder wanted. It now reads the printer's
 * report out of the stored capability envelope with the same two functions the send path uses
 * (reportedPrintKeywordsFrom and IppLayoutCapabilities.storedScalingKeywords/storedScalings), so what it
 * asserts is what a printer's own report produces.
 *
 * Two of its expectations were also stale against the engine: a keyword the printer did not list is sent
 * anyway and recorded NOT_IN_REPORT (native/printer_core/src/ipp.rs:2160-2161,
 * a_keyword_the_printer_did_not_report_is_sent_and_recorded), and the old version asserted sides came
 * back empty, which is the rule the engine used to have and no longer does. It also expected an
 * orientation of "landscape" from a payload whose orientationWire was blank, which the engine cannot
 * produce - plan_keyword_orientation only answers for the chosen wire value (ipp.rs:2083-2090) - so the
 * payload now sets it.
 *
 * The rules themselves are proved on the JVM by the Rust tests. What only this test can show is the
 * marshalling: that the payload's fields and the printer's report survive the JSON round trip and the
 * plan, its attribute-check list and the record the job row carries come back in the shape the app
 * consumes.
 *
 * Status: written, not compiled, not run here (no Android SDK in this sandbox).
 */
@RunWith(AndroidJUnit4::class)
class Row4b1IppJobAttributePlanSeamTest {

    /** What TruthfulStateEngine.capabilitySnapshot stores for a printer that reported all six lists. */
    private val storedCapabilities = """
        {"paperSizes":["iso_a4_210x297mm"],
         "trays":["by-pass-tray","tray-1"],
         "duplexModes":["one-sided"],
         "colorModes":["monochrome","color"],
         "qualityModes":["3","4","5"],
         "mediaTypes":["stationery","photographic"],
         "ippScalingKeywordsReported":["auto-fit","fill"],
         "capabilityTruth":"REPORTED"}
    """.trimIndent()

    /** A printer that reported print-scaling-supported and nothing else. */
    private val storedScalingOnly = """{"ippScalingKeywordsReported":["auto"]}"""

    /** The scaling set the send path builds: the printer's own words plus the app's reading of them. */
    private fun reportedScalings(capabilitiesJson: String): Set<String>? = (
        IppLayoutCapabilities.storedScalingKeywords(capabilitiesJson).orEmpty().toSet() +
            IppLayoutCapabilities.storedScalings(capabilitiesJson).orEmpty()
        ).takeIf { it.isNotEmpty() }

    @Test
    fun theRepresentativePayloadComesBackAsThePlanTheEngineDecidedFromThePrintersReport() {
        val payload = PrintPayload(
            protocol = PrinterProtocol.AUTO,
            paperSource = PaperSource.MP,
            copies = 3,
            orientation = PageOrientation.LANDSCAPE,
            // The engine reads the orientation the sheet actually chose (the wire value, exactly as
            // FlutterFrontendActivity fills it) - a blank one sends no attribute at all, which is the
            // rule the IPP path follows for a sheet that never asked.
            orientationWire = "LANDSCAPE",
            paperSize = PaperSize.A4,
            quality = PrintQuality.HIGH,
            colorMode = ColorMode.COLOR,
            duplexMode = DuplexMode.DUPLEX_LONG,
            margins = "Default",
            scalingMode = "Fill",
            pageRange = "2-3",
            mediaType = "Photo"
        )
        val scalings = reportedScalings(storedCapabilities)
        val plan = buildIppJobAttributePlan(
            payload = payload,
            reportedScalings = scalings,
            reportedKeywords = reportedPrintKeywordsFrom(storedCapabilities)
        )

        assertEquals(3, plan.copies)
        assertEquals("2-3", plan.pageRange)
        assertEquals("iso_a4_210x297mm", plan.media)
        // MP is by-pass-tray on the wire - the registered PWG media-source - never manual, and
        // never "multipurpose", which is not a registered value.
        assertEquals("by-pass-tray", plan.mediaSource)
        // The printer listed one-sided and this job asks for two: the keyword still goes out, because
        // the choice is the user's and the answer is the device's.
        assertEquals("two-sided-long-edge", plan.sides)
        assertEquals("color", plan.printColorMode)
        assertEquals(5, plan.printQuality)
        // auto-fit is the printer's word for fitting the page, so the ladder sends the user's own mode.
        assertEquals("fill", plan.printScaling)
        assertEquals("", plan.scalingNote)
        assertEquals("Default", plan.marginsPreset)
        assertEquals("landscape", plan.orientation)
        assertEquals("photographic", plan.mediaType)

        // One entry per attribute the plan was about to send, in the order the engine writes them, with
        // the statuses a report that names five of the six lists produces.
        assertEquals(
            listOf(
                AttributeCheck("media", "iso_a4_210x297mm", AttributeCheckStatus.MATCHED),
                AttributeCheck("mediaSource", "by-pass-tray", AttributeCheckStatus.MATCHED),
                AttributeCheck("sides", "two-sided-long-edge", AttributeCheckStatus.NOT_IN_REPORT),
                AttributeCheck("printColorMode", "color", AttributeCheckStatus.MATCHED),
                AttributeCheck("printQuality", "5", AttributeCheckStatus.MATCHED),
                AttributeCheck("mediaType", "photographic", AttributeCheckStatus.MATCHED),
                AttributeCheck("orientation", "landscape", AttributeCheckStatus.NOT_CHECKABLE)
            ),
            plan.attributeChecks
        )

        // What the job row gets: the checks, and no substitution sentence because nothing was replaced.
        val record = plan.recordFor(payload, scalings)
        assertEquals(listOf("sides"), record.notInReport.map { it.field })
        assertFalse(record.substitutedScaling)
        assertEquals("", record.userSentence())
        assertTrue(
            record.diagnosticLines().contains("ipp attribute sides=two-sided-long-edge NOT_IN_REPORT")
        )
    }

    @Test
    fun aPrinterThatOnlyReportsAutoGetsAutoAndTheJobRowSaysSo() {
        val payload = PrintPayload(
            protocol = PrinterProtocol.AUTO,
            paperSource = PaperSource.AUTO,
            copies = 1,
            orientation = PageOrientation.PORTRAIT,
            paperSize = PaperSize.A4,
            quality = PrintQuality.NORMAL,
            colorMode = ColorMode.AUTO,
            duplexMode = DuplexMode.AUTO,
            margins = "Normal",
            scalingMode = "Fit to page"
        )
        val scalings = reportedScalings(storedScalingOnly)
        assertEquals(setOf("auto"), scalings)
        val plan = buildIppJobAttributePlan(
            payload = payload,
            reportedScalings = scalings,
            reportedKeywords = reportedPrintKeywordsFrom(storedScalingOnly)
        )

        // The ladder substitutes the one mode the printer said it has, and records that it did.
        assertEquals("auto", plan.printScaling)
        assertTrue(plan.scalingNote.isNotEmpty())

        val record = plan.recordFor(payload, scalings)
        assertTrue("the row must carry the substitution", record.substitutedScaling)
        assertEquals("auto", record.sentScaling)
        assertEquals("Fit to page", record.requestedScaling)
        assertEquals(
            "الطابعة لا تُبلغ عن ملاءمة الصفحة، فأُرسل تلقائي بدلًا منها.",
            record.userSentence()
        )
        assertTrue(
            record.diagnosticLines().any { it.startsWith("ipp scaling substituted") }
        )
        // No report about the other attributes: silence, never a refusal.
        assertTrue(record.checks.all { it.status != AttributeCheckStatus.NOT_IN_REPORT })
    }
}
