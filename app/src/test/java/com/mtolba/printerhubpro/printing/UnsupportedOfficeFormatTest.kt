package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UnsupportedOfficeFormatTest {

    @Test
    fun `xlsx and pptx and legacy office formats are detected`() {
        assertNotNull(UnsupportedOfficeFormat.parse("report.xlsx"))
        assertNotNull(UnsupportedOfficeFormat.parse("My Presentation.PPTX"))
        assertNotNull(UnsupportedOfficeFormat.parse("budget.xls"))
        assertNotNull(UnsupportedOfficeFormat.parse("slides.ppt"))
        assertNotNull(UnsupportedOfficeFormat.parse("notes.odt"))
        assertNotNull(UnsupportedOfficeFormat.parse("sheet.ods"))
        assertNotNull(UnsupportedOfficeFormat.parse("deck.odp"))
        assertNotNull(UnsupportedOfficeFormat.parse("summary.rtf"))
    }

    @Test
    fun `supported formats are not refused`() {
        assertNull(UnsupportedOfficeFormat.parse("doc.pdf"))
        assertNull(UnsupportedOfficeFormat.parse("photo.jpg"))
        assertNull(UnsupportedOfficeFormat.parse("photo.png"))
        assertNull(UnsupportedOfficeFormat.parse("notes.txt"))
        assertNull(UnsupportedOfficeFormat.parse("letter.docx"))
    }

    @Test
    fun `files without extension or unknown extension pass through`() {
        assertNull(UnsupportedOfficeFormat.parse("README"))
        assertNull(UnsupportedOfficeFormat.parse("archive.zarg"))
        assertNull(UnsupportedOfficeFormat.parse(""))
        assertNull(UnsupportedOfficeFormat.parse("   "))
    }

    @Test
    fun `arabic labels explain the format`() {
        val format = UnsupportedOfficeFormat.parse("q3.xlsx")!!
        assertEquals("ملف جداول Excel (XLSX)", format.arabicLabel)
        val legacy = UnsupportedOfficeFormat.parse("old.ppt")!!
        assertEquals("ملف عرض تقديمي قديم (PPT)", legacy.arabicLabel)
    }
}
