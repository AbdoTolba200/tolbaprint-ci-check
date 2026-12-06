package com.mtolba.printerhubpro.service

import android.print.PrintAttributes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 6.3: what the app advertises to the SYSTEM print dialog, asserted on the framework objects it
 * actually builds.
 *
 * The snapshot -> PrinterInfo hop was never executed by a test before this one; the pure snapshot
 * tests stop one step earlier. Two of the claims this hop used to make were not the printer's:
 *
 *  1. resolution: every printer was advertised at 300 DPI minimum, so a printer that reported 150
 *     was described to the system as a 300 DPI device.
 *  2. margins: NO_MARGINS was set unconditionally, so every printer was described as able to lay
 *     the page out edge to edge, including printers that reported a minimum margin.
 *
 * Both assertions below fail on the previous code and pass on this one, which is what makes them
 * evidence rather than decoration. What this test does NOT prove: that a real printer accepts the
 * advertised values, and that the framework renders identically at the claimed DPI. Only a real
 * printer run can say that.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row6_3FrameworkCapabilitiesTest {

    private fun service(): TolbaPrintPrintService =
        Robolectric.buildService(TolbaPrintPrintService::class.java).create().get()

    private fun snapshot(
        resolutionDpi: Int? = null,
        minMarginMm: Int? = null,
        mediaSizeTokens: List<String> = listOf("A4", "LETTER"),
        defaultMediaToken: String = "A4"
    ) = PrinterSessionSnapshot(
        printerId = "printer-1",
        displayName = "HP LaserJet",
        description = "192.168.1.50",
        statusToken = "IDLE",
        mediaSizeTokens = mediaSizeTokens,
        defaultMediaToken = defaultMediaToken,
        colorSupported = true,
        defaultColorIsColor = false,
        duplexLong = true,
        duplexShort = false,
        resolutionDpi = resolutionDpi,
        minMarginMm = minMarginMm
    )

    @Test
    fun `a printer that reported 150 dpi is advertised at 150 and not raised to 300`() {
        val info = service().toFrameworkPrinter(snapshot(resolutionDpi = 150))
        val resolution = info.capabilities.defaultResolution
        assertEquals(150, resolution.horizontalDpi)
        assertEquals(150, resolution.verticalDpi)
        // The label is the printer's own number, with no "app render" hedge.
        assertEquals("150 DPI", resolution.label)
    }

    @Test
    fun `a printer that reported no dpi gets the app render resolution, labelled as the app's`() {
        val info = service().toFrameworkPrinter(snapshot(resolutionDpi = null))
        val resolution = info.capabilities.defaultResolution
        assertEquals(TolbaPrintPrintService.APP_RENDER_DPI, resolution.horizontalDpi)
        // The framework requires one default resolution, so the app supplies its own - and says so,
        // rather than presenting 300 as something the printer reported.
        assertTrue(
            "label should say the number is the app's render resolution, was: ${resolution.label}",
            resolution.label.contains("app render") && resolution.label.contains("not reported")
        )
    }

    @Test
    fun `a printer that reported a minimum margin is not advertised as edge to edge`() {
        val info = service().toFrameworkPrinter(snapshot(minMarginMm = 5))
        val margins = info.capabilities.minMargins
        assertNotNull("a reported margin must be advertised, not dropped", margins)
        // 5 mm in thousandths of an inch: 5 / 25.4 * 1000 = 196.85 -> 197.
        assertEquals(197, margins!!.left)
        assertEquals(197, margins.top)
        assertEquals(197, margins.right)
        assertEquals(197, margins.bottom)
    }

    @Test
    fun `a printer that reported no margin is never given a positive margin claim`() {
        val info = service().toFrameworkPrinter(snapshot(minMarginMm = null))
        val margins = info.capabilities.minMargins
        // The app sets nothing here. Whether the builder leaves the margins unset or fills in
        // NO_MARGINS is the platform's business; what matters is that the app has not invented a
        // margin the printer never reported.
        assertTrue(
            "unexpected margin claim: $margins",
            margins == null || (margins.left == 0 && margins.top == 0 && margins.right == 0 && margins.bottom == 0)
        )
    }

    @Test
    fun `the advertised media sizes are the reported ones with the reported default`() {
        val info = service().toFrameworkPrinter(snapshot(mediaSizeTokens = listOf("A4", "LETTER", "LEGAL"), defaultMediaToken = "LETTER"))
        val sizes = info.capabilities.mediaSizes
        assertEquals(listOf("ISO_A4", "NA_LETTER", "NA_LEGAL"), sizes.map { it.id })
        assertEquals("NA_LETTER", info.capabilities.defaultMediaSize.id)
        assertEquals(PrintAttributes.MediaSize.NA_LETTER.widthMils, info.capabilities.defaultMediaSize.widthMils)
    }
}
