package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The expected values are written by hand from the rules in the request: protocol never AUTO, encrypted
 * only when known, reason only when it is not a guess. The preview inputs are built with
 * TransportPreviewPolicy.build, the same builder the repository uses.
 */
class TransportDecisionTest {
    private fun preview(
        requested: PrinterProtocol,
        sequence: List<PrinterProtocol>,
        ippEncrypted: Boolean?
    ) = TransportPreviewPolicy.build(requested, sequence, ippEncrypted)

    @Test
    fun nothingResolvedEmitsNothing() {
        val p = preview(PrinterProtocol.AUTO, emptyList(), null)
        assertNull(TransportDecisionPolicy.decide(p, requestedByUser = false, encryptedOffered = null, certificateTrustable = null))
    }

    @Test
    fun rawOnlyPrinterIsPlainWithReasonOnlyOffered() {
        val p = preview(PrinterProtocol.AUTO, listOf(PrinterProtocol.RAW), null)
        val d = TransportDecisionPolicy.decide(p, requestedByUser = false, encryptedOffered = false, certificateTrustable = null)!!
        assertEquals(PrinterProtocol.RAW, d.protocol)
        assertEquals(false, d.encrypted)
        assertEquals(TransportReason.ONLY_OFFERED, d.reason)
    }

    @Test
    fun userChoosingRawIsUserChoseEvenWhenAnEncryptedProtocolIsOffered() {
        val p = preview(PrinterProtocol.RAW, listOf(PrinterProtocol.RAW, PrinterProtocol.IPP), true)
        val d = TransportDecisionPolicy.decide(p, requestedByUser = true, encryptedOffered = true, certificateTrustable = true)!!
        assertEquals(PrinterProtocol.RAW, d.protocol)
        assertEquals(false, d.encrypted)
        assertEquals(TransportReason.USER_CHOSE, d.reason)
    }

    @Test
    fun ippsWithATrustableCertificateIsEncryptedAndNeedsNoReason() {
        val p = preview(PrinterProtocol.AUTO, listOf(PrinterProtocol.IPP), true)
        val d = TransportDecisionPolicy.decide(p, requestedByUser = false, encryptedOffered = true, certificateTrustable = true)!!
        assertEquals(PrinterProtocol.IPP, d.protocol)
        assertEquals(true, d.encrypted)
        assertNull(d.reason)
    }

    @Test
    fun ippsWithoutATrustableCertificateIsUnknownNotEncrypted() {
        val p = preview(PrinterProtocol.AUTO, listOf(PrinterProtocol.IPP), true)
        val refused = TransportDecisionPolicy.decide(p, requestedByUser = false, encryptedOffered = true, certificateTrustable = false)!!
        assertNull(refused.encrypted)
        val unknown = TransportDecisionPolicy.decide(p, requestedByUser = false, encryptedOffered = true, certificateTrustable = null)!!
        assertNull(unknown.encrypted)
    }

    @Test
    fun plainIppOnlyOfferedWhenNothingEncryptedIsRecorded() {
        val p = preview(PrinterProtocol.AUTO, listOf(PrinterProtocol.IPP), false)
        val d = TransportDecisionPolicy.decide(p, requestedByUser = false, encryptedOffered = false, certificateTrustable = null)!!
        assertEquals(false, d.encrypted)
        assertEquals(TransportReason.ONLY_OFFERED, d.reason)
    }

    @Test
    fun reasonIsAbsentWhenWhetherAnEncryptedProtocolExistsIsUnknown() {
        val p = preview(PrinterProtocol.AUTO, listOf(PrinterProtocol.RAW), null)
        val d = TransportDecisionPolicy.decide(p, requestedByUser = false, encryptedOffered = null, certificateTrustable = null)!!
        assertEquals(false, d.encrypted)
        assertNull(d.reason)
    }

    @Test
    fun userChoiceThatTheFirstProtocolDoesNotMatchGivesNoReason() {
        // The user asked for LPD but only RAW resolves: the reason is not "user chose".
        val p = preview(PrinterProtocol.LPD, listOf(PrinterProtocol.RAW), null)
        val d = TransportDecisionPolicy.decide(p, requestedByUser = true, encryptedOffered = false, certificateTrustable = null)!!
        assertEquals(PrinterProtocol.RAW, d.protocol)
        assertNull(d.reason)
    }

    @Test
    fun bridgeMapLeavesUnknownKeysOut() {
        val full = TransportDecision(PrinterProtocol.RAW, false, TransportReason.USER_CHOSE).toBridgeMap()
        assertEquals(mapOf("protocol" to "RAW", "encrypted" to false, "reason" to "USER_CHOSE"), full)
        val sparse = TransportDecision(PrinterProtocol.IPP, null, null).toBridgeMap()
        assertEquals(mapOf<String, Any>("protocol" to "IPP"), sparse)
        assertFalse(sparse.containsKey("encrypted"))
    }
}
