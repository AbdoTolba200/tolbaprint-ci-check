package com.mtolba.printerhubpro.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Spec 7.4: the capability stamp a preset was saved against survives the JSON round trip,
 * and a preset stored before the stamp existed reads back with no stamp, not a made up one.
 * Robolectric because org.json is stubbed on the bare JVM.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrinterPresetStampJsonTest {

    @Test
    fun `stamp round trips`() {
        val preset = PrinterPreset(name = "Draft", capabilityStamp = "sources=auto;sizes=a4;color=;duplex=")
        val restored = PrinterPresetStore.presetsFromJson(PrinterPresetStore.presetsToJson(listOf(preset)).toString())
        assertEquals("sources=auto;sizes=a4;color=;duplex=", restored.single().capabilityStamp)
    }

    @Test
    fun `a preset stored before stamps existed has an empty stamp`() {
        val legacy = """[{"name":"Old","protocol":"IPP","copies":2}]"""
        val restored = PrinterPresetStore.presetsFromJson(legacy)
        assertEquals("", restored.single().capabilityStamp)
        assertEquals(2, restored.single().copies)
    }
}
