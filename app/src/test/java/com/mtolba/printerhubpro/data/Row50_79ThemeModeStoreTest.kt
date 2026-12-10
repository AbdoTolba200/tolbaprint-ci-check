package com.mtolba.printerhubpro.data

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 50.79: the third value is written to the store and read back by a second store object, which is
 * what "on the next launch" means - a value held only in memory would pass a single-object test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row50_79ThemeModeStoreTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun `follow the system is written and read back by a second store`() = runBlocking {
        SettingsStore(context).update {
            it.copy(themeMode = ThemeModeSetting.SYSTEM, darkMode = ThemeModeSetting.isDark(ThemeModeSetting.SYSTEM))
        }
        val reread = SettingsStore(context).settings.first()
        assertEquals(ThemeModeSetting.SYSTEM, reread.themeMode)
        // The mirror stays consistent: the shell that still reads the boolean sees light under system.
        assertFalse(reread.darkMode)
    }

    @Test
    fun `dark is written and read back as dark`() = runBlocking {
        SettingsStore(context).update {
            it.copy(themeMode = ThemeModeSetting.DARK, darkMode = ThemeModeSetting.isDark(ThemeModeSetting.DARK))
        }
        val reread = SettingsStore(context).settings.first()
        assertEquals(ThemeModeSetting.DARK, reread.themeMode)
        assertEquals(true, reread.darkMode)
    }

    @Test
    fun `a store written with only the old boolean reads as the mode that boolean means`() = runBlocking {
        // The shape a prefs file had before this change: no themeMode key at all.
        SettingsStore(context).update { it.copy(themeMode = "", darkMode = true) }
        val reread = SettingsStore(context).settings.first()
        assertEquals(ThemeModeSetting.DARK, reread.themeMode)
    }
}
