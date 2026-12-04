package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rows 8.14 and 8.41 on the production classes (DocumentTypeRouter, SourceFormatPolicy, TextDecoder). */
class Row8ProductionPathTest {
    private val jpegHead = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 'J'.code.toByte(), 'F'.code.toByte())

    @Test
    fun aJpegIsRecognisedAndPrintableFromItsBytesAloneWhateverItIsNamed() {
        val plan = DocumentTypeRouter.plan("scan.bin", "", jpegHead)
        assertEquals(DocumentTypeRouter.Kind.IMAGE, plan.kind)
        assertEquals(SourceFormatPolicy.Status.PRINTABLE, SourceFormatPolicy.classify("scan.bin", "", jpegHead).status)
        assertEquals(SourceFormatPolicy.Status.PRINTABLE, SourceFormatPolicy.classify("a.jpeg", "image/jpeg").status)
    }

    @Test
    fun textEncodingBomIsStrippedAndUtf8ArabicNeedsNoNote() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "مرحبا".toByteArray(Charsets.UTF_8)
        val d = TextDecoder.decode(bom)
        assertEquals("مرحبا", d.text)
        assertTrue(d.hadBom)
        val plain = TextDecoder.decode("مرحبا".toByteArray(Charsets.UTF_8))
        assertEquals("UTF-8", plain.charset)
        assertEquals("", plain.note)
    }

    @Test
    fun legacyArabicIsReadAsWindows1256ButTheUserIsToldItWasAGuess() {
        val d = TextDecoder.decode("مرحبا".toByteArray(charset("windows-1256")))
        assertEquals("windows-1256", d.charset)
        assertEquals("مرحبا", d.text)
        assertFalse(d.note.isBlank())
    }

    @Test
    fun utf16WithBomIsDecoded() {
        val b = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "علي".toByteArray(Charsets.UTF_16LE)
        val d = TextDecoder.decode(b)
        assertEquals("UTF-16LE", d.charset)
        assertEquals("علي", d.text)
    }
}
