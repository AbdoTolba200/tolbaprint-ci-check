package com.mtolba.printerhubpro.document

import com.mtolba.printerhubpro.printing.DocumentTypeRouter
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Row8OfficeReadNotesTest {
    private fun zip(vararg e: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            e.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
        }
        return out.toByteArray()
    }

    @Test
    fun wordFontsAreListedAndNeverCalledPreserved() {
        val docx = zip("word/document.xml" to """<w:document><w:r><w:rPr><w:rFonts w:ascii="Cairo"/></w:rPr></w:r></w:document>""")
        val notes = OfficeReadNotes.forKind(DocumentTypeRouter.Kind.WORD, docx)
        assertEquals(1, notes.size)
        assertTrue(notes[0].contains("Cairo"))
        assertTrue(notes[0].contains("لا تحفظ الخطوط"))
    }

    @Test
    fun slideCountAndHiddenSlidesAreReported() {
        val pptx = zip(
            "ppt/presentation.xml" to """<p:presentation><p:sldIdLst><p:sldId id="256" r:id="rId1"/><p:sldId id="257" r:id="rId2"/></p:sldIdLst></p:presentation>""",
            "ppt/_rels/presentation.xml.rels" to """<Relationships><Relationship Id="rId1" Target="slides/slide1.xml"/><Relationship Id="rId2" Target="slides/slide2.xml"/></Relationships>""",
            "ppt/slides/slide1.xml" to """<p:sld><a:t>A</a:t></p:sld>""",
            "ppt/slides/slide2.xml" to """<p:sld show="0"><a:t>B</a:t></p:sld>"""
        )
        val notes = OfficeReadNotes.forKind(DocumentTypeRouter.Kind.SLIDES, pptx)
        assertEquals(1, notes.size)
        assertTrue(notes[0].contains("2") && notes[0].contains("1 مخفية"))
    }

    @Test
    fun brokenFilesAndOtherKindsGiveNoNoteAndNeverThrow() {
        assertTrue(OfficeReadNotes.forKind(DocumentTypeRouter.Kind.WORD, byteArrayOf(1, 2, 3)).isEmpty())
        assertTrue(OfficeReadNotes.forKind(DocumentTypeRouter.Kind.SLIDES, byteArrayOf(1, 2, 3)).isEmpty())
        assertTrue(OfficeReadNotes.forKind(DocumentTypeRouter.Kind.PDF, byteArrayOf(1)).isEmpty())
    }
}
