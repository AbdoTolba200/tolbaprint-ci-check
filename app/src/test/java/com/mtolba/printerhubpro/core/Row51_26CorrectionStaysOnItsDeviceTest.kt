package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 51.26: «لا يُستخدم تصحيح مستخدم واحد كحقيقة عامة قبل التحقق من تطابقه مع أجهزة أخرى» -
 * one user's correction is not general truth before it is checked against other devices.
 *
 * What this closes: the first clause. A correction is a field on one device row, and the code that
 * applies it reads and writes nothing but the row it is handed, so correcting device A cannot move
 * device B - not another row, not a second entry for the same address, not another unit of the same
 * model. What it does not close: the second clause, that a correction is checked for agreement across
 * devices before it is trusted generally. That check does not exist in the tree and the row's own note
 * says it is not needed before 51.25, so nothing here pretends to prove it.
 *
 * Why the assertions sit on the override layer and not on the band: DiscoveryFingerprint.bandForRow
 * calls RustNetBridge.fingerprintBandForRow, which throws DiscoveryChannelUnavailable on the JVM, so a
 * test that went through it would be turned into a skip by EngineRequiredRule. A skipped test proves
 * nothing while looking green. Do not "fix" this by moving the assertions back through bandForRow:
 * the isolation claim is about which row a correction lands on, and that is decided here.
 *
 * Mutations that must turn this red: keep the correction in a companion object, a static map or any
 * cache instead of returning a copy of the row it was given; make withCorrection mutate or return its
 * argument; have hiddenFromPrinterLists consult anything other than the device it is handed.
 */
class Row51_26CorrectionStaysOnItsDeviceTest {

    private fun device(id: String, ip: String, model: String = "HP LaserJet Pro") =
        PrinterDevice(id = id, name = "P-$id", ip = ip, modelHint = model)

    @Test
    fun correctingOneDeviceLeavesTheOtherRowExactlyAsItWas() {
        val a = device("a", "10.0.0.5")
        val b = device("b", "10.0.0.6")

        val correctedA = DeviceOverrides.withCorrection(a, "ليست طابعة", 5_000L)!!

        assertEquals("A carries the correction", "ليست طابعة", correctedA.kindOverride)
        assertEquals(5_000L, correctedA.kindOverrideAt)
        assertTrue("A leaves the printer lists", DeviceOverrides.hiddenFromPrinterLists(correctedA))

        assertEquals("B carries no correction", "", b.kindOverride)
        assertEquals("B has no correction time", 0L, b.kindOverrideAt)
        assertFalse("B is still listed", DeviceOverrides.hiddenFromPrinterLists(b))
        assertFalse(DeviceOverrides.isNotAPrinter(b))
    }

    @Test
    fun aSecondEntryForTheSameAddressIsNotCorrectedWithIt() {
        // A device that moved, or a saved row and a discovered one for the same host: the address is
        // shared, the correction is not. Nothing in the path keys a correction by address.
        val saved = device("saved", "10.0.0.5")
        val discovered = device("discovered", "10.0.0.5")

        val corrected = DeviceOverrides.withCorrection(saved, "طابعة مؤكدة", 7_000L)!!

        assertEquals("CONFIRMED_PRINTER", DeviceOverrides.bandName(corrected.kindOverride))
        assertEquals("the twin shares the address, not the correction", "", discovered.kindOverride)
        assertEquals(0L, discovered.kindOverrideAt)
        assertFalse(DeviceOverrides.isNotAPrinter(discovered))
    }

    @Test
    fun twoDevicesKeepTheirOwnLabelsAndDatesAndTheInputRowIsNotChanged() {
        val a = device("a", "10.0.0.5")
        val b = device("b", "10.0.0.6")

        val correctedA = DeviceOverrides.withCorrection(a, "ليست طابعة", 5_000L)!!
        val correctedB = DeviceOverrides.withCorrection(b, "جهاز محتمل", 6_000L)!!

        assertEquals("the row handed in is not modified", "", a.kindOverride)
        assertEquals("", b.kindOverride)
        assertEquals("NOT_A_PRINTER", DeviceOverrides.bandName(correctedA.kindOverride))
        assertEquals("PRINTER_CANDIDATE", DeviceOverrides.bandName(correctedB.kindOverride))
        assertTrue(DeviceOverrides.isNotAPrinter(correctedA))
        assertFalse("A's label does not reach B", DeviceOverrides.isNotAPrinter(correctedB))
        assertEquals("each row keeps its own time", 5_000L, correctedA.kindOverrideAt)
        assertEquals(6_000L, correctedB.kindOverrideAt)
    }

    @Test
    fun aCorrectionWithNoRealTimeIsRefusedRatherThanApplied() {
        val a = device("a", "10.0.0.5")

        assertNull(DeviceOverrides.withCorrection(a, "ليست طابعة", 0L))
        assertNull(DeviceOverrides.withCorrection(a, "ليست طابعة", -1L))
        assertEquals("nothing was written", "", a.kindOverride)
        assertFalse(DeviceOverrides.isNotAPrinter(a))
    }
}
