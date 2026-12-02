package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §8.42. Expected families and notes are written here as the confirm sheet would read them. */
class TextPageFontTest {

    @Test
    fun `no request means the default font with nothing to report`() {
        val resolved = TextPageFont.resolve(null)
        assertEquals(TextFontFamily.SANS, resolved.family)
        assertEquals("", resolved.note)
        assertFalse(resolved.changed)
    }

    @Test
    fun `a supported family is used as asked`() {
        assertEquals(TextFontFamily.SERIF, TextPageFont.resolve("serif").family)
        assertEquals(TextFontFamily.MONO, TextPageFont.resolve("MONO").family)
    }

    @Test
    fun `a family that cannot draw Arabic is replaced and the reason is in Arabic`() {
        val resolved = TextPageFont.resolve("cursive")
        assertEquals(TextFontFamily.SANS, resolved.family)
        assertTrue(resolved.note.contains("العربية"))
    }

    @Test
    fun `an unknown family is replaced and the note names it`() {
        val resolved = TextPageFont.resolve("Comic Sans")
        assertEquals(TextFontFamily.SANS, resolved.family)
        assertTrue(resolved.note.contains("Comic Sans"))
    }

    @Test
    fun `every offered choice keeps Arabic`() {
        assertTrue(TextPageFont.choices().isNotEmpty())
        assertTrue(TextPageFont.choices().all { it.coversArabic })
        assertFalse(TextPageFont.choices().contains(TextFontFamily.CURSIVE))
    }

    @Test
    fun `blank text is treated as no request`() {
        assertEquals(TextFontFamily.SANS, TextPageFont.resolve("   ").family)
    }
}
