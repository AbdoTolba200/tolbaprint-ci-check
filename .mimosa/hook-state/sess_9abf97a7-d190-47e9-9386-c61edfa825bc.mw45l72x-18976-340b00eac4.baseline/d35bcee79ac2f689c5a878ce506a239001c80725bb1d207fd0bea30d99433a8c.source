package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Unit tests for DocxTextExtractor: builds minimal in-memory DOCX zip containers
 * (no fixture files) and verifies text extraction, paragraph counting, failure
 * honesty and isDocx detection.
 */
class DocxTextExtractorTest {

    private fun buildDocx(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun documentXml(body: String): String {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
            "<w:body>$body</w:body></w:document>"
    }

    @Test
    fun extractsTextWithParagraphsTabsBreaksAndEntities() {
        val xml = documentXml(
            "<w:p><w:r><w:t>أهلاً بالعالم</w:t></w:r></w:p>" +
                "<w:p><w:pPr><w:tabs><w:tab w:val=\"clear\" w:pos=\"720\"/></w:tabs></w:pPr></w:p>" +
                "<w:p><w:r><w:t>Line</w:t><w:tab/><w:t>with tab</w:t></w:r></w:p>" +
                "<w:p><w:r><w:t xml:space=\"preserve\">Escaped &amp; &lt;tag&gt;</w:t><w:br/><w:t>after break</w:t></w:r></w:p>"
        )
        val result = DocxTextExtractor.extractText(
            buildDocx("word/document.xml" to xml, "[Content_Types].xml" to "<Types/>")
        )
        assertTrue(result.reason, result.success)
        assertEquals(4, result.paragraphs)
        assertEquals(
            "أهلاً بالعالم\n\nLine\twith tab\nEscaped & <tag>\nafter break",
            result.text
        )
    }

    @Test
    fun countsSelfClosingEmptyParagraphAndHonorsNamespaceTolerance() {
        // <w:p/> self-closing paragraph plus prefixed and unprefixed text elements.
        val xml = "<w:document><w:body>" +
            "<w:p/>" +
            "<w:p><w:r><t>plain local name</w:t></w:r></w:p>" +
            "</w:body></w:document>"
        val result = DocxTextExtractor.extractText(buildDocx("word/document.xml" to xml))
        assertTrue(result.success)
        assertEquals(2, result.paragraphs)
        // The empty first paragraph stays as a faithful leading blank line.
        assertEquals("\nplain local name", result.text)
    }

    @Test
    fun reportsFailureForCorruptZipInsteadOfThrowing() {
        val result = DocxTextExtractor.extractText("this is definitely not a zip file".toByteArray())
        assertFalse(result.success)
        assertEquals("", result.text)
        assertEquals(0, result.paragraphs)
        assertTrue(result.reason.isNotBlank())
    }

    @Test
    fun reportsFailureWhenDocumentXmlMissing() {
        val result = DocxTextExtractor.extractText(
            buildDocx("[Content_Types].xml" to "<Types/>", "word/other.xml" to "<x/>")
        )
        assertFalse(result.success)
        assertTrue(result.reason.contains("word/document.xml"))
    }

    @Test
    fun reportsFailureForEmptyFile() {
        val result = DocxTextExtractor.extractText(ByteArray(0))
        assertFalse(result.success)
        assertTrue(result.reason.isNotBlank())
    }

    @Test
    fun reportsFailureWhenDocumentHasNoPrintableText() {
        val xml = documentXml("<w:p><w:r><w:drawing><wp:inline/></w:drawing></w:r></w:p>")
        val result = DocxTextExtractor.extractText(buildDocx("word/document.xml" to xml))
        assertFalse(result.success)
        assertEquals("", result.text)
    }

    @Test
    fun isDocxDetectsExtensionAndMime() {
        assertTrue(DocxTextExtractor.isDocx("Report.DOCX", null))
        assertTrue(DocxTextExtractor.isDocx("report.docx", "application/pdf"))
        assertTrue(
            DocxTextExtractor.isDocx(
                "no-extension",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            )
        )
        assertFalse(DocxTextExtractor.isDocx("report.pdf", null))
        assertFalse(DocxTextExtractor.isDocx("legacy.doc", null))
        assertFalse(DocxTextExtractor.isDocx("notes.txt", "text/plain"))
        assertFalse(DocxTextExtractor.isDocx("  ", null))
    }
}
