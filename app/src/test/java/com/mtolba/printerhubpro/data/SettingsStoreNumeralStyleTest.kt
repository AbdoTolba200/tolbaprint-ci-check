package com.mtolba.printerhubpro.data

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsStoreNumeralStyleTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun clean() = runBlocking { SettingsStore(context).saveNumeralStyle(null) }

    @Test fun `a style never chosen reads as null`() = runBlocking {
        assertNull(SettingsStore(context).numeralStyleOnce())
    }

    @Test fun `a saved style is read back by a second store object, so it is persisted and not held in memory`() = runBlocking {
        SettingsStore(context).saveNumeralStyle("arabicIndic")
        assertEquals("arabicIndic", SettingsStore(context).numeralStyleOnce())
        SettingsStore(context).saveNumeralStyle("western")
        assertEquals("western", SettingsStore(context).numeralStyleOnce())
    }

    @Test fun `saving null clears the choice`() = runBlocking {
        SettingsStore(context).saveNumeralStyle("western")
        SettingsStore(context).saveNumeralStyle(null)
        assertNull(SettingsStore(context).numeralStyleOnce())
    }

    @Test fun `an unknown style is refused and the stored choice is unchanged`() = runBlocking {
        SettingsStore(context).saveNumeralStyle("western")
        try {
            SettingsStore(context).saveNumeralStyle("hindi")
            fail("unknown style must be refused")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals("western", SettingsStore(context).numeralStyleOnce())
    }
}
