package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 31.7: an IPP-only printer's own marker levels reach the snapshot, per colour, with the printer's
 * cartridge names and types.
 *
 * Reach: PrinterRepository.persistIppMarkerSupplies stores what Get-Printer-Attributes answered (called from
 * resolveIppCopiesSupport, next to the layout facts), PrintDecisionInputs.snapshot reads it back through
 * IppMarkerSupplies.stored when inkLevelsJson holds no level, and PrintSupplyForecast/PaperSelectionGuard read
 * the snapshot's supplies by channel.
 *
 * What this does NOT cover: the network read itself. No real printer was touched; the attributes below are a
 * hand-written answer in the shape RustNetBridge.ippGetPrinterAttributes returns.
 */
@RunWith(RobolectricTestRunner::class) // real org.json for capabilitiesJson
@Config(sdk = [34])
class Row31_7IppMarkerSuppliesTest {

    private fun answer(levels: String, colors: String, names: String, types: String) = listOf(
        "marker-levels" to levels,
        "marker-colors" to colors,
        "marker-names" to names,
        "marker-types" to types
    )

    private val colourAnswer = answer(
        levels = "80,2,60,55",
        colors = "#000000,#00FFFF,#FF00FF,#FFFF00",
        names = "Black Cartridge HP 26A,Cyan Cartridge HP 27A,Magenta Cartridge HP 27A,Yellow Cartridge HP 27A",
        types = "toner,toner,toner,toner"
    )

    /** Mutation that must make it fail: delete the marker-levels branch of IppMarkerSupplies.from. */
    @Test
    fun everyColourChannelIsReadSeparatelyWithItsOwnLevelAndName() {
        val supplies = IppMarkerSupplies.from(colourAnswer)
        assertNotNull(supplies)
        val list = supplies.orEmpty()
        assertEquals(4, list.size)
        assertEquals(listOf("K", "C", "M", "Y"), list.map { it.channel })
        assertEquals(listOf(80, 2, 60, 55), list.map { it.levelPercent })
        assertTrue(list.all { it.kind == SupplyKind.TONER })
        assertEquals("Cyan Cartridge HP 27A", list.first { it.channel == "C" }.name)
        assertTrue(list.all { it.source == "IPP_GET_PRINTER_ATTRIBUTES" })
    }

    /**
     * IPP's own "no value" answers: -1 unknown and -2 no value. They are not levels, so the channel is dropped
     * rather than shown as 0% or 100%. Mutation that must make it fail: clamp instead of skipping.
     */
    @Test
    fun anUnknownOrNoValueMarkerIsNotALevel() {
        val supplies = IppMarkerSupplies.from(
            answer(
                levels = "80,-1,-2,55",
                colors = "#000000,#00FFFF,#FF00FF,#FFFF00",
                names = "Black,Cyan,Magenta,Yellow",
                types = "toner,toner,toner,toner"
            )
        ).orEmpty()
        assertEquals(listOf("K", "Y"), supplies.map { it.channel })
        assertEquals(listOf(80, 55), supplies.map { it.levelPercent })
    }

    /** A printer that named no marker-types did not say "ink", so the kind stays OTHER. */
    @Test
    fun anUnnamedMarkerTypeIsNotInk() {
        val supplies = IppMarkerSupplies.from(
            answer(levels = "40", colors = "none", names = "Waste Toner Bottle", types = "")
        ).orEmpty()
        assertEquals(1, supplies.size)
        assertEquals(SupplyKind.OTHER, supplies[0].kind)
        // "none" is not a channel name, so the printer's own name is used instead of a made-up colour letter.
        assertEquals("Waste Toner Bottle", supplies[0].channel)
        assertEquals(SupplyKind.DRUM, IppMarkerSupplies.from(answer("40", "none", "Drum", "drum")).orEmpty()[0].kind)
        assertEquals(SupplyKind.WASTE_TONER, IppMarkerSupplies.from(answer("40", "none", "Waste", "waste-toner")).orEmpty()[0].kind)
    }

    /** No marker-levels at all is "not reported" (null), never an empty report. */
    @Test
    fun aPrinterThatNamedNoMarkersGivesNull() {
        assertNull(IppMarkerSupplies.from(emptyList()))
        assertNull(IppMarkerSupplies.from(listOf("marker-colors" to "#000000")))
        assertNull(IppMarkerSupplies.withMarkers("{}", null, 1L))
        assertNull(IppMarkerSupplies.stored(""))
        assertNull(IppMarkerSupplies.stored("""{"ippCopiesSupported":true}"""))
    }

    /**
     * The whole path the app uses: what was stored comes back out of the snapshot as supplies, and a printer
     * that also reports over SNMP keeps the SNMP levels.
     *
     * Mutation that must make it fail: in PrintDecisionInputs.readSupplies, drop the IppMarkerSupplies.stored
     * fallback, or read the IPP markers before inkLevelsJson.
     */
    @Test
    fun theStoredMarkerAnswerBecomesTheSnapshotSuppliesOnlyWhenNothingElseReported() {
        val stored = IppMarkerSupplies.withMarkers("""{"ippCopiesSupported":true}""", IppMarkerSupplies.from(colourAnswer), 1_700_000_000_000L)
        assertNotNull(stored)
        val json = stored ?: ""
        // The layout facts already in the blob survive the write.
        assertTrue(json.contains("ippCopiesSupported"))

        val ippOnly = PrintDecisionInputs.snapshot(
            PrinterDevice(name = "p", ip = "10.0.0.2", capabilitiesJson = json)
        )
        assertEquals(listOf("K", "C", "M", "Y"), ippOnly.supplies.map { it.channel })
        assertEquals(2, ippOnly.supplies.first { it.channel == "C" }.levelPercent)
        assertEquals("Black Cartridge HP 26A", ippOnly.supplies.first { it.channel == "K" }.name)

        // SNMP reported a level: it wins, and the older IPP answer does not overwrite it.
        val both = PrintDecisionInputs.snapshot(
            PrinterDevice(
                name = "p",
                ip = "10.0.0.2",
                inkLevelsJson = """{"channels":[{"channel":"K","kind":"toner","level":42,"source":"SNMP"}]}""",
                capabilitiesJson = json
            )
        )
        assertEquals(1, both.supplies.size)
        assertEquals(42, both.supplies[0].levelPercent)
        assertEquals("SNMP", both.supplies[0].source)
    }
}
