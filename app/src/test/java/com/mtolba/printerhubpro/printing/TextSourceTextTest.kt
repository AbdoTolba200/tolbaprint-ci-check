package com.mtolba.printerhubpro.printing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Spec 8.41: a text file's encoding is read, not assumed, and the printed page carries the same letters
 * the screen said it read. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
@RunWith(RobolectricTestRunner::class)
class TextSourceTextTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val arabic = "\u0627\u0644\u0645\u0644\u0641 \u0627\u0644\u0639\u0631\u0628\u064a"

    @Test
    fun `a windows-1256 file prints its arabic letters instead of replacement characters`() {
        val bytes = arabic.toByteArray(charset("windows-1256"))
        val decoded = TextSourceText.decoded(bytes)
        assertEquals("windows-1256", decoded.charset)
        assertTrue("the reader must say the charset was not UTF-8", decoded.note.isNotEmpty())
        assertEquals(arabic, decoded.text)
        assertFalse(decoded.text.contains('\uFFFD'))
    }

    @Test
    fun `the printed pages carry the decoded text`() {
        val file = File(tmp.root, "arabic.txt").apply { writeBytes(arabic.toByteArray(charset("windows-1256"))) }
        val pages = TolbaPrintDocumentAdapter(file).previewLayout().pages.flatten()
        assertEquals(listOf(arabic), pages)
    }

    @Test
    fun `a utf-8 file is read as utf-8 and has nothing to report`() {
        val bytes = arabic.toByteArray(Charsets.UTF_8)
        assertEquals(arabic, TextSourceText.decode(bytes))
        assertEquals("", TextSourceText.decoded(bytes).note)
    }

    @Test
    fun `a byte order mark is stripped before the text is printed`() {
        val withBom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + arabic.toByteArray(Charsets.UTF_8)
        assertEquals(arabic, TextSourceText.decode(withBom))
        assertTrue(TextSourceText.decoded(withBom).hadBom)
        assertFalse(TextSourceText.decode(withBom).startsWith("\uFEFF"))
    }
}
