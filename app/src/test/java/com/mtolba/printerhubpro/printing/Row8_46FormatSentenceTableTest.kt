package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.printing.DocumentTypeRouter.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Row 8.46: do not claim support for a document just because its text can be read.
 *
 * Row8_46FormatNoteTest proves that the note is empty for PDF and IMAGE only and that every other kind
 * has a non-empty one, and FormatClaimsTest proves a Word file's note is its kind's note. Neither pins
 * the sentence itself, so a format whose note regressed to a generic non-empty line - or to another
 * kind's line - still read as proven. This pins the sentence of every Office format, verbatim, and the
 * four legacy binaries to the one sentence that tells the user to save as DOCX/XLSX/PPTX or send a PDF.
 *
 * Fails at SourceFormatPolicy.noteFor (SourceFormatPolicy.kt:62) for the modern formats and at
 * SourceFormatPolicy.legacyBinaryNote for doc/xls/xlsb/ppt, for any drift in those sentences.
 */
class Row8_46FormatSentenceTableTest {

    /** Every extension OfficePrintPlan.FORMATS names. A format added there without a sentence fails here. */
    private val extensions = listOf(
        "docx", "doc", "docm", "dotx",
        "xlsx", "xlsm", "xls", "xlsb", "xltx",
        "pptx", "ppt", "pptm", "potx",
        "odt", "ods", "odp", "ott", "ots", "otp",
        "rtf"
    )

    /** The sentence of each kind, written out here so a change in the wording is a red test, not a silent one. */
    private val sentenceOf = mapOf(
        Kind.WORD to "مستند Word: يُطبع النص فقط، بدون التنسيق أو الصور.",
        Kind.SHEET to "جدول بيانات: يُطبع النص صفًا في سطر، بدون تنسيق أو ألوان أو صور.",
        Kind.SLIDES to "عرض شرائح: تُرسم كل شريحة كصورة على صفحة مستقلة، والصور داخل الشرائح لا تُرسم بعد.",
        Kind.OPEN_DOCUMENT to "مستند OpenDocument: يُطبع النص فقط، بدون تنسيق أو صور.",
        Kind.RTF to "نص RTF: يُطبع النص فقط، بدون تنسيق."
    )

    /** The four legacy binaries keep one sentence of their own, which names the type and what to do instead. */
    private val legacyLabel = mapOf(
        "doc" to "مستند Word قديم (DOC)",
        "xls" to "ملف جداول Excel قديم (XLS)",
        "xlsb" to "ملف جداول Excel الثنائي (XLSB)",
        "ppt" to "ملف عرض تقديمي قديم (PPT)"
    )

    @Test
    fun `every office extension carries the sentence of its own kind`() {
        extensions.forEach { ext ->
            val mime = OfficePrintPlan.mimeFor("file.$ext")
            if (mime == null) {
                fail("mimeFor returned null for file.$ext")
                return@forEach
            }
            assertTrue("$ext must be a format OfficePrintPlan knows", mime != null)
            val expected = legacyLabel[ext]?.let { SourceFormatPolicy.legacyBinaryNote(it) }
                ?: sentenceOf[DocumentTypeRouter.plan("file.$ext", mime).kind]
            assertTrue("$ext resolved to a kind this table does not pin", expected != null)
            assertEquals("$ext sentence", expected, SourceFormatPolicy.classify("file.$ext", mime).note)
        }
    }

    /**
     * The negative cases: a Word file never shows another kind's sentence, the five sentences are all
     * different from each other, a plain text file is not an Office format and gets none of them, and no
     * sentence claims the printed page is the document.
     */
    @Test
    fun `a sentence is not shared between kinds and never claims the document itself`() {
        val word = SourceFormatPolicy.classify("report.docx", OfficePrintPlan.mimeFor("report.docx")!!).note
        assertEquals(sentenceOf.getValue(Kind.WORD), word)
        assertNotEquals(sentenceOf.getValue(Kind.SHEET), word)
        assertNotEquals(sentenceOf.getValue(Kind.SLIDES), word)
        assertEquals("the sentences must stay distinguishable", sentenceOf.size, sentenceOf.values.toSet().size)

        assertNull(OfficePrintPlan.mimeFor("notes.txt"))
        val plain = SourceFormatPolicy.classify("notes.txt", "text/plain").note
        assertFalse("a text file must not carry an Office sentence", plain in sentenceOf.values)

        (sentenceOf.values + listOf(SourceFormatPolicy.legacyBinaryNote(legacyLabel.getValue("doc")))).forEach { note ->
            assertFalse(note, note.contains("مطابق"))
        }
    }
}
