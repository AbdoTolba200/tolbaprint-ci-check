package com.mtolba.printerhubpro.service

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.printing.CanonicalPreparedDocument
import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.buildCanonicalPrintPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mandatory reliability test 5: PrintServiceMapping canonical-plan conversion stays
 * consistent with the ownership matrix, plus the IPP evidence contract (mandatory
 * test 4) at the mapper level.
 *
 * PrintService path contract (spec §4.3 + ownership matrix):
 *  - the framework spool PDF is already laid out, so the plan's page-range owner is
 *    the framework and the payload carries "All";
 *  - copies stay with the TolbaPrint transport exactly once (clamped 1..999);
 *  - dialog color/duplex/media override the preset when explicitly chosen.
 */
class PrintServicePlanConsistencyTest {

    private fun printer() = PrinterDevice(
        name = "HP LaserJet",
        ip = "192.168.1.50",
        rawSupported = true,
        ippSupported = true,
        lpdSupported = false,
        capabilityTruth = "AVAILABLE",
        // Non-empty direct capability lists keep the resolver on the direct path
        // (org.json is a mocked stub in JVM unit tests); the snapshot proves color,
        // long-edge duplex and Letter so the dialog overrides stay selectable.
        supportedPaperSources = "AUTO",
        supportedPaperSizes = "A4,LETTER",
        supportedQualities = "NORMAL",
        supportedColorModes = "MONO,COLOR",
        supportedDuplexModes = "SIMPLEX,DUPLEX_LONG"
    )

    private fun basePayload(copies: Int) = PrintPayload(
        protocol = PrinterProtocol.RAW,
        paperSource = PaperSource.AUTO,
        copies = PrintServiceMapping.clampCopies(copies),
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.MONO,
        duplexMode = DuplexMode.SIMPLEX,
        margins = "Normal",
        pageRange = "All"
    )

    @Test
    fun `print service spool keeps transport copies and framework range ownership`() {
        val payload = basePayload(copies = 4).copy(
            colorMode = PrintServiceMapping.mapFrameworkColorMode(
                android.print.PrintAttributes.COLOR_MODE_COLOR
            ) ?: ColorMode.MONO,
            duplexMode = PrintServiceMapping.mapFrameworkDuplex(
                android.print.PrintAttributes.DUPLEX_MODE_LONG_EDGE
            ) ?: DuplexMode.SIMPLEX,
            paperSize = PrintServiceMapping.mapFrameworkMediaSizeId("na_letter_8.50x11.00in") ?: PaperSize.A4
        )
        val plan = buildCanonicalPrintPlan(
            printer = printer(),
            selectedProtocol = payload.protocol,
            requestedPayload = payload,
            executionPath = PrintExecutionPath.ANDROID_PRINT_SERVICE,
            sourceUris = emptyList(),
            selectedPages = emptySet(),
            totalPages = 10,
            pageRangeText = "All",
            preparedDocuments = listOf(
                CanonicalPreparedDocument(
                    displayName = "spool.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 4096,
                    pageCount = 10,
                    fromPageFiltering = false
                )
            )
        )
        // Copies owner = TolbaPrint transport: clamped framework copies survive,
        // applied exactly once (no transport repeats them on top).
        assertEquals(4, plan.effectivePayload.copies)
        // Range owner = the framework spool PDF: payload stays "All" so no IPP
        // page-ranges attribute is ever encoded on top of the laid-out spool.
        assertEquals("All", plan.effectivePayload.pageRange)
        assertEquals(PrintExecutionPath.ANDROID_PRINT_SERVICE, plan.executionPath)
        // Dialog overrides reached the plan.
        assertEquals(ColorMode.COLOR, plan.effectivePayload.colorMode)
        assertEquals(DuplexMode.DUPLEX_LONG, plan.effectivePayload.duplexMode)
        assertEquals(PaperSize.LETTER, plan.effectivePayload.paperSize)
    }

    @Test
    fun `print service copies always stay inside the repository band`() {
        assertEquals(1, PrintServiceMapping.clampCopies(0))
        assertEquals(1, PrintServiceMapping.clampCopies(-7))
        assertEquals(999, PrintServiceMapping.clampCopies(10_000))
        for (copies in 1..999) {
            assertEquals(copies, PrintServiceMapping.clampCopies(copies))
        }
    }

    @Test
    fun `print service trace ids remain unique per submission`() {
        val first = PrintServiceMapping.buildTraceId(1000L)
        val second = PrintServiceMapping.buildTraceId(2000L)
        assertFalse(first == second)
        assertTrue(PrintServiceMapping.isValidTraceId(first))
    }
}

/**
 * Mandatory reliability test 4 (mapper level): IPP attribute states map to truthful
 * lifecycle states with correct evidence flags, and the purged⇒completed inference is
 * always an estimate.
 */
class IppJobStateMapperEvidence {

    @Test
    fun `completed ipp state is direct printer evidence - not an estimate`() {
        val mapped = com.mtolba.printerhubpro.core.IppJobStateMapper.map(9, 50, 10, 10)!!
        assertEquals(JobStatus.COMPLETED, mapped.state)
        assertFalse("IPP job-state 9 is a direct printer report", mapped.truthfulEstimate)
        assertTrue(mapped.terminal)
    }

    @Test
    fun `canceled and aborted ipp states stay truthful and terminal`() {
        val canceled = com.mtolba.printerhubpro.core.IppJobStateMapper.map(7, 40, null, 10)!!
        assertEquals(JobStatus.CANCELED, canceled.state)
        assertFalse(canceled.truthfulEstimate)
        assertTrue(canceled.terminal)

        val aborted = com.mtolba.printerhubpro.core.IppJobStateMapper.map(8, 40, null, 10)!!
        assertEquals(JobStatus.FAILED, aborted.state)
        assertTrue(aborted.terminal)
    }

    @Test
    fun `purged inference is completed but always flagged as an estimate`() {
        // The CUPS-style purged=>completed inference event is created through
        // JobTrackingEngine.markCompletedByInference and must carry truthfulEstimate=true.
        val inference = com.mtolba.printerhubpro.core.JobTrackingEngine.markCompletedByInference(
            "purged-1",
            message = "الطابعة لم تعد تحتفظ بالمهمة"
        )
        assertEquals(JobStatus.COMPLETED, inference.state)
        assertTrue("Inference is NOT a direct printer report", inference.truthfulEstimate)
        assertEquals(
            "Inference source identifies itself as an inference",
            com.mtolba.printerhubpro.core.JobTrackingEngine.SOURCE_PRINTER_INFERENCE,
            inference.statusSource
        )
    }
}
