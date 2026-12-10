package com.mtolba.printerhubpro.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 50.79: the stored theme is a value with three states, not a boolean.
 *
 * What this proves: the words the screen sends are the words that are stored and read back, the third
 * value survives, and an absent stored value falls back to the old boolean instead of silently
 * choosing light. It does not prove the store round-trip - Row50_79ThemeModeStoreTest does that - and
 * it does not prove the screen shows the choice.
 */
class ThemeModeSettingTest {
    @Test
    fun `the third value is stored as itself and read back as itself`() {
        assertEquals(ThemeModeSetting.SYSTEM, ThemeModeSetting.normalized("system"))
        assertEquals(ThemeModeSetting.SYSTEM, ThemeModeSetting.stored("system", darkMode = false))
        // The old boolean cannot override a stored mode: the mode is the choice now.
        assertEquals(ThemeModeSetting.SYSTEM, ThemeModeSetting.stored("system", darkMode = true))
    }

    @Test
    fun `light and dark keep their own words`() {
        assertEquals(ThemeModeSetting.LIGHT, ThemeModeSetting.normalized("light"))
        assertEquals(ThemeModeSetting.DARK, ThemeModeSetting.normalized("dark"))
        assertEquals(ThemeModeSetting.DARK, ThemeModeSetting.stored("dark", darkMode = false))
    }

    @Test
    fun `a stored file written before this existed is read from its boolean`() {
        assertEquals(ThemeModeSetting.DARK, ThemeModeSetting.stored(null, darkMode = true))
        assertEquals(ThemeModeSetting.LIGHT, ThemeModeSetting.stored("", darkMode = false))
    }

    @Test
    fun `a value this build does not know reads as light rather than as a mode nobody chose`() {
        assertEquals(ThemeModeSetting.LIGHT, ThemeModeSetting.normalized("purple"))
        assertEquals(ThemeModeSetting.LIGHT, ThemeModeSetting.stored("purple", darkMode = true))
    }

    @Test
    fun `the boolean mirror is dark only for dark`() {
        assertTrue(ThemeModeSetting.isDark(ThemeModeSetting.DARK))
        assertFalse(ThemeModeSetting.isDark(ThemeModeSetting.SYSTEM))
        assertFalse(ThemeModeSetting.isDark(ThemeModeSetting.LIGHT))
    }
}
