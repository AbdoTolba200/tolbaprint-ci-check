package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.3 / 32.3: the IPP plan's attribute-check table and scaling ladder used to be computed from nothing.
 *
 * buildIppJobAttributePlan took reportedKeywords and reportedScalings, both defaulting to null, and its
 * only caller (PrintPayload.toIppJobOptions) passed neither. So the check table came back empty, the
 * ladder could never substitute, and a user who chose fit-to-page had auto sent on every printer with
 * nothing said about it. Nothing constructed ReportedPrintKeywords at all.
 *
 * These tests cover the two pure pieces that close that: the producer that reads the printer's stored
 * keywords, and the record that carries the checks and the substitution sentence to the job row.
 */
class IppPlanRecordTest {

    /** The envelope TruthfulStateEngine.capabilitySnapshot writes, with the printer's own keywords. */
    private val envelope = """
        {"trays":["tray-1","bypass-tray"],
         "paperSizes":["iso_a4_210x297mm"],
         "duplexModes":["one-sided","two-sided-long-edge"],
         "colorModes":["monochrome"],
         "qualityModes":["3","4"],
         "mediaTypes":["stationery"],
         "capabilityTruth":"REPORTED"}
    """.trimIndent()

    private fun record(
        checks: List<AttributeCheck> = emptyList(),
        requested: String = "",
        sent: String = "",
        substituted: Boolean = false
    ) = IppPlanRecord(checks, requested, sent, substituted)

    @Test
    fun `the printer's stored keywords become the plan's report`() {
        val report = reportedPrintKeywordsFrom(envelope)!!
        assertEquals(setOf("iso_a4_210x297mm"), report.mediaSizes)
        assertEquals(setOf("tray-1", "bypass-tray"), report.mediaSources)
        assertEquals(setOf("one-sided", "two-sided-long-edge"), report.sides)
        assertEquals(setOf("monochrome"), report.colorModes)
        assertEquals(setOf("3", "4"), report.qualities)
        assertEquals(setOf("stationery"), report.mediaTypes)
    }

    @Test
    fun `an envelope that carries no report is null, not an empty report`() {
        // Null means nobody asked the printer; an empty set means the printer was asked and said
        // nothing about that attribute. The check table records those as different facts.
        assertNull(reportedPrintKeywordsFrom(""))
        assertNull(reportedPrintKeywordsFrom("{}"))
        assertNull(reportedPrintKeywordsFrom("""{"capabilityTruth":"NOT_REPORTED"}"""))
        assertNull(reportedPrintKeywordsFrom("not json at all"))
    }

    @Test
    fun `a report that says nothing about one attribute leaves it silent and the rest carrying`() {
        val report = reportedPrintKeywordsFrom("""{"trays":["tray-2"]}""")!!
        assertEquals(setOf("tray-2"), report.mediaSources)
        assertTrue("a printer that listed no sides has said neither yes nor no", report.sides.isEmpty())
    }

    @Test
    fun `a substituted scaling reads in the app's own words`() {
        assertEquals(
            "الطابعة لا تُبلغ عن ملاءمة الصفحة، فأُرسل تلقائي بدلًا منها.",
            record(requested = "Fit to page", sent = "auto", substituted = true).userSentence()
        )
    }

    @Test
    fun `a mode in the engine's own vocabulary reads the same`() {
        assertEquals(
            "الطابعة لا تُبلغ عن ملاءمة الصفحة، فأُرسل الحجم الفعلي بدلًا منها.",
            record(requested = "fit", sent = "none", substituted = true).userSentence()
        )
    }

    @Test
    fun `nothing substituted says nothing`() {
        assertEquals("", record(requested = "Fit to page", sent = "fit", substituted = false).userSentence())
    }

    @Test
    fun `a mode with no word in the app is not given one`() {
        // Better silence than an invented label: a sentence naming the wrong mode is worse than none.
        assertEquals("", record(requested = "custom 87%", sent = "auto", substituted = true).userSentence())
    }

    @Test
    fun `the log lines name the field, the keyword and what the printer said`() {
        val record = record(
            checks = listOf(
                AttributeCheck("sides", "one-sided", AttributeCheckStatus.MATCHED),
                AttributeCheck("mediaSource", "tray-3", AttributeCheckStatus.NOT_IN_REPORT),
                AttributeCheck("mediaType", "", AttributeCheckStatus.NOT_CHOSEN),
                AttributeCheck("orientation", "LANDSCAPE", AttributeCheckStatus.NOT_CHECKABLE)
            )
        )
        assertEquals(
            listOf(
                "ipp attribute sides=one-sided MATCHED",
                "ipp attribute mediaSource=tray-3 NOT_IN_REPORT",
                "ipp attribute mediaType= NOT_CHOSEN",
                "ipp attribute orientation=LANDSCAPE NOT_CHECKABLE"
            ),
            record.diagnosticLines()
        )
        // The keyword still went out; the record is what says the printer never listed it.
        assertEquals(listOf("mediaSource"), record.notInReport.map { it.field })
    }

    @Test
    fun `a substitution adds its own line to the job log`() {
        val lines = record(requested = "Fit to page", sent = "auto", substituted = true).diagnosticLines()
        assertEquals(listOf("ipp scaling substituted requested=Fit to page sent=auto"), lines)
    }

    @Test
    fun `a mode the printer listed nothing for is sent anyway and is not called a substitution`() {
        // The ladder writes a note in this case too ("sent anyway, the device answers for it"), but the
        // job carries exactly what the user chose, so there is nothing to tell them.
        val plan = IppJobAttributePlan(
            copies = 1,
            pageRange = "",
            media = "",
            mediaSource = "",
            sides = "",
            printColorMode = "",
            printQuality = 0,
            printScaling = "none",
            marginsPreset = "",
            scalingNote = "print-scaling: the printer reports fit,fill and none of them matches none; the user's choice is sent anyway."
        )
        val payload = PrintPayload(
            protocol = PrinterProtocol.IPP,
            paperSource = PaperSource.AUTO,
            copies = 1,
            orientation = PageOrientation.PORTRAIT,
            paperSize = PaperSize.A4,
            quality = PrintQuality.NORMAL,
            colorMode = ColorMode.AUTO,
            duplexMode = DuplexMode.AUTO,
            margins = "Normal",
            scalingMode = "Actual size"
        )
        val record = plan.recordFor(payload, setOf("fit", "fill"))
        assertEquals("the job carries what the user chose", "none", record.sentScaling)
        assertTrue("nothing was substituted", !record.substitutedScaling)
        assertEquals("", record.userSentence())
    }

    @Test
    fun `a printer that reported nothing has not substituted anything`() {
        // With no report the engine still sends "auto" for fit, because that is IPP's word for fitting
        // the page. That is a translation, not a substitution, and telling the user the printer does not
        // report fit to page when it reported nothing at all would be a false accusation.
        val plan = IppJobAttributePlan(
            copies = 1,
            pageRange = "",
            media = "",
            mediaSource = "",
            sides = "",
            printColorMode = "",
            printQuality = 0,
            printScaling = "auto",
            marginsPreset = "",
            scalingNote = ""
        )
        val payload = PrintPayload(
            protocol = PrinterProtocol.IPP,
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
        val record = plan.recordFor(payload, null)
        assertTrue("silence is not a substitution", !record.substitutedScaling)
        assertEquals("", record.userSentence())
    }

    @Test
    fun `the record takes the requested mode from the payload and the sent mode from the plan`() {
        val plan = IppJobAttributePlan(
            copies = 1,
            pageRange = "",
            media = "iso_a4_210x297mm",
            mediaSource = "tray-1",
            sides = "one-sided",
            printColorMode = "monochrome",
            printQuality = 4,
            printScaling = "auto",
            marginsPreset = "Normal",
            scalingNote = "print-scaling: the printer does not report fit; sent auto instead."
        )
        val payload = PrintPayload(
            protocol = PrinterProtocol.IPP,
            paperSource = PaperSource.TRAY1,
            paperSourceWire = "tray-1",
            copies = 1,
            orientation = PageOrientation.PORTRAIT,
            paperSize = PaperSize.A4,
            quality = PrintQuality.NORMAL,
            colorMode = ColorMode.MONO,
            duplexMode = DuplexMode.SIMPLEX,
            margins = "Normal",
            scalingMode = "Fit to page"
        )
        val record = plan.recordFor(payload, setOf("auto"))
        assertTrue(record.substitutedScaling)
        assertEquals("Fit to page", record.requestedScaling)
        assertEquals("auto", record.sentScaling)
        // The engine's own note is not what a person reads; the app writes its own sentence.
        assertTrue(record.userSentence().contains("ملاءمة الصفحة"))
    }
}
