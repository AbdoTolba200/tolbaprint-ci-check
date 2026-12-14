package com.mtolba.printerhubpro.document

import com.mtolba.printerhubpro.printing.DocumentTypeRouter
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 8.55: the sentence the confirm screen shows about a deck follows the conversion, and never the other way round.
 *
 * Before this row the note said "لا تُرسم الشرائح كصور" for every deck, because nothing could draw them: SlidePdfWriter
 * existed and no caller reached it. Now the print path converts first and hands the result here, so the note is the
 * thing being made true rather than a claim made instead of doing it.
 *
 * A deck that could not be converted keeps the old sentence and gains the reason, in the app's words. The refusal code
 * is a code: it is asserted absent, because a screen that shows it is showing a raw identifier.
 */
class Row8OfficeReadNotesDrawnSlidesTest {

    private fun zip(vararg e: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            e.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
        }
        return out.toByteArray()
    }

    private val twoSlides = zip(
        "ppt/presentation.xml" to """<p:presentation><p:sldIdLst><p:sldId id="256" r:id="rId1"/><p:sldId id="257" r:id="rId2"/></p:sldIdLst></p:presentation>""",
        "ppt/_rels/presentation.xml.rels" to """<Relationships><Relationship Id="rId1" Target="slides/slide1.xml"/><Relationship Id="rId2" Target="slides/slide2.xml"/></Relationships>""",
        "ppt/slides/slide1.xml" to """<p:sld><a:t>A</a:t></p:sld>""",
        "ppt/slides/slide2.xml" to """<p:sld><a:t>B</a:t></p:sld>"""
    )

    // Result.gaps is one list per page. This test's cases name gaps on the pages it builds, so a flat
    // list here becomes one page's gaps - the shape the writer produces, not a flat list the writer
    // never emits.
    private fun converted(pages: Int, gaps: List<String> = emptyList()) =
        SlidePdfWriter.Result(
            ok = true,
            file = null,
            pages = pages,
            gaps = if (gaps.isEmpty()) emptyList() else listOf(gaps),
            code = "OK"
        )

    private fun refused(code: String) =
        SlidePdfWriter.Result(ok = false, file = null, pages = 0, gaps = emptyList(), code = code)

    @Test
    fun aDeckThatBecamePagesIsNoLongerSaidToBeUndrawn() {
        val notes = OfficeReadNotes.forKind(DocumentTypeRouter.Kind.SLIDES, twoSlides, converted(2))
        assertEquals(1, notes.size)
        assertFalse(
            "a deck that was converted must not still say its slides are not drawn: " + notes[0],
            notes[0].contains("لا تُرسم الشرائح كصور")
        )
        assertTrue(notes[0].contains("تُطبع كصور"))
        assertTrue(notes[0].contains("2"))
        // Row 8.37.m: the pictures are drawn by the renderer now, so the clause that said they were not is gone.
        assertFalse(
            "a converted deck's pictures are drawn; the note must not still say they are not: " + notes[0],
            notes[0].contains("لا تُرسم بعد")
        )
    }

    @Test
    fun aPictureTheRendererCouldNotPlaceIsNamedBySlide() {
        val notes = OfficeReadNotes.forKind(
            DocumentTypeRouter.Kind.SLIDES,
            twoSlides,
            converted(2, gaps = listOf("slide 2: no relationship", "slide 1: media missing", "slide 1: unreadable"))
        )

        assertEquals(1, notes.size)
        // The picture that could not be placed is on the page's absence, not silently gone: the slides are named,
        // once each, in order.
        assertTrue("the note must name the slides missing a picture: " + notes[0], notes[0].contains("الشرائح: 1، 2"))
        assertFalse("a writer's reason is a code-level phrase, not a sentence", notes[0].contains("relationship"))
    }

    @Test
    fun aGapWithoutAReadableSlideNumberIsStillReported() {
        val notes = OfficeReadNotes.forKind(
            DocumentTypeRouter.Kind.SLIDES,
            twoSlides,
            converted(2, gaps = listOf("picture could not be placed"))
        )

        assertTrue("an unnumbered gap must not vanish: " + notes[0], notes[0].contains("لم تُرسم بعض الصور"))
    }

    @Test
    fun aDeckThatCouldNotBeConvertedStillSaysSoAndSaysWhy() {
        val notes = OfficeReadNotes.forKind(DocumentTypeRouter.Kind.SLIDES, twoSlides, refused("SLIDE_PARSE_FAILED"))
        assertEquals(1, notes.size)
        assertTrue(notes[0].contains("لا تُرسم الشرائح كصور"))
        assertTrue("the note must say the conversion failed, not only that the slides are text", notes[0].contains("تعذّر"))
        assertFalse("a refusal code is not a sentence", notes[0].contains("SLIDE_PARSE_FAILED"))
    }

    @Test
    fun withNoConversionTheNoteIsWhatItAlwaysWas() {
        val notes = OfficeReadNotes.forKind(DocumentTypeRouter.Kind.SLIDES, twoSlides)
        assertEquals(1, notes.size)
        assertTrue(notes[0].contains("لا تُرسم الشرائح كصور"))
        assertFalse(notes[0].contains("تعذّر"))
    }
}
