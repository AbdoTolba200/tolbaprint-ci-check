package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.DeviceAction
import com.mtolba.printerhubpro.core.DeviceBand
import com.mtolba.printerhubpro.core.FingerprintVerdict
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Row 51.23: exactly one action per state, and the action a row carries is the one the verdict decides.
 *
 * The rule is written twice in Kotlin - FingerprintVerdict.primaryAction and FingerprintBridgeShapes.actionFor,
 * the copy classificationRow puts in the row - so this pins the two to each other instead of to a third copy of
 * the table. It is a differential test on purpose: either side may move, and the day they disagree this goes red.
 *
 * It asserts actionFor rather than building a row. classificationRow reads the stored band through
 * DiscoveryFingerprint.bandForRow, which needs libprinter_core and throws DiscoveryChannelUnavailable on the
 * JVM, so asserting the row here would either fail as engine-backed or be turned into a skip by
 * EngineRequiredRule - and a skipped differential test proves nothing.
 *
 * Mutations that must turn this red: make the candidate branch in actionFor return PRINT; make the confirmed
 * branch return VERIFY; or drop the looksLikeNonPrinter branch from primaryAction.
 */
class DeviceActionAgreementTest {
    private fun verdict(band: DeviceBand, nonPrinter: Boolean = false) = FingerprintVerdict(
        confidence = 0,
        band = band,
        evidence = emptyList(),
        contradictions = emptyList(),
        looksLikeNonPrinter = nonPrinter
    )

    /** The action a row carries for this verdict: the bridge's own decision, with nothing ignored. */
    private fun rowAction(v: FingerprintVerdict): DeviceAction =
        FingerprintBridgeShapes.actionFor(v.band, v.looksLikeNonPrinter, ignored = false)

    @Test
    fun `each state offers exactly one action and never two`() {
        assertEquals(DeviceAction.PRINT, verdict(DeviceBand.CONFIRMED_PRINTER).primaryAction)
        assertEquals(DeviceAction.VERIFY, verdict(DeviceBand.PRINTER_CANDIDATE).primaryAction)
        assertEquals(DeviceAction.IGNORE, verdict(DeviceBand.UNKNOWN_DEVICE).primaryAction)
        assertEquals(DeviceAction.IGNORE, verdict(DeviceBand.CONFIRMED_PRINTER, nonPrinter = true).primaryAction)
    }

    @Test
    fun `the action a row carries is the action the verdict decided in every state`() {
        val states = listOf(
            verdict(DeviceBand.CONFIRMED_PRINTER),
            verdict(DeviceBand.PRINTER_CANDIDATE),
            verdict(DeviceBand.UNKNOWN_DEVICE),
            verdict(DeviceBand.CONFIRMED_PRINTER, nonPrinter = true)
        )
        for (v in states) {
            assertEquals(
                "band=${v.band} nonPrinter=${v.looksLikeNonPrinter}",
                v.primaryAction,
                rowAction(v)
            )
        }
    }
}
