package com.mtolba.printerhubpro.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * U-1 (spec §7): preset JSON (de)serialization for the DataStore
 * `printer_presets_<printerId>` key. Runs under Robolectric because the store's
 * JSON round-trip uses org.json (stubbed "not mocked" on the bare JVM); the
 * DataStore-backed save/apply roundtrip is covered by PrinterRepositoryOpsTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrinterPresetStoreJsonTest {

    private val fullPreset = PrinterPreset(
        name = "ملون سريع",
        protocol = "IPP",
        paperSource = "AUTO",
        copies = 2,
        orientation = "PORTRAIT",
        paperSize = "A4",
        quality = "NORMAL",
        colorMode = "COLOR",
        duplexMode = "SIMPLEX",
        mediaType = "Plain"
    )

    @Test
    fun `json roundtrip preserves every preset field`() {
        val json = PrinterPresetStore.presetsToJson(listOf(fullPreset))
        val restored = PrinterPresetStore.presetsFromJson(json.toString())
        assertEquals(listOf(fullPreset), restored)
    }

    @Test
    fun `minimal preset survives the roundtrip with blank optional fields`() {
        val minimal = PrinterPreset(name = "أبيض وأسود", copies = 1)
        val restored = PrinterPresetStore.presetsFromJson(PrinterPresetStore.presetsToJson(listOf(minimal)).toString())
        assertEquals(listOf(minimal), restored)
    }

    @Test
    fun `corrupt json yields empty list instead of crashing`() {
        assertTrue(PrinterPresetStore.presetsFromJson(null).isEmpty())
        assertTrue(PrinterPresetStore.presetsFromJson("").isEmpty())
        assertTrue(PrinterPresetStore.presetsFromJson("not json").isEmpty())
        assertTrue(PrinterPresetStore.presetsFromJson("{\"name\":\"wrong shape\"}").isEmpty())
    }

    @Test
    fun `blank-name rows are skipped`() {
        val json = PrinterPresetStore.presetsToJson(listOf(PrinterPreset(name = ""), fullPreset))
        val restored = PrinterPresetStore.presetsFromJson(json.toString())
        assertEquals(listOf(fullPreset), restored)
    }

    @Test
    fun `stored array is bounded per printer`() {
        val many = (1..60).map { PrinterPreset(name = "p$it") }
        val restored = PrinterPresetStore.presetsFromJson(PrinterPresetStore.presetsToJson(many).toString())
        assertEquals(PrinterPresetStore.MAX_PRESETS_PER_PRINTER, restored.size)
    }
}
