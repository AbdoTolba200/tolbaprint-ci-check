package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.NamedPresetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Status: written, not compiled, not run. */
class PrintPresetsPayloadTest {
    private fun support(duplex: String = "", quality: String = "", media: String = "", sizes: String = "", cmax: Int? = null) =
        PrintPresetsPayload.supportFrom(sizes, quality, "", duplex, "", media, "", null, cmax)

    @Suppress("UNCHECKED_CAST")
    private fun entry(m: Map<String, Any?>, kind: NamedPresetKind) =
        (m["presets"] as List<Map<String, Any?>>).first { it["kind"] == kind.name }

    @Test fun `printer that reported nothing gives applicable null and no violations`() {
        val m = PrintPresetsPayload.presets(support(), null)
        assertEquals(false, m["capabilitiesKnown"]); assertNull(m["capabilityStamp"])
        assertEquals(5, (m["presets"] as List<*>).size)
        for (kind in NamedPresetKind.values().filter { it != NamedPresetKind.CUSTOM }) {
            val e = entry(m, kind)
            assertNull(e["applicable"]); assertEquals(emptyList<Any>(), e["violations"])
        }
    }

    @Test fun `the six kinds exist and custom appears only when saved`() {
        assertEquals(
            listOf("NORMAL_DOCUMENTS", "DRAFT_ECONOMY", "HIGH_QUALITY", "PHOTO_PRINTING", "DUPLEX_PRINTING"),
            (PrintPresetsPayload.presets(support(), null)["presets"] as List<Map<String, Any?>>).map { it["kind"] }
        )
        assertEquals(false, PrintPresetsPayload.presets(support(), null)["customPresetAvailable"])
    }

    @Test fun `a setting the printer does not list is reported not applicable, never adjusted`() {
        val m = PrintPresetsPayload.presets(support(duplex = "one-sided", quality = "NORMAL,DRAFT", media = "plain"), "stamp")
        assertEquals(false, entry(m, NamedPresetKind.DUPLEX_PRINTING)["applicable"])
        assertTrue((entry(m, NamedPresetKind.DUPLEX_PRINTING)["notApplicableFields"] as List<*>).contains("duplex"))
        assertEquals(false, entry(m, NamedPresetKind.HIGH_QUALITY)["applicable"])
        assertEquals(false, entry(m, NamedPresetKind.PHOTO_PRINTING)["applicable"])
        assertEquals("stamp", m["capabilityStamp"])
        assertEquals("LONG_EDGE", (entry(m, NamedPresetKind.DUPLEX_PRINTING)["settings"] as Map<*, *>)["duplex"])
    }

    @Test fun `validation reports unknown printer and no limits as ok null`() {
        val a = PrintPresetsPayload.validation(PrintPresetsPayload.CheckState.NO_LIMITS_REPORTED, emptyList())
        assertEquals(false, a["checked"]); assertNull(a["ok"]); assertEquals(emptyList<String>(), a["checkedFields"])
        val b = PrintPresetsPayload.validation(PrintPresetsPayload.CheckState.PRINTER_UNKNOWN, emptyList())
        assertEquals(false, b["printerKnown"]); assertNull(b["ok"])
    }

    @Test fun `checked with no violations is ok true and names only the three checked fields`() {
        val m = PrintPresetsPayload.validation(PrintPresetsPayload.CheckState.CHECKED, emptyList())
        assertEquals(true, m["ok"]); assertEquals(listOf("copies", "pagesPerSheet", "collate"), m["checkedFields"])
        assertTrue((m["notCheckedFields"] as List<*>).contains("duplex"))
        val bad = PrintPresetsPayload.validation(PrintPresetsPayload.CheckState.CHECKED, listOf("copies" to "r"))
        assertEquals(false, bad["ok"])
    }
}
