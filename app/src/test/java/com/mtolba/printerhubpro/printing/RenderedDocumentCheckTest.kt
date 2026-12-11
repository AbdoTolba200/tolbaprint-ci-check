package com.mtolba.printerhubpro.printing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The render check the page-range filter asks before it hands back a file.
 *
 * The filter renders each selected page of a source into a new PDF and reports how many pages it copied. A person
 * who asks for five pages and gets four has spent paper and lost a page, and until now nothing compared the two
 * numbers. [RenderedDocumentCheck] reads the file that was just written and answers with the same check and the
 * same policy the send roads use, so a short render refuses in one place and with one sentence.
 *
 * These tests drive the check with hand-built PDFs: what they prove is the reading and the decision. They do not
 * prove what Android's own PdfDocument writes, because no JVM has it - a device run is the only place that
 * question can be answered, and the caller's own order is checked by the last test here.
 *
 * The mutation that must make the first test red: deleting the comparison inside [RenderedDocumentCheck] (or
 * turning it into "the file exists"), which is the state this road was in before.
 */
class RenderedDocumentCheckTest {

    /** A PDF whose page objects carry `/MediaBox [0 0 w h]`, built here so the test needs no device. */
    private fun pdf(vararg sizesPt: String): ByteArray {
        val objects = ArrayList<String>()
        objects.add("<< /Type /Catalog /Pages 2 0 R >>")
        val kids = sizesPt.indices.joinToString(" ") { "${3 + it} 0 R" }
        objects.add("<< /Type /Pages /Count ${sizesPt.size} /Kids [$kids] >>")
        sizesPt.forEach { size ->
            objects.add("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $size] >>")
        }
        val out = StringBuilder("%PDF-1.7\n")
        val offsets = IntArray(objects.size)
        objects.forEachIndexed { index, body ->
            offsets[index] = out.length
            out.append("${index + 1} 0 obj\n$body\nendobj\n")
        }
        val xref = out.length
        out.append("xref\n0 ${objects.size + 1}\n")
        out.append("0000000000 65535 f \n")
        objects.indices.forEach { index ->
            out.append(String.format("%010d %05d n \n", offsets[index], 0))
        }
        out.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun rendered(vararg sizesPt: String): File {
        val temp = File.createTempFile("rendered_", ".pdf")
        temp.writeBytes(pdf(*sizesPt))
        temp.deleteOnExit()
        return temp
    }

    @Test
    fun `a render holding fewer pages than it copied is caught`() {
        // Five pages asked for, four written: the loss this check exists for.
        val check = RenderedDocumentCheck.of(rendered("595 842", "595 842", "595 842", "595 842"), 5)

        assertTrue("expected PagesMissing, got $check", check is DocumentIdentity.Check.PagesMissing)
        check as DocumentIdentity.Check.PagesMissing
        assertEquals(4, check.found)
        assertEquals(5, check.expected)
        val decision = DocumentSendPolicy.decide(check)
        assertTrue("a short render must refuse, got $decision", decision is DocumentSendPolicy.Decision.Refuse)
        assertEquals(
            DocumentSendPolicy.CODE_PAGES_MISSING,
            (decision as DocumentSendPolicy.Decision.Refuse).code
        )
        assertEquals(
            "the refusal must read as the policy's own sentence",
            DocumentSendPolicy.sentence(check),
            DocumentSendPolicy.sentence(DocumentIdentity.Check.PagesMissing(4, 5))
        )
    }

    @Test
    fun `a render holding the pages it copied is not refused`() {
        val check = RenderedDocumentCheck.of(rendered("595 842", "595 842"), 2)

        assertTrue("expected Match, got $check", check is DocumentIdentity.Check.Match)
        assertTrue(DocumentSendPolicy.decide(check) is DocumentSendPolicy.Decision.Proceed)
    }

    @Test
    fun `a render this reader cannot read warns and never passes`() {
        val temp = File.createTempFile("rendered_bad_", ".pdf")
        temp.writeBytes("this is not a document".toByteArray(Charsets.UTF_8))
        temp.deleteOnExit()

        val check = RenderedDocumentCheck.of(temp, 2)

        assertTrue("expected Unreadable, got $check", check is DocumentIdentity.Check.Unreadable)
        assertEquals(
            DocumentIdentity.UNREADABLE_NOT_A_PDF,
            (check as DocumentIdentity.Check.Unreadable).reason
        )
        assertFalse(
            "an unreadable render must not read as an all-clear",
            DocumentSendPolicy.decide(check) is DocumentSendPolicy.Decision.Proceed
        )
        assertFalse(
            "an unreadable render is not a page that went missing",
            DocumentSendPolicy.decide(check) is DocumentSendPolicy.Decision.Refuse
        )
    }

    @Test
    fun `a file that is not there is unreadable, not a match`() {
        val missing = File(File(System.getProperty("java.io.tmpdir") ?: "/tmp"), "rendered_absent_${System.nanoTime()}.pdf")
        val check = RenderedDocumentCheck.of(missing, 3)

        assertTrue("expected Unreadable, got $check", check is DocumentIdentity.Check.Unreadable)
    }

    @Test
    fun `the filter asks the question before it hands the file back`() {
        // An order guard, not a behaviour witness: PdfRenderer and PdfDocument are device classes, so this road
        // cannot be driven in a JVM (see the header). What it catches is the check being moved below the return,
        // where the caller would already have the file.
        val source = listOf(
            "app/src/main/java/com/mtolba/printerhubpro/util/PrintDocumentHelper.kt",
            "src/main/java/com/mtolba/printerhubpro/util/PrintDocumentHelper.kt",
        ).map(::File).firstOrNull { it.isFile }
        assertTrue("order guard must find PrintDocumentHelper", source != null)
        val text = source!!.readText()
        val check = text.indexOf("RenderedDocumentCheck.of(output")
        val refusal = text.indexOf("is DocumentSendPolicy.Decision.Refuse -> throw PrintRefused")
        val handBack = text.indexOf("return PreparedPrintFile(", check)
        assertTrue("the render check is gone from the page-range filter", check >= 0)
        assertTrue("the refusal is gone from the page-range filter", refusal >= 0)
        assertTrue("the filter no longer hands the rendered file back", handBack >= 0)
        assertTrue("the check must run before the file is handed back", check < handBack)
        assertTrue("the refusal must run before the file is handed back", refusal < handBack)
    }
}
