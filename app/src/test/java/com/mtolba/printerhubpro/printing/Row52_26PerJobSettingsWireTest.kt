package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 52.26: every per-job setting the copy screen offers reaches the printer, not only the Dart side.
 *
 * The screen used to offer duplex and paper and the send path dropped them, because the payload came from
 * the stored preset alone. These tests assert the attribute plan - the values the IPP job carries to the
 * device - built from a payload with the job's own choices applied, so a regression that stops applying
 * them fails here rather than showing up as a printer quietly doing something else.
 */
class Row52_26PerJobSettingsWireTest {

    /** A printer whose preset says "whatever the device does", which is what a job must be able to override. */
    private val preset = PrintPayload(
        protocol = PrinterProtocol.IPP,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "Default"
    )

    // The three plan methods that were here (`the settings the user chose are the attributes the
    // printer receives`, `one sided is a choice too, and it reaches the wire as one-sided`,
    // `a job that chooses nothing keeps the preset, and no sides attribute is invented`) asserted
    // the keywords the plan sends for a chosen setting. They are the engine's now:
    // ipp.rs `the_media_and_quality_keywords_are_the_ones_the_printer_uses`, same literals. The
    // overrides themselves are still tested here through PrintJobOverrides.applyTo.

    @Test
    fun `a job that chooses nothing keeps the preset`() {
        // Kept from the deleted plan test of the same name: the overrides themselves are the app's,
        // and an empty override must change nothing. The plan that used to be asserted here is the
        // engine's now.
        assertEquals(preset, PrintJobOverrides().applyTo(preset))
    }

    /** Gradle runs unit tests from app/, a plain checkout runs them from the repository root. */
    private fun source(vararg candidates: String): File {
        val found = candidates.flatMap { listOf("app/$it", it) }.map(::File).firstOrNull { it.isFile }
        requireNotNull(found) { "guard must load ${candidates.joinToString(" or ")} from ${File(".").absolutePath}" }
        return found
    }

    @Test
    fun `submitPrint applies the job's settings before it builds the canonical plan`() {
        val repo = source("src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").readText()
        val body = repo.substringAfter("override suspend fun submitPrint(")
            .substringBefore("override fun listFilesForWeb()")
        assertTrue("submitPrint must apply the job's own settings", body.contains("applyTo("))
        assertTrue(
            "the settings must be applied before the canonical plan is built, or the plan keeps the preset",
            body.indexOf("applyTo(") < body.indexOf("buildCanonicalPrintPlan(")
        )
        val op = source("src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()
            .substringAfter("METHOD_SUBMIT_COPY_PAGES")
            .substringBefore("METHOD_SAVE_APP_SETTINGS")
        assertTrue("the copy op must pass the screen's settings to the send", op.contains("PrintJobOverrides("))
    }
}
