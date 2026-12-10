package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Row 8.56: a Word refusal names the format of the file it was actually given.
 *
 * The row's sentence: the refusal names the format of the file it was actually given, a .docm as a
 * macro-enabled Word document and a .dotx as a template, and the legacy-DOC sentence stays reachable only
 * for a .doc, which route() refuses before extraction.
 *
 * The defect: the Word reader's refusal sentence was written for a .doc and said "مستند Word قديم (DOC)"
 * whatever arrived. A macro-enabled .docm or a .dotx template whose text could not be read was told it was
 * an old DOC - a format the app never even tried to read for it, because route() refuses a .doc before
 * extraction starts. The screen half had the same fault: the WORD_TEXT_UNREADABLE clause said "a legacy
 * Word file cannot be read as text inside the app", and that clause is what a .docm and a .dotx reach.
 *
 * These tests drive [OfficePrintPlan.prepare], the entry point the send path and the screens both use, and
 * the reader directly for the one case the plan cannot reach. The mutation that must turn the first test
 * red: putting the single legacy sentence back in extractWord.
 */
class Row8_56WordRefusalNamesTheFormatTest {

    private fun zip(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, body) ->
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun plan(name: String, bytes: ByteArray): OfficePrintPlan.Plan =
        OfficePrintPlan.prepare(
            name = name,
            bytes = bytes,
            protocol = PrinterProtocol.IPP,
            isNetwork = true,
            advertised = emptyList(),
            policy = OfficePrintPlan.FallbackPolicy.ASK,
            textApproved = true
        )

    private fun refusal(name: String, bytes: ByteArray): OfficePrintPlan.Plan.Refused {
        val p = plan(name, bytes)
        assertTrue("expected a refusal for $name, got $p", p is OfficePrintPlan.Plan.Refused)
        return p as OfficePrintPlan.Plan.Refused
    }

    @Test
    fun row8_56AMacroEnabledDocumentIsNotToldItIsAnOldOne() {
        val r = refusal("form.docm", "this is not a Word package".toByteArray())
        assertEquals("NO_TEXT_IN_DOCM", r.reason)
        assertEquals(ExtractFailureCodes.WORD_TEXT_UNREADABLE, r.noteParams["why"])
        assertTrue("the format must be named as macro-enabled: ${r.message}", r.message.contains("ماكرو"))
        assertFalse("a .docm is not an old DOC: ${r.message}", r.message.contains("قديم"))
    }

    @Test
    fun row8_56ATemplateIsNamedAsATemplate() {
        val r = refusal("letter.dotx", "this is not a Word package".toByteArray())
        assertEquals("NO_TEXT_IN_DOTX", r.reason)
        assertEquals(ExtractFailureCodes.WORD_TEXT_UNREADABLE, r.noteParams["why"])
        assertTrue("a .dotx is a template, and the refusal must say so: ${r.message}", r.message.contains("قالب"))
        assertFalse("a .dotx is not an old DOC: ${r.message}", r.message.contains("قديم"))
    }

    @Test
    fun row8_56TheLegacyWordingStaysWithTheLegacyFile() {
        // A .doc never reaches the reader through the plan: route() refuses the format first, because the
        // app has no extractor for it. Asserted here, because that is what makes the legacy sentence
        // unreachable for a modern file rather than merely unused.
        val routed = refusal("old.doc", "not a compound file".toByteArray())
        assertEquals("NO_EXTRACTOR_FOR_DOC", routed.reason)
        assertFalse(
            "a .doc must be refused before extraction, not after it: ${routed.noteParams}",
            routed.noteParams.containsKey("why")
        )

        // The reader keeps the legacy sentence for a caller that hands it a .doc directly.
        val direct = DocumentTextExtractor.extract(
            DocumentTypeRouter.Kind.WORD,
            "not a compound file".toByteArray(),
            "old.doc"
        )
        assertFalse(direct.ok)
        assertEquals(ExtractFailureCodes.WORD_TEXT_UNREADABLE, direct.reasonCode)
        assertTrue("${direct.reason}", direct.reason.contains("قديم (DOC)"))

        // The same reader, handed a .docm, must not answer with that sentence.
        val docm = DocumentTextExtractor.extract(
            DocumentTypeRouter.Kind.WORD,
            "not a Word package".toByteArray(),
            "form.docm"
        )
        assertTrue("the format named must be the one given: ${docm.reason}", docm.reason.contains("DOCM"))
        assertFalse("a .docm is not an old DOC: ${docm.reason}", docm.reason.contains("قديم"))
    }

    @Test
    fun row8_56AControlAMacroEnabledDocumentWithTextStillPrints() {
        // The control: the same entry point and the same extension, a document that does have text. If the
        // naming above had been bought by refusing docm outright, this is what would notice.
        val bytes = zip(
            mapOf(
                "word/document.xml" to
                    "<w:document><w:body><w:p><w:r><w:t>Macro letter</w:t></w:r></w:p></w:body></w:document>"
            )
        )
        val p = plan("form.docm", bytes)
        assertTrue("a .docm with text must still print, got $p", p is OfficePrintPlan.Plan.Text)
        assertTrue((p as OfficePrintPlan.Plan.Text).text.contains("Macro letter"))
    }
}
