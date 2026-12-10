package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PrintQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec 32/34: what a checkpoint may claim about a job's needs, and what it may not. */
class PrintJobNeedsBuilderTest {

    @Test fun `a setup that chose nothing records unknown rather than defaults`() {
        val recorded = PrintJobNeedsBuilder.record(PrintSetupState())

        assertNull("pages nobody counted", recorded.pages)
        assertNull("AUTO is not a colour claim", recorded.colorContent)
        assertNull("UNKNOWN size is not A4", recorded.mediaSize)
        assertNull("UNKNOWN quality is not normal", recorded.quality)
        assertNull("\"Auto\" media is not plain paper", recorded.mediaType)
        assertNull("no selection", recorded.selectedPages)
        assertEquals("the copies the payload sends", 1, recorded.copies)
        assertFalse("AUTO asks for no duplex", recorded.wantsDuplex!!)
    }

    @Test fun `a chosen paper size is recorded in the form the engine compares with`() {
        val recorded = PrintJobNeedsBuilder.record(PrintSetupState(paperSize = PaperSize.A4))

        assertEquals("a4", recorded.mediaSize)
        // The engine compares a stored size against what a printer reports, in whatever spelling.
        assertTrue(MediaSizeKey.sameSize(recorded.mediaSize, "iso_a4_210x297mm"))
        assertTrue(MediaSizeKey.sameSize(recorded.mediaSize, "A4"))
    }

    @Test fun `colour is recorded only when the user chose it`() {
        assertEquals(true, PrintJobNeedsBuilder.record(PrintSetupState(colorMode = ColorMode.COLOR)).colorContent)
        assertEquals(false, PrintJobNeedsBuilder.record(PrintSetupState(colorMode = ColorMode.MONO)).colorContent)
        assertNull(PrintJobNeedsBuilder.record(PrintSetupState(colorMode = ColorMode.AUTO)).colorContent)
    }

    @Test fun `duplex is recorded as the requirement, not as the printer's capability`() {
        assertEquals(true, PrintJobNeedsBuilder.record(PrintSetupState(duplexMode = DuplexMode.DUPLEX_LONG)).wantsDuplex)
        assertEquals(true, PrintJobNeedsBuilder.record(PrintSetupState(duplexMode = DuplexMode.DUPLEX_SHORT)).wantsDuplex)
        assertEquals(false, PrintJobNeedsBuilder.record(PrintSetupState(duplexMode = DuplexMode.SIMPLEX)).wantsDuplex)
        assertEquals(false, PrintJobNeedsBuilder.record(PrintSetupState(duplexMode = DuplexMode.AUTO)).wantsDuplex)
    }

    @Test fun `pages come from the document and a selection is a count`() {
        val selected = PrintJobNeedsBuilder.record(
            PrintSetupState(pageSelection = PageSelectionState(totalPages = 10, selectedPages = setOf(1, 2, 3)))
        )
        assertEquals(10, selected.pages)
        assertEquals(3, selected.selectedPages)

        val unselected = PrintJobNeedsBuilder.record(
            PrintSetupState(pageSelection = PageSelectionState(totalPages = 10))
        )
        assertEquals(10, unselected.pages)
        assertNull("the whole document is not a selection", unselected.selectedPages)
    }

    @Test fun `a preview count stands in before a page selection exists`() {
        val recorded = PrintJobNeedsBuilder.record(
            PrintSetupState(documentPreview = DocumentPreviewState(totalPages = 4))
        )
        assertEquals(4, recorded.pages)
    }

    @Test fun `a chosen quality and media type are recorded as tokens`() {
        val recorded = PrintJobNeedsBuilder.record(
            PrintSetupState(quality = PrintQuality.HIGH, mediaType = "Glossy")
        )
        assertEquals("high", recorded.quality)
        assertEquals("Glossy", recorded.mediaType)
    }

    @Test fun `the record becomes the needs the planner takes, field for field`() {
        val recorded = PrintJobNeedsBuilder.record(
            PrintSetupState(
                copies = 3,
                paperSize = PaperSize.A4,
                quality = PrintQuality.NORMAL,
                colorMode = ColorMode.COLOR,
                duplexMode = DuplexMode.DUPLEX_LONG,
                mediaType = "Glossy",
                pageSelection = PageSelectionState(totalPages = 10, selectedPages = setOf(2, 4))
            )
        )

        assertEquals(
            JobNeeds(
                pages = 10,
                copies = 3,
                colorContent = true,
                wantsDuplex = true,
                mediaSize = "a4",
                mediaType = "Glossy",
                quality = "normal",
                selectedPages = 2,
                // The record holds the orientation that was SENT, and toJobNeeds carries it: the
                // setup's default is PORTRAIT, so a user who never touched it sends portrait. This
                // line was missing while the conversion dropped the field; the record always had it.
                orientation = "portrait"
            ),
            recorded.toJobNeeds()
        )
    }

    @Test fun `the finishing a decision was made with is recorded and reaches the planner`() {
        val recorded = RecordedJobNeeds.from(
            JobNeeds(pages = 4, copies = 2, wantsDuplex = false, finishing = "staple")
        )
        assertEquals("staple", recorded.finishing)
        assertEquals("staple", recorded.toJobNeeds()!!.finishing)
    }

    @Test fun `a job that asked for no finishing records none and never an empty constraint`() {
        assertNull(RecordedJobNeeds.from(JobNeeds(pages = 4, copies = 1, wantsDuplex = false)).finishing)
        assertNull(RecordedJobNeeds(pages = 4, copies = 1, wantsDuplex = false).toJobNeeds()!!.finishing)
    }

    @Test fun `only finishings the capability vocabulary knows become a constraint`() {
        assertEquals("staple", PrintJobNeedsBuilder.finishingToken("Stapling"))
        assertEquals("punch", PrintJobNeedsBuilder.finishingToken("hole punch"))
        assertEquals("saddle-stitch", PrintJobNeedsBuilder.finishingToken("saddle_stitch"))
        assertEquals("booklet", PrintJobNeedsBuilder.finishingToken("booklet-maker"))
        assertNull("blank asks for nothing", PrintJobNeedsBuilder.finishingToken("  "))
        assertNull("\"none\" asks for nothing", PrintJobNeedsBuilder.finishingToken("none"))
        assertNull("an unknown word is not a constraint", PrintJobNeedsBuilder.finishingToken("emboss"))
    }

    @Test fun `a chosen finishing is recorded from the setup, from the payload and from the needs`() {
        val setup = PrintSetupState(finishing = "staple", copies = 2)

        assertEquals("the setup's finishing", "staple", PrintJobNeedsBuilder.record(setup).finishing)

        val payload = setup.payload("trace-1")
        assertEquals("the setup's finishing travels with the payload", "staple", payload.finishing)
        assertEquals(
            "the payload's finishing is recorded with the job",
            "staple",
            PrintJobNeedsBuilder.record(payload, 4, 4).finishing
        )
        assertEquals(
            "and the needs the send path decides with carry it",
            "staple",
            PrintJobNeedsBuilder.needsOf(payload).finishing
        )
    }

    @Test fun `a job with no finishing records none, from the setup or the payload`() {
        val setup = PrintSetupState()

        assertNull("blank is nobody asked", PrintJobNeedsBuilder.record(setup).finishing)

        val payload = setup.payload("trace-2")
        assertNull("nothing travels", payload.finishing)
        assertNull("nothing is recorded", PrintJobNeedsBuilder.record(payload, 4, 4).finishing)
        assertNull("and the needs ask for nothing", PrintJobNeedsBuilder.needsOf(payload).finishing)
    }

    @Test fun `the payload's finishing survives the record a checkpoint stores`() {
        val payload = PrintSetupState(finishing = "punch").payload("trace-3")

        // A checkpoint stores the record, so the record is what has to carry it: a job that resumed
        // without its finishing prints a different document from the one that was approved.
        val recorded = RecordedJobNeeds.from(PrintJobNeedsBuilder.record(payload, 3, 3))
        assertEquals("punch", recorded.finishing)
        assertEquals("punch", recorded.toJobNeeds()!!.finishing)
    }

    @Test fun `a record that never determined copies or sides cannot become needs`() {
        assertNull("no copies: never one by default", RecordedJobNeeds(pages = 5, wantsDuplex = false).toJobNeeds())
        assertNull("no sides: never simplex by default", RecordedJobNeeds(pages = 5, copies = 2).toJobNeeds())
        assertEquals(2, RecordedJobNeeds(pages = 5, copies = 2, wantsDuplex = false).toJobNeeds()!!.copies)
    }
}
