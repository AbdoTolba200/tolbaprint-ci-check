package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.13-6.18: the tray list must be built from the report the app actually stores.
 *
 * The only writer of `PrinterDevice.capabilitiesJson` that carries tray data is
 * TruthfulStateEngine.capabilitySnapshot, which writes
 *     put("trays", JSONArray(merged.capabilities.trays))     // TruthfulStateEngine.kt:78
 * - the key "trays", the media-source keywords the printer reported (merge.rs
 * `values_of(.., "media-source-supported")`), as strings. PaperSourceCatalog read
 * CapabilityTrayParser.inputTrays -> json.optJSONArray("inputTrays") (CapabilityTrayParser.kt:35),
 * an array of tray objects that no production writer produces, so the reported list was always empty
 * and the picker always fell back to the four-value stored list. Rows 6.15, 6.16 and 6.18 could not be
 * reached on any printer.
 *
 * This test feeds the shape the app really stores. It failed before the reader was fixed; it passes now
 * because the reader and the writer agree on one key and one shape.
 */
class PaperSourceReportedTraysTest {

    /** Exactly what TruthfulStateEngine writes for a printer that reported three trays and a roll. */
    private val storedByTheApp = """
        {"trays":["tray-1","tray-2","tray-3","roll-1"],
         "paperSizes":["A4"],
         "mediaTypes":["stationery"],
         "capabilityTruth":"REPORTED"}
    """.trimIndent()

    @Test
    fun `the trays the printer reported are the trays the picker offers`() {
        val choices = PaperSourceCatalog.choices(storedByTheApp, "TRAY1,TRAY2")
        val kinds = choices.map { it.kind }
        assertTrue("a reported third tray must be offered, got $kinds", kinds.contains("tray-3"))
        assertTrue("a reported roll must be offered, got $kinds", kinds.any { it.startsWith("roll") })
        assertEquals("tray-3", choices.first { it.kind == "tray-3" }.wire)
        // The registry's roll names are roll-1 .. roll-10; the bare word "roll" is deprecated.
        assertEquals("roll-1", choices.first { it.kind == "roll" }.wire)
    }

    @Test
    fun `a printer whose only feed is a manual feed is offered that feed`() {
        val choices = PaperSourceCatalog.choices("""{"trays":["manual"]}""", "TRAY1")
        assertEquals(
            "the stored four-value list must not stand in for a report the app already holds",
            listOf("", "manual"),
            choices.map { it.wire }
        )
        assertEquals("manual", choices.first { it.kind == "manual" }.wire)
    }
}
