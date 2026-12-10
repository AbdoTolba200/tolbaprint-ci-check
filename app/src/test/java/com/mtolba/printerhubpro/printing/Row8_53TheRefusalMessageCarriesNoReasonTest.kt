package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Row 8.53, the half the codes test leaves open: the refusal's MESSAGE must not carry the extractor's
 * own sentence.
 *
 * Row8_53ExtractorRefusalCodesTest pins that the reason crosses as a code in noteParams["why"]. It does
 * not pin what the message says, and until this patch the message still spliced that reason - Arabic
 * prose, sometimes with a caught exception's text inside it - into the middle of the plan's sentence.
 * A screen in another language can translate a sentence it was given, and cannot translate the middle
 * of one.
 *
 * The witness is sameness: two different extraction failures of the same file type must produce the
 * same message and different codes. If the reason is spliced in again, the two messages stop being
 * equal and this test goes red, which is the mutation that must break it.
 */
class Row8_53TheRefusalMessageCarriesNoReasonTest {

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

    private fun refusal(name: String, bytes: ByteArray): OfficePrintPlan.Plan.Refused {
        val p = OfficePrintPlan.prepare(
            name = name,
            bytes = bytes,
            protocol = PrinterProtocol.IPP,
            isNetwork = true,
            advertised = emptyList(),
            policy = OfficePrintPlan.FallbackPolicy.ASK,
            textApproved = true
        )
        assertTrue("expected a refusal for $name, got $p", p is OfficePrintPlan.Plan.Refused)
        return p as OfficePrintPlan.Plan.Refused
    }

    @Test
    fun row8_53TwoDifferentFailuresGiveTheSameMessageAndDifferentCodes() {
        // Same file type, two different reasons: an empty file, and a container that opens without the
        // part the text lives in.
        val empty = refusal("letter.docx", ByteArray(0))
        val container = refusal("letter.docx", zip(mapOf("other.xml" to "<x/>")))

        assertEquals(ExtractFailureCodes.EMPTY_FILE, empty.noteParams["why"])
        assertEquals(ExtractFailureCodes.DOCX_NO_DOCUMENT_XML, container.noteParams["why"])
        assertNotEquals(
            "the two failures must be told apart by the code, or this test proves nothing",
            empty.noteParams["why"],
            container.noteParams["why"]
        )

        // The message is the plan's own fallback and nothing else: identical for both, because nothing
        // from the extractor is spliced into it.
        assertEquals(
            "the extractor's reason is back in the message",
            empty.message,
            container.message
        )
    }

    @Test
    fun row8_53TheMessageCarriesNoExceptionText() {
        // The old splice could carry a caught exception's message inside the sentence. No refusal may
        // carry a colon-joined detail after the plan's own sentence: the fallback ends where it ends.
        val container = refusal("letter.docx", zip(mapOf("other.xml" to "<x/>")))
        assertFalse(
            "the message carries a detail spliced after the plan's sentence: ${container.message}",
            container.message.contains(':') && container.message.contains("word/document.xml")
        )
        assertFalse(
            "the message carries the extractor's own wording: ${container.message}",
            container.message.contains("لا يحتوي")
        )
    }
}
