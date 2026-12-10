package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.DeviceAction
import com.mtolba.printerhubpro.core.DeviceBand
import com.mtolba.printerhubpro.core.DeviceListing
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.core.FingerprintSignals
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The §51 payload shapes B6 reads. Every rule the UI is supposed to enforce - one action per
 * state, the user's correction outranking the machine band, no band invented for a device
 * nobody classified - is asserted here, on the payload, so the contract is pinned in one
 * place instead of in a widget test that cannot see the bridge.
 */
class FingerprintBridgeShapesTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private val at = 1_764_000_000_000L
    private val cairo: TimeZone = TimeZone.getTimeZone("Africa/Cairo")

    private fun confirmed() = DiscoveryFingerprint.evaluate(
        FingerprintSignals(
            ip = "192.168.1.50",
            observedAtMs = at,
            openPorts = listOf(631, 9100),
            respondingPorts = listOf(631),
            ippAttributesAnswered = true,
            snmpSysDescr = "HP LaserJet Pro M404dn",
            snmpPrinterName = "HP LaserJet Pro M404dn"
        )
    )

    private fun candidate() = DiscoveryFingerprint.evaluate(
        FingerprintSignals(
            ip = "192.168.1.51",
            observedAtMs = at,
            openPorts = listOf(631),
            respondingPorts = listOf(631),
            ippAttributesAnswered = true
        )
    )

    private fun unknown() = DiscoveryFingerprint.evaluate(
        FingerprintSignals(
            ip = "192.168.1.52",
            observedAtMs = at,
            openPorts = listOf(80),
            respondingPorts = listOf(80)
        )
    )

    @Test
    fun aConfirmedPrinterOffersPrintAndNothingElse() {
        val row = FingerprintBridgeShapes.classificationRow(
            printerId = "p1",
            name = "Front desk",
            ip = "192.168.1.50",
            verdict = confirmed()
        )
        assertEquals(DeviceBand.CONFIRMED_PRINTER.name, row["band"])
        assertEquals(DeviceAction.PRINT.name, row["action"])
        assertEquals(DeviceListing.LISTED_CONFIRMED.name, row["listing"])
        assertEquals(true, row["canPrint"])
        assertEquals(false, row["corrected"])
    }

    @Test
    fun aCandidateOffersVerifyAndNeverPrint() {
        val row = FingerprintBridgeShapes.classificationRow(
            printerId = "p2",
            name = "Meeting room",
            ip = "192.168.1.51",
            verdict = candidate()
        )
        assertEquals(DeviceBand.PRINTER_CANDIDATE.name, row["band"])
        assertEquals(DeviceAction.VERIFY.name, row["action"])
        assertEquals(false, row["canPrint"])
    }

    @Test
    fun anUnknownDeviceOffersOnlyIgnore() {
        val row = FingerprintBridgeShapes.classificationRow(
            printerId = "p3",
            name = "Unknown host",
            ip = "192.168.1.52",
            verdict = unknown()
        )
        assertEquals(DeviceBand.UNKNOWN_DEVICE.name, row["band"])
        assertEquals(DeviceAction.IGNORE.name, row["action"])
        assertEquals(false, row["canPrint"])
    }

    @Test
    fun aStoredCorrectionOutranksTheMachineBand() {
        // §51.24: the band the user chose is the one the row shows, and it is marked as theirs.
        val row = FingerprintBridgeShapes.classificationRow(
            printerId = "p4",
            name = "Label printer",
            ip = "192.168.1.53",
            diagnosticsJson = DiscoveryFingerprint.evidenceJson(candidate()),
            kindOverride = DeviceBand.CONFIRMED_PRINTER.arabicLabel,
            kindOverrideAtMs = at,
            verdict = candidate()
        )
        assertEquals(DeviceBand.CONFIRMED_PRINTER.name, row["band"])
        assertEquals(DeviceBand.CONFIRMED_PRINTER.arabicLabel, row["bandLabel"])
        assertEquals(true, row["corrected"])
        assertEquals(at, row["correctedAtMs"])
        assertEquals(DeviceAction.PRINT.name, row["action"])
    }

    @Test
    fun aDeviceNobodyClassifiedHasNoBandAndIsNotListed() {
        // Not "unknown": a row with no verdict and no correction has nothing to show, and the
        // UI must be able to tell that apart from a device that was classified as unknown.
        val row = FingerprintBridgeShapes.classificationRow(
            printerId = "p5",
            name = "Never scanned",
            ip = "192.168.1.54"
        )
        assertNull(row["band"])
        assertEquals("", row["bandLabel"])
        assertEquals(DeviceListing.HIDDEN.name, row["listing"])
        assertEquals(DeviceAction.IGNORE.name, row["action"])
        assertEquals(false, row["hasExplanation"])
    }

    @Test
    fun theExplanationListsTheStrongestEvidenceFirstWithItsSourceAndTime() {
        val verdict = confirmed()
        val payload = FingerprintBridgeShapes.explanationPayload("p1", verdict, cairo)
        @Suppress("UNCHECKED_CAST")
        val evidence = payload["evidence"] as List<Map<String, Any?>>
        assertEquals(verdict.evidence.size, evidence.size)
        assertTrue("the headline must say something", (payload["headline"] as String).isNotBlank())
        val weights = evidence.map { it["weight"] as Int }
        assertEquals("strongest first", weights.sortedDescending(), weights)
        evidence.forEach { row ->
            assertTrue((row["source"] as String).isNotBlank())
            assertTrue((row["claim"] as String).isNotBlank())
            assertTrue("each row keeps when it was read", (row["readAtText"] as String).isNotBlank())
        }
    }

    @Test
    fun aCorrectionLabelMustBeOneOfTheThreeBands() {
        val accepted = FingerprintBridgeShapes.correctionPayload(
            "p1",
            DeviceBand.PRINTER_CANDIDATE.arabicLabel,
            at
        )
        assertEquals(true, accepted["accepted"])
        assertEquals(DeviceBand.PRINTER_CANDIDATE.name, accepted["band"])

        val refused = FingerprintBridgeShapes.correctionPayload("p1", "printer-ish", at)
        assertEquals(false, refused["accepted"])
        assertEquals("", refused["kindLabel"])

        val noDate = FingerprintBridgeShapes.correctionPayload("p1", DeviceBand.CONFIRMED_PRINTER.arabicLabel, 0L)
        assertEquals("a correction without a date cannot be evidence", false, noDate["accepted"])
    }

    @Test
    fun theFourLabelsAreOfferedToTheUi() {
        // 51.24: the three bands plus "not a printer", which is the user's own say and not a band.
        val labels = FingerprintBridgeShapes.correctionLabels()
        assertEquals(4, labels.size)
        assertTrue(labels.contains(DeviceBand.CONFIRMED_PRINTER.arabicLabel))
        assertTrue(labels.contains(DeviceBand.PRINTER_CANDIDATE.arabicLabel))
        assertTrue(labels.contains(DeviceBand.UNKNOWN_DEVICE.arabicLabel))
        assertTrue(labels.contains("ليست طابعة"))
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test
    fun theIgnoreActionEchoesBack() {
        val payload = FingerprintBridgeShapes.ignoredPayload("p9", true)
        assertEquals("p9", payload["printerId"])
        assertEquals(true, payload["ignored"])
        assertEquals(DeviceAction.IGNORE.name, payload["action"])
    }

    // ---- §51.15 list shape and §51.20 verification bound -------------------

    @Test
    fun theClassificationListIsAMapKeyedDevices() {
        val rows = listOf(
            FingerprintBridgeShapes.classificationRow("p1", "HP LaserJet", "192.168.1.50", verdict = confirmed()),
            FingerprintBridgeShapes.classificationRow("p2", "Unknown", "192.168.1.52")
        )
        val payload = FingerprintBridgeShapes.classificationsPayload(rows)
        assertEquals(2, payload["count"])
        assertEquals("51.15", payload["specRow"])
        @Suppress("UNCHECKED_CAST")
        val devices = payload["devices"] as List<Map<String, Any?>>
        assertEquals(2, devices.size)
        assertEquals("p1", devices[0]["printerId"])
        assertTrue(payload.containsKey("devices"))
    }

    @Test
    fun anEmptyListIsStillAMapWithAnEmptyDevicesKey() {
        val payload = FingerprintBridgeShapes.classificationsPayload(emptyList())
        assertEquals(0, payload["count"])
        @Suppress("UNCHECKED_CAST")
        assertEquals(emptyList<Map<String, Any?>>(), payload["devices"] as List<Map<String, Any?>>)
    }

    @Test
    fun everyShapeMethodIsRoutedIncludingVerify() {
        assertTrue(FingerprintBridgeShapes.handles(FingerprintBridgeShapes.METHOD_GET_DEVICE_CLASSIFICATIONS))
        assertTrue(FingerprintBridgeShapes.handles(FingerprintBridgeShapes.METHOD_GET_CLASSIFICATION_EXPLANATION))
        assertTrue(FingerprintBridgeShapes.handles(FingerprintBridgeShapes.METHOD_SET_DEVICE_CORRECTION))
        assertTrue(FingerprintBridgeShapes.handles(FingerprintBridgeShapes.METHOD_SET_DEVICE_IGNORED))
        assertTrue(FingerprintBridgeShapes.handles(FingerprintBridgeShapes.METHOD_VERIFY_DEVICE))
        assertEquals(false, FingerprintBridgeShapes.handles("printNow"))
    }

    @Test
    fun verificationUsesTheProbeBudgetNotTheCallersNumber() {
        val slow = FingerprintBridgeShapes.verifyPayload(
            printerId = "p1", ip = "192.168.1.50", port = 631,
            requestedTimeoutMs = 60_000, startedAtMs = at, finishedAtMs = at + 1200,
            answered = true, protocol = "IPP", proven = true, confidence = 90,
            evidence = listOf("ipp: POST /ipp/print -> valid IPP response")
        )
        assertEquals(2500, slow["timeoutMs"])
        assertEquals(1, slow["attempts"])
        assertEquals(1200L, slow["durationMs"])

        val fast = FingerprintBridgeShapes.verifyPayload(
            printerId = "p1", ip = "192.168.1.50", port = 631,
            requestedTimeoutMs = 10, startedAtMs = at, finishedAtMs = at + 300,
            answered = false, reason = "no answer within the window"
        )
        assertEquals(300, fast["timeoutMs"])
        assertEquals(1, fast["attempts"])
    }

    @Test
    fun theEchoCarriesTheBandTheCoreDecidedAndNeverDerivesOneFromTheScore() {
        // A score past the confirmed threshold while the engine still says candidate: the engine
        // withheld confirmation for a reason a number cannot carry, and the echo must not promote
        // it. Before this rule was deleted the payload said CONFIRMED_PRINTER and PRINT here.
        val withheld = FingerprintBridgeShapes.verifyPayload(
            printerId = "p1", ip = "192.168.1.50", port = 631,
            requestedTimeoutMs = 2000, startedAtMs = at, finishedAtMs = at + 800,
            answered = true, protocol = "IPP", proven = true, confidence = 90,
            band = DeviceBand.PRINTER_CANDIDATE
        )
        assertEquals(DeviceBand.PRINTER_CANDIDATE.name, withheld["band"])
        assertEquals(DeviceBand.PRINTER_CANDIDATE.arabicLabel, withheld["bandLabel"])
        assertEquals(DeviceAction.VERIFY.name, withheld["action"])
        assertEquals(90, withheld["confidence"] as Int)

        // And the other way round: a low score on a row the core confirmed is still confirmed.
        // Together the two cases fail for any mapping from the number to the band.
        val confirmed = FingerprintBridgeShapes.verifyPayload(
            printerId = "p1", ip = "192.168.1.50", port = 631,
            requestedTimeoutMs = 2000, startedAtMs = at, finishedAtMs = at + 800,
            answered = true, protocol = "IPP", proven = true, confidence = 20,
            band = DeviceBand.CONFIRMED_PRINTER
        )
        assertEquals(DeviceBand.CONFIRMED_PRINTER.name, confirmed["band"])
        assertEquals(DeviceAction.PRINT.name, confirmed["action"])
        assertEquals("IPP", confirmed["capabilityLabel"])

        // The port accepted a connection and said nothing: the protocol is only a port prior.
        val portOnly = FingerprintBridgeShapes.verifyPayload(
            printerId = "p1", ip = "192.168.1.50", port = 631,
            requestedTimeoutMs = 2000, startedAtMs = at, finishedAtMs = at + 800,
            answered = true, protocol = "IPP", proven = false, confidence = 0,
            reason = "port open, no IPP answer"
        )
        assertEquals("IPP (port only)", portOnly["capabilityLabel"])
        assertNull("an open port is not a band", portOnly["band"])
        assertEquals(DeviceAction.IGNORE.name, portOnly["action"])
    }
}
