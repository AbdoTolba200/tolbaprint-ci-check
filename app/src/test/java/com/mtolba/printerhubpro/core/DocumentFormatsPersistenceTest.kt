package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Spec 8 honesty: document-format-supported is requested by the Rust engine but
 * was previously dropped by the merge. It must be persisted verbatim so the UI
 * can warn BEFORE printing that a printer rejects the chosen file format.
 */
@RunWith(RobolectricTestRunner::class)
class DocumentFormatsPersistenceTest {

    private fun attr(name: String, value: String) =
        RustNetBridge.IppAttribute(group = "printer", name = name, value = value, valueTag = "mimeMediaType")

    @Test
    fun `document formats are extracted verbatim and deduplicated`() {
        val formats = TruthfulStateEngine.documentFormatsFromIppAttributes(
            listOf(
                attr("document-format-supported", "application/pdf"),
                attr("document-format-supported", "image/jpeg"),
                attr("document-format-supported", "application/pdf"),
                attr("copies-supported", "1-99"),
                attr("document-format-supported", "  ")
            )
        )
        assertEquals(listOf("application/pdf", "image/jpeg"), formats)
    }

    @Test
    fun `missing attribute yields empty and never a fabricated default`() {
        assertTrue(
            TruthfulStateEngine.documentFormatsFromIppAttributes(
                listOf(attr("copies-supported", "1-10"))
            ).isEmpty()
        )
        assertTrue(TruthfulStateEngine.documentFormatsFromIppAttributes(null).isEmpty())
    }
}
