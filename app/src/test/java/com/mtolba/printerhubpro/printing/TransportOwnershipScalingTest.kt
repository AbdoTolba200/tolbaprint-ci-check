package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.PrintPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 6.20 / 7.x: print-scaling is sent in the printer's own word.
 *
 * The plan used to send "auto" for every mode in the fit family whatever the printer reported, so a
 * device that reports fit/fill/none and no auto was sent a keyword it never claimed. The plan now
 * resolves against `print-scaling-supported`: the matching keyword first, then "auto", then no
 * attribute at all, and it records a substitution instead of making it silently.
 */
class TransportOwnershipScalingTest {

    private fun payload(scalingMode: String) = PrintPayload(
        protocol = PrinterProtocol.AUTO,
        paperSource = PaperSource.TRAY1,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "",
        scalingMode = scalingMode
    )

    private fun plan(scalingMode: String, reported: Set<String>? = null) =
        buildIppJobAttributePlan(payload(scalingMode), reportedScalings = reported)

    @Test
    fun `an unknown device keeps the mapping it had before the parameter existed`() {
        assertEquals("auto", plan("Fit to page").printScaling)
        assertEquals("fill", plan("Fill").printScaling)
        assertEquals("none", plan("Actual size").printScaling)
        assertEquals("", plan("").printScaling)
        assertTrue(plan("Fit to page").scalingNote.isEmpty())
    }

    @Test
    fun `a printer that listed nothing is unknown, not a refusal`() {
        // An empty report is silence about scaling, so it must not start refusing modes.
        assertEquals("auto", plan("Fit to page", emptySet()).printScaling)
        assertTrue(plan("Fit to page", emptySet()).scalingNote.isEmpty())
    }

    @Test
    fun `the printer's own word is used when it reports it`() {
        val reported = setOf("fit", "fill", "none")
        assertEquals("fit", plan("Fit to page", reported).printScaling)
        assertEquals("fill", plan("Fill", reported).printScaling)
        assertEquals("none", plan("Actual size", reported).printScaling)
        assertTrue(plan("Fit to page", reported).scalingNote.isEmpty())
        // The device's spelling is not always lowercase.
        assertEquals("fit", plan("Fit to page", setOf("FIT")).printScaling)
    }

    @Test
    fun `auto is the fallback and the substitution is recorded`() {
        val fit = plan("Fit to page", setOf("auto"))
        assertEquals("auto", fit.printScaling)
        assertTrue(fit.scalingNote, fit.scalingNote.contains("fit"))
        assertTrue(fit.scalingNote, fit.scalingNote.contains("auto"))

        val fill = plan("Fill", setOf("auto"))
        assertEquals("auto", fill.printScaling)
        assertTrue(fill.scalingNote, fill.scalingNote.contains("fill"))
    }

    @Test
    fun `no attribute is sent when the printer reports neither the mode nor auto`() {
        val reported = setOf("fill", "none")
        val fit = plan("Fit to page", reported)
        assertEquals("", fit.printScaling)
        assertTrue(fit.scalingNote, fit.scalingNote.isNotEmpty())
        assertTrue(fit.scalingNote, fit.scalingNote.contains("fit"))
        // The mode the printer does report is still sent, with nothing to record.
        assertEquals("fill", plan("Fill", reported).printScaling)
        assertTrue(plan("Fill", reported).scalingNote.isEmpty())
    }

    @Test
    fun `nothing chosen sends nothing whatever the printer reports`() {
        assertEquals("", plan("", setOf("fit", "auto")).printScaling)
        assertTrue(plan("", setOf("fit", "auto")).scalingNote.isEmpty())
    }

    @Test
    fun `a mode the app does not map sends no attribute`() {
        val plan = plan("scale to 80 percent", setOf("fit", "auto"))
        assertEquals("", plan.printScaling)
        assertTrue(plan.scalingNote.isEmpty())
    }
}
