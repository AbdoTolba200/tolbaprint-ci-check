package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.flutter.FingerprintBridgeShapes
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 51.24 host side. The user's correction of what a device is: four accepted labels, anything else refused,
 * the stored label and date win, "not a printer" is its own band and leaves the printer lists, and a model the
 * user typed is evidence that lists itself as the user's statement and cannot confirm a printer alone.
 * Written, not compiled, not run. The repository methods setDeviceCorrection / setDeviceManualModel and the list
 * filters need a Room database and are not covered here.
 */
class Row51_24DeviceOverridesTests {
    private val device = PrinterDevice(id = "p1", name = "P", ip = "10.0.0.5")

    @Test
    fun theFourAcceptedLabelsMapAndAnythingElseIsRefused() {
        assertEquals("CONFIRMED_PRINTER", DeviceOverrides.bandName("طابعة مؤكدة"))
        assertEquals("PRINTER_CANDIDATE", DeviceOverrides.bandName("جهاز محتمل"))
        assertEquals("UNKNOWN_DEVICE", DeviceOverrides.bandName("جهاز غير معروف"))
        assertEquals("NOT_A_PRINTER", DeviceOverrides.bandName("ليست طابعة"))
        assertEquals("NOT_A_PRINTER", DeviceOverrides.bandName("  ليست طابعة "))
        for (bad in listOf("", "printer", "CONFIRMED_PRINTER", "طابعة", "ليست  طابعة")) {
            assertNull("refused: $bad", DeviceOverrides.bandName(bad))
            assertNull(DeviceOverrides.withCorrection(device, bad, 1_000L))
        }
        assertEquals(4, DeviceOverrides.validLabels().size)
    }

    @Test
    fun aCorrectionStoresLabelAndDateAndNeedsARealTime() {
        for (label in DeviceOverrides.validLabels()) {
            val row = DeviceOverrides.withCorrection(device, label, 5_000L)
            assertNotNull(label, row)
            assertEquals(label, row!!.kindOverride)
            assertEquals(5_000L, row.kindOverrideAt)
            assertEquals("everything else on the row is untouched", device, row.copy(kindOverride = "", kindOverrideAt = 0L))
        }
        assertNull(DeviceOverrides.withCorrection(device, "ليست طابعة", 0L))
        assertNull(DeviceOverrides.withCorrection(device, "طابعة مؤكدة", -1L))
    }

    @Test
    fun notAPrinterNeedsItsDateAndLeavesThePrinterLists() {
        val corrected = DeviceOverrides.withCorrection(device, "ليست طابعة", 5_000L)!!
        assertTrue(DeviceOverrides.isNotAPrinter(corrected))
        assertTrue(DeviceOverrides.hiddenFromPrinterLists(corrected))
        assertFalse("a label with no date is not a correction", DeviceOverrides.isNotAPrinter(corrected.copy(kindOverrideAt = 0L)))
        assertFalse(DeviceOverrides.hiddenFromPrinterLists(device))
        assertTrue("ignored stays hidden as before", DeviceOverrides.hiddenFromPrinterLists(device.copy(ignored = true)))
        val back = DeviceOverrides.withCorrection(corrected, "طابعة مؤكدة", 6_000L)!!
        assertFalse("a later correction to a printer band puts it back in the lists", DeviceOverrides.hiddenFromPrinterLists(back))
    }

    @Test
    fun theReplySaysAcceptedOnlyWhenTheWriteWasSeen() {
        val ok = DeviceOverrides.correctionPayload("p1", "ليست طابعة", 5_000L, accepted = true)
        assertEquals(true, ok["accepted"]); assertEquals("NOT_A_PRINTER", ok["band"]); assertEquals(5_000L, ok["correctedAtMs"])
        val notWritten = DeviceOverrides.correctionPayload("p1", "ليست طابعة", 5_000L, accepted = false)
        assertEquals(false, notWritten["accepted"]); assertNull(notWritten["band"]); assertEquals(0L, notWritten["correctedAtMs"])
        val badLabel = DeviceOverrides.correctionPayload("p1", "nonsense", 5_000L, accepted = true)
        assertEquals(false, badLabel["accepted"]); assertEquals("", badLabel["kindLabel"])
        assertEquals(DeviceOverrides.validLabels(), ok["validLabels"])
    }

    @Test
    fun theClassificationRowReportsNotAPrinterAndNeverOffersPrinting() {
        val row = FingerprintBridgeShapes.classificationRow(
            printerId = "p1", name = "P", ip = "10.0.0.5",
            kindOverride = "ليست طابعة", kindOverrideAtMs = 5_000L
        )
        assertEquals("NOT_A_PRINTER", row["band"])
        assertEquals("ليست طابعة", row["bandLabel"])
        assertEquals("IGNORE", row["action"])
        assertEquals(false, row["canPrint"])
        assertEquals(true, row["corrected"])
        assertEquals(5_000L, row["correctedAtMs"])
    }

    @Test
    fun aDatelessNotAPrinterLabelIsNotACorrectionAndTheRowFallsBack() {
        val row = FingerprintBridgeShapes.classificationRow(
            printerId = "p1", name = "P", ip = "10.0.0.5",
            kindOverride = "ليست طابعة", kindOverrideAtMs = 0L
        )
        assertNull(row["band"])
        assertEquals(false, row["corrected"])
    }

    @Test
    fun aBandCorrectionRowIsUnchanged() {
        val row = FingerprintBridgeShapes.classificationRow(
            printerId = "p1", name = "P", ip = "10.0.0.5",
            kindOverride = "طابعة مؤكدة", kindOverrideAtMs = 5_000L
        )
        assertEquals("CONFIRMED_PRINTER", row["band"])
        assertEquals(true, row["corrected"])
    }

    // A weak starting point on purpose: one open print port and nothing else (the port prior alone), so the score is
    // far below the 100 cap and a typed model has room to raise it. A device that already scores 100 cannot rise.
    private fun signals(manual: String) = DiscoveryFingerprint.signalsFromProbe(
        ip = "192.168.1.40", observedAtMs = 1_700_000_000_000L, openPorts = listOf(631),
        httpAnswered = false, web80 = false, web443 = false, snmpAnswered = false,
        protocol = "", protocolConfidence = 0, protocolBanner = "",
        httpTitle = "", httpServer = "", httpBody = "",
        snmpSysDescr = "", snmpModel = "", snmpPrinterName = "",
        macAddress = "", macVendor = "", mdnsServiceType = "", mdnsTxtRecords = emptyList(),
        reverseDnsName = "", manualModel = manual
    )

    @Test
    fun aModelTheUserTypedRaisesConfidenceAndIsListedAsTheirStatement() {
        val without = DiscoveryFingerprint.evaluate(signals(""))
        val with = DiscoveryFingerprint.evaluate(signals("LaserJet Pro M404n"))
        assertTrue("the starting point must be below the cap: ${without.confidence}", without.confidence < 100)
        assertTrue("confidence must rise: ${without.confidence} -> ${with.confidence}", with.confidence > without.confidence)
        val line = with.evidence.single { it.layer == FingerprintLayer.USER_CORRECTION }
        assertEquals("طراز أدخله المستخدم", line.source)
        assertTrue(line.claim.contains("LaserJet Pro M404n"))
        assertTrue(without.evidence.none { it.layer == FingerprintLayer.USER_CORRECTION })
    }

    @Test
    fun aTypedModelAloneNeverConfirmsAPrinter() {
        val alone = DiscoveryFingerprint.evaluate(
            DiscoveryFingerprint.signalsFromProbe(
                ip = "192.168.1.41", observedAtMs = 1_700_000_000_000L, openPorts = emptyList(),
                httpAnswered = false, web80 = false, web443 = false, snmpAnswered = false,
                protocol = "", protocolConfidence = 0, protocolBanner = "", httpTitle = "", httpServer = "", httpBody = "",
                snmpSysDescr = "", snmpModel = "", snmpPrinterName = "", macAddress = "", macVendor = "",
                mdnsServiceType = "", mdnsTxtRecords = emptyList(), reverseDnsName = "", manualModel = "LaserJet Pro M404n"
            )
        )
        assertFalse(alone.isConfirmedPrinter)
    }
}
