package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §8.41. Every expected value here is a literal: the text an Arabic file says, and the charset a
 * file of that shape really is. None of it is read back from TextDecoder.
 */
class TextDecodingTest {

    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    private val arabic = "\u0645\u0631\u062d\u0628\u0627" // مرحبا

    @Test
    fun `a UTF-8 file with a BOM is read as UTF-8 and the BOM is dropped`() {
        val raw = bytes(0xEF, 0xBB, 0xBF) + arabic.toByteArray(Charsets.UTF_8)
        val decoded = TextDecoder.decode(raw)
        assertEquals(arabic, decoded.text)
        assertEquals("UTF-8", decoded.charset)
        assertTrue(decoded.hadBom)
        assertEquals("", decoded.note)
    }

    @Test
    fun `a UTF-16LE file with a BOM is read as UTF-16LE`() {
        val raw = bytes(0xFF, 0xFE) + arabic.toByteArray(Charsets.UTF_16LE)
        val decoded = TextDecoder.decode(raw)
        assertEquals(arabic, decoded.text)
        assertEquals("UTF-16LE", decoded.charset)
        assertTrue(decoded.hadBom)
    }

    @Test
    fun `a UTF-16BE file with a BOM is read as UTF-16BE`() {
        val raw = bytes(0xFE, 0xFF) + arabic.toByteArray(Charsets.UTF_16BE)
        val decoded = TextDecoder.decode(raw)
        assertEquals(arabic, decoded.text)
        assertEquals("UTF-16BE", decoded.charset)
        assertTrue(decoded.hadBom)
    }

    @Test
    fun `an Arabic Windows file is read as windows-1256 and says so`() {
        // مرحبا written by an Arabic Windows machine: 0xE3 0xD1 0xCD 0xC8 0xC7.
        val decoded = TextDecoder.decode(bytes(0xE3, 0xD1, 0xCD, 0xC8, 0xC7))
        assertEquals(arabic, decoded.text)
        assertEquals("windows-1256", decoded.charset)
        assertFalse(decoded.hadBom)
        assertTrue(decoded.note.contains("Windows-1256"))
    }

    @Test
    fun `a Latin-1 file keeps its accented letters and says the charset was guessed`() {
        val raw = "caf\u00e9".toByteArray(Charsets.ISO_8859_1)
        val decoded = TextDecoder.decode(raw)
        assertEquals("caf\u00e9", decoded.text)
        assertEquals("ISO-8859-1", decoded.charset)
        assertTrue(decoded.note.isNotBlank())
    }

    @Test
    fun `plain ASCII is read as UTF-8 with nothing to report`() {
        val decoded = TextDecoder.decode("Total: 12 pages\n".toByteArray(Charsets.US_ASCII))
        assertEquals("Total: 12 pages\n", decoded.text)
        assertEquals("UTF-8", decoded.charset)
        assertEquals(0, decoded.substituted)
        assertEquals("", decoded.note)
    }
}
