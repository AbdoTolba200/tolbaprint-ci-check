package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.printing.SourceFormatPolicy.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceFormatPolicyTest {
    @Test fun `supported formats`() {
        assertEquals(Status.PRINTABLE, SourceFormatPolicy.classify("a.pdf", "application/pdf").status)
        assertEquals(Status.PRINTABLE, SourceFormatPolicy.classify("noext", "application/pdf").status)
        assertEquals(Status.PRINTABLE, SourceFormatPolicy.classify("p.png", "image/png").status)
        assertEquals(Status.PRINTABLE, SourceFormatPolicy.classify("p.webp", "").status)
        val txt = SourceFormatPolicy.classify("n.txt", "text/plain")
        assertEquals(Status.PRINTABLE_TEXT_ONLY, txt.status)
        assertTrue(txt.note.isNotEmpty())
        val docx = SourceFormatPolicy.classify("r.docx", "")
        assertEquals(Status.PRINTABLE_TEXT_ONLY, docx.status)
        assertTrue(docx.note.isNotEmpty())
    }

    @Test fun `unsupported formats are named`() {
        assertEquals(Status.UNSUPPORTED, SourceFormatPolicy.classify("x.xlsx", "").status)
        assertTrue(SourceFormatPolicy.classify("x.xlsx", "").label.contains("XLSX"))
        assertTrue(SourceFormatPolicy.classify("old.doc", "").label.contains("DOC"))
        assertTrue(SourceFormatPolicy.classify("pic.heic", "image/heic").label.contains("HEIC"))
        assertTrue(SourceFormatPolicy.classify("pic", "image/heic").label.contains("HEIC"))
        assertTrue(SourceFormatPolicy.classify("data.bin", "application/octet-stream").label.contains("BIN"))
        assertEquals(Status.UNSUPPORTED, SourceFormatPolicy.classify("", "").status)
        assertEquals(Status.UNSUPPORTED, SourceFormatPolicy.classify("", "application/octet-stream").status)
    }
}
