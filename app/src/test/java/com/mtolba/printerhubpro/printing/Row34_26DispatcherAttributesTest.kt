package com.mtolba.printerhubpro.printing

import android.print.PrintAttributes
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 34.26: the four values the row names that reach the framework print attributes.
 *
 * At mirror head 6794b09 nothing tested AndroidPrintDispatcher.attributesFromPayload at all: the only
 * test that named it, FrameworkPrintPathReachTest, reads the source text and never calls it. So the
 * paper size with its orientation, the resolution behind a quality, the colour mode and the duplex
 * mode could each have been dropped or swapped with every test in the tree still green.
 *
 * Robolectric only because PrintAttributes is a framework class; nothing here touches a printer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row34_26DispatcherAttributesTest {

    private fun payload(
        paperSize: PaperSize = PaperSize.A4,
        orientation: PageOrientation = PageOrientation.PORTRAIT,
        quality: PrintQuality = PrintQuality.NORMAL,
        colorMode: ColorMode = ColorMode.AUTO,
        duplexMode: DuplexMode = DuplexMode.AUTO
    ) = PrintPayload(
        protocol = PrinterProtocol.AUTO,
        paperSource = PaperSource.TRAY1,
        copies = 1,
        orientation = orientation,
        paperSize = paperSize,
        quality = quality,
        colorMode = colorMode,
        duplexMode = duplexMode,
        margins = ""
    )

    private fun attributes(
        paperSize: PaperSize = PaperSize.A4,
        orientation: PageOrientation = PageOrientation.PORTRAIT,
        quality: PrintQuality = PrintQuality.NORMAL,
        colorMode: ColorMode = ColorMode.AUTO,
        duplexMode: DuplexMode = DuplexMode.AUTO
    ) = AndroidPrintDispatcher.attributesFromPayload(
        payload(paperSize, orientation, quality, colorMode, duplexMode)
    )

    /**
     * Fails at the setMediaSize block in AndroidPrintDispatcher.attributesFromPayload
     * (AndroidPrintDispatcher.kt:69-78) if the orientation branch is dropped, or if the two branches
     * are swapped: a landscape A4 then comes out taller than it is wide, or with portrait's dimensions.
     */
    @Test
    fun `paper size is sent and a landscape page is turned`() {
        val portrait = attributes(paperSize = PaperSize.A4, orientation = PageOrientation.PORTRAIT).mediaSize
        assertNotNull("a chosen paper size must reach the attributes", portrait)
        assertTrue(
            "portrait A4 must be taller than it is wide: ${portrait!!.widthMils}x${portrait.heightMils} mils",
            portrait.heightMils > portrait.widthMils
        )

        val landscape = attributes(paperSize = PaperSize.A4, orientation = PageOrientation.LANDSCAPE).mediaSize
        assertNotNull("a landscape page must still carry its paper size", landscape)
        assertEquals(
            "landscape swaps the reported width and height",
            portrait.widthMils,
            landscape!!.heightMils
        )
        assertEquals(
            "landscape swaps the reported width and height",
            portrait.heightMils,
            landscape.widthMils
        )

        val legal = attributes(paperSize = PaperSize.LEGAL).mediaSize
        assertNotNull(legal)
        assertEquals(PrintAttributes.MediaSize.NA_LEGAL.widthMils, legal!!.widthMils)
        assertEquals(PrintAttributes.MediaSize.NA_LEGAL.heightMils, legal.heightMils)
    }

    /**
     * Fails at the quality-to-dpi table in AndroidPrintDispatcher.attributesFromPayload
     * (AndroidPrintDispatcher.kt:56-61) if a quality stops mapping to its dpi: DRAFT, NORMAL and HIGH
     * are the only three numbers the row names, and an unmapped quality sets no resolution at all.
     */
    @Test
    fun `quality is sent as the dpi it means and an unmapped quality sends none`() {
        assertEquals(300, attributes(quality = PrintQuality.DRAFT).resolution?.horizontalDpi)
        assertEquals(300, attributes(quality = PrintQuality.DRAFT).resolution?.verticalDpi)
        assertEquals(600, attributes(quality = PrintQuality.NORMAL).resolution?.horizontalDpi)
        assertEquals(1200, attributes(quality = PrintQuality.HIGH).resolution?.horizontalDpi)
        assertNull(
            "UNKNOWN must set no resolution rather than invent one",
            attributes(quality = PrintQuality.UNKNOWN).resolution
        )
    }

    /**
     * Fails at the colorMode mapping in AndroidPrintDispatcher.attributesFromPayload
     * (AndroidPrintDispatcher.kt:89-96) if the MONO branch is dropped: a monochrome job would then be
     * handed to the platform as a colour job.
     */
    @Test
    fun `colour mode reaches the framework attributes`() {
        assertEquals(
            PrintAttributes.COLOR_MODE_MONOCHROME,
            attributes(colorMode = ColorMode.MONO).colorMode
        )
        assertEquals(
            PrintAttributes.COLOR_MODE_COLOR,
            attributes(colorMode = ColorMode.COLOR).colorMode
        )
        assertEquals(
            PrintAttributes.COLOR_MODE_COLOR,
            attributes(colorMode = ColorMode.AUTO).colorMode
        )
    }

    /**
     * Fails at the duplexMode mapping in AndroidPrintDispatcher.attributesFromPayload
     * (AndroidPrintDispatcher.kt:99-106) if either two-sided branch is dropped or the two are swapped:
     * a long-edge job would print simplex, or a short-edge job would print long-edge.
     */
    @Test
    fun `duplex mode reaches the framework attributes`() {
        assertEquals(
            PrintAttributes.DUPLEX_MODE_LONG_EDGE,
            attributes(duplexMode = DuplexMode.DUPLEX_LONG).duplexMode
        )
        assertEquals(
            PrintAttributes.DUPLEX_MODE_SHORT_EDGE,
            attributes(duplexMode = DuplexMode.DUPLEX_SHORT).duplexMode
        )
        assertEquals(
            PrintAttributes.DUPLEX_MODE_NONE,
            attributes(duplexMode = DuplexMode.SIMPLEX).duplexMode
        )
        assertEquals(
            PrintAttributes.DUPLEX_MODE_NONE,
            attributes(duplexMode = DuplexMode.AUTO).duplexMode
        )
    }

    // 34.26: the framework path applies the margin itself, and PrintAttributes measures in mils.
    // Ten millimetres is 393.7 mils, which rounds to 394 - the number the platform will actually use.
    @Test
    fun `a chosen margin reaches the framework attributes in mils`() {
        val attrs = AndroidPrintDispatcher.attributesFromPayload(
            payload().copy(marginMm = 10)
        )
        val margins = requireNotNull(attrs.minMargins) {
            "the framework attributes must carry a margin block; PrintAttributes.minMargins is nullable"
        }
        assertEquals(394, margins.leftMils)
        assertEquals(394, margins.topMils)
        assertEquals(394, margins.rightMils)
        assertEquals(394, margins.bottomMils)
    }

    // Absent means the user specified nothing, so the path behaves exactly as it did before this
    // existed. On the framework path "no margin" and "zero margin" do collapse - PrintAttributes has
    // no way to say "unset" - which is an honest limit of this path, not of the rule.
    @Test
    fun `no chosen margin leaves the framework defaults alone`() {
        val attrs = AndroidPrintDispatcher.attributesFromPayload(payload())
        val margins = requireNotNull(attrs.minMargins) {
            "NO_MARGINS is an explicit zero-margin attribute, not a missing one, so it must be present"
        }
        assertEquals(0, margins.leftMils)
        assertEquals(0, margins.topMils)
    }
}
