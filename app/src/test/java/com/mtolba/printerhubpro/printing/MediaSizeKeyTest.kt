package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSizeKeyTest {

    @Test
    fun `ipp keywords, human names and millimetres agree`() {
        val a4 = listOf("A4", "a4", "iso_a4_210x297mm", "iso_a4", "210x297mm", "210 x 297", "297x210")
        a4.forEach { assertEquals("a4 <- $it", "a4", MediaSizeKey.canonical(it)) }

        val letter = listOf("Letter", "na_letter_8.5x11in", "8.5x11", "8.5 x 11 in", "215.9x279.4mm")
        letter.forEach { assertEquals("letter <- $it", "letter", MediaSizeKey.canonical(it)) }

        assertEquals("legal", MediaSizeKey.canonical("na_legal_8.5x14in"))
        assertEquals("a3", MediaSizeKey.canonical("iso_a3_297x420mm"))
        assertEquals("a5", MediaSizeKey.canonical("A5"))
    }

    @Test
    fun `the comparison that used to reject a good printer now matches`() {
        assertTrue(MediaSizeKey.sameSize("A4", "iso_a4_210x297mm"))
        assertTrue(MediaSizeKey.sameSize("A4", "A4 (210 x 297 mm)"))
        assertTrue(MediaSizeKey.sameSize("Letter", "na_letter_8.5x11in"))
        assertTrue(MediaSizeKey.sameSize("A4", "Tray 1: A4"))
    }

    @Test
    fun `different sizes are still different`() {
        assertFalse(MediaSizeKey.sameSize("A4", "iso_a3_297x420mm"))
        assertFalse(MediaSizeKey.sameSize("Letter", "na_legal_8.5x14in"))
        assertFalse(MediaSizeKey.sameSize("A4", "A5"))
    }

    @Test
    fun `unknown text never claims a mismatch`() {
        assertNull(MediaSizeKey.canonical("درج علوي"))
        assertNull(MediaSizeKey.canonical(null))
        assertNull(MediaSizeKey.canonical(""))
        assertFalse(MediaSizeKey.sameSize("A4", "درج علوي"))
    }
}
