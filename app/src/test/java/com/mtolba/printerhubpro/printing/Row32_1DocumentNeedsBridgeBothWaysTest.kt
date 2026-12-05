package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 32.1: the DocumentNeeds -> JobNeeds bridge, proven in both directions.
 *
 * The forward test walks every field of [DocumentNeeds] and names the [JobNeeds] field it must land
 * on, so a new field on either side shows up here as a missing assertion rather than as a silent
 * default. The reverse tests walk back and check that the bridge says what it could not carry
 * instead of dropping it quietly.
 */
class Row32_1DocumentNeedsBridgeBothWaysTest {

    private fun needs(
        paperSizes: List<String> = listOf("iso_a4_210x297mm"),
        colourPages: Int? = 0,
        duplexRelevant: Boolean = false,
        pagesUnknown: Boolean = false
    ) = DocumentNeeds(paperSizes, colourPages, duplexRelevant, pagesUnknown)

    // ---- forward: every DocumentNeeds field lands somewhere named -----------------------------

    @Test fun `every document needs field lands on its own job needs field`() {
        val job = DocumentNeedsBridge.toJobNeeds(
            needs(paperSizes = listOf("iso_a4_210x297mm"), colourPages = 3, duplexRelevant = true)
        )
        // paperSizes -> pageSizes, and -> mediaSize when there is exactly one size.
        assertEquals(listOf("iso_a4_210x297mm"), job.pageSizes)
        assertEquals("iso_a4_210x297mm", job.mediaSize)
        // colourPages -> colorContent, as "has colour", not as a page count.
        assertEquals(true, job.colorContent)
        // duplexRelevant -> wantsDuplex.
        assertTrue(job.wantsDuplex)
        // pagesUnknown = false -> pages is left exactly as the base had it, not invented.
        assertNull(job.pages)
    }

    @Test fun `a mixed paper list leaves the media size unset rather than picking one`() {
        val job = DocumentNeedsBridge.toJobNeeds(
            needs(paperSizes = listOf("iso_a4_210x297mm", "na_letter_8.5x11in"))
        )
        assertEquals(listOf("iso_a4_210x297mm", "na_letter_8.5x11in"), job.pageSizes)
        assertNull("two sizes is not a tray choice; the printer default has to win", job.mediaSize)
    }

    @Test fun `a null colour count stays null and never turns into no colour`() {
        val job = DocumentNeedsBridge.toJobNeeds(needs(colourPages = null))
        assertNull(job.colorContent)
    }

    @Test fun `zero colour pages is the only thing that says no colour`() {
        assertEquals(false, DocumentNeedsBridge.toJobNeeds(needs(colourPages = 0)).colorContent)
    }

    @Test fun `an unknown page count beats a count the base already carried`() {
        val job = DocumentNeedsBridge.toJobNeeds(needs(pagesUnknown = true), JobNeeds(pages = 12))
        assertNull("the file could not give a count, so a count must not survive", job.pages)
    }

    @Test fun `a known page count leaves the base count alone`() {
        val job = DocumentNeedsBridge.toJobNeeds(needs(pagesUnknown = false), JobNeeds(pages = 12))
        assertEquals(12, job.pages)
    }

    @Test fun `document duplex overrides the base instead of merging with it`() {
        val job = DocumentNeedsBridge.toJobNeeds(
            needs(duplexRelevant = false),
            JobNeeds(wantsDuplex = true)
        )
        assertFalse("duplex relevance is a document fact, it does not merge", job.wantsDuplex)
    }

    // ---- reverse: back the other way, with the losses named -----------------------------------

    @Test fun `a page count DocumentNeeds cannot carry comes back as unknown, not as known`() {
        val original = needs(paperSizes = listOf("iso_a4_210x297mm"), duplexRelevant = true)
        val back = DocumentNeedsBridge.toDocumentNeeds(DocumentNeedsBridge.toJobNeeds(original))

        assertEquals(original.paperSizes, back.needs.paperSizes)
        assertEquals(original.duplexRelevant, back.needs.duplexRelevant)
        // DocumentNeeds has no page-count field, so a document whose pages are known but whose count
        // was never carried reaches the reverse bridge as pages == null, and null there means unknown.
        // Unknown is the honest answer: "pages known" would invent a count this direction never had.
        // The forward direction is what keeps a count: pagesUnknown = false leaves base.pages alone.
        assertTrue(back.needs.pagesUnknown)
        assertEquals(original.colourPages, back.needs.colourPages)
    }

    @Test fun `a single media size comes back as the paper list when no page list was given`() {
        val back = DocumentNeedsBridge.toDocumentNeeds(JobNeeds(mediaSize = "iso_a4_210x297mm"))
        assertEquals(listOf("iso_a4_210x297mm"), back.needs.paperSizes)
    }

    @Test fun `no colour comes back as an exact zero`() {
        val back = DocumentNeedsBridge.toDocumentNeeds(JobNeeds(colorContent = false))
        assertEquals(0, back.needs.colourPages)
        assertFalse("a false count is exact, nothing about it is lost", "colourPageCount" in back.lostFromJobNeeds)
    }

    @Test fun `a colour job whose count was never stated comes back unknown and says so`() {
        val back = DocumentNeedsBridge.toDocumentNeeds(JobNeeds(colorContent = true))
        assertNull("a boolean cannot become a count, and a made-up one is worse than none", back.needs.colourPages)
        assertTrue(
            "the missing count has to be reported, not swallowed",
            "colourPageCount" in back.lostFromJobNeeds
        )
    }

    @Test fun `an unstated colour comes back unstated with nothing to report`() {
        val back = DocumentNeedsBridge.toDocumentNeeds(JobNeeds(colorContent = null))
        assertNull(back.needs.colourPages)
        assertFalse("nothing was known, so nothing was lost", "colourPageCount" in back.lostFromJobNeeds)
    }

    @Test fun `every job needs field with no document needs home is named as lost`() {
        val back = DocumentNeedsBridge.toDocumentNeeds(
            JobNeeds(
                pages = 4, copies = 2, quality = "high", selectedPages = 4, collate = true,
                orientation = "landscape", mediaType = "stationery", mediaWeightGsm = 80,
                finishing = "staple", minDpi = 600, flipEdge = "long", fileType = "pdf",
                marginsMm = 10, scaling = "fit", scalingPercent = 90
            )
        )
        val expected = listOf(
            "copies", "mediaType", "quality", "selectedPages", "collate", "orientation",
            "mediaWeightGsm", "finishing", "minDpi", "flipEdge", "fileType", "pageOrientations",
            "marginsMm", "scaling", "scalingPercent"
        )
        assertEquals(
            "every field the round trip cannot carry has to be listed by name",
            expected.toSet(),
            back.lostFromJobNeeds.toSet()
        )
        // And the values really are gone from the needs, which is why they had to be named.
        assertTrue("no page list and no media size leaves paper unconstrained", back.needs.paperSizes.isEmpty())
    }

    @Test fun `the lost list is a value the caller can print, not a side effect`() {
        val a = DocumentNeedsBridge.toDocumentNeeds(JobNeeds(quality = "high"))
        val b = DocumentNeedsBridge.toDocumentNeeds(JobNeeds(quality = "low"))
        assertEquals(a.lostFromJobNeeds, b.lostFromJobNeeds)
        assertTrue(DocumentNeedsBridge.NOT_CARRIED_BY_DOCUMENT_NEEDS.all { it in a.lostFromJobNeeds })
    }
}
