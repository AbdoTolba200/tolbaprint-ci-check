package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.network.DocumentLanguage
import com.mtolba.printerhubpro.network.PrinterNetworkTools
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.13-6.18 on the framing transports: what RAW/USB/Bluetooth actually put on the wire.
 *
 * The keyword reaches these paths as PJL's own token and, for plain PCL text, as the PCL5 tray
 * escape. A source this app knows but the PCL table has no code for sends no escape at all: a wrong
 * tray is worse than an unselected one, because the app would be claiming a tray the job does not
 * use.
 *
 * Exact bytes on a fake builder. Whether a given printer honours the token is its own business.
 */
class Row6_13PaperSourceFramingTest {

    private fun payload(wire: String) = PrintPayload(
        protocol = PrinterProtocol.RAW,
        paperSource = PaperSource.AUTO,
        paperSourceWire = wire,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.MONO,
        duplexMode = DuplexMode.SIMPLEX,
        margins = "Normal"
    )

    private fun pcl(wire: String): String = String(
        PrinterNetworkTools.buildPjlPrefix(payload(wire), DocumentLanguage.PCL_TEXT),
        Charsets.US_ASCII
    )

    @Test
    fun `a manual feed is MANUAL in PJL and the manual-feed escape in PCL`() {
        val prefix = pcl("manual")
        assertTrue(prefix.contains("@PJL SET MEDIASOURCE=MANUAL\r\n"))
        assertTrue(prefix.contains("\u001B&l2H"))
    }

    @Test
    fun `the multipurpose tray keeps its own escape and never the manual one`() {
        val prefix = pcl("multipurpose")
        assertTrue(prefix.contains("@PJL SET MEDIASOURCE=MPTRAY\r\n"))
        assertTrue(prefix.contains("\u001B&l5H"))
        assertFalse(prefix.contains("\u001B&l2H"))
    }

    @Test
    fun `a third tray has a PJL token but no PCL escape`() {
        val prefix = pcl("tray-3")
        assertTrue(prefix.contains("@PJL SET MEDIASOURCE=TRAY3\r\n"))
        assertFalse("no PCL5 code exists for a third tray", prefix.contains("\u001B&l"))
    }

    @Test
    fun `an automatic source sends no media-source line and no escape`() {
        val prefix = pcl("")
        // 6.13: AUTO is the printer's own choice. Saying it out loud replaced whatever the panel was
        // set to with a value nobody picked.
        assertFalse(prefix.contains("@PJL SET MEDIASOURCE"))
        assertFalse(prefix.contains("\u001B&l"))
    }

    @Test
    fun `the first two trays keep the tokens and codes they had`() {
        assertTrue(pcl("tray-1").contains("@PJL SET MEDIASOURCE=TRAY1\r\n"))
        assertTrue(pcl("tray-1").contains("\u001B&l1H"))
        assertTrue(pcl("tray-2").contains("@PJL SET MEDIASOURCE=TRAY2\r\n"))
        assertTrue(pcl("tray-2").contains("\u001B&l4H"))
    }
}
