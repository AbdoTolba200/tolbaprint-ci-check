package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 29.3: the printer's identity reaches the snapshot the decision engine reads.
 *
 * Reach: PrintDecisionInputs.snapshot is the one builder of PrinterSnapshot (PrintDecisionEngine.kt:739),
 * called at PrinterRepository.kt:487, :503, :679, :779 and FlutterFrontendActivity.kt:2522, and
 * PrintDecisionEngine prints the identity line into the plan record (PrintDecisionEngine.kt:666).
 *
 * What each test does NOT cover: that the stored fields came from the printer. It proves the mapping from
 * the stored device into the snapshot, which is the part that was missing (firmware was stored and never
 * read, accessories had no source at all).
 */
@RunWith(RobolectricTestRunner::class) // real org.json for capabilitiesJson
@Config(sdk = [34])
class Row29_3PrinterIdentityInTheSnapshotTest {

    /** Mutation that must make it fail: delete the `firmware = ...` line in PrintDecisionInputs.snapshot. */
    @Test
    fun theFirmwareThePrinterReportedIsCarriedIntoTheSnapshot() {
        val reported = PrintDecisionInputs.snapshot(
            PrinterDevice(name = "p", ip = "10.0.0.2", firmwareVersion = "2305A.1.2")
        )
        assertEquals("2305A.1.2", reported.firmware)

        // A blank or whitespace-only stored value is "never reported", not a version.
        assertNull(PrintDecisionInputs.snapshot(PrinterDevice(name = "p", ip = "10.0.0.2", firmwareVersion = "   ")).firmware)
        assertNull(PrintDecisionInputs.snapshot(PrinterDevice(name = "p", ip = "10.0.0.2")).firmware)
    }

    /**
     * Mutation that must make it fail: delete the `accessories = accessories(printer)` line, or make
     * [PrintDecisionInputs.snapshot] return an empty list instead of null for a printer that reported none.
     */
    @Test
    fun accessoriesComeOnlyFromWhatThePrinterReported() {
        val duplex = PrintDecisionInputs.snapshot(
            PrinterDevice(name = "p", ip = "10.0.0.2", supportedDuplexModes = "ONE_SIDED,TWO_SIDED_LONG_EDGE")
        )
        assertEquals(listOf("duplex-unit"), duplex.accessories)

        val withFinisher = PrintDecisionInputs.snapshot(
            PrinterDevice(
                name = "p",
                ip = "10.0.0.2",
                supportedDuplexModes = "SIMPLEX",
                capabilitiesJson = """{"finishings-supported":["staple","punch","none"]}"""
            )
        )
        assertEquals(listOf("staple", "punch"), withFinisher.accessories)

        // Neither reported: null, which is "not reported" - an empty list would claim it has no accessories.
        assertNull(PrintDecisionInputs.snapshot(PrinterDevice(name = "p", ip = "10.0.0.2")).accessories)
        assertNull(
            PrintDecisionInputs.snapshot(
                PrinterDevice(name = "p", ip = "10.0.0.2", supportedDuplexModes = "ONE_SIDED", capabilitiesJson = """{"finishings-supported":["none"]}""")
            ).accessories
        )
    }

    /**
     * The region has no stored source, so it stays null even for a printer that reported everything else.
     * Mutation that must make it fail: filling region from the model name, the serial or the phone's locale.
     */
    @Test
    fun aRegionIsNeverGuessed() {
        val loaded = PrintDecisionInputs.snapshot(
            PrinterDevice(
                name = "p",
                ip = "10.0.0.2",
                brandHint = "HP",
                catalogModelName = "LaserJet Pro M404dn",
                modelHint = "M404dn",
                serialHint = "CNB1234567",
                firmwareVersion = "2305A",
                supportedDuplexModes = "TWO_SIDED_LONG_EDGE",
                capabilitiesJson = """{"finishings-supported":["staple"]}"""
            )
        )
        assertNull(loaded.region)
        // The rest of the identity is there, so the null above is about region and nothing else.
        assertEquals("HP", loaded.manufacturer)
        assertEquals("LaserJet Pro M404dn", loaded.model)
        assertEquals("catalog", loaded.modelSource)
        assertEquals("2305A", loaded.firmware)
        assertTrue(loaded.accessories.orEmpty().contains("duplex-unit"))
    }
}
