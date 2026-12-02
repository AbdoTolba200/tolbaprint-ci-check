package com.mtolba.printerhubpro.model

import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.buildCanonicalPrintPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * AUTO must never pick an unencrypted transport (RAW 9100, LPD 515) over IPP just because
 * IPP has not been confirmed yet. RAW or LPD is chosen on AUTO only when the printer has no
 * IPP endpoint at all, or when the user picks it explicitly.
 *
 * The earlier default was the reverse: any printer that supported both IPP and RAW, and was
 * not yet "confirmed IPP", resolved to RAW. That default was a decision about order of checks,
 * not about the printer. Assertions here that expect IPP replace the old RAW expectation on
 * purpose; do not restore the old one as a regression fix.
 * All expected values are written by hand.
 */
class AutoProtocolResolutionTest {

    private fun printer(
        raw: Boolean = false,
        ipp: Boolean = false,
        lpd: Boolean = false,
        classification: String = "ReachableButUnconfirmed",
        truth: String = "UNKNOWN",
        guess: String = ""
    ) = PrinterDevice(
        name = "Test printer",
        ip = "192.168.1.60",
        rawSupported = raw,
        ippSupported = ipp,
        lpdSupported = lpd,
        endpointClassification = classification,
        capabilityTruth = truth,
        endpointProtocolGuess = guess
    )

    @Test
    fun `ipp and raw unconfirmed resolves to ipp not raw`() {
        assertEquals(PrinterProtocol.IPP, printer(raw = true, ipp = true).resolveAutoProtocol())
    }

    @Test
    fun `unknown classification and unknown truth still resolve to ipp`() {
        assertEquals(
            PrinterProtocol.IPP,
            printer(raw = true, ipp = true, lpd = true, classification = "غير معروف").resolveAutoProtocol()
        )
        assertEquals(
            PrinterProtocol.IPP,
            printer(raw = true, ipp = true, classification = "").resolveAutoProtocol()
        )
    }

    @Test
    fun `an ipp protocol guess alone is enough to prefer ipp over raw`() {
        assertEquals(
            PrinterProtocol.IPP,
            printer(raw = true, ipp = false, guess = "IPP").resolveAutoProtocol()
        )
    }

    @Test
    fun `confirmed ipp still resolves to ipp`() {
        assertEquals(
            PrinterProtocol.IPP,
            printer(raw = true, ipp = true, classification = "StandardIPP").resolveAutoProtocol()
        )
    }

    @Test
    fun `raw is chosen on auto only when there is no ipp endpoint`() {
        assertEquals(PrinterProtocol.RAW, printer(raw = true).resolveAutoProtocol())
        assertEquals(PrinterProtocol.RAW, printer(raw = true, lpd = true).resolveAutoProtocol())
        assertEquals(PrinterProtocol.LPD, printer(lpd = true).resolveAutoProtocol())
        assertEquals(PrinterProtocol.AUTO, printer().resolveAutoProtocol())
    }

    @Test
    fun `the supported order starts with ipp when ipp is present`() {
        assertEquals(
            listOf(PrinterProtocol.IPP, PrinterProtocol.RAW, PrinterProtocol.LPD),
            printer(raw = true, ipp = true, lpd = true).supportedProtocolsOrdered()
        )
        assertEquals(
            listOf(PrinterProtocol.RAW, PrinterProtocol.LPD),
            printer(raw = true, lpd = true).supportedProtocolsOrdered()
        )
    }

    @Test
    fun `an explicit raw choice is honored even when ipp exists`() {
        assertEquals(
            PrinterProtocol.RAW,
            printer(raw = true, ipp = true).resolveRequestedProtocol(PrinterProtocol.RAW)
        )
    }

    @Test
    fun `the plan resolves auto to ipp and its warning does not claim capability truth decided it`() {
        val printer = printer(raw = true, ipp = true).copy(
            supportedPaperSources = "AUTO",
            supportedPaperSizes = "A4",
            supportedQualities = "NORMAL",
            supportedColorModes = "MONO,COLOR",
            supportedDuplexModes = "SIMPLEX"
        )
        val payload = PrintPayload(
            protocol = PrinterProtocol.AUTO,
            paperSource = PaperSource.AUTO,
            copies = 1,
            orientation = PageOrientation.PORTRAIT,
            paperSize = PaperSize.A4,
            quality = PrintQuality.NORMAL,
            colorMode = ColorMode.MONO,
            duplexMode = DuplexMode.SIMPLEX,
            margins = "Normal",
            pageRange = "All"
        )
        val plan = buildCanonicalPrintPlan(
            printer = printer,
            selectedProtocol = PrinterProtocol.AUTO,
            requestedPayload = payload,
            executionPath = PrintExecutionPath.ANDROID_PRINT_SERVICE,
            sourceUris = emptyList(),
            selectedPages = emptySet(),
            totalPages = 1,
            pageRangeText = "All"
        )
        assertEquals(PrinterProtocol.IPP, plan.selectedProtocol)
        assertFalse(plan.warnings.any { it.contains("بناءً على حقيقة قدرات الطابعة") })
    }
}
