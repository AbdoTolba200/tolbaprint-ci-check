package com.mtolba.printerhubpro.camera

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Row 52.26.a, the half that is enforced rather than shown: the printer's reported copy ceiling is a
 * refusal, not a suggestion.
 *
 * The screen caps the count so a person cannot type past the ceiling, and this is the same rule on the
 * send path, so a caller that never went through the screen is refused too. A printer that reported no
 * ceiling is not a printer that refused copies: the count passes through unchanged.
 */
class ScanPageSetCopyCeilingTest {
    private val acceptingEngine = object : PrintEngineGate {
        override fun submit(pages: List<ScanPage>, choice: CopyChoice): String? = null
    }

    private fun sampleSet(): ScanPageSet =
        ScanPageSet(listOf(ScanPage(id = "1", path = "/tmp/page1.png")))

    @Test
    fun `a count past the reported ceiling is rejected as COPIES_UNSUPPORTED`() {
        val caps = ReportedCopyCapabilities(maxCopies = 99)
        val choice = CopyChoice(copies = 500, paperSize = null, colorMode = null, duplex = false)

        assertEquals(CopySubmit.Rejected("COPIES_UNSUPPORTED"), sampleSet().submit(choice, caps, acceptingEngine))
    }

    @Test
    fun `a count exactly at the ceiling is sent`() {
        val caps = ReportedCopyCapabilities(maxCopies = 99)
        val choice = CopyChoice(copies = 99, paperSize = null, colorMode = null, duplex = false)

        assertEquals(CopySubmit.Sent, sampleSet().submit(choice, caps, acceptingEngine))
    }

    @Test
    fun `a printer that reported no ceiling does not reject a large count`() {
        val caps = ReportedCopyCapabilities(maxCopies = null)
        val choice = CopyChoice(copies = 500, paperSize = null, colorMode = null, duplex = false)

        assertEquals(CopySubmit.Sent, sampleSet().submit(choice, caps, acceptingEngine))
    }

    @Test
    fun `no capabilities at all does not reject a large count`() {
        val choice = CopyChoice(copies = 500, paperSize = null, colorMode = null, duplex = false)

        assertEquals(CopySubmit.Sent, sampleSet().submit(choice, null, acceptingEngine))
    }
}
