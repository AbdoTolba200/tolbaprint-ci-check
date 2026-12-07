package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.13-6.20 on the RAW/PJL path: a setting nobody chose is not sent as a decision.
 *
 * The PJL prefix used to open every job with
 *     @PJL SET ORIENTATION=PORTRAIT
 *     @PJL SET MEDIASOURCE=AUTO
 * because buildPjlPrefix read payload.orientation (which FlutterFrontendActivity fills with
 * safeOrientation(...), whose fallback is PORTRAIT, Models.kt:809) and mapped an empty tray to "AUTO".
 * The IPP path takes the opposite rule on purpose: PrintPayload.orientationWire is blank when the sheet
 * never asked, and the comment at FlutterFrontendActivity.kt:4730-4733 says why - an absent argument is
 * not a portrait choice, and PORTRAIT is the setup default rather than a decision.
 *
 * This is the transport the user's own Samsung takes, so these two lines are the first thing a
 * landscape document or a chosen tray-4 meets: the printer's panel setting and the page's own geometry
 * are overridden by values nobody chose.
 */
class PjlPrefixDefaultsTest {

    private fun payload(
        orientation: PageOrientation = PageOrientation.PORTRAIT,
        orientationWire: String = "",
        paperSource: PaperSource = PaperSource.AUTO,
        wire: String = ""
    ) = PrintPayload(
        protocol = PrinterProtocol.RAW,
        paperSource = paperSource,
        paperSourceWire = wire,
        copies = 1,
        orientation = orientation,
        orientationWire = orientationWire,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "Normal"
    )

    private fun prefix(p: PrintPayload): String =
        String(PrinterNetworkTools.buildPjlPrefix(p, DocumentLanguage.UNKNOWN), Charsets.US_ASCII)

    @Test
    fun `a job that chose no orientation does not force portrait on the printer`() {
        val text = prefix(payload())
        assertFalse(
            "the user chose nothing, so no ORIENTATION line belongs in the prefix: $text",
            text.contains("@PJL SET ORIENTATION")
        )
        // The rest of the prefix is still there: this is not an empty prefix, it is a prefix without
        // a decision nobody made.
        assertTrue(text.contains("@PJL SET COPIES=1"))
    }

    @Test
    fun `an orientation the user chose is sent, in the printer's own word`() {
        val text = prefix(payload(orientation = PageOrientation.LANDSCAPE, orientationWire = "LANDSCAPE"))
        assertTrue("a chosen landscape must go out: $text", text.contains("@PJL SET ORIENTATION=LANDSCAPE"))
    }

    @Test
    fun `a job that chose no tray does not tell the printer to pick automatically`() {
        val text = prefix(payload())
        assertFalse(
            "the user chose no source, so no MEDIASOURCE line belongs in the prefix: $text",
            text.contains("@PJL SET MEDIASOURCE")
        )
    }

    @Test
    fun `a tray the user chose is sent as the PJL name for it`() {
        val text = prefix(payload(paperSource = PaperSource.TRAY1, wire = "tray-3"))
        assertTrue("a chosen third tray must go out: $text", text.contains("@PJL SET MEDIASOURCE=TRAY3"))
    }

    @Test
    fun `a tray PJL has no name for is left out rather than replaced by AUTO`() {
        // PJL names TRAY1..TRAY3; a printer's fourth tray has no PJL name here. Sending AUTO would
        // silently select a different tray, which is worse than saying nothing.
        val text = prefix(payload(paperSource = PaperSource.AUTO, wire = "tray-5"))
        assertFalse("AUTO is a decision nobody made: $text", text.contains("@PJL SET MEDIASOURCE=AUTO"))
        assertFalse("no MEDIASOURCE line for a tray PJL cannot name: $text", text.contains("@PJL SET MEDIASOURCE"))
    }

    @Test
    fun `the roll keyword the picker now sends still selects the roll feed`() {
        // The catalog's roll wire value is the registry's roll-1 (PWG 5101.1-2023 Table 10); PJL's own
        // name for that feed is ROLL.
        val text = prefix(payload(wire = "roll-1"))
        assertTrue("a chosen roll feed must go out: $text", text.contains("@PJL SET MEDIASOURCE=ROLL"))
    }
}
