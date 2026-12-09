package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.NamedPresetKind
import com.mtolba.printerhubpro.printing.JobSettingViolation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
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
        val bad = PrintPresetsPayload.validation(
            PrintPresetsPayload.CheckState.CHECKED,
            listOf(JobSettingViolation("copies", "COPIES_ABOVE_MAX", mapOf("max" to "5")))
        )
        assertEquals(false, bad["ok"])
        // 50.94: the key crosses alone and the values its sentence needs travel beside it, so the screen
        // can word it instead of showing a key or losing the limit.
        val violation = (bad["violations"] as List<*>).single() as Map<*, *>
        assertEquals("copies", violation["field"])
        assertEquals("COPIES_ABOVE_MAX", violation["reason"])
        assertEquals(mapOf("max" to "5"), violation["params"])
    }

    private fun stored(stamp: com.mtolba.printerhubpro.printing.PresetCapabilityCheck, copies: Int = 0, paper: String = "") =
        PrintPresetsPayload.StoredPresetView(
            "mine", "", "", copies, "", paper, "", "", "", "", stamp,
            ok = true, adjusted = false, adjustments = emptyList(), reasons = listOf("r"), error = ""
        )

    @Test fun `stored preset keeps blanks null and reports the real stamp check`() {
        val m = PrintPresetsPayload.presets(support(), null, stored = listOf(
            stored(com.mtolba.printerhubpro.printing.PresetCapabilityCheck.NOT_RECORDED), stored(com.mtolba.printerhubpro.printing.PresetCapabilityCheck.CHANGED, copies = 2, paper = "A4"), stored(com.mtolba.printerhubpro.printing.PresetCapabilityCheck.MATCHES)
        ))
        assertEquals(true, m["customPresetAvailable"])
        @Suppress("UNCHECKED_CAST") val list = m["storedPresets"] as List<Map<String, Any?>>
        assertNull(list[0]["stampCheck"]); assertEquals("CHANGED", list[1]["stampCheck"]); assertEquals("MATCHES", list[2]["stampCheck"])
        @Suppress("UNCHECKED_CAST") val s0 = list[0]["settings"] as Map<String, Any?>
        assertNull(s0["copies"]); assertNull(s0["paperSize"])
        @Suppress("UNCHECKED_CAST") val s1 = list[1]["settings"] as Map<String, Any?>
        assertEquals(2, s1["copies"]); assertEquals("A4", s1["paperSize"])
        assertEquals(listOf("r"), list[0]["reasons"]); assertNull(list[0]["error"])
    }

    @Test fun `no stored presets means none available`() {
        val m = PrintPresetsPayload.presets(support(), null)
        assertEquals(false, m["customPresetAvailable"]); assertEquals(emptyList<Any>(), m["storedPresets"])
    }

    @Test fun `job adjustments keep null, empty and a list apart`() {
        val none = PrintPresetsPayload.jobAdjustments("j1", null)
        assertEquals(false, none["recorded"]); assertNull(none["adjustments"])
        val empty = PrintPresetsPayload.jobAdjustments("j1", emptyList())
        assertEquals(true, empty["recorded"]); assertEquals(emptyList<Any>(), empty["adjustments"])
        val some = PrintPresetsPayload.jobAdjustments(
            "j2", listOf(com.mtolba.printerhubpro.printing.PresetAdjustment("duplexMode", "DUPLEX_LONG", "SIMPLEX", "why"))
        )
        assertEquals("j2", some["jobId"]); assertEquals(true, some["recorded"])
        assertEquals(listOf(mapOf("field" to "duplexMode", "from" to "DUPLEX_LONG", "to" to "SIMPLEX", "reason" to "why")), some["adjustments"])
    }
}
