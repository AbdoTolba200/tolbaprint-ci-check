package com.mtolba.printerhubpro.service

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.PaperSource
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 34.26, the framework path: the margin a person chose in the system print dialog reaches the plan.
 *
 * The app's own paths already carried the number. This path did not: the print service read the job's attributes for
 * colour, duplex, paper size and media id, and never read `minMargins`, so a margin chosen in the dialog was dropped
 * when the framework's job became the app's plan, and the job printed with whatever the preset held.
 *
 * What this pins, and the mutation that must red:
 *  - mils become hundredths of a millimetre at 2.54 each, and the widest of the four edges is the one carried: a narrower
 *    number would let the content run into whichever edge the dialog set widest. Dropping the conversion, or taking a
 *    single edge, reds the arithmetic cases.
 *  - the payload carries the dialog's number, keeps the preset's when the dialog named none, and keeps zero as zero:
 *    zero is a real request for a page with no margin, and "named nothing" is a different fact.
 *  - the print service actually reads `attributes.minMargins`. That is asserted against the source, because the
 *    reading happens inside an Android callback this JVM test cannot drive; it is the line that reds if the wiring is
 *    dropped while the mapping still works.
 */
class Row34_26FrameworkMarginTest {

    private fun basePayload(copies: Int = 1, marginHundredthsOfMm: Int? = null) = PrintPayload(
        protocol = PrinterProtocol.RAW,
        paperSource = PaperSource.AUTO,
        copies = copies,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.MONO,
        duplexMode = DuplexMode.SIMPLEX,
        margins = "Normal",
        pageRange = "All",
        marginHundredthsOfMm = marginHundredthsOfMm
    )

    @Test
    fun `mils become hundredths of a millimetre`() {
        // 500 mils is 12.7 mm, which is 1270 hundredths. 1000 mils is 25.4 mm, which is 2540.
        assertEquals(1270, PrintServiceMapping.mapFrameworkMarginHundredths(500, 500, 500, 500))
        assertEquals(2540, PrintServiceMapping.mapFrameworkMarginHundredths(1000, 1000, 1000, 1000))
        assertEquals(0, PrintServiceMapping.mapFrameworkMarginHundredths(0, 0, 0, 0))
    }

    @Test
    fun `the widest edge is the one carried`() {
        assertEquals(
            "a single margin has to clear every edge the dialog set",
            1270,
            PrintServiceMapping.mapFrameworkMarginHundredths(0, 500, 0, 0),
        )
    }

    @Test
    fun `a negative edge is not a margin`() {
        assertEquals(0, PrintServiceMapping.mapFrameworkMarginHundredths(-500, 0, 0, 0))
    }

    @Test
    fun `the payload carries the dialogs margin`() {
        val payload = PrintServiceMapping.printServicePayload(
            base = basePayload(),
            colorMode = null,
            duplexMode = null,
            paperSize = null,
            mediaSizeId = null,
            orientation = null,
            marginHundredthsOfMm = 1300,
        )
        assertEquals(1300, payload.marginHundredthsOfMm)
    }

    @Test
    fun `a dialog that named no margin leaves the presets number standing`() {
        val payload = PrintServiceMapping.printServicePayload(
            base = basePayload(marginHundredthsOfMm = 500),
            colorMode = null,
            duplexMode = null,
            paperSize = null,
            mediaSizeId = null,
            orientation = null,
            marginHundredthsOfMm = null,
        )
        assertEquals(500, payload.marginHundredthsOfMm)
    }

    @Test
    fun `zero is a real request and not a missing value`() {
        val payload = PrintServiceMapping.printServicePayload(
            base = basePayload(marginHundredthsOfMm = 500),
            colorMode = null,
            duplexMode = null,
            paperSize = null,
            mediaSizeId = null,
            orientation = null,
            marginHundredthsOfMm = 0,
        )
        assertEquals(0, payload.marginHundredthsOfMm)
    }

    @Test
    fun `an unnamed margin stays absent rather than becoming zero`() {
        val payload = PrintServiceMapping.printServicePayload(
            base = basePayload(),
            colorMode = null,
            duplexMode = null,
            paperSize = null,
            mediaSizeId = null,
            orientation = null,
        )
        assertNull(payload.marginHundredthsOfMm)
    }

    @Test
    fun `the print service reads the dialogs minMargins`() {
        val source = source(
            "src/main/java/com/mtolba/printerhubpro/service/TolbaPrintPrintService.kt",
        ).readText()
        val start = source.indexOf("buildCanonicalPlanForPrintService(")
        assertTrue("the print service must build a plan for a queued job", start >= 0)
        val block = source.substring(start, source.indexOf("preparedDocument = preparedDocument", start))
        assertTrue(
            "the queued job's plan must carry the dialog's own margin: attributes.minMargins is the only place that " +
                "number exists for a framework job",
            block.contains("mapFrameworkMarginHundredths(attributes?.minMargins)"),
        )
    }

    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun source(candidate: String): File {
        val tried = listOf("app/$candidate", candidate).map(::File)
        val found = tried.firstOrNull { it.isFile }
        assertNotNull("guard must load $candidate from ${File(".").absolutePath}", found)
        return found!!
    }
}
